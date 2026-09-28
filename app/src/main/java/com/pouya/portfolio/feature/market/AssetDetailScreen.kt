package com.pouya.portfolio.feature.market

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pouya.portfolio.core.design.RangeChips
import com.pouya.portfolio.core.design.ZenBg
import com.pouya.portfolio.core.design.ZenButton
import com.pouya.portfolio.core.design.ZenChart
import com.pouya.portfolio.core.design.ZenHairline
import com.pouya.portfolio.core.design.ZenHeroNumber
import com.pouya.portfolio.core.design.ZenLabel
import com.pouya.portfolio.core.design.ZenMuted
import com.pouya.portfolio.core.design.ZenSurface
import com.pouya.portfolio.core.design.ZenType
import com.pouya.portfolio.core.design.tnum
import com.pouya.portfolio.core.design.zenShimmer
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.Quote
import com.pouya.portfolio.core.util.CurrencyConverter
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zen asset detail screen. Opens from a market-row tap.
 *
 * Top: "←" back + sym small-caps + localized name. Hero: live price, or the
 * scrubbed chart point's value while scrubbing. Range chips 1D/1W/1M/1Y with
 * 1M default (the VM ships 7D; we switch to 30 once after first collect).
 * ZenChart is scrubbable; its points are already converted to the display
 * base currency by the VM, so they are only drawn here. Stats: range high.
 * BUY / SELL both open the portfolio sheet preselected to this asset.
 * History loading shows a shimmer; failure shows a retry row.
 */
@Composable
fun AssetDetailScreen(
    assetId: String,
    onBack: () -> Unit,
    onAddToPortfolio: () -> Unit,
    factory: AssetDetailViewModelFactory? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val vm: AssetDetailViewModel = viewModel(
        key = assetId,
        factory = factory ?: AssetDetailViewModelFactory(ctx, assetId),
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val fa = ui.lang == Lang.FA
    val locale = if (fa) Locale("fa", "IR") else Locale.US

    // 1M default: the VM's default range is 7D; switch to 30 once after the
    // first collect. Guarded so rotations/config changes don't refetch.
    LaunchedEffect(Unit) {
        if (vm.state.value.days != 30) vm.setDays(30)
    }

    // Scrub mirror: while the chart reports a scrub index, the hero shows the
    // scrubbed point's value instead of the live price.
    var scrubIdx by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(ui.days, ui.points) { scrubIdx = null }

    val price = remember(ui.quote, ui.base, ui.usdToIrt, ui.eurToUsd) {
        deriveDisplayPrice(ui.quote, ui.base, ui.usdToIrt, ui.eurToUsd)
    }
    val heroValue = scrubIdx?.let { ui.points.getOrNull(it)?.second } ?: price.value

    // Range high = max of the drawn points, in the display base currency
    // (copied from the pre-Zen screen).
    val rangeHigh = remember(ui.points) { ui.points.maxOfOrNull { it.second } }

    // VM labels say "7D"; the design shows "1W".
    val rangeOptions = remember {
        DETAIL_RANGES.map { (days, label) -> days to if (days == 7) "1W" else label }
    }
    val selectedRange = rangeOptions.firstOrNull { it.first == ui.days }?.second ?: "1M"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZenBg)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp),
    ) {
        Spacer(Modifier.height(8.dp))

        // ---- Top: ← back (mirrored in FA, like the old AutoMirrored icon)
        // + sym small-caps + localized name ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (fa) "→" else "←",
                color = ZenMuted,
                fontSize = 22.sp,
                modifier = Modifier
                    .semantics { contentDescription = Strings.s(Strings.BACK, ui.lang) }
                    .clickable(onClick = onBack)
                    .padding(end = 14.dp, top = 8.dp, bottom = 8.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                ZenLabel(text = ui.asset.symbol)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = Assets.name(ui.asset, fa),
                    style = ZenType.Title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(26.dp))

        // ---- Hero: live price, or the scrubbed point's value while scrubbing ----
        // While scrubbing, instant=true skips the AnimatedNumber tween so the
        // hero tracks the finger with no lag; live price animates normally.
        if (ui.quote != null) {
            ZenHeroNumber(
                value = heroValue,
                currency = price.unit,
                modifier = Modifier.fillMaxWidth(),
                persianDigits = fa,
                sharedKey = "asset-price/$assetId",
                instant = scrubIdx != null,
            )
        } else {
            Text(
                text = Strings.s(Strings.NO_PRICE, ui.lang),
                style = ZenType.Title,
                color = ZenMuted,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(18.dp))

        // ---- Range chips ----
        RangeChips(
            ranges = rangeOptions.map { it.second },
            selected = selectedRange,
            onSelect = { label ->
                rangeOptions.firstOrNull { it.second == label }?.let { (days, _) ->
                    vm.setDays(days)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(10.dp))

        // ---- Chart: shimmer while loading, retry on failure, empty state ----
        when {
            ui.points.size >= 2 -> {
                ZenChart(
                    points = ui.points,
                    modifier = Modifier.fillMaxWidth(),
                    onScrubIndex = { scrubIdx = it },
                    drawKey = ui.days,
                    formatValue = { v -> formatBaseAmount(v, ui.base, fa) },
                    formatDate = { ts -> formatPointDate(ts, ui.days, locale) },
                    chartHeight = 220.dp,
                )
            }
            ui.loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(ZenSurface, RoundedCornerShape(12.dp))
                        .zenShimmer(),
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = Strings.s(
                                when {
                                    ui.failed -> Strings.HISTORY_ERROR
                                    ui.noIntraday -> Strings.NO_INTRADAY
                                    else -> Strings.EMPTY_HISTORY
                                },
                                ui.lang,
                            ),
                            style = ZenType.Body,
                            color = ZenMuted,
                        )
                        if (ui.failed) {
                            ZenButton(
                                text = Strings.s(Strings.RETRY, ui.lang),
                                onClick = { vm.retry() },
                                primary = false,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // ---- Stats: range high (hairline divider, ZenLabel key) ----
        // NOTE: a "YOUR HOLDINGS" row is not possible here — the detail seam
        // exposes no transaction/holding data and adding a new data path is
        // out of scope for this screen.
        rangeHigh?.let { hi ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZenLabel(text = Strings.s(Strings.RANGE_HIGH, ui.lang))
                    Text(
                        text = formatBaseAmount(hi, ui.base, fa),
                        style = ZenType.Num.tnum(),
                        maxLines = 1,
                    )
                }
                HorizontalDivider(color = ZenHairline, thickness = 1.dp)
            }
        }

        Spacer(Modifier.height(26.dp))

        // ---- BUY / SELL → portfolio sheet preselected to this asset ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ZenButton(
                text = Strings.s(Strings.BUY, ui.lang),
                onClick = onAddToPortfolio,
                modifier = Modifier.weight(1f),
                primary = true,
            )
            ZenButton(
                text = Strings.s(Strings.SELL, ui.lang),
                onClick = onAddToPortfolio,
                modifier = Modifier.weight(1f),
                primary = false,
            )
        }

        Spacer(Modifier.height(32.dp))
    }
}

