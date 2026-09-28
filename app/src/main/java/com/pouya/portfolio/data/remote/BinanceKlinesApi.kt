package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Binance klines (daily candles) — no key. Primary BTC/ETH history source.
 * Returns raw arrays: [openTime, open, high, low, close, ...] (JSON strings).
 */
interface BinanceKlinesApi {

    @GET("api/v3/klines")
    suspend fun klines(
        @Query("symbol") symbol: String,
        @Query("interval") interval: String = "1d",
        @Query("limit") limit: Int = 30,
        /**
         * v7.6 delta sync: inclusive lower bound (ms) for the first kline.
         * Null (default) preserves the old full-range behavior.
         */
        @Query("startTime") startTime: Long? = null,
    ): List<List<String>>

    companion object {
        const val BASE_URL = "https://api.binance.com/"
    }
}
