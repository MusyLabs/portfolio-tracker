package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.ArzdigitalApi
import com.pouya.portfolio.data.remote.ArzdigitalApi
import com.pouya.portfolio.data.remote.BinanceKlinesApi
import com.pouya.portfolio.data.remote.BrsApi
import com.pouya.portfolio.data.remote.BrsPrices
import com.pouya.portfolio.data.remote.CoinGeckoRangeApi
import com.pouya.portfolio.data.remote.FrankfurterApi
import com.pouya.portfolio.data.remote.TalagramApi
import com.pouya.portfolio.data.remote.TgjuHistoryApi
import com.pouya.portfolio.data.remote.TseApi
import com.pouya.portfolio.data.remote.YahooApi
import com.pouya.portfolio.data.remote.YahooChart
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun jsonBody(raw: String): ResponseBody =
    raw.toResponseBody("application/json".toMediaType())

/** Real-shaped BrsApi Gold_Currency payload (trimmed from a live response). */
private const val BRS_LIVE_SHAPE = """
{
  "gold": [
    {"symbol":"IR_GOLD_18K","name_en":"18K Gold","name":"طلای 18 عیار","price":24342500,"change_value":719100,"change_percent":3.04,"unit":"تومان"},
    {"symbol":"XAUUSD","name_en":"Gold Ounce","price":4395,"change_percent":0.93,"unit":"دلار"},
    {"symbol":"IR_COIN_EMAMI","name_en":"Emami Coin","name":"سکه امامی","price":242000000,"change_value":-1780000,"change_percent":-2.55,"unit":"تومان"}
  ],
  "currency": [
    {"symbol":"USD","name_en":"US Dollar","name":"دلار","price":232700,"change_value":7000,"change_percent":0.82,"unit":"تومان"},
    {"symbol":"EUR","name_en":"Euro","name":"یورو","price":271640,"change_percent":0.5,"unit":"تومان"},
    {"symbol":"GBP","name_en":"British Pound","name":"پوند","price":"316180","change_percent":0.31,"unit":"تومان"}
  ]
}
"""

private class FakeBinanceKlines(
    var rows: List<List<String>>? = null,
    var fail: Boolean = false,
    var calls: Int = 0,
    var lastSymbol: String? = null,
) : BinanceKlinesApi {
    override suspend fun klines(
        symbol: String,
        interval: String,
        limit: Int,
        startTime: Long?,
    ): List<List<String>> {
        calls++
        lastSymbol = symbol
        if (fail) throw IOException("binance down")
        return rows ?: emptyList()
    }
}

private class FakeGeckoRange(
    var prices: List<List<Double>>? = null,
    var fail: Boolean = false,
    var calls: Int = 0,
) : CoinGeckoRangeApi {
    override suspend fun marketChart(id: String, vsCurrency: String, days: Int): CoinGeckoRangeApi.Range {
        calls++
        if (fail) throw IOException("gecko down")
        return CoinGeckoRangeApi.Range(prices)
    }
}

private class FakeFrankfurter(
    var rates: Map<String, Map<String, Double>>? = null,
    var fail: Boolean = false,
) : FrankfurterApi {
    override suspend fun latest(symbols: String): FrankfurterApi.Latest {
        if (fail) throw IOException("frankfurter down")
        val one: Map<String, Double>? = rates?.values?.firstOrNull()?.let { m ->
            val v = m[symbols] ?: return@let null
            mapOf(symbols to v)
        }
        return FrankfurterApi.Latest(rates = one)
    }
    override suspend fun timeseries(start: String, end: String, symbols: String): FrankfurterApi.TimeSeries {
        if (fail) throw IOException("frankfurter down")
        return FrankfurterApi.TimeSeries(start_date = start, end_date = end, rates = rates)
    }
}