/** Price to show in the hero, plus the currency unit it is denominated in. */
private data class DisplayPrice(val value: Double, val unit: String)

/**
 * Derives the displayed price from the quote. Copied verbatim from the
 * pre-Zen screen: prefer the live USD price converted to the base currency;
 * when an Iran-priced asset lacks a usable USD rate (e.g. ayar with no fx),
 * fall back to its direct IRT price converted to the base with today's
 * usd/toman rate; when no fx exists at all, show the raw IRT price with an
 * IRT unit — never "3,500 یورو".
 */
private fun deriveDisplayPrice(
    quote: Quote?,
    base: String,
    usdToIrt: Double,
    eurToUsd: Double,
): DisplayPrice {
    if (quote == null) return DisplayPrice(0.0, base)
    val directIrt = quote.irtPrice?.takeIf { it.isFinite() && it > 0.0 }
    val usd = quote.priceUsd.takeIf { it.isFinite() && it > 0.0 }
    val value = when {
        usd != null ->
            CurrencyConverter.convert(usd, "USD", base, usdToIrt, eurToUsd)
        directIrt != null && usdToIrt > 0.0 ->
            CurrencyConverter.convert(directIrt / usdToIrt, "USD", base, usdToIrt, eurToUsd)
        directIrt != null -> directIrt
        else -> 0.0
    }
    val unit = when {
        usd != null -> base
        directIrt != null && usdToIrt > 0.0 -> base
        directIrt != null -> "IRT"
        else -> base
    }
    return DisplayPrice(value, unit)
}

/** Base-currency amount formatting: IRT = 0 decimals, EUR/USD = up to 2. */
private fun formatBaseAmount(value: Double, base: String, fa: Boolean): String {
    val nf = NumberFormat.getNumberInstance(if (fa) Locale("fa", "IR") else Locale.US).apply {
        if (base.uppercase() == "IRT") {
            maximumFractionDigits = 0
        } else {
            maximumFractionDigits = 2
            minimumFractionDigits = 0
        }
    }
    return nf.format(value)
}

/** Point timestamp for the chart tooltip: clock time on 1D, date otherwise. */
private fun formatPointDate(ts: Long, days: Int, locale: Locale): String {
    val pattern = if (days == 1) "HH:mm" else "yyyy/MM/dd"
    return SimpleDateFormat(pattern, locale).format(Date(ts))
}
