package com.ultravision.aitrader.capture

import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ConnectionTestResult
import com.ultravision.aitrader.settings.AppSettingsData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class ProjectionLifecycle {
    IDLE,
    AWAITING_PERMISSION,
    ACTIVE,
    PAUSED,
    REVOKED,
    ERROR
}

enum class ConnectionState {
    DISCONNECTED,
    READY,
    ANALYZING,
    CONNECTED,
    ERROR
}

enum class CloudAiStatus(val label: String) {
    READY("ONLINE"),
    COOLDOWN("COOLDOWN"),
    DAILY_LIMIT("DAILY LIMIT"),
    UNAVAILABLE("CLOUD OFFLINE")
}

data class CaptureUiState(
    val projectionState: ProjectionLifecycle = ProjectionLifecycle.IDLE,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val localMonitoringActive: Boolean = false,
    val cloudAiStatus: CloudAiStatus = CloudAiStatus.READY,
    val overlayActive: Boolean = false,
    val analysisPanelExpanded: Boolean = false,
    val isAnalyzingNow: Boolean = false,
    val intervalSeconds: Int = AppSettingsData.DEFAULT_INTERVAL_SECONDS,
    val cloudCooldownSeconds: Int = AppSettingsData.DEFAULT_CLOUD_COOLDOWN_SECONDS,
    val nextAnalysisCountdownSec: Int = AppSettingsData.DEFAULT_INTERVAL_SECONDS,
    val nextEligibleCloudCountdownSec: Int = 0,
    val lastAnalysisTimestamp: String = "Never",
    val lastCloudAnalysisTimestamp: String = "Never",
    val nextEligibleCloudTimestamp: String = "Ready now",
    val dailyUsageSummary: String = "Est. 0 / 9,000 Neurons today (global D1)",
    val lastSkipReason: String? = null,
    val statusBanner: String = "Checking Cloudflare AI health...",
    val lastError: String? = null,
    val latestAnalysis: AnalysisResult? = null
)

object CaptureSessionState {
    private val _uiState = MutableStateFlow(CaptureUiState())
    val uiState: StateFlow<CaptureUiState> = _uiState.asStateFlow()

    private var nextEligibleCloudEpochMs: Long = 0L

    fun onHealthCheckResult(result: ConnectionTestResult) {
        _uiState.update { state ->
            if (result.reachable) {
                val nextCloud = if (result.dailyLimitReached) {
                    CloudAiStatus.DAILY_LIMIT
                } else if (state.cloudAiStatus == CloudAiStatus.COOLDOWN && state.nextEligibleCloudCountdownSec > 0) {
                    CloudAiStatus.COOLDOWN
                } else {
                    CloudAiStatus.READY
                }
                state.copy(
                    connectionState = if (state.isAnalyzingNow) ConnectionState.ANALYZING else ConnectionState.CONNECTED,
                    cloudAiStatus = nextCloud,
                    dailyUsageSummary = result.usageSummary ?: state.dailyUsageSummary,
                    lastError = null,
                    statusBanner = if (state.projectionState == ProjectionLifecycle.IDLE) {
                        "Cloud AI ONLINE · Ready for screen capture"
                    } else {
                        state.statusBanner
                    }
                )
            } else {
                state.copy(
                    connectionState = ConnectionState.ERROR,
                    cloudAiStatus = CloudAiStatus.UNAVAILABLE,
                    lastError = result.message,
                    statusBanner = "Cloud AI unavailable (${result.message})"
                )
            }
        }
    }