private class FakeYahoo(
    var raw: String? = null,
    var fail: Boolean = false,
) : YahooApi {
    override suspend fun chart(symbol: String, interval: String, range: String): ResponseBody {
        if (fail || raw == null) throw IOException("yahoo down")
        return jsonBody(raw!!)
    }
}

private class FakeTse(
    var online: Boolean = true,
) : TseApi {    override suspend fun closingPriceInfo(insCode: String): ResponseBody {
        if (!online) throw IOException("tse down")
        return jsonBody("""{"closingPrice":663587,"priceChangePercent":2.35}""")
    }
    override suspend fun closingPriceDailyList(insCode: String): ResponseBody {
        if (!online) throw IOException("tse down")
        return jsonBody(
            """[{"pClosing":660000,"dEven":20260907123045,"priceChangePercent":1.10},""" +
                """{"pClosing":663587,"dEven":20260908123045,"priceChangePercent":2.35}]""",
        )
    }
    override suspend fun closingPriceDaily(insCode: String): ResponseBody =
        closingPriceDailyList(insCode)
}

private class FakeTgjuHistory(
    var pagesBySlug: Map<String, String> = emptyMap(),
    var fail: Boolean = false,
    val requestedSlugs: MutableList<String> = mutableListOf(),
) : TgjuHistoryApi {
    override suspend fun rows(
        slug: String, start: Int, length: Int, lang: String, orderDir: String, draw: Int,
    ): ResponseBody {
        if (fail) throw IOException("tgju down")
        if (start == 0) requestedSlugs.add(slug)
        val body = if (start == 0) pagesBySlug[slug] else null
        return jsonBody(body ?: """{"recordsTotal":0,"data":[]}""")
    }

    override suspend fun latest(
        slug: String, start: Int, length: Int, lang: String, orderDir: String, draw: Int,
    ): ResponseBody = rows(slug, start, length, lang, orderDir, draw)

    override suspend fun todayTicks(slug: String, lang: String, date: String?): ResponseBody =
        jsonBody("{\"data\":[]}")
}

/**
 * Minimal tgju DataTables payload. [rows]: gregorian "yyyy/MM/dd" date →
 * close in RIAL (wire unit). Dates should be recent so `recent()` keeps them.
 */
private fun tgjuPage(rows: List<Pair<String, Long>>): String {
    val data = rows.joinToString(",") { (date, rial) ->
        """["$rial","$rial","$rial","$rial","0","0","$date","-"]"""
    }
    return """{"recordsTotal":${rows.size},"data":[$data]}"""
}

private fun tgjuDate(daysAgo: Long): String =
    java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(daysAgo)
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd"))

private class FakeTalagram(
    var raw: String? = null,
    var fail: Boolean = false,
    var lastTicker: String? = null,
) : TalagramApi {
    override suspend fun bars(
        ticker: String,
        from: Long,
        to: Long,
        countBack: Int,
        firstDataRequest: Boolean,
    ): ResponseBody {
        lastTicker = ticker
        if (fail || raw == null) throw IOException("talagram down")
        return jsonBody(raw!!)
    }
}

/** Three recent daily bars; timestamps are generated relative to now so the
 *  7-day `recent()` window keeps them. Closes are RIAL like the wire. */
private fun kahrobaBars(): String {
    val nowSec = System.currentTimeMillis() / 1000L
    val day = 86_400L
    return """{"bars":[
        {"timestamp":"${nowSec - 2 * day}","open":225810,"high":227588,"low":224896,"close":225570},
        {"timestamp":"${nowSec - day}","open":229000,"high":229288,"low":226090,"close":227540},
        {"timestamp":"$nowSec","open":227540,"high":228000,"low":226500,"close":227480}],
        "noData":false}"""
}

class BrsPricesTest {

