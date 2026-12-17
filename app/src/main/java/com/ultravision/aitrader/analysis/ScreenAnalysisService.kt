package com.ultravision.aitrader.analysis

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ultravision.aitrader.BuildConfig
import com.ultravision.aitrader.MainActivity
import com.ultravision.aitrader.R
import com.ultravision.aitrader.capture.CaptureSessionState
import com.ultravision.aitrader.capture.ScreenCaptureManager
import com.ultravision.aitrader.network.AnalysisRepository
import com.ultravision.aitrader.network.ApiClient
import com.ultravision.aitrader.security.SecureConfigStore
import com.ultravision.aitrader.settings.AppSettings
import com.ultravision.aitrader.settings.AppSettingsData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ScreenAnalysisService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var appSettings: AppSettings
    private lateinit var secureStore: SecureConfigStore
    private lateinit var repository: AnalysisRepository
    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var chartDetector: ChartDetectionManager
    private lateinit var budgetTracker: CloudBudgetTracker
    private lateinit var analysisEngine: ScreenAnalysisEngine
    private var scheduler: AnalysisScheduler? = null

    @Volatile
    private var cachedSettings: AppSettingsData = AppSettingsData()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        appSettings = AppSettings(this)
        secureStore = SecureConfigStore(this)
        repository = AnalysisRepository(
            apiProvider = { url ->
                ApiClient.create(url) { secureStore.getAppAuthToken() }
            }
        )
        chartDetector = ChartDetectionManager()
        budgetTracker = CloudBudgetTracker()
        captureManager = ScreenCaptureManager(this) {
            serviceScope.launch {
                scheduler?.stop()
                analysisEngine.cancelActiveRequest()
                CaptureSessionState.setRevoked()
                stopSelf()
            }
        }

        analysisEngine = ScreenAnalysisEngine(
            captureFrame = {
                val frame = captureManager.captureCompressedFrame() ?: return@ScreenAnalysisEngine null
                try {
                    val detection = chartDetector.inspectFrame(frame.bitmap, frame.jpegBytes)
                    PreparedScreenFrame(
                        jpegBytes = frame.jpegBytes,
                        width = frame.width,
                        height = frame.height,
                        detection = detection
                    )
                } finally {
                    frame.bitmap.recycle()
                }
            },
            submitAnalysis = { payload ->
                val url = cachedSettings.backendBaseUrl.ifBlank {
                    appSettings.getCurrentSettings().backendBaseUrl
                }
                repository.submitFrameForAnalysis(url, payload)
            },
            clientVersion = BuildConfig.VERSION_NAME,
            budgetTracker = budgetTracker,
            configProvider = {
                val current = appSettings.getCurrentSettings()
                SmartCloudConfig(
                    cloudCooldownSeconds = current.cloudCooldownSeconds,
                    periodicCloudIntervalSeconds = current.periodicCloudIntervalSeconds,
                    visualChangeThresholdPct = current.visualChangeThresholdPct
                )
            },
            isWorkerUrlValid = {
                val url = cachedSettings.backendBaseUrl.ifBlank {
                    appSettings.getCurrentSettings().backendBaseUrl
                }
                AppSettings.isValidWorkerUrl(url)
            }
        )

        serviceScope.launch {
            appSettings.settingsFlow.collectLatest { settings ->
                cachedSettings = settings
                scheduler?.updateInterval(settings.analysisIntervalSeconds)
                CaptureSessionState.updateInterval(
                    intervalSeconds = settings.analysisIntervalSeconds,
                    cloudCooldownSeconds = settings.cloudCooldownSeconds
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    CaptureSessionState.setPermissionDenied("Missing screen capture consent data.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundWithType("Local 5s chart monitor active")
                val started = captureManager.startSession(resultCode, resultData)
                if (!started) {
                    CaptureSessionState.setPermissionDenied("Unable to initialize MediaProjection session.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                serviceScope.launch {
                    val settings = appSettings.getCurrentSettings()
                    cachedSettings = settings
                    CaptureSessionState.setActive(settings.analysisIntervalSeconds)
                    val health = repository.testConnection(settings.backendBaseUrl)
                    CaptureSessionState.onHealthCheckResult(health)
                    startScheduler(settings.analysisIntervalSeconds)
                }
            }

            ACTION_PAUSE -> {
                scheduler?.pause()
                CaptureSessionState.setPaused()
                updateNotification("Screen monitoring paused")
            }

            ACTION_RESUME -> {
                scheduler?.resume()
                serviceScope.launch {
                    val interval = appSettings.getCurrentSettings().analysisIntervalSeconds
                    CaptureSessionState.setResumed(interval)
                    updateNotification("Local chart monitoring active (${interval}s)")
                }
            }

            ACTION_MANUAL_ANALYZE -> {
                scheduler?.triggerManualNow()
            }

            ACTION_STOP -> {
                shutdownSession()
            }
        }
        return START_NOT_STICKY
    }

    private fun startScheduler(intervalSeconds: Int) {
        scheduler?.stop()
        scheduler = AnalysisScheduler(
            scope = serviceScope,
            initialIntervalSeconds = intervalSeconds,
            onCountdownTick = { remaining ->
                CaptureSessionState.updateCountdown(remaining)
            },
            onRunAnalysis = { forceManual ->
                CaptureSessionState.setAnalyzing(true)
                when (val outcome = analysisEngine.runCycle(forceManual = forceManual)) {
                    is AnalysisCycleOutcome.Completed -> {
                        CaptureSessionState.onAnalysisSuccess(
                            result = outcome.result,
                            usageSummary = outcome.usageSummary,
                            nextEligibleEpochMs = outcome.nextEligibleEpochMs
                        )
                        appSettings.appendAnalysisHistory(outcome.result)
                        val summary = if (outcome.result.insufficientInformation) {
                            "Insufficient visual info"
                        } else {
                            "${outcome.result.asset} · ${outcome.result.trend.name}"
                        }
                        updateNotification("Live: $summary")
                    }

                    is AnalysisCycleOutcome.Skipped -> {
                        CaptureSessionState.onAnalysisSkipped(
                            reason = outcome.reason,
                            cloudStatus = outcome.cloudStatus,
                            nextEligibleEpochMs = outcome.nextEligibleEpochMs,
                            usageSummary = outcome.usageSummary
                        )
                    }

                    is AnalysisCycleOutcome.ValidationRejected -> {
                        CaptureSessionState.onValidationWarning(
                            message = outcome.message,
                            usageSummary = outcome.usageSummary
                        )
                    }

                    is AnalysisCycleOutcome.QuotaExhausted -> {
                        // Keep 5-second local monitoring running while blocking Cloud AI uploads until 00:00 UTC.
                        CaptureSessionState.onQuotaExhausted(
                            message = outcome.message,
                            usageSummary = outcome.usageSummary
                        )
                        updateNotification("Local 5s active — Daily Cloud AI limit reached (00:00 UTC reset)")
                    }

                    is AnalysisCycleOutcome.Failed -> {
                        // Keep 5-second local monitoring active even when Cloud AI is offline or errored.
                        CaptureSessionState.onAnalysisFailure(
                            errorMessage = outcome.errorMessage,
                            nextEligibleEpochMs = outcome.nextEligibleEpochMs,
                            usageSummary = outcome.usageSummary
                        )
                        updateNotification("Local 5s active — Cloud AI unavailable")
                    }
                }
            }
        ).also { it.start() }
    }

    private fun shutdownSession() {
        scheduler?.stop()
        scheduler = null
        analysisEngine.cancelActiveRequest()
        analysisEngine.resetDeduplication()
        captureManager.release()
        CaptureSessionState.setIdle()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundWithType(contentText: String) {
        val notification = buildNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, ScreenAnalysisService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val isPaused = scheduler?.isPaused() == true
        val toggleActionIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, ScreenAnalysisService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("ULTRA AI TRADER — Smart Monitoring")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                R.drawable.ic_notification,
                if (isPaused) "Resume" else "Pause",
                toggleActionIntent
            )
            .addAction(R.drawable.ic_notification, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_analysis),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Visible indicator while ULTRA AI TRADER monitors screen charts."
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        scheduler?.stop()
        analysisEngine.cancelActiveRequest()
        captureManager.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "ultra_ai_analysis_channel"
        private const val NOTIFICATION_ID = 4101

        const val ACTION_START_PROJECTION = "com.ultravision.aitrader.action.START_PROJECTION"
        const val ACTION_PAUSE = "com.ultravision.aitrader.action.PAUSE"
        const val ACTION_RESUME = "com.ultravision.aitrader.action.RESUME"
        const val ACTION_MANUAL_ANALYZE = "com.ultravision.aitrader.action.MANUAL_ANALYZE"
        const val ACTION_STOP = "com.ultravision.aitrader.action.STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startWithProjection(context: Context, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, ScreenAnalysisService::class.java).apply {
                action = ACTION_START_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            context.startForegroundService(intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, ScreenAnalysisService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }
}
