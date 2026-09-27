package com.pouya.portfolio.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceFormatterTest {

    @Test
    fun `irt never shows decimals`() {
        assertEquals("IRT86,108,693", PriceFormatter.format(86_108_693.35, "IRT", persian = false))
        assertEquals("IRT86,108,694", PriceFormatter.format(86_108_693.51, "IRT", persian = false))
        assertEquals("IRT66,020", PriceFormatter.format(66_020.0, "IRT", persian = false))
    }

    @Test
    fun `eur usd keep two decimals`() {
        assertEquals("$1,234.56", PriceFormatter.format(1234.56, "USD", persian = false))
        assertEquals("€0.99", PriceFormatter.format(0.99, "EUR", persian = false))
    }

    @Test
    fun `persian appends toman unit`() {
        val s = PriceFormatter.format(1234.0, "IRT", persian = true)
        // fa-IR renders 1,234 with Persian digits — assert the unit + no decimals.
        assertTrue(s.contains("تومان"))
        assertTrue(!s.contains("."))
    }
}
