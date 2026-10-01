package com.pouya.portfolio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.pouya.portfolio.R
import java.util.Locale

/**
 * Zen minimal Jalali date widget (v7.5): one huge thin day number, the
 * English month name letterspaced, the year. English/LTR only, like every
 * other surface in the app.
 *
 * Date source: the authoritative Jalali date is fetched from an Iranian
 * time source (api.keybit.ir — free Iranian Shamsi API) by
 * [DateRefreshWorker] (one tiny GET every 12h) and cached in
 * SharedPreferences. The provider renders from the cache and never
 * touches the network itself; when the cache is missing or stale it
 * falls back to the local [JalaliDate] computation, so the widget can
 * never show a blank or wrong date.
 *
 * Refresh triggers: onUpdate (placement/resize), ACTION_DATE_CHANGED
 * (midnight rollover), ACTION_TIME_CHANGED / ACTION_TIMEZONE_CHANGED.
 * No periodic worker, no timers: the system tells us exactly when the
 * date could have changed, and the 12h worker keeps the API cache fresh.
 *
 * Tap the body to toggle between liquid glass and pure black.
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
                if (isCacheStale(ctx)) DateRefreshWorker.fetchOnce(ctx)
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_SET,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val pending = goAsync()
                Thread {
                    try {
                        val ctx = context.applicationContext
                        DateRefreshWorker.fetchOnce(ctx)
                        updateAll(ctx)
                    } finally {
                        pending.finish()
                    }
                }.start()
                return
            }
            ACTION_TOGGLE_STYLE -> {
                val id = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID,
                )
                if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
                val pending = goAsync()
                Thread {
                    try {
                        val ctx = context.applicationContext
                        setBlackStyle(ctx, id, !isBlackStyle(ctx, id))
                        updateOne(ctx, id)
                    } finally {
                        pending.finish()
                    }
                }.start()
                return
            }
        }
        super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        appWidgetIds.forEach { ed.remove(KEY_BLACK_PREFIX + it) }
        ed.apply()
    }

    companion object {
        const val ACTION_TOGGLE_STYLE = "com.pouya.portfolio.widget.DATE_TOGGLE_STYLE"
        const val PREFS = "date_widget_prefs"
        private const val KEY_JY = "cached_jy"
        private const val KEY_JM = "cached_jm"
        private const val KEY_JD = "cached_jd"
        private const val KEY_AT = "cached_at"
        private const val KEY_BLACK_PREFIX = "black_"

        /** Re-fetch when the API cache is older than this (worker runs every 12h). */
        private const val STALE_MS = 20 * 60 * 60 * 1000L

        fun saveDate(context: Context, d: JalaliDate.Date) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_JY, d.year)
                .putInt(KEY_JM, d.month)
                .putInt(KEY_JD, d.day)
                .putLong(KEY_AT, System.currentTimeMillis())
                .apply()
        }

        /**
         * The cached API date when fresh; otherwise the local computation.
         * Never blank, never throws.
         */
        fun readDate(context: Context): JalaliDate.Date {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val at = p.getLong(KEY_AT, 0L)
            if (at > 0L && System.currentTimeMillis() - at < STALE_MS) {
                val y = p.getInt(KEY_JY, 0)
                val m = p.getInt(KEY_JM, 0)
                val d = p.getInt(KEY_JD, 0)
                if (y in 1300..1500 && m in 1..12 && d in 1..31) {
                    return JalaliDate.Date(y, m, d)
                }
            }
            return JalaliDate.today()
        }

        fun isCacheStale(context: Context): Boolean {
            val at = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_AT, 0L)
            return at == 0L || System.currentTimeMillis() - at >= STALE_MS
        }

        fun isBlackStyle(context: Context, appWidgetId: Int): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BLACK_PREFIX + appWidgetId, false)

        fun setBlackStyle(context: Context, appWidgetId: Int, black: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BLACK_PREFIX + appWidgetId, black)
                .apply()
        }

        /** Re-render every Date instance. Fire-and-forget on a background thread. */
        fun updateAll(context: Context) {
            val ctx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(
                ComponentName(ctx, DateWidgetProvider::class.java),
            )
            for (id in ids) mgr.updateAppWidget(id, renderViews(ctx, id))
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            val ctx = context.applicationContext
            AppWidgetManager.getInstance(ctx)
                .updateAppWidget(appWidgetId, renderViews(ctx, appWidgetId))
        }

        private fun renderViews(context: Context, appWidgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_date)
            if (isBlackStyle(context, appWidgetId)) {
                views.setViewVisibility(R.id.widget_bg, View.GONE)
                views.setInt(
                    R.id.widget_content,
                    "setBackgroundResource",
                    R.drawable.widget_black,
                )
            } else {
                // Option B glass: blurred-wallpaper background (or faux fallback).
                WidgetGlass.applyBackground(context, views, appWidgetId)
            }

            val d = readDate(context)
            views.setTextViewText(R.id.widget_date_day, d.day.toString())
            views.setTextViewText(
                R.id.widget_date_month,
                JalaliDate.monthName(d.month).uppercase(Locale.US),
            )
            views.setTextViewText(R.id.widget_date_year, d.year.toString())

            // Tap the body to toggle glass <-> pure black.
            val toggle = Intent(context, DateWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_STYLE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val togglePi = PendingIntent.getBroadcast(
                context, appWidgetId, toggle,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_date_root, togglePi)

            return views
        }
    }
}
