package com.pouya.portfolio.feature.portfolio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pouya.portfolio.core.design.AssetRow
import com.pouya.portfolio.core.design.RangeChips
import com.pouya.portfolio.core.design.StaggeredEntrance
import com.pouya.portfolio.core.design.ZenBg
import com.pouya.portfolio.core.design.ZenButton
import com.pouya.portfolio.core.design.ZenDown
import com.pouya.portfolio.core.design.ZenFaint
import com.pouya.portfolio.core.design.ZenHairline
import com.pouya.portfolio.core.design.ZenHeroNumber
import com.pouya.portfolio.core.design.ZenLabel
import com.pouya.portfolio.core.design.ZenMuted
import com.pouya.portfolio.core.design.ZenPullToRefreshBox
import com.pouya.portfolio.core.design.ZenSheet
import com.pouya.portfolio.core.design.ZenText
import com.pouya.portfolio.core.design.ZenType
import com.pouya.portfolio.core.design.ZenUp
import com.pouya.portfolio.core.design.tnum
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.ui.AssetIcon
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.TxType
import com.pouya.portfolio.core.util.PriceFormatter
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RANGE_DEFS = listOf(1 to "1D", 7 to "1W", 30 to "1M", 365 to "1Y")

private fun labelForDays(days: Int): String =
    RANGE_DEFS.firstOrNull { it.first == days }?.second ?: "1M"

private fun daysForLabel(label: String): Int =
    RANGE_DEFS.firstOrNull { it.second == label }?.first ?: 30

