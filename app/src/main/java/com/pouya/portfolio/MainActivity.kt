package com.pouya.portfolio

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pouya.portfolio.core.design.LocalNavAVS
import com.pouya.portfolio.core.design.LocalSharedScope
import com.pouya.portfolio.core.design.PortfolioTheme
import com.pouya.portfolio.core.design.ZenBg
import com.pouya.portfolio.core.design.ZenBottomNav
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.i18n.langOf
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.feature.market.AssetDetailScreen
import com.pouya.portfolio.widget.WidgetAssetRefreshWorker
import com.pouya.portfolio.feature.market.MarketScreen
import com.pouya.portfolio.feature.portfolio.PortfolioScreen
import com.pouya.portfolio.feature.settings.SettingsSections
import com.pouya.portfolio.widget.AssetWidgetProvider

private data class Tab(val route: String, val key: String)

/**
 * Bottom tabs; settings moved here as a third tab after the navigation
 * drawer was dropped in the Zen rewrite.
 */
private val TABS = listOf(
    Tab("market", Strings.MARKET),
    Tab("portfolio", Strings.PORTFOLIO),
    Tab("settings", Strings.SETTINGS),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WidgetAssetRefreshWorker.schedule(this)
        setContent {
            PortfolioTheme {
                val store = remember { SettingsStore.get(applicationContext) }
                val langCode by store.lang.collectAsStateWithLifecycle(initialValue = null)
                val lang = langOf(langCode ?: "fa")
                // Mirror the app language into the widget-readable prefs so
                // RemoteViews can pick asset names in the right language
                // (DataStore is not readable from AppWidgetProvider).
                // Only on a REAL emission: the placeholder (null) must not
                // overwrite the widget pref with "fa" before DataStore has
                // actually loaded — a user who chose "en" would get "fa".
                LaunchedEffect(langCode) {
                    val code = langCode ?: return@LaunchedEffect
                    val prefs = getSharedPreferences(
                        AssetWidgetProvider.PREFS_SETTINGS,
                        Context.MODE_PRIVATE,
                    )
                    if (prefs.getString(AssetWidgetProvider.KEY_LANG, null) != code) {
                        prefs.edit().putString(AssetWidgetProvider.KEY_LANG, code).apply()
                    }
                }
                // User rule 2026-09-29: the app is ALWAYS LTR, never RTL —
                // the Persian system locale must not flip any layout.
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                ) {
                    MainScreen(lang)
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun MainScreen(lang: Lang) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    // Strip the query part so "portfolio?addAsset=…" still matches its tab,
    // and "asset/{assetId}" shows the market tab as selected.
    val currentRoute = backStack?.destination?.route?.substringBefore('?')
    val selectedRoute = when {
        currentRoute == "market" || (currentRoute?.startsWith("asset/") == true) -> "market"
        currentRoute == "portfolio" -> "portfolio"
        currentRoute == "settings" -> "settings"
        else -> "market"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZenBg),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            // Shared-transition wiring for the Market → Asset detail price
            // flight. LocalSharedScope carries the SharedTransitionLayout's
            // scope; each destination provides its own AnimatedVisibilityScope
            // via LocalNavAVS. zenSharedPrice() no-ops when absent, so this
            // can never crash navigation.
            SharedTransitionLayout {
                CompositionLocalProvider(LocalSharedScope provides this) {
                    NavHost(
                        navController = navController,
                        startDestination = "market",
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        composable("market") {
                            CompositionLocalProvider(LocalNavAVS provides this) {
                                MarketScreen(
                                    onOpenAsset = { id -> navController.navigate("asset/$id") },
                                )
                            }
                        }
                        composable("portfolio") {
                            CompositionLocalProvider(LocalNavAVS provides this) {
                                PortfolioScreen(
                                    initialAddTxAssetId = null,
                                    onOpenAsset = { id -> navController.navigate("asset/$id") },
                                )
                            }
                        }
                        composable("settings") {
                            CompositionLocalProvider(LocalNavAVS provides this) {
                                SettingsSections()
                            }
                        }
                        composable("asset/{assetId}") { entry ->
                            val assetId = entry.arguments?.getString("assetId") ?: return@composable
                            CompositionLocalProvider(LocalNavAVS provides this) {
                                AssetDetailScreen(
                                    assetId = assetId,
                                    onBack = { navController.popBackStack() },
                                    onAddToPortfolio = {
                                        navController.navigate("portfolio?addAsset=$assetId") {
                                            popUpTo("market")
                                            launchSingleTop = true
                                        }
                                    },
                                )
                            }
                        }
                        composable("portfolio?addAsset={addAsset}") { entry ->
                            CompositionLocalProvider(LocalNavAVS provides this) {
                                PortfolioScreen(
                                    initialAddTxAssetId = entry.arguments?.getString("addAsset"),
                                    onOpenAsset = { id -> navController.navigate("asset/$id") },
                                )
                            }
                        }
                    }
                }
            }
        }
        ZenBottomNav(
            tabs = TABS.map { Strings.s(it.key, lang) },
            selected = Strings.s(TABS.first { it.route == selectedRoute }.key, lang),
            onSelect = { label ->
                val route = TABS.first { Strings.s(it.key, lang) == label }.route
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            // ZenBottomNav already pads 24dp under the tabs; the
            // navigation-bars inset goes below that.
            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
        )
    }
}
