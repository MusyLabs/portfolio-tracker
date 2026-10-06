package com.pouya.portfolio.widget

import android.appwidget.AppWidgetManager
import android.content.Context

/**
 * Size-bucket detection for the Monolith widget family (v7.12).
 *
 * Each widget ships two layouts — full and compact — and picks one from
 * the launcher's actual size via [AppWidgetManager.getAppWidgetOptions].
 * Compact = roughly one cell tall (< 80dp): the chart is dropped and the
 * row/number density reduced. Called from onUpdate and
 * onAppWidgetOptionsChanged so a resize re-renders immediately.
 */
object WidgetSizes {

    /** Below this max-height (dp) the widget renders its compact layout. */
    private const val COMPACT_MAX_HEIGHT_DP = 80

    fun isCompact(context: Context, appWidgetId: Int): Boolean {
        return try {
            val opts = AppWidgetManager.getInstance(context)
                .getAppWidgetOptions(appWidgetId)
            opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) < COMPACT_MAX_HEIGHT_DP
        } catch (_: Exception) {
            false
        }
    }
}
