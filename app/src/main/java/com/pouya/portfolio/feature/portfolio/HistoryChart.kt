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

/** Cache-first read (no network): the chart paints this instantly. */
private suspend fun historyGetDailyCached(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getDailyCached(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

/** Background revalidation: refreshes the cache, falls back to it on failure. */
private suspend fun historyRefreshDaily(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.refreshDaily(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

private suspend fun historyGetDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getDailyMax(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

/** Cache-first read of the long historical-FX series (no network). */
private suspend fun historyGetDailyMaxCached(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.getDailyMaxCached(assetId, days) ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

/** Background revalidation of the long historical-FX series. */
private suspend fun historyRefreshDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
    try {
        HistoryChartBridge.api?.refreshDailyMax(assetId, days) ?: emptyList()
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
        // Merges per-holding histories with historical-FX conversion and
        // anchors the right edge to the LIVE total (same math as the header:
        // holdings × current quotes in the base currency). The archive's
        // last daily close can lag the live price by a day, which used to
        // make the scrubbed last point disagree with the header.
        fun assemble(
            per: List<Pair<String, Pair<Double, List<Pair<Long, Double>>>>>,
            usdTomanHist: List<Pair<Long, Double>>,
            eurIrtHist: List<Pair<Long, Double>>,
        ): List<Pair<Long, Double>> =
            buildSeries(per, base, usdTomanHist, eurIrtHist, usdToIrt, eurToIrt).let { built ->
                val liveTotal = holdings.sumOf { it.valueBase ?: 0.0 }
                if (built.size >= 2 && liveTotal > 0.0) {
                    built + (System.currentTimeMillis() to liveTotal)
                } else built
            }
        try {
            if (amountsKey.isEmpty()) {
                points = emptyList()
            } else if (days == 1) {
                // 1D: real intraday only — per-holding sources: Binance 1h
                // (btc/eth), Yahoo 5m (stocks/oil), tgju today-tick tape
                // (usd/gold18/coin/eur/gbp/ayar). Built by the shared
                // data-layer helper so the worker/widget cache uses the
                // exact same math. A holding with no intraday source
                // (kahroba) is reported missing: the merged series would
                // silently drop it and fake a partial portfolio, so the
                // honest empty state renders instead.
                val (series, missing) = com.pouya.portfolio.data.buildPortfolio1d(
                    holdings = amountsKey,
                    base = base,
                    todayUsdToIrt = usdToIrt,
                    todayEurToIrt = eurToIrt,
                    liveTotalBase = holdings.sumOf { it.valueBase ?: 0.0 },
                    intradayOf = { id -> historyGetIntraday(id) },
                    fxOf = { id, d -> historyGetDailyMax(id, d) },
                )
                if (missing.isNotEmpty()) {
                    intradayMissing = true
                    points = emptyList()
                } else {
                    points = series
                }
            } else {
                // Daily ranges: cache-first. Paint the local copy instantly
                // (even stale), revalidate in the background and morph to
                // fresh data. Skeleton only on a true cold start with zero
                // cache; a partial cache keeps the skeleton rather than a
                // briefly understated chart.
                val perCached = coroutineScope {
                    amountsKey.map { (id, amt) ->
                        async {
                            id to (amt to historyGetDailyCached(id, days)
                                .filter { it.second.isFinite() && it.second >= 0.0 }
                                .sortedBy { it.first })
                        }
                    }.awaitAll()
                }
                val u2iCached = historyGetDailyMaxCached("usd", 3650)
                val e2iCached = historyGetDailyMaxCached("eur", 3650)
                if (perCached.all { it.second.second.isNotEmpty() }) {
                    points = assemble(perCached, u2iCached, e2iCached)
                    loading = false
                }
                val perFresh = coroutineScope {
                    amountsKey.map { (id, amt) ->
                        async {
                            id to (amt to historyRefreshDaily(id, days)
                                .filter { it.second.isFinite() && it.second >= 0.0 }
                                .sortedBy { it.first })
                        }
                    }.awaitAll()
                }
                val u2iFresh = historyRefreshDailyMax("usd", 3650).ifEmpty { u2iCached }
                val e2iFresh = historyRefreshDailyMax("eur", 3650).ifEmpty { e2iCached }
                val rebuilt = assemble(perFresh, u2iFresh, e2iFresh)
                if (rebuilt != points) points = rebuilt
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
