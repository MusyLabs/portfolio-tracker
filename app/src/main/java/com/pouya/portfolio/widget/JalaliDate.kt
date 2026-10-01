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
        val leapDays = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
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

    /**
     * Jalali leap year — port of the jalaali-js jalCal leap rule
     * (leap == 0 means leap year). Verified: 1395/1399/1403/1408 leap;
     * 1400-1402, 1404-1407 common.
     */
    fun isLeapYear(jy: Int): Boolean {
        val breaks = intArrayOf(
            -61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210,
            1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178,
        )
        var leapJ = -14
        var jp = breaks[0]
        var jump = 0
        var i = 1
        while (i < breaks.size) {
            val jm = breaks[i]
            jump = jm - jp
            if (jy < jm) break
            leapJ += jump / 33 * 8 + (jump % 33) / 4
            jp = jm
            i++
        }
        var n = jy - jp
        leapJ += n / 33 * 8 + ((n % 33) + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ += 1
        if (jump - n < 6) n = n - jump + (jump + 4) / 33 * 33
        var leap = (((n + 1) % 33) - 1) % 4
        if (leap == -1) leap = 4
        return leap == 0
    }

    fun monthLength(jy: Int, jm: Int): Int = when {
        jm <= 6 -> 31
        jm <= 11 -> 30
        else -> if (isLeapYear(jy)) 30 else 29
    }

    /**
     * Exact signed day distance between two Jalali dates (a - b), by
     * walking one day at a time. Only used for small sanity diffs
     * (bounded ±400); returns Int.MAX_VALUE when the dates are far apart.
     */
    fun daysBetween(a: Date, b: Date): Int {
        var cur = a
        var fwd = 0
        while (cur != b && fwd < 400) {
            cur = nextDay(cur)
            fwd++
        }
        // a + fwd == b  =>  a - b == -fwd
        if (cur == b) return -fwd
        cur = a
        var back = 0
        while (cur != b && back > -400) {
            cur = prevDay(cur)
            back--
        }
        // a + back == b  =>  a - b == -back
        return if (cur == b) -back else Int.MAX_VALUE
    }

    private fun nextDay(d: Date): Date {
        var (jy, jm, jd) = d
        jd++
        if (jd > monthLength(jy, jm)) {
            jd = 1
            jm++
        }
        if (jm > 12) {
            jm = 1
            jy++
        }
        return Date(jy, jm, jd)
    }

    private fun prevDay(d: Date): Date {
        var (jy, jm, jd) = d
        jd--
        if (jd < 1) {
            jm--
            if (jm < 1) {
                jm = 12
                jy--
            }
            jd = monthLength(jy, jm)
        }
        return Date(jy, jm, jd)
    }
}
