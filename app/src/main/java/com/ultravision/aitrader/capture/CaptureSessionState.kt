package com.ultravision.aitrader.capture

import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.settings.AppSettingsData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

data class CaptureUiState(
    val projectionState: ProjectionLifecycle = ProjectionLifecycle.IDLE,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val overlayActive: Boolean = false,
    val analysisPanelExpanded: Boolean = false,
    val isAnalyzingNow: Boolean = false,
    val intervalSeconds: Int = AppSettingsData.DEFAULT_INTERVAL_SECONDS,
    val nextAnalysisCountdownSec: Int = AppSettingsData.DEFAULT_INTERVAL_SECONDS,
    val lastAnalysisTimestamp: String = "Never",
    val statusBanner: String = "Idle — Screen capture inactive",
    val lastError: String? = null,
    val latestAnalysis: AnalysisResult? = null
)

object CaptureSessionState {
    private val _uiState = MutableStateFlow(CaptureUiState())
    val uiState: StateFlow<CaptureUiState> = _uiState.asStateFlow()

    fun setAwaitingPermission() {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.AWAITING_PERMISSION,
                statusBanner = "Waiting for system screen-sharing consent...",
                lastError = null
            )
        }
    }

    fun setActive(intervalSeconds: Int) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ACTIVE,
                connectionState = ConnectionState.READY,
                intervalSeconds = intervalSeconds,
                nextAnalysisCountdownSec = intervalSeconds,
                statusBanner = "Live capture active (${intervalSeconds}s interval)",
                lastError = null
            )
        }
    }

    fun setPaused() {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.PAUSED,
                isAnalyzingNow = false,
                statusBanner = "Analysis paused by user"
            )
        }
    }

    fun setResumed(intervalSeconds: Int) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ACTIVE,
                intervalSeconds = intervalSeconds,
                nextAnalysisCountdownSec = intervalSeconds,
                statusBanner = "Analysis resumed (${intervalSeconds}s interval)",
                lastError = null
            )
        }
    }

    fun setRevoked(reason: String = "Screen projection stopped or revoked by Android system") {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.REVOKED,
                isAnalyzingNow = false,
                connectionState = ConnectionState.DISCONNECTED,
                statusBanner = reason
            )
        }
    }

    fun setIdle() {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.IDLE,
                isAnalyzingNow = false,
                connectionState = ConnectionState.DISCONNECTED,
                statusBanner = "Idle — Screen capture stopped",
                lastError = null
            )
        }
    }

    fun setPermissionDenied(message: String) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.ERROR,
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
                statusBanner = if (analyzing) "Analyzing visible screen chart..." else it.statusBanner
            )
        }
    }

    fun updateCountdown(secondsRemaining: Int) {
        _uiState.update { it.copy(nextAnalysisCountdownSec = secondsRemaining.coerceAtLeast(0)) }
    }

    fun updateInterval(intervalSeconds: Int) {
        _uiState.update { it.copy(intervalSeconds = intervalSeconds) }
    }

    fun onAnalysisSuccess(result: AnalysisResult) {
        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.CONNECTED,
                latestAnalysis = result,
                lastAnalysisTimestamp = result.timestamp,
                lastError = null,
                statusBanner = if (result.insufficientInformation) {
                    "Insufficient visual information."
                } else {
                    "${result.asset} · ${result.trend.name} (${result.confidence}%)"
                }
            )
        }
    }

    fun onAnalysisSkipped(reason: String) {
        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                statusBanner = reason
            )
        }
    }

    fun onAnalysisFailure(errorMessage: String) {
        _uiState.update {
            it.copy(
                isAnalyzingNow = false,
                connectionState = ConnectionState.ERROR,
                lastError = errorMessage,
                statusBanner = "Analysis error: $errorMessage"
            )
        }
    }

    fun onQuotaExhausted(message: String) {
        _uiState.update {
            it.copy(
                projectionState = ProjectionLifecycle.PAUSED,
                isAnalyzingNow = false,
                connectionState = ConnectionState.ERROR,
                lastError = message,
                statusBanner = "Free quota exhausted — analysis paused until 00:00 UTC reset"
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
                lastAnalysisTimestamp = "Never"
            )
        }
    }
}
