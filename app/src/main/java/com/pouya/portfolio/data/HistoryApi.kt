package com.pouya.portfolio.data

import com.pouya.portfolio.data.remote.ArzdigitalApi
import com.pouya.portfolio.data.remote.BinanceKlinesApi
import com.pouya.portfolio.data.remote.CoinGeckoRangeApi
import com.pouya.portfolio.data.remote.FrankfurterApi
import com.pouya.portfolio.data.remote.TalagramApi
import com.pouya.portfolio.data.remote.TalagramBars
import com.pouya.portfolio.data.remote.TgjuHistory
import com.pouya.portfolio.data.remote.TgjuHistoryApi
import com.pouya.portfolio.data.remote.TgjuTodayTicks
import com.pouya.portfolio.data.remote.TseApi
import com.pouya.portfolio.data.remote.YahooApi
import com.pouya.portfolio.data.remote.YahooChart
import com.squareup.moshi.Moshi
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
     * Cache-first read: the best locally-available series (memory → disk),
     * NO network. The UI paints this instantly, then revalidates in the
     * background via [refreshDaily] and morphs to the fresh series.
     * Skeletons are only for a true cold start with zero cache.
     */
    suspend fun getDailyCached(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /**
     * Network refresh of the cached series: updates memory + disk and
     * returns the fresh series; falls back to the last good local copy
     * when the network fails (never throws a bare failure at the UI).
     */
    suspend fun refreshDaily(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /**
     * Same as [getDaily] but clamps to the FULL archive length (no MAX_DAYS
     * cap) — used for long FX series (usd/toman, eur/usd) needed to convert
     * historical portfolio values at THEIR point in time.
     */
    suspend fun getDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDaily(assetId, days)

    /**
     * Cache-first variant of [getDailyMax] (no network) and its background
     * revalidation twin — used for the long historical FX series so a chart
     * never blocks on a multi-year archive download.
     */
    suspend fun getDailyMaxCached(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDailyMax(assetId, days)

    suspend fun refreshDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> =
        getDailyMax(assetId, days)

    /**
     * Intraday points for the last 24 hours, sorted by time, values in the
     * asset's NATIVE unit (USD for crypto/fiat/oil/stocks, toman for tgju
     * assets). Real sources: Binance 1h klines (btc/eth), Yahoo 5m chart
     * (stocks/oil), and the tgju today-tick tape for usd/gold18/coin/eur/
     * gbp/ayar (last daily close anchor + every real tick + live anchor).
     * Default empty → the UI falls back to its honest empty state.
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
    /** Arzdigital client (v7.9): honest 2-point USD 1D fallback when tgju's tape is dead. */
    private val arz: ArzdigitalApi? = null,
    /** Arzdigital chart history (v7.27): real 24h USDT/IRT intraday for USD 1D. */
    private val arzChart: ArzdigitalChartApi? = null,
    private val disk: HistoryDiskCache? = null,
    /**
     * Last known live price in the asset's NATIVE unit (v7.6): used as the
     * right-edge anchor of real 1D charts. Defaults to null (no anchor).
     */
    private val livePrice: (String) -> Double? = { null },
) : HistoryApi {

    /** Per (assetId,limit) in-memory cache — survives config changes, not process death. */
    private val mem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Pair<Long, Double>>>>()

    /** One day in ms — the delta sync overlap unit. */
    private val DAY_MS = 24L * 60L * 60L * 1000L

    private fun cacheKey(assetId: String, limit: Int) = "$assetId:$limit"

    /** Fresh memory copy (inside TTL), or null. */
    private fun memFresh(assetId: String, limit: Int): List<Pair<Long, Double>>? {
        val (ts, series) = mem[cacheKey(assetId, limit)] ?: return null
        return series.takeIf {
            it.isNotEmpty() && System.currentTimeMillis() - ts < CACHE_TTL_MS
        }
    }

    /** Best memory copy regardless of age, or null. */
    private fun memAny(assetId: String, limit: Int): List<Pair<Long, Double>>? =
        mem[cacheKey(assetId, limit)]?.second?.takeIf { it.isNotEmpty() }

    private fun diskGet(assetId: String, limit: Int): List<Pair<Long, Double>> =
        try {
            disk?.get(assetId, limit) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }

    /** Best locally-available series, no network: memory (any age) → disk. */
    private fun localOnly(assetId: String, limit: Int): List<Pair<Long, Double>> =
        memAny(assetId, limit) ?: diskGet(assetId, limit)

    /**
     * Network refresh of one cached series: success updates memory + disk;
     * empty/failed reads fall back to the last good copy (memory → disk),
     * however old. Never throws.
     *
     * v7.6 delta sync: when a [delta] fetcher is provided AND a local series
     * exists, only rows newer than the cached tip are fetched and merged by
     * timestamp (delta wins on overlap) — the full archive is not
     * re-downloaded. Cold cache or delta failure falls back to [fresh].
     * [window] re-applies the same trailing-window cut the full fetch
     * applies so merged series match full-fetch semantics exactly.
     */
    private suspend fun networkRefresh(
        assetId: String,
        limit: Int,
        fresh: suspend () -> List<Pair<Long, Double>>,
        delta: (suspend (sinceTs: Long) -> List<Pair<Long, Double>>)? = null,
        window: (List<Pair<Long, Double>>) -> List<Pair<Long, Double>> = { it },
    ): List<Pair<Long, Double>> {
        val old = localOnly(assetId, limit)
        val result = try {
            if (delta != null && old.isNotEmpty()) {
                val since = old.maxOf { it.first }
                val d = delta(since)
                if (d.isNotEmpty()) window(mergeByTimestamp(old, d))
                else old // Nothing new on the source: keep the cached series.
            } else {
                fresh()
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (result.isNotEmpty()) {
            // `old` (the delta no-op) is already in mem+disk — no rewrite.
            if (result !== old) {
                mem[cacheKey(assetId, limit)] = System.currentTimeMillis() to result
                try {
                    disk?.put(assetId, limit, result)
                } catch (_: Exception) {
                }
            }
            return result
        }
        return old
    }

    /**
     * Per-source incremental fetcher for the delta sync, or null when the
     * source has no cheap delta form (Yahoo, CoinGecko, Frankfurter, TSETMC
     * daily list) — those keep the full refresh.
     */
    private fun deltaFor(assetId: String): (suspend (Long) -> List<Pair<Long, Double>>)? =
        when (assetId.lowercase()) {
            "btc" -> { since -> cryptoDelta("BTCUSDT", since) }
            "eth" -> { since -> cryptoDelta("ETHUSDT", since) }
            "usd" -> { since -> tgjuDelta(TgjuHistoryApi.SLUG_USD, since) }
            "gold18" -> { since -> tgjuDelta(TgjuHistoryApi.SLUG_GOLD18, since) }
            "coin" -> { since -> tgjuDelta(TgjuHistoryApi.SLUG_COIN, since) }
            "eur" -> { since -> tgjuDelta(TgjuHistoryApi.SLUG_EUR, since) }
            "gbp" -> { since -> tgjuDelta(TgjuHistoryApi.SLUG_GBP, since) }
            "ayar" -> { since -> talagramDelta(since, TalagramApi.TICKER_AYAR) }
            "kahroba" -> { since -> talagramDelta(since, TalagramApi.TICKER_KAHROBA) }
            else -> null
        }

    /**
     * The same trailing-window cut the full fetch applies, so a merged
     * series is shaped exactly like a fresh full-range fetch: tgju/talagram
     * feeds use the calendar-day cutoff (TgjuHistory.recent), the rest keep
     * the last `limit` rows.
     */
    private fun windowFor(assetId: String, limit: Int): (List<Pair<Long, Double>>) -> List<Pair<Long, Double>> =
        when (assetId.lowercase()) {
            "usd", "gold18", "coin", "eur", "gbp", "ayar", "kahroba" -> { series -> TgjuHistory.recent(series, limit) }
            else -> { series -> series.takeLast(limit) }
        }

    /** Pure timestamp merge used by the delta sync: no point is dropped or
     *  downsampled; on timestamp overlap the fresh delta wins. (Implemented
     *  by [TgjuHistory.merge]; this alias keeps the call sites readable.) */
    private fun mergeByTimestamp(
        old: List<Pair<Long, Double>>,
        delta: List<Pair<Long, Double>>,
    ): List<Pair<Long, Double>> =
        TgjuHistory.merge(primary = delta, fallback = old).sortedBy { it.first }

    /** Binance daily klines newer than [sinceTs] (one overlapping row refetches the still-forming bar). */
    private suspend fun cryptoDelta(symbol: String, sinceTs: Long): List<Pair<Long, Double>> {
        val start = (sinceTs - DAY_MS).coerceAtLeast(0L)
        return try {
            binance.klines(symbol = symbol, interval = "1d", limit = 10, startTime = start)
                .mapNotNull { row ->
                    if (row.size < 5) return@mapNotNull null
                    val ts = row[0].toLongOrNull() ?: return@mapNotNull null
                    if (ts < sinceTs - DAY_MS) return@mapNotNull null
                    val close = row[4].toDoubleOrNull()?.takeIf { v -> v.isFinite() && v > 0.0 }
                        ?: return@mapNotNull null
                    ts to close
                }
                .sortedBy { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * TGJU archive delta: the DataTables API returns newest-first with
     * start/length paging, so the first 5 rows cover anything newer than the
     * cached tip (at most one full day lands at a time). [TgjuHistory.parse]
     * converts one payload to (epochMs, close TOMAN), deduped by day.
     * The tip row itself is re-included (>=): tgju's current-day row is still
     * forming and can be revised, and the merge lets the fresh delta win on
     * overlap — same rule as [cryptoDelta].
     */
    private suspend fun tgjuDelta(slug: String, sinceTs: Long): List<Pair<Long, Double>> {
        val api = tgju ?: return emptyList()
        val raw = try {
            api.rows(slug = slug, orderDir = "desc", start = 0, length = 5).string()
        } catch (_: Exception) {
            return emptyList()
        }
        return TgjuHistory.parse(raw).filter { (ts, _) -> ts >= sinceTs }
    }

    /**
     * TGJU daily delta covering BOTH archive feeds (current slug + legacy
     * slug), merged by timestamp with the current feed winning — the same
     * merge rule as the full [ayarDaily] fetch.
     */
    private suspend fun ayarDelta(sinceTs: Long): List<Pair<Long, Double>> {
        val api = tgju ?: return emptyList()
        suspend fun page(slug: String): List<Pair<Long, Double>> = try {
            TgjuHistory.parse(api.rows(slug = slug, orderDir = "desc", start = 0, length = 5).string())
        } catch (_: Exception) {
            emptyList()
        }
        return TgjuHistory.merge(
            primary = page(TgjuHistoryApi.SLUG_AYAR),
            fallback = page(TgjuHistoryApi.SLUG_AYAR_LEGACY),
        ).filter { (ts, _) -> ts >= sinceTs }
    }

    /**
     * Talagram delta: symbol-archives accepts a unix-second `from`, so ask
     * for bars from the cached tip (with a 1-day overlap to absorb late
     * sessions). [TalagramBars.parseCloses] yields (epochMs, close RIAL).
     */
    private suspend fun talagramDelta(sinceTs: Long, ticker: String = TalagramApi.TICKER_KAHROBA): List<Pair<Long, Double>> {
        val api = talagram ?: return emptyList()
        val raw = try {
            api.bars(
                ticker = ticker,
                from = (sinceTs - DAY_MS).coerceAtLeast(0L) / 1000L,
                to = System.currentTimeMillis() / 1000L,
                countBack = 30,
                firstDataRequest = false,
            ).string()
        } catch (_: Exception) {
            return emptyList()
        }
        return TalagramBars.parseCloses(raw)
            .map { (ts, rial) -> ts to rial / TgjuHistory.RIALS_PER_TOMAN }
            .filter { (ts, _) -> ts > sinceTs - DAY_MS }
    }

    /** Wrap a raw series with the disk cache: success refreshes it, empty/failed
     *  reads fall back to the last good copy (memory → disk), however old. */
    private suspend fun cached(assetId: String, limit: Int, fresh: suspend () -> List<Pair<Long, Double>>): List<Pair<Long, Double>> {
        memFresh(assetId, limit)?.let { return it }
        return networkRefresh(assetId, limit, fresh, deltaFor(assetId), windowFor(assetId, limit))
    }

    override suspend fun getDailyCached(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, MAX_DAYS)
        return localOnly(assetId, limit)
    }

    override suspend fun refreshDaily(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, MAX_DAYS)
        return networkRefresh(
            assetId, limit,
            fresh = { getDailyImplFresh(assetId, limit) },
            delta = deltaFor(assetId),
            window = windowFor(assetId, limit),
        )
    }

    override suspend fun getDailyMaxCached(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, 10_000)
        return localOnly(assetId, limit)
    }

    override suspend fun refreshDailyMax(assetId: String, days: Int): List<Pair<Long, Double>> {
        val limit = days.coerceIn(2, 10_000)
        return networkRefresh(
            assetId, limit,
            fresh = { getDailyImplFresh(assetId, limit) },
            delta = deltaFor(assetId),
            window = windowFor(assetId, limit),
        )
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
     *  - tgju-backed assets (usd/gold18/coin/eur/gbp/ayar): the REAL
     *    tick tape as a true rolling 24h (v7.14): tgju only serves today's
     *    ticks, so every fresh tape is merged into a 36h on-disk tick
     *    journal and the 1D series is the journal filtered to [now-24h,
     *    now] — never the calendar day. Cold start falls back to the v7.6
     *    today-only assembly until a day of ticks accumulates. USD only
     *    (v7.9): when tgju's tape is dead AND the daily anchor is stale,
     *    the honest 2-point 24h series from arzdigital
     *    (implied 24h-ago price from the true IRT 24h % → now) — the same
     *    source as the live USD price — so the 1D chart opens instead of
     *    showing nothing.
     * Cache-first (v7.6): memory (5-min TTL) → per-asset disk (15-min
     * TTL) → network. The worker's portfolio-cache pass and the chart
     * share the same entries, so a chart open never duplicates a fetch
     * the refresh path already made. Every returned point is kept —
     * nothing is downsampled. Never throws; total failure = empty list.
     */
    override suspend fun getIntraday24h(assetId: String): List<Pair<Long, Double>> {
        val id = assetId.lowercase()
        // v7.12: ayar cache key versioned to drop the poisoned 51,422 tgju intraday
        val key = if (id == "ayar") "intraday:ayar_v2" else "intraday:$id"
        val now = System.currentTimeMillis()
        intradayMem[key]?.let { (ts, series) ->
            if (series.isNotEmpty() && now - ts < INTRADAY_TTL_MS) return series
        }
        // Disk first: a recent worker/app refresh already wrote the
        // series — the chart paints instantly with zero extra network.
        val (diskTs, diskSeries) = try {
            disk?.getWithTs(key, 0) ?: (0L to emptyList())
        } catch (_: Exception) {
            0L to emptyList()
        }
        if (diskSeries.isNotEmpty() && now - diskTs < INTRADAY_DISK_TTL_MS) {
            intradayMem[key] = diskTs to diskSeries
            return diskSeries
        }
        val fresh = when {
            id == "btc" || id == "eth" -> cryptoIntraday(id)
            YahooApi.symbolFor[id] != null -> yahooIntraday(id)
            // USD: arzdigital chart first (real 24h intraday, 24/7), tgju as fallback.
            id == "usd" -> usdArzdigitalIntraday(now).ifEmpty { tgjuIntraday1d(id, now) }
            id in TGJU_INTRADAY_IDS -> tgjuIntraday1d(id, now)
            id == "kahroba" -> kahrobaIntraday()
            id == "ayar" -> kahrobaIntraday(TalagramApi.TICKER_AYAR)
            else -> emptyList()
        }
        if (fresh.isNotEmpty()) {
            intradayMem[key] = now to fresh
            try {
                disk?.put(key, 0, fresh)
            } catch (_: Exception) {
            }
        }
        return fresh
    }

    /** Mem cache for getIntraday24h: (assetId → writeTs to series), 5-min TTL. */
    private val intradayMem = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Pair<Long, Double>>>>()
    private val INTRADAY_TTL_MS = 5 * 60_000L
    /** Disk TTL for per-asset intraday series (cache-first chart opens). */
    private val INTRADAY_DISK_TTL_MS = 15 * 60_000L

    /** Asset ids with a real tgju today-tick tape for 1D. */
    private val TGJU_INTRADAY_IDS = setOf("usd", "gold18", "coin", "eur", "gbp", "ayar")

    private suspend fun cryptoIntraday(id: String): List<Pair<Long, Double>> {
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

    private suspend fun yahooIntraday(id: String): List<Pair<Long, Double>> {
        val symbol = YahooApi.symbolFor[id] ?: return emptyList()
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

    /**
     * Real 1D for a tgju-backed asset (v7.6): last daily close (from the
     * local daily cache — no network) anchors the tick tape's scale, every
     * real today tick is kept verbatim, and the live quote anchors the
     * right edge. [now] is a parameter so tests can fix the clock.
     */
    private suspend fun tgjuIntraday1d(id: String, now: Long): List<Pair<Long, Double>> {
        val slug = when (id) {
            "usd" -> TgjuHistoryApi.SLUG_USD
            "gold18" -> TgjuHistoryApi.SLUG_GOLD18
            "coin" -> TgjuHistoryApi.SLUG_COIN
            "eur" -> TgjuHistoryApi.SLUG_EUR
            "gbp" -> TgjuHistoryApi.SLUG_GBP
            "ayar" -> TgjuHistoryApi.SLUG_AYAR
            else -> return emptyList()
        }
        val api = tgju ?: return emptyList()
        // Last daily close from the LOCAL caches only (never a network read
        // here — the daily refresh path owns the network). Freshness-guarded
        // inside lastCloseLocal: a stale anchor is worse than none.
        val lastClose = lastCloseLocal(id)?.second
        val raw = try {
            api.todayTicks(slug = slug).string()
        } catch (_: Exception) {
            return emptyList()
        }
        val ticks = TgjuTodayTicks.parse(raw, nowMs = now, anchorToman = lastClose)
        val live = try {
            livePrice(id)
        } catch (_: Exception) {
            null
        }
        // USD: live price comes from arzdigital (24/7, same source as the
        // displayed price). Record it as a tick so the journal accumulates
        // real data points even when tgju's tape is empty (market closed).
        // The app refreshes ~every 30min, giving a true intraday series
        // independent of tgju.
        val effectiveTicks = if (id == "usd" && live != null && live.isFinite() && live > 0.0) {
            ticks + (now to live)
        } else {
            ticks
        }
        // v7.14: tgju's tape is today-only (the `date` query param returns []
        // for past days — verified 2026-10-07), so a true rolling 24h needs
        // the app to remember yesterday's ticks. The 36h tick journal merges
        // every fresh tape into the on-disk journal (dedup by ts, pruned to
        // 36h) and the 1D series is the journal filtered to the rolling
        // [now-24h, now] window — never the calendar day. The true-24h %
        // overlay reads this series' first point, so it becomes a real
        // rolling 24h % too. Cold start (empty journal, e.g. fresh install)
        // falls back to the previous today-only assembly until a day of
        // ticks has accumulated via the refresh/worker passes.
        val journal = mergeTickJournal(id, effectiveTicks, now)
        val windowStart = now - 86_400_000L
        val window = journal.filter { (ts, _) -> ts >= windowStart }
        if (window.size >= 2) {
            val out = ArrayList<Pair<Long, Double>>(window.size + 2)
            // Honest left edge: hold the last observed price before the
            // window flat back to exactly 24h ago (a real price, no invented
            // movement) so the chart always spans the full window.
            if (window.first().first > windowStart) {
                val held = journal.lastOrNull { (ts, _) -> ts < windowStart }?.second
                    ?: window.first().second
                if (held.isFinite() && held > 0.0) out.add(windowStart to held)
            }
            out.addAll(window)
            val liveV = live?.takeIf { it.isFinite() && it > 0.0 }
            if (liveV != null) {
                out.add(maxOf(now, window.last().first + 1) to liveV)
            }
            return out.sortedBy { it.first }
        }
        // No ticks and no fresh anchor = no real intraday data. USD gets one
        // honest fallback — arzdigital's true 24h endpoints (the same source
        // as the live USD price); everything else returns empty (honest)
        // instead of a single live point that fabricates a series.
        if (effectiveTicks.isEmpty() && lastClose == null) {
            if (id == "usd") return usdArzdigitalIntraday(now)
            return emptyList()
        }
        return TgjuTodayTicks.assemble1d(lastClose, effectiveTicks, live, now)
    }

    /**
     * v7.14 rolling-24h tick journal. tgju's today-table-data serves today's
     * ticks only (the `date` param yields [] for past days — verified
     * 2026-10-07), so yesterday's ticks must come from the device. Every
     * fresh tape is merged into the per-asset on-disk journal (dedup by
     * timestamp, fresh wins), pruned to the last 36h, and the merged journal
     * is returned sorted ascending. The journal key is separate from the
     * display-series cache (and versioned for ayar, like v7.12) so no legacy
     * entry can poison it. Never throws.
     */
    private fun mergeTickJournal(
        id: String,
        ticks: List<Pair<Long, Double>>,
        now: Long,
    ): List<Pair<Long, Double>> {
        // v7.12: ayar journal key versioned, mirroring intraday:ayar_v2.
        val key = if (id == "ayar") "intraday:ticks:ayar_v2" else "intraday:ticks:$id"
        val cutoff = now - 36L * 3_600_000L
        val futureGrace = now + 300_000L
        val byTs = LinkedHashMap<Long, Double>()
        var pruned = false
        try {
            disk?.getWithTs(key, 0)?.second?.forEach { (ts, v) ->
                if (ts >= cutoff && ts <= futureGrace && v.isFinite() && v > 0.0) {
                    byTs[ts] = v
                } else {
                    pruned = true
                }
            }
        } catch (_: Exception) {
        }
        var changed = false
        for ((ts, v) in ticks) {
            if (ts < cutoff || ts > futureGrace || !v.isFinite() || v <= 0.0) continue
            if (byTs[ts] != v) {
                byTs[ts] = v
                changed = true
            }
        }
        val merged = byTs.entries.map { it.key to it.value }.sortedBy { it.first }
        if ((changed || pruned) && merged.isNotEmpty()) {
            try {
                disk?.put(key, 0, merged)
            } catch (_: Exception) {
            }
        }
        return merged
    }

    /**
     * Honest 2-point USD 1D from Arzdigital (v7.9): tgju's today-tick tape is
     * dead (2026-10-06), so the 1D chart would open to nothing. The fallback
     * is the true 24h endpoints from the same source that feeds the live USD
     * price — implied 24h-ago price (from the true IRT 24h %) → now. Same
     * convention as kahroba's 2-point talagram series: real endpoints, no
     * fabricated wiggles. Never throws; total failure = empty list.
     */
    private suspend fun usdArzdigitalIntraday(now: Long): List<Pair<Long, Double>> {
        // v7.27: real 24h USDT/IRT intraday from arzdigital's chart API
        // (reverse-engineered 2026-10-10). 30m intervals → 48 points.
        val chartApi = arzChart
        if (chartApi != null) {
            try {
                val fromSec = (now - 86_400_000L) / 1000L
                val toSec = now / 1000L
                val raw = chartApi.chart(
                    id = ArzdigitalChartApi.USDT_ID,
                    fromSec = fromSec,
                    toSec = toSec,
                    interval = "30m",
                ).string()
                val points = ArzdigitalChartApi.parseChart(raw)
                if (points.size >= 2) return points
            } catch (_: Exception) {
                // Fall through to the 2-point anchor fallback.
            }
        }
        // Fallback: honest 2-point series from the live price + 24h %.
        val api = arz ?: return emptyList()
        return try {
            val (price, pct) = ArzdigitalApi.parseUsdt(api.fiatsData().string())
                ?: return emptyList()
            val anchor = ArzdigitalApi.anchor24hAgo(price, pct) ?: return emptyList()
            val live = try {
                livePrice("usd")?.takeIf { it.isFinite() && it > 0.0 }
            } catch (_: Exception) {
                null
            } ?: price
            listOf((now - 86_400_000L) to anchor, now to live)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Kahroba has no intraday source (TSETMC is Iran-only with no tick API
     * wired here; talagram is daily-only). Honest 2-point 24h series from
     * talagram's daily bars: previous close → last close, in toman. The
     * 24h % derived from it is last-vs-prev — the same fair proxy the
     * fetcher already uses. Freshness-guarded (3 days, covers weekends);
     * never throws.
     */
    private suspend fun kahrobaIntraday(ticker: String = TalagramApi.TICKER_KAHROBA): List<Pair<Long, Double>> {
        val api = talagram ?: return emptyList()
        return try {
            val nowSec = System.currentTimeMillis() / 1000L
            val raw = api.bars(
                ticker = ticker,
                from = nowSec - 10L * 86_400L,
                to = nowSec,
                countBack = 5,
            ).string()
            val closes = TalagramBars.parseCloses(raw).filter { it.second > 0 }
            if (closes.size < 2) return emptyList()
            val last = closes.last()
            if (last.first < System.currentTimeMillis() - 3L * 86_400_000L) return emptyList()
            val prev = closes[closes.size - 2]
            listOf(
                prev.first to prev.second / TgjuHistory.RIALS_PER_TOMAN,
                last.first to last.second / TgjuHistory.RIALS_PER_TOMAN,
            )
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Last daily close from the LOCAL caches only (never network), with its
     * timestamp. Returns null when the cached tip is older than 36h — a
     * stale "last close" is worse than none: it fabricates a wrong 24h-ago
     * reference (2026-10-06: USD anchor was 7 days old → +5.91% instead of
     * the true +0.15%, and a flat 1D chart).
     */
    private fun lastCloseLocal(id: String): Pair<Long, Double>? {
        var best: List<Pair<Long, Double>> = emptyList()
        for (limit in intArrayOf(MAX_DAYS, 90, 30)) {
            val s = localOnly(id, limit)
            if (s.size > best.size) best = s
        }
        val (ts, v) = best.lastOrNull()?.takeIf { it.second.isFinite() && it.second > 0.0 }
            ?: return null
        if (System.currentTimeMillis() - ts > 36L * 3_600_000L) return null
        return ts to v
    }

    private suspend fun getDailyImpl(assetId: String, limit: Int): List<Pair<Long, Double>> =
        cached(assetId, limit) { getDailyImplFresh(assetId, limit) }

    /** Raw network dispatch without any caching — shared by [cached], [refreshDaily] and [refreshDailyMax]. */
    private suspend fun getDailyImplFresh(assetId: String, limit: Int): List<Pair<Long, Double>> =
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
        // Talagram is now the primary (tgju gave 7-month-stale price with fresh
        // timestamp on 2026-10-05). Same pattern as kahrobaDaily.
        val full = cached("ayar_talagram_v2", MAX_DAYS) {
            val api = talagram ?: return@cached emptyList()
            val nowSec = System.currentTimeMillis() / 1000L
            val raw = try {
                api.bars(
                    ticker = TalagramApi.TICKER_AYAR,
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
        if (full.isNotEmpty()) return TgjuHistory.recent(full, days)
        // Fallback: tgju (may be stale) then TSETMC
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
            // Shared app networking stack (v7.6): one dispatcher + connection
            // pool for every source, so TLS/keep-alive is reused instead of
            // re-negotiated per module. Custom timeouts are honored by
            // deriving from the shared client (same pool + dispatcher).
            val client = com.pouya.portfolio.core.network.AppHttp.client.newBuilder()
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
                arz = ArzdigitalApi.make(client),
                arzChart = ArzdigitalChartApi.make(client),
                disk = ctx?.let { HistoryDiskCache(it) },
                // Live-price anchor for real 1D charts (v7.6): the last
                // snapshot's price in the asset's native unit, read from the
                // widget cache RealMarketFetcher already maintains — no new
                // networking, no new storage.
                livePrice = { assetId ->
                    ctx?.let { c ->
                        try {
                            val cache = c.getSharedPreferences(
                                "asset_widget_cache",
                                android.content.Context.MODE_PRIVATE,
                            )
                            val irtNative = assetId.lowercase() in IRT_NATIVE_IDS_1D
                            val key = (if (irtNative) "price_irt_" else "price_usd_") + assetId.lowercase()
                            cache.getString(key, null)?.toDoubleOrNull()
                                ?.takeIf { it.isFinite() && it > 0.0 }
                        } catch (_: Exception) {
                            null
                        }
                    }
                },
            )
        }

        /** Assets whose live quote (and 1D series) is toman-native. */
        private val IRT_NATIVE_IDS_1D = setOf(
            "usd", "eur", "gbp", "gold18", "coin", "ayar", "kahroba",
        )
    }
}


/**
 * Tiny JSON disk cache of daily series, keyed by "assetId:limit".
 * Purpose: tgju rate-limits bursts; when a refresh fails the chart must
 * still show the last good data instead of "No history yet".
 */
/**
 * File-per-key JSON disk cache of daily series (v7.6 perf batch).
 *
 * The old implementation kept every series as one big string inside
 * SharedPreferences ("history_cache"): EACH put rewrote the whole prefs XML,
 * which grew to megabytes and stalled the UI thread on apply(). Now every
 * key gets its own file under filesDir/history_cache/, written atomically
 * (temp file + rename) so a crash can never leave a half-written series.
 *
 * Format per file is unchanged: {"ts":<writeMs>,"series":[[t,v],...]}.
 * Legacy SharedPreferences entries are migrated once (lazily, on first
 * access): each entry is written to its file and then deleted from the
 * prefs. Key semantics ("v2:<asset>:<limit>") and the get/getWithTs/put
 * behavior are preserved, including tolerance for legacy bare-array
 * entries.
 */
class HistoryDiskCache(private val ctx: android.content.Context) {
    private val dir = java.io.File(ctx.filesDir, "history_cache").apply { mkdirs() }
    private val migrated = java.util.concurrent.atomic.AtomicBoolean(false)

    fun get(assetId: String, limit: Int): List<Pair<Long, Double>> =
        getWithTs(assetId, limit).second

    /**
     * The cached series plus its write timestamp (epoch ms). Legacy v2
     * entries were written as a bare array with no timestamp — they report
     * 0 and are treated as stale-but-usable, never discarded.
     */
    fun getWithTs(assetId: String, limit: Int): Pair<Long, List<Pair<Long, Double>>> {
        migrateOnce()
        return try {
            val f = fileFor(assetId, limit)
            if (!f.exists()) return 0L to emptyList()
            val raw = f.readText()
            if (raw.startsWith("{")) {
                // Current format: {"ts":<writeMs>,"series":[[t,v],...]}
                val obj = org.json.JSONObject(raw)
                obj.optLong("ts", 0L) to readSeries(obj.getJSONArray("series"))
            } else {
                // Legacy v2 bare array — no timestamp; still usable.
                0L to readSeries(org.json.JSONArray(raw))
            }
        } catch (_: Exception) {
            0L to emptyList()
        }
    }

    private fun readSeries(arr: org.json.JSONArray): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONArray(i)
            val t = o.getLong(0)
            val v = o.getDouble(1)
            if (v > 0.0 && t > 0) out.add(t to v)
        }
        return out
    }

    fun put(assetId: String, limit: Int, series: List<Pair<Long, Double>>) {
        if (series.isEmpty()) return
        migrateOnce()
        try {
            val arr = org.json.JSONArray()
            series.forEach { (t, v) -> arr.put(org.json.JSONArray().put(t).put(v)) }
            val obj = org.json.JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("series", arr)
            // Atomic write: temp file + rename, so readers never see a
            // half-written series.
            val target = fileFor(assetId, limit)
            val tmp = java.io.File(dir, target.name + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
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

    /** One file per key; the key alphabet is restricted so this is safe. */
    private fun fileFor(assetId: String, limit: Int): java.io.File {
        val safe = key(assetId, limit).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return java.io.File(dir, "$safe.json")
    }

    /**
     * One-time migration from the legacy SharedPreferences store: every
     * entry is copied to its file and then removed from the prefs, so the
     * old XML shrinks back to nothing. Runs lazily on first cache access
     * (not in the constructor) to keep app start fast.
     */
    private fun migrateOnce() {
        if (!migrated.compareAndSet(false, true)) return
        try {
            val prefs = ctx.getSharedPreferences("history_cache", android.content.Context.MODE_PRIVATE)
            val all = prefs.all
            if (all.isEmpty()) return
            val editor = prefs.edit()
            var moved = 0
            for ((k, v) in all) {
                val raw = v as? String ?: continue
                if (raw.isBlank()) continue
                try {
                    // Same sanitization as fileFor(): the stored "v2:.." key
                    // maps to exactly the file put()/get() would use.
                    val safe = k.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                    val target = java.io.File(dir, "$safe.json")
                    if (!target.exists()) {
                        val tmp = java.io.File(dir, target.name + ".tmp")
                        tmp.writeText(raw)
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                    editor.remove(k)
                    moved++
                } catch (_: Exception) {
                }
            }
            editor.apply()
            android.util.Log.d("HistoryDiskCache", "migrated $moved legacy entries to files")
        } catch (_: Exception) {
        }
    }
}