    @Test
    fun `parses gold coin and currencies from real-shaped payload`() {
        val out = BrsPrices.parse(BRS_LIVE_SHAPE, listOf("usd", "eur", "gbp", "gold18", "coin"))

        assertEquals(232_700.0, out.getValue("usd").first, 1e-9)
        assertEquals(271_640.0, out.getValue("eur").first, 1e-9)
        assertEquals(316_180.0, out.getValue("gbp").first, 1e-9) // string price
        assertEquals(24_342_500.0, out.getValue("gold18").first, 1e-9)
        assertEquals(242_000_000.0, out.getValue("coin").first, 1e-9)
        // change percentages ride along
        assertEquals(0.82, out.getValue("usd").second!!, 1e-9)
        assertEquals(-2.55, out.getValue("coin").second!!, 1e-9)
    }

    @Test
    fun `yahoo chart parse reads meta and daily closes from proxy-wrapped payload`() {
        val raw = "Title: x\nURL Source: y\n\nMarkdown Content:\n" +
            "{\"chart\":{\"result\":[{\"meta\":{\"symbol\":\"AAPL\",\"regularMarketPrice\":315.34," +
            "\"chartPreviousClose\":316.22},\"timestamp\":[1788662400,1788748800,1788835200]," +
            "\"indicators\":{\"quote\":[{\"close\":[311.44,316.17,315.34]}]}}],\"error\":null}}"
        val q = YahooChart.parse(raw)!!
        assertEquals("AAPL", q.symbol)
        assertEquals(315.34, q.price!!, 1e-9)
        assertEquals(316.22, q.previousClose!!, 1e-9)
        assertEquals(3, q.daily.size)
        assertEquals(311.44, q.daily[0].second, 1e-9)
        assertEquals(1_788_662_400_000L, q.daily[0].first)
    }

    @Test
    fun `yahoo chart parse handles null closes and garbage`() {
        assertNull(YahooChart.parse("no json here"))
        val q = YahooChart.parse(
            "{\"meta\":{\"regularMarketPrice\":10.0},\"timestamp\":[1,2],\"indicators\":{\"quote\":[{\"close\":[null,5.0]}]}}",
        )!!
        assertEquals(1, q.daily.size)
        assertEquals(5.0, q.daily[0].second, 1e-9)
    }

    @Test
    fun `usd to rt helper extracts the USD row`() {
        assertEquals(232_700.0, BrsPrices.usdToIrt(BRS_LIVE_SHAPE)!!, 1e-9)
    }

    @Test
    fun `missing symbols are skipped`() {
        val out = BrsPrices.parse("""{"currency":[{"symbol":"USD","price":100}]}""", listOf("usd", "gold18"))
        assertTrue(out.containsKey("usd"))
        assertTrue(!out.containsKey("gold18"))
    }

    @Test
    fun `garbage payload yields empty map`() {
        assertTrue(BrsPrices.parse("not json at all", listOf("usd")).isEmpty())
        assertTrue(BrsPrices.parse("", listOf("usd", "eur")).isEmpty())
    }

    @Test
    fun `non-positive prices are rejected`() {
        val out = BrsPrices.parse("""{"currency":[{"symbol":"USD","price":0}]}""", listOf("usd"))
        assertTrue(out.isEmpty())
    }
}

class HistoryApiTest {

    @Test
    fun `crypto uses binance klines when available`() = runTest {
        val klines = FakeBinanceKlines(
            rows = listOf(
                listOf("1788662400000", "79000", "79500", "78000", "79112.5", "1"),
                listOf("1788748800000", "79112", "79900", "78500", "78455.8", "1"),
            ),
        )
        val api = RealHistoryApi(
            binance = klines,
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
        )
        val out = api.getDaily("btc", 7)

        assertEquals(2, out.size)
        assertEquals(79_112.5, out[0].second, 1e-9)
        assertEquals(78_455.8, out[1].second, 1e-9)
        assertEquals(1_788_662_400_000L, out[0].first)
        assertEquals("BTCUSDT", klines.lastSymbol)
        assertEquals(0, (api.javaClass.getDeclaredField("gecko").apply { isAccessible = true }.get(api) as FakeGeckoRange).calls)
    }

