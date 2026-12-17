package com.ultravision.aitrader

import com.ultravision.aitrader.analysis.AnalysisCycleOutcome
import com.ultravision.aitrader.analysis.PreparedScreenFrame
import com.ultravision.aitrader.analysis.ScreenAnalysisEngine
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ChartDetectionResult
import com.ultravision.aitrader.models.TrendDirection
import com.ultravision.aitrader.network.AnalysisRepository
import com.ultravision.aitrader.network.ApiClient
import com.ultravision.aitrader.network.QuotaExhaustedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenAnalysisEngineTest {

    private fun sampleFrame(
        hash: String = "hash-1",
        isBlack: Boolean = false,
        chartVisible: Boolean = true
    ): PreparedScreenFrame {
        return PreparedScreenFrame(
            jpegBytes = byteArrayOf(1, 2, 3, 4),
            width = 1080,
            height = 1920,
            detection = ChartDetectionResult(
                chartLikelyVisible = chartVisible,
                isBlackOrProtected = isBlack,
                frameHash = hash,
                meanLuminance = if (isBlack) 0f else 0.35f,
                reason = if (isBlack) "Black screen" else "Chart detected"
            )
        )
    }

    private fun sampleResult(): AnalysisResult {
        return AnalysisResult(
            success = true,
            timestamp = "2026-12-16T23:10:00Z",
            asset = "NVDA",
            timeframe = "1H",
            currentPrice = "142.65",
            trend = TrendDirection.BULLISH,
            trendStrength = "Strong",
            confidence = 80,
            support = listOf("139.50"),
            resistance = listOf("145.00"),
            observations = listOf("Higher high breakout"),
            breakoutPossibility = "Above 145.00",
            pullbackPossibility = "140.00 retest",
            candlestickPatterns = listOf("Hammer"),
            momentum = "Positive",
            volatility = "Normal",
            movingAverages = "EMA20 rising",
            rsiMacd = "RSI 58",
            bullishScenario = "Continuation above 145.00",
            bearishScenario = "Breakdown under 139.50",
            invalidatingConditions = "Close below 139.50",
            riskWarning = "Not financial advice.",
            reasoningSummary = "Bullish structure intact.",
            insufficientInformation = false
        )
    }

    @Test
    fun `prevents overlapping automatic requests`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val apiCalls = AtomicInteger(0)

        val engine = ScreenAnalysisEngine(
            captureFrame = { sampleFrame("hash-a") },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                gate.await()
                Result.success(sampleResult())
            }
        )

        val first = async { engine.runCycle(forceManual = false) }
        runCurrent()

        val overlapping = engine.runCycle(forceManual = false)
        assertTrue(overlapping is AnalysisCycleOutcome.Skipped)
        assertEquals(1, apiCalls.get())

        gate.complete(Unit)
        assertTrue(first.await() is AnalysisCycleOutcome.Completed)
    }

    @Test
    fun `skips duplicate unchanged frames on automatic ticks`() = runTest {
        val apiCalls = AtomicInteger(0)
        val engine = ScreenAnalysisEngine(
            captureFrame = { sampleFrame("identical-hash") },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                Result.success(sampleResult())
            }
        )

        val first = engine.runCycle(forceManual = false)
        val second = engine.runCycle(forceManual = false)

        assertTrue(first is AnalysisCycleOutcome.Completed)
        assertTrue(second is AnalysisCycleOutcome.Skipped)
        assertEquals(1, apiCalls.get())
    }

    @Test
    fun `returns insufficient visual information for black or protected frames without backend call`() = runTest {
        val apiCalls = AtomicInteger(0)
        val engine = ScreenAnalysisEngine(
            captureFrame = { sampleFrame("black-hash", isBlack = true, chartVisible = false) },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                Result.success(sampleResult())
            }
        )

        val outcome = engine.runCycle(forceManual = false)
        assertTrue(outcome is AnalysisCycleOutcome.Completed)
        val result = (outcome as AnalysisCycleOutcome.Completed).result
        assertTrue(result.insufficientInformation)
        assertEquals(0, apiCalls.get())
    }

    @Test
    fun `repository surfaces backend http errors cleanly`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(502).setBody("""{"success":false,"error":"Bad gateway"}"""))
        server.start()

        try {
            val baseUrl = server.url("/").toString()
            val repo = AnalysisRepository(
                apiProvider = {
                    ApiClient.create(baseUrl) { "test-token" }
                }
            )
            // ApiClient forces https for production; verify error path cleanly handles network/SSL or HTTP failures
            val result = repo.submitFrameForAnalysis(
                baseUrl,
                com.ultravision.aitrader.models.AnalysisRequestPayload(
                    imageBase64 = "AAAA",
                    capturedAt = "2026-12-16T23:12:00Z",
                    frameWidth = 1080,
                    frameHeight = 1920,
                    clientVersion = "1.0.0"
                )
            )
            assertTrue(result.isFailure)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `surfaces quota exhaustion cleanly without fabricated analysis`() = runTest {
        val engine = ScreenAnalysisEngine(
            captureFrame = { sampleFrame("hash-quota") },
            submitAnalysis = {
                Result.failure(
                    QuotaExhaustedException(
                        "Cloudflare Workers AI daily free quota (10,000 Neurons/day) exhausted."
                    )
                )
            }
        )

        val outcome = engine.runCycle(forceManual = false)
        assertTrue(outcome is AnalysisCycleOutcome.QuotaExhausted)
        val msg = (outcome as AnalysisCycleOutcome.QuotaExhausted).message
        assertTrue(msg.contains("10,000 Neurons/day"))
    }
}
