package com.ultravision.aitrader.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ultravision.aitrader.capture.CaptureUiState
import com.ultravision.aitrader.capture.ConnectionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import com.ultravision.aitrader.models.TrendDirection
import com.ultravision.aitrader.ui.components.AnimatedAiStatusIndicator
import com.ultravision.aitrader.ui.components.KeyValueRow
import com.ultravision.aitrader.ui.components.Red3DButton
import com.ultravision.aitrader.ui.components.RedGlowCard
import com.ultravision.aitrader.ui.components.SectionTitle
import com.ultravision.aitrader.ui.theme.UltraColors

@Composable
fun DashboardScreen(
    uiState: CaptureUiState,
    hasOverlayPermission: Boolean,
    intervalSeconds: Int,
    onRequestOverlayPermission: () -> Unit,
    onToggleBubble: () -> Unit,
    onStartCapture: () -> Unit,
    onPauseResumeCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onManualAnalyze: () -> Unit,
    onOpenFullAnalysis: () -> Unit
) {
    val isSessionRunning =
        uiState.projectionState == ProjectionLifecycle.ACTIVE ||
            uiState.projectionState == ProjectionLifecycle.PAUSED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand & Live Status Header
        RedGlowCard(glowing = isSessionRunning) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ULTRA AI TRADER",
                        color = UltraColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Visual Chart Assistant · Manual Control Only",
                        color = UltraColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                val indicatorColor = when {
                    uiState.isAnalyzingNow -> UltraColors.WarningAmber
                    uiState.connectionState == ConnectionState.ERROR -> UltraColors.BearishRed
                    uiState.projectionState == ProjectionLifecycle.ACTIVE -> UltraColors.BullishGreen
                    uiState.projectionState == ProjectionLifecycle.PAUSED -> UltraColors.WarningAmber
                    else -> UltraColors.TextSecondary
                }
                val indicatorLabel = when {
                    uiState.isAnalyzingNow -> "ANALYZING"
                    uiState.projectionState == ProjectionLifecycle.ACTIVE -> "LIVE ${uiState.nextAnalysisCountdownSec}s"
                    uiState.projectionState == ProjectionLifecycle.PAUSED -> "PAUSED"
                    else -> "IDLE"
                }
                AnimatedAiStatusIndicator(
                    label = indicatorLabel,
                    active = isSessionRunning,
                    color = indicatorColor
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = uiState.statusBanner,
                color = if (uiState.lastError != null) UltraColors.BearishRed else UltraColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            KeyValueRow("Local Monitor", "${intervalSeconds}s (independent of cloud)")
            KeyValueRow(
                "Cloud AI",
                "${uiState.cloudAiStatus.label} · Next: ${uiState.nextEligibleCloudTimestamp}",
                valueColor = when (uiState.cloudAiStatus) {
                    com.ultravision.aitrader.capture.CloudAiStatus.READY -> UltraColors.BullishGreen
                    com.ultravision.aitrader.capture.CloudAiStatus.COOLDOWN -> UltraColors.WarningAmber
                    else -> UltraColors.BearishRed
                }
            )
            KeyValueRow("Last Cloud Analysis", uiState.lastCloudAnalysisTimestamp)
            KeyValueRow(
                "Overlay Bubble",
                if (uiState.overlayActive) "Visible over apps" else "Stopped",
                valueColor = if (uiState.overlayActive) UltraColors.BullishGreen else UltraColors.TextSecondary
            )
        }

        // Permissions & Floating Bubble Controls
        RedGlowCard {
            SectionTitle("FLOATING AI BUBBLE & OVERLAY")
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (hasOverlayPermission) {
                    "Display-over-apps permission is granted. Launch the movable red 3D bubble before switching to your trading chart app."
                } else {
                    "Overlay permission is required to float the AI bubble above trading apps. Grant permission in Android settings."
                },
                color = UltraColors.TextSecondary,
                fontSize = 12.5.sp
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (!hasOverlayPermission) {
                Red3DButton(
                    text = "Grant Overlay Permission",
                    onClick = onRequestOverlayPermission,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Red3DButton(
                    text = if (uiState.overlayActive) "Stop Floating Bubble" else "Launch Floating Bubble",
                    onClick = onToggleBubble,
                    secondaryDark = uiState.overlayActive,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Screen Capture & 5s AI Pipeline Controls
        RedGlowCard(glowing = uiState.projectionState == ProjectionLifecycle.ACTIVE) {
            SectionTitle("SCREEN CAPTURE & 5-SECOND AI PIPELINE")
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Screen frames are only captured after explicit Android system consent and are never stored on disk by default.",
                color = UltraColors.TextSecondary,
                fontSize = 12.5.sp
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (!isSessionRunning) {
                Red3DButton(
                    text = "Start Screen Analysis (${intervalSeconds}s)",
                    onClick = onStartCapture,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Red3DButton(
                        text = if (uiState.projectionState == ProjectionLifecycle.PAUSED) "Resume" else "Pause",
                        onClick = onPauseResumeCapture,
                        modifier = Modifier.weight(1f)
                    )
                    Red3DButton(
                        text = "Analyze Now",
                        onClick = onManualAnalyze,
                        enabled = !uiState.isAnalyzingNow,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Red3DButton(
                    text = "Stop Screen Capture Session",
                    onClick = onStopCapture,
                    secondaryDark = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Latest Analysis Preview Card
        RedGlowCard {
            SectionTitle("LATEST CHART OBSERVATION")
            Spacer(modifier = Modifier.height(8.dp))
            val latest = uiState.latestAnalysis
            if (latest == null) {
                Text(
                    text = "No analysis captured yet. Start screen analysis and open a trading chart to inspect price structure, levels, and risk warnings.",
                    color = UltraColors.TextSecondary,
                    fontSize = 12.5.sp
                )
            } else {
                val trendColor = when (latest.trend) {
                    TrendDirection.BULLISH -> UltraColors.BullishGreen
                    TrendDirection.BEARISH -> UltraColors.BearishRed
                    TrendDirection.NEUTRAL -> UltraColors.WarningAmber
                }
                KeyValueRow("Asset / TF", "${latest.asset} · ${latest.timeframe}")
                KeyValueRow("Price", latest.currentPrice)
                KeyValueRow("Trend", "${latest.trend.name} (${latest.confidence}%)", trendColor)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = latest.reasoningSummary,
                    color = UltraColors.TextPrimary,
                    fontSize = 12.5.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Red3DButton(
                    text = "Open Full Analysis Report",
                    onClick = onOpenFullAnalysis,
                    secondaryDark = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Strict Safety Guarantee
        RedGlowCard {
            SectionTitle("TRADING CONTROL GUARANTEE")
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "ULTRA AI TRADER is strictly read-only visual analysis. It never clicks BUY, SELL, CLOSE, or CONFIRM, and never places orders or modifies another app.",
                color = UltraColors.TextSecondary,
                fontSize = 12.sp
            )
        }
    }
}
