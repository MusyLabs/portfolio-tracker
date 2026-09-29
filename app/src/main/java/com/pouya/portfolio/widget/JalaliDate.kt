package com.pouya.portfolio.widget

/**
 * Pure Gregorian → Jalali conversion plus English month names.
 *
 * The algorithm is the well-known jalaali-js conversion (public domain /
 * MIT-style, widely ported). Kept dependency-free and side-effect-free so
 * the date widget never needs the network: the provider just reads the
 * device clock and converts locally.
 *
 * All output is English/LTR per the app-wide rule (raw Latin digits, no
 * Persian digits or RTL text anywhere in the app or its widgets).
 */
object JalaliDate {

    data class Date(val year: Int, val month: Int, val day: Int)

    val MONTHS = arrayOf(
        "FARVARDIN", "ORDIBEHESHT", "KHORDAD", "TIR", "MORDAD", "SHAHRIVAR",
        "MEHR", "ABAN", "AZAR", "DEY", "BAHMAN", "ESFAND",
    )

    fun monthName(month: Int): String = MONTHS[(month - 1).coerceIn(0, 11)]

    /**
     * Convert a Gregorian calendar date to Jalali.
     * Test vectors: 2024-03-20 → 1403-01-01, 2025-03-21 → 1404-01-01,
     * 2026-03-21 → 1405-01-01, 2026-09-29 → 1405-07-07.
     */
    fun fromGregorian(gy: Int, gm: Int, gd: Int): Date {
        var jy: Int
        var jm: Int
        var jd: Int
        var gYear = gy
        if (gYear > 1600) {
            jy = 979
            gYear -= 1600
        } else {
            jy = 0
            gYear -= 621
        }
        val gy2 = if (gm > 2) gYear + 1 else gYear
        val leapDays = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 304, 334)
        var days = 365 * gYear +
            (gy2 + 3) / 4 -
            (gy2 + 99) / 100 +
            (gy2 + 399) / 400 -
            80 + gd + leapDays[gm - 1]
        jy += 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        if (days < 186) {
            jm = 1 + days / 31
            jd = 1 + days % 31
        } else {
            jm = 7 + (days - 186) / 30
            jd = 1 + (days - 186) % 30
        }
        return Date(jy, jm, jd)
    }

    /** Today's Jalali date from the device clock (default timezone). */
    fun today(): Date {
        val cal = java.util.Calendar.getInstance()
        return fromGregorian(
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH),
        )
    }
}
