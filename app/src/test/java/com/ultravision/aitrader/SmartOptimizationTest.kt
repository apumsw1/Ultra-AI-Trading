package com.ultravision.aitrader

import com.ultravision.aitrader.analysis.AnalysisCycleOutcome
import com.ultravision.aitrader.analysis.CloudBudgetTracker
import com.ultravision.aitrader.analysis.LocalChartComparator
import com.ultravision.aitrader.analysis.PreparedScreenFrame
import com.ultravision.aitrader.analysis.ScreenAnalysisEngine
import com.ultravision.aitrader.analysis.SmartCloudConfig
import com.ultravision.aitrader.capture.CaptureSessionState
import com.ultravision.aitrader.capture.CloudAiStatus
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ChartDetectionResult
import com.ultravision.aitrader.models.TrendDirection
import com.ultravision.aitrader.settings.AppSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class SmartOptimizationTest {

    @Before
    fun resetSessionState() {
        CaptureSessionState.setIdle()
        CaptureSessionState.clearLatestAnalysis()
    }

    private fun sampleDetection(
        hash: String,
        lumaBase: Float = 0.25f,
        rightEdgeLevel: Float = 0.30f,
        priceLevel: Float = 0.40f,
        dHashOverride: Long? = null
    ): ChartDetectionResult {
        val grid = FloatArray(144) { lumaBase }
        val rightEdge = FloatArray(72) { rightEdgeLevel }
        val priceStrip = FloatArray(32) { priceLevel }
        val dHashMatrix = FloatArray(72) { idx -> (idx % 9) * 0.1f }
        val dHash = dHashOverride ?: LocalChartComparator.computeDHash64(dHashMatrix)

        return ChartDetectionResult(
            chartLikelyVisible = true,
            isBlackOrProtected = false,
            frameHash = hash,
            meanLuminance = lumaBase,
            reason = "Chart structure detected",
            perceptualHash = dHash,
            lumaGrid = grid,
            rightEdgeSignature = rightEdge,
            priceStripSignature = priceStrip
        )
    }

    private fun sampleResult(ts: String = "2026-12-16T12:00:00Z"): AnalysisResult {
        return AnalysisResult(
            success = true,
            timestamp = ts,
            asset = "ETHUSDT",
            timeframe = "5m",
            currentPrice = "3,420.00",
            trend = TrendDirection.BULLISH,
            trendStrength = "Moderate",
            confidence = 76,
            support = listOf("3,380.00"),
            resistance = listOf("3,460.00"),
            observations = listOf("Higher lows forming"),
            breakoutPossibility = "Above 3,460.00",
            pullbackPossibility = "3,395.00 support",
            candlestickPatterns = listOf("Bullish Pin Bar"),
            momentum = "Positive",
            volatility = "Normal",
            movingAverages = "EMA20 rising",
            rsiMacd = "RSI 57",
            bullishScenario = "Hold above 3,400",
            bearishScenario = "Break below 3,380",
            invalidatingConditions = "5m close below 3,380",
            riskWarning = "Manual trading control only.",
            reasoningSummary = "Gradual upward continuation.",
            insufficientInformation = false
        )
    }

    @Test
    fun `suppresses duplicate and minor UI noise while detecting new candle or price move`() {
        val base = sampleDetection(hash = "frame-1", lumaBase = 0.25f, rightEdgeLevel = 0.30f, priceLevel = 0.40f)

        // Identical frame
        val identicalEval = LocalChartComparator.evaluateChange(base, base.copy())
        assertFalse(identicalEval.meaningfulChartChange)

        // Minor 2% blinking cursor / UI shimmer with tiny dHash change (1 bit)
        val noisy = sampleDetection(
            hash = "frame-2",
            lumaBase = 0.265f,
            rightEdgeLevel = 0.31f,
            priceLevel = 0.405f,
            dHashOverride = base.perceptualHash xor 1L
        )
        val noiseEval = LocalChartComparator.evaluateChange(base, noisy, changeThresholdPct = 8)
        assertFalse(noiseEval.meaningfulChartChange)

        // New right-edge candle column activity
        val newCandle = sampleDetection(
            hash = "frame-3",
            lumaBase = 0.26f,
            rightEdgeLevel = 0.55f,
            priceLevel = 0.41f,
            dHashOverride = base.perceptualHash
        )
        val candleEval = LocalChartComparator.evaluateChange(base, newCandle, changeThresholdPct = 8)
        assertTrue(candleEval.newCandleDetected)
        assertTrue(candleEval.meaningfulChartChange)

        // Price-axis movement threshold crossed
        val priceMove = sampleDetection(
            hash = "frame-4",
            lumaBase = 0.255f,
            rightEdgeLevel = 0.31f,
            priceLevel = 0.65f,
            dHashOverride = base.perceptualHash
        )
        val priceEval = LocalChartComparator.evaluateChange(base, priceMove, changeThresholdPct = 8)
        assertTrue(priceEval.priceMovementDetected)
        assertTrue(priceEval.meaningfulChartChange)
    }

    @Test
    fun `enforces 30 second cloud cooldown while allowing manual Analyze Now and post-cooldown triggers`() = runTest {
        var currentMs = Instant.parse("2026-12-16T12:00:00Z").toEpochMilli()
        val apiCalls = AtomicInteger(0)
        var counter = 0

        val tracker = CloudBudgetTracker(nowMillis = { currentMs })
        val engine = ScreenAnalysisEngine(
            captureFrame = {
                counter += 1
                PreparedScreenFrame(
                    jpegBytes = byteArrayOf(1, 2, 3, counter.toByte()),
                    width = 960,
                    height = 1280,
                    detection = sampleDetection(
                        hash = "h-$counter",
                        lumaBase = 0.20f + (counter * 0.15f)
                    )
                )
            },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                Result.success(sampleResult(Instant.ofEpochMilli(currentMs).toString()))
            },
            budgetTracker = tracker,
            configProvider = {
                SmartCloudConfig(cloudCooldownSeconds = 30, periodicCloudIntervalSeconds = 120)
            },
            nowMillis = { currentMs }
        )

        // First cycle triggers Cloud AI
        val first = engine.runCycle(forceManual = false)
        assertTrue(first is AnalysisCycleOutcome.Completed)
        assertEquals(1, apiCalls.get())

        // 10 seconds later: chart changed, but inside 30s cooldown -> skipped cleanly
        currentMs += 10_000L
        val insideCooldown = engine.runCycle(forceManual = false)
        assertTrue(insideCooldown is AnalysisCycleOutcome.Skipped)
        assertEquals(CloudAiStatus.COOLDOWN, (insideCooldown as AnalysisCycleOutcome.Skipped).cloudStatus)
        assertEquals(1, apiCalls.get())

        // Manual "Analyze Now" bypasses automatic cooldown
        val manual = engine.runCycle(forceManual = true)
        assertTrue(manual is AnalysisCycleOutcome.Completed)
        assertEquals(2, apiCalls.get())

        // 31 seconds after manual call -> automatic trigger allowed again
        currentMs += 31_000L
        val afterCooldown = engine.runCycle(forceManual = false)
        assertTrue(afterCooldown is AnalysisCycleOutcome.Completed)
        assertEquals(3, apiCalls.get())
    }

    @Test
    fun `stops cloud calls when daily budget exhausted and resets at 00_00 UTC`() = runTest {
        var currentMs = Instant.parse("2026-12-16T23:55:00Z").toEpochMilli()
        val apiCalls = AtomicInteger(0)
        var frameSeq = 0

        val tracker = CloudBudgetTracker(
            nowMillis = { currentMs },
            defaultNeuronBudget = 500,
            defaultRequestCap = 10,
            defaultNeuronsPerCall = 250
        )

        val engine = ScreenAnalysisEngine(
            captureFrame = {
                frameSeq += 1
                PreparedScreenFrame(
                    jpegBytes = byteArrayOf(5, 6, frameSeq.toByte()),
                    width = 960,
                    height = 1280,
                    detection = sampleDetection(
                        hash = "budget-$frameSeq",
                        lumaBase = (frameSeq * 0.25f) % 0.9f
                    )
                )
            },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                Result.success(sampleResult(Instant.ofEpochMilli(currentMs).toString()))
            },
            budgetTracker = tracker,
            configProvider = { SmartCloudConfig(cloudCooldownSeconds = 10) },
            nowMillis = { currentMs }
        )

        assertTrue(engine.runCycle(false) is AnalysisCycleOutcome.Completed)
        currentMs += 15_000L
        assertTrue(engine.runCycle(false) is AnalysisCycleOutcome.Completed)
        assertEquals(2, apiCalls.get())
        assertTrue(tracker.isDailyBudgetExhausted())

        // Next call same UTC day must hit daily limit without calling Cloud AI
        currentMs += 15_000L
        val blocked = engine.runCycle(false)
        assertTrue(blocked is AnalysisCycleOutcome.QuotaExhausted)
        assertEquals(2, apiCalls.get())

        // Advance past 00:00 UTC -> budget resets
        currentMs = Instant.parse("2026-12-17T00:00:10Z").toEpochMilli()
        assertFalse(tracker.isDailyBudgetExhausted())
        val afterReset = engine.runCycle(false)
        assertTrue(afterReset is AnalysisCycleOutcome.Completed)
        assertEquals(3, apiCalls.get())
    }

    @Test
    fun `continues local monitoring cleanly when offline or Worker URL invalid and preserves last analysis`() = runTest {
        var currentMs = Instant.parse("2026-12-16T14:00:00Z").toEpochMilli()
        val apiCalls = AtomicInteger(0)
        val tracker = CloudBudgetTracker(nowMillis = { currentMs })

        // First populate a valid analysis into CaptureSessionState
        val initial = sampleResult("2026-12-16T14:00:00Z")
        CaptureSessionState.setActive(5)
        CaptureSessionState.onAnalysisSuccess(initial, "Est. 250 / 9,000 Neurons today")

        val offlineEngine = ScreenAnalysisEngine(
            captureFrame = {
                PreparedScreenFrame(
                    jpegBytes = byteArrayOf(1, 2, 3),
                    width = 960,
                    height = 1280,
                    detection = sampleDetection("offline-1", lumaBase = 0.45f)
                )
            },
            submitAnalysis = {
                apiCalls.incrementAndGet()
                Result.failure(IOException("Network unavailable"))
            },
            budgetTracker = tracker,
            configProvider = { SmartCloudConfig(cloudCooldownSeconds = 30) },
            nowMillis = { currentMs }
        )

        val failedOutcome = offlineEngine.runCycle(false)
        assertTrue(failedOutcome is AnalysisCycleOutcome.Failed)
        assertEquals(1, apiCalls.get())
        CaptureSessionState.onAnalysisFailure((failedOutcome as AnalysisCycleOutcome.Failed).errorMessage)

        // Subsequent 5s local ticks must NOT storm the backend while backoff is active,
        // and CaptureSessionState must retain localMonitoringActive + last valid analysis.
        currentMs += 5_000L
        val backedOff = offlineEngine.runCycle(false)
        assertTrue(backedOff is AnalysisCycleOutcome.Skipped)
        assertEquals(CloudAiStatus.UNAVAILABLE, (backedOff as AnalysisCycleOutcome.Skipped).cloudStatus)
        assertEquals(1, apiCalls.get())

        val uiState = CaptureSessionState.uiState.value
        assertTrue(uiState.localMonitoringActive)
        assertEquals(CloudAiStatus.UNAVAILABLE, uiState.cloudAiStatus)
        assertNotNull(uiState.latestAnalysis)
        assertEquals("ETHUSDT", uiState.latestAnalysis?.asset)

        // Invalid / placeholder / localhost Worker URL validation + production default verification
        assertEquals(
            "https://ultra-ai-trading.ultraloader.workers.dev",
            com.ultravision.aitrader.settings.AppSettingsData.DEFAULT_BACKEND_URL
        )
        assertFalse(AppSettings.isValidWorkerUrl(""))
        assertFalse(AppSettings.isValidWorkerUrl("http://localhost:8787"))
        assertFalse(AppSettings.isValidWorkerUrl("https://127.0.0.1:8787"))
        assertFalse(AppSettings.isValidWorkerUrl("https://ultra-ai-trader.your-subdomain.workers.dev"))
        assertFalse(AppSettings.isValidWorkerUrl("https://ultra-ai-trader-worker.myteam.workers.dev"))
        assertTrue(AppSettings.isValidWorkerUrl("https://ultra-ai-trading.ultraloader.workers.dev"))
    }

    @Test
    fun `health check treats GET api health HTTP 200 ok true as ONLINE and HTTP 400 from analyze does not mark Cloud Offline`() = runTest {
        val fakeApi = object : com.ultravision.aitrader.network.AnalysisApi {
            override suspend fun analyzeChart(
                payload: com.ultravision.aitrader.models.AnalysisRequestPayload
            ): retrofit2.Response<okhttp3.ResponseBody> {
                val errBody = """{"success":false,"error":"Missing 'imageBase64' payload."}"""
                    .toResponseBody("application/json".toMediaType())
                return retrofit2.Response.error(400, errBody)
            }

            override suspend fun checkHealth(): retrofit2.Response<okhttp3.ResponseBody> {
                val okBody = """{"ok":true,"service":"ultra-ai-trading","model":"@cf/meta/llama-3.2-11b-vision-instruct","providerConfigured":true,"d1Configured":true,"authRequired":false,"dailyUsage":{"requestsToday":2,"dailyRequestCap":180,"estimatedNeuronsToday":500,"dailyNeuronBudget":9000,"isEstimated":true,"globalEnforced":true}}"""
                    .toResponseBody("application/json".toMediaType())
                return retrofit2.Response.success(okBody)
            }
        }

        val repo = com.ultravision.aitrader.network.AnalysisRepository(apiProvider = { fakeApi })

        // Verify GET /api/health -> ONLINE
        val health = repo.testConnection(com.ultravision.aitrader.settings.AppSettingsData.DEFAULT_BACKEND_URL)
        assertTrue(health.reachable)
        assertEquals(200, health.statusCode)
        assertTrue(health.message.startsWith("ONLINE"))

        CaptureSessionState.onHealthCheckResult(health)
        assertEquals(CloudAiStatus.READY, CaptureSessionState.uiState.value.cloudAiStatus)
        assertEquals(com.ultravision.aitrader.capture.ConnectionState.CONNECTED, CaptureSessionState.uiState.value.connectionState)

        // Verify HTTP 400 validation from POST /api/analyze does NOT mark Cloud Offline
        val engine = ScreenAnalysisEngine(
            captureFrame = {
                PreparedScreenFrame(
                    jpegBytes = byteArrayOf(1, 2, 3),
                    width = 960,
                    height = 1280,
                    detection = sampleDetection("val-400", lumaBase = 0.45f)
                )
            },
            submitAnalysis = { payload ->
                repo.submitFrameForAnalysis(
                    com.ultravision.aitrader.settings.AppSettingsData.DEFAULT_BACKEND_URL,
                    payload
                )
            }
        )

        val outcome = engine.runCycle(forceManual = false)
        assertTrue(outcome is AnalysisCycleOutcome.ValidationRejected)
        CaptureSessionState.onValidationWarning((outcome as AnalysisCycleOutcome.ValidationRejected).message)
        assertEquals(CloudAiStatus.READY, CaptureSessionState.uiState.value.cloudAiStatus)
        assertEquals(com.ultravision.aitrader.capture.ConnectionState.CONNECTED, CaptureSessionState.uiState.value.connectionState)
    }
}
