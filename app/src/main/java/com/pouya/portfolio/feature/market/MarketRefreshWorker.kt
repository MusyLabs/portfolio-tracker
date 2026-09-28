package com.pouya.portfolio.feature.market

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import com.pouya.portfolio.widget.AssetWidgetProvider
import com.pouya.portfolio.widget.BalanceWidgetProvider
import com.pouya.portfolio.widget.MultiAssetWidgetProvider
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.data.PortfolioHistoryUnits
import com.pouya.portfolio.data.PortfolioIntradayCache
import com.pouya.portfolio.data.buildPortfolio1d
import com.pouya.portfolio.data.HistoryApi
import com.pouya.portfolio.feature.portfolio.HistoryChartBridge
import com.pouya.portfolio.data.HistoryPrefetch
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Background market refresh. Runs every 15 minutes on a connected network.
 * No polling from the UI: screens only read the DataStore cache plus manual
 * pull-to-refresh. Null fetch result (offline) keeps the cache and succeeds.
 */
class MarketRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val snapshot = MarketRegistry.fetcher?.invoke()
            if (snapshot != null) {
                val store = SettingsStore.get(applicationContext)
                store.saveSnapshot(snapshot)
                store.setRates(snapshot.usdToIrt, snapshot.eurToUsd)
                // Fresh data landed (the fetcher also wrote the widget
                // cache) — re-render all widget families now so they never
                // show a price older than the 30-minute WidgetRefreshWorker
                // pass.
                runCatching {
                    AssetWidgetProvider.updateAll(applicationContext)
                }
                runCatching {
                    MultiAssetWidgetProvider.updateAll(applicationContext)
                }
                runCatching {
                    BalanceWidgetProvider.updateAll(applicationContext)
                }
                // Warm the 1M history cache (gap-fill only, bounded, best
                // effort) so the next chart open paints instantly and the
                // next refresh's daily pct overlay has local data.
                runCatching {
                    HistoryPrefetch.run()
                }
                // Refresh the cached 24h portfolio series (v7.6) from the
                // same per-asset intraday sources as the on-screen 1D
                // chart — the balance widget renders this with zero
                // networking of its own.
                runCatching {
                    refreshPortfolio1dCache(applicationContext, snapshot)
                }
                // Low-priority 1W/1Y warm-up for held assets (v7.6):
                // fire-and-forget, chained AFTER the 1M pass above so it
                // never delays live prices or the 1M paint. No new
                // timers/workers — rides this existing refresh.
                HistoryPrefetch.launchHoldingsRanges(applicationContext)
            }
            Result.success()
        } catch (_: Exception) {
            Result.success()
        }
    }

    /**
     * Rebuilds the on-disk 24h portfolio series for every display currency
     * (v7.6): per-holding intraday histories via [HistoryApi.getIntraday24h]
     * (mem-cached, real ticks — Binance 1h / Yahoo 5m / tgju today tape),
     * merged with the shared [buildPortfolio1d] math (historical FX per
     * point, live-total anchor). Written to [PortfolioIntradayCache] for
     * the balance widget's zero-network render. Best effort: any failure
     * keeps the previous cache; a holding with no intraday source skips
     * the write for that currency rather than faking a partial portfolio.
     */
    private suspend fun refreshPortfolio1dCache(
        ctx: Context,
        snapshot: com.pouya.portfolio.core.ui.Snapshot,
    ) {
        val store = SettingsStore.get(ctx)
        val txs = store.txs.first()
        val net = LinkedHashMap<String, Double>()
        txs.forEach { t ->
            val sign = if (t.type == TxType.BUY) 1.0 else -1.0
            net[t.assetId] = (net[t.assetId] ?: 0.0) + sign * t.amount
        }
        val api: HistoryApi = HistoryChartBridge.api ?: return
        val quotes = snapshot.quotes.associateBy { it.id }
        val u2i = snapshot.usdToIrt.takeIf { it > 0.0 }
            ?: store.usdToIrt.first().takeIf { it > 0.0 } ?: return
        // Direct Iranian eur/toman of the snapshot (price_eur), not the
        // global cross-rate — same leg the charts use.
        val e2i = quotes["eur"]?.irtPrice?.takeIf { it > 0.0 }
            ?: snapshot.eurToUsd.takeIf { it > 0.0 }?.let { it * u2i }
            ?: 0.0
        for (base in listOf("USD", "EUR", "IRT")) {
            val holdings = net
                .filter { it.value > 1e-9 && quotes.containsKey(it.key) }
                .map { it.key to it.value }
            if (holdings.isEmpty()) {
                PortfolioIntradayCache.write(ctx, base, emptyList())
                continue
            }
            // Live total in this base (same valuation math as the header).
            var sumUsd = 0.0
            var sumToman = 0.0
            for ((id, amt) in holdings) {
                val q = quotes[id] ?: continue
                if (PortfolioHistoryUnits.isToman(id)) {
                    val p = q.irtPrice?.takeIf { it > 0.0 }
                        ?: q.effectiveUsd(u2i)?.let { it * u2i }
                        ?: continue
                    sumToman += amt * p
                } else {
                    val p = q.effectiveUsd(u2i) ?: continue
                    sumUsd += amt * p
                }
            }
            val liveTotal = PortfolioHistoryUnits.toBaseAtTime(
                ts = System.currentTimeMillis(),
                sumUsd = sumUsd,
                sumToman = sumToman,
                base = base,
                usdTomanSeries = emptyList(),
                eurIrtSeries = emptyList(),
                todayUsdToIrt = u2i,
                todayEurToIrt = e2i,
            ) ?: 0.0
            val (series, missing) = buildPortfolio1d(
                holdings = holdings,
                base = base,
                todayUsdToIrt = u2i,
                todayEurToIrt = e2i,
                liveTotalBase = liveTotal,
                intradayOf = { id -> runCatching { api.getIntraday24h(id) }.getOrDefault(emptyList()) },
                fxOf = { id, d -> runCatching { api.getDailyMaxCached(id, d) }.getOrDefault(emptyList()) },
            )
            // A missing holding means the series would understate the
            // portfolio — keep the previous cache (honest) instead.
            if (missing.isEmpty() && series.size >= 2) {
                PortfolioIntradayCache.write(ctx, base, series)
            }
        }
    }

    companion object {
        private const val UNIQUE_NAME = "market-refresh-15m"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MarketRefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
