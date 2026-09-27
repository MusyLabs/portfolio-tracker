package com.pouya.portfolio.core.util

object PercentCalc {

    fun pnlValue(current: Double, buy: Double?): Double? {
        if (buy == null) return null
        return current - buy
    }

    fun pnlPercent(current: Double, buy: Double?): Double? {
        if (buy == null || buy == 0.0) return null
        return (current - buy) / buy * 100.0
    }
}
