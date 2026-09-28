package com.pouya.portfolio.feature.portfolio

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the mixed-unit history fix: tgju assets (usd/eur/gbp/gold18/coin/
 * ayar) come from getDaily in TOMAN, everything else in USD. buildSeries
 * must convert each point with the FX OF THAT DAY (historical usd/toman +
 * DIRECT Iranian eur/toman), not today's rates and never treating toman
 * as USD (user bug report: €434M start point / +929% fake growth / €2,586
 * wrong tooltip). Pouya's 2026-09-29 correction: eur/gbp are toman-native
 * Iranian-market series (tgju price_eur/price_gbp) — the EUR display leg
 * is the Iranian eur/toman price of that day, never global EUR/USD ×
 * USD/IRT.
 */
class HistorySeriesTest {

    private val usdToIrt = 60_000.0
    private val eurToIrt = 69_600.0 // live Iranian EUR toman (cross 1.16 × 60k)

    @Test
    fun `unit map covers exactly the tgju assets`() {
        for (id in listOf("usd", "eur", "gbp", "gold18", "coin", "ayar", "kahroba")) {
            assertTrue(HistoryUnits.isToman(id))
        }
        for (id in listOf("btc", "eth", "brent", "wti", "aapl", "msft", "nvda", "tsla", "amzn")) {
            assertFalse(HistoryUnits.isToman(id))
        }
    }

    @Test
    fun `series mixes toman and usd holdings with EUR base using historical fx`() {
        // Day 1000: gold18 = 2.4M toman/g, usd = 60k toman,
        // Iranian EUR = 66,000 toman (direct price_eur series).
        // 1 g gold18 → 2.4M toman; 0.001 BTC → 60 USD → 3.6M toman.
        val per = listOf(
            "gold18" to (1.0 to listOf(1_000L to 2_400_000.0)),
            "btc" to (0.001 to listOf(1_000L to 60_000.0)),
        )
        val usdHist = listOf(1_000L to 60_000.0)
        val eurIrtHist = listOf(1_000L to 66_000.0)
        val out = buildSeries(per, "EUR", usdHist, eurIrtHist, 60_000.0, 69_600.0)
        assertEquals(1, out.size)
        assertEquals(6_000_000.0 / 66_000.0, out[0].second, 1e-6)
    }

    @Test
    fun `forward fill keeps last known price across gaps`() {
        val per = listOf(
            "gold18" to (1.0 to listOf(1_000L to 2_400_000.0)),
            "btc" to (0.001 to listOf(1_000L to 60_000.0, 2_000L to 61_000.0)),
        )
        val usdHist = listOf(1_000L to 60_000.0, 2_000L to 60_000.0)
        val out = buildSeries(per, "USD", usdHist, emptyList(), 60_000.0, 69_600.0)
        assertEquals(2, out.size)
        assertEquals(100.0, out[0].second, 1e-6) // 40 + 60
        assertEquals(101.0, out[1].second, 1e-6) // gold18 carried forward + new btc
    }

    @Test
    fun `IRT base converts usd holdings with historical rate`() {
        val per = listOf("btc" to (0.001 to listOf(1_000L to 60_000.0)))
        val usdHist = listOf(1_000L to 60_000.0)
        val out = buildSeries(per, "IRT", usdHist, emptyList(), 60_000.0, 69_600.0)
        // 60 USD x 60,000 toman/USD (historical) = 3,600,000 toman
        assertEquals(3_600_000.0, out[0].second, 1e-6)
    }

    @Test
    fun `ground truth Feb 2025 portfolio equals real EUR value`() {
        // Verified live from tgju on 2026-09-10:
        // gold18 2025/02/25 = 67,184,000 rial = 6,718,400 toman/g
        // usd    2025/02/25 = 925,950 rial = 92,595 toman
        // ayar gc3 2025/02/25 = 196,731 rial = 19,673.1 toman
        // Direct Iranian EUR/IRT 2025/02/25 ≈ 97,500 toman (tgju price_eur;
        // the Frankfurter cross that day was 1.0497 × 92,595 = 97,191 —
        // the Iranian price carries its own premium, which is exactly why
        // the direct series is used). Holdings: 114 g gold18 + 35,707 ayar.
        val t = 1_740_460_800_000L // 2025-02-25 UTC midnight
        val per = listOf(
            "gold18" to (114.0 to listOf(t to 6_718_400.0)),
            "ayar" to (35_707.0 to listOf(t to 19_673.1)),
        )
        val usdHist = listOf(t to 92_595.0)
        val eurIrtHist = listOf(t to 97_500.0)
        val out = buildSeries(per, "EUR", usdHist, eurIrtHist, 233_800.0, 271_000.0)
        assertEquals(1, out.size)
        // Correct ≈ 15,060 EUR (NOT €2,586, NOT €434M).
        assertEquals(
            (114.0 * 6_718_400.0 + 35_707.0 * 19_673.1) / 97_500.0,
            out[0].second, 1e-6,
        )
        assertTrue(out[0].second < 20_000.0)
    }

    @Test
    fun `absurd legacy value can no longer appear`() {
        val t = 1_740_460_800_000L
        val per = listOf("gold18" to (114.0 to listOf(t to 2_434_250.0)))
        val out = buildSeries(per, "EUR", listOf(t to 60_000.0), listOf(t to 69_600.0), 233_800.0, 271_000.0)
        val eur = out[0].second
        // 114 × 2,434,250 / 69,600 ≈ 3,987 EUR — nowhere near 239M.
        assertTrue(abs(eur - 114.0 * 2_434_250.0 / 69_600.0) < 1e-6)
        assertTrue(eur < 10_000.0)
    }

    @Test
    fun `missing historical fx falls back to today rates`() {
        val per = listOf("gold18" to (1.0 to listOf(1_000L to 2_400_000.0)))
        val out = buildSeries(per, "USD", emptyList(), emptyList(), 60_000.0, 69_600.0)
        assertEquals(40.0, out[0].second, 1e-6)
    }

    @Test
    fun `zero rate yields null point not crash`() {
        val per = listOf("gold18" to (1.0 to listOf(1_000L to 2_400_000.0)))
        val out = buildSeries(per, "IRT", emptyList(), emptyList(), 0.0, 69_600.0)
        assertEquals(0, out.size)
    }

    @Test
    fun `series with a late-starting holding starts at the common date`() {
        // Regression for the user's +85%/+98% fake jumps: ayar's feed failed
        // mid-refresh on the phone, so ayar only had recent rows and the old
        // buildSeries plotted gold-only values first — the chart then jumped
        // on the day ayar appeared. Now points before EVERY holding has a
        // value are trimmed.
        val per = listOf(
            "gold18" to (1.0 to listOf(1_000L to 2_400_000.0, 2_000L to 2_500_000.0)),
            "ayar" to (1.0 to listOf(2_000L to 60_000.0)), // starts late!
        )
        val usdHist = listOf(1_000L to 60_000.0, 2_000L to 60_000.0)
        val out = buildSeries(per, "USD", usdHist, emptyList(), 60_000.0, 69_600.0)
        assertEquals(1, out.size)
        assertEquals(2_000L, out[0].first)
        // Both toman-native: (2,500,000 + 60,000) / 60,000 usd-toman = 42.67 USD
        assertEquals(2_560_000.0 / 60_000.0, out[0].second, 1e-6)
    }
}
