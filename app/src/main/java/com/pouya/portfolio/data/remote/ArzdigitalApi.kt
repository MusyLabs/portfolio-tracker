package com.pouya.portfolio.data.remote

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import java.util.concurrent.TimeUnit

/**
 * Arzdigital USDT/IRT — public fiatsdata.js, no key.
 * Pouya's call: use Tether price for USD (tracks within ~0.1%).
 * Reachable worldwide (verified 2026-10-06).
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
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                            .header("Referer", "https://arzdigital.com/")
                            .build()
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
                .create(ArzdigitalApi::class.java)
        }

        fun parseUsdt(rawJs: String): Pair<Double, Double?>? {
            val keyIdx = rawJs.indexOf("\"USDT\"")
            if (keyIdx < 0) return null
            val objStart = rawJs.indexOf('{', keyIdx)
            if (objStart < 0) return null
            var depth = 0
            var objEnd = -1
            var i = objStart
            while (i < rawJs.length) {
                val ch = rawJs[i]
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        objEnd = i
                        break
                    }
                }
                i++
            }
            if (objEnd < 0) return null
            val block = rawJs.substring(objStart, objEnd + 1)
            val priceMatch = Regex("\"price_irt\"\\s*:\\s*(-?[0-9][0-9.eE+\\-]*)").find(block)
            val price = priceMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (price == null || !price.isFinite() || price <= 0.0) return null
            val pctMatch = Regex("\"price_change_percent_irt_24h\"\\s*:\\s*(-?[0-9][0-9.eE+\\-]*)").find(block)
            val pct = pctMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }
            return price to pct
        }
    }
}
