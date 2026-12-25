package com.pouya.portfolio.data

import android.content.Context
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.core.ui.Quote
import com.pouya.portfolio.core.ui.Snapshot
import com.pouya.portfolio.data.remote.ArzdigitalApi
import com.pouya.portfolio.data.remote.BinanceApi
import com.pouya.portfolio.data.remote.BrsApi
import com.pouya.portfolio.data.remote.BrsPrices
import com.pouya.portfolio.data.remote.CoinGeckoApi
import com.pouya.portfolio.data.remote.CoinPaprikaApi
import com.pouya.portfolio.data.remote.KrakenApi
import com.pouya.portfolio.data.remote.TseApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import com.pouya.portfolio.data.remote.TgjuBulkApi
import com.pouya.portfolio.data.remote.TgjuHistory
import com.pouya.portfolio.data.remote.TgjuHistoryApi
import com.pouya.portfolio.data.remote.TalagramApi
import com.pouya.portfolio.data.remote.TalagramBars
import com.pouya.portfolio.data.remote.YahooApi
import com.pouya.portfolio.data.remote.YahooChart
import com.squareup.moshi.Moshi
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

private data class CoinRef(
    val binance: String,
    val kraken: String?,
    val gecko: String,
    val paprika: String,
)

/**
 * Production market fetcher wired into [MarketRegistry.fetcher] by
 * [com.pouya.portfolio.PortfolioApp].
 *
 * Quote ids always match [Assets.all] (lowercase: btc, eth, usd, gold18, ...).
 * - Gold/USD/EUR/GBP (IRT): BrsApi Gold_Currency FIRST - ONE call per refresh,
 *   key embedded (repo is private), cached + exponential backoff and a hard
 *   client-side budget of 150 requests / 5 min (well under BrsApi's limit).
 *   Authoritative for BOTH price and 24h change: the free tgju bulk "dp"
 *   resets to 0 at midnight while BrsApi still reports the live intraday
 *   change (verified 2026-09-13: bulk dp=0 vs Brs usd -0.89 / gold18 -1.11).
 * - Ayar (TSE gold ETF): cdn.tsetmc.com GetClosingPriceInfo - Iran-only,
 *   best-effort in try/catch, tgju history latest overlays a null pct (the
 *   TSETMC close can carry no change). Bulk is the last free resort and
 *   only overlays null/zero pct (see overlayPct) - never a live price.
 * - Kahroba (TSE gold ETF): same TSETMC path as ayar - Iran-only,
 *   best-effort. Worldwide fallback 1 is tgju newest close
 *   (slug ime_fund_kahroba - profile page confirmed live 2026-09-27),
 *   fallback 2 is talagram.org symbol-archives (ticker=kahroba, daily bars
 *   - verified reachable 2026-09-27 where tgju/tsetmc are DNS-sinkholed):
 *   latest close + change vs the previous close, rial ÷10 → toman.
 * - Oil + US stocks (USD): Yahoo Finance chart via reader proxy.
 *
 * Null return = total failure, callers keep the last cached snapshot (offline
 * badge). Every success also mirrors into SharedPreferences
 * "asset_widget_cache" for the widget.
 */
object RealMarketFetcher {

    /** Embedded BrsApi key - repo is private, do not log. */
    private const val BRS_KEY = "BVkJMjd5CM27ReXjsRGW99v5SJF5vLbc"

    private val COINS: Map<String, CoinRef> = mapOf(
        "btc" to CoinRef("BTCUSDT", "XBTUSD", "bitcoin", "btc-bitcoin"),
        "eth" to CoinRef("ETHUSDT", "ETHUSD", "ethereum", "eth-ethereum"),
    )

    private data class Apis(
        val binance: BinanceApi,
        val kraken: KrakenApi,
        val gecko: CoinGeckoApi,
        val paprika: CoinPaprikaApi,
        val brs: BrsApi,
        val tse: TseApi,
        val yahoo: YahooApi,
        val tgju: TgjuHistoryApi,
        val talagram: TalagramApi,
    )

    @Volatile
    private var cached: Apis? = null

