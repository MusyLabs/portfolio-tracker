package com.pouya.portfolio.data.remote

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Pure-Kotlin parser for the tgju `today-table-data` intraday endpoint
 * (v7.6 real 1D charts).
 *
 * Wire shape (verified live 2026-09-29):
 * `GET v1/market/indicator/today-table-data/{slug}?lang=fa` →
 * `{"data":[[price,"HH:MM:SS",change,change%,...], ...]}` — one row per real
 * tick, timestamps in Asia/Tehran, today only. The payload is `{"data":[]}`
 * while the market is closed. Prices are RIAL (÷10 → toman) and may carry
 * thousands separators.
 *
 * No Android/Moshi dependency — runs in plain JVM unit tests.
 */
object TgjuTodayTicks {

    /** Asia/Tehran — the exchange timezone the tick timestamps live in. */
    val TEHRAN: ZoneId = ZoneId.of("Asia/Tehran")

    private val TIME = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

    /**
     * One payload → (epochMs, toman) pairs, sorted ascending, timestamp
     * collisions deduplicated (later row wins). Every valid tick is kept —
     * nothing is downsampled. Invalid/missing rows are skipped; an empty or
     * malformed payload yields an empty list (never throws).
     *
     * @param anchorToman optional trusted level for this indicator (e.g. the
     * last daily close): when the tick median disagrees with the anchor by
     * more than 2x in EITHER direction, the ticks are rescaled to the
     * anchor. This reconciles unit surprises between the daily archive and
     * the tick feed (e.g. the talagram-vs-tgju scale question on عیار)
     * without inventing or dropping any point.
     */
    fun parse(
        rawJson: String,
        nowMs: Long = System.currentTimeMillis(),
        anchorToman: Double? = null,
    ): List<Pair<Long, Double>> {
        val rows = try {
            splitRows(extractDataArray(rawJson))
        } catch (_: Exception) {
            return emptyList()
        }
        if (rows.isEmpty()) return emptyList()
        val today = Instant.ofEpochMilli(nowMs).atZone(TEHRAN).toLocalDate()
        val byTs = LinkedHashMap<Long, Double>()
        for (row in rows) {
            val cells = try {
                splitCells(row)
            } catch (_: Exception) {
                continue
            }
            if (cells.size < 2) continue
            val toman = rialToToman(cells[0]) ?: continue
            val ts = toEpochMs(cells[1], today) ?: continue
            byTs[ts] = toman // later row wins on collision
        }
        if (byTs.isEmpty()) return emptyList()
        val sorted = byTs.entries.map { it.key to it.value }.sortedBy { it.first }
        return rescaleToAnchor(sorted, anchorToman)
    }

    /** "1,234,567" / 1234567 / "1234567" (rial) → toman, null when unusable. */
    fun rialToToman(cell: String): Double? {
        val cleaned = cell.trim().trim('"').replace(",", "").replace("٬", "")
        val rial = cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            ?: return null
        return rial / TgjuHistory.RIALS_PER_TOMAN
    }

