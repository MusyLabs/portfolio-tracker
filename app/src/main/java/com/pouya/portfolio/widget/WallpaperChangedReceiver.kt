package com.pouya.portfolio.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Option B glass: the blurred-wallpaper background is re-captured only when
 * the wallpaper actually changes — never on a timer. Invalidates the
 * [WidgetGlass] cache and re-renders every widget instance in one pass
 * (same batch path as the periodic worker).
 */
class WallpaperChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_WALLPAPER_CHANGED) return
        val pending = goAsync()
        Thread {
            try {
                WidgetGlass.invalidate()
                val app = context.applicationContext
                AssetWidgetProvider.updateAll(app)
                MultiAssetWidgetProvider.updateAll(app)
                BalanceWidgetProvider.updateAll(app)
                DateWidgetProvider.updateAll(app)
            } catch (_: Exception) {
                // A failed re-render must never crash the broadcast.
            } finally {
                pending.finish()
            }
        }.start()
    }
}
