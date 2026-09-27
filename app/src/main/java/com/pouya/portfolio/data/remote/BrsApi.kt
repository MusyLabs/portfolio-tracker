package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * BrsApi free Gold & Currency web service — live IRT prices for gold/coins,
 * USD/EUR/GBP, plus USD-quoted crypto and XAUUSD.
 * Endpoint: https://Api.BrsApi.ir/Market/Gold_Currency.php?key=...
 * Free plan: ~1500 req/day (documented), client enforces 300 per 5 min.
 * Response shape is loose/versioned → raw body + [BrsPrices.parse].
 */
interface BrsApi {

    @GET("Market/Gold_Currency.php")
    suspend fun goldCurrency(@Query("key") key: String): okhttp3.ResponseBody

    companion object {
        const val BASE_URL = "https://api.brsapi.ir/"
        const val LEGACY_BASE_URL = "https://brsapi.ir/"
    }
}

/**
 * Pure-Kotlin parsing of the BrsApi Gold_Currency payload (arrays of rows with
 * `symbol` / `price` / `change_percent` grouped under gold/currency/...).
 * No Android / Moshi dependency so it runs in plain JVM unit tests.
 */
object BrsPrices {

    /** assetId → BrsApi `symbol`. */
    val symbolFor: Map<String, String> = mapOf(
        "usd" to "USD",
        "eur" to "EUR",
        "gbp" to "GBP",
        "gold18" to "IR_GOLD_18K",
        "coin" to "IR_COIN_EMAMI",
    )

    /**
     * Extracts IRT prices (with 24h change %) for the requested asset ids from
     * one raw Gold_Currency payload. Prices are returned in Toman.
     */
    fun parse(rawJson: String, assetIds: Collection<String>): Map<String, Pair<Double, Double?>> {
        val wanted = assetIds.mapNotNull { id -> symbolFor[id]?.let { id to it } }.toMap()
        if (wanted.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, Pair<Double, Double?>>()
        for (id in wanted.keys) {
            if (out.containsKey(id)) continue
            val symbol = wanted.getValue(id)
            val body = symbolBlock(rawJson, symbol) ?: continue
            val price = IranPrices.parseDouble(capture(body, "\"price\"")?.trim()?.removeSurrounding("\"")) ?: continue
            if (price <= 0.0) continue
            val pct = IranPrices.parseDouble(capture(body, "\"change_percent\"")?.trim()?.removeSurrounding("\""))
            out[id] = price to pct?.takeIf { it.isFinite() }
        }
        return out
    }

    /** Best-effort USD→IRT from the payload ("USD" row, `price` in Toman). */
    fun usdToIrt(rawJson: String): Double? =
        parse(rawJson, listOf("usd"))["usd"]?.first

    /**
     * Finds the JSON object for one symbol inside the raw payload. Hand-rolled
     * brace matching: the payload mixes heterogeneous rows, so a strict adapter
     * would be brittle across schema versions.
     */
    private fun symbolBlock(rawJson: String, symbol: String): String? {
        val key = "\"symbol\":\"$symbol\""
        var idx = rawJson.indexOf(key)
        if (idx < 0) {
            // tolerate spaces after colons
            idx = Regex("\"symbol\"\\s*:\\s*\"${Regex.escape(symbol)}\"").find(rawJson)?.range?.first ?: return null
        }
        var start = rawJson.lastIndexOf('{', idx)
        if (start < 0) return null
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
            .find(body)?.groupValues?.getOrNull(1)
}
