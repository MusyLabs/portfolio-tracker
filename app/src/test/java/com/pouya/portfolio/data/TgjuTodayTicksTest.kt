package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.TgjuTodayTicks
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val TEHRAN = ZoneId.of("Asia/Tehran")

/** Fixed "now": 2026-09-29 02:00 Tehran (bourse closed — the honest case). */
private fun nightNow(): Long =
    LocalDate.of(2026, 9, 29).atTime(2, 0).atZone(TEHRAN).toInstant().toEpochMilli()

private fun tehranTs(h: Int, m: Int, s: Int = 0): Long =
    LocalDate.of(2026, 9, 29).atTime(h, m, s).atZone(TEHRAN).toInstant().toEpochMilli()

/**
 * Byte-shape of the verified live endpoint
 * GET v1/market/indicator/today-table-data/{slug}?lang=fa (2026-09-29):
 * {"data":[[price,"HH:MM:SS",change,change%,...], ...]} — prices in RIAL.
 */
private const val TICKS_USD = """{"data":[
[14650000,"09:31:12","-5000","-0.03%","x"],
["14,660,000","09:35:44","110000","0.75%","x"],
[14670000,"09:40:01","150000","1.02%","x"]
]}"""

class TgjuTodayTicksTest {

    @Test
    fun `parses valid tick rows with Tehran timestamps`() {
        val out = TgjuTodayTicks.parse(TICKS_USD, nowMs = nightNow())
        assertEquals(3, out.size)
        // Ascending by time, nothing dropped.
        assertEquals(tehranTs(9, 31, 12), out[0].first)
        assertEquals(tehranTs(9, 35, 44), out[1].first)
        assertEquals(tehranTs(9, 40, 1), out[2].first)
        // RIAL → toman (÷10).
        assertEquals(1_465_000.0, out[0].second, 1e-9)
        assertEquals(1_466_000.0, out[1].second, 1e-9)
        assertEquals(1_467_000.0, out[2].second, 1e-9)
    }

    @Test
    fun `handles thousands separators in price cells`() {
        assertEquals(1_234_567.8, TgjuTodayTicks.rialToToman("\"1,234,5678\"")!!, 1e-9)
        assertEquals(1_234_567.8, TgjuTodayTicks.rialToToman("12,345,678")!!, 1e-9)
    }

    @Test
    fun `skips invalid and missing rows but keeps valid ticks`() {
        val raw = """{"data":[
["not-a-price","09:31:12","x"],
[14650000,"99:99:99","x"],
[14650000,"","x"],
[-500,"09:32:00","x"],
[14650000,"09:33:00","x"]
]}"""
        val out = TgjuTodayTicks.parse(raw, nowMs = nightNow())
        assertEquals(1, out.size)
        assertEquals(tehranTs(9, 33), out[0].first)
    }

    @Test
    fun `empty data array returns empty list`() {
        assertTrue(TgjuTodayTicks.parse("""{"data":[]}""", nowMs = nightNow()).isEmpty())
    }

    @Test
    fun `malformed payloads return empty list`() {
        assertTrue(TgjuTodayTicks.parse("not json", nowMs = nightNow()).isEmpty())
        assertTrue(TgjuTodayTicks.parse("""{"foo":1}""", nowMs = nightNow()).isEmpty())
        assertTrue(TgjuTodayTicks.parse("", nowMs = nightNow()).isEmpty())
    }

    @Test
    fun `duplicate timestamps keep the later row without losing the point`() {
        val raw = """{"data":[
[14650000,"09:31:12","x"],
[14690000,"09:31:12","x"]
]}"""
        val out = TgjuTodayTicks.parse(raw, nowMs = nightNow())
        assertEquals(1, out.size)
        assertEquals(1_469_000.0, out[0].second, 1e-9)
    }

    @Test
    fun `rescaleToAnchor leaves aligned ticks untouched`() {
        val ticks = listOf(1L to 95.0, 2L to 100.0, 3L to 105.0)
        assertEquals(ticks, TgjuTodayTicks.rescaleToAnchor(ticks, anchorToman = 100.0))
        // Null / garbage anchor → untouched.
        assertEquals(ticks, TgjuTodayTicks.rescaleToAnchor(ticks, anchorToman = null))
        assertEquals(ticks, TgjuTodayTicks.rescaleToAnchor(ticks, anchorToman = -5.0))
    }

    @Test
    fun `rescaleToAnchor fixes a 10x unit mismatch`() {
        // Tick feed in different units than the daily anchor (the عیار
        // scale question): median 1000 vs anchor 100 → ×0.1.
        val ticks = listOf(1L to 990.0, 2L to 1000.0, 3L to 1010.0)
        val out = TgjuTodayTicks.rescaleToAnchor(ticks, anchorToman = 100.0)
        assertEquals(3, out.size)
        assertEquals(99.0, out[0].second, 1e-9)
        assertEquals(100.0, out[1].second, 1e-9)
        assertEquals(101.0, out[2].second, 1e-9)
    }

    @Test
    fun `rescaleToAnchor clamps absurd ratios`() {
        val ticks = listOf(1L to 100.0, 2L to 100.0)
        val out = TgjuTodayTicks.rescaleToAnchor(ticks, anchorToman = 1e15)
        // Clamped to ×1e4, never ×1e13.
        assertEquals(1_000_000.0, out[0].second, 1e-9)
    }

    @Test
    fun `assemble1d merges anchor ticks and live anchor in order`() {
        val now = nightNow()
        val ticks = TgjuTodayTicks.parse(TICKS_USD, nowMs = now)
        val out = TgjuTodayTicks.assemble1d(
            lastDailyCloseToman = 1_460_000.0,
            ticks = ticks,
            liveToman = 1_468_000.0,
            nowMs = now,
        )
        // close anchor + 3 ticks + live anchor = 5, ascending, none dropped.
        assertEquals(5, out.size)
        assertTrue(out.zipWithNext().all { (a, b) -> a.first < b.first })
        assertEquals(1_460_000.0, out[0].second, 1e-9)
        assertEquals(1_468_000.0, out.last().second, 1e-9)
    }

    @Test
    fun `assemble1d is flat and honest when the market is closed`() {
        val now = nightNow()
        val out = TgjuTodayTicks.assemble1d(
            lastDailyCloseToman = 1_460_000.0,
            ticks = emptyList(),
            liveToman = null,
            nowMs = now,
        )
        assertEquals(2, out.size)
        // Flat — both points at the SAME price, never a diagonal.
        assertEquals(out[0].second, out[1].second, 1e-9)
        assertTrue(out[0].first < out[1].first)
    }

    @Test
    fun `assemble1d returns empty when nothing is known`() {
        assertTrue(
            TgjuTodayTicks.assemble1d(null, emptyList(), null, nightNow()).isEmpty(),
        )
    }
}
