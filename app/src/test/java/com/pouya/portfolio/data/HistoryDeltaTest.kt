package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.TgjuHistory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Delta-sync merge semantics (v7.6): after the first full fetch only new /
 * overlapping rows are requested; the merge must keep EVERY point and let
 * the fresh delta win on timestamp overlap. [TgjuHistory.merge] is the
 * single merge primitive used by all delta paths (crypto/tgju/talagram).
 */
class HistoryDeltaTest {

    private val day = 24L * 60L * 60L * 1000L
    private val t0 = 1_700_000_000_000L

    @Test
    fun `merge keeps every point from both sides`() {
        val old = listOf(
            t0 to 100.0, t0 + day to 101.0, t0 + 2 * day to 102.0,
            t0 + 3 * day to 103.0, t0 + 4 * day to 104.0,
        )
        val delta = listOf(t0 + 4 * day to 104.5, t0 + 5 * day to 105.0)
        val out = TgjuHistory.merge(primary = delta, fallback = old)
        // 5 old + 2 delta − 1 overlap = 6; nothing dropped, nothing invented.
        assertEquals(6, out.size)
    }

    @Test
    fun `delta wins on timestamp overlap`() {
        val old = listOf(t0 to 100.0, t0 + day to 101.0)
        val delta = listOf(t0 + day to 999.0, t0 + 2 * day to 102.0)
        val out = TgjuHistory.merge(primary = delta, fallback = old)
        assertEquals(3, out.size)
        assertEquals(999.0, out.first { it.first == t0 + day }.second, 1e-9)
        // Untouched days keep their old values.
        assertEquals(100.0, out.first { it.first == t0 }.second, 1e-9)
    }

    @Test
    fun `merge result is sorted ascending with unique timestamps`() {
        val old = listOf(t0 + 2 * day to 3.0, t0 to 1.0)
        val delta = listOf(t0 + day to 2.0)
        val out = TgjuHistory.merge(primary = delta, fallback = old)
        assertEquals(listOf(t0, t0 + day, t0 + 2 * day), out.map { it.first })
    }

    @Test
    fun `merge tolerates empty sides`() {
        val pts = listOf(t0 to 1.0)
        assertEquals(pts, TgjuHistory.merge(primary = emptyList(), fallback = pts))
        assertEquals(pts, TgjuHistory.merge(primary = pts, fallback = emptyList()))
        assertTrue(TgjuHistory.merge(primary = emptyList(), fallback = emptyList()).isEmpty())
    }

    @Test
    fun `tgju delta payload shape parses to newer rows only`() {
        // order_dir=desc, start=0, length=5 — newest first, one payload.
        val raw = """{"draw":"1","recordsTotal":9,"recordsFiltered":9,"data":[
["10","10","10","10,500","x","x","2026\/09\/28","x"],
["10","10","10","10,400","x","x","2026\/09\/27","x"],
["10","10","10","10,300","x","x","2026\/09\/26","x"],
["10","10","10","10,200","x","x","2026\/09\/25","x"],
["10","10","10","10,100","x","x","2026\/09\/24","x"]]
}"""
        val parsed = TgjuHistory.parse(raw)
        assertEquals(5, parsed.size)
        // Rial → toman.
        assertEquals(1050.0, parsed.last().second, 1e-9)
        // The delta consumer keeps only rows newer than the cached tip.
        val since = parsed[2].first
        val fresh = parsed.filter { (ts, _) -> ts > since }
        assertEquals(2, fresh.size)
        assertTrue(fresh.all { it.first > since })
    }
}

/**
 * Portfolio 1D assembly (v7.6): the same helper feeds the on-screen chart,
 * the worker's disk cache and (indirectly) the widget sparkline.
 */
class Portfolio1dTest {

    private val t0 = 1_700_000_000_000L

    @Test
    fun `builds a merged base-currency series from per-holding intraday`() = runTest {
        val (series, missing) = buildPortfolio1d(
            holdings = listOf("btc" to 1.0, "usd" to 1000.0),
            base = "USD",
            todayUsdToIrt = 1_460_000.0,
            todayEurToIrt = 1_580_000.0,
            liveTotalBase = 200_000.0,
            intradayOf = { id ->
                when (id) {
                    "btc" -> listOf(t0 to 100_000.0, t0 + 1000 to 101_000.0)
                    // usd is toman-native: 1,460,000 toman = 1 USD here.
                    "usd" -> listOf(t0 to 1_460_000.0, t0 + 1000 to 1_460_000.0)
                    else -> emptyList()
                }
            },
            fxOf = { _, _ -> emptyList() },
        )
        assertTrue(missing.isEmpty())
        // 2 common stamps + the live-total anchor.
        assertEquals(3, series.size)
        assertEquals(200_000.0, series.last().second, 1e-9)
        // First point: 1 BTC ($100k) + 1000 USD-worth of toman = $101k.
        assertEquals(101_000.0, series[0].second, 1e-6)
    }

    @Test
    fun `reports holdings with no intraday source instead of dropping them`() = runTest {
        val (series, missing) = buildPortfolio1d(
            holdings = listOf("btc" to 1.0, "kahroba" to 10.0),
            base = "USD",
            todayUsdToIrt = 1_460_000.0,
            todayEurToIrt = 1_580_000.0,
            liveTotalBase = 100_000.0,
            intradayOf = { id ->
                if (id == "btc") listOf(t0 to 100_000.0, t0 + 1000 to 101_000.0)
                else emptyList() // kahroba has no intraday source
            },
            fxOf = { _, _ -> emptyList() },
        )
        // The caller (chart/worker) renders the honest empty state rather
        // than a portfolio that silently omits kahroba.
        assertEquals(listOf("kahroba"), missing)
        assertTrue(series.isNotEmpty())
    }

    @Test
    fun `empty holdings yield an empty series`() = runTest {
        val (series, missing) = buildPortfolio1d(
            holdings = emptyList(),
            base = "USD",
            todayUsdToIrt = 1_460_000.0,
            todayEurToIrt = 1_580_000.0,
            liveTotalBase = 0.0,
            intradayOf = { emptyList() },
            fxOf = { _, _ -> emptyList() },
        )
        assertTrue(series.isEmpty())
        assertTrue(missing.isEmpty())
    }
}
