package com.pouya.portfolio.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Per-instance currency picker used by every widget (v7.3).
 *
 * Two entry points:
 *  1. Widget placement — launched by the system as the android:configure
 *     activity (multi + balance widgets; the single-asset widget shows its
 *     asset list first via [AssetWidgetConfigActivity]).
 *  2. Tapping the currency label on any widget — [EXTRA_PROVIDER] selects
 *     which provider prefs to write and which widget to re-render.
 *
 * Stores "USD" / "EUR" / "IRT" under currency_<appWidgetId> in the
 * provider's own prefs. No networking, no cache access.
 */
class CurrencyPickerActivity : Activity() {

    companion object {
        const val EXTRA_PROVIDER = "extra_provider"
        const val PROVIDER_SINGLE = "single"
        const val PROVIDER_MULTI = "multi"
        const val PROVIDER_BALANCE = "balance"

        val CURRENCIES = listOf(
            Triple("USD", "US Dollar", "$"),
            Triple("EUR", "Euro", "€"),
            Triple("IRT", "Iranian Toman", "ت"),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // Tap flow passes the provider explicitly. Placement flow (system
        // launch, no extra) resolves it from the bound widget id instead —
        // defaulting to single would write the currency to the wrong prefs.
        val provider = intent?.getStringExtra(EXTRA_PROVIDER) ?: run {
            val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
            when (info?.provider?.className) {
                BalanceWidgetProvider::class.java.name -> PROVIDER_BALANCE
                MultiAssetWidgetProvider::class.java.name -> PROVIDER_MULTI
                else -> PROVIDER_SINGLE
            }
        }

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141418"))
            setPadding(dp(24), dp(32), dp(24), dp(32))
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = getString(com.pouya.portfolio.R.string.widget_currency_title)
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            letterSpacing = 0.05f
        }
        val subtitle = TextView(this).apply {
            text = getString(com.pouya.portfolio.R.string.widget_currency_subtitle)
            setTextColor(Color.parseColor("#99FFFFFF"))
            textSize = 13f
            setPadding(0, dp(6), 0, dp(24))
        }
        root.addView(title)
        root.addView(subtitle)

        CURRENCIES.forEach { (code, name, symbol) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#1E1E24"))
                setPadding(dp(18), dp(16), dp(18), dp(16))
                isClickable = true
                isFocusable = true
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                params.bottomMargin = dp(10)
                layoutParams = params
                setOnClickListener {
                    when (provider) {
                        PROVIDER_MULTI -> {
                            MultiAssetWidgetProvider.saveWidgetCurrency(
                                this@CurrencyPickerActivity, appWidgetId, code,
                            )
                            MultiAssetWidgetProvider.updateOne(
                                this@CurrencyPickerActivity, appWidgetId,
                            )
                        }
                        PROVIDER_BALANCE -> {
                            BalanceWidgetProvider.saveWidgetCurrency(
                                this@CurrencyPickerActivity, appWidgetId, code,
                            )
                            BalanceWidgetProvider.updateOne(
                                this@CurrencyPickerActivity, appWidgetId,
                            )
                        }
                        else -> {
                            AssetWidgetProvider.saveWidgetCurrency(
                                this@CurrencyPickerActivity, appWidgetId, code,
                            )
                            AssetWidgetProvider.updateOne(
                                this@CurrencyPickerActivity, appWidgetId,
                            )
                        }
                    }
                    setResult(
                        RESULT_OK,
                        Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                    )
                    finish()
                }
            }
            val codeView = TextView(this).apply {
                text = code
                setTextColor(Color.WHITE)
                textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                letterSpacing = 0.1f
                layoutParams = LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val nameView = TextView(this).apply {
                text = name
                setTextColor(Color.parseColor("#B3FFFFFF"))
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                )
            }
            val symbolView = TextView(this).apply {
                text = symbol
                setTextColor(Color.parseColor("#66FFFFFF"))
                textSize = 15f
            }
            row.addView(codeView)
            row.addView(nameView)
            row.addView(symbolView)
            root.addView(row)
        }

        setContentView(root)
    }
}
