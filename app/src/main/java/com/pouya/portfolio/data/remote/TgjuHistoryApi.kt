package com.pouya.portfolio.data.remote

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * TGJU (tgju.org) DataTables history API — no key.
 *
 * GET https://api.tgju.org/v1/market/indicator/summary-table-data/{slug}
 *     ?lang=fa&order_dir=asc&draw=1&start=N&length=M
 *
 * The endpoint answers only AJAX-looking requests: it needs the
 * `X-Requested-With: XMLHttpRequest` header plus a browser User-Agent, both
 * injected by [headersInterceptor] in [make] (a plain OkHttpClient gets
 * rejected).
 *
 * Verified live (2026-09-10): recordsTotal — price_dollar_rl=3947,
 * geram18=3499, sekee=4285, ime_fund_ayar=110, gc3=1497. One row:
 * [open, low, high, close, chgValueSpan, chgPctSpan, gregorianDate,
 * jalaliDate] — close is column 3, everything is in RIAL (÷10 → toman).
 *
 * The body is parsed with [TgjuHistory] (pure Kotlin, hand-rolled) instead of
 * a strict Moshi adapter: the payload contains lone backslashes and HTML span
 * cells that break schema-driven parsing.
 */
interface TgjuHistoryApi {

    @GET("v1/market/indicator/summary-table-data/{slug}")
    suspend fun rows(
        @Path("slug") slug: String,
        @Query("start") start: Int,
        @Query("length") length: Int,
        @Query("lang") lang: String = "fa",
        @Query("order_dir") orderDir: String = "asc",
        @Query("draw") draw: Int = 1,
    ): ResponseBody

    /**
     * Newest row first (order_dir=desc) — live-quote fallback via
     * [TgjuHistory.latestRial] when TSETMC is unreachable.
     */
    @GET("v1/market/indicator/summary-table-data/{slug}")
    suspend fun latest(
        @Path("slug") slug: String,
        @Query("start") start: Int = 0,
        @Query("length") length: Int = 10,
        @Query("lang") lang: String = "fa",
        @Query("order_dir") orderDir: String = "desc",
        @Query("draw") draw: Int = 1,
    ): ResponseBody

    /**
     * Today's real tick tape for one indicator (verified live 2026-09-29):
     * GET v1/market/indicator/today-table-data/{slug}?lang=fa →
     * {"data":[[price, "HH:MM:SS", change, change%, ...], ...]} — one row per
     * real tick, timestamps in Asia/Tehran, today only (a `date=` param is
     * ignored; the payload is empty while the market is closed). Prices are
     * RIAL (÷10 → toman). [TgjuTodayTicks.parse] turns the body into
     * (epochMs, toman) pairs; every valid tick is kept, none downsampled.
     */
    @GET("v1/market/indicator/today-table-data/{slug}")
    suspend fun todayTicks(
        @Path("slug") slug: String,
        @Query("lang") lang: String = "fa",
        @Query("date") date: String? = null,
    ): ResponseBody

    companion object {
        const val BASE_URL = "https://api.tgju.org/"

        /** Slugs verified live on api.tgju.org. */
        const val SLUG_USD = "price_dollar_rl"
        const val SLUG_GOLD18 = "geram18"
        const val SLUG_COIN = "sekee"

        /**
         * Free-market EUR (یورو) + GBP (پوند) — same DataTables family as
         * SLUG_USD. Slugs mirror TgjuBulkApi.slugFor and the profile pages
         * tgju.org/profile/price_eur + /price_gbp (verified 2026-09-29).
         * NOTE: bank_eur is the official/bank rate — price_eur is the FREE
         * market rate, consistent with price_dollar_rl. Pouya's correction
         * (2026-09-29): EUR/GBP history must come from these direct
         * Iranian-market series — the Frankfurter cross-rate (EUR/USD ×
         * USD/IRT) assumes no-arbitrage and drops the real Iranian
         * premium/discount.
         */
        const val SLUG_EUR = "price_eur"
        const val SLUG_GBP = "price_gbp"

        /**
         * Ayar gold ETF feed. ime_fund_ayar only starts 2026/02/22 but is the
         * exact continuation of the gc3 series (gc3 close 2026/02/24 = 521,198
         * = ime_fund_ayar close same day, verified live) → the Ayar history is
         * the merge of both slugs, ime_fund_ayar preferred on overlap.
         */
        const val SLUG_AYAR = "ime_fund_ayar"
        const val SLUG_AYAR_LEGACY = "gc3"

        /**
         * Kahroba gold ETF feed. Profile page tgju.org/profile/ime_fund_kahroba
         * confirmed live 2026-09-27 (price 231,924 rial = talagram close the
         * same day); gc12 is the legacy profile slug, mirroring the
         * ayar/gc3 pair. Used as the worldwide live-quote fallback between
         * TSETMC and talagram. History stays on talagram bars.
         */
        const val SLUG_KAHROBA = "ime_fund_kahroba"
        const val SLUG_KAHROBA_LEGACY = "gc12"

        const val HEADER_X_REQUESTED_WITH = "XMLHttpRequest"

        /** Fixed browser UA — tgju rejects absent/unknown User-Agents. */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        /** Injects the mandatory AJAX headers on every request. */
        fun headersInterceptor(): Interceptor = Interceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("X-Requested-With", HEADER_X_REQUESTED_WITH)
                    .header("User-Agent", USER_AGENT)
                    .build(),
            )
        }

        /** Retrofit instance with the header interceptor (own client if none given). */
        fun make(client: OkHttpClient? = null): TgjuHistoryApi {
            val builder = (client?.newBuilder() ?: OkHttpClient.Builder())
                .addInterceptor(headersInterceptor())
            if (client == null) {
                builder.connectTimeout(15, TimeUnit.SECONDS)
                builder.readTimeout(25, TimeUnit.SECONDS)
            }
            return Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(builder.build())
                .addConverterFactory(MoshiConverterFactory.create())
                .build()
                .create(TgjuHistoryApi::class.java)
        }
    }
}

