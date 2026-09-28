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
            }
            Result.success()
        } catch (_: Exception) {
            Result.success()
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
