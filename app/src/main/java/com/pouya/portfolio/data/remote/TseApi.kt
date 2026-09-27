package com.pouya.portfolio.data.remote

import com.squareup.moshi.JsonClass
import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Path

/**
 * TSETMC closing-price web service (cdn.tsetmc.com) — Iran-only reachability.
 *
 * Used for the `ayar` asset (صندوق طلای عیار مفید, insCode 34144395039913458):
 * - [closingPriceInfo]  → live quote (last close + pct change)
 * - [closingPriceDaily] → daily history
 *
 * The endpoints are unreachable outside Iran, so every call site must wrap
 * them in try/catch and fall back to cache — the repository treats these as
 * best-effort sources only.
 */
interface TseApi {

    @JsonClass(generateAdapter = true)
    data class ClosingPriceInfo(
        val insCode: String? = null,
        val closingPrice: Double? = null,
        val priceChangePercent: Double? = null,
        val lastDate: String? = null,
    )

    @GET("api/ClosingPrice/GetClosingPriceInfo/{insCode}")
    suspend fun closingPriceInfo(@Path("insCode") insCode: String): ResponseBody

    @GET("api/ClosingPrice/GetClosingPriceDailyList/{insCode}")
    suspend fun closingPriceDailyList(@Path("insCode") insCode: String): ResponseBody

    @GET("api/ClosingPrice/GetClosingPriceDaily/{insCode}")
    suspend fun closingPriceDaily(@Path("insCode") insCode: String): ResponseBody

    companion object {
        const val BASE_URL = "https://cdn.tsetmc.com/"
        const val AYAR_INS_CODE = "34144395039913458"

        /**
         * Kahroba gold ETF (صندوق طلای کهربا کاریزما). Cross-checked
         * 2026-09-28 against the app's AYAR_INS_CODE via the public
         * tsetmc-gold-arbitrage fund table (its عیار code matches ours).
         */
        const val KAHROBA_INS_CODE = "25559236668122210"

        /** Pure-Kotlin extraction of `closingPrice`/`priceChangePercent` from the raw TSE JSON. */
        fun parseClosingPrice(rawJson: String): Pair<Double, Double?>? {
            val price = IranPrices.parseDouble(capture(rawJson, "closingPrice")) ?: return null
            if (price <= 0.0) return null
            val pct = IranPrices.parseDouble(capture(rawJson, "priceChangePercent"))
            return price to pct?.takeIf { it.isFinite() }
        }

        private fun capture(body: String, field: String): String? =
            Regex("\"$field\"\\s*:\\s*(\"[^\"]*\"|-?[0-9][0-9.eE+-]*)")
                .find(body)?.groupValues?.getOrNull(1)

        /**
         * Parses `GetClosingPriceDailyList` — a JSON array of day objects with
         * `pClosing` (close), `priceChangePercent`-ish fields and a date.
         * Accepts either a bare array or an object wrapping `list`/`data`.
         * Returns (epochMs-of-day, close) pairs; unparseable rows are skipped.
         */
        fun parseDailyList(rawJson: String): List<Pair<Long, Double>> {
            val body = rawJson.substringAfter('[').substringBeforeLast(']')
            if (body.isBlank()) return emptyList()
            val out = ArrayList<Pair<Long, Double>>()
            for (obj in body.split('{')) {
                val close = IranPrices.parseDouble(capture(obj, "pClosing"))
                    ?: IranPrices.parseDouble(capture(obj, "closingPrice"))
                    ?: IranPrices.parseDouble(capture(obj, "close"))
                    ?: continue
                if (!close.isFinite() || close <= 0.0) continue
                val day = dateToEpoch(capture(obj, "dEven") ?: capture(obj, "date")
                    ?: capture(obj, "tradingDate"))
                if (day != null) out.add(day to close)
            }
            return out
        }

        /** TSE dates come as `yyyyMMddHHmmss` (dEven) or `yyyyMMdd`; null otherwise. */
        private fun dateToEpoch(raw: String?): Long? {
            val digits = raw?.filter { it.isDigit() } ?: return null
            return try {
                when {
                    digits.length >= 14 -> {
                        val d = java.time.LocalDateTime.parse(
                            digits.take(14),
                            java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"),
                        )
                        d.atOffset(ZoneI).toInstant().toEpochMilli()
                    }
                    digits.length == 8 -> {
                        val d = java.time.LocalDate.parse(
                            digits.take(8),
                            java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"),
                        )
                        d.atStartOfDay(ZoneI).toInstant().toEpochMilli()
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        private val ZoneI: java.time.ZoneOffset = java.time.ZoneOffset.ofHours(3)
    }
}