/**
 * Pure-Kotlin parsing and pagination of the tgju DataTables payload — no
 * Moshi/Android dependency, so it runs in plain JVM unit tests.
 *
 * Wire shape (verified live):
 *
 * ```
 * {"draw":"1","recordsTotal":3947,"recordsFiltered":3947,"data":[
 *   ["13,700","13,700","13,700","13,700",
 *    "<span class=\"high\" dir=\"ltr\">260<\/span>",
 *    "<span class=\"high\" dir=\"ltr\">1.93%<\/span>",
 *    "2011\/11\/26","1390\/09\/05"], ...]}
 * ```
 *
 * Columns: 0=open, 1=low, 2=high, 3=CLOSE, 4/5=change cells wrapped in HTML
 * spans, 6=Gregorian date `YYYY/MM/DD`, 7=Jalali date. Prices are RIAL and
 * converted ÷10 to TOMAN. Escaping is irregular (lone backslashes, `\/`
 * separators, `\"` attribute quotes), so the body is normalized before the
 * bracket-matched row scan and quote-aware cell split.
 */
object TgjuHistory {

    /** Rows requested per page in [fetchAll]. */
    const val PAGE = 500

    /** RIAL → TOMAN factor. */
    const val RIALS_PER_TOMAN = 10.0

    private val SPAN_TAGS = Regex("<[^>]*>")
    private val TOTAL_REGEX = Regex("\"recordsTotal\"\\s*:\\s*\"?(\\d+)\"?")
    private val GREGORIAN_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd")

    /** Rows the server reports for the indicator (0 = unknown). */
    fun recordsTotal(rawJson: String): Int =
        TOTAL_REGEX.find(rawJson)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

    /**
     * One payload → (epochMs UTC midnight, close TOMAN) pairs, deduped by day
     * and sorted ascending. Rows without a valid close or Gregorian date are
     * skipped. The Jalali column (7) is deliberately ignored — it can hold
     * day numbers like 30/31 that break naive date parsers.
     */
    fun parse(rawJson: String): List<Pair<Long, Double>> = toToman(parseRial(rawJson))

    /**
     * Newest [days] points of an ascending series. [days] is CALENDAR days
     * (what the UI's 1Y/1M tabs mean): the cutoff is `now - days` so a
     * 6-trading-days-per-week feed (gold ≈ 305 rows/year) no longer makes
     * the "1Y" tab span ~16.5 months. Rows before the cutoff are dropped;
     * when the series is entirely older, an empty list returns.
     */
    fun recent(series: List<Pair<Long, Double>>, days: Int): List<Pair<Long, Double>> {
        if (days <= 0) return emptyList()
        if (series.isEmpty()) return series
        val cutoff = System.currentTimeMillis() - days.toLong() * 24L * 60L * 60L * 1000L
        return series.dropWhile { it.first < cutoff }
    }

