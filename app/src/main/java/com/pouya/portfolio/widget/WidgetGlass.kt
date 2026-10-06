package com.pouya.portfolio.widget

import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.View
import android.widget.RemoteViews
import com.pouya.portfolio.R
import kotlin.math.max

/**
 * Option B wallpaper-blur glass (v7.4): the widget background is the user's
 * actual wallpaper, blurred — real iOS-style liquid glass.
 *
 * RemoteViews cannot blur live, so the blur is baked into a small bitmap on
 * the shared render path and set on a background ImageView; the existing
 * glass chrome (top sheen, rim light, edge stroke) composites on top of it.
 *
 * Battery contract (matches the widget rule — no networking, cache only):
 * - The wallpaper is read LOCALLY via WallpaperManager; nothing hits the
 *   network.
 * - The wallpaper is NEVER decoded at full resolution: it is sampled down to
 *   roughly the widget's pixel size (capped at 256px) before blurring, so the
 *   whole operation is a few tens of ms.
 * - The result is cached in memory per widget size; it is recomputed only on
 *   first render or when the wallpaper actually changes
 *   ([WallpaperChangedReceiver] → [invalidate]), never on a timer.
 * - Live wallpapers (and any read failure) fall back gracefully to the
 *   faux-glass background — the widget never breaks, it just keeps the old
 *   look.
 *
 * Crop alignment is approximate (launcher parallax/scrolling shifts the true
 * wallpaper position); the blur hides the offset, so a center crop is fine.
 */
object WidgetGlass {

    /** Bitmap cap: keeps the RemoteViews parcel far under the binder limit. */
    private const val MAX_DIM_PX = 256
    private const val CACHE_SLOTS = 4

    private val cache = LinkedHashMap<String, Bitmap>()

    private data class BgSize(val w: Int, val h: Int, val radiusPx: Float)

    /** Drop cached blurs (wallpaper changed). Safe to call from any thread. */
    fun invalidate() {
        synchronized(cache) {
            cache.values.forEach { if (!it.isRecycled) it.recycle() }
            cache.clear()
        }
    }

    /**
     * Monolith background (v7.12): pure black, no wallpaper, no blur, no
     * translucency. Replaces [applyBackground] for the portfolio widget
     * family (balance / multi / single-asset). Requires the layout to
     * contain the `widget_bg` ImageView (hidden) and the `widget_content`
     * container (given the solid-black rounded background).
     */
    fun applyMonolithBackground(views: RemoteViews) {
        views.setViewVisibility(R.id.widget_bg, View.GONE)
        views.setInt(
            R.id.widget_content,
            "setBackgroundResource",
            R.drawable.widget_black,
        )
    }

    /**
     * Shared background step for every widget family. Call once per render
     * after inflating the RemoteViews. Requires the layout to contain an
     * ImageView with id `widget_bg` and a content container with id
     * `widget_content` (all three widget layouts have both).
     */
    fun applyBackground(context: Context, views: RemoteViews, appWidgetId: Int) {
        val bmp = blurredWallpaper(context, appWidgetId)
        if (bmp != null && !bmp.isRecycled) {
            views.setImageViewBitmap(R.id.widget_bg, bmp)
            views.setViewVisibility(R.id.widget_bg, View.VISIBLE)
            // Chrome-only layer (highlights + rim) over the blurred wallpaper.
            views.setInt(
                R.id.widget_content,
                "setBackgroundResource",
                R.drawable.widget_glass_chrome,
            )
        } else {
            // Live wallpaper / unreadable wallpaper: keep the faux-glass look.
            views.setViewVisibility(R.id.widget_bg, View.GONE)
            views.setInt(
                R.id.widget_content,
                "setBackgroundResource",
                R.drawable.widget_glass_zen,
            )
        }
    }

    private fun blurredWallpaper(context: Context, appWidgetId: Int): Bitmap? {
        val size = targetSize(context, appWidgetId)
        val key = "${size.w}x${size.h}"
        synchronized(cache) { cache[key]?.let { return it } }
        val bmp = try {
            buildBlurred(context, size)
        } catch (_: Exception) {
            null
        } ?: return null
        synchronized(cache) {
            if (cache.size >= CACHE_SLOTS) {
                cache.keys.firstOrNull()?.let { cache.remove(it)?.recycle() }
            }
            cache[key] = bmp
        }
        return bmp
    }

    private fun targetSize(context: Context, appWidgetId: Int): BgSize {
        val density = context.resources.displayMetrics.density
        var wPx = 0
        var hPx = 0
        try {
            val opts = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
            val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            wPx = (wDp * density).toInt()
            hPx = (hDp * density).toInt()
        } catch (_: Exception) {
            // Fall through to the fallback size below.
        }
        if (wPx <= 0 || hPx <= 0) {
            wPx = MAX_DIM_PX
            hPx = MAX_DIM_PX
        }
        val longest = max(wPx, hPx)
        val scale = if (longest > MAX_DIM_PX) MAX_DIM_PX / longest.toFloat() else 1f
        val tw = max(1, (wPx * scale).toInt())
        val th = max(1, (hPx * scale).toInt())
        // Corner radius follows the same downscale so the bitmap's rounded
        // corners match the chrome drawable's @dimen/widget_corner_radius.
        val radiusPx = context.resources.getDimension(R.dimen.widget_corner_radius) * scale
        return BgSize(tw, th, radiusPx)
    }

