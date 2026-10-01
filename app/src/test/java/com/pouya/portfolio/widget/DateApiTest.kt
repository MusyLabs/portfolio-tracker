package com.pouya.portfolio.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The keybit API schema is not versioned and cannot be fetched from CI,
 * so the parser is defensive by design. These tests pin the behaviour:
 * strong parses (explicit date object) are trusted, weak parses are
 * cross-checked against the local computation, garbage is rejected.
 */
class DateApiTest {

    @Test
    fun `strong parse from date object with ints`() {
        val body = """{"time":{"h":9,"i":41,"s":3},"date":{"year":1405,"month":7,"day":7}}"""
        assertEquals(JalaliDate.Date(1405, 7, 7), DateApi.parse(body))
    }

    @Test
    fun `strong parse from date object with strings`() {
        val body = """{"date":{"year":"1405","month":"07","day":"07"}}"""
        assertEquals(JalaliDate.Date(1405, 7, 7), DateApi.parse(body))
    }

    @Test
    fun `strong parse from shamsi container`() {
        val body = """{"shamsi":{"year":1405,"month":7,"day":7},"gregorian":{"year":2026}}"""
        assertEquals(JalaliDate.Date(1405, 7, 7), DateApi.parse(body))
    }

    @Test
    fun `weak parse of top level matching today is accepted`() {
        val t = JalaliDate.today()
        val body = """{"year":${t.year},"month":${t.month},"day":${t.day}}"""
        assertEquals(t, DateApi.parse(body))
    }

    @Test
    fun `weak parse far from today is rejected`() {
        // 1400-01-01 is years away from any plausible "today".
        assertNull(DateApi.parse("""{"year":1400,"month":1,"day":1}"""))
    }

    @Test
    fun `gregorian-looking values are rejected`() {
        assertNull(DateApi.parse("""{"year":2026,"month":9,"day":29}"""))
        assertNull(DateApi.parse("""{"date":{"year":2026,"month":9,"day":29}}"""))
    }

    @Test
    fun `garbage is rejected`() {
        assertNull(DateApi.parse("not json"))
        assertNull(DateApi.parse(""))
        assertNull(DateApi.parse("""{"date":{}}"""))
        assertNull(DateApi.parse("""{"date":{"year":1405}}"""))
    }

    @Test
    fun `timeapi response converts Tehran wall-clock to Jalali`() {
        // Real shape captured 2026-10-01: 05:06 Tehran == 9 Mehr 1405.
        val body = """{"year":2026,"month":10,"day":1,"hour":5,"minute":6,"seconds":22,"milliSeconds":895,"dateTime":"2026-10-01T05:06:22.8951778","date":"10/01/2026","time":"05:06","timeZone":"Asia/Tehran","dayOfWeek":"Thursday","dstActive":false}"""
        assertEquals(JalaliDate.Date(1405, 7, 9), DateApi.parseTimeApi(body))
    }

    @Test
    fun `timeapi garbage and out-of-range are rejected`() {
        assertNull(DateApi.parseTimeApi("not json"))
        assertNull(DateApi.parseTimeApi(""))
        assertNull(DateApi.parseTimeApi("""{"dateTime":"1999-01-01T00:00:00"}"""))
        assertNull(DateApi.parseTimeApi("""{"dateTime":"2040-13-99T00:00:00"}"""))
        assertNull(DateApi.parseTimeApi("""{"noDateTime":"2026-10-01"}"""))
    }

    @Test
    fun `extract object handles nested braces`() {
        val body = """{"a":1,"date":{"year":1405,"nested":{"x":2}},"b":3}"""
        val obj = DateApi.extractObject(body, "date")
        assertEquals("""{"year":1405,"nested":{"x":2}}""", obj)
        assertEquals(1405, DateApi.intField(obj!!, "year"))
    }

    @Test
    fun `int field accepts quoted and bare numbers`() {
        assertEquals(7, DateApi.intField("""{"month":"07"}""", "month"))
        assertEquals(7, DateApi.intField("""{"month":7}""", "month"))
        assertNull(DateApi.intField("""{"month":"x"}""", "month"))
        assertNull(DateApi.intField("""{}""", "month"))
    }
}
