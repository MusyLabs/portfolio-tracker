package com.pouya.portfolio.feature.portfolio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pouya.portfolio.core.design.ZenChart
import com.pouya.portfolio.core.design.ZenMuted
import com.pouya.portfolio.core.design.tnum
import com.pouya.portfolio.core.design.zenShimmer
import com.pouya.portfolio.core.i18n.Lang
import com.pouya.portfolio.core.i18n.Strings
import com.pouya.portfolio.core.util.PriceFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * UI-side injection point for the data layer's [com.pouya.portfolio.data.HistoryApi].
 * The app (PortfolioApp / MainActivity) wires the real implementation at startup:
 *
 * ```
 * HistoryChartBridge.api = RealHistoryApi.make()
 * ```
 *
 * Until wired (or on any failure) [getDaily] returns an empty list and the
 * chart renders its safe empty state instead of crashing.
 */
object HistoryChartBridge {
    @Volatile
    var api: com.pouya.portfolio.data.HistoryApi? = null
}

private suspend fun historyGetDaily(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getDaily(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

private suspend fun historyGetDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getDailyMax(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

private suspend fun historyGetIntraday(assetId: String): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getIntraday24h(assetId) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

private fun chartDateFmt(fa: Boolean): SimpleDateFormat =
    SimpleDateFormat(
        "MMM d",
        if (fa) Locale("fa", "IR") else Locale.US,
    )

/**
 * Zen total-balance history: current holdings × historical prices, merged by
 * [buildSeries] with historical-FX conversion. Data-loading pattern is the
 * reference one from the old PortfolioHistoryCard: per-holding getDaily +
 * usd/eur FX getDailyMax series.
 *
 * Renders the design-system [ZenChart] (thin monochrome line, spring-chased
 * scrub crosshair). [onScrubValue] receives the scrubbed point's value
 * (null = released) so the parent can mirror it in the hero. Empty holdings
 * or failed loads render a safe muted empty state, never a crash.
 * Reduce-motion is respected inside [ZenChart].
 */
@Composable
fun PortfolioHistoryChart(
    holdings: List<Holding>,
    base: String,
    usdToIrt: Double,
    eurToIrt: Double,
    lang: Lang,
    days: Int = 30,
    onScrubValue: (Double?) -> Unit,
) {
    val fa = lang == Lang.FA
    var loading by remember { mutableStateOf(true) }
    var points by remember { mutableStateOf<List<Pair<Long, Double>>>(emptyList()) }
    var intradayMissing by remember { mutableStateOf(false) }
    val onScrub = rememberUpdatedState(onScrubValue)

    val amountsKey = remember(holdings) {
        holdings.filter { it.amount > 1e-9 }.map { it.asset.id to it.amount }
    }
    // Structural fingerprint of the live per-holding values: the anchored
    // right edge must track price updates even when amounts/FX don't move.
    val totalsKey = remember(holdings) {
        holdings.map { it.asset.id to (it.valueBase ?: 0.0) }
    }
    LaunchedEffect(days, amountsKey, totalsKey, base, usdToIrt, eurToIrt) {
        loading = true
        intradayMissing = false
        try {
            if (amountsKey.isEmpty()) {
                points = emptyList()
            } else {
                val per = coroutineScope {
                    amountsKey.map { (id, amt) ->
                        async {
                            val hist = try {
                                // 1D = real intraday bars ONLY (Binance hourly
                                // / Yahoo 5-minute). Fewer than 3 real points
                                // is not a chart — the old "last two daily
                                // closes" fallback drew a fake perfectly-
                                // straight diagonal. A holding without an
                                // intraday source contributes nothing here.
                                if (days == 1) {
                                    val intra = historyGetIntraday(id)
                                        .filter { it.second.isFinite() && it.second >= 0.0 }
                                        .sortedBy { it.first }
                                    if (intra.size >= 3) intra else emptyList()
                                } else {
                                    historyGetDaily(id, days)
                                }
                            } catch (_: Exception) {
                                emptyList()
                            }
                            id to (amt to hist.filter { it.second.isFinite() && it.second >= 0.0 }
                                .sortedBy { it.first })
                        }
                    }.awaitAll()
                }
                // 1D honesty: if ANY holding has no intraday source, the
                // merged series would silently drop that holding and fake a
                // partial portfolio — show the empty state instead.
                if (days == 1 && per.any { it.second.second.isEmpty() }) {
                    intradayMissing = true
                    points = emptyList()
                } else {
                    // Historical FX for converting toman-native assets at THEIR time:
                    // tgju 'usd' toman archive + DIRECT Iranian 'eur' toman
                    // archive (price_eur) — never global EUR/USD × USD/IRT.
                    val usdTomanHist = try {
                        historyGetDailyMax("usd", 3650)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    val eurIrtHist = try {
                        historyGetDailyMax("eur", 3650)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    points = buildSeries(
                        per, base, usdTomanHist, eurIrtHist, usdToIrt, eurToIrt,
                    ).let { built ->
                        // Anchor the right edge to the LIVE total (same math as
                        // the header: holdings × current quotes in the base
                        // currency). The archive's last daily close can lag the
                        // live price by a day, which used to make the scrubbed
                        // last point disagree with the header — now they match.
                        val liveTotal = holdings.sumOf { it.valueBase ?: 0.0 }
                        if (built.size >= 2 && liveTotal > 0.0) {
                            built + (System.currentTimeMillis() to liveTotal)
                        } else built
                    }
                }
            }
        } catch (_: Exception) {
            points = emptyList()
        }
        loading = false
    }

    // Range change releases any in-flight scrub so the hero snaps back to total.
    LaunchedEffect(days) {
        onScrub.value(null)
    }

    val dateFmt = remember(fa) { chartDateFmt(fa) }
    val chartH = 220.dp
    when {
        loading && points.isEmpty() -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartH)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.03f))
                .zenShimmer(),
        )
        points.size < 2 -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartH),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = Strings.s(
                    if (intradayMissing) Strings.NO_INTRADAY else Strings.EMPTY_HISTORY,
                    lang,
                ),
                style = TextStyle(fontSize = 12.sp, color = ZenMuted).tnum(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        else -> {
            // Chart stays LTR (chronological) even in FA RTL mode.
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                ZenChart(
                    points = points,
                    modifier = Modifier.fillMaxWidth(),
                    onScrubIndex = { idx ->
                        onScrub.value(idx?.let { points.getOrNull(it)?.second })
                    },
                    drawKey = days,
                    formatValue = { PriceFormatter.format(it, base, fa) },
                    formatDate = { dateFmt.format(Date(it)) },
                    chartHeight = chartH,
                )
            }
        }
    }
}
