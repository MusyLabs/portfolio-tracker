package com.pouya.portfolio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.pouya.portfolio.MainActivity
import com.pouya.portfolio.R
import java.util.Locale

/**
 * Zen minimal Jalali date widget (v7.5): one huge thin day number, the
 * English month name letterspaced, the year. English/LTR only, like every
 * other surface in the app.
 *
 * Battery contract: NEVER touches the network. The date is computed purely
 * from the device clock via [JalaliDate] — a local, dependency-free
 * conversion. Refresh happens on:
 *  - onUpdate (placement / resize),
 *  - ACTION_DATE_CHANGED (midnight rollover),
 *  - ACTION_TIME_CHANGED / ACTION_TIMEZONE_CHANGED (clock or zone edits).
 * No periodic worker, no timers: the system tells us exactly when the date
 * could have changed.
 *
 * Tap the body to open the app.
 */
class DateWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        Thread {
            try {
                val ctx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(ctx)
                for (id in appWidgetIds) {
                    mgr.updateAppWidget(id, renderViews(ctx, id))
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_REFRESH -> {
                val pending = goAsync()
                Thread {
                    try {
                        updateAll(context.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }.start()
                return
            }
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.DATE_REFRESH"

        /** Re-render every Date instance. Fire-and-forget on a background thread. */
        fun updateAll(context: Context) {
            val ctx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(
                ComponentName(ctx, DateWidgetProvider::class.java),
            )
            for (id in ids) mgr.updateAppWidget(id, renderViews(ctx, id))
        }

        private fun renderViews(context: Context, appWidgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_date)
            // Option B glass: blurred-wallpaper background (or faux fallback).
            WidgetGlass.applyBackground(context, views, appWidgetId)

            val d = JalaliDate.today()
            views.setTextViewText(
                R.id.widget_date_day,
                d.day.toString(),
            )
            views.setTextViewText(
                R.id.widget_date_month,
                JalaliDate.monthName(d.month).uppercase(Locale.US),
            )
            views.setTextViewText(
                R.id.widget_date_year,
                d.year.toString(),
            )

            // Tap the body to open the app.
            val open = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val openPi = PendingIntent.getActivity(
                context, appWidgetId, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_date_root, openPi)

            return views
        }
    }
}
