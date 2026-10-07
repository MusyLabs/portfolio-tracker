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

    /**
     * Bottom-corner radius (bitmap px) for a full-bleed chart so it follows
     * the card's rounded corners instead of painting square into them.
     *
     * The card radius is 28dp ([R.dimen.widget_corner_radius]); the chart
     * bitmap is [bitmapWidth] px wide and fills the widget width, so the
     * radius in bitmap space scales with the launcher's actual widget size.
     * A fixed guess (e.g. 96px) over-cuts wide widgets and visibly slices
     * the line — hence computed per instance here.
     */
    fun chartCornerRadiusPx(context: Context, appWidgetId: Int, bitmapWidth: Int): Float {
        val widthDp = try {
            val opts = AppWidgetManager.getInstance(context)
                .getAppWidgetOptions(appWidgetId)
            opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
                .takeIf { it >= 60 }
                ?: opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                    .takeIf { it >= 60 }
                ?: 180
        } catch (_: Exception) {
            180
        }
        return 28f * bitmapWidth / widthDp
    }
}
