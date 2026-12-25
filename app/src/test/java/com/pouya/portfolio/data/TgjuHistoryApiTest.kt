package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.BinanceKlinesApi
import com.pouya.portfolio.data.remote.CoinGeckoRangeApi
import com.pouya.portfolio.data.remote.FrankfurterApi
import com.pouya.portfolio.data.remote.TgjuHistory
import com.pouya.portfolio.data.remote.TgjuHistoryApi
import com.pouya.portfolio.data.remote.TseApi
import com.pouya.portfolio.data.remote.YahooApi
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun tgjuBody(raw: String): ResponseBody =
    raw.toResponseBody("application/json".toMediaType())

/**
 * Byte-exact shapes of live api.tgju.org DataTables responses (verified live
 * on 2026-09-10). Row = [open, low, high, CLOSE, chgValSpan, chgPctSpan,
 * gregorian, jalali]; close is column 3; prices are RIAL with thousands
 * commas; change cells are wrapped in inline `<span>` tags; dates carry `\/`
 * separators; some jalali cells hold day numbers like 30/31 that must never
 * be parsed as the date. Raw strings keep the wire bytes verbatim.
 */
private const val TGJU_DOLLAR_PAGE1 = """
{"draw":"1","recordsTotal":5,"recordsFiltered":5,"data":[
["13,700","13,700","13,700","13,700","<span class=\"high\" dir=\"ltr\">260<\/span>","<span class=\"high\" dir=\"ltr\">1.93%<\/span>","2011\/11\/26","1390\/09\/05"],
["13,440","13,440","13,440","13,440","<span class=\"high\" dir=\"ltr\">90<\/span>","<span class=\"high\" dir=\"ltr\">0.67%<\/span>","2011\/11\/27","1390\/09\/06"],
["13,500","13,500","13,500","13,500","<span class=\"high\" dir=\"ltr\">60<\/span>","<span class=\"high\" dir=\"ltr\">0.45%<\/span>","2011\/11\/28","1391\/02\/30"],
["13,900","13,900","13,900","-","<span class=\"\" dir=\"ltr\">-<\/span>","-","2011\/11\/29","1390\/09\/08"]]
}
"""

/**
 * Pagination fixtures: recordsTotal=501 forces a second page at start=500
 * (first page holds rows 1–2 of a 501-row archive, second page the two
 * newest). Mirrors how the real archive paginates 500 rows at a time.
 */
private const val TGJU_PAGE_A = """
{"draw":"1","recordsTotal":501,"recordsFiltered":501,"data":[
["13,700","13,700","13,700","13,700","<span class=\"high\" dir=\"ltr\">260<\/span>","<span class=\"high\" dir=\"ltr\">1.93%<\/span>","2011\/11\/26","1390\/09\/05"],
["13,440","13,440","13,440","13,440","<span class=\"high\" dir=\"ltr\">90<\/span>","<span class=\"high\" dir=\"ltr\">0.67%<\/span>","2011\/11\/27","1390\/09\/06"]]
}
"""

private const val TGJU_PAGE_B = """
{"draw":"2","recordsTotal":501,"recordsFiltered":501,"data":[
["14,250","14,200","14,300","14,250","<span class=\"high\" dir=\"ltr\">500<\/span>","<span class=\"high\" dir=\"ltr\">3.64%<\/span>","2011\/11\/30","1390\/09\/09"],
["14,480","14,400","14,600","14,480","<span class=\"high\" dir=\"ltr\">230<\/span>","<span class=\"high\" dir=\"ltr\">1.61%<\/span>","2011\/12\/01","1390\/09\/10"]]
}
"""

private const val TGJU_GOLD18_PAGE = """
{"draw":"1","recordsTotal":3499,"recordsFiltered":3499,"data":[
["1,000,000","1,000,000","1,000,000","1,000,000","<span class=\"low\" dir=\"ltr\">30000<\/span>","<span class=\"low\" dir=\"ltr\">3%<\/span>","2013\/07\/22","1392\/04\/31"],
["9,900,000","9,800,000","10,000,000","9,950,000","<span class=\"high\" dir=\"ltr\">10000<\/span>","<span class=\"high\" dir=\"ltr\">0.10%<\/span>","2026\/09\/09","1405\/06\/18"]]
}
"""

