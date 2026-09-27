package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path

/** CoinPaprika ticker — no key, last link in the crypto fallback chain. */
interface CoinPaprikaApi {

    @JsonClass(generateAdapter = true)
    data class QuoteUsd(
        val price: Double? = null,
        val percent_change_24h: Double? = null,
    )

    @JsonClass(generateAdapter = true)
    data class Quotes(
        val USD: QuoteUsd? = null,
    )

    @JsonClass(generateAdapter = true)
    data class Ticker(
        val id: String? = null,
        val quotes: Quotes? = null,
    )

    @GET("v1/tickers/{id}")
    suspend fun ticker(@Path("id") id: String): Ticker

    companion object {
        const val BASE_URL = "https://api.coinpaprika.com/"
    }
}
