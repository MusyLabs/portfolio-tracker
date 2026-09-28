package com.pouya.portfolio.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BalanceMathTest {

    @Test
    fun `netting buys minus sells`() {
        val net = BalanceMath.netAmounts(
            listOf(
                BalanceMath.Tx("btc", true, 1.0),
                BalanceMath.Tx("btc", true, 0.5),
                BalanceMath.Tx("btc", false, 0.25),
                BalanceMath.Tx("eth", true, 10.0),
            ),
        )
        assertEquals(1.25, net["btc"]!!, 1e-9)
        assertEquals(10.0, net["eth"]!!, 1e-9)
    }

    @Test
    fun `netting drops dust and fully sold assets`() {
        val net = BalanceMath.netAmounts(
            listOf(
                BalanceMath.Tx("btc", true, 1.0),
                BalanceMath.Tx("btc", false, 1.0),
                BalanceMath.Tx("eth", true, 1e-10),
            ),
        )
        assertEquals(0, net.size)
    }

    @Test
    fun `effectiveUsd prefers live usd price`() {
        val q = BalanceMath.Quote(priceUsd = 100.0, irtPrice = 5_000_000.0, pct24 = 1.0)
        assertEquals(100.0, BalanceMath.effectiveUsd(q, 50_000.0)!!, 1e-9)
    }

    @Test
    fun `effectiveUsd falls back to irt quote when usd is zero`() {
        val q = BalanceMath.Quote(priceUsd = 0.0, irtPrice = 5_000_000.0, pct24 = 1.0)
        assertEquals(100.0, BalanceMath.effectiveUsd(q, 50_000.0)!!, 1e-9)
    }

    @Test
    fun `effectiveUsd null when genuinely unpriced`() {
        assertNull(BalanceMath.effectiveUsd(BalanceMath.Quote(null, null, null), 50_000.0))
        assertNull(
            BalanceMath.effectiveUsd(
                BalanceMath.Quote(0.0, 5_000_000.0, null), 0.0,
            ),
        )
    }

    @Test
    fun `computeTotals values holdings and weights 24h change`() {
        val net = mapOf("btc" to 1.0, "ayar" to 100.0)
        val quotes = mapOf(
            "btc" to BalanceMath.Quote(60_000.0, null, 2.0), // +2% of 60k = +1200
            "ayar" to BalanceMath.Quote(0.0, 5_000_000.0, -1.0), // 100 * $100 = 10k, -1% = -100
        )
        val t = BalanceMath.computeTotals(net, quotes, 50_000.0)
        assertEquals(70_000.0, t.totalUsd, 1e-6)
        assertEquals(1_100.0, t.deltaUsd, 1e-6)
    }

    @Test
    fun `computeTotals skips assets with no price`() {
        val net = mapOf("btc" to 1.0, "ghost" to 5.0)
        val quotes = mapOf("btc" to BalanceMath.Quote(60_000.0, null, 0.0))
        val t = BalanceMath.computeTotals(net, quotes, 50_000.0)
        assertEquals(60_000.0, t.totalUsd, 1e-6)
        assertEquals(0.0, t.deltaUsd, 1e-9)
    }

    @Test
    fun `changePct is delta over yesterday total`() {
        // total 1100 after a +100 day -> 100/1000 = 10%
        assertEquals(10.0, BalanceMath.changePct(1100.0, 100.0), 1e-9)
        assertEquals(0.0, BalanceMath.changePct(0.0, 0.0), 1e-9)
    }
}