    private fun apis(): Apis = cached ?: synchronized(this) {
        cached ?: run {
            val moshi = Moshi.Builder().build()
            // Shared app networking stack (v7.6 perf batch): one dispatcher
            // + connection pool across live-market and history fetches.
            // Custom timeouts via newBuilder() - still the shared pool.
            val client = com.pouya.portfolio.core.network.AppHttp.client.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            fun <T> make(base: String, cls: Class<T>): T = Retrofit.Builder()
                .baseUrl(base)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(cls)
            Apis(
                make(BinanceApi.BASE_URL, BinanceApi::class.java),
                make(KrakenApi.BASE_URL, KrakenApi::class.java),
                make(CoinGeckoApi.BASE_URL, CoinGeckoApi::class.java),
                make(CoinPaprikaApi.BASE_URL, CoinPaprikaApi::class.java),
                make(BrsApi.BASE_URL, BrsApi::class.java),
                make(TseApi.BASE_URL, TseApi::class.java),
                make(YahooApi.BASE_URL, YahooApi::class.java),
                TgjuHistoryApi.make(client),
                TalagramApi.make(client),
            ).also { cached = it }
        }
    }

    // ---------- BrsApi rate limiting: single call/refresh + cache + backoff ----------

    private const val BRS_MIN_INTERVAL_MS = 1_000L   // one call per refresh cycle max
    private const val BRS_TTL_MS = 5 * 60_000L       // cache payloads for 5 minutes
    private const val BRS_MAX_CALLS_PER_WINDOW = 150 // half of BrsApi's documented cap - headroom against IP ban
    private const val BRS_WINDOW_MS = 5 * 60_000L

    private val brsLock = Any()
    private var brsLastCall = 0L
    private var brsFailureCount = 0
    private var brsNextAttempt = 0L
    private var brsCachedBody: String? = null
    private var brsCachedAt = 0L
    private val brsWindowStamps = ArrayDeque<Long>()

    private fun brsBackoffMs(): Long = when {
        brsFailureCount <= 1 -> 15_000L
        brsFailureCount <= 2 -> 60_000L
        brsFailureCount <= 3 -> 300_000L
        else -> 900_000L
    }

    /**
     * Returns the last Gold_Currency payload (cache-first). A network call is
     * made only when the cache is older than [BRS_TTL_MS] AND the backoff
     * window has passed AND the 300-per-5-min budget has room.
     */
    private suspend fun brsGoldCurrency(a: Apis): String? {
        synchronized(brsLock) {
            val body = brsCachedBody
            if (body != null && System.currentTimeMillis() - brsCachedAt < BRS_TTL_MS) {
                return body
            }
        }
        val nowMs = System.currentTimeMillis()
        synchronized(brsLock) {
            if (nowMs < brsNextAttempt) return brsCachedBody
            if (brsWindowStamps.size >= BRS_MAX_CALLS_PER_WINDOW) {
                val oldest = brsWindowStamps.first()
                if (nowMs - oldest < BRS_WINDOW_MS) return brsCachedBody
                while (brsWindowStamps.isNotEmpty() && nowMs - brsWindowStamps.first() >= BRS_WINDOW_MS) {
                    brsWindowStamps.removeFirst()
                }
            }
            if (nowMs - brsLastCall < BRS_MIN_INTERVAL_MS) return brsCachedBody
            brsLastCall = nowMs
            brsWindowStamps.addLast(nowMs)
        }
        return try {
            val body = a.brs.goldCurrency(BRS_KEY).string()
            synchronized(brsLock) {
                brsCachedBody = body
                brsCachedAt = System.currentTimeMillis()
                brsFailureCount = 0
            }
            body
        } catch (e: Exception) {
            synchronized(brsLock) {
                brsFailureCount++
                brsNextAttempt = System.currentTimeMillis() + brsBackoffMs()
            }
            brsCachedBody // stale is better than nothing
        }
    }

    /**
     * Overlays 24h change percentages from [overlay] onto [cur] WITHOUT
     * touching live prices: a null/zero/non-finite pct is upgraded to the
     * overlay's pct when that one is a real (non-zero, finite) number;
     * anything else - including a live price whose pct is already real -
     * is left alone. Missing ids in [scope] are inserted whole.
     * Returns true when anything changed (used for mirror-break decisions).
     */
    fun overlayPct(
        cur: MutableMap<String, Pair<Double, Double?>>,
        overlay: Map<String, Pair<Double, Double?>>,
        scope: Collection<String>,
    ): Boolean {
        var changed = false
        for (id in scope) {
            val o = overlay[id] ?: continue
            val have = cur[id]
            if (have == null) {
                cur[id] = o
                changed = true
                continue
            }
            val hp = have.second
            val op = o.second
            if ((hp == null || hp == 0.0 || !hp.isFinite()) &&
                op != null && op != 0.0 && op.isFinite()
            ) {
                cur[id] = have.first to op
                changed = true
            }
        }
        return changed
    }

