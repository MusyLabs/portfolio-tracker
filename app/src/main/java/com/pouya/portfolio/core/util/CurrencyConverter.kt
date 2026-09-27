package com.pouya.portfolio.core.util

object CurrencyConverter {

    fun toUsd(amount: Double, from: String, usdToIrt: Double, eurToUsd: Double): Double {
        return when (from.uppercase()) {
            "USD" -> amount
            "EUR" -> amount * eurToUsd
            "IRT" -> if (usdToIrt == 0.0) 0.0 else amount / usdToIrt
            else -> amount
        }
    }

    fun convert(
        amount: Double,
        from: String,
        to: String,
        usdToIrt: Double,
        eurToUsd: Double,
    ): Double {
        if (from.equals(to, ignoreCase = true)) return amount
        val usd = toUsd(amount, from, usdToIrt, eurToUsd)
        return when (to.uppercase()) {
            "USD" -> usd
            "EUR" -> if (eurToUsd == 0.0) 0.0 else usd / eurToUsd
            "IRT" -> usd * usdToIrt
            else -> usd
        }
    }
}
