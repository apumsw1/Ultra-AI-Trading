package com.ultravision.aitrader.analysis

import com.ultravision.aitrader.capture.CloudAiStatus
import com.ultravision.aitrader.models.AnalysisRequestPayload
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ChartDetectionResult
import com.ultravision.aitrader.network.AnalysisValidationException
import com.ultravision.aitrader.network.QuotaExhaustedException
import com.ultravision.aitrader.settings.AppSettingsData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import java.time.Instant
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

data class PreparedScreenFrame(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val detection: ChartDetectionResult
)

data class SmartCloudConfig(
    val cloudCooldownSeconds: Int = AppSettingsData.DEFAULT_CLOUD_COOLDOWN_SECONDS,
    val periodicCloudIntervalSeconds: Int = AppSettingsData.DEFAULT_PERIODIC_CLOUD_INTERVAL_SECONDS,
    val visualChangeThresholdPct: Int = AppSettingsData.DEFAULT_CHANGE_THRESHOLD_PCT
)

sealed interface AnalysisCycleOutcome {
    data class Completed(
        val result: AnalysisResult,
        val usageSummary: String = "",
        val nextEligibleEpochMs: Long? = null
    ) : AnalysisCycleOutcome

    data class Skipped(
        val reason: String,
        val cloudStatus: CloudAiStatus = CloudAiStatus.READY,
        val nextEligibleEpochMs: Long? = null,
        val usageSummary: String = ""
    ) : AnalysisCycleOutcome

    data class ValidationRejected(
        val message: String,
        val usageSummary: String = ""
    ) : AnalysisCycleOutcome

    data class QuotaExhausted(
        val message: String,
        val usageSummary: String = ""
    ) : AnalysisCycleOutcome

    data class Failed(
        val errorMessage: String,
        val nextEligibleEpochMs: Long? = null,
        val usageSummary: String = ""
    ) : AnalysisCycleOutcome
}

