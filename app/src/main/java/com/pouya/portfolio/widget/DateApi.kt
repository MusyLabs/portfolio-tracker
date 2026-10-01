package com.pouya.portfolio.widget

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Date-source chain for the Jalali date widget. Tried in order, first
 * success wins:
 *
 *  1. `https://api.keybit.ir/time/` — Iranian Shamsi API, returns the
 *     Jalali date directly (the Iranian source Pouya asked for).
 *  2. `https://timeapi.io/api/Time/current/zone?timeZone=Asia/Tehran` —
 *     global, reliable Tehran wall-clock; the Gregorian date is converted
 *     locally with the tested [JalaliDate]. Backup for when the Iranian
 *     source is unreachable (as happened on 2026-10-01: the keybit fetch
 *     never landed, the widget silently fell back to local).
 *  3. Local: device clock + [JalaliDate] (always available, offline-safe).
 *
 * One tiny GET per refresh with tight timeouts (the whole chain is
 * budgeted ~8s) so the widget's broadcast path never blocks. The result
 * is cached in SharedPreferences and the widget renders from the cache.
 * Every attempt logs which source won, so a future failure can be
 * diagnosed from logcat instead of guessed at.
 */
object DateApi {

    private const val TAG = "DateApi"
    const val KEYBIT_URL = "https://api.keybit.ir/time/"
    const val TIMEAPI_URL = "https://timeapi.io/api/Time/current/zone?timeZone=Asia/Tehran"

    /**
     * Short-timeout client: the whole chain must fit inside the widget
     * provider's goAsync window (~10s), so each call is hard-capped at 4s.
     */
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Runs the source chain. Blocking — call only from a background thread
     * (the provider's goAsync thread or a worker). Never throws.
     */
    fun fetchBlocking(): JalaliDate.Date? {
        // 1. Iranian source: Shamsi date directly.
        get(KEYBIT_URL)?.let { body ->
            parse(body)?.let { d ->
                Log.i(TAG, "date source: keybit -> $d")
                return d
            }
            Log.w(TAG, "keybit body unparseable, trying timeapi")
        }
        // 2. Global source: trusted Tehran wall-clock -> local conversion.
        get(TIMEAPI_URL)?.let { body ->
            parseTimeApi(body)?.let { d ->
                Log.i(TAG, "date source: timeapi -> $d")
                return d
            }
            Log.w(TAG, "timeapi body unparseable, using local")
        }
        // 3. Local fallback (device clock). Always available.
        val d = JalaliDate.today()
        Log.i(TAG, "date source: local -> $d")
        return d
    }

    /** Coroutine wrapper for the worker path. */
    suspend fun fetch(): JalaliDate.Date? = withContext(Dispatchers.IO) { fetchBlocking() }

    private fun get(url: String): String? {
        return try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "GET $url -> HTTP ${resp.code}")
                    return null
                }
                resp.body?.string()
            }
        } catch (e: Exception) {
            Log.w(TAG, "GET $url failed: ${e.message}")
            null
        }
    }

    /**
     * Defensive parse of the keybit API body. Returns null when nothing
     * trustworthy is found.
     */
    fun parse(body: String): JalaliDate.Date? {
        // Strong: date-like object containers first.
        val containers = listOf("date", "shamsi", "jalali", "persian", "solar")
            .mapNotNull { extractObject(body, it) }
        for (scope in containers) {
            val d = readFields(scope, weak = false) ?: continue
            return d // trusted: explicit date object, all fields in range
        }
        // Weak: whole-body scan, cross-checked against local computation.
        val weak = readFields(body, weak = true) ?: return null
        val local = JalaliDate.today()
        val diff = JalaliDate.daysBetween(weak, local)
        if (diff == Int.MAX_VALUE || kotlin.math.abs(diff) > 3) {
            Log.w(TAG, "weak parse $weak disagrees with local $local; rejecting")
            return null
        }
        return weak
    }

    /**
     * Parses a timeapi.io response, e.g.
     * `{"dateTime":"2026-10-01T05:06:22.8951778",...}`, and converts the
     * Tehran wall-clock date with [JalaliDate]. Null on anything
     * unexpected or out of sane range.
     */
    fun parseTimeApi(body: String): JalaliDate.Date? {
        val m = Regex("\"dateTime\"\\s*:\\s*\"(\\d{4})-(\\d{2})-(\\d{2})")
            .find(body) ?: return null
        val (ys, ms, ds) = m.destructured
        val y = ys.toInt()
        val mo = ms.toInt()
        val d = ds.toInt()
        if (y !in 2020..2035 || mo !in 1..12 || d !in 1..31) return null
        return JalaliDate.fromGregorian(y, mo, d)
    }

    private fun readFields(scope: String, weak: Boolean): JalaliDate.Date? {
        // Specific keys first; single-letter fallbacks only in weak mode.
        val yearKeys = if (weak) arrayOf("year", "jy", "y") else arrayOf("year", "jy")
        val monthKeys = if (weak) arrayOf("month", "jm", "m") else arrayOf("month", "jm")
        val dayKeys = if (weak) arrayOf("day", "jd", "d") else arrayOf("day", "jd")
        val y = intField(scope, *yearKeys) ?: return null
        val m = intField(scope, *monthKeys) ?: return null
        val d = intField(scope, *dayKeys) ?: return null
        if (y !in 1300..1500 || m !in 1..12 || d !in 1..31) return null
        return JalaliDate.Date(y, m, d)
    }

    /** "key": 1405 or "key": "1405" — first match wins. */
    fun intField(scope: String, vararg keys: String): Int? {
        for (k in keys) {
            val match = Regex("\"$k\"\\s*:\\s*\"?(\\d+)\"?").find(scope) ?: continue
            match.groupValues[1].toIntOrNull()?.let { return it }
        }
        return null
    }

    /** Substring of the first `"key": { ... }` object (balanced braces). */
    fun extractObject(body: String, key: String): String? {
        val open = Regex("\"$key\"\\s*:\\s*\\{").find(body) ?: return null
        var depth = 0
        var i = open.range.last // index of '{'
        while (i < body.length) {
            if (body[i] == '{') depth++
            if (body[i] == '}') {
                depth--
                if (depth == 0) return body.substring(open.range.last, i + 1)
            }
            i++
        }
        return null
    }
}
