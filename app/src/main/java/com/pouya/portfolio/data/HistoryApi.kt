package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.BinanceKlinesApi
import com.pouya.portfolio.data.remote.CoinGeckoRangeApi
import com.pouya.portfolio.data.remote.FrankfurterApi
import com.pouya.portfolio.data.remote.TalagramApi
import com.pouya.portfolio.data.remote.TalagramBars
import com.pouya.portfolio.data.remote.TgjuHistory
import com.pouya.portfolio.data.remote.TgjuHistoryApi
import com.pouya.portfolio.data.remote.TseApi
import com.pouya.portfolio.data.remote.YahooApi
import com.pouya.portfolio.data.remote.YahooChart
import com.squareup.moshi.Moshi
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

/**
 * Daily price history for any asset id in [com.pouya.portfolio.core.ui.Assets.all].
 *
 * `suspend fun getDaily(assetId, days)` → List<(epochMs, value)> sorted by time.
 *
 * Sources per asset class:
 * - btc/eth       → Binance klines (1d close) → CoinGecko market_chart fallback
 * - eur/gbp       → TGJU DataTables archive (price_eur/price_gbp, day-close,
 *                   rial → toman): the DIRECT Iranian-market price. Pouya's
 *                   correction 2026-09-29: the old Frankfurter cross-rate
 *                   (EUR/USD × USD/IRT) assumed no-arbitrage; in Iran's
 *                   market EUR/GBP carry their own premium/discount.
 *                   Frankfurter survives only inside the documented
 *                   cold-cache cross-rate fallback.
 * - oil/US stocks → Yahoo Finance chart via reader proxy (1d bars)
 * - usd/gold18/coin → TGJU DataTables archive (day-close, rial → toman)
 * - ayar          → TGJU merge (gc3 legacy series + ime_fund_ayar) with a
 *                   TSETMC daily-list path (Iran-only) as extra fallback
 *                   when the tgju merge yields nothing
 * - kahroba       → talagram.org symbol-archives daily bars (works
 *                   worldwide; TSETMC is Iran-only and unwired here)
 *
 * Total failure returns an empty list (UI shows an empty chart), never throws.
 */
interface HistoryApi {

    suspend fun getDaily(assetId: String, days: Int): List<Pair<Long, Double>>

    /**
     * Same as [getDaily] but clamps to the FULL archive length (no MAX_DAYS
     * cap) — used for long FX series (usd/toman, eur/usd) needed to convert
     * historical portfolio values at THEIR point in time.
     */
    suspend fun getDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /**
     * Intraday points for the market sparkline: the last 24 hours, sorted by
     * time, values in the asset's NATIVE unit (USD for crypto/fiat/oil/stocks,
     * toman for tgju assets). Default empty → the UI falls back to a synthetic
     * shape anchored on the real 24h change; only btc/eth have real hourly
     * data today (Binance 1h klines).
     */
    suspend fun getIntraday24h(assetId: String): List<Pair<Long, Double>> = emptyList()
}

