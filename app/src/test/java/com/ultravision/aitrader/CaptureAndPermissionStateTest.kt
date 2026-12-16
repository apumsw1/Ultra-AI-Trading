package com.ultravision.aitrader

import com.ultravision.aitrader.capture.CaptureSessionState
import com.ultravision.aitrader.capture.ConnectionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import com.ultravision.aitrader.models.AnalysisResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CaptureAndPermissionStateTest {

    @Before
    fun reset() {
        CaptureSessionState.setIdle()
        CaptureSessionState.setOverlayActive(false)
        CaptureSessionState.clearLatestAnalysis()
    }

    @Test
    fun `permission denial transitions state cleanly with user message`() {
        CaptureSessionState.setAwaitingPermission()
        assertEquals(ProjectionLifecycle.AWAITING_PERMISSION, CaptureSessionState.uiState.value.projectionState)

        CaptureSessionState.setPermissionDenied("Overlay permission denied")
        val state = CaptureSessionState.uiState.value
        assertEquals(ProjectionLifecycle.ERROR, state.projectionState)
        assertEquals(ConnectionState.DISCONNECTED, state.connectionState)
        assertEquals("Overlay permission denied", state.lastError)
    }

    @Test
    fun `projection revocation terminates active session and clears analyzing flag`() {
        CaptureSessionState.setActive(5)
        CaptureSessionState.setAnalyzing(true)
        assertTrue(CaptureSessionState.uiState.value.isAnalyzingNow)

        CaptureSessionState.setRevoked()
        val state = CaptureSessionState.uiState.value
        assertEquals(ProjectionLifecycle.REVOKED, state.projectionState)
        assertFalse(state.isAnalyzingNow)
        assertEquals(ConnectionState.DISCONNECTED, state.connectionState)
    }

    @Test
    fun `overlay and analysis state transitions update UI state`() {
        CaptureSessionState.setOverlayActive(true)
        CaptureSessionState.setAnalysisPanelExpanded(true)
        assertTrue(CaptureSessionState.uiState.value.overlayActive)
        assertTrue(CaptureSessionState.uiState.value.analysisPanelExpanded)

        val result = AnalysisResult.insufficient("2026-12-16T23:20:00Z")
        CaptureSessionState.onAnalysisSuccess(result)

        val updated = CaptureSessionState.uiState.value
        assertNotNull(updated.latestAnalysis)
        assertEquals(ConnectionState.CONNECTED, updated.connectionState)
        assertEquals("Insufficient visual information.", updated.statusBanner)

        CaptureSessionState.setOverlayActive(false)
        assertFalse(CaptureSessionState.uiState.value.analysisPanelExpanded)
    }
}
