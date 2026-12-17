package com.ultravision.aitrader.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ultravision.aitrader.capture.CaptureUiState
import com.ultravision.aitrader.capture.ConnectionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.TrendDirection

class AnalysisOverlayManager(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onMinimize: () -> Unit,
    private val onPauseResume: () -> Unit,
    private val onManualAnalyze: () -> Unit,
    private val onStopSession: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private var panelRoot: LinearLayout? = null

    private lateinit var connectionStatusText: TextView
    private lateinit var lastUpdatedHeaderText: TextView
    private lateinit var assetText: TextView
    private lateinit var timeframeText: TextView
    private lateinit var priceText: TextView
    private lateinit var trendText: TextView
    private lateinit var uncertainBanner: TextView

    private lateinit var trendStrengthText: TextView
    private lateinit var supportText: TextView
    private lateinit var resistanceText: TextView
    private lateinit var breakoutText: TextView
    private lateinit var pullbackText: TextView
    private lateinit var candlesticksText: TextView
    private lateinit var indicatorsText: TextView

    private lateinit var bullishScenarioText: TextView
    private lateinit var bearishScenarioText: TextView
    private lateinit var invalidationText: TextView
    private lateinit var riskWarningText: TextView
    private lateinit var confidenceText: TextView
    private lateinit var reasoningText: TextView

    private lateinit var footerMetaText: TextView
    private lateinit var pauseResumeBtn: Button
    private lateinit var manualAnalyzeBtn: Button

    fun isShowing(): Boolean = panelRoot != null

    fun show(state: CaptureUiState) {
        if (panelRoot == null) {
            val view = buildPanelView()
            val screenWidth = context.resources.displayMetrics.widthPixels
            val screenHeight = context.resources.displayMetrics.heightPixels
            val width = (screenWidth * 0.92f).toInt().coerceAtMost((420 * density).toInt())
            val maxHeight = (screenHeight * 0.72f).toInt()

            val params = WindowManager.LayoutParams(
                width,
                maxHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            panelRoot = view
            windowManager.addView(view, params)
        }
        update(state)
    }

    fun hide() {
        panelRoot?.let { view ->
            runCatching { windowManager.removeView(view) }
            panelRoot = null
        }
    }

    fun update(state: CaptureUiState) {
        if (panelRoot == null) return

        connectionStatusText.text = when {
            state.isAnalyzingNow -> "ANALYZING..."
            state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.DAILY_LIMIT -> "DAILY LIMIT"
            state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.COOLDOWN -> "COOLDOWN ${state.nextEligibleCloudCountdownSec}s"
            state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.UNAVAILABLE -> "CLOUD OFFLINE"
            state.connectionState == ConnectionState.CONNECTED -> "CLOUD READY"
            state.localMonitoringActive -> "LOCAL ACTIVE"
            else -> "STOPPED"
        }
        connectionStatusText.setTextColor(
            when {
                state.isAnalyzingNow -> Color.parseColor("#FBBF24")
                state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.COOLDOWN -> Color.parseColor("#FBBF24")
                state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.DAILY_LIMIT ||
                    state.cloudAiStatus == com.ultravision.aitrader.capture.CloudAiStatus.UNAVAILABLE -> Color.parseColor("#F87171")
                state.connectionState == ConnectionState.CONNECTED || state.localMonitoringActive -> Color.parseColor("#4ADE80")
                else -> Color.parseColor("#9CA3AF")
            }
        )

        val localStatus = if (state.localMonitoringActive) "ACTIVE" else "STOPPED"
        val skipPart = state.lastSkipReason?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        lastUpdatedHeaderText.text =
            "Local: $localStatus | Cloud: ${state.lastCloudAnalysisTimestamp} | Next: ${state.nextEligibleCloudTimestamp}"
        footerMetaText.text =
            "Usage: ${state.dailyUsageSummary}$skipPart"

        pauseResumeBtn.text = when (state.projectionState) {
            ProjectionLifecycle.PAUSED -> "Resume"
            ProjectionLifecycle.ACTIVE -> "Pause"
            else -> "Start"
        }

        manualAnalyzeBtn.isEnabled = !state.isAnalyzingNow
        manualAnalyzeBtn.alpha = if (state.isAnalyzingNow) 0.55f else 1f

        val result = state.latestAnalysis
        if (result == null) {
            uncertainBanner.visibility = View.VISIBLE
            uncertainBanner.text = state.lastError ?: state.statusBanner
            assetText.text = "—"
            timeframeText.text = "—"
            priceText.text = "—"
            trendText.text = "NEUTRAL"
            trendText.setTextColor(Color.parseColor("#E5E7EB"))
            trendStrengthText.text = "Awaiting first 5s capture"
            supportText.text = "—"
            resistanceText.text = "—"
            breakoutText.text = "—"
            pullbackText.text = "—"
            candlesticksText.text = "—"
            indicatorsText.text = "—"
            bullishScenarioText.text = "Start capture or tap Analyze to inspect visible chart."
            bearishScenarioText.text = "No automatic trades or clicks are ever executed."
            invalidationText.text = "—"
            riskWarningText.text = "User retains 100% control over all trading decisions."
            confidenceText.text = "Confidence: —"
            reasoningText.text = state.statusBanner
            return
        }

        renderAnalysisResult(result, state.lastError)
    }

    private fun renderAnalysisResult(result: AnalysisResult, lastError: String?) {
        val showUncertain = result.insufficientInformation || !lastError.isNullOrBlank()
        uncertainBanner.visibility = if (showUncertain) View.VISIBLE else View.GONE
        if (showUncertain) {
            uncertainBanner.text = lastError
                ?: "Uncertain Result — Insufficient visual information. Verify chart visibility."
        }

        assetText.text = result.asset
        timeframeText.text = result.timeframe
        priceText.text = result.currentPrice

        trendText.text = result.trend.name
        trendText.setTextColor(
            when (result.trend) {
                TrendDirection.BULLISH -> Color.parseColor("#4ADE80")
                TrendDirection.BEARISH -> Color.parseColor("#F87171")
                TrendDirection.NEUTRAL -> Color.parseColor("#FBBF24")
            }
        )

        trendStrengthText.text = "Strength: ${result.trendStrength}  |  Momentum: ${result.momentum}  |  Vol: ${result.volatility}"
        supportText.text = if (result.support.isEmpty()) "Not readable" else result.support.joinToString(", ")
        resistanceText.text = if (result.resistance.isEmpty()) "Not readable" else result.resistance.joinToString(", ")
        breakoutText.text = result.breakoutPossibility
        pullbackText.text = result.pullbackPossibility
        candlesticksText.text =
            if (result.candlestickPatterns.isEmpty()) {
                result.observations.joinToString(" • ").ifBlank { "None clearly identified" }
            } else {
                result.candlestickPatterns.joinToString(", ")
            }
        indicatorsText.text = "MA: ${result.movingAverages}  |  RSI/MACD: ${result.rsiMacd}"

        bullishScenarioText.text = result.bullishScenario
        bearishScenarioText.text = result.bearishScenario
        invalidationText.text = result.invalidatingConditions
        riskWarningText.text = result.riskWarning
        confidenceText.text = "Confidence: ${result.confidence}%  (${result.timestamp})"
        reasoningText.text = result.reasoningSummary
    }

    private fun buildPanelView(): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F514141B"), Color.parseColor("#F709090D"))
            ).apply {
                cornerRadius = 20 * density
                setStroke((1.5f * density).toInt(), Color.parseColor("#CCDC2626"))
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            elevation = 16 * density
        }

        // HEADER
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = "ULTRA AI TRADER"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        })
        titleCol.addView(TextView(context).apply {
            text = "AI LIVE ANALYSIS"
            setTextColor(Color.parseColor("#F87171"))
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        })
        lastUpdatedHeaderText = TextView(context).apply {
            text = "Updated: Never"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 10.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(lastUpdatedHeaderText)
        header.addView(titleCol)

        connectionStatusText = TextView(context).apply {
            text = "READY"
            textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = 8 * density
                setColor(Color.parseColor("#1D1D26"))
                setStroke(dp(1), Color.parseColor("#451A1A"))
            }
        }
        header.addView(connectionStatusText)

        val minBtn = createRed3DButton("—", compact = true).apply {
            setOnClickListener { onMinimize() }
        }
        val minLp = LinearLayout.LayoutParams(dp(36), dp(34)).apply { leftMargin = dp(6) }
        header.addView(minBtn, minLp)

        root.addView(header)

        // SCROLLABLE BODY
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isVerticalScrollBarEnabled = true
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        uncertainBanner = TextView(context).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#FDE68A"))
            textSize = 11.5f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = 10 * density
                setColor(Color.parseColor("#2A1B0E"))
                setStroke(dp(1), Color.parseColor("#D97706"))
            }
        }
        body.addView(uncertainBanner, verticalMargin(bottom = dp(8)))

        // MARKET OVERVIEW CARD
        val marketCard = createSectionCard("MARKET OVERVIEW")
        val marketGrid = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        assetText = addMetricCell(marketGrid, "ASSET")
        timeframeText = addMetricCell(marketGrid, "TIMEFRAME")
        priceText = addMetricCell(marketGrid, "PRICE")
        trendText = addMetricCell(marketGrid, "TREND")
        marketCard.addView(marketGrid)
        body.addView(marketCard, verticalMargin(bottom = dp(8)))

        // AI ANALYSIS CARD
        val analysisCard = createSectionCard("AI ANALYSIS")
        trendStrengthText = addLabeledLine(analysisCard, "Structure")
        supportText = addLabeledLine(analysisCard, "Support")
        resistanceText = addLabeledLine(analysisCard, "Resistance")
        breakoutText = addLabeledLine(analysisCard, "Breakout")
        pullbackText = addLabeledLine(analysisCard, "Pullback")
        candlesticksText = addLabeledLine(analysisCard, "Candlesticks")
        indicatorsText = addLabeledLine(analysisCard, "Indicators")
        body.addView(analysisCard, verticalMargin(bottom = dp(8)))

        // SCENARIO PANEL CARD
        val scenarioCard = createSectionCard("SCENARIO PANEL & RISK")
        bullishScenarioText = addLabeledLine(scenarioCard, "Bullish Case")
        bearishScenarioText = addLabeledLine(scenarioCard, "Bearish Case")
        invalidationText = addLabeledLine(scenarioCard, "Invalidation")
        riskWarningText = addLabeledLine(scenarioCard, "Risk Warning")
        confidenceText = addLabeledLine(scenarioCard, "Confidence")
        reasoningText = addLabeledLine(scenarioCard, "Summary")
        body.addView(scenarioCard, verticalMargin(bottom = dp(4)))

        scroll.addView(body)
        root.addView(scroll)

        // FOOTER
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        footerMetaText = TextView(context).apply {
            text = "Last: Never  |  Next: 5s"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        footer.addView(footerMetaText, verticalMargin(bottom = dp(8)))

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        pauseResumeBtn = createRed3DButton("Pause").apply {
            setOnClickListener { onPauseResume() }
        }
        manualAnalyzeBtn = createRed3DButton("Analyze Now").apply {
            setOnClickListener { onManualAnalyze() }
        }
        val stopBtn = createRed3DButton("Stop", destructiveDark = true).apply {
            setOnClickListener { onStopSession() }
        }

        btnRow.addView(pauseResumeBtn, LinearLayout.LayoutParams(0, dp(40), 1f))
        btnRow.addView(manualAnalyzeBtn, LinearLayout.LayoutParams(0, dp(40), 1.15f).apply { leftMargin = dp(6) })
        btnRow.addView(stopBtn, LinearLayout.LayoutParams(0, dp(40), 0.8f).apply { leftMargin = dp(6) })
        footer.addView(btnRow)

        root.addView(footer)
        return root
    }

    private fun createSectionCard(title: String): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(Color.parseColor("#171720"))
                setStroke(dp(1), Color.parseColor("#3B1518"))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(TextView(context).apply {
                text = title
                setTextColor(Color.parseColor("#F87171"))
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }, verticalMargin(bottom = dp(6)))
        }
    }

    private fun addMetricCell(parent: LinearLayout, label: String): TextView {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 9.5f
        })
        val valueView = TextView(context).apply {
            text = "—"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(valueView)
        parent.addView(col)
        return valueView
    }

    private fun addLabeledLine(parent: LinearLayout, label: String): TextView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 10f
        })
        val value = TextView(context).apply {
            text = "—"
            setTextColor(Color.parseColor("#F3F4F6"))
            textSize = 12f
        }
        row.addView(value)
        parent.addView(row, verticalMargin(bottom = dp(5)))
        return value
    }

    private fun createRed3DButton(
        title: String,
        compact: Boolean = false,
        destructiveDark: Boolean = false
    ): Button {
        val colors = if (destructiveDark) {
            intArrayOf(Color.parseColor("#451313"), Color.parseColor("#240A0A"))
        } else {
            intArrayOf(Color.parseColor("#EF4444"), Color.parseColor("#B91C1C"))
        }
        return Button(context).apply {
            text = title
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = if (compact) 13f else 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
                cornerRadius = 10 * density
                setStroke(dp(1), Color.parseColor("#F87171"))
            }
            elevation = 6 * density
        }
    }

    private fun verticalMargin(bottom: Int = 0): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = bottom
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
