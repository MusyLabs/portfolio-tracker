package com.pouya.portfolio.feature.portfolio

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.langOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.core.ui.TxRecord
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.core.ui.UiAsset
import com.pouya.portfolio.core.util.CurrencyConverter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class Holding(
    val asset: UiAsset,
    val amount: Double,
    val valueBase: Double?,
    val share: Double,
    val pnlBase: Double?,
)

data class TxUi(
    val record: TxRecord,
    val asset: UiAsset,
    val priceBase: Double?,
)

data class PortfolioUiState(
    val lang: Lang = Lang.FA,
    val base: String = "EUR",
    val usdToIrt: Double = 0.0,
    val eurToUsd: Double = 0.0,
    val totalBase: Double = 0.0,
    val hasPricedValue: Boolean = false,
    val pnlBase: Double? = null,
    val pnlPct: Double? = null,
    val holdings: List<Holding> = emptyList(),
    val txs: List<TxUi> = emptyList(),
)

/**
 * Portfolio state derived from transactions + market cache + base currency.
 * Manual ViewModel factory, no Hilt.
 */
class PortfolioViewModel(val store: SettingsStore) : ViewModel() {

    val state: StateFlow<PortfolioUiState> = combine(
        store.txs,
        store.snapshot,
        store.baseCurrency,
        store.lang,
        store.usdToIrt,
        store.eurToUsd,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val txs = args[0] as List<TxRecord>
        val snapshot = args[1] as com.pouya.portfolio.core.ui.Snapshot?
        val base = args[2] as String
        val langCode = args[3] as String
        val usdToIrt = args[4] as Double
        val eurToUsd = args[5] as Double
        val lang = langOf(langCode)
        val quotes = snapshot?.quotes.orEmpty().associateBy { it.id }
        val snapU2i = snapshot?.usdToIrt?.takeIf { it > 0 } ?: usdToIrt
        val snapE2u = snapshot?.eurToUsd?.takeIf { it > 0 } ?: eurToUsd

        fun toBase(usd: Double): Double =
            CurrencyConverter.convert(usd, "USD", base, snapU2i, snapE2u)

        val net = LinkedHashMap<String, Double>()
        val netCostUsd = HashMap<String, Double>()
        val priced = HashSet<String>()
        txs.forEach { t ->
            val sign = if (t.type == TxType.BUY) 1.0 else -1.0
            net[t.assetId] = (net[t.assetId] ?: 0.0) + sign * t.amount
            val tPrice = t.priceUsd?.takeIf { it > 0.0 }
            if (tPrice != null) {
                netCostUsd[t.assetId] = (netCostUsd[t.assetId] ?: 0.0) + sign * t.amount * tPrice
                priced.add(t.assetId)
            }
        }

        var totalUsd = 0.0
        var pricedValueUsd = 0.0
        var totalCostUsd = 0.0
        var anyPricedValue = false
        val holdings = ArrayList<Holding>()
        net.forEach { (id, amount) ->
            if (amount <= 1e-9) return@forEach
            val asset = Assets.byId[id] ?: return@forEach
            // effectiveUsd: falls back to the direct IRT quote for Iran-priced
            // assets (ayar) whose priceUsd is 0 — share/value stop showing 0%.
            val priceUsd = quotes[id]?.effectiveUsd(snapU2i)
            val valueUsd = priceUsd?.takeIf { it > 0.0 }?.let { amount * it }
            if (valueUsd != null) totalUsd += valueUsd
            val cost = netCostUsd[id]
            val pnlUsd = if (valueUsd != null && id in priced && cost != null) {
                anyPricedValue = true
                pricedValueUsd += valueUsd
                totalCostUsd += cost
                valueUsd - cost
            } else {
                null
            }
            holdings.add(
                Holding(
                    asset = asset,
                    amount = amount,
                    valueBase = valueUsd?.let { toBase(it) },
                    share = 0.0,
                    pnlBase = pnlUsd?.let { toBase(it) },
                ),
            )
        }
        val totalBase = toBase(totalUsd)
        val withShare = holdings.map { h ->
            val v = h.valueBase
            h.copy(share = if (v != null && totalBase > 0) v / totalBase else 0.0)
        }.sortedByDescending { it.valueBase ?: -1.0 }

        // PnL covers ONLY holdings with a recorded cost basis. The old
        // totalUsd - totalCostUsd counted the full value of cost-less
        // holdings (gold 18K) as profit: +4,637,367,670 toman "today".
        val pnlBase = if (anyPricedValue) toBase(pricedValueUsd - totalCostUsd) else null
        val pnlPct = if (anyPricedValue && totalCostUsd != 0.0) {
            (pricedValueUsd - totalCostUsd) / totalCostUsd * 100.0
        } else {
            null
        }

        val txUi = txs.mapNotNull { t ->
            val asset = Assets.byId[t.assetId] ?: return@mapNotNull null
            TxUi(t, asset, t.priceUsd?.let { toBase(it) })
        }

        PortfolioUiState(
            lang = lang,
            base = base,
            usdToIrt = snapU2i,
            eurToUsd = snapE2u,
            totalBase = totalBase,
            hasPricedValue = anyPricedValue,
            pnlBase = pnlBase,
            pnlPct = pnlPct,
            holdings = withShare,
            txs = txUi,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PortfolioUiState())

    fun deleteTx(id: String) {
        viewModelScope.launch { store.deleteTx(id) }
    }

    private val refreshing = MutableStateFlow(false)

    /** Real pull-to-refresh state: true from job start until it completes/fails. */
    val isRefreshing: StateFlow<Boolean> = refreshing.asStateFlow()

    /**
     * Pull-to-refresh entry point: the same market refresh path as the
     * Market screen (fetch → save snapshot → rates). Null result (offline)
     * keeps the cache. The indicator starts when the job starts and ends
     * when it completes or fails — never a timed spinner.
     */
    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                val fresh = MarketRegistry.fetcher?.invoke()
                if (fresh != null) {
                    store.saveSnapshot(fresh)
                    store.setRates(fresh.usdToIrt, fresh.eurToUsd)
                }
            } catch (_: Exception) {
                // keep the cache; the indicator still ends crisply
            } finally {
                refreshing.value = false
            }
        }
    }
}

@Suppress("UNCHECKED_CAST")
class PortfolioViewModelFactory(private val app: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return PortfolioViewModel(SettingsStore.get(app.applicationContext)) as T
    }
}