    /**
     * Merges two day-keyed series: [primary] values win on overlap (used to
     * join Ayar feeds — ime_fund_ayar over the legacy gc3 series).
     */
    fun merge(
        primary: List<Pair<Long, Double>>,
        fallback: List<Pair<Long, Double>>,
    ): List<Pair<Long, Double>> {
        if (primary.isEmpty()) return fallback
        if (fallback.isEmpty()) return primary
        val byTs = TreeMap<Long, Double>()
        for ((ts, v) in fallback) byTs[ts] = v
        for ((ts, v) in primary) byTs[ts] = v
        return byTs.entries.map { it.key to it.value }
    }

    /**
     * Paged fetch: [PAGE]-row pages from start=0 until [recordsTotal] is
     * covered. `call(start, length)` performs the request and returns the raw
     * body; a null return aborts the CURRENT page but is retried [retries]
     * times with a short backoff first — tgju rate-limits bursts (the app
     * fires gold+usd+gc3+ime pages back-to-back on refresh) and a dropped
     * middle page silently truncated whole series (user bug: ayar jumped
     * +85% mid-chart when its legacy feed failed). A page that returns rows
     * after retries keeps what was collected so far and stops. Never throws.
     * `pageSize` overrides the page size (tests); the production path always
     * uses [PAGE]. `call` is the LAST parameter so the trailing-lambda call
     * sites (`fetchAll { start, length -> ... }`) bind correctly.
     */
    suspend fun fetchAll(
        pageSize: Int = PAGE,
        maxPages: Int = 40,
        retries: Int = 2,
        call: suspend (start: Int, length: Int) -> String?,
    ): List<Pair<Long, Double>> {
        if (pageSize <= 0) return emptyList()
        val collected = ArrayList<Pair<LocalDate, Double>>()
        var total = -1
        var start = 0
        var pages = 0
        while (total < 0 || start < total) {
            if (pages >= maxPages) break
            var raw: String? = null
            for (attempt in 0..retries) {
                raw = try {
                    call(start, pageSize)
                } catch (_: Exception) {
                    null
                }
                if (raw != null) break
                if (attempt < retries) {
                    backoffMs(attempt)
                }
            }
            if (raw == null) break
            pages++
            var pageRows = parseRial(raw)
            if (total < 0) {
                total = recordsTotal(raw)
                if (total <= 0) return toToman(pageRows) // single-shot payload
            }
            // A 200 with an EMPTY page while rows remain is the rate-limit
            // signature, not the archive end: retry once after a pause, then
            // give up instead of silently truncating the series.
            if (pageRows.isEmpty() && start < total) {
                delay(1_500)
                val retryRaw = try {
                    call(start, pageSize)
                } catch (_: Exception) {
                    null
                }
                if (retryRaw != null) pageRows = parseRial(retryRaw)
            }
            if (pageRows.isEmpty()) break
            collected.addAll(pageRows)
            start += pageSize
        }
        return toToman(collected)
    }

    /** Small linear backoff between failed page retries: 400ms, 800ms, … */
    private suspend fun backoffMs(attempt: Int) {
        delay(400L * (attempt + 1))
    }


    /**
     * Latest close (RIAL) + change % from an `order_dir=desc&length=1`
     * payload — the live-quote fallback for Ayar when TSETMC is unreachable.
     * First data row = newest. Null = unusable body.
     */
    fun latestRial(rawJson: String): Pair<Double, Double?>? {
        // Poisoned-row guard (2026-12-25): tgju's ime_fund_ayar archive
        // alternates real closes (~657,299 rials) with a stale 514,215 row
        // carrying a fresh date and a fake +27.85% change. Taking row 0
        // blindly showed 51,422 toman instead of ~65,305. With up to 10
        // rows, drop closes more than 15% from the median close and take
        // the newest survivor; pct is recomputed vs the next survivor so
        // the poisoned row's fake change never surfaces.
        val rows = parseRial(rawJson).sortedByDescending { it.first }
        if (rows.isEmpty()) return null
        if (rows.size < 3) {
            // Too few rows to judge: keep the original first-row behavior,
            // reading pct from the payload cell.
            val body = filterSemicolon(rawJson)
            val k = body.indexOf("\"data\"")
            if (k < 0) return null
            val a = body.indexOf('[', k)
            if (a < 0) return null
            val rend = body.indexOf(']', a)
            if (rend < 0) return null
            val cells = splitCells(body.substring(a + 1, rend))
            if (cells.size < 8) return null
            val pct = IranPrices.parseDouble(stripSpan(cells[5]).removeSuffix("%"))
                ?.takeIf { it.isFinite() }
            return rows.first().second to pct
        }
        val closes = rows.map { it.second }.sorted()
        val median = closes[closes.size / 2]
        val sane = rows.filter { kotlin.math.abs(it.second / median - 1.0) <= 0.15 }
        if (sane.isEmpty()) return null
        val last = sane.first().second
        val prev = sane.getOrNull(1)?.second
        val pct = prev?.takeIf { it > 0.0 }?.let { (last - it) / it * 100.0 }
        return last to pct?.takeIf { it.isFinite() }
    }