    /** "HH:MM:SS" (Asia/Tehran, [today]) → epoch ms. Null when invalid. */
    fun toEpochMs(timeCell: String, today: LocalDate): Long? {
        val t = timeCell.trim().trim('"')
        val m = TIME.matchEntire(t) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val sec = m.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null
        if (h > 23 || min > 59 || sec > 59) return null
        return try {
            today.atTime(LocalTime.of(h, min, sec)).atZone(TEHRAN).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Rescales [ticks] so their median matches [anchorToman] when the two
     * disagree by more than 2x either way (unit mismatch between the daily
     * archive and the tick feed). Agreement within 2x → untouched. Null
     * anchor or non-positive median → untouched. Pure; unit-testable.
     */
    fun rescaleToAnchor(
        ticks: List<Pair<Long, Double>>,
        anchorToman: Double?,
    ): List<Pair<Long, Double>> {
        if (ticks.isEmpty()) return ticks
        val anchor = anchorToman?.takeIf { it.isFinite() && it > 0.0 } ?: return ticks
        val sorted = ticks.map { it.second }.sorted()
        val median = sorted[sorted.size / 2]
        if (!median.isFinite() || median <= 0.0) return ticks
        val ratio = anchor / median
        if (ratio >= 0.5 && ratio <= 2.0) return ticks
        // Guard against absurd anchors: never scale by more than 1e4 either way.
        val clamped = ratio.coerceIn(1e-4, 1e4)
        return ticks.map { (ts, v) -> ts to v * clamped }
    }

    /**
     * Assembles the full 1D series for a tgju-backed asset (v7.6):
     * last-daily-close anchor + every real today tick + current live-price
     * anchor, sorted by timestamp with collisions deduplicated (later source
     * wins). Empty ticks + closed market → an honest flat series at the last
     * known price (no fabricated wiggles, no diagonal two-point line).
     * Never throws; total failure = empty list.
     */
    fun assemble1d(
        lastDailyCloseToman: Double?,
        ticks: List<Pair<Long, Double>>,
        liveToman: Double?,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Pair<Long, Double>> {
        val byTs = LinkedHashMap<Long, Double>()
        val close = lastDailyCloseToman?.takeIf { it.isFinite() && it > 0.0 }
        val live = liveToman?.takeIf { it.isFinite() && it > 0.0 }
        // No real ticks: never fabricate a diagonal between close and live.
        // Flat honest line at the live price (or close if no live).
        if (ticks.isEmpty()) {
            val flat = live ?: close
            if (flat != null && flat > 0.0) {
                val startOfToday = Instant.ofEpochMilli(nowMs).atZone(TEHRAN)
                    .toLocalDate().atStartOfDay(TEHRAN).toInstant().toEpochMilli()
                return listOf(startOfToday to flat, maxOf(nowMs, startOfToday + 1) to flat)
            }
            return emptyList()
        }
        if (close != null) {
            // Anchor at the previous close: start of today in Tehran, one ms
            // before any real tick so the anchor never collides with a tick.
            val startOfToday = Instant.ofEpochMilli(nowMs).atZone(TEHRAN)
                .toLocalDate().atStartOfDay(TEHRAN).toInstant().toEpochMilli()
            val anchorTs = (ticks.firstOrNull()?.first ?: (nowMs + 1)) - 1
            byTs[startOfToday.coerceAtMost(anchorTs)] = close
        }
        for ((ts, v) in ticks) byTs[ts] = v
        if (live != null) {
            // Live anchor at "now", strictly after the last tick so the
            // chart always ends at the current price.
            val liveTs = maxOf(nowMs, (ticks.lastOrNull()?.first ?: 0L) + 1)
            byTs[liveTs] = live
        }
        val out = byTs.entries.map { it.key to it.value }.sortedBy { it.first }
        if (out.size >= 2) return out
        // Honest closed-market flat: last known price centred on today —
        // two points at the SAME price so the line is flat, never diagonal.
        val flat = close ?: live ?: ticks.lastOrNull()?.second
        if (flat != null && flat > 0.0) {
            val startOfToday = Instant.ofEpochMilli(nowMs).atZone(TEHRAN)
                .toLocalDate().atStartOfDay(TEHRAN).toInstant().toEpochMilli()
            return listOf(startOfToday to flat, maxOf(nowMs, startOfToday + 1) to flat)
        }
        return out
    }

    /** Extracts the raw body of the top-level "data" array (without brackets). */
    private fun extractDataArray(rawJson: String): String {
        val keyIdx = rawJson.indexOf("\"data\"")
        if (keyIdx < 0) throw IllegalArgumentException("no data key")
        val open = rawJson.indexOf('[', keyIdx)
        if (open < 0) throw IllegalArgumentException("no data array")
        var depth = 0
        var inStr = false
        var i = open
        while (i < rawJson.length) {
            val c = rawJson[i]
            if (c == '"' && (i == 0 || rawJson[i - 1] != '\\')) inStr = !inStr
            if (!inStr) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) return rawJson.substring(open + 1, i)
                }
            }
            i++
        }
        throw IllegalArgumentException("unterminated data array")
    }

    /** Splits one data-array body into its top-level row bodies ("[...]"). */
    private fun splitRows(dataBody: String): List<String> {
        val rows = ArrayList<String>()
        var depth = 0
        var inStr = false
        var rowStart = -1
        var i = 0
        while (i < dataBody.length) {
            val c = dataBody[i]
            if (c == '"' && (i == 0 || dataBody[i - 1] != '\\')) inStr = !inStr
            if (!inStr) {
                if (c == '[') {
                    if (depth == 0) rowStart = i
                    depth++
                } else if (c == ']') {
                    depth--
                    if (depth == 0 && rowStart >= 0) {
                        rows.add(dataBody.substring(rowStart + 1, i))
                        rowStart = -1
                    }
                }
            }
            i++
        }
        return rows
    }

    /** Quote-aware cell split of one row body. */
    private fun splitCells(rowBody: String): List<String> {
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var inStr = false
        var i = 0
        while (i < rowBody.length) {
            val c = rowBody[i]
            if (c == '"' && (i == 0 || rowBody[i - 1] != '\\')) {
                inStr = !inStr
                i++
                continue
            }
            if (c == ',' && !inStr) {
                cells.add(cur.toString())
                cur.clear()
            } else {
                cur.append(c)
            }
            i++
        }
        cells.add(cur.toString())
        return cells
    }
}
