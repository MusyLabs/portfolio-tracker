package com.pouya.portfolio.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.langOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.widget.AssetWidgetProvider
import com.pouya.portfolio.widget.BalanceWidgetProvider
import com.pouya.portfolio.widget.MultiAssetWidgetProvider
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val lang: Lang = Lang.FA,
    val base: String = "EUR",
    val usdToIrt: Double = 0.0,
    val eurToUsd: Double = 0.0,
)

/**
 * Settings state. Writes go to the single DataStore, so market, portfolio
 * and widget pick them up at the same time. Manual factory, no Hilt.
 *
 * v2: BrsApi/Navasan key fields removed — BrsApi's key is embedded in the
 * data layer, so settings only carries base currency and language.
 */
class SettingsViewModel(val store: SettingsStore, private val appCtx: Context? = null) : ViewModel() {

    val state: StateFlow<SettingsUiState> = combine(
        store.baseCurrency,
        store.lang,
        store.usdToIrt,
        store.eurToUsd,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val base = args[0] as String
        val langCode = args[1] as String
        val u2i = args[2] as Double
        val e2u = args[3] as Double
        SettingsUiState(langOf(langCode), base, u2i, e2u)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setBase(v: String) {
        viewModelScope.launch {
            store.setBaseCurrency(v)
            // keep widgets in the same currency immediately
            try {
                val ctx = appCtx?.applicationContext
                // also mirror into the SharedPreferences the widget reads
                ctx?.getSharedPreferences(AssetWidgetProvider.PREFS_SETTINGS, Context.MODE_PRIVATE)
                    ?.edit()?.putString(AssetWidgetProvider.KEY_BASE_CURRENCY, v)?.apply()
                if (ctx != null) {
                    AssetWidgetProvider.updateAll(ctx)
                    MultiAssetWidgetProvider.updateAll(ctx)
                    BalanceWidgetProvider.updateAll(ctx)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun setLang(v: String) {
        viewModelScope.launch { store.setLang(v) }
    }
}

@Suppress("UNCHECKED_CAST")
class SettingsViewModelFactory(private val app: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return SettingsViewModel(SettingsStore.get(app.applicationContext), app.applicationContext) as T
    }
}