    // ---------- internals (wired together by [parse] / [fetchAll]) ----------

    /** (Gregorian day, close RIAL) — the unit-raw intermediate. */
    private fun parseRial(rawJson: String): List<Pair<LocalDate, Double>> {
        val body = filterSemicolon(rawJson)
        val k = body.indexOf("\"data\"")
        if (k < 0) return emptyList()
        val a = body.indexOf('[', k)
        if (a < 0) return emptyList()
        var depth = 0
        var end = -1
        for (i in a until body.length) {
            val c = body[i]
            if (c == '[') {
                depth++
            } else if (c == ']') {
                depth--
                if (depth == 0) {
                    end = i
                    break
                }
            }
        }
        if (end < 0) return emptyList()
        val out = ArrayList<Pair<LocalDate, Double>>()
        for (rowBody in splitRows(body.substring(a + 1, end))) {
            val cells = splitCells(rowBody)
            if (cells.size < 8) continue
            val day = try {
                LocalDate.parse(stripSpan(cells[6]), GREGORIAN_FORMAT)
            } catch (_: Exception) {
                null
            } ?: continue
            val close = IranPrices.parseDouble(stripSpan(cells[3])) ?: continue
            if (close <= 0.0) continue
            out.add(day to close)
        }
        return out
    }

    /** RIAL → TOMAN (÷10), last value per day wins, sorted by time ascending. */
    private fun toToman(rows: List<Pair<LocalDate, Double>>): List<Pair<Long, Double>> {
        val byDay = LinkedHashMap<LocalDate, Double>()
        for ((day, rial) in rows) {
            if (rial > 0.0) byDay[day] = rial
        }
        return byDay.entries
            .map { (day, rial) -> day.toUtcEpochMs() to rial / RIALS_PER_TOMAN }
            .sortedBy { it.first }
    }

    /**
     * Drops stray backslashes that are NOT JSON escapes. The wire body leaves
     * lone `\` characters inside some span cells; a blanket strip would also
     * destroy the `\"` attribute quotes and `\/` date separators, so each
     * backslash is inspected: `\"` and `\/` survive, a bare `\` is removed.
     */
    private fun filterSemicolon(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                when (text[i + 1]) {
                    '"' -> {
                        sb.append('\\').append('"')
                        i += 2
                    }
                    '/' -> {
                        sb.append('/')
                        i += 2
                    }
                    else -> i += 1
                }
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }

    /** Splits the outer `data` array body into raw per-row inner texts. */
    private fun splitRows(dataBody: String): List<String> {
        val rows = ArrayList<String>()
        var i = 0
        while (i < dataBody.length) {
            val rs = dataBody.indexOf('[', i)
            if (rs < 0) break
            var depth = 0
            var rend = -1
            var j = rs
            while (j < dataBody.length) {
                val c = dataBody[j]
                if (c == '[') {
                    depth++
                } else if (c == ']') {
                    depth--
                    if (depth == 0) {
                        rend = j
                        break
                    }
                }
                j++
            }
            if (rend < 0) break
            rows.add(dataBody.substring(rs + 1, rend))
            i = rend + 1
        }
        return rows
    }

    /** Comma split honouring quotes and JSON escapes (in-cell commas kept). */
    private fun splitCells(rowBody: String): List<String> {
        val cells = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < rowBody.length) {
            val c = rowBody[i]
            if (c == '\\' && i + 1 < rowBody.length) {
                sb.append(c).append(rowBody[i + 1])
                i += 2
                continue
            }
            if (c == '"') inQuotes = !inQuotes
            if (c == ',' && !inQuotes) {
                cells.add(sb.toString())
                sb.setLength(0)
            } else {
                sb.append(c)
            }
            i += 1
        }
        cells.add(sb.toString())
        return cells
    }

    /** Removes wrapping quotes and inline `<span>` tags from one cell. */
    private fun stripSpan(cell: String): String {
        var t = cell.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length - 1)
        }
        return SPAN_TAGS.replace(t, "").trim()
    }

    private fun LocalDate.toUtcEpochMs(): Long =
        atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
