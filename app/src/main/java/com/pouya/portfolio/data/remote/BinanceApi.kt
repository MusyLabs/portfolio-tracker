package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

/** Binance spot 24h ticker — no key. */
interface BinanceApi {

    @JsonClass(generateAdapter = true)
    data class Ticker24h(
        val symbol: String? = null,
        /** JSON string like "97123.45". */
        val lastPrice: String? = null,
        /** JSON string like "1.23". */
        val priceChangePercent: String? = null,
    )

    @GET("api/v3/ticker/24hr")
    suspend fun ticker24h(@Query("symbol") symbol: String): Ticker24h

    companion object {
        const val BASE_URL = "https://api.binance.com/"
    }
}
