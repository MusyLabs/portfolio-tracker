package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * CoinGecko market_chart — no key, tight rate limit. Fallback history source
 * for BTC/ETH when Binance klines fail.
 */
interface CoinGeckoRangeApi {

    @JsonClass(generateAdapter = true)
    data class Range(
        /** [ts_ms, price] pairs. */
        val prices: List<List<Double>>? = null,
    )

    @GET("api/v3/coins/{id}/market_chart")
    suspend fun marketChart(
        @Path("id") id: String,
        @Query("vs_currency") vsCurrency: String = "usd",
        @Query("days") days: Int,
    ): Range

    companion object {
        const val BASE_URL = "https://api.coingecko.com/"
    }
}
