package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

/** Kraken public ticker — no key. BTC pair is XBTUSD. */
interface KrakenApi {

    @JsonClass(generateAdapter = true)
    data class TickerResponse(
        val error: List<String>? = null,
        /** Key varies (e.g. "XXBTZUSD"); the repository reads the first value. */
        val result: Map<String, PairTicker>? = null,
    )

    @JsonClass(generateAdapter = true)
    data class PairTicker(
        /** Last trade closed: [price, lot]. */
        val c: List<String>? = null,
        /** VWAP: [today, last 24h]. */
        val p: List<String>? = null,
        /** Today's opening price. */
        val o: String? = null,
    )

    @GET("0/public/Ticker")
    suspend fun ticker(@Query("pair") pair: String): TickerResponse

    companion object {
        const val BASE_URL = "https://api.kraken.com/"
    }
}
