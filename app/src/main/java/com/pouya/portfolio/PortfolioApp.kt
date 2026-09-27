package com.pouya.portfolio

import android.app.Application
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.data.RealHistoryApi
import com.pouya.portfolio.data.RealMarketFetcher
import com.pouya.portfolio.feature.portfolio.HistoryChartBridge
import com.pouya.portfolio.feature.market.MarketRefreshWorker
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
        try {
            WidgetRefreshWorker.schedule(ctx)
        } catch (_: Exception) {
            // first launch without WorkManager init must not crash the app
        }
        try {
            MarketRefreshWorker.schedule(ctx)
        } catch (_: Exception) {
            // first launch without WorkManager init must not crash the app
        }
    }
}
