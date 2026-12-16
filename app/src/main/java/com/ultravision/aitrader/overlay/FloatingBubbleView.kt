package com.ultravision.aitrader.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import com.ultravision.aitrader.capture.CaptureUiState
import com.ultravision.aitrader.capture.ConnectionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import kotlin.math.abs

class FloatingBubbleView(
    context: Context,
    private val onTapBubble: () -> Unit,
    private val onTapClose: () -> Unit,
    private val onDragBy: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val sizePx = (74 * density).toInt()

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 15f * density
        setShadowLayer(4f * density, 0f, 2f * density, Color.argb(180, 0, 0, 0))
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 254, 202, 202)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 8.5f * density
    }
    private val statusDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val statusBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#0B0B0F")
    }
    private val closeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#18181F")
    }
    private val closeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = Color.parseColor("#EF4444")
    }
    private val closeXPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
    }

    private var pulsePhase = 0f
    private var uiState: CaptureUiState = CaptureUiState()

    private val pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1800L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulsePhase = it.animatedFraction
            invalidate()
        }
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!pulseAnimator.isStarted) {
            pulseAnimator.start()
        }
    }

    override fun onDetachedFromWindow() {
        pulseAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx, sizePx)
    }

    fun updateState(state: CaptureUiState) {
        this.uiState = state
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = width * 0.36f

        // Animated glowing red outer ring
        val glowAlpha = (90 + (pulsePhase * 115)).toInt().coerceIn(70, 220)
        val glowRadius = radius + (7f + pulsePhase * 4f) * density
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            glowRadius,
            intArrayOf(
                Color.argb(glowAlpha, 239, 68, 68),
                Color.argb((glowAlpha * 0.35f).toInt(), 220, 38, 38),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 0.8f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // 3D Crimson Sphere Body
        spherePaint.shader = RadialGradient(
            cx - radius * 0.3f,
            cy - radius * 0.35f,
            radius * 1.4f,
            intArrayOf(
                Color.parseColor("#FF5A5A"),
                Color.parseColor("#DC2626"),
                Color.parseColor("#7F1D1D"),
                Color.parseColor("#3B0707")
            ),
            floatArrayOf(0f, 0.38f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, spherePaint)

        // Specular 3D top dome gloss
        specularPaint.shader = LinearGradient(
            cx,
            cy - radius,
            cx,
            cy,
            Color.argb(135, 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        canvas.drawOval(
            cx - radius * 0.68f,
            cy - radius * 0.88f,
            cx + radius * 0.68f,
            cy - radius * 0.1f,
            specularPaint
        )

        // Crisp 3D rim highlight
        rimPaint.shader = LinearGradient(
            cx,
            cy - radius,
            cx,
            cy + radius,
            Color.argb(210, 254, 160, 160),
            Color.argb(190, 127, 29, 29),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius - density, rimPaint)

        // Center AI emblem + countdown/status
        val textOffsetY = (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("AI", cx, cy - textOffsetY - (3.5f * density), textPaint)

        val subLabel = when {
            uiState.isAnalyzingNow -> "SCAN"
            uiState.projectionState == ProjectionLifecycle.ACTIVE -> "${uiState.nextAnalysisCountdownSec}s"
            uiState.projectionState == ProjectionLifecycle.PAUSED -> "PAUSE"
            else -> "LIVE"
        }
        canvas.drawText(subLabel, cx, cy + (13f * density), subTextPaint)

        // Live Status Indicator Dot (bottom-right of sphere)
        val dotRadius = 6.2f * density
        val dotX = cx + radius * 0.72f
        val dotY = cy + radius * 0.72f
        statusDotPaint.color = when {
            uiState.isAnalyzingNow -> Color.parseColor("#F59E0B")
            uiState.connectionState == ConnectionState.ERROR -> Color.parseColor("#EF4444")
            uiState.projectionState == ProjectionLifecycle.ACTIVE -> Color.parseColor("#22C55E")
            uiState.projectionState == ProjectionLifecycle.PAUSED -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#9CA3AF")
        }
        canvas.drawCircle(dotX, dotY, dotRadius, statusDotPaint)
        canvas.drawCircle(dotX, dotY, dotRadius, statusBorderPaint)

        // Visible Close / Stop Mini-Button (top-right corner)
        val closeR = 9f * density
        val closeX = cx + radius * 0.78f
        val closeY = cy - radius * 0.78f
        canvas.drawCircle(closeX, closeY, closeR, closeBgPaint)
        canvas.drawCircle(closeX, closeY, closeR, closeBorderPaint)
        val crossOffset = 3.2f * density
        canvas.drawLine(
            closeX - crossOffset,
            closeY - crossOffset,
            closeX + crossOffset,
            closeY + crossOffset,
            closeXPaint
        )
        canvas.drawLine(
            closeX + crossOffset,
            closeY - crossOffset,
            closeX - crossOffset,
            closeY + crossOffset,
            closeXPaint
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastRawX).toInt()
                val dy = (event.rawY - lastRawY).toInt()
                val totalMove = abs(event.rawX - downRawX) + abs(event.rawY - downRawY)
                if (totalMove > 10 * density) {
                    isDragging = true
                }
                if (isDragging && (dx != 0 || dy != 0)) {
                    onDragBy(dx, dy)
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    onDragEnd()
                } else {
                    val cx = width / 2f
                    val cy = height / 2f
                    val radius = width * 0.36f
                    val closeX = cx + radius * 0.78f
                    val closeY = cy - radius * 0.78f
                    val hitClose =
                        abs(event.x - closeX) <= 15f * density && abs(event.y - closeY) <= 15f * density
                    if (hitClose) {
                        onTapClose()
                    } else {
                        performClick()
                        onTapBubble()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }
}
