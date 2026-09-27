package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * CoinGecko markets — no key, rate limit ~10-15/min.
 * Only used third in the crypto chain to stay under the limit.
 */
interface CoinGeckoApi {

    @JsonClass(generateAdapter = true)
    data class Market(
        val id: String? = null,
        val current_price: Double? = null,
        val price_change_percentage_24h: Double? = null,
    )

    @GET("api/v3/coins/markets")
    suspend fun markets(
        @Query("vs_currency") vsCurrency: String = "usd",
        @Query("ids") ids: String,
    ): List<Market>

    companion object {
        const val BASE_URL = "https://api.coingecko.com/"
    }
}
