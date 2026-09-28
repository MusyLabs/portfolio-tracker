package com.pouya.portfolio.feature.market

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.langOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.UiAsset
import com.pouya.portfolio.core.ui.Quote
import com.pouya.portfolio.feature.portfolio.HistoryUnits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Ranges shown as tabs; identical labels/behavior to the portfolio history chart. */
val DETAIL_RANGES = listOf(1 to "1D", 7 to "7D", 30 to "1M", 365 to "1Y")

data class AssetDetailUiState(
    val lang: Lang = Lang.FA,
    val base: String = "EUR",
    val usdToIrt: Double = 0.0,
    val eurToUsd: Double = 0.0,
    val asset: UiAsset = Assets.all.first(),
    val quote: Quote? = null,
    val days: Int = 7,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** 1D tab with no real intraday source: honest empty state, never a fake 2-point line. */
    val noIntraday: Boolean = false,
    val points: List<Pair<Long, Double>> = emptyList(),
)

/**
 * Single-asset detail state. Prices/rates come from the DataStore snapshot
 * (same source as MarketViewModel); history loads per selected range from
 * the app-wired HistoryApi. Every failure degrades to a safe empty state.
 */
class AssetDetailViewModel(
    private val store: SettingsStore,
    private val assetId: String,
    private val historyApi: com.pouya.portfolio.data.HistoryApi?,
) : ViewModel() {

    private val history = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    private val loading = MutableStateFlow(true)
    private val failed = MutableStateFlow(false)
    private val days = MutableStateFlow(7)
    private val fxLoaded = MutableStateFlow(false)
    private val usdTomanHist = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    private val eurIrtHist = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    private val noIntraday = MutableStateFlow(false)

    val state: StateFlow<AssetDetailUiState> = combine(
        store.snapshot,
        store.baseCurrency,
        store.lang,
        store.usdToIrt,
        store.eurToUsd,
        days,
        history,
        loading,
        failed,
        fxLoaded,
        usdTomanHist,
        eurIrtHist,
        noIntraday,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val snapshot = args[0] as com.pouya.portfolio.core.ui.Snapshot?
        val base = args[1] as String
        val langCode = args[2] as String
        val u2i = args[3] as Double
        val e2u = args[4] as Double
        val d = args[5] as Int
        val pts = args[6] as List<Pair<Long, Double>>
        val ld = args[7] as Boolean
        val fl = args[8] as Boolean
        val usdTomanSeries = args[10] as List<Pair<Long, Double>>
        val eurIrtSeries = args[11] as List<Pair<Long, Double>>
        val noIntradayFlag = args[12] as Boolean
        val usdToIrt = snapshot?.usdToIrt?.takeIf { it > 0 } ?: u2i
        val eurToUsd = snapshot?.eurToUsd?.takeIf { it > 0 } ?: e2u
        // Live Iranian EUR toman = live cross × live USD/IRT (exact) —
        // the fallback leg when the direct series predates a point.
        val eurToIrt = eurToUsd * usdToIrt
        // History arrives in the asset's NATIVE unit (toman for tgju assets
        // incl. eur/gbp via the direct Iranian series, USD for crypto and
        // stocks). Every point converts to the display base with the FX OF
        // THAT DAY — both the usd/toman AND the eur/toman legs are
        // forward-filled DIRECT Iranian-market series (tgju price_dollar_rl
        // / price_eur), never global EUR/USD × USD/IRT (Pouya's 2026-09-29
        // correction: EUR trades in Iran with its own premium).
        // Mixing today's USD/IRT with a historical EUR/USD once scaled the
        // whole EUR/IRT history by the current toman rate (≈2.4x too high in
        // Sep 2026: 287,787 shown vs ~121,000 real for Sep 2025) and
        // flattened the USD chart to a line at today's price (v/v(t) = 1.0,
        // then × today's rate). Both legs below are historical; today's
        // rates are only the fallback for points older than the FX series.
        val points = pts.map { (ts, v) ->
            val u2iAtTs = usdTomanSeries.lastOrNull { it.first <= ts }?.second
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?: usdToIrt
            val e2iAtTs = eurIrtSeries.lastOrNull { it.first <= ts }?.second
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?: eurToIrt
            val toman = if (HistoryUnits.isToman(assetId)) v else v * u2iAtTs
            val out = when (base.uppercase()) {
                "IRT" -> toman
                "USD" -> if (u2iAtTs > 0.0) toman / u2iAtTs else 0.0
                else -> if (e2iAtTs > 0.0) toman / e2iAtTs else 0.0 // EUR: Iranian price
            }
            ts to out
        }
        AssetDetailUiState(
            lang = langOf(langCode),
            base = base,
            usdToIrt = usdToIrt,
            eurToUsd = eurToUsd,
            asset = Assets.byId[assetId] ?: Assets.all.first(),
            quote = snapshot?.quotes.orEmpty().firstOrNull { it.id == assetId },
            days = d,
            loading = ld,
            failed = fl && pts.isEmpty(),
            noIntraday = noIntradayFlag && pts.isEmpty(),
            points = points,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssetDetailUiState())

    init {
        viewModelScope.launch {
            // collectLatest: a fast range tap cancels the previous load's
            // remaining work instead of queueing behind it serially.
            days.collectLatest { d ->
                try {
                    load(d)
                } catch (e: CancellationException) {
                    throw e // new range won; don't swallow or misreport as failure
                } catch (_: Exception) {
                    // load() already degrades to a safe empty state
                }
            }
        }
    }

    /** Called when the user taps a 1D/7D/1M/1Y tab. Reloads history. */
    fun setDays(d: Int) {
        days.value = d
    }

    fun retry() {
        viewModelScope.launch { load(days.value) }
    }

    private suspend fun load(daysN: Int) {
        loading.value = true
        failed.value = false
        noIntraday.value = false
        // One-time historical FX load (tgju usd/toman + direct Iranian
        // eur/toman) for converting charts at THEIR point in time.
        if (!fxLoaded.value) {
            try {
                val api = historyApi
                if (api != null) {
                    usdTomanHist.value = try {
                        api.getDailyMax("usd", 3650)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    eurIrtHist.value = try {
                        api.getDailyMax("eur", 3650)
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            } catch (_: Exception) {
            }
            fxLoaded.value = true
        }
        try {
            val api = historyApi
            history.value = when {
                api == null -> emptyList()
                // 1D = real intraday bars ONLY (Binance hourly / Yahoo
                // 5-minute). Fewer than 3 real points is not a chart — the
                // old "last two daily closes" fallback rendered a fake
                // perfectly-straight diagonal. Assets without an intraday
                // source (all tgju/talagram assets) get the honest empty
                // state instead; a missing series must never fake a shape.
                daysN == 1 -> {
                    val intra = api.getIntraday24h(assetId)
                        .filter { it.second.isFinite() && it.second >= 0.0 }
                        .sortedBy { it.first }
                    if (intra.size >= 3) intra
                    else {
                        noIntraday.value = true
                        emptyList()
                    }
                }
                else -> api.getDaily(assetId, daysN)
                    .filter { it.second.isFinite() && it.second >= 0.0 }
                    .sortedBy { it.first }
            }
        } catch (_: Exception) {
            history.value = emptyList()
            failed.value = true
        }
        loading.value = false
    }
}

class AssetDetailViewModelFactory(
    private val app: Context,
    private val assetId: String,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return AssetDetailViewModel(
            store = SettingsStore.get(app.applicationContext),
            assetId = assetId,
            historyApi = com.pouya.portfolio.feature.portfolio.HistoryChartBridge.api,
        ) as T
    }
}
