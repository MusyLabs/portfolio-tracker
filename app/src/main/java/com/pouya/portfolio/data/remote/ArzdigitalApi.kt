package com.pouya.portfolio.data.remote

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET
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
