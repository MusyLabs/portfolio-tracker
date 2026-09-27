package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.TalagramBars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Byte-exact shape of a live talagram.org symbol-archives response
 * (trimmed from the verified 2026-09-28 fetch, ticker=kahroba). Timestamps
 * are SECONDS and arrive as quoted strings; fund prices are RIAL.
 */
private const val TALAGRAM_KAHROBA = """
{"bars":[{"timestamp":"1790121600","low":226090,"high":229288,"open":229000,"close":227540},
{"timestamp":"1790380800","low":221970,"high":227030,"open":223499,"close":229987},
{"timestamp":"1790467200","low":226400,"high":232600,"open":231700,"close":231924}],
"noData":false}
"""

class TalagramApiTest {

    @Test
    fun `parseCloses reads quoted-second timestamps as epoch ms`() {
        val out = TalagramBars.parseCloses(TALAGRAM_KAHROBA)

        assertEquals(3, out.size)
        assertEquals(1_790_121_600_000L, out[0].first)
        assertEquals(227_540.0, out[0].second, 1e-9)
        assertEquals(1_790_467_200_000L, out[2].first)
        assertEquals(231_924.0, out[2].second, 1e-9)
    }

    @Test
    fun `parseCloses tolerates unquoted numbers and out-of-order bars`() {
        val raw = """{"bars":[
            {"timestamp":1790467200,"close":231924},
            {"timestamp":"1790121600","close":"227540.5"}]}"""
        val out = TalagramBars.parseCloses(raw)

        assertEquals(2, out.size)
        assertEquals(227_540.5, out[0].second, 1e-9) // sorted ascending
        assertEquals(231_924.0, out[1].second, 1e-9)
    }

    @Test
    fun `latestChange compares the last two closes`() {
        val (price, pct) = TalagramBars.latestChange(TALAGRAM_KAHROBA)!!

        assertEquals(231_924.0, price, 1e-9)
        // (231924 - 229987) / 229987 * 100
        assertEquals(0.8422, pct!!, 1e-3)
    }

    @Test
    fun `latestChange is null with fewer than two usable bars`() {
        assertNull(TalagramBars.latestChange("""{"bars":[{"timestamp":"1","close":100}]}"""))
        assertNull(TalagramBars.latestChange("""{"bars":[],"noData":true}"""))
    }

    @Test
    fun `garbage payloads yield empty results`() {
        assertTrue(TalagramBars.parseCloses("not json at all").isEmpty())
        assertTrue(TalagramBars.parseCloses("").isEmpty())
        assertTrue(TalagramBars.parseCloses("""{"noData":true}""").isEmpty())
        assertNull(TalagramBars.latestChange("connection reset"))
    }

    @Test
    fun `bars with zero or negative closes are skipped`() {
        val raw = """{"bars":[
            {"timestamp":"1","close":0},
            {"timestamp":"2","close":-5},
            {"timestamp":"3","close":100}]}"""
        val out = TalagramBars.parseCloses(raw)

        assertEquals(1, out.size)
        assertEquals(3_000L, out[0].first)
        assertEquals(100.0, out[0].second, 1e-9)
    }
}
