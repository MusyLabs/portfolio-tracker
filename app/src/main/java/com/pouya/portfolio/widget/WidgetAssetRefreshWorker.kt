package com.pouya.portfolio.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.Snapshot
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.data.HistoryApi
import com.pouya.portfolio.data.PortfolioHistoryUnits
import com.pouya.portfolio.data.PortfolioIntradayCache
import com.pouya.portfolio.data.RealMarketFetcher
import com.pouya.portfolio.data.buildPortfolio1d
import com.pouya.portfolio.feature.portfolio.HistoryChartBridge
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Hourly refresh for WIDGET assets only (not the whole market).
 *
 * Collects every asset currently shown on a widget — single-asset widget
 * instances, the multi-asset strip's fixed set, and all portfolio holdings
 * (the balance widget needs them) — then runs a scoped [RealMarketFetcher]
 * fetch for exactly those assets. The snapshot merge in [SettingsStore]
 * keeps every other asset's last quote, and the widget cache is updated
 * without wiping the rest, so non-widget assets are simply untouched.
 *
 * Why scoped: a full fetch every 15 minutes was ~15-20 HTTP calls for assets
 * nobody watches. This is ~5 calls/hour for the assets on the home screen —
 * the battery-friendly path Pouya asked for. The in-app Market screen still
 * refreshes on open / pull-to-refresh for everything else.
 */
class WidgetAssetRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val ctx = applicationContext
            // Tap-to-refresh passes its asset ids; the hourly tick collects
            // every widget's assets.
            val ids = inputData.getStringArray(KEY_ASSET_IDS)?.toSet()
                ?: widgetAssetIds(ctx)
            if (ids.isNotEmpty()) {
                val snapshot = RealMarketFetcher.fetch(ctx, ids)
                if (snapshot != null) {
                    val store = SettingsStore.get(ctx)
                    // Merges: only the fetched assets' quotes are replaced,
                    // rates are preserved when the fetch produced none.
                    store.saveSnapshot(snapshot)
                    store.setRates(snapshot.usdToIrt, snapshot.eurToUsd)
                    // fetch() already wrote the widget cache (scoped, without
                    // wiping other assets) — re-render every widget family.
                    runCatching { AssetWidgetProvider.updateAll(ctx) }
                    runCatching { MultiAssetWidgetProvider.updateAll(ctx) }
                    runCatching { BalanceWidgetProvider.updateAll(ctx) }
                    // Keep the balance widget's 24h sparkline fresh (moved
                    // from the old 15-min MarketRefreshWorker).
                    runCatching { refreshPortfolio1dCache(ctx, snapshot) }
                }
            }
            Result.success()
        } catch (_: Exception) {
            // Never fail loudly — the next hourly tick retries.
            Result.success()
        }
    }

    companion object {
        private const val UNIQUE_NAME = "widget-asset-refresh-hourly"
        private const val KEY_ASSET_IDS = "asset_ids"

        /**
         * One-time request, e.g. for tap-to-refresh. When [assetIds] is given
         * only those assets are refreshed; otherwise every widget's assets.
         */
        fun oneTimeRequest(vararg assetIds: String): OneTimeWorkRequest {
            val builder = OneTimeWorkRequestBuilder<WidgetAssetRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
            if (assetIds.isNotEmpty()) {
                builder.setInputData(workDataOf(KEY_ASSET_IDS to arrayOf(*assetIds)))
            }
            return builder.build()
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetAssetRefreshWorker>(1, TimeUnit.HOURS)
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

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_NAME)
        }

        /**
         * Every asset id currently displayed on any widget: single-asset
         * widget instances, the multi-asset strip, and all portfolio
         * holdings (for the balance widget's total).
         */
        private suspend fun widgetAssetIds(ctx: Context): Set<String> {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mutableSetOf<String>()
            for (appWidgetId in mgr.getAppWidgetIds(
                ComponentName(ctx, AssetWidgetProvider::class.java),
            )) {
                runCatching { AssetWidgetProvider.loadAssetId(ctx, appWidgetId) }
                    .getOrNull()?.let { ids.add(it) }
            }
            if (mgr.getAppWidgetIds(
                    ComponentName(ctx, MultiAssetWidgetProvider::class.java),
                ).isNotEmpty()
            ) {
                ids.addAll(MultiAssetWidgetProvider.ASSET_IDS)
            }
            if (mgr.getAppWidgetIds(
                    ComponentName(ctx, BalanceWidgetProvider::class.java),
                ).isNotEmpty()
            ) {
                val txs = runCatching { SettingsStore.get(ctx).txs.first() }
                    .getOrDefault(emptyList())
                ids.addAll(txs.map { it.assetId })
            }
            return ids
        }

        /**
         * Rebuilds the on-disk 24h portfolio series for every display currency
         * from the same per-asset intraday sources as the on-screen 1D chart —
         * the balance widget renders this with zero networking of its own.
         * (Moved from the retired 15-min MarketRefreshWorker.)
         */
        private suspend fun refreshPortfolio1dCache(
            ctx: Context,
            snapshot: Snapshot,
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
                if (missing.isEmpty() && series.size >= 2) {
                    PortfolioIntradayCache.write(ctx, base, series)
                }
            }
        }
    }
}