    @Test
    fun `crypto falls back to coingecko range when binance fails`() = runTest {
        val gecko = FakeGeckoRange(
            prices = listOf(
                listOf(1_788_662_400_000.0, 77_385.59),
                listOf(1_788_666_000_000.0, 77_258.17),
            ),
        )
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(fail = true),
            gecko = gecko,
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
        )
        val out = api.getDaily("eth", 7)

        assertEquals(2, out.size)
        assertEquals(77_385.59, out[0].second, 1e-9)
        assertEquals(1, gecko.calls)
    }

    @Test
    fun `eur history comes from tgju price_eur direct iranian series`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_EUR to tgjuPage(
                    listOf(
                        tgjuDate(2) to 1_198_500L, // 119,850 toman
                        tgjuDate(1) to 1_208_100L, // 120,810 toman
                    ),
                ),
            ),
        )
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            // Absurd Frankfurter value on a parseable date: if the old
            // cross-rate path were used (or preferred), 9.99 USD would
            // leak into the result instead of the toman prices.
            frankfurter = FakeFrankfurter(
                rates = mapOf(
                    java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                        .minusDays(1).toString() to mapOf("USD" to 9.99),
                ),
            ),
            yahoo = FakeYahoo(),
            tgju = tgju,
        )
        val out = api.getDaily("eur", 5)

        assertEquals(listOf(TgjuHistoryApi.SLUG_EUR), tgju.requestedSlugs)
        assertEquals(2, out.size)
        assertEquals(119_850.0, out[0].second, 1e-9) // rial → toman, NOT USD
        assertEquals(120_810.0, out[1].second, 1e-9)
    }

    @Test
    fun `gbp history comes from tgju price_gbp direct iranian series`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_GBP to tgjuPage(
                    listOf(tgjuDate(1) to 1_408_000L), // 140,800 toman
                ),
            ),
        )
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
            tgju = tgju,
        )
        val out = api.getDaily("gbp", 5)

        assertEquals(listOf(TgjuHistoryApi.SLUG_GBP), tgju.requestedSlugs)
        assertEquals(1, out.size)
        assertEquals(140_800.0, out[0].second, 1e-9)
    }

    @Test
    fun `eur cross-rate fallback kicks in only when tgju price_eur is empty`() = runTest {
        val isoDay = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1).toString()
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                // price_eur absent → empty archive; usd archive works.
                TgjuHistoryApi.SLUG_USD to tgjuPage(
                    listOf(isoDay.replace("-", "/") to 2_338_000L), // 233,800 toman
                ),
            ),
        )
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(
                rates = mapOf(isoDay to mapOf("USD" to 1.1652)),
            ),
            yahoo = FakeYahoo(),
            tgju = tgju,
        )
        val out = api.getDaily("eur", 5)

        assertEquals(1, out.size)
        // 1.1652 USD × 233,800 toman — the documented last resort, used
        // ONLY because the direct Iranian series came back empty.
        assertEquals(1.1652 * 233_800.0, out[0].second, 1e-6)
    }

    @Test
    fun `eur history is empty when tgju and frankfurter both fail`() = runTest {
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(fail = true),
            yahoo = FakeYahoo(),
            tgju = FakeTgjuHistory(fail = true),
        )
        assertTrue(api.getDaily("eur", 7).isEmpty())
        assertTrue(api.getDaily("gbp", 7).isEmpty())
    }

    @Test
    fun `yahoo history strips proxy envelope and returns closes`() = runTest {
        val raw = "Title: x\nURL Source: y\n\nMarkdown Content:\n" +
            "{\"chart\":{\"result\":[{\"meta\":{\"symbol\":\"AAPL\",\"regularMarketPrice\":315.34," +
            "\"chartPreviousClose\":316.22},\"timestamp\":[1788662400,1788748800,1788835200]," +
            "\"indicators\":{\"quote\":[{\"close\":[311.44,316.17,315.34]}]}}],\"error\":null}}"
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(raw = raw),
        )
        val out = api.getDaily("aapl", 10)

        assertEquals(3, out.size)
        assertEquals(311.44, out[0].second, 1e-9)
        assertEquals(315.34, out[2].second, 1e-9)
    }

    @Test
    fun `assets without a history source return empty list`() = runTest {
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
        )
        for (id in listOf("usd", "gold18", "coin", "unknown")) {
            assertTrue("id=$id", api.getDaily(id, 7).isEmpty())
        }
    }

    @Test
    fun `ayar history comes from tse daily list when wired`() = runTest {
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
            tse = FakeTse(),
        )
        val out = api.getDaily("ayar", 7)

        assertEquals(2, out.size)
        assertEquals(660_000.0, out[0].second, 1e-9)
        assertEquals(663_587.0, out[1].second, 1e-9)
    }

    @Test
    fun `ayar history is empty when tse unreachable or unwired`() = runTest {
        val unwired = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
        )
        val down = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
            tse = FakeTse(online = false),
        )
        assertTrue(unwired.getDaily("ayar", 7).isEmpty())
        assertTrue(down.getDaily("ayar", 7).isEmpty())
    }

    @Test
    fun `total failure returns empty list instead of throwing`() = runTest {
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(fail = true),
            gecko = FakeGeckoRange(fail = true),
            frankfurter = FakeFrankfurter(fail = true),
            yahoo = FakeYahoo(fail = true),
        )
        assertTrue(api.getDaily("btc", 7).isEmpty())
        assertTrue(api.getDaily("eur", 7).isEmpty())
        assertTrue(api.getDaily("aapl", 7).isEmpty())
    }

    @Test
    fun `yahoo proxy envelope stripper keeps pure json intact`() {
        assertEquals("""{"a":1}""", YahooApi.stripProxyEnvelope("""{"a":1}"""))
        val stripped = YahooApi.stripProxyEnvelope("Title: x\n\nMarkdown Content:\n{\"a\":1}")
        assertEquals("""{"a":1}""", stripped)
    }
}

