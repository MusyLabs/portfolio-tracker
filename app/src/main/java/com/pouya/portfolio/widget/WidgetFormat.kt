package com.pouya.portfolio.widget

import android.content.SharedPreferences
import java.util.Locale

/**
 * Shared widget-side formatting (v7.4).
 *
 * - Prices are RAW numbers only: no currency symbols, no Persian digits or
 *   separators — the currency lives in the widget's corner label
 *   (user rule 2026-09-29).
 * - 24h % is read per selected currency (`pct24_<id>_<USD|EUR|IRT>`,
 *   written by the app's refresh path with historical-FX math); falls back
 *   to the legacy single `pct24_<id>` key when the per-currency value is
 *   missing so old caches never blank the widget.
 */
object WidgetFormat {

    fun pctForCurrency(cache: SharedPreferences, assetId: String, base: String): Double? {
        val cur = base.uppercase(Locale.US)
        cache.getString("pct24_${assetId}_$cur", null)?.toDoubleOrNull()?.let { return it }
        return cache.getString("pct24_$assetId", null)?.toDoubleOrNull()
    }
}
