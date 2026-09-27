package com.pouya.portfolio.data.remote

import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Url
import retrofit2.http.Query

/**
 * Yahoo Finance chart API via the r.jina.ai reader proxy.
 *
 * Direct calls to query1.finance.yahoo.com are blocked from most datacenter
 * IPs (connection reset); r.jina.ai relays them without a key for low-volume
 * use. The proxy wraps the JSON in a small markdown header
 * ("Title: ...\nURL Source: ...\n\nMarkdown Content:\n"), so
 * [stripProxyEnvelope] removes everything before the first "{".
 *
 * Used for oil (BZ=F / CL=F) and US stocks (AAPL, MSFT, NVDA, TSLA, AMZN):
 * one call gives the live quote (`meta`) plus up to 3 months of daily bars.
 * The body is parsed with [YahooChart.parse] (pure Kotlin, brace-matched)
 * instead of a strict Moshi adapter because the reader-proxy envelope makes
 * the payload non-JSON until stripped.
 */
interface YahooApi {

    // MUST be a @Url parameter: a static @GET path would override BASE_URL
    // (r.jina.ai proxy) and go straight to Yahoo — blocked from Iran/DC IPs.
    @GET
    suspend fun chart(
        @Url url: String,
        @Query("interval") interval: String = "1d",
        @Query("range") range: String = "1mo",
    ): ResponseBody

    companion object {
        const val BASE_URL = "https://r.jina.ai/"

        /** Proxy-relayed chart URL for one symbol (r.jina.ai reader). */
        fun proxiedChartUrl(symbol: String): String =
            "https://r.jina.ai/https://query1.finance.yahoo.com/v8/finance/chart/$symbol"

        /** Yahoo symbols for our non-Iran assets. */
        val symbolFor: Map<String, String> = mapOf(
            "brent" to "BZ=F",
            "wti" to "CL=F",
            "aapl" to "AAPL",
            "msft" to "MSFT",
            "nvda" to "NVDA",
            "tsla" to "TSLA",
            "amzn" to "AMZN",
        )

        /** Strips the reader-proxy markdown header, leaving pure JSON. */
        fun stripProxyEnvelope(raw: String): String {
            val idx = raw.indexOf('{')
            return if (idx > 0) raw.substring(idx) else raw
        }
    }
}

/** Parsed Yahoo chart response: live quote meta + daily (ts, close) bars. */
data class YahooQuote(
    val symbol: String?,
    val price: Double?,
    val previousClose: Double?,
    /** (epochMs, close) sorted ascending, nulls/zero prices dropped. */
    val daily: List<Pair<Long, Double>>,
)

object YahooChart {

    /**
     * Pure-Kotlin parse of a (proxy-stripped) Yahoo chart payload. No Moshi
     * dependency, so it is unit-testable on the JVM and resilient to schema
     * additions (unknown fields are simply ignored).
     */
    fun parse(rawJson: String): YahooQuote? {
        val body = YahooApi.stripProxyEnvelope(rawJson)
        val price = numberAfter(body, "\"regularMarketPrice\"")
        val prev = numberAfter(body, "\"chartPreviousClose\"")
            ?: numberAfter(body, "\"previousClose\"")
        val symbol = stringAfter(body, "\"symbol\"")
        val daily = extractCloses(body)
        if (price == null && daily.isEmpty()) return null
        return YahooQuote(symbol, price, prev, daily)
    }

    /** Pulls the `close` array and pairs it with the `timestamp` array. */
    private fun extractCloses(body: String): List<Pair<Long, Double>> {
        val stamps = numberListAfter(body, "\"timestamp\"")
        val closes = numberListAfter(body, "\"close\"")
        if (stamps.isEmpty() || closes.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Double>>(minOf(stamps.size, closes.size))
        for (i in stamps.indices) {
            if (i >= closes.size) break
            val ts = stamps[i] ?: continue
            val v = closes[i] ?: continue
            if (!v.isFinite() || v <= 0.0) continue
            out.add((ts * 1000.0).toLong() to v)
        }
        return out.sortedBy { it.first }
    }

    /** `[a,b,...]` after the field name, numbers or nulls. */
    private fun numberListAfter(body: String, field: String): List<Double?> {
        val key = Regex(Regex.escape(field) + "\\s*:\\s*\\[")
            .find(body)?.range?.last ?: return emptyList()
        val end = body.indexOf(']', key)
        if (end < 0) return emptyList()
        return body.substring(key + 1, end).split(',')
            .map { IranPrices.parseDouble(it.trim()) }
    }

    private fun numberAfter(body: String, field: String): Double? =
        Regex(Regex.escape(field) + "\\s*:\\s*(-?[0-9][0-9.eE+-]*|null)")
            .find(body)?.groupValues?.getOrNull(1)
            ?.let { IranPrices.parseDouble(it) }

    private fun stringAfter(body: String, field: String): String? =
        Regex(Regex.escape(field) + "\\s*:\\s*\"([^\"]*)\"")
            .find(body)?.groupValues?.getOrNull(1)
}
