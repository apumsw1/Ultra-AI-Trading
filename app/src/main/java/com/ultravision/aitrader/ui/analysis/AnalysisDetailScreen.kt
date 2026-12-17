package com.ultravision.aitrader.ui.analysis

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ultravision.aitrader.capture.CaptureUiState
import com.ultravision.aitrader.capture.CloudAiStatus
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.TrendDirection
import com.ultravision.aitrader.ui.components.KeyValueRow
import com.ultravision.aitrader.ui.components.Red3DButton
import com.ultravision.aitrader.ui.components.RedGlowCard
import com.ultravision.aitrader.ui.components.SectionTitle
import com.ultravision.aitrader.ui.theme.UltraColors

@Composable
fun AnalysisDetailScreen(
    uiState: CaptureUiState,
    history: List<AnalysisResult>,
    onClearHistory: () -> Unit
) {
    val active = uiState.latestAnalysis ?: history.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Compact Hybrid Local + Smart Cloud Status Block
        val cloudColor = when (uiState.cloudAiStatus) {
            CloudAiStatus.READY -> UltraColors.BullishGreen
            CloudAiStatus.COOLDOWN -> UltraColors.WarningAmber
            CloudAiStatus.DAILY_LIMIT, CloudAiStatus.UNAVAILABLE -> UltraColors.BearishRed
        }
        RedGlowCard(glowing = uiState.localMonitoringActive) {
            SectionTitle("SMART AI PIPELINE STATUS")
            Spacer(modifier = Modifier.height(6.dp))
            KeyValueRow(
                "Local Monitoring",
                if (uiState.localMonitoringActive) "ACTIVE (${uiState.intervalSeconds}s)" else "STOPPED",
                if (uiState.localMonitoringActive) UltraColors.BullishGreen else UltraColors.TextSecondary
            )
            KeyValueRow("Cloud AI", uiState.cloudAiStatus.label, cloudColor)
            KeyValueRow("Last Cloud Analysis", uiState.lastCloudAnalysisTimestamp)
            KeyValueRow("Next Eligible", uiState.nextEligibleCloudTimestamp)
            if (uiState.dailyUsageSummary.isNotBlank()) {
                KeyValueRow("Daily AI Usage", uiState.dailyUsageSummary)
            }
            if (!uiState.lastSkipReason.isNullOrBlank()) {
                KeyValueRow(
                    "Skip / Status",
                    uiState.lastSkipReason,
                    if (uiState.cloudAiStatus == CloudAiStatus.DAILY_LIMIT || uiState.cloudAiStatus == CloudAiStatus.UNAVAILABLE) {
                        UltraColors.WarningAmber
                    } else {
                        UltraColors.TextSecondary
                    }
                )
            }
        }

        if (active == null) {
            RedGlowCard {
                SectionTitle("AI LIVE ANALYSIS")
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "No chart analysis recorded yet. Start a screen-capture session from the Dashboard or Floating Bubble.",
                    color = UltraColors.TextSecondary,
                    fontSize = 13.sp
                )
            }
        } else {
            val trendColor = when (active.trend) {
                TrendDirection.BULLISH -> UltraColors.BullishGreen
                TrendDirection.BEARISH -> UltraColors.BearishRed
                TrendDirection.NEUTRAL -> UltraColors.WarningAmber
            }

            if (active.insufficientInformation) {
                RedGlowCard(glowing = true) {
                    SectionTitle("UNCERTAIN RESULT")
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Insufficient visual information. Ensure the trading chart, price axis, and timeframe are unobstructed and clearly readable.",
                        color = UltraColors.WarningAmber,
                        fontSize = 12.5.sp
                    )
                }
            }

            RedGlowCard(glowing = !active.insufficientInformation) {
                SectionTitle("MARKET OVERVIEW")
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Asset", active.asset)
                KeyValueRow("Timeframe", active.timeframe)
                KeyValueRow("Visible Price", active.currentPrice)
                KeyValueRow("Trend", active.trend.name, trendColor)
                KeyValueRow("Confidence", "${active.confidence}%")
                KeyValueRow("Timestamp", active.timestamp)
            }

            RedGlowCard {
                SectionTitle("AI CHART ANALYSIS")
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Trend Strength", active.trendStrength)
                KeyValueRow("Momentum", active.momentum)
                KeyValueRow("Volatility", active.volatility)
                KeyValueRow(
                    "Support",
                    if (active.support.isEmpty()) "Not readable" else active.support.joinToString(", ")
                )
                KeyValueRow(
                    "Resistance",
                    if (active.resistance.isEmpty()) "Not readable" else active.resistance.joinToString(", ")
                )
                KeyValueRow("Breakout", active.breakoutPossibility)
                KeyValueRow("Pullback", active.pullbackPossibility)
                KeyValueRow(
                    "Candlesticks",
                    if (active.candlestickPatterns.isEmpty()) "None clearly visible" else active.candlestickPatterns.joinToString(", ")
                )
                KeyValueRow("Moving Averages", active.movingAverages)
                KeyValueRow("RSI / MACD", active.rsiMacd)
            }

            RedGlowCard {
                SectionTitle("SCENARIOS & RISK WARNING")
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Bullish Scenario", active.bullishScenario, UltraColors.BullishGreen)
                KeyValueRow("Bearish Scenario", active.bearishScenario, UltraColors.BearishRed)
                KeyValueRow("Invalidation", active.invalidatingConditions)
                KeyValueRow("Risk Warning", active.riskWarning, UltraColors.WarningAmber)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Reasoning: ${active.reasoningSummary}",
                    color = UltraColors.TextPrimary,
                    fontSize = 12.5.sp
                )
            }
        }

        if (history.isNotEmpty()) {
            RedGlowCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SectionTitle("RECENT LOCAL HISTORY (${history.size})")
                }
                Spacer(modifier = Modifier.height(8.dp))
                history.take(10).forEach { item ->
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(
                            text = "${item.asset} · ${item.timeframe} · ${item.trend.name} (${item.confidence}%)",
                            color = UltraColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${item.timestamp} — ${item.reasoningSummary}",
                            color = UltraColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Red3DButton(
                    text = "Clear Local Analysis History",
                    onClick = onClearHistory,
                    secondaryDark = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
