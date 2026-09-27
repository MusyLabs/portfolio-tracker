package com.pouya.portfolio.data.remote

import okhttp3.ResponseBody
import retrofit2.http.GET

/**
 * Legacy GitHub mirror of Navasan data (fiat.json / gold.json).
 *
 * v2: superseded by BrsApi (key embedded, single call per refresh). Kept only
 * because [IranPrices] parsing helpers still live in this file — no production
 * call site remains.
 */
interface IranMirrorApi {

    @GET("HosseinOdd/Navasan-API/main/data/fiat.json")
    suspend fun fiat(): ResponseBody

    @GET("HosseinOdd/Navasan-API/main/data/gold.json")
    suspend fun gold(): ResponseBody

    companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/"
    }
}

/**
 * Pure-Kotlin numeric normalization used by every loose-JSON source
 * (BrsApi, TSETMC, Yahoo CSV-ish fields). No Android / Moshi dependency,
 * so it runs in plain JVM unit tests as well as on Android.
 */
object IranPrices {

    fun parseDouble(raw: String?): Double? {
        if (raw == null) return null
        val t = raw.trim().replace(",", "").replace("٬", "").replace(" ", "")
        if (t.isEmpty() || t == "—" || t == "-" || t.equals("null", ignoreCase = true)) return null
        return t.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}
