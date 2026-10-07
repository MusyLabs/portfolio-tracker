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
 * Zen x iOS multi-asset widget (v7.3, Concept 3): fixed trio
 * (gold18 / ayar / usd) — each row is a micro letterspaced name, a thin
 * tabular price and the 24h change, separated by hairlines; currency footer.
 * Liquid Glass background, one shared corner-radius token.
 *
 * Battery contract: NEVER touches the network. Renders only from the local
 * "asset_widget_cache" SharedPreferences. Tap the body to re-render +
 * schedule a one-time WidgetAssetRefreshWorker; tap the currency label to change
 * this instance's base currency (placement opens the picker too).
 */
class MultiAssetWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // Idempotent (KEEP policy): guarantees background refresh is
        // scheduled even if the app was never opened after install/update.
        WidgetRefreshWorker.schedule(context.applicationContext)
        WidgetAssetRefreshWorker.schedule(context.applicationContext)
        for (id in appWidgetIds) updateOne(context, id)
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
        if (intent.action == ACTION_REFRESH) {
            val pending = goAsync()
            Thread {
                try {
                    // Instant re-render from cache…
                    updateAll(context.applicationContext)
                    // …then one background re-render …
                    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                        "multi_widget_refresh_tap",
                        ExistingWorkPolicy.REPLACE,
                        OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build(),
                    )
                    // …and one real market refresh for the strip's assets.
                    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                        "market_refresh_multi_tap",
                        ExistingWorkPolicy.REPLACE,
                        WidgetAssetRefreshWorker.oneTimeRequest(*ASSET_IDS.toTypedArray()),
                    )
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }
        super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_MULTI, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        appWidgetIds.forEach { ed.remove(KEY_CURRENCY_PREFIX + it) }
        ed.apply()
    }

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.ACTION_REFRESH_MULTI"
        const val PREFS_MULTI = "multi_widget_prefs"
        const val KEY_CURRENCY_PREFIX = "currency_"

        private const val REQ_CURRENCY_OFFSET = 2_000_000

        /** Fixed trio, top to bottom. */
        val ASSET_IDS = listOf("gold18", "ayar", "usd")

        private val NAME_IDS = listOf(
            R.id.widget_multi_name_1,
            R.id.widget_multi_name_2,
            R.id.widget_multi_name_3,
        )
        private val PRICE_IDS = listOf(
            R.id.widget_multi_price_1,
            R.id.widget_multi_price_2,
            R.id.widget_multi_price_3,
        )
        private val PCT_IDS = listOf(
            R.id.widget_multi_pct_1,
            R.id.widget_multi_pct_2,
            R.id.widget_multi_pct_3,
        )
        private val SPARK_IDS = listOf(
            R.id.widget_multi_spark_1,
            R.id.widget_multi_spark_2,
            R.id.widget_multi_spark_3,
        )

        private val GREEN = Color.parseColor("#4ADE80")
        private val RED = Color.parseColor("#F87171")
        private val NEUTRAL = Color.parseColor("#8E8E93")

        /**
         * Per-instance base currency, falling back to the app-wide setting
         * (mirrored into SharedPreferences by SettingsViewModel.setBase).
         */
        fun widgetCurrency(context: Context, appWidgetId: Int): String {
            val saved = context.getSharedPreferences(PREFS_MULTI, Context.MODE_PRIVATE)
                .getString(KEY_CURRENCY_PREFIX + appWidgetId, null)
            if (!saved.isNullOrEmpty()) return saved
            return context.getSharedPreferences(
                AssetWidgetProvider.PREFS_SETTINGS, Context.MODE_PRIVATE,
            ).getString(AssetWidgetProvider.KEY_BASE_CURRENCY, "EUR") ?: "EUR"
        }

        fun saveWidgetCurrency(context: Context, appWidgetId: Int, currency: String) {
            context.getSharedPreferences(PREFS_MULTI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CURRENCY_PREFIX + appWidgetId, currency.uppercase(Locale.US))
                .apply()
        }

        /** Re-bind every multi-asset instance in one pass. */
        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MultiAssetWidgetProvider::class.java))
            for (id in ids) updateWidget(context, mgr, id)
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            updateWidget(context, AppWidgetManager.getInstance(context), appWidgetId)
        }

        private fun displayName(context: Context, assetId: String): String {
            val asset = Assets.byId[assetId] ?: return assetId
            val lang = context.getSharedPreferences(
                AssetWidgetProvider.PREFS_SETTINGS, Context.MODE_PRIVATE,
            ).getString(AssetWidgetProvider.KEY_LANG, "fa") ?: "fa"
            return if (lang == "fa" && asset.fa.isNotBlank()) asset.fa else asset.en
        }

        private fun updateWidget(
            context: Context,
            mgr: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val base = widgetCurrency(context, appWidgetId)
            val cache = context.getSharedPreferences(
                AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE,
            )

            // Monolith (v7.12): full 4x2 layout (3 rows with sparklines),
            // compact 4x1 (first row only). Picked from the actual size.
            val compact = WidgetSizes.isCompact(context, appWidgetId)
            val views = RemoteViews(
                context.packageName,
                if (compact) R.layout.widget_multi_compact else R.layout.widget_multi,
            )
            // Monolith: pure black, no wallpaper, no blur.
            WidgetGlass.applyMonolithBackground(views)
            val rows = if (compact) 1 else ASSET_IDS.size
            for (i in 0 until rows) {
                val assetId = ASSET_IDS[i]
                bindRow(
                    context, cache, base, assetId, views,
                    NAME_IDS[i], PRICE_IDS[i], SPARK_IDS[i], PCT_IDS[i],
                )
            }
            views.setTextViewText(R.id.widget_multi_currency, base.uppercase(Locale.US))

            // Tap zones: body = refresh, currency label = currency picker.
            val refresh = Intent(context, MultiAssetWidgetProvider::class.java)
                .setAction(ACTION_REFRESH)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            val refreshPi = PendingIntent.getBroadcast(
                context, appWidgetId, refresh,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_multi_root, refreshPi)

            val currencyIntent = Intent(context, CurrencyPickerActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(
                    CurrencyPickerActivity.EXTRA_PROVIDER,
                    CurrencyPickerActivity.PROVIDER_MULTI,
                )
            }
            val currencyPi = PendingIntent.getActivity(
                context, REQ_CURRENCY_OFFSET + appWidgetId, currencyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_multi_currency, currencyPi)

            mgr.updateAppWidget(appWidgetId, views)
        }

        private fun bindRow(
            context: Context,
            cache: android.content.SharedPreferences,
            base: String,
            assetId: String,
            views: RemoteViews,
            nameId: Int,
            priceId: Int,
            sparkId: Int,
            pctId: Int,
        ) {
            val usd = cache.getString("price_usd_$assetId", null)?.toDoubleOrNull()
            val pct = WidgetFormat.pctForCurrency(cache, assetId, base)
            val directIrt = cache.getString("price_irt_$assetId", null)?.toDoubleOrNull()
                ?.takeIf { it > 0.0 }
            val usdToIrt = cache.getString("usd_to_irt", null)?.toDoubleOrNull() ?: 0.0
            val eurToUsd = cache.getString("eur_to_usd", null)?.toDoubleOrNull() ?: 0.0

            views.setTextViewText(nameId, displayName(context, assetId))

            if (usd == null && directIrt == null) {
                views.setTextViewText(priceId, "—")
                views.setTextViewText(pctId, "")
                views.setViewVisibility(sparkId, View.GONE)
                return
            }

            // Per-row sparkline: local intraday series only (zero networking).
            // Missing/stale series = hidden chart, never a fake one.
            val sparkVals = WidgetSparkline.readIntraday(context, assetId)
            if (sparkVals.size >= 2) {
                views.setImageViewBitmap(sparkId, WidgetSparkline.draw(sparkVals, 200, 80))
                views.setViewVisibility(sparkId, View.VISIBLE)
            } else {
                views.setViewVisibility(sparkId, View.GONE)
            }

            // Same conversion rule as the single widget: Iran-priced assets keep
            // their direct IRT quote when no usable USD rate exists — for ANY
            // base currency (convert via the USD rate when target isn't IRT).
            val converted = if ((usd ?: 0.0) <= 0.0 && directIrt != null) {
                when {
                    base.equals("IRT", ignoreCase = true) -> directIrt
                    usdToIrt > 0.0 -> directIrt / usdToIrt // IRT → USD
                    else -> 0.0
                }
            } else {
                CurrencyConverter.convert(usd ?: 0.0, "USD", base, usdToIrt, eurToUsd)
            }
            views.setTextViewText(
                priceId,
                // Raw number only — no symbols; currency is the corner label.
                PriceFormatter.formatBare(converted, base),
            )

            if (pct == null) {
                views.setTextViewText(pctId, "")
            } else {
                val sign = if (pct >= 0) "+" else "−"
                views.setTextViewText(
                    pctId,
                    "$sign${"%.2f".format(Locale.US, kotlin.math.abs(pct))}%",
                )
                views.setTextColor(
                    pctId,
                    when {
                        pct > 0 -> GREEN
                        pct < 0 -> RED
                        else -> NEUTRAL
                    },
                )
            }
        }
    }
}
