package com.ultravision.aitrader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.ultravision.aitrader.analysis.ScreenAnalysisService
import com.ultravision.aitrader.capture.CaptureSessionState
import com.ultravision.aitrader.capture.ProjectionLifecycle
import com.ultravision.aitrader.capture.ProjectionPermissionActivity
import com.ultravision.aitrader.models.ConnectionTestResult
import com.ultravision.aitrader.network.AnalysisRepository
import com.ultravision.aitrader.network.ApiClient
import com.ultravision.aitrader.overlay.FloatingBubbleService
import com.ultravision.aitrader.security.SecureConfigStore
import com.ultravision.aitrader.settings.AppSettings
import com.ultravision.aitrader.settings.AppSettingsData
import com.ultravision.aitrader.ui.analysis.AnalysisDetailScreen
import com.ultravision.aitrader.ui.dashboard.DashboardScreen
import com.ultravision.aitrader.ui.settings.SettingsScreen
import com.ultravision.aitrader.ui.theme.UltraColors
import com.ultravision.aitrader.ui.theme.UltraRedTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appSettings: AppSettings
    private lateinit var secureStore: SecureConfigStore
    private lateinit var repository: AnalysisRepository

    private var hasOverlayPermissionState = mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Foreground services still operate; notification permission governs status visibility on Android 13+
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermissionState.value = Settings.canDrawOverlays(this)
        if (!hasOverlayPermissionState.value) {
            CaptureSessionState.setPermissionDenied(
                "Overlay permission denied. Floating bubble cannot be shown."
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appSettings = AppSettings(this)
        secureStore = SecureConfigStore(this)
        repository = AnalysisRepository(
            apiProvider = { url ->
                ApiClient.create(url) { secureStore.getAppAuthToken() }
            }
        )

        hasOverlayPermissionState.value = Settings.canDrawOverlays(this)
        requestNotificationPermissionIfNeeded()

        setContent {
            UltraRedTheme {
                val scope = rememberCoroutineScope()
                val uiState by CaptureSessionState.uiState.collectAsState()
                val settings by appSettings.settingsFlow.collectAsState(initial = AppSettingsData())
                val history by appSettings.historyFlow.collectAsState(initial = emptyList())
                val hasOverlay by hasOverlayPermissionState

                var selectedTab by remember { mutableIntStateOf(0) }
                var connectionTestResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
                var isTestingConnection by remember { mutableStateOf(false) }

                LaunchedEffect(settings.backendBaseUrl) {
                    val result = repository.testConnection(settings.backendBaseUrl)
                    connectionTestResult = result
                    CaptureSessionState.onHealthCheckResult(result)
                }

                Scaffold(
                    containerColor = UltraColors.DeepBlack,
                    bottomBar = {
                        NavigationBar(
                            containerColor = UltraColors.DarkCharcoal,
                            contentColor = UltraColors.TextPrimary
                        ) {
                            val itemColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = UltraColors.Ruby,
                                selectedTextColor = UltraColors.Ruby,
                                indicatorColor = Color(0xFF2B1014),
                                unselectedIconColor = UltraColors.TextSecondary,
                                unselectedTextColor = UltraColors.TextSecondary
                            )
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Filled.Dashboard, contentDescription = "Dashboard") },
                                label = { Text("Dashboard") },
                                colors = itemColors
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Filled.Analytics, contentDescription = "Analysis") },
                                label = { Text("Analysis") },
                                colors = itemColors
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                                label = { Text("Settings") },
                                colors = itemColors
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(UltraColors.DeepBlack)
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            0 -> DashboardScreen(
                                uiState = uiState,
                                hasOverlayPermission = hasOverlay,
                                intervalSeconds = settings.analysisIntervalSeconds,
                                onRequestOverlayPermission = { openOverlayPermissionSettings() },
                                onToggleBubble = {
                                    if (uiState.overlayActive) {
                                        FloatingBubbleService.stop(this@MainActivity)
                                        scope.launch { appSettings.setFloatingBubbleEnabled(false) }
                                    } else {
                                        if (Settings.canDrawOverlays(this@MainActivity)) {
                                            FloatingBubbleService.start(this@MainActivity)
                                            scope.launch { appSettings.setFloatingBubbleEnabled(true) }
                                        } else {
                                            openOverlayPermissionSettings()
                                        }
                                    }
                                },
                                onStartCapture = {
                                    requestNotificationPermissionIfNeeded()
                                    ProjectionPermissionActivity.launch(this@MainActivity)
                                },
                                onPauseResumeCapture = {
                                    val action = if (uiState.projectionState == ProjectionLifecycle.PAUSED) {
                                        ScreenAnalysisService.ACTION_RESUME
                                    } else {
                                        ScreenAnalysisService.ACTION_PAUSE
                                    }
                                    ScreenAnalysisService.sendAction(this@MainActivity, action)
                                },
                                onStopCapture = {
                                    ScreenAnalysisService.sendAction(
                                        this@MainActivity,
                                        ScreenAnalysisService.ACTION_STOP
                                    )
                                },
                                onManualAnalyze = {
                                    ScreenAnalysisService.sendAction(
                                        this@MainActivity,
                                        ScreenAnalysisService.ACTION_MANUAL_ANALYZE
                                    )
                                },
                                onOpenFullAnalysis = { selectedTab = 1 }
                            )

                            1 -> AnalysisDetailScreen(
                                uiState = uiState,
                                history = history,
                                onClearHistory = {
                                    scope.launch {
                                        appSettings.clearAnalysisHistory()
                                        CaptureSessionState.clearLatestAnalysis()
                                    }
                                }
                            )

                            2 -> SettingsScreen(
                                settings = settings,
                                hasAuthTokenSaved = secureStore.hasAppAuthToken(),
                                isSessionRunning = uiState.projectionState == ProjectionLifecycle.ACTIVE ||
                                    uiState.projectionState == ProjectionLifecycle.PAUSED,
                                connectionTestResult = connectionTestResult,
                                isTestingConnection = isTestingConnection,
                                onToggleBubbleSetting = { enabled ->
                                    scope.launch { appSettings.setFloatingBubbleEnabled(enabled) }
                                    if (enabled) {
                                        if (Settings.canDrawOverlays(this@MainActivity)) {
                                            FloatingBubbleService.start(this@MainActivity)
                                        } else {
                                            openOverlayPermissionSettings()
                                        }
                                    } else {
                                        FloatingBubbleService.stop(this@MainActivity)
                                    }
                                },
                                onUpdateInterval = { seconds ->
                                    scope.launch { appSettings.setAnalysisIntervalSeconds(seconds) }
                                },
                                onUpdateCloudCooldown = { seconds ->
                                    scope.launch { appSettings.setCloudCooldownSeconds(seconds) }
                                },
                                onUpdatePeriodicCloudInterval = { seconds ->
                                    scope.launch { appSettings.setPeriodicCloudIntervalSeconds(seconds) }
                                },
                                onSaveBackendUrl = { url ->
                                    scope.launch { appSettings.setBackendBaseUrl(url) }
                                },
                                onSaveAuthToken = { token ->
                                    secureStore.setAppAuthToken(token)
                                },
                                onTestConnection = { rawUrl ->
                                    scope.launch {
                                        isTestingConnection = true
                                        val normalized = AppSettings.normalizeHttpsUrl(rawUrl)
                                        if (AppSettings.isValidWorkerUrl(normalized)) {
                                            appSettings.setBackendBaseUrl(normalized)
                                        }
                                        val result = repository.testConnection(normalized)
                                        connectionTestResult = result
                                        CaptureSessionState.onHealthCheckResult(result)
                                        isTestingConnection = false
                                    }
                                },
                                onStartStopSession = {
                                    val running = uiState.projectionState == ProjectionLifecycle.ACTIVE ||
                                        uiState.projectionState == ProjectionLifecycle.PAUSED
                                    if (running) {
                                        ScreenAnalysisService.sendAction(
                                            this@MainActivity,
                                            ScreenAnalysisService.ACTION_STOP
                                        )
                                    } else {
                                        ProjectionPermissionActivity.launch(this@MainActivity)
                                    }
                                },
                                onClearHistory = {
                                    scope.launch {
                                        appSettings.clearAnalysisHistory()
                                        CaptureSessionState.clearLatestAnalysis()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasOverlayPermissionState.value = Settings.canDrawOverlays(this)
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlaySettingsLauncher.launch(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
