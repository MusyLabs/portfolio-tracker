package com.pouya.portfolio.feature.market

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.langOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.core.ui.UiAsset
import com.pouya.portfolio.core.util.CurrencyConverter
import com.pouya.portfolio.data.HistoryPrefetch
import com.pouya.portfolio.data.RealMarketFetcher
import com.pouya.portfolio.feature.portfolio.HistoryChartBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

data class MarketRow(
    val asset: UiAsset,
    val priceBase: Double?,
    val change24h: Double?,
    /**
     * Raw 24h sparkline values relative to the price 24h ago (first point ≈ 0,
     * last point = the real 24h move). Crypto: real Binance 1h closes in USD.
     * Everything else: synthetic shape anchored on the real 24h delta —
     * synthetic shape, real 24h delta, never fake data. Empty while loading.
     */
    val spark24h: List<Double> = emptyList(),
)

data class MarketUiState(
    val lang: Lang = Lang.FA,
    val base: String = "EUR",
    val rows: List<MarketRow> = emptyList(),
    val updatedTs: Long = 0L,
    val isLoading: Boolean = false,
    val isOffline: Boolean = false,
)

/**
 * Market state. No polling here: data comes from the DataStore cache
 * (fed hourly by [WidgetAssetRefreshWorker] for widget assets) plus manual
 * [refresh].
 * Manual ViewModel factory, no Hilt.
 */
