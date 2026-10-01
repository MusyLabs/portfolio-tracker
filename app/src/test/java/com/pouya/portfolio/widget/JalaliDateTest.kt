package com.pouya.portfolio.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class JalaliDateTest {

    private fun check(
        gy: Int, gm: Int, gd: Int,
        jy: Int, jm: Int, jd: Int,
    ) {
        val d = JalaliDate.fromGregorian(gy, gm, gd)
        assertEquals(jy, d.year)
        assertEquals(jm, d.month)
        assertEquals(jd, d.day)
    }

    @Test
    fun `nowruz boundaries`() {
        check(2024, 3, 20, 1403, 1, 1)
        check(2025, 3, 21, 1404, 1, 1)
        check(2026, 3, 21, 1405, 1, 1)
        // Day before Nowruz is Esfand 29/30 of the previous year.
        check(2024, 3, 19, 1402, 12, 29)
        check(2025, 3, 20, 1403, 12, 30)
    }

    @Test
    fun `month transitions`() {
        // 31-day months (Farvardin..Shahrivar) then 30-day months.
        check(2026, 9, 23, 1405, 7, 1) // 1 Mehr 1405
        check(2026, 9, 29, 1405, 7, 7)
        check(2026, 9, 22, 1405, 6, 31) // 31 Shahrivar
        check(2027, 3, 20, 1405, 12, 29) // Esfand 1405 is not a leap year
    }

    @Test
    fun `leap year esfand has 30 days`() {
        // 1403 was a Jalali leap year: Esfand had 30 days.
        check(2025, 3, 19, 1403, 12, 29)
        check(2025, 3, 20, 1403, 12, 30)
    }

    @Test
    fun `gregorian leap day`() {
        check(2024, 2, 29, 1402, 12, 10)
    }

    @Test
    fun `october november december regression`() {
        // Regression: the cumulative-days table was missing 273 (October),
        // shifting Oct/Nov dates ~a month into the future and crashing on
        // December (index out of bounds). 2026-10-01 must be 9 Mehr 1405.
        check(2026, 10, 1, 1405, 7, 9)
        check(2026, 10, 23, 1405, 8, 1) // 1 Aban 1405
        check(2026, 11, 15, 1405, 8, 24)
        check(2026, 11, 22, 1405, 9, 1) // 1 Azar 1405
        check(2026, 12, 1, 1405, 9, 10)
        check(2026, 12, 22, 1405, 10, 1) // 1 Dey 1405
        check(2026, 12, 31, 1405, 10, 10)
        check(2027, 1, 15, 1405, 10, 25)
    }

    @Test
    fun `month names are english uppercase`() {
        assertEquals("FARVARDIN", JalaliDate.monthName(1))
        assertEquals("MEHR", JalaliDate.monthName(7))
        assertEquals("ESFAND", JalaliDate.monthName(12))
        assertEquals(12, JalaliDate.MONTHS.size)
    }

    @Test
    fun `leap years match the astronomical cycle`() {
        assertEquals(true, JalaliDate.isLeapYear(1395))
        assertEquals(true, JalaliDate.isLeapYear(1399))
        assertEquals(true, JalaliDate.isLeapYear(1403))
        assertEquals(true, JalaliDate.isLeapYear(1408))
        assertEquals(false, JalaliDate.isLeapYear(1400))
        assertEquals(false, JalaliDate.isLeapYear(1404))
        assertEquals(false, JalaliDate.isLeapYear(1405))
        assertEquals(false, JalaliDate.isLeapYear(1406))
    }

    @Test
    fun `days between small diffs`() {
        val a = JalaliDate.Date(1405, 7, 7)
        val b = JalaliDate.Date(1405, 7, 1)
        assertEquals(6, JalaliDate.daysBetween(a, b))
        assertEquals(-6, JalaliDate.daysBetween(b, a))
        assertEquals(0, JalaliDate.daysBetween(a, a))
        // Across a month boundary.
        assertEquals(
            1,
            JalaliDate.daysBetween(
                JalaliDate.Date(1405, 7, 1),
                JalaliDate.Date(1405, 6, 31),
            ),
        )
        // Across a leap-year Nowruz boundary (1403 leap: Esfand had 30 days).
        assertEquals(
            2,
            JalaliDate.daysBetween(
                JalaliDate.Date(1404, 1, 1),
                JalaliDate.Date(1403, 12, 29),
            ),
        )
        assertEquals(
            1,
            JalaliDate.daysBetween(
                JalaliDate.Date(1404, 1, 1),
                JalaliDate.Date(1403, 12, 30),
            ),
        )
    }
}
