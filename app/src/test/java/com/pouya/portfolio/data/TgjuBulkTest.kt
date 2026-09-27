package com.pouya.portfolio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TgjuBulkTest {
    @Test
    fun parseExtractsIrtAssetsFromBulkPayload() {
        val raw = """
            {"current":{
              "price_dollar_rl":{"p":"2,359,750","dp":0,"ts":"2026-09-10"},
              "price_eur":{"p":"2,747,600","dp":1.15},
              "price_gbp":{"p":"3,195,400","dp":1.06},
              "geram18":{"p":"241,814,000","dp":-0.67},
              "sekee":{"p":"2,410,100,000","dp":0},
              "ime_fund_ayar":{"p":"660,200","dp":2.04},
              "crypto-bitcoin":{"p":"77820.37","dp":0.71}
            }}
        """.trimIndent()
        val out = com.pouya.portfolio.data.remote.TgjuBulkApi.parse(raw)
        assertEquals(6, out.size)
        assertEquals(235_975.0, out.getValue("usd").first, 1e-9)
        assertEquals(274_760.0, out.getValue("eur").first, 1e-9)
        assertEquals(319_540.0, out.getValue("gbp").first, 1e-9)
        assertEquals(24_181_400.0, out.getValue("gold18").first, 1e-9)
        assertEquals(66_020.0, out.getValue("ayar").first, 1e-9)
        assertEquals(2.04, out.getValue("ayar").second!!, 1e-9)
    }

    @Test
    fun parseIsSafeOnGarbage() {
        assertTrue(com.pouya.portfolio.data.remote.TgjuBulkApi.parse("not json").isEmpty())
        assertTrue(com.pouya.portfolio.data.remote.TgjuBulkApi.parse("{}").isEmpty())
    }
}
