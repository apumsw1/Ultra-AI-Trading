package com.ultravision.aitrader.analysis

import com.ultravision.aitrader.models.AnalysisRequestPayload
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ChartDetectionResult
import com.ultravision.aitrader.network.QuotaExhaustedException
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

sealed interface AnalysisCycleOutcome {
    data class Completed(val result: AnalysisResult) : AnalysisCycleOutcome
    data class Skipped(val reason: String) : AnalysisCycleOutcome
    data class QuotaExhausted(val message: String) : AnalysisCycleOutcome
    data class Failed(val errorMessage: String) : AnalysisCycleOutcome
}

class ScreenAnalysisEngine(
    private val captureFrame: suspend () -> PreparedScreenFrame?,
    private val submitAnalysis: suspend (AnalysisRequestPayload) -> Result<AnalysisResult>,
    private val clientVersion: String = "1.0.0",
    private val maxUploadBytes: Int = 512 * 1024
) {

    private val executionMutex = Mutex()
    private val activeRequestJob = AtomicReference<Job?>(null)
    private var lastAnalyzedFrameHash: String? = null

    /**
     * Executes a single analysis cycle.
     * - Never allows overlapping requests (drops or cancels stale if manual).
     * - Skips unchanged duplicate frames on automatic ticks.
     * - Returns Insufficient visual information if frame is black/protected or lacks chart visuals.
     */
    suspend fun runCycle(forceManual: Boolean = false): AnalysisCycleOutcome {
        if (forceManual) {
            activeRequestJob.getAndSet(null)?.cancel()
        } else if (!executionMutex.tryLock()) {
            return AnalysisCycleOutcome.Skipped("Skipped tick — previous analysis still in progress")
        }

        if (forceManual) {
            executionMutex.lock()
        }

        return try {
            coroutineScope {
                val job = coroutineContext[Job]
                activeRequestJob.set(job)

                val frame = captureFrame()
                    ?: return@coroutineScope AnalysisCycleOutcome.Skipped("No screen frame available yet")

                if (frame.detection.isBlackOrProtected) {
                    val nowIso = Instant.now().toString()
                    return@coroutineScope AnalysisCycleOutcome.Completed(
                        AnalysisResult.insufficient(
                            timestamp = nowIso,
                            reason = "Insufficient visual information. Protected or blank screen detected."
                        )
                    )
                }

                if (!forceManual && frame.detection.frameHash == lastAnalyzedFrameHash) {
                    return@coroutineScope AnalysisCycleOutcome.Skipped("Screen unchanged — skipped duplicate upload")
                }

                if (!forceManual && !frame.detection.chartLikelyVisible) {
                    val nowIso = Instant.now().toString()
                    return@coroutineScope AnalysisCycleOutcome.Completed(
                        AnalysisResult.insufficient(
                            timestamp = nowIso,
                            reason = "Insufficient visual information. ${frame.detection.reason}."
                        )
                    )
                }

                if (frame.jpegBytes.size > maxUploadBytes) {
                    return@coroutineScope AnalysisCycleOutcome.Failed(
                        "Compressed frame (${frame.jpegBytes.size / 1024}KB) exceeds upload limit."
                    )
                }

                val nowIso = Instant.now().toString()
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

                val apiResult = submitAnalysis(payload)
                apiResult.fold(
                    onSuccess = { parsed ->
                        lastAnalyzedFrameHash = frame.detection.frameHash
                        AnalysisCycleOutcome.Completed(parsed)
                    },
                    onFailure = { err ->
                        if (err is QuotaExhaustedException) {
                            AnalysisCycleOutcome.QuotaExhausted(
                                err.message ?: "Free daily Workers AI quota exhausted."
                            )
                        } else {
                            AnalysisCycleOutcome.Failed(err.message ?: "Unknown AI analysis error")
                        }
                    }
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            AnalysisCycleOutcome.Failed(ex.message ?: "Unexpected analysis failure")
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
        lastAnalyzedFrameHash = null
    }
}
