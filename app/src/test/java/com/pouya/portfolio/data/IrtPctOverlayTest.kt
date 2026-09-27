package com.pouya.portfolio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression test for the "widgets always show 0.00%" bug (2026-09-13).
 *
 * Root cause: the free tgju bulk snapshot carries live PRICES but its "dp"
 * change resets to 0 at midnight (verified live: bulk dp=0 for usd/gold18
 * while BrsApi reported usd -0.89 / gold18 -1.11 the same evening). The bulk
 * block filled every missing instrument first, so the BrsApi block — gated
 * on "still missing" — never ran and the zero pct stuck all the way into
 * the widget cache. Same shape for ayar inside Iran: TSETMC answers with a
 * live price but a null change, and the tgju-history fallback is skipped
 * because the price slot is already filled.
 *
 * Fix contract: [RealMarketFetcher.overlayPct] upgrades a null/zero pct
 * from an authoritative overlay while ALWAYS keeping the live price.
 */
class IrtPctOverlayTest {

    @Test
    fun `zero pct is upgraded keeping the live bulk price`() {
        val cur: MutableMap<String, Pair<Double, Double?>> = mutableMapOf(
            "usd" to (233_900.0 to 0.0),
            "gold18" to (2_391_680.0 to 0.0),
        )
        val overlay = mapOf(
            "usd" to (233_900.0 to -0.89),
            "gold18" to (2_391_680.0 to -1.11),
        )
        RealMarketFetcher.overlayPct(cur, overlay, listOf("usd", "gold18"))

        assertEquals(233_900.0, cur.getValue("usd").first, 1e-9)
        assertEquals(-0.89, cur.getValue("usd").second!!, 1e-9)
        assertEquals(-1.11, cur.getValue("gold18").second!!, 1e-9)
    }

    @Test
    fun `non-zero pct is never overwritten by the overlay`() {
        val cur: MutableMap<String, Pair<Double, Double?>> =
            mutableMapOf("usd" to (233_900.0 to 0.82))
        RealMarketFetcher.overlayPct(cur, mapOf("usd" to (233_900.0 to -0.89)), listOf("usd"))

        assertEquals(0.82, cur.getValue("usd").second!!, 1e-9)
    }

    @Test
    fun `missing id is inserted whole from the overlay`() {
        val cur = mutableMapOf<String, Pair<Double, Double?>>()
        RealMarketFetcher.overlayPct(cur, mapOf("coin" to (239_495_000.0 to -0.63)), listOf("coin"))

        assertEquals(239_495_000.0, cur.getValue("coin").first, 1e-9)
        assertEquals(-0.63, cur.getValue("coin").second!!, 1e-9)
    }

    @Test
    fun `null pct upgraded but zero overlay never wipes a value`() {
        val cur: MutableMap<String, Pair<Double, Double?>> =
            mutableMapOf("ayar" to (65_294.1 to null))
        RealMarketFetcher.overlayPct(cur, mapOf("ayar" to (65_294.1 to 1.11)), listOf("ayar"))
        assertEquals(1.11, cur.getValue("ayar").second!!, 1e-9)

        // Overlay with zero pct must not touch an existing real pct.
        RealMarketFetcher.overlayPct(cur, mapOf("ayar" to (65_294.1 to 0.0)), listOf("ayar"))
        assertEquals(1.11, cur.getValue("ayar").second!!, 1e-9)
    }

    @Test
    fun `ids outside the requested scope are untouched`() {
        val cur: MutableMap<String, Pair<Double, Double?>> =
            mutableMapOf("usd" to (233_900.0 to 0.0))
        RealMarketFetcher.overlayPct(cur, mapOf("eur" to (272_260.0 to -0.92)), listOf("usd"))

        assertTrue(!cur.containsKey("eur"))
        assertEquals(0.0, cur.getValue("usd").second!!, 1e-9)
    }
}
