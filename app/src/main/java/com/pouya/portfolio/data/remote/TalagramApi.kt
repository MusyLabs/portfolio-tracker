package com.pouya.portfolio.data.remote

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

/**
 * Talagram (talagram.org) price archive — TradingView-style symbol endpoint,
 * no key. Reachable from outside Iran (verified live 2026-09-27 from the
 * build VM, where tgju/tsetmc/codal are all DNS-sinkholed) — this is the
 * worldwide source for the Kahroba gold ETF (TSETMC stays the Iran-only
 * intraday primary, same split as ayar).
 *
 * GET https://talagram.org/symbol-archives?ticker={ticker}&from={from}&to={to}
 *     &countBack={n}&firstDataRequest=true
 *
 * Response: {"bars":[{"timestamp":"1789344000","open":223480,"high":224000,
 * "low":219723,"close":219950}, ...]} — timestamps are SECONDS, fund prices
 * are RIAL (same scale as TSETMC: kahroba ≈ 230,000 ≈ 23,000 toman, verified
 * 2026-09-27); callers divide by [TgjuHistory.RIALS_PER_TOMAN].
 */
interface TalagramApi {

    @GET("symbol-archives")
    suspend fun bars(
        @Query("ticker") ticker: String,
        @Query("from") from: Long,
        @Query("to") to: Long,
        @Query("countBack") countBack: Int,
        @Query("firstDataRequest") firstDataRequest: Boolean = true,
    ): ResponseBody

    companion object {
        const val BASE_URL = "https://talagram.org/"

        /** کهربا (Kahroba) gold ETF, صندوق طلای کهربا کاریزما. */
        const val TICKER_KAHROBA = "kahroba"

        /**
         * عیار (Ayar) gold ETF, صندوق طلای عیار مفید — verified live
         * 2026-10-05 (daily bars, rials, same scale as kahroba).
         */
        const val TICKER_AYAR = "ayar"

        fun make(client: OkHttpClient? = null): TalagramApi {
            val builder = (client?.newBuilder() ?: OkHttpClient.Builder())
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", TgjuHistoryApi.USER_AGENT)
                            .build(),
                    )
                }
            if (client == null) {
                builder.connectTimeout(15, TimeUnit.SECONDS)
                builder.readTimeout(25, TimeUnit.SECONDS)
            }
            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(builder.build())
                .addConverterFactory(MoshiConverterFactory.create())
                .build()
                .create(TalagramApi::class.java)
        }
    }
}

/**
 * Pure-Kotlin parsing of the talagram symbol-archives payload — no
 * Moshi/Android dependency, so it runs in plain JVM unit tests.
 *
 * Wire shape (verified live 2026-09-27):
 * `{"bars":[{"timestamp":"1789344000","low":219723,"high":224000,
 * "open":223480,"close":219950}, ...], "noData":false}`
 * The timestamp is sometimes a quoted string, sometimes a number; the same
 * tolerance applies to the OHLC fields. Bars are daily, ascending.
 */
object TalagramBars {

    /** Raw JSON → (epochMs, close RIAL) pairs, deduped by bar, sorted ascending. */
    fun parseCloses(rawJson: String): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        val seen = HashSet<Long>()
        for (bar in barObjects(rawJson)) {
            val ts = field(bar, "timestamp")?.toLongOrNull()?.takeIf { it > 0 } ?: continue
            val close = field(bar, "close")?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            val ms = ts * 1000L
            if (seen.add(ms)) out.add(ms to close)
        }
        return out.sortedBy { it.first }
    }

    /**
     * Latest usable close (RIAL) + change % vs the previous bar — the live
     * fallback for Kahroba when TSETMC is unreachable. Null when fewer than
     * two usable bars are present.
     */
    fun latestChange(rawJson: String): Pair<Double, Double?>? {
        val closes = parseCloses(rawJson)
        if (closes.size < 2) return null
        val prev = closes[closes.size - 2].second
        val last = closes.last().second
        if (prev <= 0.0) return null
        val pct = (last - prev) / prev * 100.0
        return last to pct.takeIf { it.isFinite() }
    }

    /** Raw texts of each {...} bar object inside the "bars" array. */
    private fun barObjects(rawJson: String): List<String> {
        val k = rawJson.indexOf("\"bars\"")
        if (k < 0) return emptyList()
        val a = rawJson.indexOf('[', k)
        if (a < 0) return emptyList()
        val out = ArrayList<String>()
        var depth = 0
        var objStart = -1
        var i = a
        while (i < rawJson.length) {
            when (rawJson[i]) {
                '{' -> {
                    if (depth == 0) objStart = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && objStart >= 0) {
                        out.add(rawJson.substring(objStart, i + 1))
                        objStart = -1
                    }
                }
                // End of the bars array (a ']' inside a bar has depth > 0).
                ']' -> if (depth == 0) break
            }
            i++
        }
        return out
    }

    /** Numeric value (quoted or bare) of one field inside a bar object. */
    private fun field(bar: String, name: String): String? =
        Regex("\"$name\"\\s*:\\s*\"?(-?[0-9][0-9.eE+-]*)\"?")
            .find(bar)?.groupValues?.getOrNull(1)
}