class TseParsingTest {

    @Test
    fun `parses closing price info json`() {
        val raw = """{"closingPriceDeviation":-1,"closingPrice":663587,"priceChangePercent":2.35}"""
        val p = TseApi.parseClosingPrice(raw)!!
        assertEquals(663_587.0, p.first, 1e-9)
        assertEquals(2.35, p.second!!, 1e-9)
    }

    @Test
    fun `parse rejects empty or invalid bodies`() {
        assertNull(TseApi.parseClosingPrice("{}"))
        assertNull(TseApi.parseClosingPrice("""{"closingPrice":0}"""))
        assertNull(TseApi.parseClosingPrice("connection reset"))
        assertNull(TseApi.parseClosingPrice("""{"closingPrice":"abc"}"""))
    }

    @Test
    fun `ayar ins code constant matches the brief`() {
        assertEquals("34144395039913458", TseApi.AYAR_INS_CODE)
    }

    @Test
    fun `kahroba ins code constant matches the fund table`() {
        assertEquals("25559236668122210", TseApi.KAHROBA_INS_CODE)
    }

    @Test
    fun `kahroba tgju slugs mirror the ayar pair`() {
        assertEquals("ime_fund_kahroba", TgjuHistoryApi.SLUG_KAHROBA)
        assertEquals("gc12", TgjuHistoryApi.SLUG_KAHROBA_LEGACY)
    }

    @Test
    fun `kahroba history comes from talagram bars when wired`() = runTest {
        val fake = FakeTalagram(raw = kahrobaBars())
        val api = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
            talagram = fake,
        )
        val out = api.getDaily("kahroba", 7)

