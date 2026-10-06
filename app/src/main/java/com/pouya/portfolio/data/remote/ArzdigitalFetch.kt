package com.pouya.portfolio.data.remote

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Arzdigital USDT/IRT fetcher — direct OkHttp (no Retrofit).
 * Fetches the public fiatsdata.js and extracts USDT price_irt + 24h %.
 */
object ArzdigitalFetch {

    private const val URL = "https://arzdigital.com/wp-content/themes/arz-theme/assets/js/fiatsdata.js"
    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Returns (price_irt toman, irt 24h %) or null on any failure.
     * Blocking — call from a background dispatcher.
     */
    fun fetchUsdt(): Pair<Double, Double?>? {
        return try {
            val req = Request.Builder()
                .url(URL)
                .header("User-Agent", UA)
                .header("Referer", "https://arzdigital.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                ArzdigitalApi.parseUsdt(body)
            }
        } catch (_: Exception) {
            null
        }
    }
}
