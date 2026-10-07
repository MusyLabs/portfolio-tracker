package com.pouya.portfolio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.pouya.portfolio.R
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.util.CurrencyConverter
import com.pouya.portfolio.core.util.PriceFormatter
import java.util.Locale

/**
 * Zen x iOS single-asset widget (v7.3, Concept 3): micro letterspaced asset
 * name, one huge thin price, today's change, Liquid Glass background.
 *
 * Battery contract: NEVER touches the network. Renders only from the local
 * "asset_widget_cache" SharedPreferences written by the app's refresh path.
 * Tap the body to re-render + schedule a one-time WidgetAssetRefreshWorker;
 * tap the currency label to change this instance's base currency.
 */
class AssetWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // Idempotent (KEEP policy): guarantees background refresh is
        // scheduled even if the app was never opened after install/update.
        WidgetRefreshWorker.schedule(context.applicationContext)
        WidgetAssetRefreshWorker.schedule(context.applicationContext)
        appWidgetIds.forEach { updateOne(context, it) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        // Resize: re-render with the full or compact layout for the new size.
        updateOne(context.applicationContext, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val id = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
            if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
            val pending = goAsync()
            Thread {
                try {
                    // Instant re-render from cache…
                    updateOne(context.applicationContext, id)
                    // …then one background re-render …
                    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                        "widget_refresh_tap",
                        ExistingWorkPolicy.REPLACE,
                        OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build(),
                    )
                    // …and one real market refresh for this widget's asset.
                    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                        "market_refresh_widget_tap",
                        ExistingWorkPolicy.REPLACE,
                        WidgetAssetRefreshWorker.oneTimeRequest(
                            *loadAssetId(context.applicationContext, id)
                                ?.let { arrayOf(it) }.orEmpty(),
                        ),
                    )
                } finally {
                    pending.finish()
                }
            }.start()
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        appWidgetIds.forEach {
            ed.remove(KEY_ASSET_PREFIX + it)
            ed.remove(KEY_CURRENCY_PREFIX + it)
        }
        ed.apply()
    }

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.REFRESH"
        const val PREFS_WIDGETS = "asset_widget_prefs"
        const val PREFS_CACHE = "asset_widget_cache"
        const val PREFS_SETTINGS = "portfolio_settings"
        const val KEY_BASE_CURRENCY = "base_currency"
        const val KEY_LANG = "widget_lang"
        const val KEY_ASSET_PREFIX = "asset_"
        const val KEY_CURRENCY_PREFIX = "currency_"

        private const val REQ_CURRENCY_OFFSET = 1_000_000

        fun saveAssetId(context: Context, appWidgetId: Int, assetId: String) {
            context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ASSET_PREFIX + appWidgetId, assetId).apply()
        }

        fun loadAssetId(context: Context, appWidgetId: Int): String? =
            context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
                .getString(KEY_ASSET_PREFIX + appWidgetId, null)

        /**
         * Per-instance base currency, falling back to the app-wide setting
         * (mirrored into SharedPreferences by SettingsViewModel.setBase).
         */
        fun widgetCurrency(context: Context, appWidgetId: Int): String {
            val prefs = context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY_CURRENCY_PREFIX + appWidgetId, null)
            if (!saved.isNullOrEmpty()) return saved
            return context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
                .getString(KEY_BASE_CURRENCY, "EUR") ?: "EUR"
        }

        fun saveWidgetCurrency(context: Context, appWidgetId: Int, currency: String) {
            context.getSharedPreferences(PREFS_WIDGETS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CURRENCY_PREFIX + appWidgetId, currency.uppercase(Locale.US))
                .apply()
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            val mgr = AppWidgetManager.getInstance(context)
            mgr.updateAppWidget(appWidgetId, renderViews(context, appWidgetId))
        }

        /** Batch all instances in one pass — called by workers / settings. */
        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, AssetWidgetProvider::class.java))
            ids.forEach { mgr.updateAppWidget(it, renderViews(context, it)) }
        }

        private fun displayName(context: Context, assetId: String): String {
            val asset = Assets.byId[assetId] ?: return assetId
            val lang = context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
                .getString(KEY_LANG, "fa") ?: "fa"
            return if (lang == "fa" && asset.fa.isNotBlank()) asset.fa else asset.en
        }

        private fun refreshPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
            val i = Intent(context, AssetWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            return PendingIntent.getBroadcast(
                context, appWidgetId, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun currencyPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
            val i = Intent(context, CurrencyPickerActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(CurrencyPickerActivity.EXTRA_PROVIDER, CurrencyPickerActivity.PROVIDER_SINGLE)
            }
            return PendingIntent.getActivity(
                context, REQ_CURRENCY_OFFSET + appWidgetId, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun renderViews(context: Context, appWidgetId: Int): RemoteViews {
            // Monolith (v7.12): full 2x2 layout with chart, compact 2x1
            // without. Picked from the launcher's actual size.
            val compact = WidgetSizes.isCompact(context, appWidgetId)
            val views = RemoteViews(
                context.packageName,
                if (compact) R.layout.widget_asset_compact else R.layout.widget_asset,
            )
            // Monolith: pure black, no wallpaper, no blur.
            WidgetGlass.applyMonolithBackground(views)
            val cache = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val base = widgetCurrency(context, appWidgetId)

            views.setTextViewText(R.id.widget_currency, base.uppercase(Locale.US))

            val assetId = loadAssetId(context, appWidgetId)
            if (assetId == null) {
                views.setTextViewText(R.id.widget_name, "—")
                views.setTextViewText(R.id.widget_price, "—")
                views.setViewVisibility(R.id.widget_pct, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_name, displayName(context, assetId))
                val priceUsd = cache.getString("price_usd_$assetId", null)?.toDoubleOrNull()
                if (priceUsd != null) {
                    val u2i = cache.getString("usd_to_irt", "0")?.toDoubleOrNull() ?: 0.0
                    val e2u = cache.getString("eur_to_usd", "0")?.toDoubleOrNull() ?: 0.0
                    val converted = CurrencyConverter.convert(priceUsd, "USD", base, u2i, e2u)
                    // Raw number only — no symbols; currency is the corner label.
                    views.setTextViewText(
                        R.id.widget_price,
                        PriceFormatter.formatBare(converted, base),
                    )
                } else {
                    views.setTextViewText(R.id.widget_price, "—")
                }
                val pct = WidgetFormat.pctForCurrency(cache, assetId, base)
                if (pct != null) {
                    val sign = if (pct >= 0) "+" else "−"
                    views.setTextViewText(
                        R.id.widget_pct,
                        "$sign${"%.2f".format(Locale.US, kotlin.math.abs(pct))}%",
                    )
                    views.setTextColor(
                        R.id.widget_pct,
                        if (pct >= 0) Color.parseColor("#4ADE80") else Color.parseColor("#F87171"),
                    )
                    views.setViewVisibility(R.id.widget_pct, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_pct, View.GONE)
                }

                // Full-width 24h chart (full layout only): local intraday
                // series, zero networking. Hidden when missing/stale.
                if (!compact) {
                    val sparkVals = WidgetSparkline.readIntraday(context, assetId)
                    if (sparkVals.size >= 2) {
                        views.setImageViewBitmap(
                            R.id.widget_chart,
                            WidgetSparkline.draw(
                                sparkVals, 600, 200,
                                WidgetSizes.chartCornerRadiusPx(context, appWidgetId, 600),
                            ),
                        )
                        views.setViewVisibility(R.id.widget_chart, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_chart, View.GONE)
                    }
                }
            }

            // Tap zones: body = refresh, currency label = currency picker.
            views.setOnClickPendingIntent(R.id.widget_root, refreshPendingIntent(context, appWidgetId))
            views.setOnClickPendingIntent(R.id.widget_currency, currencyPendingIntent(context, appWidgetId))
            return views
        }
    }
}
