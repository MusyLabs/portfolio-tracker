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
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.core.util.CurrencyConverter
import com.pouya.portfolio.core.util.PriceFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Zen x iOS Total Balance widget (v7.3, Concept 3): micro letterspaced
 * TOTAL BALANCE label, one huge thin number, today's absolute + percentage
 * change, one thin monochrome sparkline. Liquid Glass background, one shared
 * corner-radius token.
 *
 * Battery contract: NEVER touches the network. Everything is computed from
 * local stores only:
 *  - holdings from DataStore `tx_list` (same BUY/SELL netting as
 *    PortfolioViewModel),
 *  - prices + 24h % from the "asset_widget_cache" SharedPreferences,
 *  - sparkline from the on-disk 24h portfolio series
 *    (PortfolioIntradayCache, refreshed by WidgetAssetRefreshWorker from the
 *    same real intraday sources as the in-app 1D chart — still zero
 *    networking inside the provider).
 *
 * Tap the body to re-render + schedule a one-time WidgetAssetRefreshWorker;
 * tap the currency label to change this instance's base currency.
 */
class BalanceWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        // Idempotent (KEEP policy): guarantees background refresh is
        // scheduled even if the app was never opened after install/update.
        WidgetRefreshWorker.schedule(context.applicationContext)
        WidgetAssetRefreshWorker.schedule(context.applicationContext)
        val pending = goAsync()
        Thread {
            try {
                val ctx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(ctx)
                for (id in appWidgetIds) {
                    mgr.updateAppWidget(id, renderViews(ctx, id))
                }
            } finally {
                pending.finish()
            }
        }.start()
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
            val id = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
            if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
            val pending = goAsync()
            Thread {
                try {
                    val ctx = context.applicationContext
                    AppWidgetManager.getInstance(ctx)
                        .updateAppWidget(id, renderViews(ctx, id))
                    WorkManager.getInstance(ctx).enqueueUniqueWork(
                        "balance_widget_refresh_tap",
                        ExistingWorkPolicy.REPLACE,
                        OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build(),
                    )
                    WorkManager.getInstance(ctx).enqueueUniqueWork(
                        "market_refresh_balance_tap",
                        ExistingWorkPolicy.REPLACE,
                        // No asset filter: the balance widget needs every
                        // holding, so refresh all widget assets.
                        WidgetAssetRefreshWorker.oneTimeRequest(),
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
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        appWidgetIds.forEach { ed.remove(KEY_CURRENCY_PREFIX + it) }
        ed.apply()
    }

    companion object {
        const val ACTION_REFRESH = "com.pouya.portfolio.widget.BALANCE_REFRESH"
        const val PREFS = "balance_widget_prefs"
        const val KEY_CURRENCY_PREFIX = "currency_"
        private const val REQ_CURRENCY_OFFSET = 3_000_000

        private val GREEN = Color.parseColor("#4ADE80")
        private val RED = Color.parseColor("#F87171")

        /**
         * Per-instance base currency, falling back to the app-wide setting
         * (mirrored into SharedPreferences by SettingsViewModel.setBase).
         */
        fun widgetCurrency(context: Context, appWidgetId: Int): String {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CURRENCY_PREFIX + appWidgetId, null)
            if (!saved.isNullOrEmpty()) return saved
            return context.getSharedPreferences(
                AssetWidgetProvider.PREFS_SETTINGS, Context.MODE_PRIVATE,
            ).getString(AssetWidgetProvider.KEY_BASE_CURRENCY, "EUR") ?: "EUR"
        }

        fun saveWidgetCurrency(context: Context, appWidgetId: Int, currency: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CURRENCY_PREFIX + appWidgetId, currency.uppercase(Locale.US))
                .apply()
        }

        /**
         * Re-render every Balance instance. Fire-and-forget on a background
         * thread: the totals need a blocking DataStore read, so this must
         * never run on the main thread (the currency picker calls it from
         * an onClick).
         */
        fun updateAll(context: Context) {
            Thread {
                val ctx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(
                    ComponentName(ctx, BalanceWidgetProvider::class.java),
                )
                for (id in ids) mgr.updateAppWidget(id, renderViews(ctx, id))
            }.start()
        }

        fun updateOne(context: Context, appWidgetId: Int) {
            Thread {
                val ctx = context.applicationContext
                AppWidgetManager.getInstance(ctx)
                    .updateAppWidget(appWidgetId, renderViews(ctx, appWidgetId))
            }.start()
        }

        /**
         * Total portfolio value + value-weighted 24h change, from local
         * stores only. Holdings come from DataStore `tx_list`, prices from
         * the widget cache; the math itself lives in [BalanceMath] so it is
         * unit-tested.
         */
        private fun computeTotals(context: Context): BalanceMath.Totals {
            val txs = try {
                runBlocking { SettingsStore.get(context).txs.first() }
            } catch (_: Exception) {
                emptyList()
            }
            val cache = context.getSharedPreferences(
                AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE,
            )
            val u2i = cache.getString("usd_to_irt", "0")?.toDoubleOrNull() ?: 0.0

            val net = BalanceMath.netAmounts(txs.map {
                BalanceMath.Tx(it.assetId, it.type == TxType.BUY, it.amount)
            })
            val quotes = HashMap<String, BalanceMath.Quote>()
            for (id in net.keys) {
                quotes[id] = BalanceMath.Quote(
                    priceUsd = cache.getString("price_usd_$id", null)?.toDoubleOrNull(),
                    irtPrice = cache.getString("price_irt_$id", null)?.toDoubleOrNull(),
                    pct24 = cache.getString("pct24_$id", null)?.toDoubleOrNull(),
                )
            }
            return BalanceMath.computeTotals(net, quotes, u2i)
        }

        /**
         * Today's value-weighted 24h change IN THE WIDGET'S BASE CURRENCY:
         * each holding's base-currency value × its 24h % in that same
         * currency (historical-FX aware, from the per-currency cache keys).
         * Converting one USD-denominated delta with today's FX would leave
         * the % identical across currencies — this is the bug being fixed.
         */
        private fun computeDeltaBase(
            context: Context,
            base: String,
            u2i: Double,
            e2u: Double,
        ): Double {
            val txs = try {
                runBlocking { SettingsStore.get(context).txs.first() }
            } catch (_: Exception) {
                emptyList()
            }
            val cache = context.getSharedPreferences(
                AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE,
            )
            val net = BalanceMath.netAmounts(txs.map {
                BalanceMath.Tx(it.assetId, it.type == TxType.BUY, it.amount)
            })
            var delta = 0.0
            for ((id, amount) in net) {
                val q = BalanceMath.Quote(
                    priceUsd = cache.getString("price_usd_$id", null)?.toDoubleOrNull(),
                    irtPrice = cache.getString("price_irt_$id", null)?.toDoubleOrNull(),
                    pct24 = null,
                )
                val eff = BalanceMath.effectiveUsd(q, u2i) ?: continue
                val pct = WidgetFormat.pctForCurrency(cache, id, base) ?: continue
                if (!pct.isFinite()) continue
                val valueBase = CurrencyConverter.convert(amount * eff, "USD", base, u2i, e2u)
                delta += valueBase * pct / 100.0
            }
            return delta
        }

        private fun renderViews(context: Context, appWidgetId: Int): RemoteViews {
            // Monolith (v7.12): full 4x2 layout with sparkline, compact 4x1
            // without. Picked from the launcher's actual size.
            val compact = WidgetSizes.isCompact(context, appWidgetId)
            val views = RemoteViews(
                context.packageName,
                if (compact) R.layout.widget_balance_compact else R.layout.widget_balance,
            )
            // Monolith: pure black, no wallpaper, no blur.
            WidgetGlass.applyMonolithBackground(views)
            val base = widgetCurrency(context, appWidgetId)
            views.setTextViewText(R.id.widget_balance_currency, base.uppercase(Locale.US))

            val (totalUsd, _) = computeTotals(context)
            if (totalUsd <= 0.0) {
                views.setTextViewText(R.id.widget_balance_price, "—")
                views.setViewVisibility(R.id.widget_balance_change, View.GONE)
                if (!compact) views.setViewVisibility(R.id.widget_balance_spark, View.GONE)
            } else {
                val cache = context.getSharedPreferences(
                    AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE,
                )
                val u2i = cache.getString("usd_to_irt", "0")?.toDoubleOrNull() ?: 0.0
                val e2u = cache.getString("eur_to_usd", "0")?.toDoubleOrNull() ?: 0.0

                val totalBase = CurrencyConverter.convert(totalUsd, "USD", base, u2i, e2u)
                views.setTextViewText(
                    R.id.widget_balance_price,
                    // Raw number only — no symbols; currency is the corner label.
                    PriceFormatter.formatBare(totalBase, base),
                )

                // Today's change: value-weighted 24h delta computed IN the
                // widget's base currency (per-currency % from the cache).
                val deltaBase = computeDeltaBase(context, base, u2i, e2u)
                val pctTotal = BalanceMath.changePct(totalBase, deltaBase)
                val deltaTxt = (if (deltaBase >= 0) "+" else "−") +
                    PriceFormatter.formatBare(kotlin.math.abs(deltaBase), base)
                val pctTxt = (if (pctTotal >= 0) "+" else "−") +
                    "%.2f".format(Locale.US, kotlin.math.abs(pctTotal)) + "%"
                views.setTextViewText(
                    R.id.widget_balance_change,
                    "$deltaTxt · $pctTxt",
                )
                views.setTextColor(
                    R.id.widget_balance_change,
                    if (deltaBase >= 0) GREEN else RED,
                )
                views.setViewVisibility(R.id.widget_balance_change, View.VISIBLE)

                // 24h sparkline (v7.6): the REAL cached portfolio series —
                // per-asset intraday sources (Binance 1h / Yahoo 5m / tgju
                // today ticks) merged with historical FX, refreshed by
                // WidgetAssetRefreshWorker. The provider does zero networking:
                // this is a pure local read. Empty/missing cache = no
                // sparkline (honest), never a synthetic shape.
                if (!compact) {
                    val sparkVals = com.pouya.portfolio.data.PortfolioIntradayCache
                        .read(context, base)
                        .map { it.second }
                    if (sparkVals.size >= 2) {
                        views.setImageViewBitmap(
                            R.id.widget_balance_spark,
                            WidgetSparkline.draw(
                                sparkVals, 600, 140,
                                WidgetSizes.chartCornerRadiusPx(context, appWidgetId, 600),
                            ),
                        )
                        views.setViewVisibility(R.id.widget_balance_spark, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_balance_spark, View.GONE)
                    }
                }
            }

            // Tap zones: body = refresh, currency label = currency picker.
            val refresh = Intent(context, BalanceWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val refreshPi = PendingIntent.getBroadcast(
                context, appWidgetId, refresh,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_balance_root, refreshPi)

            val currencyIntent = Intent(context, CurrencyPickerActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(
                    CurrencyPickerActivity.EXTRA_PROVIDER,
                    CurrencyPickerActivity.PROVIDER_BALANCE,
                )
            }
            val currencyPi = PendingIntent.getActivity(
                context, REQ_CURRENCY_OFFSET + appWidgetId, currencyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_balance_currency, currencyPi)

            return views
        }
    }
}