class ScreenAnalysisEngine(
    private val captureFrame: suspend () -> PreparedScreenFrame?,
    private val submitAnalysis: suspend (AnalysisRequestPayload) -> Result<AnalysisResult>,
    private val clientVersion: String = "1.0.0",
    private val maxUploadBytes: Int = 380 * 1024,
    private val budgetTracker: CloudBudgetTracker = CloudBudgetTracker(),
    private val configProvider: suspend () -> SmartCloudConfig = { SmartCloudConfig() },
    private val isWorkerUrlValid: suspend () -> Boolean = { true },
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) {

    private val executionMutex = Mutex()
    private val activeRequestJob = AtomicReference<Job?>(null)
    private var lastAnalyzedDetection: ChartDetectionResult? = null

    suspend fun runCycle(forceManual: Boolean = false): AnalysisCycleOutcome {
        if (forceManual) {
            activeRequestJob.getAndSet(null)?.cancel()
        } else if (!executionMutex.tryLock()) {
            return AnalysisCycleOutcome.Skipped(
                reason = "Skipped tick — previous analysis still in progress",
                usageSummary = budgetTracker.getUsageSummaryText()
            )
        }

        if (forceManual) {
            executionMutex.lock()
        }

        return try {
            coroutineScope {
                val job = coroutineContext[Job]
                activeRequestJob.set(job)

                val frame = captureFrame()
                    ?: return@coroutineScope AnalysisCycleOutcome.Skipped(
                        reason = "No screen frame available yet",
                        usageSummary = budgetTracker.getUsageSummaryText()
                    )

                if (frame.detection.isBlackOrProtected) {
                    val nowIso = Instant.ofEpochMilli(nowMillis()).toString()
                    return@coroutineScope AnalysisCycleOutcome.Completed(
                        result = AnalysisResult.insufficient(
                            timestamp = nowIso,
                            reason = "Insufficient visual information. Protected or blank screen detected."
                        ),
                        usageSummary = budgetTracker.getUsageSummaryText()
                    )
                }

                if (!forceManual && !frame.detection.chartLikelyVisible) {
                    val nowIso = Instant.ofEpochMilli(nowMillis()).toString()
                    return@coroutineScope AnalysisCycleOutcome.Completed(
                        result = AnalysisResult.insufficient(
                            timestamp = nowIso,
                            reason = "Insufficient visual information. ${frame.detection.reason}."
                        ),
                        usageSummary = budgetTracker.getUsageSummaryText()
                    )
                }

                val config = configProvider()
                val changeEval = LocalChartComparator.evaluateChange(
                    previous = lastAnalyzedDetection,
                    current = frame.detection,
                    changeThresholdPct = config.visualChangeThresholdPct
                )

                val gate = budgetTracker.evaluateCloudTrigger(
                    forceManual = forceManual,
                    workerUrlValid = isWorkerUrlValid(),
                    cooldownSeconds = config.cloudCooldownSeconds,
                    periodicIntervalSeconds = config.periodicCloudIntervalSeconds,
                    changeEval = changeEval
                )

                when (gate) {
                    is CloudGateDecision.Blocked -> {
                        if (gate.cloudStatus == CloudAiStatus.DAILY_LIMIT) {
                            return@coroutineScope AnalysisCycleOutcome.QuotaExhausted(
                                message = gate.reason,
                                usageSummary = budgetTracker.getUsageSummaryText()
                            )
                        }
                        return@coroutineScope AnalysisCycleOutcome.Skipped(
                            reason = gate.reason,
                            cloudStatus = gate.cloudStatus,
                            nextEligibleEpochMs = gate.nextEligibleEpochMs,
                            usageSummary = budgetTracker.getUsageSummaryText()
                        )
                    }

                    is CloudGateDecision.Allowed -> {
                        // Proceed to Cloud AI upload
                    }
                }

                if (frame.jpegBytes.size > maxUploadBytes) {
                    return@coroutineScope AnalysisCycleOutcome.ValidationRejected(
                        message = "Compressed chart frame (${frame.jpegBytes.size / 1024}KB) exceeds upload limit.",
                        usageSummary = budgetTracker.getUsageSummaryText()
                    )
                }

                val nowMs = nowMillis()
                val nowIso = Instant.ofEpochMilli(nowMs).toString()
                val encoded = Base64.getEncoder().encodeToString(frame.jpegBytes)
                val payload = AnalysisRequestPayload(
                    imageBase64 = encoded,
                    mimeType = "image/jpeg",
                    capturedAt = nowIso,
                    frameHash = frame.detection.frameHash,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    clientVersion = clientVersion
                )

                budgetTracker.recordAttemptStarted()
                val apiResult = submitAnalysis(payload)
                apiResult.fold(
                    onSuccess = { parsed ->
                        lastAnalyzedDetection = frame.detection
                        budgetTracker.recordSuccess(parsed.usageInfo)
                        val cooldownUntil = nowMs + config.cloudCooldownSeconds.coerceAtLeast(1) * 1000L
                        AnalysisCycleOutcome.Completed(
                            result = parsed,
                            usageSummary = budgetTracker.getUsageSummaryText(),
                            nextEligibleEpochMs = cooldownUntil
                        )
                    },
                    onFailure = { err ->
                        when (err) {
                            is QuotaExhaustedException -> {
                                budgetTracker.recordQuotaExhausted()
                                AnalysisCycleOutcome.QuotaExhausted(
                                    message = err.message ?: "Daily free Workers AI budget exhausted (resets 00:00 UTC).",
                                    usageSummary = budgetTracker.getUsageSummaryText()
                                )
                            }

                            is AnalysisValidationException -> {
                                // HTTP 400 validation from /api/analyze proves Cloud AI is online;
                                // do NOT trigger offline backoff or mark Cloud AI offline.
                                AnalysisCycleOutcome.ValidationRejected(
                                    message = err.message ?: "Chart frame rejected by validation.",
                                    usageSummary = budgetTracker.getUsageSummaryText()
                                )
                            }

                            else -> {
                                budgetTracker.recordTransientOrNetworkFailure(config.cloudCooldownSeconds)
                                val retryEligible = nowMillis() + config.cloudCooldownSeconds * 1000L
                                AnalysisCycleOutcome.Failed(
                                    errorMessage = err.message ?: "Cloud AI request failed",
                                    nextEligibleEpochMs = retryEligible,
                                    usageSummary = budgetTracker.getUsageSummaryText()
                                )
                            }
                        }
                    }
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            AnalysisCycleOutcome.Failed(
                errorMessage = ex.message ?: "Unexpected analysis failure",
                usageSummary = budgetTracker.getUsageSummaryText()
            )
        } finally {
            activeRequestJob.set(null)
            if (executionMutex.isLocked) {
                executionMutex.unlock()
            }
        }
    }

    fun cancelActiveRequest() {
        activeRequestJob.getAndSet(null)?.cancel()
    }

    fun resetDeduplication() {
        lastAnalyzedDetection = null
        budgetTracker.resetForSession()
    }
}