private const val TGJU_SEKEE_PAGE = """
{"draw":"1","recordsTotal":4285,"recordsFiltered":4285,"data":[
["2,300,100,000","2,349,950,000","2,350,100,000","2,349,950,000","<span class=\"low\" dir=\"ltr\">70150000<\/span>","<span class=\"low\" dir=\"ltr\">2.99%<\/span>","2026\/09\/08","1405\/06\/17"],
["2,399,800,000","2,399,800,000","2,420,100,000","2,420,100,000","<span class=\"low\" dir=\"ltr\">70150000<\/span>","<span class=\"low\" dir=\"ltr\">2.99%<\/span>","2026\/09\/09","1405\/06\/18"]]
}
"""

/** Legacy Ayar series (gc3): 2019→2026/08/10, 1497 rows live. */
private const val TGJU_AYAR_GC3_PAGE = """
{"draw":"1","recordsTotal":1497,"recordsFiltered":1497,"data":[
["533,900","533,900","535,050","535,050","<span class=\"high\" dir=\"ltr\">9000<\/span>","<span class=\"high\" dir=\"ltr\">1.71%<\/span>","2026\/02\/22","1404\/12\/03"],
["529,505","525,550","529,990","526,050","<span class=\"high\" dir=\"ltr\">4852<\/span>","<span class=\"high\" dir=\"ltr\">0.93%<\/span>","2026\/02\/23","1404\/12\/04"],
["520,000","514,000","522,000","521,198","<span class=\"low\" dir=\"ltr\">-4852<\/span>","<span class=\"low\" dir=\"ltr\">-0.92%<\/span>","2026\/02\/24","1404\/12\/05"],
["511,750","509,102","513,400","509,102","<span class=\"low\" dir=\"ltr\">2898<\/span>","<span class=\"low\" dir=\"ltr\">0.57%<\/span>","2026\/08\/09","1405\/05\/18"],
["511,750","509,102","513,400","512,000","<span class=\"low\" dir=\"ltr\">2898<\/span>","<span class=\"low\" dir=\"ltr\">0.57%<\/span>","2026\/08\/10","1405\/05\/19"]]
}
"""

/** Current Ayar feed (ime_fund_ayar), preferred on overlap with gc3. */
private const val TGJU_AYAR_IME_PAGE = """
{"draw":"1","recordsTotal":110,"recordsFiltered":110,"data":[
["533,900","533,900","535,050","535,050","<span class=\"high\" dir=\"ltr\">9000<\/span>","<span class=\"high\" dir=\"ltr\">1.71%<\/span>","2026\/02\/22","1404\/12\/03"],
["520,000","514,000","522,000","521,198","<span class=\"low\" dir=\"ltr\">-4852<\/span>","<span class=\"low\" dir=\"ltr\">-0.92%<\/span>","2026\/02\/24","1404\/12\/05"],
["507,000","505,000","508,500","507,999","<span class=\"low\" dir=\"ltr\">-4001<\/span>","<span class=\"low\" dir=\"ltr\">-0.78%<\/span>","2026\/08\/10","1405\/05\/19"],
["660,500","514,215","669,997","660,200","<span class=\"high\" dir=\"ltr\">13211<\/span>","<span class=\"high\" dir=\"ltr\">2.04%<\/span>","2026\/09\/09","1405\/06\/18"]]
}
"""

/** order_dir=desc&length=1 live-quote fallback: newest row first. */
private const val TGJU_AYAR_LATEST_DESC = """
{"draw":"1","recordsTotal":110,"recordsFiltered":110,"data":[
["660,500","514,215","669,997","660,200","<span class=\"high\" dir=\"ltr\">13211<\/span>","<span class=\"high\" dir=\"ltr\">2.04%<\/span>","2026\/09\/09","1405\/06\/18"]]
}
"""

/**
 * Fake TGJU endpoint serving canned pages per slug (page index = start/500;
 * past the last page the last body repeats, matching the fixed-archive
 * fixtures). `fail` throws on every call; empty map serves empty archives.
 */
