package com.pouya.portfolio.data.model

/**
 * Unified market quote. Either [priceIrt] or [priceUsd] may be null when the
 * source does not provide that currency; both null means offline with no cache.
 */
data class MarketQuote(
    val assetId: String,
    val priceIrt: Double?,
    val priceUsd: Double?,
    val change24h: Double?,
    val updatedAt: Long = System.currentTimeMillis(),
    /** True when served from a bundled file / memory cache instead of network. */
    val isCached: Boolean = false,
)
