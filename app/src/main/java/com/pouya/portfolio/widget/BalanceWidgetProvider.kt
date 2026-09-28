package com.pouya.portfolio.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
 *  - sparkline from a provider-side ring buffer of past totals (appended on
 *    every render, capped at 40 points — no history API involved).
 *
 * Tap the body to re-render + schedule a one-time MarketRefreshWorker;
 * tap the currency label to change this instance's base currency.
 */
class BalanceWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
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
                        OneTimeWorkRequestBuilder<com.pouya.portfolio.feature.market.MarketRefreshWorker>()
                            .build(),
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
        const val KEY_SPARK = "spark_usd"

        /** Ring buffer of past totals (USD), ";" separated. */
        private const val SPARK_MAX = 40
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

        private fun appendSparkPoint(context: Context, totalUsd: Double): List<Double> {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val vals = (prefs.getString(KEY_SPARK, "") ?: "")
                .split(";")
                .mapNotNull { it.toDoubleOrNull() }
                .toMutableList()
            vals.add(totalUsd)
            while (vals.size > SPARK_MAX) vals.removeAt(0)
            prefs.edit().putString(KEY_SPARK, vals.joinToString(";") { it.toString() }).apply()
            return vals
        }

        /** Thin monochrome sparkline on a transparent bitmap. */
        private fun drawSparkline(values: List<Double>): Bitmap {
            val w = 600
            val h = 120
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            if (values.size < 2) return bmp
            val min = values.minOrNull() ?: 0.0
            val max = values.maxOrNull() ?: 0.0
            val range = (max - min).takeIf { it > 0.0 } ?: 1.0
            val pad = 10f
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = pad + i * (w - 2 * pad) / (values.size - 1)
                val y = (h - pad - ((v - min) / range) * (h - 2 * pad)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val canvas = Canvas(bmp)
            // Faint area fill for glass depth…
            val fill = Path(path).apply {
                lineTo(w - pad, h.toFloat())
                lineTo(pad, h.toFloat())
                close()
            }
            canvas.drawPath(
                fill,
                Paint().apply {
                    color = Color.parseColor("#14FFFFFF")
                    style = Paint.Style.FILL
                    isAntiAlias = true
                },
            )
            // …one thin monochrome line on top.
            canvas.drawPath(
                path,
                Paint().apply {
                    color = Color.parseColor("#BFFFFFFF")
                    style = Paint.Style.STROKE
                    strokeWidth = 4f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    isAntiAlias = true
                },
            )
            return bmp
        }

        private fun compactIrt(v: Double): String {
            val n = v.toLong()
            val s = "%,d".format(Locale.US, n).replace(",", "٬")
            return "$s ت"
        }

        private fun renderViews(context: Context, appWidgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_balance)
            val base = widgetCurrency(context, appWidgetId)
            views.setTextViewText(R.id.widget_balance_currency, base.uppercase(Locale.US))

            val (totalUsd, deltaUsd) = computeTotals(context)
            if (totalUsd <= 0.0) {
                views.setTextViewText(R.id.widget_balance_price, "—")
                views.setViewVisibility(R.id.widget_balance_change, View.GONE)
                views.setViewVisibility(R.id.widget_balance_spark, View.GONE)
            } else {
                val cache = context.getSharedPreferences(
                    AssetWidgetProvider.PREFS_CACHE, Context.MODE_PRIVATE,
                )
                val u2i = cache.getString("usd_to_irt", "0")?.toDoubleOrNull() ?: 0.0
                val e2u = cache.getString("eur_to_usd", "0")?.toDoubleOrNull() ?: 0.0
                val isIrt = base.equals("IRT", ignoreCase = true)

                val totalBase = CurrencyConverter.convert(totalUsd, "USD", base, u2i, e2u)
                views.setTextViewText(
                    R.id.widget_balance_price,
                    if (isIrt) compactIrt(totalBase)
                    else PriceFormatter.format(totalBase, base, persian = false),
                )

                // Today's change: value-weighted 24h delta from the cache.
                val deltaBase = CurrencyConverter.convert(deltaUsd, "USD", base, u2i, e2u)
                val pctTotal = BalanceMath.changePct(totalUsd, deltaUsd)
                val deltaTxt = (if (deltaBase >= 0) "+" else "−") +
                    if (isIrt) compactIrt(kotlin.math.abs(deltaBase))
                    else PriceFormatter.format(kotlin.math.abs(deltaBase), base, persian = false)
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

                val spark = appendSparkPoint(context, totalUsd)
                if (spark.size >= 2) {
                    views.setImageViewBitmap(R.id.widget_balance_spark, drawSparkline(spark))
                    views.setViewVisibility(R.id.widget_balance_spark, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_balance_spark, View.GONE)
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
