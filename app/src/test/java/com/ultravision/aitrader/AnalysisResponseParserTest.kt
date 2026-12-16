package com.ultravision.aitrader

import com.ultravision.aitrader.models.AnalysisResponseParser
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.TrendDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisResponseParserTest {

    @Test
    fun `parses valid structured AI response`() {
        val json = """
            {
              "success": true,
              "timestamp": "2026-12-16T23:00:00Z",
              "asset": "BTCUSDT",
              "timeframe": "15m",
              "currentPrice": "101,420.50",
              "trend": "BULLISH",
              "trendStrength": "Strong",
              "confidence": 82,
              "support": ["100,200", "99,450"],
              "resistance": ["102,500"],
              "observations": ["Higher lows holding above EMA20"],
              "breakoutPossibility": "Moderate above 102,500",
              "pullbackPossibility": "Low while above 100,200",
              "candlestickPatterns": ["Bullish Engulfing"],
              "momentum": "Expanding upward",
              "volatility": "Moderate",
              "movingAverages": "EMA20 rising below price",
              "rsiMacd": "RSI 61",
              "bullishScenario": "Break and hold above 102,500 opens continuation.",
              "bearishScenario": "Loss of 100,200 shifts focus to 99,450.",
              "invalidatingConditions": "15m close below 99,450",
              "riskWarning": "No guaranteed outcome.",
              "reasoningSummary": "Structure remains constructive above support.",
              "insufficientInformation": false
            }
        """.trimIndent()

        val result = AnalysisResponseParser.parseAndValidate(json, "2026-12-16T00:00:00Z")
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals("BTCUSDT", parsed.asset)
        assertEquals("15m", parsed.timeframe)
        assertEquals(TrendDirection.BULLISH, parsed.trend)
        assertEquals(82, parsed.confidence)
        assertEquals(listOf("100,200", "99,450"), parsed.support)
        assertFalse(parsed.insufficientInformation)
    }

    @Test
    fun `handles insufficient visual information cleanly`() {
        val json = """
            {
              "success": true,
              "timestamp": "2026-12-16T23:05:00Z",
              "asset": "UNKNOWN",
              "timeframe": "UNKNOWN",
              "trend": "NEUTRAL",
              "confidence": 0,
              "support": [],
              "resistance": [],
              "observations": [],
              "bullishScenario": "",
              "bearishScenario": "",
              "riskWarning": "",
              "insufficientInformation": true
            }
        """.trimIndent()

        val result = AnalysisResponseParser.parseAndValidate(json, "fallback")
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertTrue(parsed.insufficientInformation)
        assertEquals(AnalysisResult.INSUFFICIENT_INFO_TEXT, parsed.observations.first())
    }

    @Test
    fun `rejects malformed json and missing success flag`() {
        val malformed = AnalysisResponseParser.parseAndValidate("{bad-json", "ts")
        assertTrue(malformed.isFailure)

        val missingSuccess = AnalysisResponseParser.parseAndValidate("""{"asset":"NVDA"}""", "ts")
        assertTrue(missingSuccess.isFailure)

        val failedFlag = AnalysisResponseParser.parseAndValidate(
            """{"success":false,"error":"Upstream timeout"}""",
            "ts"
        )
        assertTrue(failedFlag.isFailure)
        assertEquals("Upstream timeout", failedFlag.exceptionOrNull()?.message)
    }
}
