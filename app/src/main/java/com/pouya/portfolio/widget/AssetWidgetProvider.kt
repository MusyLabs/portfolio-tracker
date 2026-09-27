package com.pouya.portfolio.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.pouya.portfolio.R
import com.pouya.portfolio.core.util.CurrencyConverter
import com.pouya.portfolio.core.util.PriceFormatter
import com.pouya.portfolio.feature.market.MarketRefreshWorker
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Classic per-asset home-screen widget (AppWidgetProvider + RemoteViews, no Glance).
 *
 * - Each widget instance binds to one [assetId] saved under [PREFS_WIDGETS].
 * - Shows asset name, price converted to the base currency from [PREFS_SETTINGS]
 *   ([KEY_BASE_CURRENCY], default "EUR"), and the 24h percent.
 * - Tap = broadcast refresh ([ACTION_REFRESH]); network/cache work stays off the
 *   main thread via goAsync + Thread (see onReceive) and [WidgetRefreshWorker].
 * - When the user changes the base currency in settings, call [updateAll] so every
 *   widget re-binds in the new currency.
 *
 * Cache contract (written by the app's market refresh, read here):
 *   prefs "asset_widget_cache": name_<assetId> (String),
 *   price_usd_<assetId> (String double), pct24_<assetId> (String double),
 *   usd_to_irt + eur_to_usd (String double, for conversion).
 * Missing cache = placeholder dash, never a crash.
 */
class AssetWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) updateWidget(context, appWidgetManager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) {
            val pending = goAsync()
            Thread {
                try {
                    val id = intent.getIntExtra(
                        AppWidgetManager.EXTRA_APPWIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID,
                    )
                    val mgr = AppWidgetManager.getInstance(context.applicationContext)
                    if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        updateWidget(context.applicationContext, mgr, id)
                    } else {
                        updateAll(context.applicationContext)
                    }
                    // Ask WorkManager for a fresh pass (cache re-render path),
                    // plus a real network refresh so the tap actually pulls
                    // new prices — mirrors MultiAssetWidgetProvider's tap.
                    runCatching {
                        WorkManager.getInstance(context.applicationContext)
                            .enqueue(OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build())
                    }
                    runCatching {
                        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                            WIDGET_TAP_MARKET_REFRESH,
                            ExistingWorkPolicy.KEEP,
                            OneTimeWorkRequestBuilder<MarketRefreshWorker>()
                                .setConstraints(
                                    Constraints.Builder()
                                        .setRequiredNetworkType(NetworkType.CONNECTED)
                                        .build(),
                                )
                                .build(),
                        )
                    }
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }
        super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
        prefs.edit().apply {
            for (id in appWidgetIds) remove(KEY_ASSET_PREFIX + id)
            apply()
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.ACTION_REFRESH"

        /** Unique name for the network refresh enqueued on a widget tap. */
        private const val WIDGET_TAP_MARKET_REFRESH = "market_refresh_widget_tap"

        const val PREFS_WIDGETS = "asset_widget_prefs"
        const val PREFS_SETTINGS = "portfolio_settings"
        const val KEY_BASE_CURRENCY = "base_currency"
        /** Mirrored app language ("fa"/"en") — written by MainActivity on start/lang change. */
        const val KEY_LANG = "widget_lang"
        const val PREFS_CACHE = "asset_widget_cache"
        private const val KEY_ASSET_PREFIX = "asset_"

        private val GREEN = Color.parseColor("#4ADE80")
        private val RED = Color.parseColor("#F87171")
        private val ZEN_LABEL = Color.parseColor("#6B6B70")
        private val ZEN_TEXT = Color.parseColor("#F0F0F2")

        /** Re-bind every instance — call after base-currency change or cache refresh. */
        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, AssetWidgetProvider::class.java))
            for (id in ids) updateWidget(context, mgr, id)
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            updateWidget(context, AppWidgetManager.getInstance(context), appWidgetId)
        }

        fun saveAssetId(context: Context, appWidgetId: Int, assetId: String) {
            context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ASSET_PREFIX + appWidgetId, assetId).apply()
        }

        fun loadAssetId(context: Context, appWidgetId: Int): String? =
            context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
                .getString(KEY_ASSET_PREFIX + appWidgetId, null)

        private fun updateWidget(
            context: Context,
            mgr: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_asset)
            val assetId = loadAssetId(context, appWidgetId)

            if (assetId == null) {
                views.setTextViewText(R.id.widget_name, "—")
                views.setTextViewText(R.id.widget_price, "—")
                views.setTextViewText(R.id.widget_pct, "")
                views.setImageViewResource(R.id.widget_icon, R.drawable.ic_crypto_placeholder)
            } else {
                val settings = context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
                val base = settings.getString(KEY_BASE_CURRENCY, "EUR") ?: "EUR"
                val cache = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)

                val name = cache.getString("name_$assetId", null) ?: assetId
                val usd = cache.getString("price_usd_$assetId", null)?.toDoubleOrNull()
                val pct = cache.getString("pct24_$assetId", null)?.toDoubleOrNull()
                val directIrt = cache.getString("price_irt_$assetId", null)?.toDoubleOrNull()
                    ?.takeIf { it > 0.0 }
                val usdToIrt = cache.getString("usd_to_irt", null)?.toDoubleOrNull() ?: 0.0
                val eurToUsd = cache.getString("eur_to_usd", null)?.toDoubleOrNull() ?: 0.0

                views.setTextViewText(R.id.widget_name, displayName(context, name, assetId))
                if (usd == null && directIrt == null) {
                    views.setTextViewText(R.id.widget_price, "—")
                    views.setTextViewText(R.id.widget_pct, "")
                } else {
                    val converted = if ((usd ?: 0.0) <= 0.0 && directIrt != null) {
                        when {
                            base.equals("IRT", ignoreCase = true) -> directIrt
                            usdToIrt > 0.0 -> directIrt / usdToIrt
                            else -> 0.0
                        }
                    } else {
                        CurrencyConverter.convert(usd ?: 0.0, "USD", base, usdToIrt, eurToUsd)
                    }
                    views.setTextViewText(
                        R.id.widget_price,
                        if (base.equals("IRT", ignoreCase = true)) {
                            compactIrt(converted)
                        } else {
                            PriceFormatter.format(converted, base, persian = false)
                        },
                    )
                    if (pct == null) {
                        views.setTextViewText(R.id.widget_pct, "")
                    } else {
                        val sign = if (pct >= 0) "+" else ""
                        views.setTextViewText(
                            R.id.widget_pct,
                            sign + String.format(java.util.Locale.US, "%.2f", pct) + "%",
                        )
                        views.setTextColor(R.id.widget_pct, if (pct >= 0) GREEN else RED)
                    }
                }
                views.setTextColor(R.id.widget_name, ZEN_LABEL)
                views.setTextColor(R.id.widget_price, ZEN_TEXT)
                views.setImageViewResource(R.id.widget_icon, iconFor(assetId))
            }

            // Tap widget = refresh broadcast (never an activity, never main-thread I/O).
            val refresh = Intent(context, AssetWidgetProvider::class.java)
                .setAction(ACTION_REFRESH)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            val pi = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                refresh,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            mgr.updateAppWidget(appWidgetId, views)
        }

        /**
         * Asset display name for the widget, honoring the mirrored app
         * language [KEY_LANG]: "fa" → Persian name, anything else → the
         * canonical English name from [com.pouya.portfolio.core.ui.Assets].
         * Falls back to the cached picker label when the id is unknown.
         */
        fun displayName(context: Context, cachedLabel: String, assetId: String): String {
            val lang = context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
                .getString(KEY_LANG, "fa") ?: "fa"
            val a = com.pouya.portfolio.core.ui.Assets.byId[assetId]
            return when {
                a != null && lang != "fa" -> a.en
                a != null && lang == "fa" -> a.fa
                else -> cachedLabel
            }
        }

        /**
         * Compact IRT price for the narrow widget row: round to integer,
         * thousands separators, short unit "ت" instead of "IRT".
         * LATIN digits on purpose — the user wants widget numerals to match
         * the EUR/USD rows (Locale.US), never Persian/Arabic digits.
         * Example: 18131586.42 -> "18,131,586 ت".
         */
        fun compactIrt(amount: Double): String =
            NumberFormat.getIntegerInstance(Locale.US)
                .format(amount.roundToLong()) + " ت"

        /**
         * Mirrors [com.pouya.portfolio.core.ui.iconRes] (core/ui/AssetIcon.kt)
         * one-to-one so the widget icons match the in-app UI exactly.
         * Unknown ids fall back to the offline placeholder.
         */
        fun iconFor(assetId: String): Int = when (assetId) {
            "btc" -> R.drawable.ic_btc
            "eth" -> R.drawable.ic_eth
            "usd" -> R.drawable.ic_usd
            "eur" -> R.drawable.ic_eur
            "gbp" -> R.drawable.ic_gbp
            "gold18" -> R.drawable.ic_gold18
            "coin" -> R.drawable.ic_coin
            "ayar" -> R.drawable.ic_ayar
            "kahroba" -> R.drawable.ic_kahroba
            "brent" -> R.drawable.ic_brent
            "wti" -> R.drawable.ic_wti
            "aapl" -> R.drawable.ic_aapl
            "msft" -> R.drawable.ic_msft
            "nvda" -> R.drawable.ic_nvda
            "tsla" -> R.drawable.ic_tsla
            "amzn" -> R.drawable.ic_amzn
            else -> R.drawable.ic_crypto_placeholder
        }
    }
}
