package com.pouya.portfolio.feature.portfolio

/**
 * Compatibility shims — the portfolio series math moved to
 * [com.pouya.portfolio.data.PortfolioHistoryUnits] /
 * [com.pouya.portfolio.data.buildPortfolioSeries] (v7.6) so the background
 * worker and the balance widget share EXACTLY the same conversion logic as
 * the on-screen chart. These delegate 1:1; behavior is unchanged.
 */
typealias HistoryUnits = com.pouya.portfolio.data.PortfolioHistoryUnits

internal fun buildSeries(
    perAsset: List<Pair<String, Pair<Double, List<Pair<Long, Double>>>>>,
    base: String,
    usdTomanHistory: List<Pair<Long, Double>>,
    eurIrtHistory: List<Pair<Long, Double>>,
    todayUsdToIrt: Double,
    todayEurToIrt: Double,
): List<Pair<Long, Double>> = com.pouya.portfolio.data.buildPortfolioSeries(
    perAsset, base, usdTomanHistory, eurIrtHistory, todayUsdToIrt, todayEurToIrt,
)