@Composable
fun PortfolioScreen(
    initialAddTxAssetId: String? = null,
    factory: PortfolioViewModelFactory? = null,
    onOpenAsset: (String) -> Unit = {},
) {
    val ctx = LocalContext.current.applicationContext
    val vm: PortfolioViewModel = viewModel(
        factory = factory ?: PortfolioViewModelFactory(ctx),
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val fa = ui.lang == Lang.FA

    var rangeDays by rememberSaveable { mutableStateOf(30) } // 1M default
    var scrubValue by remember { mutableStateOf<Double?>(null) }
    var showSheet by remember { mutableStateOf(initialAddTxAssetId != null) }
    var sheetAssetId by remember { mutableStateOf(initialAddTxAssetId) }
    val dismissSheet = { showSheet = false; sheetAssetId = null }

    Scaffold(
        // Outer scaffold (MainActivity) already applies the window bars;
        // a second set of insets here would double-pad the content.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = ZenBg,
        floatingActionButton = {
            // Hidden while the sheet is open (ZenSheet's scrim covers the screen).
            if (!showSheet) {
                ZenFab(
                    onClick = { sheetAssetId = null; showSheet = true },
                    contentDescription = Strings.s(Strings.ADD_TX, ui.lang),
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ZenBg)
                .padding(padding),
        ) {
            // Pull-to-refresh (Zen breathing hairline): the line draws with
            // pull distance, breathes while the real refresh job runs, and
            // fades crisply when it completes/fails.
            val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
            ZenPullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { vm.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (ui.holdings.isEmpty() && ui.txs.isEmpty()) {
                    EmptyPortfolio(
                        base = ui.base,
                        lang = ui.lang,
                        onAdd = { showSheet = true },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 26.dp,
                            end = 26.dp,
                            bottom = 140.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                    item {
                        HeroBlock(
                            totalBase = ui.totalBase,
                            scrubValue = scrubValue,
                            base = ui.base,
                            pnlBase = ui.pnlBase,
                            lang = ui.lang,
                        )
                    }
                    if (ui.holdings.isNotEmpty()) {
                        item {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                RangeChips(
                                    ranges = RANGE_DEFS.map { it.second },
                                    selected = labelForDays(rangeDays),
                                    onSelect = { label ->
                                        rangeDays = daysForLabel(label)
                                        scrubValue = null
                                    },
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                PortfolioHistoryChart(
                                    holdings = ui.holdings,
                                    base = ui.base,
                                    usdToIrt = ui.usdToIrt,
                                    // Live Iranian EUR toman = live cross ×
                                    // live USD/IRT (exact); the fallback leg
                                    // for historical EUR display conversion.
                                    eurToIrt = ui.eurToUsd * ui.usdToIrt,
                                    lang = ui.lang,
                                    days = rangeDays,
                                    onScrubValue = { scrubValue = it },
                                )
                            }
                        }
                        item {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                ZenLabel(
                                    text = "HOLDINGS",
                                    modifier = Modifier.padding(top = 20.dp),
                                )
                                Spacer(Modifier.height(12.dp))
                                AllocationBar(ui.holdings)
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                        itemsIndexed(ui.holdings, key = { _, h -> h.asset.id }) { index, h ->
                            StaggeredEntrance(
                                index = index,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                HoldingRow(
                                    holding = h,
                                    base = ui.base,
                                    lang = ui.lang,
                                    onOpen = { onOpenAsset(h.asset.id) },
                                )
                            }
                        }
                    }
                    if (ui.txs.isNotEmpty()) {
                        item {
                            ZenLabel(
                                text = "TRANSACTIONS",
                                modifier = Modifier.padding(top = 20.dp),
                            )
                        }
                        itemsIndexed(ui.txs, key = { _, t -> t.record.id }) { index, t ->
                            StaggeredEntrance(
                                index = index,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                TxRow(
                                    tx = t,
                                    lang = ui.lang,
                                    base = ui.base,
                                    onLongPress = {
                                        vm.deleteTx(t.record.id)
                                        // Fresh portfolio data — re-render the Balance widgets.
                                        com.pouya.portfolio.widget.BalanceWidgetProvider.updateAll(ctx)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            } // ZenPullToRefreshBox
            if (showSheet) {
                ZenSheet(onDismiss = dismissSheet) {
                    // Contract implemented by W6 (AddTxSheet):
                    // AddTxSheet(preselectedAssetId, onDone, onDismiss, factory).
                    AddTxSheet(
                        preselectedAssetId = sheetAssetId,
                        onDone = dismissSheet,
                        onDismiss = dismissSheet,
                        factory = factory,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBlock(
    totalBase: Double,
    scrubValue: Double?,
    base: String,
    pnlBase: Double?,
    lang: Lang,
) {
    val fa = lang == Lang.FA
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 26.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZenLabel(text = "TOTAL BALANCE")
        Spacer(Modifier.height(10.dp))
        // While scrubbing the chart the hero mirrors the scrubbed point value;
        // on release it returns to the total.
        ZenHeroNumber(
            value = scrubValue ?: totalBase,
            currency = base,
            persianDigits = fa,
            instant = scrubValue != null,
        )
        Spacer(Modifier.height(10.dp))
        val pnl = pnlBase
        if (pnl != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = (if (pnl >= 0) "+" else "") + PriceFormatter.format(pnl, base, fa),
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pnl >= 0) ZenUp else ZenDown,
                    ).tnum(),
                    maxLines = 1,
                )
                Text(
                    text = "  ·  " + Strings.s(Strings.TODAY, lang),
                    style = TextStyle(fontSize = 13.sp, color = ZenMuted),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Monochrome segmented allocation bar (2dp). Segments are white at descending
 * alpha by value order — no rainbow palette.
 */
@Composable
private fun AllocationBar(holdings: List<Holding>) {
    val segs = holdings.filter { it.share > 0.001 }
    if (segs.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segs.forEachIndexed { i, h ->
            val alpha = (0.32f - i * 0.06f).coerceAtLeast(0.08f)
            Box(
                modifier = Modifier
                    .weight(h.share.toFloat().coerceAtLeast(0.001f))
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = alpha)),
            )
        }
    }
}

/**
 * Secondary line decision: colored signed P&L when the holding has a cost
 * basis; otherwise the allocation share % (e.g. "38.2%") in muted ZenMuted.
 * Color is reserved for P&L only.
 */
@Composable
private fun HoldingRow(
    holding: Holding,
    base: String,
    lang: Lang,
    onOpen: () -> Unit,
) {
    val fa = lang == Lang.FA
    val priceText = if (holding.valueBase != null) {
        PriceFormatter.format(holding.valueBase, base, fa)
    } else {
        Strings.s(Strings.NO_PRICE, lang)
    }
    val pnl = holding.pnlBase
    val changeText = if (pnl != null) {
        (if (pnl >= 0) "+" else "") + PriceFormatter.format(pnl, base, fa)
    } else {
        val nf = NumberFormat.getNumberInstance(if (fa) Locale("fa", "IR") else Locale.US)
            .apply { maximumFractionDigits = 1 }
        nf.format(holding.share * 100) + "%"
    }
    AssetRow(
        name = Assets.name(holding.asset, fa),
        symbol = holding.asset.symbol,
        price = priceText,
        changeText = changeText,
        changeUp = pnl?.let { it >= 0.0 },
        onClick = onOpen,
        sharedKey = "asset-price/${holding.asset.id}",
        icon = { AssetIcon(asset = holding.asset) },
    )
}

/** Minimal tx row: date (small-caps) + BUY/SELL + amount/symbol. Long-press deletes. */
@Composable
private fun TxRow(
    tx: TxUi,
    lang: Lang,
    base: String,
    onLongPress: () -> Unit,
) {
    val fa = lang == Lang.FA
    val dateFmt = remember(fa) {
        SimpleDateFormat("yyyy/MM/dd", if (fa) Locale("fa", "IR") else Locale.US)
    }
    val amtNf = remember(fa) {
        NumberFormat.getNumberInstance(if (fa) Locale("fa", "IR") else Locale.US)
            .apply { maximumFractionDigits = 8 }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(tx.record.id) {
                    detectTapGestures(onLongPress = { onLongPress() })
                }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (tx.record.type == TxType.BUY) {
                        Strings.s(Strings.BUY, lang)
                    } else {
                        Strings.s(Strings.SELL, lang)
                    },
                    style = ZenType.Body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (tx.record.ts > 0) dateFmt.format(Date(tx.record.ts)) else "",
                    style = ZenType.Label,
                    maxLines = 1,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = amtNf.format(tx.record.amount) + " " +
                        tx.asset.symbol.uppercase(Locale.ENGLISH),
                    style = ZenType.Num.tnum(),
                    maxLines = 1,
                )
                if (tx.priceBase != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = PriceFormatter.format(tx.priceBase, base, fa),
                        style = TextStyle(fontSize = 11.sp, color = ZenMuted).tnum(),
                        maxLines = 1,
                    )
                }
            }
        }
        HorizontalDivider(color = ZenHairline, thickness = 1.dp)
    }
}

@Composable
private fun EmptyPortfolio(
    base: String,
    lang: Lang,
    onAdd: () -> Unit,
) {
    val fa = lang == Lang.FA
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ZenLabel(text = "TOTAL BALANCE")
        Spacer(Modifier.height(10.dp))
        ZenHeroNumber(
            value = 0.0,
            currency = base,
            persianDigits = fa,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = Strings.s(Strings.EMPTY_PORTFOLIO_HINT, lang),
            style = TextStyle(fontSize = 13.sp, color = ZenMuted),
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(22.dp))
        ZenButton(
            text = Strings.s(Strings.ADD_FIRST_ASSET, lang),
            onClick = onAdd,
        )
    }
}

/** Zen-styled circular "+" FAB (ZenText fill, ZenBg glyph, press scale + haptic). */
@Composable
private fun ZenFab(
    onClick: () -> Unit,
    contentDescription: String,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(120),
        label = "zenFabPress",
    )
    Box(
        modifier = Modifier
            .size(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(ZenText)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "+",
            style = TextStyle(
                fontSize = 26.sp,
                fontWeight = FontWeight.Light,
                color = ZenBg,
            ),
            maxLines = 1,
        )
    }
}
