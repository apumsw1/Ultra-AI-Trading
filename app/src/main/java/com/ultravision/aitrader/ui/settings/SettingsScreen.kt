package com.ultravision.aitrader.ui.settings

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ultravision.aitrader.BuildConfig
import com.ultravision.aitrader.models.ConnectionTestResult
import com.ultravision.aitrader.settings.AppSettings
import com.ultravision.aitrader.settings.AppSettingsData
import com.ultravision.aitrader.ui.components.KeyValueRow
import com.ultravision.aitrader.ui.components.Red3DButton
import com.ultravision.aitrader.ui.components.RedGlowCard
import com.ultravision.aitrader.ui.components.SectionTitle
import com.ultravision.aitrader.ui.theme.UltraColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettingsData,
    hasAuthTokenSaved: Boolean,
    isSessionRunning: Boolean,
    connectionTestResult: ConnectionTestResult?,
    isTestingConnection: Boolean,
    onToggleBubbleSetting: (Boolean) -> Unit,
    onUpdateInterval: (Int) -> Unit,
    onUpdateCloudCooldown: (Int) -> Unit,
    onUpdatePeriodicCloudInterval: (Int) -> Unit,
    onSaveBackendUrl: (String) -> Unit,
    onSaveAuthToken: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onStartStopSession: () -> Unit,
    onClearHistory: () -> Unit
) {
    var urlInput by remember(settings.backendBaseUrl) { mutableStateOf(settings.backendBaseUrl) }
    var tokenInput by remember { mutableStateOf("") }
    var intervalSlider by remember(settings.analysisIntervalSeconds) {
        mutableFloatStateOf(settings.analysisIntervalSeconds.toFloat())
    }
    var cooldownSlider by remember(settings.cloudCooldownSeconds) {
        mutableFloatStateOf(settings.cloudCooldownSeconds.toFloat())
    }
    var periodicSlider by remember(settings.periodicCloudIntervalSeconds) {
        mutableFloatStateOf(settings.periodicCloudIntervalSeconds.toFloat())
    }
    var savedFeedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = UltraColors.Ruby,
        unfocusedBorderColor = UltraColors.SubtleBorder,
        focusedTextColor = UltraColors.TextPrimary,
        unfocusedTextColor = UltraColors.TextPrimary,
        cursorColor = UltraColors.Ruby
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        RedGlowCard {
            SectionTitle("OVERLAY & SMART MONITORING CONTROLS")
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Floating AI Bubble",
                        color = UltraColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Show draggable Red 3D bubble over trading apps",
                        color = UltraColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = settings.floatingBubbleEnabled,
                    onCheckedChange = onToggleBubbleSetting,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = UltraColors.TextPrimary,
                        checkedTrackColor = UltraColors.Crimson
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Local Monitoring Interval: ${intervalSlider.roundToInt()}s (Default: 5s)",
                color = UltraColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp
            )
            Slider(
                value = intervalSlider,
                onValueChange = { intervalSlider = it },
                onValueChangeFinished = {
                    onUpdateInterval(intervalSlider.roundToInt())
                },
                valueRange = AppSettingsData.MIN_INTERVAL_SECONDS.toFloat()..AppSettingsData.MAX_INTERVAL_SECONDS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = UltraColors.Ruby,
                    activeTrackColor = UltraColors.Crimson
                )
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Cloud AI Cooldown: ${cooldownSlider.roundToInt()}s (Default: 30s)",
                color = UltraColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp
            )
            Slider(
                value = cooldownSlider,
                onValueChange = { cooldownSlider = it },
                onValueChangeFinished = {
                    onUpdateCloudCooldown(cooldownSlider.roundToInt())
                },
                valueRange = AppSettingsData.MIN_CLOUD_COOLDOWN_SECONDS.toFloat()..AppSettingsData.MAX_CLOUD_COOLDOWN_SECONDS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = UltraColors.Ruby,
                    activeTrackColor = UltraColors.Crimson
                )
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Periodic Cloud Refresh: ${periodicSlider.roundToInt()}s (Default: 120s)",
                color = UltraColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp
            )
            Slider(
                value = periodicSlider,
                onValueChange = { periodicSlider = it },
                onValueChangeFinished = {
                    onUpdatePeriodicCloudInterval(periodicSlider.roundToInt())
                },
                valueRange = AppSettingsData.MIN_PERIODIC_CLOUD_INTERVAL_SECONDS.toFloat()..AppSettingsData.MAX_PERIODIC_CLOUD_INTERVAL_SECONDS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = UltraColors.Ruby,
                    activeTrackColor = UltraColors.Crimson
                )
            )

            Spacer(modifier = Modifier.height(8.dp))
            Red3DButton(
                text = if (isSessionRunning) "Stop Active Analysis Session" else "Start Analysis Session",
                onClick = onStartStopSession,
                secondaryDark = isSessionRunning,
                modifier = Modifier.fillMaxWidth()
            )
        }

        RedGlowCard {
            SectionTitle("CLOUDFLARE WORKERS AI BACKEND (FREE TIER)")
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Deployed Worker HTTPS URL") },
                placeholder = { Text("https://ultra-ai-trader-worker.<subdomain>.workers.dev") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = {
                    Text(
                        if (hasAuthTokenSaved) {
                            "Optional App Auth Token (Stored — enter to replace)"
                        } else {
                            "Optional App Auth Token (Leave blank if not set on Worker)"
                        }
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Red3DButton(
                    text = "Save Config",
                    onClick = {
                        val validUrl = urlInput.isBlank() || AppSettings.isValidWorkerUrl(urlInput)
                        if (!validUrl) {
                            feedbackError = true
                            savedFeedback = "Enter a valid Cloudflare Worker HTTPS URL."
                        } else {
                            onSaveBackendUrl(urlInput)
                            if (tokenInput.isNotBlank()) {
                                onSaveAuthToken(tokenInput)
                                tokenInput = ""
                            }
                            feedbackError = false
                            savedFeedback = if (urlInput.isBlank()) {
                                "Worker URL cleared. Local monitoring remains offline until configured."
                            } else {
                                "Configuration saved securely."
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                Red3DButton(
                    text = if (isTestingConnection) "Testing..." else "Test AI Connection",
                    onClick = { onTestConnection(urlInput) },
                    enabled = !isTestingConnection,
                    secondaryDark = true,
                    modifier = Modifier.weight(1f)
                )
            }

            if (savedFeedback != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = savedFeedback!!,
                    color = if (feedbackError) UltraColors.BearishRed else UltraColors.BullishGreen,
                    fontSize = 12.sp
                )
            }

            if (connectionTestResult != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = connectionTestResult.message,
                    color = if (connectionTestResult.reachable) UltraColors.BullishGreen else UltraColors.BearishRed,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }

        RedGlowCard {
            SectionTitle("PRIVACY, HISTORY & BUILD INFO")
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Local 5-second monitoring checks chart changes on-device first. Cropped chart frames are sent over HTTPS to your free-tier Cloudflare Workers AI proxy only when meaningful movement, periodic refresh, or Analyze Now triggers.",
                color = UltraColors.TextSecondary,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            KeyValueRow("App ID", BuildConfig.APPLICATION_ID)
            KeyValueRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            KeyValueRow("Theme", "Dark Premium Red 3D")
            Spacer(modifier = Modifier.height(10.dp))
            Red3DButton(
                text = "Clear Local Analysis History",
                onClick = {
                    onClearHistory()
                    feedbackError = false
                    savedFeedback = "Local analysis history cleared."
                },
                secondaryDark = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