    fun setAwaitingPermission() {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.AWAITING_PERMISSION,
                localMonitoringActive = false,
                statusBanner = "Waiting for system screen-sharing consent...",
                lastError = null
            )
        }
    }

    fun setActive(intervalSeconds: Int) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ACTIVE,
                localMonitoringActive = true,
                connectionState = ConnectionState.READY,
                intervalSeconds = intervalSeconds,
                nextAnalysisCountdownSec = intervalSeconds,
                statusBanner = "Local monitoring active (${intervalSeconds}s) — Smart Cloud AI ready",
                lastError = null
            )
        }
    }

    fun setPaused() {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.PAUSED,
                localMonitoringActive = false,
                isAnalyzingNow = false,
                statusBanner = "Analysis paused by user"
            )
        }
    }

    fun setResumed(intervalSeconds: Int) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ACTIVE,
                localMonitoringActive = true,
                intervalSeconds = intervalSeconds,
                nextAnalysisCountdownSec = intervalSeconds,
                statusBanner = "Local monitoring resumed (${intervalSeconds}s interval)",
                lastError = null
            )
        }
    }

    fun setRevoked(reason: String = "Screen projection stopped or revoked by Android system") {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.REVOKED,
                localMonitoringActive = false,
                isAnalyzingNow = false,
                connectionState = ConnectionState.DISCONNECTED,
                statusBanner = reason
            )
        }
    }

    fun setIdle() {
        nextEligibleCloudEpochMs = 0L
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.IDLE,
                localMonitoringActive = false,
                isAnalyzingNow = false,
                connectionState = ConnectionState.DISCONNECTED,
                cloudAiStatus = CloudAiStatus.READY,
                nextEligibleCloudCountdownSec = 0,
                nextEligibleCloudTimestamp = "Ready now",
                lastSkipReason = null,
                statusBanner = "Idle — Screen capture stopped",
                lastError = null
            )
        }
    }

    fun setPermissionDenied(message: String) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ERROR,
                localMonitoringActive = false,
                isAnalyzingNow = false,
                connectionState = ConnectionState.DISCONNECTED,
                statusBanner = message,
                lastError = message
            )
        }
    }

    fun setAnalyzing(analyzing: Boolean) {
        _uiState.update {
            it.copy(
                isAnalyzingNow = analyzing,
                connectionState = if (analyzing) ConnectionState.ANALYZING else it.connectionState,
                statusBanner = if (analyzing) "Checking screen & chart state..." else it.statusBanner
            )
        }
    }

    fun updateCountdown(secondsRemaining: Int) {
        val now = System.currentTimeMillis()
        val eligibleSec = if (nextEligibleCloudEpochMs > now) {
            ((nextEligibleCloudEpochMs - now + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        _uiState.update { state ->
            val updatedCloudStatus = if (
                state.cloudAiStatus == CloudAiStatus.COOLDOWN && eligibleSec == 0
            ) {
                CloudAiStatus.READY
            } else {
                state.cloudAiStatus
            }
            state.copy(
                nextAnalysisCountdownSec = secondsRemaining.coerceAtLeast(0),
                nextEligibleCloudCountdownSec = eligibleSec,
                cloudAiStatus = updatedCloudStatus,
                nextEligibleCloudTimestamp = when {
                    updatedCloudStatus == CloudAiStatus.DAILY_LIMIT -> "00:00 UTC reset"
                    eligibleSec > 0 -> "${formatLocalClock(nextEligibleCloudEpochMs)} (${eligibleSec}s)"
                    else -> "Ready now"
                }
            )
        }
    }

    fun updateInterval(intervalSeconds: Int, cloudCooldownSeconds: Int = AppSettingsData.DEFAULT_CLOUD_COOLDOWN_SECONDS) {
        _uiState.update {
            it.copy(
                intervalSeconds = intervalSeconds,
                cloudCooldownSeconds = cloudCooldownSeconds
            )
        }
    }

    fun onAnalysisSuccess(
        result: AnalysisResult,
        usageSummary: String? = null,
        nextEligibleEpochMs: Long? = null
    ) {
        nextEligibleCloudEpochMs = nextEligibleEpochMs ?: 0L
        val now = System.currentTimeMillis()
        val eligibleSec = if (nextEligibleCloudEpochMs > now) {
            ((nextEligibleCloudEpochMs - now + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val nextCloudStatus = if (eligibleSec > 0) CloudAiStatus.COOLDOWN else CloudAiStatus.READY
        val formattedTime = formatResultClock(result.timestamp)

        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.CONNECTED,
                cloudAiStatus = nextCloudStatus,
                latestAnalysis = result,
                lastAnalysisTimestamp = result.timestamp,
                lastCloudAnalysisTimestamp = formattedTime,
                nextEligibleCloudCountdownSec = eligibleSec,
                nextEligibleCloudTimestamp = if (eligibleSec > 0) {
                    "${formatLocalClock(nextEligibleCloudEpochMs)} (${eligibleSec}s)"
                } else {
                    "Ready now"
                },
                dailyUsageSummary = usageSummary ?: it.dailyUsageSummary,
                lastSkipReason = null,
                lastError = null,
                statusBanner = if (result.insufficientInformation) {
                    "Insufficient visual information."
                } else {
                    "${result.asset} · ${result.trend.name} (${result.confidence}%)"
                }
            )
        }
    }

    fun onAnalysisSkipped(
        reason: String,
        cloudStatus: CloudAiStatus = CloudAiStatus.READY,
        nextEligibleEpochMs: Long? = null,
        usageSummary: String? = null
    ) {
        nextEligibleCloudEpochMs = nextEligibleEpochMs ?: 0L
        val now = System.currentTimeMillis()
        val eligibleSec = if (nextEligibleCloudEpochMs > now) {
            ((nextEligibleCloudEpochMs - now + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        _uiState.update { state ->
            state.copy(
                isAnalyzingNow = false,
                connectionState = if (state.latestAnalysis != null && cloudStatus != CloudAiStatus.UNAVAILABLE) {
                    ConnectionState.CONNECTED
                } else if (state.projectionState == ProjectionLifecycle.ACTIVE) {
                    ConnectionState.READY
                } else {
                    state.connectionState
                },
                cloudAiStatus = cloudStatus,
                nextEligibleCloudCountdownSec = eligibleSec,
                nextEligibleCloudTimestamp = when {
                    cloudStatus == CloudAiStatus.DAILY_LIMIT -> "00:00 UTC reset"
                    eligibleSec > 0 -> "${formatLocalClock(nextEligibleCloudEpochMs)} (${eligibleSec}s)"
                    else -> "Ready now"
                },
                dailyUsageSummary = usageSummary ?: state.dailyUsageSummary,
                lastSkipReason = reason,
                lastError = if (cloudStatus == CloudAiStatus.DAILY_LIMIT || cloudStatus == CloudAiStatus.UNAVAILABLE) {
                    reason
                } else {
                    null
                },
                statusBanner = reason
            )
        }
    }

    /**
     * HTTP 400/413/415 validation error from /api/analyze proves Cloud AI IS ONLINE;
     * keeps CloudAiStatus.READY and updates skip/status without marking Cloud Offline.
     */
    fun onValidationWarning(message: String, usageSummary: String? = null) {
        _uiState.update { state ->
            state.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.CONNECTED,
                cloudAiStatus = CloudAiStatus.READY,
                dailyUsageSummary = usageSummary ?: state.dailyUsageSummary,
                lastSkipReason = message,
                lastError = null,
                statusBanner = "Cloud AI Online — $message"
            )
        }
    }

    fun onAnalysisFailure(
        errorMessage: String,
        nextEligibleEpochMs: Long? = null,
        usageSummary: String? = null
    ) {
        nextEligibleCloudEpochMs = nextEligibleEpochMs ?: 0L
        val now = System.currentTimeMillis()
        val eligibleSec = if (nextEligibleCloudEpochMs > now) {
            ((nextEligibleCloudEpochMs - now + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.ERROR,
                cloudAiStatus = CloudAiStatus.UNAVAILABLE,
                nextEligibleCloudCountdownSec = eligibleSec,
                nextEligibleCloudTimestamp = if (eligibleSec > 0) {
                    "${formatLocalClock(nextEligibleCloudEpochMs)} (${eligibleSec}s)"
                } else {
                    "Retry on next trigger"
                },
                dailyUsageSummary = usageSummary ?: it.dailyUsageSummary,
                lastSkipReason = errorMessage,
                lastError = errorMessage,
                statusBanner = "Cloud AI unavailable — local 5s monitoring active ($errorMessage)"
            )
        }
    }

    fun onQuotaExhausted(message: String, usageSummary: String? = null) {
        nextEligibleCloudEpochMs = 0L
        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.ERROR,
                cloudAiStatus = CloudAiStatus.DAILY_LIMIT,
                nextEligibleCloudCountdownSec = 0,
                nextEligibleCloudTimestamp = "00:00 UTC reset",
                dailyUsageSummary = usageSummary ?: it.dailyUsageSummary,
                lastSkipReason = message,
                lastError = message,
                statusBanner = "Daily AI limit reached — local 5s monitoring continues (resets 00:00 UTC)"
            )
        }
    }

    fun setOverlayActive(active: Boolean) {
        _uiState.update {
            it.copy(
                overlayActive = active,
                analysisPanelExpanded = if (!active) false else it.analysisPanelExpanded
            )
        }
    }

    fun setAnalysisPanelExpanded(expanded: Boolean) {
        _uiState.update { it.copy(analysisPanelExpanded = expanded) }
    }

    fun clearLatestAnalysis() {
        _uiState.update {
            it.copy(
                latestAnalysis = null,
                lastAnalysisTimestamp = "Never",
                lastCloudAnalysisTimestamp = "Never",
                lastSkipReason = null
            )
        }
    }

    private fun formatLocalClock(epochMs: Long): String {
        return runCatching {
            TIME_FORMATTER.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
        }.getOrDefault("Soon")
    }

    private fun formatResultClock(isoOrRaw: String): String {
        return runCatching {
            TIME_FORMATTER.format(Instant.parse(isoOrRaw).atZone(ZoneId.systemDefault()))
        }.getOrDefault(isoOrRaw)
    }

    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
}
