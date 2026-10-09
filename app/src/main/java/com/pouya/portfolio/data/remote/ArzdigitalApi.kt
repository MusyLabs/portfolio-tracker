package com.pouya.portfolio.data.remote

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

/**
 * Arzdigital (arzdigital.com) — Iranian crypto market data, reachable from
 * outside Iran (verified 2026-10-06). The homepage embeds a public,
 * keyless JS data file with live USDT/IRT (toman) price + 24h change in
 * IRT terms. USDT/IRT tracks the free-market USD/IRT within ~0.1%
 * (2026-10-06: 268,415 vs 268,700) — Pouya's call: use Tether instead of
 * the flaky tgju USD feed.
 *
 * GET https://arzdigital.com/wp-content/themes/arz-theme/assets/js/fiatsdata.js
 * → `var fiats = {"USDT":{...,"metrics":{"cmc":{
 *     "price_irt":268414.93, "price_change_percent_irt_24h":-0.21, ...}}}, ...};`
 */

/**
 * Arzdigital chart history API (reverse-engineered 2026-10-10): the coin
 * pages render Highcharts from this endpoint.
 *
 * GET https://gw.arzdigital.com/muninn/v1/chart?id=812&from={sec}&to={sec}&interval=30m
 * → {"status":"success","data":[[time_ms, usd, fx_str, ...], ...]}
 * Price in toman = usd * fx. id=812 is USDT (Tether).
 * Valid intervals: 30m, 6h, 12h, 1d, 2d (verified 2026-10-10).
 */
interface ArzdigitalChartApi {
    @GET("v1/chart")
    suspend fun chart(
        @Query("id") id: Int = 812,
        @Query("from") fromSec: Long,
        @Query("to") toSec: Long,
        @Query("interval") interval: String = "30m",
    ): ResponseBody

    companion object {
        const val BASE_URL = "https://gw.arzdigital.com/muninn/"
        const val USDT_ID = 812

        fun make(client: OkHttpClient? = null): ArzdigitalChartApi {
            val builder = (client?.newBuilder() ?: OkHttpClient.Builder())
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", TgjuHistoryApi.USER_AGENT)
                            .header("Referer", "https://arzdigital.com/")
                            .header("Accept", "application/json")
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
                .build()
                .create(ArzdigitalChartApi::class.java)
        }

        /**
         * Parses the muninn chart response into (epochMs, toman) pairs.
         * Each row: [time_ms, usd, fx_str, ...] → toman = usd * fx.
         * Returns empty list on any parse failure. Never throws.
         */
        fun parseChart(rawJson: String): List<Pair<Long, Double>> {
            return try {
                if (!rawJson.contains("\"status\":\"success\"") &&
                    !rawJson.contains("\"status\": \"success\"")) return emptyList()
                val dataIdx = rawJson.indexOf("\"data\"").takeIf { it >= 0 } ?: return emptyList()
                val arrStart = rawJson.indexOf('[', dataIdx).takeIf { it >= 0 } ?: return emptyList()
                // Find matching close bracket for the data array.
                var depth = 0
                var arrEnd = -1
                for (i in arrStart until rawJson.length) {
                    when (rawJsChar(rawJson, i)) {
                        '[' -> depth++
                        ']' -> {
                            depth--
                            if (depth == 0) { arrEnd = i; break }
                        }
                    }
                }
                if (arrEnd < 0) return emptyList()
                val out = ArrayList<Pair<Long, Double>>()
                // Each row: [time_ms, usd, "fx", ...]
                val rowRegex = Regex("\\[(\\d+),(\\d+\\.?\\d*),\"?(\\d+\\.?\\d*)\"?")
                for (m in rowRegex.findAll(rawJson.substring(arrStart, arrEnd + 1))) {
                    val ts = m.groupValues[1].toLongOrNull() ?: continue
                    val usd = m.groupValues[2].toDoubleOrNull() ?: continue
                    val fx = m.groupValues[3].toDoubleOrNull() ?: continue
                    val toman = usd * fx
                    if (ts > 0 && toman.isFinite() && toman > 0.0) {
                        out.add(ts to toman)
                    }
                }
                out.sortedBy { it.first }
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun rawJsChar(s: String, i: Int): Char = s[i]
    }
}

interface ArzdigitalApi {

    @GET("wp-content/themes/arz-theme/assets/js/fiatsdata.js")
    suspend fun fiatsData(): ResponseBody

    companion object {
        const val BASE_URL = "https://arzdigital.com/"

        fun make(client: OkHttpClient? = null): ArzdigitalApi {
            val builder = (client?.newBuilder() ?: OkHttpClient.Builder())
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", TgjuHistoryApi.USER_AGENT)
                            .header("Referer", "https://arzdigital.com/")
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
                .build()
                .create(ArzdigitalApi::class.java)
        }

        /**
         * Pure-Kotlin extraction of USDT's (price_irt toman, irt 24h %)
         * from the fiatsdata.js payload. Tolerates the `var fiats = ...;`
         * wrapper — finds the USDT block and reads the two fields.
         * Null = unusable body.
         */
        fun parseUsdt(rawJs: String): Pair<Double, Double?>? {
            // Isolate the USDT object: "USDT":{ ... } — brace-match from
            // the key so nested metric objects don't confuse us.
            val keyIdx = rawJs.indexOf("\"USDT\"") .takeIf { it >= 0 } ?: return null
            val objStart = rawJs.indexOf('{', keyIdx).takeIf { it >= 0 } ?: return null
            var depth = 0
            var objEnd = -1
            for (i in objStart until rawJs.length) {
                when (rawJs[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) { objEnd = i; break }
                    }
                }
            }
            if (objEnd < 0) return null
            val block = rawJs.substring(objStart, objEnd + 1)
            val price = Regex("\"price_irt\"\\s*:\\s*(-?[0-9][0-9.eE+-]*)")
                .find(block)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val pct = Regex("\"price_change_percent_irt_24h\"\\s*:\\s*(-?[0-9][0-9.eE+-]*)")
                .find(block)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() }
            return price to pct
        }

        /**
         * Implied 24h-ago USDT/IRT (toman) from the current price and
         * arzdigital's true IRT 24h %: the honest left endpoint of the USD 1D
         * series when no tick tape exists. Pure; unit-testable. Null when the
         * inputs can't form a real anchor.
         */
        fun anchor24hAgo(priceToman: Double, pct24h: Double?): Double? {
            val p = pct24h?.takeIf { it.isFinite() } ?: return null
            if (!priceToman.isFinite() || priceToman <= 0.0) return null
            return (priceToman / (1.0 + p / 100.0))
                .takeIf { it.isFinite() && it > 0.0 }
        }
    }
}
