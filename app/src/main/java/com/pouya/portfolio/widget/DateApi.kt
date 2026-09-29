package com.pouya.portfolio.widget

import android.util.Log
import com.pouya.portfolio.core.network.AppHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Fetches the authoritative Jalali date from an Iranian time source:
 * `https://api.keybit.ir/time/` — a free Iranian API used by Iranian
 * Android apps for the Shamsi calendar.
 *
 * One tiny GET per refresh (12h cadence via [DateRefreshWorker]); the
 * result is cached in SharedPreferences and the widget renders from the
 * cache — the provider itself still does zero networking.
 *
 * The response schema is parsed defensively (regex field scan, no JSON
 * library, several candidate containers/keys, strict range checks) because
 * the schema is not versioned. A strong parse (year+month+day inside a
 * date/shamsi/jalali object) is trusted outright. A weak parse (whole-body
 * scan) is cross-checked against the local [JalaliDate] computation and
 * rejected if it disagrees by more than 3 days. Anything unexpected →
 * null → the widget falls back to the local computation, so it never
 * shows a wrong or blank date.
 */
object DateApi {

    private const val TAG = "DateApi"
    const val URL = "https://api.keybit.ir/time/"

    suspend fun fetch(): JalaliDate.Date? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(URL).get().build()
            AppHttp.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "fetch HTTP ${resp.code}")
                    return@withContext null
                }
                val body = resp.body?.string() ?: return@withContext null
                parse(body)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetch failed: ${e.message}")
            null
        }
    }

    /**
     * Defensive parse of the API body. Returns null when nothing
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
