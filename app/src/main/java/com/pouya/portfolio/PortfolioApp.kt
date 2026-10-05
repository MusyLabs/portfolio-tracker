package com.pouya.portfolio

import android.app.Application
import com.pouya.portfolio.core.ui.HistoryProvider
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.data.HistoryPrefetch
import com.pouya.portfolio.data.RealHistoryApi
import com.pouya.portfolio.data.RealMarketFetcher
import com.pouya.portfolio.feature.portfolio.HistoryChartBridge
import com.pouya.portfolio.widget.WidgetAssetRefreshWorker
import com.pouya.portfolio.widget.DateRefreshWorker
import com.pouya.portfolio.widget.WidgetRefreshWorker

class PortfolioApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val ctx = applicationContext
        // Production fetcher: BrsApi (embedded key) + TSE best-effort + Yahoo;
        // null = offline keeps cache.
        MarketRegistry.fetcher = { RealMarketFetcher.fetch(ctx) }
        // Daily history for charts (Binance → CoinGecko, Frankfurter, Yahoo).
        try {
            HistoryChartBridge.api = RealHistoryApi.make(ctx = ctx)
        } catch (_: Exception) {
            HistoryChartBridge.api = null
        }
        // HistoryProvider for MarketRegistry: cache-first reads feed the
        // daily-archive 24h % overlay and the 1M cache warm-up. Wired from
        // the same api instance the charts use.
        try {
            MarketRegistry.history = HistoryChartBridge.api?.let { api ->
                object : HistoryProvider {
                    override suspend fun getDaily(assetId: String, days: Int) =
                        api.getDaily(assetId, days)

                    override suspend fun getDailyCached(assetId: String, days: Int) =
                        api.getDailyCached(assetId, days)

                    override suspend fun refreshDaily(assetId: String, days: Int) =
                        api.refreshDaily(assetId, days)

                    override suspend fun getIntraday24h(assetId: String) =
                        api.getIntraday24h(assetId)
                }
            }
        } catch (_: Exception) {
            MarketRegistry.history = null
        }
        // Warm the 1M history cache in the background (gap-fill only) so
        // the first chart open paints instantly; the low-priority 1W/1Y
        // pass for held assets follows once 1M is warm.
        HistoryPrefetch.launch(ctx)
        try {
            WidgetRefreshWorker.schedule(ctx)
        } catch (_: Exception) {
            // first launch without WorkManager init must not crash the app
        }
        try {
            DateRefreshWorker.schedule(ctx)
        } catch (_: Exception) {
            // first launch without WorkManager init must not crash the app
        }
        try {
            // Hourly refresh for widget assets only (replaces the old 15-min
            // full-market refresh — lighter on battery, exactly the assets on
            // the home screen).
            WidgetAssetRefreshWorker.schedule(ctx)
        } catch (_: Exception) {
            // first launch without WorkManager init must not crash the app
        }
    }
}
