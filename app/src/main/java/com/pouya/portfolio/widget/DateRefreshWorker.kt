package com.pouya.portfolio.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Keeps the date widget's cached Jalali date fresh via the [DateApi]
 * source chain (Iranian Shamsi API -> global Tehran wall-clock -> local).
 * One tiny GET every 12h — negligible data and battery. Failures are
 * swallowed (always [Result.success]): the chain always ends at the local
 * computation, so a dead API can never blank or corrupt the widget.
 */
class DateRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        try {
            val d = DateApi.fetch()
            if (d != null) {
                DateWidgetProvider.saveDate(applicationContext, d)
                DateWidgetProvider.updateAll(applicationContext)
            }
        } catch (_: Exception) {
            // Fallback covers it; never retry aggressively on a date fetch.
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_PERIODIC = "date_widget_refresh"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DateRefreshWorker>(12, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