class MarketViewModel(
    private val store: SettingsStore,
    private val appContext: Context,
) : ViewModel() {

    private val loading = MutableStateFlow(false)
    private val offline = MutableStateFlow(false)
    /** Real (btc/eth) 24h intraday closes per asset id; others stay empty. */
    private val intraday = MutableStateFlow<Map<String, List<Pair<Long, Double>>>>(emptyMap())

    /** Last emitted rows — reused instance-per-asset when inputs didn't change. */
    private var rowsCache: List<MarketRow> = emptyList()

    val state: StateFlow<MarketUiState> = combine(
        store.snapshot,
        store.baseCurrency,
        store.lang,
        store.usdToIrt,
        store.eurToUsd,
        loading,
        offline,
        intraday,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val snapshot = args[0] as com.pouya.portfolio.core.ui.Snapshot?
        val base = args[1] as String
        val langCode = args[2] as String
        val usdToIrt = args[3] as Double
        val eurToUsd = args[4] as Double
        val isLoading = args[5] as Boolean
        val isOffline = args[6] as Boolean
        @Suppress("UNCHECKED_CAST")
        val intradayMap = args[7] as Map<String, List<Pair<Long, Double>>>
        val lang = langOf(langCode)
        val quotes = snapshot?.quotes.orEmpty().associateBy { it.id }
        val snapU2i = snapshot?.usdToIrt?.takeIf { it > 0 } ?: usdToIrt
        val snapE2u = snapshot?.eurToUsd?.takeIf { it > 0 } ?: eurToUsd
        // Recomposition economy: rebuild a MarketRow only when one of its four
        // visible inputs actually changed; reuse the previous instance otherwise
        // so Compose can skip that tile entirely (skydoves perf audit rule).
        val prevById = rowsCache.associateBy { it.asset.id }
        val rows = Assets.all.map { asset ->
            val q = quotes[asset.id]
            val priceBase = q?.let {
                val usd = it.effectiveUsd(snapU2i) // handles irtPrice fallback for any base
                when {
                    usd == null -> null
                    base == "IRT" && it.priceUsd <= 0.0 && (it.irtPrice ?: 0.0) > 0.0 ->
                        it.irtPrice // direct toman price, no USD rate needed
                    else -> CurrencyConverter.convert(usd, "USD", base, snapU2i, snapE2u)
                }
            }
            val change = q?.let { quote ->
                // True 24h % in the SELECTED base currency (v7.7): the
                // snapshot's change24h is the native-currency 24h %
                // (now/24h-ago − 1); re-express it via the 24h moves of
                // the USD/IRT and EUR/IRT pairs — exact given the inputs.
                val usdPct = quotes["usd"]?.change24h?.takeIf { it.isFinite() } ?: 0.0
                val eurPct = quotes["eur"]?.change24h?.takeIf { it.isFinite() } ?: 0.0
                RealMarketFetcher.perCurrencyPct(
                    pctNative = quote.change24h,
                    irtNative = quote.id in RealMarketFetcher.IRT_NATIVE_IDS,
                    usdPctToman = usdPct,
                    eurPctToman = eurPct,
                ).forBase(base)
            }
            val spark = sparkFor(asset.id, change, intradayMap[asset.id])
            val prev = prevById[asset.id]
            val fresh = prev == null ||
                prev.priceBase != priceBase ||
                prev.change24h != change ||
                prev.spark24h != spark
            if (fresh) {
                MarketRow(asset, priceBase, change, spark24h = spark)
            } else {
                prev
            }
        }
        rowsCache = rows
        MarketUiState(
            lang = lang,
            base = base,
            rows = rows,
            updatedTs = snapshot?.ts ?: 0L,
            isLoading = isLoading,
            isOffline = isOffline || snapshot == null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MarketUiState())

    init {
        viewModelScope.launch {
            if (store.snapshot.first() == null) refresh()
        }
        loadIntraday()
    }

    /** Pull-to-refresh entry point. Null result (offline) keeps the cache. */
    fun refresh() {
        if (loading.value) return
        viewModelScope.launch {
            loading.value = true
            try {
                val fresh = MarketRegistry.fetcher?.invoke()
                if (fresh != null) {
                    store.saveSnapshot(fresh)
                    store.setRates(fresh.usdToIrt, fresh.eurToUsd)
                    offline.value = false
                    // Warm the 1M history cache in the background (gap-fill
                    // only) — never blocks the refresh UI; the low-priority
                    // 1W/1Y pass for held assets follows once 1M is warm.
                    HistoryPrefetch.launch(appContext)
                } else {
                    offline.value = true
                }
            } catch (_: Exception) {
                offline.value = true
            } finally {
                loading.value = false
            }
        }
        loadIntraday()
    }

    /**
     * Fetch real 24h intraday closes (btc/eth via Binance 1h klines) once per
     * VM load/refresh. Only crypto has real hourly data; every other asset's
     * sparkline is built by [sparkFor] from the real 24h change instead.
     */
    private fun loadIntraday() {
        viewModelScope.launch {
            val api = HistoryChartBridge.api ?: return@launch
            // Everything with a real intraday source: crypto (Binance) +
            // stocks/oil (Yahoo 5m). tgju-backed assets stay synthetic.
            // All sources are independent — fetch in parallel (a sequential
            // loop could take ~2min worst case; parallel lands in one RTT).
            val ids = listOf("btc", "eth", "aapl", "msft", "nvda", "tsla", "amzn", "brent")
            val results = coroutineScope {
                ids.map { id ->
                    async {
                        try {
                            id to api.getIntraday24h(id)
                        } catch (_: Exception) {
                            id to emptyList() // keep whatever we already have
                        }
                    }
                }.awaitAll()
            }
            for ((id, pts) in results) {
                if (pts.isNotEmpty()) intraday.value = intraday.value + (id to pts)
            }
        }
    }

    companion object {
        /**
         * Sparkline points for one tile. Real intraday closes (crypto) win;
         * otherwise a synthetic iOS-like curve anchored on the REAL 24h change
         * (start 0 = price 24h ago, end = actual change%) — synthetic shape,
         * real 24h delta, used only for assets without a free intraday source.
         */
        fun sparkFor(
            assetId: String,
            change24h: Double?,
            intraday: List<Pair<Long, Double>>?,
        ): List<Double> {
            if (change24h == null || !change24h.isFinite()) return emptyList()
            val real = intraday
                ?.mapNotNull { it.second.takeIf { v -> v.isFinite() && v > 0.0 } }
                ?.takeIf { it.size >= 4 }
            if (real != null) {
                val first = real.first()
                return real.map { v -> v / first - 1.0 }
            }
            return syntheticShape(assetId, change24h)
        }

        /**
         * Two very soft sine waves (deterministic phase per asset so tiles
         * don't look stamped from one die) riding a straight line from 0 to
         * the real delta; the wave envelope tapers to zero at both ends so
         * start = 0 and end = the actual 24h change. Synthetic shape, real
         * 24h delta.
         */
        private fun syntheticShape(assetId: String, delta: Double): List<Double> {
            val n = 24
            val phase = abs(assetId.hashCode() % 6) * 1.0472 // ~60° steps
            val amp = max(abs(delta), 0.05) * 0.45
            return (0 until n).map { i ->
                val t = i / (n - 1.0) // 0..1
                val env = sin(Math.PI * t) // 0 at both ends
                delta * t +
                    env * amp * (sin(2.0 * Math.PI * t + phase) * 0.7 +
                        sin(4.0 * Math.PI * t + 2.0 * phase) * 0.3)
            }
        }
    }
}

@Suppress("UNCHECKED_CAST")
class MarketViewModelFactory(private val app: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return MarketViewModel(
            SettingsStore.get(app.applicationContext),
            app.applicationContext,
        ) as T
    }
}
