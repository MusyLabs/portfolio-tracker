package com.pouya.portfolio.feature.portfolio

/**
 * Historical price UNIT per asset id — [HistoryApi.getDaily] returns each
 * asset's history in its NATIVE archive unit:
 *  - USD: crypto (Binance/CoinGecko), oil + US stocks (Yahoo).
 *  - IRT (toman): tgju archives (usd / gold18 / coin / ayar / eur / gbp).
 *
 * eur/gbp: DIRECT Iranian-market series (tgju price_eur/price_gbp),
 * toman-native. Pouya's correction 2026-09-29: EUR/GBP trade in Iran
 * with their own premium/discount, so their history must NOT be derived
 * as global EUR/USD × USD/IRT. Frankfurter survives only inside the
 * documented cold-cache cross-rate fallback in HistoryApi — the EUR
 * display leg is the direct Iranian eur/toman series itself.
 */
object HistoryUnits {
    /** Assets whose getDaily() series is TOMAN. Everything else is USD. */
    val TOMAN = setOf("usd", "eur", "gbp", "gold18", "coin", "ayar", "kahroba")

    fun isToman(assetId: String): Boolean = assetId.lowercase() in TOMAN

    /** Historical usd→toman price at [ts] from the tgju 'usd' series (forward-fill). */
    private fun usdTomanAt(ts: Long, usdTomanSeries: List<Pair<Long, Double>>): Double? {
        var px: Double? = null
        for (p in usdTomanSeries) {
            if (p.first <= ts) px = p.second else break
        }
        return px?.takeIf { it.isFinite() && it > 0.0 }
    }

    /**
     * Historical DIRECT Iranian eur→toman at [ts] from the tgju 'eur'
     * series (price_eur, forward-fill). This is the Iranian-market EUR
     * price — it carries the real premium/discount and is NOT global
     * EUR/USD × USD/IRT (Pouya's 2026-09-29 correction).
     */
    private fun eurIrtAt(ts: Long, eurIrtSeries: List<Pair<Long, Double>>): Double? {
        var px: Double? = null
        for (p in eurIrtSeries) {
            if (p.first <= ts) px = p.second else break
        }
        return px?.takeIf { it.isFinite() && it > 0.0 }
    }

    /**
     * Converts a historical portfolio total to the base currency AT THE TIME
     * of the point. [sumUsd] = holdings × USD-native historical prices.
     * [sumToman] = holdings × toman-native historical prices.
     * Uses HISTORICAL fx — tgju usd/toman + the DIRECT Iranian eur/toman
     * series (price_eur) — not today's rates. Exactly what the user asked:
     * «با قیمت یورو همون زمان»: the EUR leg is the Iranian-market EUR
     * price of that day, never global EUR/USD × USD/IRT.
     * Falls back to [todayUsdToIrt]/[todayEurToIrt] when the series has no
     * data at/before [ts] (very old points), never returns a negative value.
     */
    fun toBaseAtTime(
        ts: Long,
        sumUsd: Double,
        sumToman: Double,
        base: String,
        usdTomanSeries: List<Pair<Long, Double>>,
        eurIrtSeries: List<Pair<Long, Double>>,
        todayUsdToIrt: Double,
        todayEurToIrt: Double,
    ): Double? {
        val anyUsd = sumUsd.isFinite() && sumUsd > 0.0
        val anyToman = sumToman.isFinite() && sumToman > 0.0
        if (!anyUsd && !anyToman) return null
        val u2i = usdTomanAt(ts, usdTomanSeries)
            ?.takeIf { it > 0.0 }
            ?: todayUsdToIrt.takeIf { it > 0.0 }
            ?: return if (anyUsd) sumUsd else null
        val totalToman = (if (anyToman) sumToman else 0.0) + (if (anyUsd) sumUsd * u2i else 0.0)
        return when (base.uppercase()) {
            "IRT" -> totalToman
            "USD" -> totalToman / u2i
            else -> { // EUR: direct Iranian eur/toman of that day
                val e2i = eurIrtAt(ts, eurIrtSeries)?.takeIf { it > 0.0 }
                    ?: todayEurToIrt.takeIf { it > 0.0 }
                    ?: return null
                totalToman / e2i
            }
        }
    }
}

/**
 * Merges per-asset histories into one portfolio-value series in the base
 * currency. Per-asset histories arrive in mixed native units (see
 * [HistoryUnits]); each point converts with the FX OF THAT DAY (historical
 * usd/toman + direct Iranian eur/toman series) so old values are what they
 * were worth then.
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
    eurIrtHistory: List<Pair<Long, Double>>,
    todayUsdToIrt: Double,
    todayEurToIrt: Double,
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
            usdTomanHistory, eurIrtHistory, todayUsdToIrt, todayEurToIrt,
        ) ?: continue
        if (v.isFinite() && v >= 0.0) out.add(ts to v)
    }
    return out
}
