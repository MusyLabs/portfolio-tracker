package com.pouya.portfolio.feature.portfolio

import com.pouya.portfolio.core.util.CurrencyConverter

/**
 * Historical price UNIT per asset id — [HistoryApi.getDaily] returns each
 * asset's history in its NATIVE archive unit:
 *  - USD: crypto (Binance/CoinGecko), fiat EUR/GBP (Frankfurter USD rates),
 *    oil + US stocks (Yahoo).
 *  - IRT (toman): tgju archives (usd / gold18 / coin / ayar).
 */
object HistoryUnits {
    /** Assets whose getDaily() series is TOMAN. Everything else is USD. */
    val TOMAN = setOf("usd", "gold18", "coin", "ayar", "kahroba")

    fun isToman(assetId: String): Boolean = assetId.lowercase() in TOMAN

    /** Historical usd→toman price at [ts] from the tgju 'usd' series (forward-fill). */
    private fun usdTomanAt(ts: Long, usdTomanSeries: List<Pair<Long, Double>>): Double? {
        var px: Double? = null
        for (p in usdTomanSeries) {
            if (p.first <= ts) px = p.second else break
        }
        return px?.takeIf { it.isFinite() && it > 0.0 }
    }

    /** Historical eur→usd at [ts] from the Frankfurter series (forward-fill). */
    private fun eurToUsdAt(ts: Long, eurUsdSeries: List<Pair<Long, Double>>): Double? {
        var px: Double? = null
        for (p in eurUsdSeries) {
            if (p.first <= ts) px = p.second else break
        }
        return px?.takeIf { it.isFinite() && it > 0.0 }
    }

    /**
     * Converts a historical portfolio total to the base currency AT THE TIME
     * of the point. [sumUsd] = holdings × USD-native historical prices.
     * [sumToman] = holdings × toman-native historical prices.
     * Uses HISTORICAL fx (tgju usd/toman series + Frankfurter EUR/USD), not
     * today's rates — exactly what the user asked: «با قیمت یورو همون زمان».
     * Falls back to [todayUsdToIrt]/[todayEurToUsd] when the series has no
     * data at/before [ts] (very old points), never returns a negative value.
     */
    fun toBaseAtTime(
        ts: Long,
        sumUsd: Double,
        sumToman: Double,
        base: String,
        usdTomanSeries: List<Pair<Long, Double>>,
        eurUsdSeries: List<Pair<Long, Double>>,
        todayUsdToIrt: Double,
        todayEurToUsd: Double,
    ): Double? {
        val anyUsd = sumUsd.isFinite() && sumUsd > 0.0
        val anyToman = sumToman.isFinite() && sumToman > 0.0
        if (!anyUsd && !anyToman) return null
        val u2i = usdTomanAt(ts, usdTomanSeries)
            ?.takeIf { it > 0.0 }
            ?: todayUsdToIrt.takeIf { it > 0.0 }
            ?: return if (anyUsd) sumUsd else null
        val e2u = eurToUsdAt(ts, eurUsdSeries)
            ?.takeIf { it > 0.0 }
            ?: todayEurToUsd.takeIf { it > 0.0 }
            ?: 1.0
        val totalUsd = (if (anyUsd) sumUsd else 0.0) + (if (anyToman) sumToman / u2i else 0.0)
        return CurrencyConverter.convert(totalUsd, "USD", base, u2i, e2u)
    }
}

/**
 * Merges per-asset histories into one portfolio-value series in the base
 * currency. Per-asset histories arrive in mixed native units (see
 * [HistoryUnits]); each point converts with the FX OF THAT DAY (historical
 * usd/toman + eur/usd series) so old values are what they were worth then.
 *
 * The output STARTS at the first stamp where every holding has a price
 * (the "common start"). Points before it are skipped so a late-starting
 * series (e.g. a failed fetch) can no longer fake a jump: on the user's
 * phone the ayar history once failed mid-refresh and the chart jumped
 * +85% on the day it appeared — trimToCommonStart kills that class of bug.
 */
internal fun buildSeries(
    perAsset: List<Pair<String, Pair<Double, List<Pair<Long, Double>>>>>,
    base: String,
    usdTomanHistory: List<Pair<Long, Double>>,
    eurToUsdHistory: List<Pair<Long, Double>>,
    todayUsdToIrt: Double,
    todayEurToUsd: Double,
): List<Pair<Long, Double>> {
    val byId = perAsset
        .filter { (id, v) -> v.first > 1e-9 && v.second.isNotEmpty() }
        .associate { (id, v) -> id to v.second.sortedBy { it.first } }
    if (byId.isEmpty()) return emptyList()
    val stamps = byId.values.flatMap { it.map { p -> p.first } }.toSortedSet()
    val amounts = perAsset.associate { (id, v) -> id to v.first }
    val last = HashMap<String, Double>()
    val out = ArrayList<Pair<Long, Double>>(stamps.size)
    var allPresent = false
    for (ts in stamps) {
        var sumUsd = 0.0
        var sumToman = 0.0
        var any = false
        var all = true
        for ((id, pts) in byId) {
            // Last known price at or before ts (forward-fill for missing days).
            var px: Double? = null
            for (p in pts) {
                if (p.first <= ts) px = p.second else break
            }
            if (px != null) last[id] = px
            val cur = last[id]
            if (cur != null && cur.isFinite() && cur >= 0.0) {
                if (HistoryUnits.isToman(id)) sumToman += (amounts[id] ?: 0.0) * cur
                else sumUsd += (amounts[id] ?: 0.0) * cur
                any = true
            } else {
                all = false
            }
        }
        if (!any) continue
        // Common start: only plot once EVERY holding has a value (directly
        // or carried forward). Before that, skip — a partial portfolio
        // understates the value and fakes growth when the rest appears.
        if (!all && !allPresent) continue
        if (all) allPresent = true
        val v = HistoryUnits.toBaseAtTime(
            ts, sumUsd, sumToman, base,
            usdTomanHistory, eurToUsdHistory, todayUsdToIrt, todayEurToUsd,
        ) ?: continue
        if (v.isFinite() && v >= 0.0) out.add(ts to v)
    }
    return out
}
