package com.pouya.portfolio.data.remote

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * TGJU bulk snapshot (call1..call4.tgju.org/ajax.json) — ONE plain request
 * that carries EVERY instrument at once (no DataTables pagination → no
 * rate-limit storm). Used as the live fallback for the IRT-priced assets:
 * when BrsApi fails or tsetmc/tgju indicator endpoints hiccup, a single bulk
 * call restores usd/eur/gbp/gold18/coin/ayar. Prices arrive in RIAL
 * (÷10 → toman).
 */
object TgjuBulkApi {

    /** Mirrors tried in order — same payload on every host. */
    val HOSTS = listOf(
        "https://call1.tgju.org/",
        "https://call2.tgju.org/",
        "https://call3.tgju.org/",
        "https://call4.tgju.org/",
    )

    /** assetId → bulk slug. All rows are RIAL; ÷10 → toman. */
    val slugFor: Map<String, String> = mapOf(
        "usd" to "price_dollar_rl",
        "eur" to "price_eur",
        "gbp" to "price_gbp",
        "gold18" to "geram18",
        "coin" to "sekee",
        "ayar" to "ime_fund_ayar",
    )

    /**
     * Dependency-free parse: raw payload → assetId → (toman, changePercent).
     * Hand-rolled brace matching (the payload is one big flat object, so a
     * strict adapter adds nothing) — runs in plain JVM unit tests.
     */
    fun parse(rawJson: String): Map<String, Pair<Double, Double?>> {
        val out = HashMap<String, Pair<Double, Double?>>()
        for ((id, slug) in slugFor) {
            val row = objectBlock(rawJson, "\"$slug\"") ?: continue
            val p = capture(row, "\"p\"")?.replace(",", "")?.toDoubleOrNull() ?: continue
            val toman = p / 10.0
            if (toman <= 0.0) continue
            val dp = capture(row, "\"dp\"")?.toDoubleOrNull()
            out[id] = toman to dp?.takeIf { it.isFinite() }
        }
        return out
    }

    /**
     * Freshness of a bulk row: the "ts" field ("2026-10-03 16:53:14", Tehran
     * local, no zone suffix) → epoch millis, or null when absent/unparseable.
     * Lets callers accept only live rows and ignore ancient ones (some slugs
     * sit months stale in the same payload).
     */
    fun priceTs(rawJson: String, slug: String): Long? {
        val row = objectBlock(rawJson, "\"$slug\"") ?: return null
        val ts = capture(row, "\"ts\"") ?: return null
        return try {
            LocalDateTime.parse(ts, TS_FORMAT).atZone(TEHRAN).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    private val TS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val TEHRAN: ZoneId = ZoneId.of("Asia/Tehran")

    /** First balanced { } object opened right after [key]. */
    private fun objectBlock(rawJson: String, key: String): String? {
        // Match the FULL "key":{ token — indexOf(key) alone can hit a longer
        // slug that merely STARTS with this key (e.g. price_eur_* vs price_eur).
        val idx = Regex(Regex.escape(key) + "\\s*:\\s*\\{").find(rawJson)?.range?.first
            ?: return null
        val start = rawJson.indexOf('{', idx).takeIf { it >= 0 } ?: return null
        var depth = 0
        for (i in start until rawJson.length) {
            when (rawJson[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return rawJson.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun capture(body: String, field: String): String? =
        Regex(Regex.escape(field) + "\\s*:\\s*(\"[^\"]*\"|-?[0-9][0-9.eE+-]*)")
            .find(body)?.groupValues?.getOrNull(1)?.trim()?.removeSurrounding("\"")
}
