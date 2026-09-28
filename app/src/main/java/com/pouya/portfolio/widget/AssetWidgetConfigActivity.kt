package com.pouya.portfolio.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Runs when the user adds a per-asset widget: step 1 picks the asset for this
 * instance, step 2 picks its base currency (USD/EUR/IRT). Built
 * programmatically (no XML) to keep the widget layout folder One-UI-clean.
 */
class AssetWidgetConfigActivity : Activity() {

    data class Entry(val assetId: String, val label: String) {
        override fun toString(): String = label
    }

    // Mirrors [com.pouya.portfolio.core.ui.Assets.all] exactly — one entry per
    // tradable asset, same order. Keep in sync (the picker must offer every
    // asset the app tracks, e.g. صندوق عیار).
    private val entries = com.pouya.portfolio.core.ui.Assets.all.map { a ->
        Entry(a.id, if (a.fa.isNotBlank()) a.fa else a.en)
    }

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        showAssetStep()
    }

    private fun showAssetStep() {
        val list = ListView(this).apply {
            adapter = ArrayAdapter(
                this@AssetWidgetConfigActivity,
                android.R.layout.simple_list_item_1,
                entries,
            )
            setOnItemClickListener { _, _, position, _ ->
                val entry = entries[position]
                AssetWidgetProvider.saveAssetId(this@AssetWidgetConfigActivity, appWidgetId, entry.assetId)
                // Seed display name so the widget shows it even before first market refresh.
                getSharedPreferences(AssetWidgetProvider.PREFS_CACHE, MODE_PRIVATE)
                    .edit().putString("name_" + entry.assetId, entry.label).apply()
                showCurrencyStep()
            }
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    list,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            },
        )
    }

    private fun showCurrencyStep() {
        val title = TextView(this).apply {
            text = getString(com.pouya.portfolio.R.string.widget_currency_subtitle)
            textSize = 16f
            setPadding(32, 48, 32, 24)
        }
        val list = ListView(this).apply {
            adapter = ArrayAdapter(
                this@AssetWidgetConfigActivity,
                android.R.layout.simple_list_item_1,
                CurrencyPickerActivity.CURRENCIES.map { (code, name, _) -> "$code — $name" },
            )
            setOnItemClickListener { _, _, position, _ ->
                val (code, _, _) = CurrencyPickerActivity.CURRENCIES[position]
                AssetWidgetProvider.saveWidgetCurrency(
                    this@AssetWidgetConfigActivity, appWidgetId, code,
                )
                AssetWidgetProvider.updateOne(this@AssetWidgetConfigActivity, appWidgetId)
                setResult(
                    RESULT_OK,
                    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                )
                finish()
            }
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(
                    list,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            },
        )
    }
}
