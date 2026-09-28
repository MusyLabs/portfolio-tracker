package com.pouya.portfolio.core.util

import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

object PriceFormatter {

    /**
     * Formats [amount] in [currency].
     *
     * IRT (toman) never shows decimals — a fractional toman is worthless and
     * just bloats the tile (user rule 2026-09-11). EUR/USD keep 2 decimals.
     */
    fun format(amount: Double, currency: String, persian: Boolean): String {
        val locale = if (persian) Locale("fa", "IR") else Locale.US
        val isIrt = currency.uppercase() == "IRT"
        val nf = NumberFormat.getNumberInstance(locale).apply {
            if (isIrt) {
                maximumFractionDigits = 0
                roundingMode = RoundingMode.HALF_UP
            } else {
                maximumFractionDigits = 2
                minimumFractionDigits = 0
            }
        }
        val number = nf.format(amount)
        val unit = when (currency.uppercase()) {
            "IRT" -> if (persian) "تومان" else "IRT"
            "EUR" -> if (persian) "یورو" else "€"
            "USD" -> if (persian) "دلار" else "$"
            else -> currency
        }
        return if (persian) "$number $unit" else "$unit$number"
    }

    /**
     * Raw number only — no currency symbol, no unit suffix, no Persian
     * digits or separators (user rule 2026-09-29: widgets show just the
     * number; the currency lives in the widget's corner label). IRT never
     * shows decimals; EUR/USD keep up to 2.
     */
    fun formatBare(amount: Double, currency: String): String {
        val isIrt = currency.uppercase() == "IRT"
        val nf = NumberFormat.getNumberInstance(Locale.US).apply {
            if (isIrt) {
                maximumFractionDigits = 0
                roundingMode = RoundingMode.HALF_UP
            } else {
                maximumFractionDigits = 2
                minimumFractionDigits = 0
            }
        }
        return nf.format(amount)
    }
}
