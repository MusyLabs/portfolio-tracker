package com.pouya.portfolio.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.pouya.portfolio.R
import java.util.Calendar
import java.util.Locale

/**
 * Samsung-Calendar-style Jalali date widget (v7.19+): two sizes like
 * Samsung Calendar — a compact 2x1 pill (gray circle with the Jalali day
 * number, English month name over the English weekday) and a large square
 * (v7.26 redesign: letterspaced weekday, one huge Roboto Black day number,
 * letterspaced month + year). The layout is picked from the launcher's
 * actual height, so resizing swaps the design live.
 * English/LTR only, like every other surface in the app.
 *
 * Date source: a chain tried in order — the Iranian Shamsi API
 * (api.keybit.ir), then the global Tehran wall-clock (timeapi.io, converted
 * locally), then the device clock. The result is cached in
 * SharedPreferences and the provider renders from the cache.
 *
 * Refresh triggers: an exact midnight alarm (ACTION_MIDNIGHT_TICK, via
 * AlarmManager.setExactAndAllowWhileIdle when the OS grants
 * SCHEDULE_EXACT_ALARM, else setAndAllowWhileIdle), plus the system
 * broadcasts ACTION_DATE_CHANGED / ACTION_TIME_SET / ACTION_TIME_CHANGED /
 * ACTION_TIMEZONE_CHANGED as backup. On those events the provider refreshes
 * the date DIRECTLY on its goAsync background thread (tight timeouts) instead
 * of depending on WorkManager — OEM task killers may starve workers, and
 * on 2026-10-01 the worker path silently never delivered. A 12h worker
 * additionally keeps the API cache fresh.
 *
 * The widget is always pure black (the tap-to-toggle-glass feature was
 * removed per the owner's request).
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
                if (isCacheStale(ctx)) refreshDateBlocking(ctx)
                scheduleMidnightAlarm(ctx)
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onEnabled(context: Context) {
        scheduleMidnightAlarm(context.applicationContext)
    }

    override fun onDisabled(context: Context) {
        cancelMidnightAlarm(context.applicationContext)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        // Resize: re-render with the large or small layout for the new size.
        updateOne(context.applicationContext, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_MIDNIGHT_TICK,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val pending = goAsync()
                Thread {
                    try {
                        val ctx = context.applicationContext
                        refreshDateBlocking(ctx)
                        updateAll(ctx)
                        // Re-arm for the next midnight.
                        scheduleMidnightAlarm(ctx)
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
        // Nothing per-instance to clean up (the widget is always black now).
    }

    companion object {
        const val ACTION_MIDNIGHT_TICK = "com.pouya.portfolio.widget.DATE_MIDNIGHT_TICK"
        const val PREFS = "date_widget_prefs"
        private const val TAG = "DateWidgetProvider"
        private const val KEY_JY = "cached_jy"
        private const val KEY_JM = "cached_jm"
        private const val KEY_JD = "cached_jd"
        private const val KEY_AT = "cached_at"

        /** Re-fetch when the API cache is older than this (worker runs every 12h). */
        private const val STALE_MS = 20 * 60 * 60 * 1000L

        /**
         * Refreshes the cached date synchronously on the calling
         * (background) thread: runs the [DateApi] source chain and saves
         * the winner. Called from the provider's goAsync thread on
         * date-change events and placement, so a refresh never depends on
         * WorkManager actually running. Never throws.
         */
        fun refreshDateBlocking(context: Context) {
            try {
                val d = DateApi.fetchBlocking()
                if (d != null) saveDate(context, d)
            } catch (e: Exception) {
                Log.w(TAG, "refreshDateBlocking failed: ${e.message}")
            }
        }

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
         *
         * Day-boundary guard: the API cache is a *date*, not a timestamp of
         * "which day this is". A fetch at 8 PM stays "fresh" for 20h, so
         * without this guard the widget would show yesterday's date all
         * morning. If the cached date isn't today per the device clock, the
         * day has rolled over — the local date wins. The API still serves
         * its purpose: it corrects the local computation at fetch time.
         */
        fun readDate(context: Context): JalaliDate.Date {
            val today = JalaliDate.today()
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val at = p.getLong(KEY_AT, 0L)
            if (at > 0L && System.currentTimeMillis() - at < STALE_MS) {
                val y = p.getInt(KEY_JY, 0)
                val m = p.getInt(KEY_JM, 0)
                val d = p.getInt(KEY_JD, 0)
                if (y in 1300..1500 && m in 1..12 && d in 1..31) {
                    val cached = JalaliDate.Date(y, m, d)
                    if (cached == today) return cached
                    // Cache is from before midnight — day rolled over.
                    return today
                }
            }
            return today
        }

        fun isCacheStale(context: Context): Boolean {
            val at = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_AT, 0L)
            return at == 0L || System.currentTimeMillis() - at >= STALE_MS
        }

        /**
         * Schedules an alarm for the next midnight so the widget flips to
         * the new date at exactly 00:00. Uses the exact API when the OS
         * grants SCHEDULE_EXACT_ALARM (Android 12+), otherwise the closest
         * inexact variant — the day-boundary guard in [readDate] covers any
         * residual drift. Re-armed after every tick and on every update.
         */
        fun scheduleMidnightAlarm(context: Context) {
            try {
                val ctx = context.applicationContext
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val nextMidnight = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 5)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val pi = PendingIntent.getBroadcast(
                    ctx, 0,
                    Intent(ctx, DateWidgetProvider::class.java).apply {
                        action = ACTION_MIDNIGHT_TICK
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    am.canScheduleExactAlarms()
                ) {
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, nextMidnight, pi,
                    )
                    Log.i(TAG, "exact midnight alarm set")
                } else {
                    am.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, nextMidnight, pi,
                    )
                    Log.i(TAG, "inexact midnight alarm set (exact not permitted)")
                }
            } catch (e: Exception) {
                Log.w(TAG, "scheduleMidnightAlarm failed: ${e.message}")
            }
        }

        fun cancelMidnightAlarm(context: Context) {
            try {
                val ctx = context.applicationContext
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    ctx, 0,
                    Intent(ctx, DateWidgetProvider::class.java).apply {
                        action = ACTION_MIDNIGHT_TICK
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                am.cancel(pi)
            } catch (e: Exception) {
                Log.w(TAG, "cancelMidnightAlarm failed: ${e.message}")
            }
        }

        /** English weekday name for today (device clock), e.g. "Wednesday". */
        private fun weekdayName(): String =
            try {
                java.util.Calendar.getInstance().getDisplayName(
                    java.util.Calendar.DAY_OF_WEEK,
                    java.util.Calendar.LONG,
                    Locale.US,
                ) ?: ""
            } catch (e: Exception) {
                ""
            }

        /**
         * Renders the day number as a bitmap with optical digit spacing.
         *
         * A TextView lays digits out by advance width, and Roboto's "1"
         * carries a huge right bearing — so "15" renders gappy and
         * optically off-center. Here each digit is positioned by its ink
         * bounds with a fixed gap, and the ink block is centered, which
         * matches the Samsung Calendar look.
         */
        private fun drawDayNumber(
            context: Context,
            day: Int,
            sp: Float,
            typeface: Typeface,
        ): Bitmap {
            val scaledDensity = context.resources.displayMetrics.scaledDensity
            val textSizePx = sp * scaledDensity
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                this.typeface = typeface
                color = Color.WHITE
            }
            val text = day.toString()
            val gapPx = textSizePx * 0.10f
            val bounds = Rect()
            var top = Int.MAX_VALUE
            var bottom = Int.MIN_VALUE
            val inkWidths = text.map { ch ->
                paint.getTextBounds(ch.toString(), 0, 1, bounds)
                top = minOf(top, bounds.top)
                bottom = maxOf(bottom, bounds.bottom)
                bounds.width().toFloat()
            }
            val inkH = (bottom - top).toFloat()
            val totalW = inkWidths.sum() + gapPx * (text.length - 1)
            val pad = (textSizePx * 0.05f).coerceAtLeast(2f)
            val w = (totalW + pad * 2).toInt() + 1
            val h = (inkH + pad * 2).toInt() + 1
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val baseline = pad - top + (h - 2 * pad - inkH) / 2f
            var x = pad
            text.forEachIndexed { i, ch ->
                paint.getTextBounds(ch.toString(), 0, 1, bounds)
                canvas.drawText(ch.toString(), x - bounds.left, baseline, paint)
                x += bounds.width() + gapPx
            }
            return bmp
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
            // Two sizes like Samsung Calendar: a tall widget gets the large
            // square layout, a short one the compact pill.
            val large = try {
                AppWidgetManager.getInstance(context)
                    .getAppWidgetOptions(appWidgetId)
                    .getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) >= 100
            } catch (_: Exception) {
                false
            }
            val views = RemoteViews(
                context.packageName,
                if (large) R.layout.widget_date_large else R.layout.widget_date,
            )
            // Always pure black (tap-to-toggle was removed per owner request).
            views.setViewVisibility(R.id.widget_bg, View.GONE)
            views.setInt(
                R.id.widget_content,
                "setBackgroundResource",
                R.drawable.widget_black,
            )

            val d = readDate(context)
            val wd = weekdayName()
            if (large) {
                views.setImageViewBitmap(
                    R.id.widget_date_large_day,
                    drawDayNumber(
                        context, d.day, 96f,
                        Typeface.create("sans-serif-black", Typeface.NORMAL),
                    ),
                )
                views.setTextViewText(
                    R.id.widget_date_large_month_year,
                    "${JalaliDate.monthName(d.month).uppercase(Locale.US)} ${d.year}",
                )
                views.setTextViewText(R.id.widget_date_large_weekday, wd)
            } else {
                views.setImageViewBitmap(
                    R.id.widget_date_day,
                    drawDayNumber(
                        context, d.day, 20f,
                        Typeface.create("sans-serif-medium", Typeface.NORMAL),
                    ),
                )
                views.setTextViewText(
                    R.id.widget_date_month,
                    JalaliDate.monthName(d.month).uppercase(Locale.US),
                )
                views.setTextViewText(R.id.widget_date_weekday, wd)
            }

            return views
        }
    }
}
