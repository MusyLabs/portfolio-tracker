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
    fun `month names are english uppercase`() {
        assertEquals("FARVARDIN", JalaliDate.monthName(1))
        assertEquals("MEHR", JalaliDate.monthName(7))
        assertEquals("ESFAND", JalaliDate.monthName(12))
        assertEquals(12, JalaliDate.MONTHS.size)
    }
}
