package com.ultravision.aitrader.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.ultravision.aitrader.MainActivity
import com.ultravision.aitrader.R
import com.ultravision.aitrader.analysis.ScreenAnalysisService
import com.ultravision.aitrader.capture.CaptureSessionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import com.ultravision.aitrader.capture.ProjectionPermissionActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class FloatingBubbleService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private var bubbleView: FloatingBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var analysisOverlayManager: AnalysisOverlayManager? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        if (!Settings.canDrawOverlays(this)) {
            CaptureSessionState.setPermissionDenied(
                "Overlay permission denied. Grant 'Display over other apps' to show the AI bubble."
            )
            CaptureSessionState.setOverlayActive(false)
            stopSelf()
            return
        }

        startForegroundOverlay()
        attachBubble()

        analysisOverlayManager = AnalysisOverlayManager(
            context = this,
            windowManager = windowManager,
            onMinimize = {
                CaptureSessionState.setAnalysisPanelExpanded(false)
                analysisOverlayManager?.hide()
            },
            onPauseResume = {
                val state = CaptureSessionState.uiState.value
                when (state.projectionState) {
                    ProjectionLifecycle.ACTIVE ->
                        ScreenAnalysisService.sendAction(this, ScreenAnalysisService.ACTION_PAUSE)
                    ProjectionLifecycle.PAUSED ->
                        ScreenAnalysisService.sendAction(this, ScreenAnalysisService.ACTION_RESUME)
                    else -> ProjectionPermissionActivity.launch(this)
                }
            },
            onManualAnalyze = {
                val state = CaptureSessionState.uiState.value
                if (state.projectionState == ProjectionLifecycle.ACTIVE ||
                    state.projectionState == ProjectionLifecycle.PAUSED
                ) {
                    ScreenAnalysisService.sendAction(this, ScreenAnalysisService.ACTION_MANUAL_ANALYZE)
                } else {
                    ProjectionPermissionActivity.launch(this)
                }
            },
            onStopSession = {
                ScreenAnalysisService.sendAction(this, ScreenAnalysisService.ACTION_STOP)
                stopOverlayAndSelf()
            }
        )

        CaptureSessionState.setOverlayActive(true)

        serviceScope.launch {
            CaptureSessionState.uiState.collectLatest { state ->
                bubbleView?.updateState(state)
                if (state.analysisPanelExpanded) {
                    analysisOverlayManager?.show(state)
                } else {
                    analysisOverlayManager?.hide()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_BUBBLE) {
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun attachBubble() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * resources.displayMetrics.density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.25f).toInt()
        }

        val view = FloatingBubbleView(
            context = this,
            onTapBubble = {
                val current = CaptureSessionState.uiState.value.analysisPanelExpanded
                CaptureSessionState.setAnalysisPanelExpanded(!current)
            },
            onTapClose = {
                ScreenAnalysisService.sendAction(this, ScreenAnalysisService.ACTION_STOP)
                stopOverlayAndSelf()
            },
            onDragBy = { dx, dy ->
                val p = bubbleParams ?: return@FloatingBubbleView
                p.x += dx
                p.y += dy
                runCatching { windowManager.updateViewLayout(bubbleView, p) }
            },
            onDragEnd = {
                snapBubbleToEdge()
            }
        )

        bubbleParams = params
        bubbleView = view
        windowManager.addView(view, params)
    }

    private fun snapBubbleToEdge() {
        val params = bubbleParams ?: return
        val view = bubbleView ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val bubbleWidth = view.width.coerceAtLeast(1)
        val margin = (10 * resources.displayMetrics.density).toInt()

        params.x = if (params.x + bubbleWidth / 2 < screenWidth / 2) {
            margin
        } else {
            (screenWidth - bubbleWidth - margin).coerceAtLeast(margin)
        }
        params.y = params.y.coerceIn(margin, (screenHeight - bubbleWidth - margin).coerceAtLeast(margin))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun startForegroundOverlay() {
        val openIntent = PendingIntent.getActivity(
            this,
            200,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val closeIntent = PendingIntent.getService(
            this,
            201,
            Intent(this, FloatingBubbleService::class.java).apply { action = ACTION_STOP_BUBBLE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("ULTRA AI TRADER — Bubble Active")
            .setContentText("Tap floating bubble to open analysis panel. No auto-trading.")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_notification, "Close Bubble", closeIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopOverlayAndSelf() {
        analysisOverlayManager?.hide()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        CaptureSessionState.setOverlayActive(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_overlay),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the floating ULTRA AI TRADER bubble available over trading apps."
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        analysisOverlayManager?.hide()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        CaptureSessionState.setOverlayActive(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "ultra_ai_overlay_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_STOP_BUBBLE = "com.ultravision.aitrader.action.STOP_BUBBLE"

        fun start(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java).apply {
                action = ACTION_STOP_BUBBLE
            }
            context.startService(intent)
        }
    }
}
