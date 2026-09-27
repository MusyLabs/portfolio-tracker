package com.pouya.portfolio.feature.market

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pouya.portfolio.core.design.MarketRow as ZenMarketRow
import com.pouya.portfolio.core.design.StaggeredEntrance
import com.pouya.portfolio.core.design.ZenBg
import com.pouya.portfolio.core.design.ZenButton
import com.pouya.portfolio.core.design.ZenChartLine
import com.pouya.portfolio.core.design.ZenLabel
import com.pouya.portfolio.core.design.ZenMuted
import com.pouya.portfolio.core.design.ZenType
import com.pouya.portfolio.core.design.ZenUp
import com.pouya.portfolio.core.design.pricePulse
import com.pouya.portfolio.core.design.rememberReduceMotion
import com.pouya.portfolio.core.design.zenShimmer
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.ui.AssetKind
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.util.PriceFormatter
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Zen Market: full-bleed ZenBg, "Market" title + LIVE/OFFLINE status, rows
 * grouped by asset kind (CRYPTO / CURRENCIES / METALS, then any other kinds
 * present — everything the VM returns is shown, nothing is dropped).
 * Each row is the design-system strict-grid MarketRow (monochrome sparkline,
 * color only on the 24h change). Pull-to-refresh uses a breathing 1dp
 * hairline instead of a spinner.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketScreen(
    onOpenAsset: (String) -> Unit,
    factory: MarketViewModelFactory? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val vm: MarketViewModel = viewModel(
        factory = factory ?: MarketViewModelFactory(ctx),
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    // Honest TTFD for Macrobenchmark: the screen is "fully drawn" when real
    // rows are on screen (not the skeleton/empty state).
    ReportDrawnWhen { ui.rows.isNotEmpty() }

    val fa = ui.lang == Lang.FA

    // Sections in fixed order first, then any other kinds present, ordered by
    // first appearance in the VM rows (which follow Assets.all order).
    val grouped: List<Pair<String, List<MarketRow>>> = remember(ui.rows) {
        val fixedOrder = listOf("CRYPTO", "CURRENCIES", "METALS")
        val bySection = ui.rows.groupBy { sectionOf(it.asset.kind) }
        val ordered = fixedOrder.filter { bySection.containsKey(it) } +
            bySection.keys.filter { it !in fixedOrder }
        ordered.map { it to bySection.getValue(it) }
    }
    // Stagger index across the whole flattened list (not per section).
    val globalIndex: Map<String, Int> = remember(grouped) {
        grouped.flatMap { it.second }.mapIndexed { i, row -> row.asset.id to i }.toMap()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ZenBg)
            .statusBarsPadding(),
    ) {
        PullToRefreshBox(
            isRefreshing = ui.isLoading,
            onRefresh = { vm.refresh() },
            modifier = Modifier.fillMaxSize(),
            indicator = {
                BreathingHairline(
                    isRefreshing = ui.isLoading,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("market_list"),
                contentPadding = PaddingValues(
                    start = 26.dp,
                    end = 26.dp,
                    top = 10.dp,
                    bottom = 120.dp,
                ),
            ) {
                item(key = "header") {
                    MarketHeader(
                        lang = ui.lang,
                        isLoading = ui.isLoading,
                        isOffline = ui.isOffline,
                    )
                }

                if (ui.rows.isEmpty()) {
                    if (ui.isLoading) {
                        items(9, key = { "skl$it" }) {
                            SkeletonRow()
                        }
                    } else {
                        item(key = "empty") {
                            MarketEmptyState(lang = ui.lang, onRetry = { vm.refresh() })
                        }
                    }
                } else {
                    grouped.forEach { (label, rows) ->
                        item(key = "section-$label") {
                            ZenLabel(
                                text = label,
                                modifier = Modifier.padding(top = 22.dp, bottom = 2.dp),
                            )
                        }
                        items(rows, key = { it.asset.id }) { row ->
                            StaggeredEntrance(index = globalIndex[row.asset.id] ?: 0) {
                                MarketRowItem(
                                    row = row,
                                    fa = fa,
                                    base = ui.base,
                                    onOpenAsset = onOpenAsset,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Maps a kind to its section. CRYPTO/FIAT/GOLD/COIN take the three fixed
 * slots; every other kind gets its own section so nothing the VM returns
 * is ever dropped (BOURSE → BOURSE, COMMODITY → COMMODITIES, STOCK → STOCKS).
 */
private fun sectionOf(kind: AssetKind): String = when (kind) {
    AssetKind.CRYPTO -> "CRYPTO"
    AssetKind.FIAT -> "CURRENCIES"
    AssetKind.GOLD, AssetKind.COIN -> "METALS"
    AssetKind.BOURSE -> "BOURSE"
    AssetKind.COMMODITY -> "COMMODITIES"
    AssetKind.STOCK -> "STOCKS"
}

/**
 * Title + status. "● LIVE" (ZenUp, 9.5sp, 2.5sp tracking) when fresh;
 * muted OFFLINE badge when isOffline. Neither while a refresh is in flight
 * and the cache is still marked offline — offline wins over loading.
 */
@Composable
private fun MarketHeader(
    lang: Lang,
    isLoading: Boolean,
    isOffline: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = Strings.s(Strings.MARKET, lang),
            style = ZenType.Title,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        when {
            isOffline -> ZenLabel(
                text = Strings.s(Strings.OFFLINE, lang),
                color = ZenMuted,
            )
            !isLoading -> Text(
                text = "● " + Strings.s(Strings.LIVE, lang).uppercase(Locale.ENGLISH),
                style = TextStyle(
                    fontSize = 9.5.sp,
                    letterSpacing = 2.5.sp,
                    color = ZenUp,
                ),
                maxLines = 1,
            )
        }
    }
}

/** One market data row: formats price/change, then the strict-grid Zen row. */
@Composable
private fun MarketRowItem(
    row: MarketRow,
    fa: Boolean,
    base: String,
    onOpenAsset: (String) -> Unit,
) {
    val change = row.change24h
    val changeUp: Boolean? = change?.let { it >= 0.0 }
    val changeText = if (change == null) {
        "—"
    } else {
        (if (change >= 0) "+" else "−") + pctFormat(abs(change)) + "%"
    }
    val priceText = row.priceBase?.let { PriceFormatter.format(it, base, fa) } ?: "—"
    ZenMarketRow(
        symbol = row.asset.symbol,
        name = Assets.name(row.asset, fa),
        spark = row.spark24h,
        price = priceText,
        changeText = changeText,
        changeUp = changeUp,
        onClick = { onOpenAsset(row.asset.id) },
        sharedKey = "asset-price/${row.asset.id}",
        // Tick flash on price updates (skips the first composition).
        modifier = Modifier.pricePulse(changeKey = row.priceBase, up = changeUp == true),
    )
}

/** Latin change digits with up to 2 fraction digits (tnum applied by the row). */
@Composable
private fun pctFormat(value: Double): String {
    val nf = remember {
        NumberFormat.getNumberInstance(Locale.US).apply {
            maximumFractionDigits = 2
            minimumFractionDigits = 0
        }
    }
    return nf.format(value)
}

/**
 * First-load skeleton: placeholder bars shaped like the final grid row
 * (sym / name / spark / price / change columns), with the Zen shimmer sweep.
 */
@Composable
private fun SkeletonRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 11.dp)
            .zenShimmer(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(11.dp)
                .background(SkeletonTint, RoundedCornerShape(3.dp)),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(14.dp)
                .background(SkeletonTint, RoundedCornerShape(3.dp)),
        )
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(28.dp)
                .background(SkeletonTint, RoundedCornerShape(3.dp)),
        )
        Box(
            modifier = Modifier
                .width(78.dp)
                .height(13.dp)
                .background(SkeletonTint, RoundedCornerShape(3.dp)),
        )
        Box(
            modifier = Modifier
                .width(54.dp)
                .height(11.dp)
                .background(SkeletonTint, RoundedCornerShape(3.dp)),
        )
    }
}

private val SkeletonTint = Color(0x14FFFFFF)

/** Empty state: localized label + retry (keeps the composed empty/error UX). */
@Composable
private fun MarketEmptyState(
    lang: Lang,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZenLabel(text = Strings.s(Strings.EMPTY_MARKET, lang))
        Spacer(modifier = Modifier.height(18.dp))
        ZenButton(
            text = Strings.s(Strings.RETRY, lang),
            onClick = onRetry,
            primary = false,
        )
    }
}

/**
 * The pull-to-refresh indicator: a 1dp full-width hairline at the top whose
 * alpha breathes while refreshing. No spinner. Static at full alpha under
 * reduce motion; invisible when not refreshing.
 */
@Composable
private fun BreathingHairline(
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val transition = rememberInfiniteTransition(label = "pullHairline")
    val breathe by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pullHairlineAlpha",
    )
    val alpha = when {
        !isRefreshing -> 0f
        reduceMotion -> 1f
        else -> breathe
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .graphicsLayer { this.alpha = alpha }
            .background(ZenChartLine),
    )
}