class RealHistoryApi(
    private val binance: BinanceKlinesApi,
    private val gecko: CoinGeckoRangeApi,
    private val frankfurter: FrankfurterApi,
    private val yahoo: YahooApi,
    private val tse: TseApi? = null,
    private val tgju: TgjuHistoryApi? = null,
    private val talagram: TalagramApi? = null,
    private val disk: HistoryDiskCache? = null,
) : HistoryApi {

    /** Per (assetId,limit) in-memory cache — survives config changes, not process death. */
    private val mem = HashMap<String, Pair<Long, List<Pair<Long, Double>>>>()

    /** Wrap a raw series with the disk cache: success refreshes it, empty/failed
     *  reads fall back to the last good copy (memory → disk), however old. */
    private suspend fun cached(assetId: String, limit: Int, fresh: suspend () -> List<Pair<Long, Double>>): List<Pair<Long, Double>> {
        val key = "$assetId:$limit"
        mem[key]?.let { (ts, series) ->
            if (series.isNotEmpty() && System.currentTimeMillis() - ts < CACHE_TTL_MS) return series
        }
        val result = fresh()
        if (result.isNotEmpty()) {
            mem[key] = System.currentTimeMillis() to result
            disk?.put(assetId, limit, result)
            return result
        }
        // fresh failed/empty → memory stale copy, then disk
        mem[key]?.second?.takeIf { it.isNotEmpty() }?.let { return it }
        return disk?.get(assetId, limit) ?: emptyList()
    }

    override suspend fun getDaily(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, MAX_DAYS)
        return getDailyImpl(assetId, limit)
    }

    /** Full-archive variant — no MAX_DAYS clamp (used for FX series). */
    override suspend fun getDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, 10_000)
        return getDailyImpl(assetId, limit)
    }

    /**
     * Real intraday sparkline data for the last 24h, sorted ascending:
     *  - btc/eth: Binance HOURLY klines (interval "1h", limit 25 → 24 closes)
     *  - stocks + oil (aapl/msft/nvda/tsla/amzn/brent/wti): Yahoo chart with
     *    interval "5m", range "1d" (real 5-minute bars)
     * Every other asset (tgju-backed) has no free intraday source and returns
     * an empty list — callers fall back to daily series. Never throws; total
     * failure = empty list.
     */
    override suspend fun getIntraday24h(assetId: String): List<Pair<Long, Double>> {
        val id = assetId.lowercase()
        if (id == "btc" || id == "eth") {
            val symbol = if (id == "btc") "BTCUSDT" else "ETHUSDT"
            return try {
                binance.klines(symbol = symbol, interval = "1h", limit = 25)
                    .mapNotNull { row ->
                        if (row.size < 5) return@mapNotNull null
                        val ts = row[0].toLongOrNull() ?: return@mapNotNull null
                        val close = row[4].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                            ?: return@mapNotNull null
                        ts to close
                    }
                    .sortedBy { it.first }
                    .takeLast(24)
            } catch (_: Exception) {
                emptyList()
            }
        }
        val symbol = YahooApi.symbolFor[id]
        if (symbol != null) {
            return try {
                val raw = yahoo.chart(
                    url = YahooApi.proxiedChartUrl(symbol),
                    interval = "5m",
                    range = "1d",
                ).string()
                (YahooChart.parse(raw)?.daily ?: emptyList())
                    .sortedBy { it.first }
                    .takeLast(78) // 6.5h trading day @ 5m ≈ 78 bars
            } catch (_: Exception) {
                emptyList()
            }
        }
        return emptyList()
    }

    private suspend fun getDailyImpl(assetId: String, limit: Int): List<Pair<Long, Double>> =
        cached(assetId, limit) {
            try {
                when (assetId.lowercase()) {
                    "btc", "eth" -> cryptoDaily(assetId, limit)
                    // Direct Iranian-market fiat (toman-native). See
                    // iranFiatDaily for the documented cross-rate fallback.
                    "eur" -> iranFiatDaily(TgjuHistoryApi.SLUG_EUR, limit)
                    "gbp" -> iranFiatDaily(TgjuHistoryApi.SLUG_GBP, limit)
                    "brent", "wti", "aapl", "msft", "nvda", "tsla", "amzn" -> yahooDaily(assetId, limit)
                    "usd" -> tgjuDaily(TgjuHistoryApi.SLUG_USD, limit)
                    "gold18" -> tgjuDaily(TgjuHistoryApi.SLUG_GOLD18, limit)
                    "coin" -> tgjuDaily(TgjuHistoryApi.SLUG_COIN, limit)
                    "ayar" -> ayarDaily(limit)
                    "kahroba" -> kahrobaDaily(limit)
                    else -> emptyList()
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    // ---------- crypto: Binance klines → CoinGecko market_chart ----------

    private suspend fun cryptoDaily(assetId: String, days: Int): List<Pair<Long, Double>> {
        val symbol = if (assetId.equals("btc", true)) "BTCUSDT" else "ETHUSDT"
        try {
            val klines = binance.klines(symbol = symbol, interval = "1d", limit = days)
            val out = klines.mapNotNull { row ->
                if (row.size < 5) return@mapNotNull null
                val ts = row[0].toLongOrNull() ?: return@mapNotNull null
                val close = row[4].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                    ?: return@mapNotNull null
                ts to close
            }
            if (out.isNotEmpty()) return out.sortedBy { it.first }
        } catch (_: Exception) {
        }
        // Fallback: CoinGecko market_chart (hourly points for 1-90 days).
        val geckoId = if (assetId.equals("btc", true)) "bitcoin" else "ethereum"
        val range = try {
            gecko.marketChart(id = geckoId, vsCurrency = "usd", days = days)
        } catch (_: Exception) {
            return emptyList()
        }
        return range.prices.orEmpty()
            .mapNotNull { p ->
                if (p.size < 2) return@mapNotNull null
                val v = p[1].takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                p[0].toLong() to v
            }
            .sortedBy { it.first }
    }

    // ---------- usd/gold18/coin + ayar: TGJU DataTables archive ----------

    /**
     * Full-archive pull of one tgju slug, paginated 500 rows at a time until
     * recordsTotal is covered, then the newest [days] points. Null/throwing
     * pages keep what was collected so far; never throws.
     */
    private suspend fun tgjuDaily(slug: String, days: Int): List<Pair<Long, Double>> {
        val api = tgju ?: return emptyList()
        val series = TgjuHistory.fetchAll { start, length ->
            try {
                api.rows(slug = slug, start = start, length = length).string()
            } catch (_: Exception) {
                null
            }
        }
        return TgjuHistory.recent(series, days)
    }

    /**
     * Ayar gold ETF history = merged TGJU series (legacy gc3 2019–2026/08 +
     * ime_fund_ayar 2026/02→now, ime rows preferred on overlap). The TSETMC
     * daily list (Iran-only) is an extra fallback when the merge is empty.
     */
    private suspend fun ayarDaily(days: Int): List<Pair<Long, Double>> {
        // The two archive pulls bypass getDaily()'s cached() wrapper (they are
        // internal), so cache them under their own keys — otherwise every
        // detail/chart open re-downloads two full archives and invites the
        // tgju rate-limit that blanks ayar.
        val legacy = cached("ayar_legacy", MAX_DAYS) { tgjuDaily(TgjuHistoryApi.SLUG_AYAR_LEGACY, Int.MAX_VALUE) }
        val current = cached("ayar_current", MAX_DAYS) { tgjuDaily(TgjuHistoryApi.SLUG_AYAR, Int.MAX_VALUE) }
        val merged = TgjuHistory.merge(primary = current, fallback = legacy)
        if (merged.isNotEmpty()) return TgjuHistory.recent(merged, days)
        return cached("ayar_tse", MAX_DAYS) { tseDaily(days) }
    }

    // ---------- ayar: TSETMC daily list (Iran-only, best effort) ----------

    /** Daily closes from TSETMC; empty outside Iran or when `tse` is not wired. */
    private suspend fun tseDaily(days: Int): List<Pair<Long, Double>> {
        val tse = tse ?: return emptyList()
        val raw = try {
            tse.closingPriceDailyList(TseApi.AYAR_INS_CODE).string()
        } catch (_: Exception) {
            return emptyList()
        }
        return TseApi.parseDailyList(raw).sortedBy { it.first }.takeLast(days)
    }

    // ---------- kahroba: talagram.org daily bars (works worldwide) ----------

    /**
     * Kahroba gold ETF history = talagram.org symbol-archives daily bars
     * (ticker=kahroba, countBack=5000 → the full archive), rial ÷10 → toman.
     * Cached under its own key like the ayar sub-feeds so a chart open never
     * re-downloads the whole archive.
     */
    private suspend fun kahrobaDaily(days: Int): List<Pair<Long, Double>> {
        val full = cached("kahroba_full", MAX_DAYS) {
            val api = talagram ?: return@cached emptyList()
            val nowSec = System.currentTimeMillis() / 1000L
            val raw = try {
                api.bars(
                    ticker = TalagramApi.TICKER_KAHROBA,
                    from = 0L,
                    to = nowSec,
                    countBack = 5000,
                ).string()
            } catch (_: Exception) {
                return@cached emptyList()
            }
            TalagramBars.parseCloses(raw)
                .map { (ts, rial) -> ts to rial / TgjuHistory.RIALS_PER_TOMAN }
        }
        return TgjuHistory.recent(full, days)
    }

    // ---------- fiat: direct Iranian series (Frankfurter only in the fallback) ----------

    /**
     * Direct Iranian-market fiat history (TOMAN-native): the tgju
     * DataTables archive for [slug] (price_eur / price_gbp), newest [days]
     * points. This is the REAL Iranian price — the old Frankfurter
     * cross-rate (EUR/USD × USD/IRT) is NOT used here.
     *
     * FALLBACK — exactly when it kicks in: only when the tgju archive
     * returns NOTHING on a cold cache (no usable rows AND no memory/disk
     * copy — the cached() wrapper above already prefers the last good
     * copy). It never patches gaps: missing days inside a working series
     * forward-fill from the direct series itself downstream. The fallback
     * assumes no-arbitrage and therefore drops the real Iranian
     * premium/discount — strictly worse than the direct series, kept only
     * so a broken endpoint can't blank the chart on first install.
     */
    private suspend fun iranFiatDaily(slug: String, days: Int): List<Pair<Long, Double>> {
        val direct = tgjuDaily(slug, days)
        if (direct.isNotEmpty()) return direct
        return crossRateFiatFallback(slug, days)
    }

    /**
     * Last-resort cross-rate (see [iranFiatDaily] for when it kicks in):
     * Frankfurter USD-per-unit × tgju USD/IRT, joined per calendar day
     * with USD/IRT forward-filled to each ECB date. Values are toman.
     */
    private suspend fun crossRateFiatFallback(slug: String, days: Int): List<Pair<Long, Double>> {
        val unit = if (slug == TgjuHistoryApi.SLUG_GBP) "gbp" else "eur"
        val usdPerUnit = fiatUsdRates(unit, days)
        if (usdPerUnit.isEmpty()) return emptyList()
        val usdToman = tgjuDaily(TgjuHistoryApi.SLUG_USD, days + 8)
        if (usdToman.isEmpty()) return emptyList()
        var j = 0
        var last: Double? = null
        val out = ArrayList<Pair<Long, Double>>(usdPerUnit.size)
        for ((ts, rate) in usdPerUnit) {
            while (j < usdToman.size && usdToman[j].first <= ts) {
                last = usdToman[j].second
                j++
            }
            val u2i = last
            if (u2i != null && u2i > 0.0) out.add(ts to rate * u2i)
        }
        return out
    }

    /** Frankfurter (ECB) USD-per-unit series for eur/gbp. Unit = USD. */
    private suspend fun fiatUsdRates(unit: String, days: Int): List<Pair<Long, Double>> {
        val target = unit.uppercase()
        val end = LocalDate.now(ZoneOffset.UTC)
        val start = end.minusDays((days + 4).toLong()) // ECB skips weekends/holidays
        val series = try {
            frankfurter.timeseries(
                start = start.toString(),
                end = end.toString(),
                // gbp needs BOTH rates: GBP price in USD = usd / gbp
                symbols = if (target == "EUR") "USD" else if (target == "GBP") "USD,GBP" else target,
            )
        } catch (_: Exception) {
            return emptyList()
        }
        val rates = series.rates ?: return emptyList()
        return rates.mapNotNull { (dateStr, byCurrency) ->
            val ts = runCatching {
                LocalDate.parse(dateStr).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull() ?: return@mapNotNull null
            val value = if (target == "GBP") {
                // EUR-base API: EUR→USD and EUR→GBP. GBP-in-USD = usd/gbp
                val usd = byCurrency["USD"]?.takeIf { it.isFinite() && it > 0.0 }
                val gbp = byCurrency["GBP"]?.takeIf { it.isFinite() && it > 0.0 }
                if (usd != null && gbp != null) usd / gbp else null
            } else {
                byCurrency[if (target == "EUR") "USD" else target]
                    ?.takeIf { it.isFinite() && it > 0.0 }
            } ?: return@mapNotNull null
            ts to value
        }.sortedBy { it.first }
    }

    // ---------- oil + US stocks: Yahoo chart (via reader proxy) ----------

    private suspend fun yahooDaily(assetId: String, days: Int): List<Pair<Long, Double>> {
        val symbol = YahooApi.symbolFor[assetId.lowercase()] ?: return emptyList()
        val range = if (days <= 7) "10d" else if (days <= 30) "1mo" else if (days <= 90) "3mo" else "1y"
        val raw = try {
            yahoo.chart(
                url = YahooApi.proxiedChartUrl(symbol),
                interval = "1d",
                range = range,
            ).string()
        } catch (_: Exception) {
            return emptyList()
        }
        val quote = YahooChart.parse(raw) ?: return emptyList()
        return quote.daily.takeLast(days)
    }

    companion object {
        const val MAX_DAYS = 365
        private const val CACHE_TTL_MS = 6 * 60 * 60_000L  // 6h refresh window

        fun make(
            connectTimeoutSec: Long = 15,
            readTimeoutSec: Long = 25,
            ctx: android.content.Context? = null,
        ): RealHistoryApi {
            val moshi = Moshi.Builder().build()
            val client = OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .build()
            fun <T> make(base: String, cls: Class<T>): T = Retrofit.Builder()
                .baseUrl(base)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(cls)
            return RealHistoryApi(
                binance = make(BinanceKlinesApi.BASE_URL, BinanceKlinesApi::class.java),
                gecko = make(CoinGeckoRangeApi.BASE_URL, CoinGeckoRangeApi::class.java),
                frankfurter = make(FrankfurterApi.BASE_URL, FrankfurterApi::class.java),
                yahoo = make(YahooApi.BASE_URL, YahooApi::class.java),
                tgju = TgjuHistoryApi.make(client),
                talagram = TalagramApi.make(client),
                disk = ctx?.let { HistoryDiskCache(it) },
            )
        }
    }
}


/**
 * Tiny JSON disk cache of daily series, keyed by "assetId:limit".
 * Purpose: tgju rate-limits bursts; when a refresh fails the chart must
 * still show the last good data instead of "No history yet".
 */
class HistoryDiskCache(private val ctx: android.content.Context) {
    private val prefs = ctx.getSharedPreferences("history_cache", android.content.Context.MODE_PRIVATE)

    fun get(assetId: String, limit: Int): List<Pair<Long, Double>> {
        return try {
            val raw = prefs.getString(key(assetId, limit), null) ?: return emptyList()
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<Pair<Long, Double>>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONArray(i)
                val t = o.getLong(0)
                val v = o.getDouble(1)
                if (v > 0.0 && t > 0) out.add(t to v)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun put(assetId: String, limit: Int, series: List<Pair<Long, Double>>) {
        if (series.isEmpty()) return
        try {
            val arr = org.json.JSONArray()
            series.forEach { (t, v) -> arr.put(org.json.JSONArray().put(t).put(v)) }
            prefs.edit().putString(key(assetId, limit), arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    /**
     * v2 (2026-09-29): eur/gbp history switched from Frankfurter
     * USD-per-unit to the direct Iranian-market toman series (tgju
     * price_eur/price_gbp). The old "eur:<days>" entries hold USD values;
     * without a version bump the new code would read them as toman
     * (~1e5x wrong). Bumping invalidates the whole cache once.
     */
    private fun key(assetId: String, limit: Int) = "v2:${assetId.lowercase()}:$limit"
}
