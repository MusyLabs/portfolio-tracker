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