    /**
     * True 24h % (v7.7): redefines every Quote.change24h as
     * (price_now / price_24h_ago − 1) × 100 in the asset's NATIVE currency.
     * price_24h_ago is the first point of the real intraday series
     * ([HistoryApi.getIntraday24h]: Binance 1h klines, Yahoo 5m, tgju
     * today-ticks, talagram 2-point daily for kahroba); price_now is the
     * just-fetched live quote (NOT the series tip, so the % is exact even
     * when the series lags the quote by minutes). This replaces the mixed
     * source pcts (TSETMC intraday, tgju daily "dp", Yahoo session change),
     * which were never true 24h windows. Cache-first series reads -
     * [getIntraday24h]'s own TTLs bound staleness; a warm cache (app-start
     * prefetch) makes this land with zero extra network. Assets without a
     * usable series (fewer than 2 positive points, or unknown id) keep
     * their source pct - better than nothing. Pure except for the history
     * reads; never throws.
     */
    private suspend fun overlayTrue24hPct(
        quotes: MutableList<Quote>,
        usdIrt: Double,
    ) {
        val hist = MarketRegistry.history ?: return
        if (quotes.isEmpty()) return
        val updates = coroutineScope {
            quotes.mapIndexed { index, q ->
                async(Dispatchers.IO) {
                    val series = try {
                        hist.getIntraday24h(q.id)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (series.size < 2) return@async null
                    val irtNative = q.id in IRT_NATIVE_IDS
                    val nowNative = if (irtNative) {
                        if (q.id == "usd") usdIrt.takeIf { it > 0 }
                        else q.irtPrice?.takeIf { it > 0 }
                            ?: q.priceUsd.takeIf { it > 0 && usdIrt > 0 }?.let { it * usdIrt }
                    } else {
                        q.priceUsd.takeIf { it > 0 }
                    } ?: return@async null
                    val first = series.firstOrNull { it.second > 0 }?.second
                        ?: return@async null
                    index to ((nowNative / first - 1) * 100)
                }
            }.awaitAll().filterNotNull()
        }
        for ((index, pct) in updates) {
            val q = quotes[index]
            quotes[index] = q.copy(change24h = pct)
        }
    }

    /**
     * Full market fetch. When [onlyIds] is given, only those assets (plus the
     * USD/EUR FX legs every conversion needs) are fetched - a light refresh
     * for the widget worker. Null (default) = the full existing behavior.
     */
    suspend fun fetch(ctx: Context, onlyIds: Set<String>? = null): Snapshot? {
        val a = try {
            apis()
        } catch (_: Exception) {
            return null
        }

        // Entire body runs on IO: ResponseBody.string() and OkHttp execute()
        // are BLOCKING calls; fetch() is invoked from Main dispatcher (VM).
        return withContext(Dispatchers.IO) {
        var usdIrt = 0.0
        val irt = HashMap<String, Pair<Double, Double?>>() // id → (toman, pct)
        // True when TSETMC answered for the ETFs: their prices are live, so
        // later layers may only overlay the pct, never replace the price.
        var kahrobaLive = false
        var ayarLive = false
        // Scoped refresh (widget worker): only these assets plus the USD/EUR
        // FX legs are wanted. Null = full refresh (existing behavior).
        val want: Set<String>? = onlyIds?.let { it + setOf("usd", "eur") }
        fun wants(id: String): Boolean = want == null || id in want
        // --- Phase 1: independent sources fan out in parallel (bounded to 6
        // lanes - one slow source can't spawn an unbounded burst). BrsApi,
        // TSETMC ayar/kahroba, crypto and Yahoo quotes touch only their own
        // locals; the conditional fallbacks below (ayar/kahroba tgju +
        // talagram, bulk) read the merged map and run after the fan-in, in
        // their original priority order.
        val brsKeys = listOf("usd", "eur", "gbp", "gold18", "coin")
        val lanes = Dispatchers.IO.limitedParallelism(6)
        val (cryptoResults, yahooResults) = coroutineScope {
            val brsD = if (brsKeys.any { wants(it) }) async(lanes) {
                // BrsApi: ONE call gives usd/eur/gbp + gold18 + emami coin
                // with LIVE intraday price + 24h change. Authoritative for
                // both - applied to the map before bulk, whose "dp" resets
                // to 0 at midnight (verified 2026-09-13: bulk dp=0 vs Brs
                // usd -0.89 / gold18 -1.11). Cached 5 min + backoff + budget
                // cap inside brsGoldCurrency, so quota-safe.
                try {
                    brsGoldCurrency(a)?.takeIf { it.isNotEmpty() }
                        ?.let { BrsPrices.parse(it, brsKeys) }
                } catch (_: Exception) {
                    null // free-source fallbacks below cover the gap
                }
            } else null
            // Arzdigital USDT/IRT - Pouya's call: Tether instead of the flaky
            // tgju USD feed (tracks free-market USD/IRT within ~0.1%).
            // Keyless, reachable worldwide. PRIMARY for usd: overwrites the
            // BrsApi value below when it answers; BrsApi stays as fallback.
            val arzUsdD = if (wants("usd")) async(Dispatchers.IO) {
                try {
                    val req = okhttp3.Request.Builder()
                        .url("https://arzdigital.com/wp-content/themes/arz-theme/assets/js/fiatsdata.js")
                        .header("User-Agent", "Mozilla/5.0")
                        .build()
                    okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) null
                        else ArzdigitalApi.parseUsdt(resp.body?.string() ?: "")
                    }
                } catch (_: Exception) {
                    null
                }
            } else null
            // Ayar / Kahroba: TSETMC live close (Iran-only, best effort).
            // TSETMC returns RIALS; the app's IRT unit is TOMAN - divide by
            // 10 exactly like the tgju fallbacks (10x bug fix).
            val tseAyarD = if (wants("ayar")) async(lanes) {
                try {
                    TseApi.parseClosingPrice(a.tse.closingPriceInfo(TseApi.AYAR_INS_CODE).string())
                        ?.let { (it.first / TgjuHistory.RIALS_PER_TOMAN) to it.second }
                } catch (_: Exception) {
                    null // unreachable outside Iran - keep previous cache silently
                }
            } else null
            val tseKahrobaD = if (wants("kahroba")) async(lanes) {
                try {
                    TseApi.parseClosingPrice(a.tse.closingPriceInfo(TseApi.KAHROBA_INS_CODE).string())
                        ?.let { (it.first / TgjuHistory.RIALS_PER_TOMAN) to it.second }
                } catch (_: Exception) {
                    null
                }
            } else null
            val cryptoD = COINS.filter { wants(it.key) }.map { (id, ref) ->
                async(lanes) {
                    try {
                        cryptoUsd(a, ref)?.let { id to it }
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            val yahooD = listOf("brent", "wti", "aapl", "msft", "nvda", "tsla", "amzn")
                .filter { wants(it) }.map { id ->
                async(lanes) {
                    try {
                        yahooQuote(a, id)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            // Fan-in: BrsApi first (authoritative), then TSETMC.
            brsD?.await()?.let { parsed ->
                for ((id, p) in parsed) irt[id] = p
                if (usdIrt <= 0.0) parsed["usd"]?.let { usdIrt = it.first }
            }
            // Arzdigital USDT wins for usd when it answers (Pouya's call) -
            // BrsApi's value above is the fallback.
            arzUsdD?.await()?.let { (price, pct) ->
                irt["usd"] = price to pct
                usdIrt = price
            }
            tseAyarD?.await()?.let { irt["ayar"] = it; ayarLive = true }
            tseKahrobaD?.await()?.let { irt["kahroba"] = it; kahrobaLive = true }
            // awaitAll preserves list order → quote order below is unchanged.
            cryptoD.awaitAll().filterNotNull() to yahooD.awaitAll().filterNotNull()
        }

        // --- Ayar fallback: tgju newest close (rial → toman), works worldwide.
        // Runs when ayar is missing OR its pct is null/zero (TSETMC answers
        // inside Iran with a live price but a null change) - the live TSETMC
        // price is always kept, only the pct is overlaid (see overlayPct).
        if (wants("ayar") && (!irt.containsKey("ayar") || irt["ayar"]?.second?.let { it == 0.0 || !it.isFinite() } != false)) {
            try {
                val last = TgjuHistory.latestRial(
                    a.tgju.latest(slug = TgjuHistoryApi.SLUG_AYAR).string(),
                )
                val rial = last?.first
                if (last != null && rial != null && rial > 0.0) {
                    val toman = rial / TgjuHistory.RIALS_PER_TOMAN
                    if (!irt.containsKey("ayar")) {
                        irt["ayar"] = toman to last.second
                    } else {
                        overlayPct(irt, mapOf("ayar" to (toman to last.second)), listOf("ayar"))
                    }
                }
            } catch (_: Exception) {
                // tgju unreachable too - cache keeps the last value
            }
        }
        // --- Ayar fallback 2: talagram.org daily bars (works worldwide).
        // Same pattern as kahroba: when TSETMC did not answer, talagram's
        // latest bar REPLACES the price. 2026-10-05 root cause: tgju's bulk
        // feed carried a FRESH timestamp (2026-10-05 18:20:53) with a
        // 7-month-STALE price (514,215 rials, the 2026-02-25 close) for
        // ime_fund_ayar - a timestamp-only freshness guard cannot catch a
        // poisoned row, so the bulk wholesale-replace was removed and
        // talagram (verified live: 737,297 rials on 2026-10-05) is the
        // worldwide live-price source for ayar, same as kahroba. When TSETMC
        // did answer (ayarLive) its intraday price is kept untouched.
        if (wants("ayar") && !ayarLive) {
            try {
                val nowSec = System.currentTimeMillis() / 1000L
                val raw = a.talagram.bars(
                    ticker = TalagramApi.TICKER_AYAR,
                    from = nowSec - 30L * 86_400L,
                    to = nowSec,
                    countBack = 10,
                ).string()
                val last = TalagramBars.latestChange(raw)
                // Freshness guard: only replace with a bar from the last 10
                // days (covers weekends + holiday gaps; 2026-12-25 the
                // newest bar was 4.4 days old and the 3-day guard let
                // tgju's poisoned 51,422 row win); an older bar means talagram itself
                // is stale and tgju's daily close above stays.
                val barTs = TalagramBars.parseCloses(raw).lastOrNull()?.first ?: 0L
                val freshEnough = barTs >= System.currentTimeMillis() - 10L * 86_400_000L
                if (last != null && last.first > 0.0 && freshEnough) {
                    val toman = last.first / TgjuHistory.RIALS_PER_TOMAN
                    irt["ayar"] = toman to last.second
                }
            } catch (_: Exception) {
                // talagram unreachable too - tgju daily close above stays
            }
        }
        // --- Kahroba: TSETMC live close ran in the phase-1 fan-out above ---

        // --- Kahroba fallback 1: talagram.org daily bars (works worldwide -
        // verified reachable 2026-09-27 where tgju/tsetmc are sinkholed).
        // talagram is the FRESHER daily source (same feed the 1M chart uses):
        // when TSETMC did not answer, its latest bar REPLACES the price - the
        // old code only overlaid the pct and kept tgju's previous-day close,
        // leaving the header ~5% behind the chart on trading days (2026-10-03:
        // header 24,308 vs market 25,569). When TSETMC did answer (kahrobaLive)
        // its live price is kept and only the pct is overlaid. Runs when
        // kahroba is missing, its pct is null/zero, or the price isn't live.
        // The change is last-close vs previous-close: a fair 24h proxy for a
        // fund that only trades during market hours.
        if (wants("kahroba") && (!irt.containsKey("kahroba") || irt["kahroba"]?.second?.let { it == 0.0 || !it.isFinite() } != false || !kahrobaLive)) {
            try {
                val nowSec = System.currentTimeMillis() / 1000L
                val raw = a.talagram.bars(
                    ticker = TalagramApi.TICKER_KAHROBA,
                    from = nowSec - 30L * 86_400L,
                    to = nowSec,
                    countBack = 10,
                ).string()
                val last = TalagramBars.latestChange(raw)
                // Freshness guard: only replace with a bar from the last 10
                // days (covers weekends + holiday gaps; 2026-12-25 the
                // newest bar was 4.4 days old and the 3-day guard let
                // tgju's poisoned 51,422 row win); an older bar means talagram itself
                // is stale and tgju's daily close below is the better fallback.
                // (Second parse of a 10-bar payload is negligible here.)
                val barTs = TalagramBars.parseCloses(raw).lastOrNull()?.first ?: 0L
                val freshEnough = barTs >= System.currentTimeMillis() - 10L * 86_400_000L
                if (last != null && last.first > 0.0 && freshEnough) {
                    val toman = last.first / TgjuHistory.RIALS_PER_TOMAN
                    if (kahrobaLive) {
                        overlayPct(irt, mapOf("kahroba" to (toman to last.second)), listOf("kahroba"))
                    } else {
                        irt["kahroba"] = toman to last.second
                    }
                }
            } catch (_: Exception) {
                // talagram unreachable too - tgju daily below is the next layer
            }
        }

        // --- Kahroba fallback 2: tgju newest close (rial → toman), works
        // worldwide - same layer ayar has (SLUG_KAHROBA confirmed via the
        // tgju.org/profile/ime_fund_kahroba page, 2026-09-27). LAST resort:
        // only when kahroba is still missing entirely - its daily close lags
        // the market on trading days (see fallback 1 above).
        if (wants("kahroba") && !irt.containsKey("kahroba")) {
            try {
                val last = TgjuHistory.latestRial(
                    a.tgju.latest(slug = TgjuHistoryApi.SLUG_KAHROBA).string(),
                )
                val rial = last?.first
                if (last != null && rial != null && rial > 0.0) {
                    irt["kahroba"] = rial / TgjuHistory.RIALS_PER_TOMAN to last.second
                }
            } catch (_: Exception) {
                // tgju unreachable too - cache keeps the last value
            }
        }
        // --- Bulk snapshot: LAST free resort - ONE call to
        // call{1..4}.tgju.org/ajax.json carries every instrument with no
        // pagination. Fills whatever BrsApi/TSETMC/history missed AND overlays
        // pct where a price is live but its change is null/zero. Its own
        // "dp" resets to 0 at midnight (verified 2026-09-13), so it must
        // never overwrite a real pct - overlayPct keeps the existing value
        // whenever the bulk side is zero. Skipped entirely when every
        // instrument already has a live price + a real change.
        val bulkIds = TgjuBulkApi.slugFor.keys.filter { wants(it) }
        val missing = bulkIds.filter { !irt.containsKey(it) }
        val bulkNeedsPct = bulkIds.any { id ->
            val s = irt[id]?.second
            s == null || s == 0.0 || !s.isFinite()
        }
        if (missing.isNotEmpty() || bulkNeedsPct || usdIrt <= 0.0) {
            // execute() is blocking - keep it off the caller's thread.
            // Shared app client (v7.6); the tgju UA + Referer move onto the
            // request itself so no second client (and second connection pool)
            // is needed for this fallback.
            val client = com.pouya.portfolio.core.network.AppHttp.client
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                for (host in TgjuBulkApi.HOSTS) {
                    try {
                        val body = client.newCall(
                            okhttp3.Request.Builder().url(host + "ajax.json")
                                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) Chrome/126 Mobile Safari/537.36")
                                .header("Referer", "https://www.tgju.org/")
                                .build(),
                        ).execute().body?.string() ?: ""
                        val parsed = TgjuBulkApi.parse(body)
                        var used = false
                        for (id in missing) {
                            val p = parsed[id] ?: continue
                            if (!irt.containsKey(id)) {
                                irt[id] = p
                                used = true
                            }
                        }
                        // Ayar live-price replace REMOVED 2026-10-05: tgju's bulk
                        // /current/ime_fund_ayar row carried a FRESH timestamp
                        // with a 7-month-STALE price (514,215 rials from
                        // 2026-02-25), which the 36h timestamp guard could not
                        // catch - the header showed 51,422 instead of ~73,730.
                        // talagram's daily bars (fallback 2 above) are now the
                        // worldwide live-price source for ayar; the bulk feed
                        // still donates its pct via overlayPct below.
                        if (overlayPct(irt, parsed, bulkIds)) used = true
                        if (usdIrt <= 0.0) {
                            val u = parsed["usd"]?.first ?: 0.0
                            if (u > 0.0) {
                                usdIrt = u
                                used = true
                            }
                        }
                        if (used) break
                    } catch (_: Exception) {
                        // try next mirror
                    }
                }
            }
        }

        // --- Sticky IRT cache: a transient failure burst (BrsApi + tsetmc +
        // tgju) must never erase asset prices - reuse last known values.
        run {
            val prefs = ctx.getSharedPreferences("market_irt_cache", Context.MODE_PRIVATE)
            val ed = prefs.edit()
            irt.forEach { (id, v) -> ed.putFloat(id, v.first.toFloat()) }
            if (usdIrt > 0.0) ed.putFloat("usd_irt", usdIrt.toFloat())
            ed.apply()
            listOf("usd", "eur", "gbp", "gold18", "coin", "ayar", "kahroba").forEach { id ->
                if (!irt.containsKey(id)) {
                    prefs.getFloat(id, 0f).takeIf { it > 0f }?.let { irt[id] = it.toDouble() to 0.0 }
                }
            }
            if (usdIrt <= 0.0) {
                prefs.getFloat("usd_irt", 0f).takeIf { it > 0f }?.let { usdIrt = it.toDouble() }
            }
        }

        val eurToUsd = if (usdIrt > 0 && irt["eur"] != null) {
            irt.getValue("eur").first / usdIrt
        } else 0.0

        // --- Crypto chain per coin (fetched in parallel with phase 1 above)
        val quotes = ArrayList<Quote>()
        for ((id, r) in cryptoResults) {
            quotes.add(Quote(id, r.first, r.second ?: 0.0))
        }

        // --- USD-normalized quotes for IRT-priced assets
        if (usdIrt > 0) {
            // pass through the REAL usd 24h pct from the IRT source if it gave one
            val usdPct = irt["usd"]?.second?.takeIf { it.isFinite() } ?: 0.0
            quotes.add(Quote("usd", 1.0, usdPct))
            for (id in listOf("eur", "gbp", "gold18", "coin", "ayar", "kahroba")) {
                val p = irt[id] ?: continue
                quotes.add(Quote(id, p.first / usdIrt, p.second ?: 0.0))
            }
        }

        // --- Fund safety net: even without a usable USD rate, publish the IRT
        // quotes for the Iran-priced funds (ayar/kahroba) ---
        for (fundId in listOf("ayar", "kahroba")) {
            if (quotes.none { it.id == fundId } && irt[fundId] != null) {
                val p = irt.getValue(fundId)
                quotes.add(Quote(fundId, 0.0, p.second ?: 0.0, irtPrice = p.first))
            }
        }

        // --- Oil + US stocks: Yahoo chart meta (fetched in parallel with
        // phase 1 above - live price + 24h change per asset)
        for (q in yahooResults) {
            quotes.add(q)
        }
        // --- True 24h % (v7.7): redefine every change24h as
        // (now / 24h-ago − 1) in native currency - see overlayTrue24hPct.
        // Runs on the complete quote list (crypto, IRT assets, Yahoo).
        overlayTrue24hPct(quotes, usdIrt)
        if (quotes.isEmpty()) null
        else {
            val snap = Snapshot(quotes, usdIrt, eurToUsd, System.currentTimeMillis())
            // Scoped refresh: update only the fetched assets' cache entries -
            // never wipe the others (a partial snapshot must not erase prices
            // it didn't refresh).
            writeWidgetCache(ctx.applicationContext, snap, removeMissing = want == null)
            snap
        }
        }
    }

    /** One Yahoo call per asset: meta gives regularMarketPrice + previous close. */
    private suspend fun yahooQuote(a: Apis, assetId: String): Quote? {
        val symbol = YahooApi.symbolFor[assetId] ?: return null
        return try {
            val raw = a.yahoo.chart(
                url = YahooApi.proxiedChartUrl(symbol),
                interval = "1d",
                range = "5d",
            ).string()
            val parsed = YahooChart.parse(raw) ?: return null
            val price = parsed.price?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val prev = parsed.previousClose?.takeIf { it.isFinite() && it > 0.0 }
            val change = prev?.let { (price - it) / it * 100.0 } ?: 0.0
            Quote(assetId, price, change)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun cryptoUsd(a: Apis, ref: CoinRef): Pair<Double, Double?>? {
        // 1. Binance (highest limit, first)
        try {
            val t = a.binance.ticker24h(ref.binance)
            val p = t.lastPrice?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            if (p != null) return p to t.priceChangePercent?.toDoubleOrNull()
        } catch (_: Exception) {
        }
        // 2. Kraken (skipped for coins it does not list)
        if (ref.kraken != null) {
            try {
                val r = a.kraken.ticker(ref.kraken).result?.values?.firstOrNull()
                val p = r?.c?.firstOrNull()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                if (p != null) {
                    val open = r.o?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                    return p to (open?.let { (p - it) / it * 100.0 })
                }
            } catch (_: Exception) {
            }
        }
        // 3. CoinGecko (tight rate limit, third)
        try {
            val list = a.gecko.markets(ids = ref.gecko)
            val g = list.firstOrNull { it.id == ref.gecko } ?: list.firstOrNull()
            val p = g?.current_price?.takeIf { it.isFinite() && it > 0.0 }
            if (p != null) return p to g.price_change_percentage_24h
        } catch (_: Exception) {
        }
        // 4. CoinPaprika (last)
        try {
            val q = a.paprika.ticker(ref.paprika).quotes?.USD
            val p = q?.price?.takeIf { it.isFinite() && it > 0.0 }
            if (p != null) return p to q.percent_change_24h
        } catch (_: Exception) {
        }
        return null
    }

    /**
     * Writes the widget price cache from a snapshot. With [removeMissing]
     * (default true, full refresh), assets absent from the snapshot get their
     * stale entries wiped; a scoped refresh passes false so it only updates
     * the assets it actually fetched.
     */
    fun writeWidgetCache(ctx: Context, snap: Snapshot, removeMissing: Boolean = true) {
        try {
            val cache = ctx.getSharedPreferences("asset_widget_cache", Context.MODE_PRIVATE)
            val ed = cache.edit()
            val byId = snap.quotes.associateBy { it.id }
            // 24h % of the FX pairs themselves, in toman terms (both are
            // IRT-native quotes): needed to re-express every asset's 24h %
            // in the widget's selected currency with historical-FX math.
            val usdPctT = byId["usd"]?.change24h?.takeIf { it.isFinite() } ?: 0.0
            val eurPctT = byId["eur"]?.change24h?.takeIf { it.isFinite() } ?: 0.0
            for (asset in Assets.all) {
                val q = byId[asset.id]
                ed.putString("name_" + asset.id, asset.fa)
                if (q != null) {
                    ed.putString("price_usd_" + asset.id, q.priceUsd.toString())
                    ed.putString("pct24_" + asset.id, q.change24h.toString())
                    // Per-currency 24h % (v7.4): the widget must show the %
                    // in ITS selected currency. Converting both endpoints
                    // with today's FX would leave the % unchanged - instead
                    // each currency's % is derived from the native % and the
                    // 24h move of the FX pairs (exact given the inputs).
                    val perCur = perCurrencyPct(
                        pctNative = q.change24h,
                        irtNative = asset.id in IRT_NATIVE_IDS,
                        usdPctToman = usdPctT,
                        eurPctToman = eurPctT,
                    )
                    ed.putString("pct24_${asset.id}_USD", perCur.usd.toString())
                    ed.putString("pct24_${asset.id}_EUR", perCur.eur.toString())
                    ed.putString("pct24_${asset.id}_IRT", perCur.irt.toString())
                    q.irtPrice?.let { ed.putString("price_irt_" + asset.id, it.toString()) }
                } else if (removeMissing) {
                    ed.remove("price_usd_" + asset.id)
                    ed.remove("pct24_" + asset.id)
                    ed.remove("pct24_${asset.id}_USD")
                    ed.remove("pct24_${asset.id}_EUR")
                    ed.remove("pct24_${asset.id}_IRT")
                    // stale IRT must go too, or the widget keeps showing an
                    // old toman price for an asset that has no fresh quote
                    ed.remove("price_irt_" + asset.id)
                }
            }
            ed.putString("usd_to_irt", snap.usdToIrt.toString())
            ed.putString("eur_to_usd", snap.eurToUsd.toString())
            ed.apply()
        } catch (_: Exception) {
        }
    }

    internal data class CurPct(val usd: Double, val eur: Double, val irt: Double) {
        /** The % in the user's selected base currency. */
        fun forBase(base: String): Double = when (base.uppercase()) {
            "USD" -> usd
            "EUR" -> eur
            else -> irt
        }
    }

    /**
     * Assets whose [Quote.change24h] is quoted in TOMAN (the IRT-native
     * group: brs/tgju/tsetmc/talagram sources). Everything else is
     * USD-native (Binance/Yahoo).
     */
    internal val IRT_NATIVE_IDS = setOf(
        "usd", "eur", "gbp", "gold18", "coin", "ayar", "kahroba",
    )

    /**
     * 24h % in each display currency from the asset's native-unit 24h %
     * plus the 24h moves of USD/IRT and EUR/IRT (toman terms).
     *
     * Derivation: pct_X = Vnow_X / Vthen_X − 1 with V_X = P_native ×
     * R(native→X). For an IRT-native asset, V_USD = P_t/rate(usd→irt)
     * so pct_USD = (1+pct_n)/(1+usdPctT) − 1; V_EUR = P_t/(rate_u2i ×
     * rate_e2u) and rate_e2u = eur_t/usd_t, giving pct_EUR =
     * (1+pct_n)/(1+eurPctT) − 1. USD-native is symmetric. Exact given
     * the (already approximate, per-source) 24h windows.
     */
    internal fun perCurrencyPct(
        pctNative: Double,
        irtNative: Boolean,
        usdPctToman: Double,
        eurPctToman: Double,
    ): CurPct {
        val n = if (pctNative.isFinite()) pctNative else 0.0
        val u = 1.0 + usdPctToman / 100.0
        val e = 1.0 + eurPctToman / 100.0
        fun ratio(r: Double): Double = (r - 1.0) * 100.0
        return if (irtNative) {
            CurPct(
                usd = ratio((1.0 + n / 100.0) / u),
                eur = ratio((1.0 + n / 100.0) / e),
                irt = n,
            )
        } else {
            CurPct(
                usd = n,
                eur = ratio((1.0 + n / 100.0) * e / u),
                irt = ratio((1.0 + n / 100.0) * u),
            )
        }
    }

}
