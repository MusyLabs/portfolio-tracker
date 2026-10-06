package com.pouya.portfolio.data

import android.content.Context
import com.pouya.portfolio.core.prefs.SettingsStore
import com.pouya.portfolio.core.ui.Assets
import com.pouya.portfolio.core.ui.MarketRegistry
import com.pouya.portfolio.core.ui.TxType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Background warm-up of the history cache.
 *
 * Two passes, strictly ordered:
 *  1. 1M (30d) for every market asset — feeds the daily-archive 24h %
 *     overlay and the first chart paint.
 *  2. LOW-PRIORITY: 1W (7d) + 1Y (365d) for PORTFOLIO-HELD assets only —
 *     so switching chart ranges later renders instantly from cache.
 *     (1D ticks are already refreshed on the worker/app refresh path.)
 *
 * Why the ordering: pass 2 starts only after pass 1 completes, so the 1M
 * paint and live prices are never delayed by the extra ranges. Pass 2 is
 * further throttled to [RANGE_LANES] concurrent refreshes (vs [LANES] for
 * the 1M pass) and warms ranges sequentially (1W, then 1Y).
 *
 * Constraints (Pouya's battery rule):
 * - Gap-fill only: an asset with ANY cached copy (however stale) for a
 *   range is skipped. Every fetch goes through the existing cache-first
 *   + delta machinery ([HistoryProvider.refreshDaily]), so each range
 *   caches after its first fetch and later runs are cheap delta syncs.
 * - Held assets only for pass 2 (bounded by the portfolio, not the whole
 *   market list).
 * - No new timers, workers, or polling loops — callers are app start and
 *   successful refresh completions (fire-and-forget, chained after 1M is
 *   warm).
 * - Never throws.
 */
object HistoryPrefetch {

    private const val PREFETCH_DAYS = 30
    private const val LANES = 4

    /** Extra ranges warmed for held assets (1W, 1Y). 1M is the main pass. */
    private val HOLDINGS_RANGES = intArrayOf(7, 365)

    /** Pass-2 concurrency cap: strictly lower priority than the 1M pass. */
    private const val RANGE_LANES = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Fire-and-forget: safe to call from app start and refresh
     * completions. Warms 1M first, then (only once 1M is warm) the
     * low-priority 1W/1Y pass for held assets.
     */
    fun launch(appContext: Context) {
        scope.launch {
            run()
            runHoldingsRanges(appContext)
        }
    }

    /**
     * Fire-and-forget low-priority 1W/1Y warm-up for held assets — call
     * only when the 1M pass already ran (e.g. after a manual refresh,
     * which runs it itself).
     */
    fun launchHoldingsRanges(appContext: Context) {
        scope.launch { runHoldingsRanges(appContext) }
    }

    /** Suspends until the 1M warm-up pass finishes. See the class doc. */
    suspend fun run() {
        val hist = MarketRegistry.history ?: return
        val lanes = Dispatchers.IO.limitedParallelism(LANES)
        coroutineScope {
            Assets.all.map { asset ->
                async(lanes) {
                    try {
                        val cached = hist.getDailyCached(asset.id, PREFETCH_DAYS)
                        // Refresh when empty OR stale: a non-empty cache is
                        // never revalidated otherwise, so the "last close"
                        // anchor goes stale and the 24h % is computed against
                        // a days-old reference (2026-10-06: USD +5.91%).
                        // refreshDaily is delta-synced, so a fresh cache
                        // costs one cheap tip check, not a full re-download.
                        val tipTs = cached.lastOrNull()?.first ?: 0L
                        if (cached.isEmpty() || System.currentTimeMillis() - tipTs > 20L * 3_600_000L) {
                            hist.refreshDaily(asset.id, PREFETCH_DAYS)
                        }
                    } catch (_: Exception) {
                        // best effort — a failed warm-up just means the next
                        // chart open shows a skeleton instead of paint
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Low-priority pass: 1W + 1Y for portfolio-held assets only
     * (net amount != 0), gap-fill per range, ranges warmed sequentially
     * with [RANGE_LANES] concurrency. Each fetch reuses the cache-first +
     * delta machinery, so a range caches after its first fetch. Never
     * throws.
     */
    suspend fun runHoldingsRanges(appContext: Context) {
        val hist = MarketRegistry.history ?: return
        val ids = try {
            SettingsStore.get(appContext).txs.first()
                .groupingBy { it.assetId }
                .fold(0.0) { acc, t ->
                    acc + if (t.type == TxType.BUY) t.amount else -t.amount
                }
                .filterValues { it != 0.0 }
                .keys
                .toList()
        } catch (_: Exception) {
            return
        }
        if (ids.isEmpty()) return
        val lanes = Dispatchers.IO.limitedParallelism(RANGE_LANES)
        coroutineScope {
            for (days in HOLDINGS_RANGES) {
                ids.map { id ->
                    async(lanes) {
                        try {
                            val cached = hist.getDailyCached(id, days)
                            val tipTs = cached.lastOrNull()?.first ?: 0L
                            if (cached.isEmpty() || System.currentTimeMillis() - tipTs > 20L * 3_600_000L) {
                                hist.refreshDaily(id, days)
                            }
                        } catch (_: Exception) {
                            // best effort — the range stays lazy for this asset
                        }
                    }
                }.awaitAll()
            }
        }
    }
}