private class TgjuFakeApi(
    private val pagesBySlug: Map<String, List<String>> = emptyMap(),
    private val latestBody: String? = null,
    var fail: Boolean = false,
) : TgjuHistoryApi {
    val callCount = mutableMapOf<String, Int>()
    val starts = mutableListOf<Pair<String, Int>>()

    private fun body(slug: String, start: Int): ResponseBody {
        if (fail) throw IOException("tgju down")
        starts.add(slug to start)
        callCount[slug] = (callCount[slug] ?: 0) + 1
        val pages = pagesBySlug[slug] ?: return tgjuBody(
            """{"draw":"1","recordsTotal":0,"recordsFiltered":0,"data":[]}""",
        )
        val index = start / TgjuHistory.PAGE
        return tgjuBody(pages[if (index < pages.size) index else pages.lastIndex])
    }

    override suspend fun rows(
        slug: String,
        start: Int,
        length: Int,
        lang: String,
        orderDir: String,
        draw: Int,
    ): ResponseBody = body(slug, start)

    override suspend fun latest(
        slug: String,
        start: Int,
        length: Int,
        lang: String,
        orderDir: String,
        draw: Int,
    ): ResponseBody {
        if (fail || latestBody == null) throw IOException("tgju down")
        return tgjuBody(latestBody)
    }

    override suspend fun todayTicks(slug: String, lang: String, date: String?): ResponseBody =
        tgjuBody("{\"data\":[]}")
}

private class TgjuFakeBinance : BinanceKlinesApi {
    override suspend fun klines(
        symbol: String,
        interval: String,
        limit: Int,
        startTime: Long?,
    ): List<List<String>> = emptyList()
}

private class TgjuFakeGecko : CoinGeckoRangeApi {
    override suspend fun marketChart(id: String, vsCurrency: String, days: Int): CoinGeckoRangeApi.Range =
        CoinGeckoRangeApi.Range(null)
}

private class TgjuFakeFrankfurter : FrankfurterApi {
    override suspend fun latest(symbols: String): FrankfurterApi.Latest =
        FrankfurterApi.Latest(null)
    override suspend fun timeseries(start: String, end: String, symbols: String): FrankfurterApi.TimeSeries =
        FrankfurterApi.TimeSeries(start_date = start, end_date = end, rates = null)
}

private class TgjuFakeYahoo : YahooApi {
    override suspend fun chart(symbol: String, interval: String, range: String): ResponseBody =
        tgjuBody("{}")
}

private class TgjuFakeTseDaily : TseApi {
    override suspend fun closingPriceInfo(insCode: String): ResponseBody =
        tgjuBody("""{"closingPrice":663587,"priceChangePercent":2.35}""")
    override suspend fun closingPriceDailyList(insCode: String): ResponseBody = tgjuBody(
        """{"closingPriceDailyList":[{"pClosing":660000,"dEven":20260907123045,"priceChangePercent":1.10},""" +
            """{"pClosing":663587,"dEven":20260908123045,"priceChangePercent":2.35}]}""",
    )
    override suspend fun closingPriceDaily(insCode: String): ResponseBody =
        closingPriceDailyList(insCode)
}

private fun tgjuRealApi(tgju: TgjuHistoryApi?): RealHistoryApi =
    RealHistoryApi(
        binance = TgjuFakeBinance(),
        gecko = TgjuFakeGecko(),
        frankfurter = TgjuFakeFrankfurter(),
        yahoo = TgjuFakeYahoo(),
        tgju = tgju,
    )

class TgjuHistoryApiTest {

    // ---------- single-payload parse ----------

    @Test
    fun `parses live-shaped dollar payload close column 3 strips commas spans and skips dash rows`() {
        val out = TgjuHistory.parse(TGJU_DOLLAR_PAGE1)

        // 4 rows in, 3 usable: the "-" close row is skipped
        assertEquals(3, out.size)
        assertEquals(1322265600000L, out[0].first)
        assertEquals(1370.0, out[0].second, 1e-9) // 13,700 rial → 1,370 toman
        assertEquals(1322352000000L, out[1].first)
        assertEquals(1344.0, out[1].second, 1e-9)
        // Gregorian column 6 wins; the invalid jalali "1391/02/30" is ignored
        assertEquals(1322438400000L, out[2].first)
        assertEquals(1350.0, out[2].second, 1e-9)
        assertEquals(5, TgjuHistory.recordsTotal(TGJU_DOLLAR_PAGE1))
    }

