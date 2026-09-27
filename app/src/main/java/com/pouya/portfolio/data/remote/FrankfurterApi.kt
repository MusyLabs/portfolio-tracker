package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Frankfurter (ECB reference rates) — no key.
 * Latest + time-series for EUR-based pairs. Used for EUR/GBP quotes and
 * EURUSD daily history.
 */
interface FrankfurterApi {

    @JsonClass(generateAdapter = true)
    data class Latest(
        val amount: Double? = null,
        val base: String? = null,
        val date: String? = null,
        val rates: Map<String, Double>? = null,
    )

    @JsonClass(generateAdapter = true)
    data class TimeSeries(
        val amount: Double? = null,
        val base: String? = null,
        val start_date: String? = null,
        val end_date: String? = null,
        /** day → (currency → rate). */
        val rates: Map<String, Map<String, Double>>? = null,
    )

    @GET("v1/latest")
    suspend fun latest(@Query("symbols") symbols: String): Latest

    @GET("v1/{start}..{end}")
    suspend fun timeseries(
        @Path("start") start: String,
        @Path("end") end: String,
        @Query("symbols") symbols: String,
    ): TimeSeries

    companion object {
        const val BASE_URL = "https://api.frankfurter.dev/"
    }
}