        assertEquals("kahroba", fake.lastTicker)
        assertEquals(3, out.size)
        // RIAL ÷10 → toman, ascending by time
        assertEquals(22_557.0, out[0].second, 1e-9)
        assertEquals(22_754.0, out[1].second, 1e-9)
        assertEquals(22_748.0, out[2].second, 1e-9)
    }

    @Test
    fun `kahroba history is empty when talagram unwired or down`() = runTest {
        val unwired = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
        )
        val down = RealHistoryApi(
            binance = FakeBinanceKlines(),
            gecko = FakeGeckoRange(),
            frankfurter = FakeFrankfurter(),
            yahoo = FakeYahoo(),
            talagram = FakeTalagram(fail = true),
        )
        assertTrue(unwired.getDaily("kahroba", 7).isEmpty())
        assertTrue(down.getDaily("kahroba", 7).isEmpty())
    }

    @Test
    fun `parses daily list with pClosing and dEven dates`() {
        val raw = """{"closingPriceDailyList":[{"pClosing":660000,"dEven":20260907123045,"priceChangePercent":1.10},{"pClosing":663587,"dEven":20260908123045,"priceChangePercent":2.35}]}"""
        val out = TseApi.parseDailyList(raw)

        assertEquals(2, out.size)
        assertEquals(660_000.0, out[0].second, 1e-9)
        assertEquals(663_587.0, out[1].second, 1e-9)
        // 2026-09-07 12:30:45 +03:30 → UTC epoch
        val expected = java.time.LocalDateTime.parse(
            "20260907123045",
            java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"),
        ).atOffset(java.time.ZoneOffset.ofHours(3)).toInstant().toEpochMilli()
        assertEquals(expected, out[0].first)
        assertTrue(out[0].first < out[1].first)
    }

    @Test
    fun `daily list parser skips rows without close or date and handles bare array`() {
        val raw = """[{"pClosing":100,"dEven":20260907},{"bad":1},{"pClosing":0,"dEven":20260908},{"pClosing":200,"dEven":20260908}]"""
        val out = TseApi.parseDailyList(raw)

        assertEquals(2, out.size)
        assertEquals(200.0, out[1].second, 1e-9)
        assertEquals(emptyList<Pair<Long, Double>>(), TseApi.parseDailyList("not json"))
        assertEquals(emptyList<Pair<Long, Double>>(), TseApi.parseDailyList("""{"error":1}"""))
    }

    // ---------- perCurrencyPct.forBase: 24h % in the selected currency ----------

    @Test
    fun `forBase picks the right leg per currency`() {
        val cur = RealMarketFetcher.perCurrencyPct(
            pctNative = 2.0, irtNative = true, usdPctToman = 1.0, eurPctToman = 0.5,
        )
        assertEquals(2.0, cur.forBase("IRT"), 1e-9)
        assertEquals((1.02 / 1.01 - 1) * 100, cur.forBase("USD"), 1e-9)
        assertEquals((1.02 / 1.005 - 1) * 100, cur.forBase("EUR"), 1e-9)
        // case-insensitive, unknown defaults to IRT
        assertEquals(cur.usd, cur.forBase("usd"), 0.0)
        assertEquals(cur.irt, cur.forBase("JPY"), 0.0)
    }

    @Test
    fun `forBase is zero when the asset IS the base currency`() {
        // USD quoted in USD: no move possible.
        val usd = RealMarketFetcher.perCurrencyPct(
            pctNative = 1.5, irtNative = true, usdPctToman = 1.5, eurPctToman = 0.0,
        )
        assertEquals(0.0, usd.forBase("USD"), 1e-9)
        // BTC is USD-native: its USD % is the native %.
        val btc = RealMarketFetcher.perCurrencyPct(
            pctNative = 3.0, irtNative = false, usdPctToman = 1.0, eurPctToman = 0.5,
        )
        assertEquals(3.0, btc.forBase("USD"), 1e-9)
        assertEquals((1.03 * 1.01 - 1) * 100, btc.forBase("IRT"), 1e-9)
        assertEquals((1.03 * 1.005 / 1.01 - 1) * 100, btc.forBase("EUR"), 1e-9)
    }

    // ---------- cache-first history: instant paint + background revalidate ----------

    private fun usdHistoryApi(tgju: FakeTgjuHistory) = RealHistoryApi(
        binance = FakeBinanceKlines(),
        gecko = FakeGeckoRange(),
        frankfurter = FakeFrankfurter(),
        yahoo = FakeYahoo(),
        tgju = tgju,
    )

    @Test
    fun `getDailyCached serves the memory copy with zero network calls`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_USD to tgjuPage(
                    listOf(tgjuDate(2) to 2_320_000L, tgjuDate(1) to 2_344_010L),
                ),
            ),
        )
        val api = usdHistoryApi(tgju)
        val first = api.getDaily("usd", 30) // network, warms the memory cache
        assertEquals(1, tgju.requestedSlugs.size)

        tgju.fail = true // network now dead
        val cached = api.getDailyCached("usd", 30)
        assertEquals(first, cached)
        assertEquals(1, tgju.requestedSlugs.size) // still 1: no new network call
    }

    @Test
    fun `refreshDaily fetches fresh data and falls back to cache on failure`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_USD to tgjuPage(
                    listOf(tgjuDate(2) to 2_320_000L, tgjuDate(1) to 2_344_010L),
                ),
            ),
        )
        val api = usdHistoryApi(tgju)
        api.getDaily("usd", 30)

        // New data arrives: refresh picks it up AND updates the cache.
        tgju.pagesBySlug = mapOf(
            TgjuHistoryApi.SLUG_USD to tgjuPage(
                listOf(tgjuDate(2) to 2_320_000L, tgjuDate(1) to 2_400_000L),
            ),
        )
        val fresh = api.refreshDaily("usd", 30)
        assertEquals(240_000.0, fresh.last().second, 1e-9)
        assertEquals(fresh, api.getDailyCached("usd", 30))

        // Network dies: refresh falls back to the last good copy, never empty.
        tgju.fail = true
        assertEquals(fresh, api.refreshDaily("usd", 30))
    }

    @Test
    fun `per-range cache keys do not collide`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_USD to tgjuPage(
                    listOf(tgjuDate(2) to 2_320_000L, tgjuDate(1) to 2_344_010L),
                ),
            ),
        )
        val api = usdHistoryApi(tgju)
        api.getDaily("usd", 7) // warms the "usd:7" key only
        // The 30d key has no copy yet — must NOT serve the 7d series.
        assertEquals(emptyList<Pair<Long, Double>>(), api.getDailyCached("usd", 30))
    }

    @Test
    fun `getDaily keeps its network-first contract after the cache split`() = runTest {
        val tgju = FakeTgjuHistory(
            pagesBySlug = mapOf(
                TgjuHistoryApi.SLUG_USD to tgjuPage(
                    listOf(tgjuDate(2) to 2_320_000L, tgjuDate(1) to 2_344_010L),
                ),
            ),
        )
        val api = usdHistoryApi(tgju)
        val first = api.getDaily("usd", 30)
        assertEquals(1, tgju.requestedSlugs.size)
        // Within TTL the memory copy short-circuits (unchanged behavior).
        assertEquals(first, api.getDaily("usd", 30))
        assertEquals(1, tgju.requestedSlugs.size)
    }

    // ---------- ArzdigitalApi.parseUsdt ----------

    @Test
    fun `parseUsdt extracts USDT toman price and irt 24h pct`() {
        val js = """var fiats = {"USDT":{"id":812,"slug":"tether","metrics":{"cmc":{"price":0.9997,"price_irt":268414.9277491595,"price_change_percent_24h":0.003,"price_change_percent_irt_24h":-0.2146840945}}},"BTC":{"id":1}};"""
        val (price, pct) = ArzdigitalApi.parseUsdt(js)!!
        assertEquals(268414.9277491595, price, 1e-6)
        assertEquals(-0.2146840945, pct!!, 1e-9)
    }

    @Test
    fun `parseUsdt returns null when USDT block is missing or price invalid`() {
        assertNull(ArzdigitalApi.parseUsdt("var fiats = {};"))
        assertNull(ArzdigitalApi.parseUsdt("var fiats = {\"USDT\":{\"metrics\":{\"cmc\":{\"price_irt\":0}}}};"))
        assertNull(ArzdigitalApi.parseUsdt("not js at all"))
    }

    @Test
    fun `parseUsdt tolerates missing pct`() {
        val js = """var fiats = {"USDT":{"metrics":{"cmc":{"price_irt":268000.0}}}};"""
        val (price, pct) = ArzdigitalApi.parseUsdt(js)!!
        assertEquals(268000.0, price, 1e-9)
        assertNull(pct)
    }

    // ---------- ArzdigitalApi.anchor24hAgo ----------

    @Test
    fun `anchor24hAgo inverts the true 24h pct`() {
        // 268,415 toman with a -0.2147% true 24h change → 24h ago ≈ now / (1 + pct/100).
        val anchor = ArzdigitalApi.anchor24hAgo(268415.0, -0.2146840945)!!
        assertEquals(268415.0 / (1.0 - 0.2146840945 / 100.0), anchor, 1e-6)
        // Positive pct → the 24h-ago price sits below now.
        val anchorUp = ArzdigitalApi.anchor24hAgo(268415.0, 1.5)!!
        assertTrue(anchorUp < 268415.0)
    }

    @Test
    fun `anchor24hAgo rejects bad inputs`() {
        assertNull(ArzdigitalApi.anchor24hAgo(268415.0, null))
        assertNull(ArzdigitalApi.anchor24hAgo(268415.0, Double.NaN))
        assertNull(ArzdigitalApi.anchor24hAgo(0.0, 0.5))
        assertNull(ArzdigitalApi.anchor24hAgo(-1.0, 0.5))
        assertNull(ArzdigitalApi.anchor24hAgo(Double.POSITIVE_INFINITY, 0.5))
        // -100% would divide by zero → not a real anchor.
        assertNull(ArzdigitalApi.anchor24hAgo(268415.0, -100.0))
    }

    // ---------- ArzdigitalApi.parseUsdt ----------

    @Test
    fun `parseUsdt extracts USDT toman price and irt 24h pct`() {
        val js = """var fiats = {"USDT":{"id":812,"slug":"tether","metrics":{"cmc":{"price":0.9997,"price_irt":268414.9277491595,"price_change_percent_24h":0.003,"price_change_percent_irt_24h":-0.2146840945}}},"BTC":{"id":1}};"""
        val (price, pct) = ArzdigitalApi.parseUsdt(js)!!
        assertEquals(268414.9277491595, price, 1e-6)
        assertEquals(-0.2146840945, pct!!, 1e-9)
    }

    @Test
    fun `parseUsdt returns null when USDT block is missing or price invalid`() {
        assertNull(ArzdigitalApi.parseUsdt("var fiats = {};"))
        assertNull(ArzdigitalApi.parseUsdt("var fiats = {\"USDT\":{\"metrics\":{\"cmc\":{\"price_irt\":0}}}};"))
        assertNull(ArzdigitalApi.parseUsdt("not js at all"))
    }

    @Test
    fun `parseUsdt tolerates missing pct`() {
        val js = """var fiats = {"USDT":{"metrics":{"cmc":{"price_irt":268000.0}}}};"""
        val (price, pct) = ArzdigitalApi.parseUsdt(js)!!
        assertEquals(268000.0, price, 1e-9)
        assertNull(pct)
    }
}