    @Test
    fun `rial to toman conversion divides by 10 for gold18 and coin`() {
        val gold = TgjuHistory.parse(TGJU_GOLD18_PAGE)
        assertEquals(2, gold.size)
        assertEquals(1374451200000L, gold[0].first)
        assertEquals(100_000.0, gold[0].second, 1e-9) // 1,000,000 rial
        assertEquals(995_000.0, gold[1].second, 1e-9) // 9,950,000 rial

        val coin = TgjuHistory.parse(TGJU_SEKEE_PAGE)
        assertEquals(1788825600000L, coin[0].first)
        assertEquals(234_995_000.0, coin[0].second, 1e-9)
        assertEquals(242_010_000.0, coin[1].second, 1e-9)
    }

    @Test
    fun `garbage payloads yield empty series`() {
        assertTrue(TgjuHistory.parse("").isEmpty())
        assertTrue(TgjuHistory.parse("no json here").isEmpty())
        assertTrue(TgjuHistory.parse("""{"recordsTotal":0,"data":[]}""").isEmpty())
    }

    @Test
    fun `lone backslashes are dropped while json escapes survive`() {
        // Some live rows carry a stray backslash before '<' inside span cells.
        // It must vanish, while \" (attr quotes) and \/ (date separators)
        // survive — otherwise the cell split and date parse break.
        val raw = "{\"recordsTotal\":1,\"data\":[" +
            "[\"14,000\",\"14,000\",\"14,100\",\"14,050\"," +
            "\"\\<span class=\\\"high\\\" dir=\\\"ltr\\\">50<\\/span>\"," +
            "\"\\<span class=\\\"high\\\" dir=\\\"ltr\\\">0.36%<\\/span>\"," +
            "\"2026\\/09\\/09\",\"1405\\/06\\/18\"]]}"
        val out = TgjuHistory.parse(raw)
        assertEquals(1, out.size)
        assertEquals(1788912000000L, out[0].first)
        assertEquals(1405.0, out[0].second, 1e-9)
    }

    // ---------- pagination (500-row pages until recordsTotal) ----------

    @Test
    fun `fetchAll pages 500 rows at a time until recordsTotal is covered`() = runTest {
        val api = TgjuFakeApi(
            pagesBySlug = mapOf(TgjuHistoryApi.SLUG_USD to listOf(TGJU_PAGE_A, TGJU_PAGE_B)),
        )
        val series = TgjuHistory.fetchAll { start, length ->
            api.rows(slug = TgjuHistoryApi.SLUG_USD, start = start, length = length).string()
        }

        // recordsTotal=501 → page 1 (start=0) then page 2 (start=500), stop.
        assertEquals(2, api.callCount[TgjuHistoryApi.SLUG_USD])
        assertEquals(listOf(TgjuHistoryApi.SLUG_USD to 0, TgjuHistoryApi.SLUG_USD to 500), api.starts)
        assertEquals(4, series.size)
        assertEquals(1370.0, series.first().second, 1e-9)
        assertEquals(1322611200000L, series[2].first) // 2011/11/30
        assertEquals(1425.0, series[2].second, 1e-9)
        assertEquals(1322697600000L, series.last().first) // 2011/12/01
        assertEquals(1448.0, series.last().second, 1e-9)
    }

    @Test
    fun `fetchAll keeps collected rows when a later page fails`() = runTest {
        val series = TgjuHistory.fetchAll { start, _ ->
            if (start == 0) TGJU_PAGE_A else throw IOException("page 2 down")
        }
        assertEquals(2, series.size) // page-1 rows survive the page-2 failure
        assertEquals(1370.0, series.first().second, 1e-9)
    }

    @Test
    fun `fetchAll retries a dropped page and recovers`() = runTest {
        // Rate-limit simulation: the FIRST attempt of page 2 dies, the retry
        // succeeds — the series must still be complete (2 pages, 4 rows).
        var pageTwoAttempts = 0
        val series = TgjuHistory.fetchAll { start, _ ->
            if (start == 0) {
                TGJU_PAGE_A
            } else {
                pageTwoAttempts++
                if (pageTwoAttempts == 1) throw IOException("rate limited")
                TGJU_PAGE_B
            }
        }
        assertEquals(2, pageTwoAttempts)
        assertEquals(4, series.size)
        assertEquals(1448.0, series.last().second, 1e-9)
    }

