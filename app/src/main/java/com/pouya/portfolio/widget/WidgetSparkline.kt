package com.pouya.portfolio.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.pouya.portfolio.data.HistoryDiskCache

/**
 * Shared sparkline renderer for the Monolith widget family (v7.12).
 *
 * Battery contract: zero networking. [readIntraday] is a pure local read
 * of the HistoryDiskCache intraday series written by the app's refresh
 * path (the same series the in-app 1D chart uses). A missing or stale
 * series yields an empty list — the widget hides the chart, never fakes one.
 */
object WidgetSparkline {

    /** Series older than this are treated as stale (chart hidden). */
    private const val MAX_AGE_MS = 48L * 3_600_000L

    /**
     * Max plotted points. Dense 24h tick series are bucket-averaged down to
     * this so the sparkline stays readable at small widget sizes instead of
     * collapsing into visual noise. Shape is preserved; only density drops.
     */
    private const val MAX_POINTS = 48

    /**
     * Thin monochrome sparkline on a transparent bitmap.
     *
     * Robust normalization: the min/max come from the 5th/95th
     * percentiles, so a single poisoned point can no longer pin the
     * whole line to an edge. A genuinely flat series draws centered.
     *
     * @param bottomCornerRadius when > 0, the canvas is clipped to
     * rounded bottom corners (px, in bitmap space) so a full-bleed
     * chart follows the card's rounded shape instead of painting
     * square into the rounded corners.
     */
    fun draw(values: List<Double>, w: Int, h: Int, bottomCornerRadius: Float = 0f): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val finite = values.filter { it.isFinite() }
        if (finite.size < 2) return bmp
        val sorted = finite.sorted()
        // Percentile-based range: immune to single outliers.
        fun pct(p: Double): Double {
            val idx = (p * (sorted.size - 1)).toInt().coerceIn(0, sorted.size - 1)
            return sorted[idx]
        }
        var lo = pct(0.05)
        var hi = pct(0.95)
        if (!(hi > lo)) {
            // Flat series: center the line instead of pinning it to an edge.
            lo = finite.first() - 1.0
            hi = finite.first() + 1.0
            if (!(hi > lo)) { lo = -1.0; hi = 1.0 }
        }
        // Edge-to-edge chart (v7.16): minimal padding so the line nearly
        // touches the chart area edges. Kept > strokeWidth/2 so the
        // 3.5px stroke never clips.
        val padX = 3f
        val padY = 5f
        val path = Path()
        // Downsample for readability: bucket-average dense series to
        // MAX_POINTS. Normalization above still uses the full series.
        val points = if (finite.size > MAX_POINTS) {
            val bucket = finite.size.toDouble() / MAX_POINTS
            List(MAX_POINTS) { b ->
                val from = (b * bucket).toInt()
                val to = ((b + 1) * bucket).toInt().coerceAtMost(finite.size)
                finite.subList(from, to).average()
            }
        } else {
            finite
        }
        points.forEachIndexed { i, v ->
            val c = v.coerceIn(lo, hi)
            val x = padX + i * (w - 2 * padX) / (points.size - 1)
            val y = (h - padY - ((c - lo) / (hi - lo)) * (h - 2 * padY)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val canvas = Canvas(bmp)
        if (bottomCornerRadius > 0f) {
            // Rounded bottom corners (card radius ~28dp ≈ 96px on a
            // 600px-wide bitmap at typical 2x2 widget scale).
            val r = bottomCornerRadius
            canvas.clipPath(
                Path().apply {
                    addRoundRect(
                        0f, 0f, w.toFloat(), h.toFloat(),
                        floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r),
                        Path.Direction.CW,
                    )
                },
            )
        }
        // Subtle fill under the line: vertical fade, line color at low alpha.
        val fill = Path(path).apply {
            lineTo(w - padX, h.toFloat())
            lineTo(padX, h.toFloat())
            close()
        }
        val fillPaint = Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = true
            shader = android.graphics.LinearGradient(
                0f, padY, 0f, h.toFloat(),
                Color.parseColor("#40FFFFFF"),
                Color.parseColor("#00FFFFFF"),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(fill, fillPaint)
        // One thin monochrome line on top.
        canvas.drawPath(
            path,
            Paint().apply {
                color = Color.parseColor("#D9FFFFFF")
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                isAntiAlias = true
            },
        )
        return bmp
    }

    /**
     * Per-asset 24h intraday values from the local HistoryDiskCache
     * (key "intraday:<id>", same entry the in-app 1D chart reads).
     * Empty when missing/stale — the caller hides the chart.
     */
    fun readIntraday(context: Context, assetId: String): List<Double> {
        val id = assetId.lowercase()
        // Mirrors HistoryApi's intraday cache key (ayar is versioned).
        val key = if (id == "ayar") "intraday:ayar_v2" else "intraday:$id"
        return try {
            val (ts, series) = HistoryDiskCache(context).getWithTs(key, 0)
            if (series.size < 2) return emptyList()
            if (ts > 0 && System.currentTimeMillis() - ts > MAX_AGE_MS) return emptyList()
            series.map { it.second }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
