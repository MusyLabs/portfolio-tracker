package com.pouya.portfolio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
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
import java.util.Locale

/**
 * 2x2 multi-asset home-screen widget (AppWidgetProvider + RemoteViews, no Glance).
 *
 * Fixed trio — طلا ۱۸ (gold18) + صندوق عیار (ayar) + دلار آمریکا (usd) — one row
 * each, priced in the base currency from settings ([AssetWidgetProvider.PREFS_SETTINGS]
 * / [AssetWidgetProvider.KEY_BASE_CURRENCY], default EUR). No per-instance config:
 * every instance shows the same three rows.
 *
 * - Reads the same SharedPreferences cache the single-asset widget uses
 *   ([AssetWidgetProvider.PREFS_CACHE], written by RealMarketFetcher.writeWidgetCache),
 *   and reuses [AssetWidgetProvider.displayName]/[AssetWidgetProvider.iconFor]/
 *   [AssetWidgetProvider.compactIrt] so names, icons and IRT formatting stay
 *   identical across the two widget families.
 * - Appllama design rules: Latin tabular numerals everywhere (Locale.US +
 *   `tnum` font feature set in the layout), one shape lock (22dp corners, see
 *   widget_zen_bg.xml), spacing via margin/padding in widget_multi.xml.
 * - Tap = immediate re-render from cache + a one-time network-constrained
 *   [MarketRefreshWorker] (deduplicated via unique work) so fresh prices land
 *   within seconds when online. All work stays off the main thread via
 *   goAsync + Thread.
 * - When the base currency changes in settings, SettingsViewModel already calls
 *   [AssetWidgetProvider.updateAll]; the multi widgets are re-bound by
 *   [WidgetRefreshWorker] and [MarketRefreshWorker] (both call [updateAll]).
 *
 * Cache contract (written by the app's market refresh, read here):
 *   price_usd_<assetId> (String double), price_irt_<assetId> (String double),
 *   pct24_<assetId> (String double), usd_to_irt + eur_to_usd (String double).
 * Missing cache = placeholder dash, never a crash.
 */
class MultiAssetWidgetProvider : AppWidgetProvider() {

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
                    val mgr = AppWidgetManager.getInstance(context.applicationContext)
                    // 1. Instant feedback: re-bind from the latest cache.
                    updateAll(context.applicationContext)
                    // 2. Real refresh: one deduplicated network fetch that also
                    //    re-renders every widget when it lands.
                    runCatching {
                        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                            TAP_REFRESH_WORK,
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

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.ACTION_REFRESH_MULTI"
        private const val TAP_REFRESH_WORK = "multi_widget_tap_refresh"

        /** Fixed trio, top to bottom. Never configurable. */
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
        private val ICON_IDS = listOf(
            R.id.widget_multi_icon_1,
            R.id.widget_multi_icon_2,
            R.id.widget_multi_icon_3,
        )

        private val GREEN = Color.parseColor("#4ADE80")
        private val RED = Color.parseColor("#F87171")
        private val ZEN_LABEL = Color.parseColor("#6B6B70")
        private val ZEN_TEXT = Color.parseColor("#F0F0F2")

        /** Cool grey for a flat (0.00%) 24h change — no movement, no gain color. */
        private val NEUTRAL = Color.parseColor("#8E8E93")

        /** Re-bind every multi-asset instance — call after base-currency or cache change. */
        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MultiAssetWidgetProvider::class.java))
            for (id in ids) updateWidget(context, mgr, id)
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            updateWidget(context, AppWidgetManager.getInstance(context), appWidgetId)
        }

        private fun updateWidget(
            context: Context,
            mgr: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val settings = context.getSharedPreferences(
                AssetWidgetProvider.PREFS_SETTINGS,
                Context.MODE_PRIVATE,
            )
            val base = settings.getString(AssetWidgetProvider.KEY_BASE_CURRENCY, "EUR") ?: "EUR"
            val cache = context.getSharedPreferences(AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE)

            val views = RemoteViews(context.packageName, R.layout.widget_multi)
            for ((i, assetId) in ASSET_IDS.withIndex()) {
                bindRow(context, cache, base, assetId, views, NAME_IDS[i], PRICE_IDS[i], PCT_IDS[i], ICON_IDS[i])
            }

            // Tap anywhere = refresh broadcast (never an activity, never main-thread I/O).
            val refresh = Intent(context, MultiAssetWidgetProvider::class.java)
                .setAction(ACTION_REFRESH)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            val pi = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                refresh,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_multi_root, pi)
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
            pctId: Int,
            iconId: Int,
        ) {
            val usd = cache.getString("price_usd_$assetId", null)?.toDoubleOrNull()
            val pct = cache.getString("pct24_$assetId", null)?.toDoubleOrNull()
            val directIrt = cache.getString("price_irt_$assetId", null)?.toDoubleOrNull()
                ?.takeIf { it > 0.0 }
            val usdToIrt = cache.getString("usd_to_irt", null)?.toDoubleOrNull() ?: 0.0
            val eurToUsd = cache.getString("eur_to_usd", null)?.toDoubleOrNull() ?: 0.0

            val cachedLabel = cache.getString("name_$assetId", null) ?: assetId
            val name = AssetWidgetProvider.displayName(context, cachedLabel, assetId)
            views.setTextViewText(nameId, name)
            views.setTextColor(nameId, ZEN_LABEL)
            views.setImageViewResource(iconId, AssetWidgetProvider.iconFor(assetId))
            views.setContentDescription(iconId, name)

            if (usd == null && directIrt == null) {
                views.setTextViewText(priceId, "—")
                views.setTextViewText(pctId, "")
                views.setTextColor(priceId, NEUTRAL)
                return
            }

            // Same conversion rule as AssetWidgetProvider: Iran-priced assets keep
            // their direct IRT quote when no usable USD rate exists — for ANY
            // base currency (convert via USD rate when target isn't IRT).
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
                if (base.equals("IRT", ignoreCase = true)) {
                    AssetWidgetProvider.compactIrt(converted)
                } else {
                    PriceFormatter.format(converted, base, persian = false)
                },
            )
            views.setTextColor(priceId, ZEN_TEXT)

            if (pct == null) {
                views.setTextViewText(pctId, "")
            } else {
                val sign = if (pct > 0) "+" else ""
                views.setTextViewText(
                    pctId,
                    sign + String.format(Locale.US, "%.2f", pct) + "%",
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