    @Test
    fun `recent takes points newer than the calendar-day cutoff`() {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        val series = listOf(
            (now - 3 * day) to 1.0,
            (now - 2 * day) to 2.0,
            now to 3.0,
        )
        // 1-day window: only points at/after now-1d (forward-filled era kept out).
        assertEquals(listOf(now to 3.0), TgjuHistory.recent(series, 1))
        // 7-day window: everything.
        assertEquals(series, TgjuHistory.recent(series, 7))
        assertTrue(TgjuHistory.recent(series, 0).isEmpty())
        // Entirely-old series → empty, not a bogus tail.
        val old = listOf((now - 400 * day) to 9.0)
        assertTrue(TgjuHistory.recent(old, 365).isEmpty())
    }

    // ---------- merge (ayar = gc3 + ime_fund_ayar) ----------

    @Test
    fun `merge prefers primary rows on overlapping days`() {
        val primary = listOf(5L to 507.999, 9L to 660.2)
        val fallback = listOf(2L to 521.198, 5L to 512.0)
        assertEquals(
            listOf(2L to 521.198, 5L to 507.999, 9L to 660.2),
            TgjuHistory.merge(primary = primary, fallback = fallback),
        )
        assertEquals(fallback, TgjuHistory.merge(primary = emptyList(), fallback = fallback))
        assertEquals(primary, TgjuHistory.merge(primary = primary, fallback = emptyList()))
        assertTrue(TgjuHistory.merge(primary = emptyList(), fallback = emptyList()).isEmpty())
    }

    // ---------- latest-quote fallback (order_dir=desc) ----------

    @Test
    fun `latestRial reads the newest desc row with change percent`() {
        val last = TgjuHistory.latestRial(TGJU_AYAR_LATEST_DESC)!!
        assertEquals(660_200.0, last.first, 1e-9)
        assertEquals(2.04, last.second!!, 1e-9)
        // rial → toman, same math RealMarketFetcher applies
        assertEquals(66_020.0, last.first / TgjuHistory.RIALS_PER_TOMAN, 1e-9)
    }

    @Test
    fun `latestRial skips poisoned stale rows`() {
        // Live tgju ime_fund_ayar shape 2026-12-25: stale 514,215 rows with
        // fresh dates alternate with real closes.
        val body = """{"recordsTotal":195,"data":[
        ["514,215","514,215","514,215","514,215","x","27.85%","2026/12/24","1405/10/03"],
        ["657,299","657,299","657,399","657,299","x","27.85%","2026/12/21","1405/09/30"],
        ["670,508","670,508","670,508","670,508","x","30.39%","2026/12/19","1405/09/28"],
        ["514,215","514,215","514,215","514,215","x","30.4%","2026/12/17","1405/09/26"],
        ["666,648","666,648","666,648","666,648","x","29.64%","2026/12/14","1405/09/23"]]}
        """
        val last = TgjuHistory.latestRial(body)!!
        assertEquals(657_299.0, last.first, 1e-9)
        assertEquals((657_299.0 - 670_508.0) / 670_508.0 * 100.0, last.second!!, 1e-9)
    }

    @Test
    fun `latestRial rejects unusable bodies`() {
        assertNull(TgjuHistory.latestRial("nope"))
        assertNull(TgjuHistory.latestRial("""{"recordsTotal":0,"data":[]}"""))
    }

    // ---------- RealHistoryApi wiring ----------

