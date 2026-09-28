package com.pouya.portfolio.widget

/**
 * Pure, Android-free math behind the Total Balance widget (v7.3).
 *
 * The provider itself only reads the local stores (DataStore `tx_list` +
 * the "asset_widget_cache" SharedPreferences) and feeds the results into
 * these functions, so the valuation logic is fully unit-testable here.
 * Mirrors PortfolioViewModel's BUY/SELL netting and effectiveUsd fallback
 * (IRT quote / usdToIrt when priceUsd is 0).
 */
object BalanceMath {

    data class Tx(val assetId: String, val isBuy: Boolean, val amount: Double)

    data class Quote(
        val priceUsd: Double?,
        val irtPrice: Double?,
        val pct24: Double?,
    )

    data class Totals(val totalUsd: Double, val deltaUsd: Double)

    /** Net BUY/SELL amounts per asset; dust (<= 1e-9) dropped. */
    fun netAmounts(txs: List<Tx>): Map<String, Double> {
        val net = HashMap<String, Double>()
        for (t in txs) {
            val sign = if (t.isBuy) 1.0 else -1.0
            net[t.assetId] = (net[t.assetId] ?: 0.0) + sign * t.amount
        }
        return net.filterValues { it > 1e-9 }
    }

    /**
     * Best usable USD price: the live USD rate, or — for Iran-priced assets
     * published with priceUsd = 0 — the direct IRT quote divided by the
     * current USD/IRT rate. Null = genuinely unpriced.
     */
    fun effectiveUsd(q: Quote, usdToIrt: Double): Double? {
        val usd = q.priceUsd
        if (usd != null && usd > 0.0) return usd
        val irt = q.irtPrice?.takeIf { it > 0.0 } ?: return null
        return if (usdToIrt > 0.0) irt / usdToIrt else null
    }

    /**
     * Total value + value-weighted 24h change across holdings.
     * Unpriced assets contribute nothing (same as the portfolio screen).
     */
    fun computeTotals(
        net: Map<String, Double>,
        quotes: Map<String, Quote>,
        usdToIrt: Double,
    ): Totals {
        var total = 0.0
        var delta = 0.0
        for ((id, amount) in net) {
            val q = quotes[id] ?: continue
            val eff = effectiveUsd(q, usdToIrt) ?: continue
            val value = amount * eff
            total += value
            val pct = q.pct24
            if (pct != null) delta += value * pct / 100.0
        }
        return Totals(total, delta)
    }

    /** 24h change as a percentage of yesterday's total. */
    fun changePct(totalUsd: Double, deltaUsd: Double): Double =
        if (totalUsd - deltaUsd != 0.0) deltaUsd / (totalUsd - deltaUsd) * 100.0 else 0.0
}
