package com.pouya.portfolio.feature.market

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pure-JVM tests for the market tile sparkline builder (MarketViewModel.sparkFor).
 * Rules under test (skydoves perf audit + project conventions):
 *  - Real intraday closes (crypto) win when >= 4 finite positive points,
 *    normalized so first ≈ 0 and the last point equals the real relative move.
 *  - Otherwise a synthetic shape anchored on the REAL 24h delta is returned
 *    ("synthetic shape, real 24h delta" — never fake data).
 *  - Null/non-finite change → empty list (tile draws no sparkline).
 */
class SparklineTest {

    @Test
    fun `null change yields empty sparkline`() {
        assertTrue(MarketViewModel.sparkFor("btc", null, null).isEmpty())
    }

    @Test
    fun `non-finite change yields empty sparkline`() {
        assertTrue(MarketViewModel.sparkFor("btc", Double.NaN, null).isEmpty())
        assertTrue(MarketViewModel.sparkFor("btc", Double.POSITIVE_INFINITY, null).isEmpty())
    }

    @Test
    fun `real intraday wins over synthetic when enough points`() {
        val intraday = listOf(
            1000L to 100.0,
            3600L to 101.0,
            7200L to 99.0,
            10800L to 102.0,
            14400L to 103.0,
        )
        val spark = MarketViewModel.sparkFor("btc", 0.03, intraday)
        assertEquals(5, spark.size)
        assertEquals(0.0, spark.first(), 1e-9)
        assertEquals(0.03, spark.last(), 1e-9) // 103/100 - 1
    }

    @Test
    fun `too-few intraday points fall back to synthetic`() {
        val intraday = listOf(1000L to 100.0, 3600L to 101.0, 7200L to 99.0)
        val spark = MarketViewModel.sparkFor("btc", 0.05, intraday)
        assertEquals(24, spark.size) // syntheticShape point count
        assertEquals(0.0, spark.first(), 1e-9)
        assertEquals(0.05, spark.last(), 1e-9)
    }

    @Test
    fun `non-positive intraday values are filtered out`() {
        val intraday = listOf(
            1000L to 0.0,      // filtered (must be > 0)
            3600L to -1.0,     // filtered
            7200L to 100.0,
            10800L to 101.0,
            14400L to 102.0,
            18000L to 103.0,
        )
        val spark = MarketViewModel.sparkFor("btc", 0.0, intraday)
        assertEquals(4, spark.size)
        assertEquals(0.0, spark.first(), 1e-9)
        assertEquals(0.03, spark.last(), 1e-9)
    }

    @Test
    fun `synthetic shape is deterministic per asset and phase-shifted`() {
        val a = MarketViewModel.sparkFor("btc", 0.02, null)
        val b = MarketViewModel.sparkFor("eth", 0.02, null)
        assertEquals(24, a.size)
        assertEquals(a, MarketViewModel.sparkFor("btc", 0.02, null)) // deterministic
        assertTrue(a != b) // different phase per asset
    }

    @Test
    fun `synthetic envelope tapers to zero at both ends`() {
        val spark = MarketViewModel.sparkFor("gbp", 0.10, null)
        // first == delta * 0 (t=0) exactly; last == delta * 1 (t=1)
        assertEquals(0.0, spark.first(), 1e-12)
        assertEquals(0.10, spark.last(), 1e-12)
        // middle points stay inside a sane envelope (|delta| + amp headroom)
        assertTrue(spark.all { abs(it) < 0.10 + 0.10 * 0.45 * 1.1 })
    }
}