    @Test
    fun `getDaily usd gold18 coin return tgju toman series`() = runTest {
        val api = tgjuRealApi(
            TgjuFakeApi(
                pagesBySlug = mapOf(
                    TgjuHistoryApi.SLUG_USD to listOf(TGJU_PAGE_A, TGJU_PAGE_B),
                    TgjuHistoryApi.SLUG_GOLD18 to listOf(TGJU_GOLD18_PAGE),
                    TgjuHistoryApi.SLUG_COIN to listOf(TGJU_SEKEE_PAGE),
                ),
            ),
        )

        // getDailyMax(10000): the fixture rows are from 2011/2013 — the new
        // calendar-day cutoff in recent() drops them for getDaily(...,365).
        // 10000d ≈ 27y keeps them while still exercising the same code path
        // the FX series use (getDailyMax).
        val usd = api.getDailyMax("usd", 10_000)
        assertEquals(4, usd.size)
        assertEquals(1370.0, usd.first().second, 1e-9)
        assertEquals(1448.0, usd.last().second, 1e-9)

        // Same calendar-cutoff rationale as usd above (2013 fixture row).
        val gold = api.getDailyMax("gold18", 10_000)
        assertEquals(100_000.0, gold[0].second, 1e-9)
        assertEquals(995_000.0, gold[1].second, 1e-9)

        // NOTE: 10_000d window (not 7d): the coin fixture rows are pinned to
        // 2026/09/08–09, so a 7-day window empties out as the dates age and
        // coin.last() throws NoSuchElementException. Same rationale as the
        // usd/gold18 getDailyMax(10_000) calls above.
        val coin = api.getDaily("coin", 10_000)
        assertEquals(242_010_000.0, coin.last().second, 1e-9)
    }

    @Test
    fun `getDaily ayar merges gc3 and ime_fund_ayar preferring ime on overlap`() = runTest {
        val tgju = TgjuFakeApi(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_AYAR_LEGACY to listOf(TGJU_AYAR_GC3_PAGE),
                TgjuHistoryApi.SLUG_AYAR to listOf(TGJU_AYAR_IME_PAGE),
            ),
        )
        val out = tgjuRealApi(tgju).getDaily("ayar", 365)

        // merged day set: 02/22, 02/23, 02/24, 08/09, 08/10, 09/09
        assertEquals(6, out.size)
        assertEquals(1771718400000L, out[0].first) // 2026/02/22
        assertEquals(53_505.0, out[0].second, 1e-9)
        assertEquals(1771891200000L, out[2].first) // 2026/02/24
        assertEquals(52_119.8, out[2].second, 1e-9) // 521,198 rial → toman (user-verified)
        assertEquals(1786233600000L, out[3].first) // 2026/08/09 (gc3 only)
        assertEquals(50_910.2, out[3].second, 1e-9)
        assertEquals(1786320000000L, out[4].first) // 2026/08/10 overlap
        assertEquals(50_799.9, out[4].second, 1e-9) // ime 507,999 wins over gc3 512,000
        assertEquals(1788912000000L, out[5].first) // 2026/09/09 (ime only)
        assertEquals(66_020.0, out[5].second, 1e-9)
        // gc3 was paged until recordsTotal=1497 was covered → 3 calls
        assertEquals(3, tgju.callCount[TgjuHistoryApi.SLUG_AYAR_LEGACY])
        assertEquals(1, tgju.callCount[TgjuHistoryApi.SLUG_AYAR])
    }

    @Test
    fun `getDaily ayar falls back to tse when tgju merge is empty`() = runTest {
        val api = RealHistoryApi(
            binance = TgjuFakeBinance(),
            gecko = TgjuFakeGecko(),
            frankfurter = TgjuFakeFrankfurter(),
            yahoo = TgjuFakeYahoo(),
            tse = TgjuFakeTseDaily(),
            tgju = TgjuFakeApi(), // empty archives
        )
        val out = api.getDaily("ayar", 7)

        assertEquals(2, out.size)
        assertEquals(660_000.0, out[0].second, 1e-9)
        assertEquals(663_587.0, out[1].second, 1e-9)
    }

    @Test
    fun `getDaily returns empty and never throws when tgju fails or unwired`() = runTest {
        val failing = tgjuRealApi(TgjuFakeApi(fail = true))
        for (id in listOf("usd", "gold18", "coin", "ayar", "kahroba")) {
            assertTrue("id=$id", failing.getDaily(id, 7).isEmpty())
        }
        val unwired = tgjuRealApi(null)
        for (id in listOf("usd", "gold18", "coin", "ayar", "kahroba")) {
            assertTrue("id=$id", unwired.getDaily(id, 7).isEmpty())
        }
    }

    @Test
    fun `max days covers a full year for every asset`() {
        assertEquals(365, RealHistoryApi.MAX_DAYS)
    }
}
