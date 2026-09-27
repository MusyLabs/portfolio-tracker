package com.pouya.portfolio

import com.pouya.portfolio.core.util.PercentCalc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PercentCalcTest {

    @Test
    fun `pnlPercent positive gain`() {
        assertEquals(10.0, PercentCalc.pnlPercent(110.0, 100.0)!!, 1e-9)
    }

    @Test
    fun `pnlPercent null when buy is null`() {
        assertNull(PercentCalc.pnlPercent(110.0, null))
        assertNull(PercentCalc.pnlValue(110.0, null))
    }

    @Test
    fun `pnlPercent null when buy is zero`() {
        assertNull(PercentCalc.pnlPercent(110.0, 0.0))
    }
}