    private fun buildBlurred(context: Context, size: BgSize): Bitmap? {
        val wm = WallpaperManager.getInstance(context)
        // Live wallpaper: no static bitmap to blur → caller falls back.
        try {
            if (wm.wallpaperInfo != null) return null
        } catch (_: Exception) {
            return null
        }
        val pfd = try {
            wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Exception) {
            null
        } ?: return null
        pfd.use {
            // 1. Bounds only — the full-res wallpaper is never allocated.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(it.fileDescriptor, null, bounds)
            val sw = bounds.outWidth
            val sh = bounds.outHeight
            if (sw <= 0 || sh <= 0) return null
            // 2. Sample down so the decoded bitmap lands near 2x the target:
            //    this IS the downscale step — we never touch full-res pixels.
            var sample = 1
            while (sw / (sample * 2) >= size.w * 2 && sh / (sample * 2) >= size.h * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded =
                BitmapFactory.decodeFileDescriptor(it.fileDescriptor, null, opts) ?: return null
            try {
                // 3. Center-crop to the widget aspect, scale to target, blur,
                //    round corners (the blur hides the approximate crop).
                val cropped = centerCrop(decoded, size.w.toFloat() / size.h)
                val scaled = Bitmap.createScaledBitmap(cropped, size.w, size.h, true)
                if (cropped !== decoded) cropped.recycle()
                // Two small-radius passes on the tiny bitmap ≈ a wide blur.
                boxBlur(scaled, 4)
                boxBlur(scaled, 4)
                return roundCorners(scaled, size.radiusPx)
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        }
    }

    private fun centerCrop(src: Bitmap, dstAspect: Float): Bitmap {
        val srcAspect = src.width.toFloat() / src.height
        val cw: Int
        val ch: Int
        if (srcAspect > dstAspect) {
            ch = src.height
            cw = (src.height * dstAspect).toInt().coerceAtMost(src.width)
        } else {
            cw = src.width
            ch = (src.width / dstAspect).toInt().coerceAtMost(src.height)
        }
        val x = ((src.width - cw) / 2).coerceAtLeast(0)
        val y = ((src.height - ch) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(src, x, y, cw, ch)
    }

    /** Separable box blur, in-place. Fast because the bitmap is tiny. */
    private fun boxBlur(bmp: Bitmap, r: Int) {
        val w = bmp.width
        val h = bmp.height
        if (w < 2 || h < 2 || r < 1) return
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val div = 2 * r + 1
        // Horizontal pass.
        for (y in 0 until h) {
            var ra = 0
            var ga = 0
            var ba = 0
            val row = y * w
            for (x in -r..r) {
                val c = px[row + x.coerceIn(0, w - 1)]
                ra += c shr 16 and 0xFF
                ga += c shr 8 and 0xFF
                ba += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] =
                    -0x1000000 or (ra / div shl 16) or (ga / div shl 8) or (ba / div)
                val cOut = px[row + (x - r).coerceIn(0, w - 1)]
                val cIn = px[row + (x + r + 1).coerceIn(0, w - 1)]
                ra += (cIn shr 16 and 0xFF) - (cOut shr 16 and 0xFF)
                ga += (cIn shr 8 and 0xFF) - (cOut shr 8 and 0xFF)
                ba += (cIn and 0xFF) - (cOut and 0xFF)
            }
        }
        // Vertical pass.
        for (x in 0 until w) {
            var ra = 0
            var ga = 0
            var ba = 0
            for (y in -r..r) {
                val c = tmp[y.coerceIn(0, h - 1) * w + x]
                ra += c shr 16 and 0xFF
                ga += c shr 8 and 0xFF
                ba += c and 0xFF
            }
            for (y in 0 until h) {
                px[y * w + x] =
                    -0x1000000 or (ra / div shl 16) or (ga / div shl 8) or (ba / div)
                val cOut = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val cIn = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                ra += (cIn shr 16 and 0xFF) - (cOut shr 16 and 0xFF)
                ga += (cIn shr 8 and 0xFF) - (cOut shr 8 and 0xFF)
                ba += (cIn and 0xFF) - (cOut and 0xFF)
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun roundCorners(src: Bitmap, radiusPx: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRoundRect(
            RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()),
            radiusPx,
            radiusPx,
            paint,
        )
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, 0f, 0f, paint)
        paint.xfermode = null
        src.recycle()
        return out
    }
}
