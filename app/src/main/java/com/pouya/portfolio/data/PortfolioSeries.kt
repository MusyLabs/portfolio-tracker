package com.pouya.portfolio.data

/**
 * Portfolio-level series math (v7.6). Moved here from
 * feature.portfolio.HistorySeries so the background worker and the balance
 * widget share EXACTLY the same conversion logic as the on-screen chart —
 * one implementation, no drift.
 *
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
object PortfolioHistoryUnits {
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
 * [PortfolioHistoryUnits]); each point converts with the FX OF THAT DAY
 * (historical usd/toman + direct Iranian eur/toman series) so old values
 * are what they were worth then.
 *
 * The output STARTS at the first stamp where every holding has a price
 * (the "common start"). Points before it are skipped so a late-starting
 * series (e.g. a failed fetch) can no longer fake a jump: on the user's
 * phone the ayar history once failed mid-refresh and the chart jumped
 * +85% on the day it appeared — trimToCommonStart kills that class of bug.
 *
 * Identical semantics to the old feature-layer buildSeries; shared by the
 * on-screen 1D chart, the worker's cached 1D series, and the widget.
 */
fun buildPortfolioSeries(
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
                if (PortfolioHistoryUnits.isToman(id)) sumToman += (amounts[id] ?: 0.0) * cur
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
        val v = PortfolioHistoryUnits.toBaseAtTime(
            ts, sumUsd, sumToman, base,
            usdTomanHistory, eurIrtHistory, todayUsdToIrt, todayEurToIrt,
        ) ?: continue
        if (v.isFinite() && v >= 0.0) out.add(ts to v)
    }
    return out
}

/**
 * The cached 24h portfolio series (v7.6): refreshed by WidgetAssetRefreshWorker
 * from the same per-asset intraday sources as the on-screen 1D chart, read
 * locally (zero networking) by BalanceWidgetProvider. One file per base
 * currency; atomic temp+rename writes; bounded size.
 */
object PortfolioIntradayCache {
    private const val MAX_POINTS = 2000

    private fun fileFor(ctx: android.content.Context, base: String): java.io.File {
        val dir = java.io.File(ctx.filesDir, "portfolio_intraday").apply { mkdirs() }
        val safe = base.uppercase().replace(Regex("[^A-Z]"), "")
        return java.io.File(dir, "portfolio_1d_${safe.ifEmpty { "EUR" }}.json")
    }

    fun read(ctx: android.content.Context, base: String): List<Pair<Long, Double>> {
        return try {
            val f = fileFor(ctx, base)
            if (!f.exists()) return emptyList()
            val arr = org.json.JSONArray(f.readText())
            val out = ArrayList<Pair<Long, Double>>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONArray(i)
                val t = o.getLong(0)
                val v = o.getDouble(1)
                if (t > 0 && v.isFinite() && v >= 0.0) out.add(t to v)
            }
            out.sortedBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun write(ctx: android.content.Context, base: String, series: List<Pair<Long, Double>>) {
        try {
            val target = fileFor(ctx, base)
            val arr = org.json.JSONArray()
            series.takeLast(MAX_POINTS).forEach { (t, v) -> arr.put(org.json.JSONArray().put(t).put(v)) }
            val tmp = java.io.File(target.parent, target.name + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}

/**
 * Pure orchestration for the 24h portfolio series (v7.6): per-holding
 * intraday histories ([intradayOf], already in native units) + historical
 * FX legs ([fxOf]) → merged base-currency series with the live-total
 * anchor appended. [holdings] = (assetId, amount). Every holding needs at
 * least 2 real intraday points — a holding with no intraday source is
 * dropped from `per` and reported in [missingIds] instead of silently
 * understating the portfolio (the caller decides: honest empty state vs.
 * partial). Never throws.
 */
suspend fun buildPortfolio1d(
    holdings: List<Pair<String, Double>>,
    base: String,
    todayUsdToIrt: Double,
    todayEurToIrt: Double,
    liveTotalBase: Double,
    intradayOf: suspend (String) -> List<Pair<Long, Double>>,
    fxOf: suspend (assetId: String, days: Int) -> List<Pair<Long, Double>>,
): Pair<List<Pair<Long, Double>>, List<String>> {
    val amounts = holdings.filter { it.second > 1e-9 }
    if (amounts.isEmpty()) return emptyList<Pair<Long, Double>>() to emptyList()
    val per = ArrayList<Pair<String, Pair<Double, List<Pair<Long, Double>>>>>()
    val missing = ArrayList<String>()
    for ((id, amt) in amounts) {
        val intra = try {
            intradayOf(id)
                .filter { it.second.isFinite() && it.second >= 0.0 }
                .sortedBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
        if (intra.size >= 2) per.add(id to (amt to intra))
        else missing.add(id)
    }
    if (per.isEmpty()) return emptyList<Pair<Long, Double>>() to missing
    val usdTomanHist = try {
        fxOf("usd", 3650)
    } catch (_: Exception) {
        emptyList()
    }
    val eurIrtHist = try {
        fxOf("eur", 3650)
    } catch (_: Exception) {
        emptyList()
    }
    val built = buildPortfolioSeries(per, base, usdTomanHist, eurIrtHist, todayUsdToIrt, todayEurToIrt)
    val out = if (built.size >= 2 && liveTotalBase > 0.0) {
        built + (System.currentTimeMillis() to liveTotalBase)
    } else built
    return out to missing
}
