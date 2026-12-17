package com.ultravision.aitrader.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.ultravision.aitrader.models.AnalysisResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.net.URI

private val Context.ultraSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ultra_ai_trader_settings"
)

data class AppSettingsData(
    val floatingBubbleEnabled: Boolean = false,
    val analysisIntervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
    val cloudCooldownSeconds: Int = DEFAULT_CLOUD_COOLDOWN_SECONDS,
    val periodicCloudIntervalSeconds: Int = DEFAULT_PERIODIC_CLOUD_INTERVAL_SECONDS,
    val visualChangeThresholdPct: Int = DEFAULT_CHANGE_THRESHOLD_PCT,
    val backendBaseUrl: String = DEFAULT_BACKEND_URL
) {
    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 5
        const val MIN_INTERVAL_SECONDS = 3
        const val MAX_INTERVAL_SECONDS = 60

        const val DEFAULT_CLOUD_COOLDOWN_SECONDS = 30
        const val MIN_CLOUD_COOLDOWN_SECONDS = 10
        const val MAX_CLOUD_COOLDOWN_SECONDS = 300

        const val DEFAULT_PERIODIC_CLOUD_INTERVAL_SECONDS = 120
        const val MIN_PERIODIC_CLOUD_INTERVAL_SECONDS = 30
        const val MAX_PERIODIC_CLOUD_INTERVAL_SECONDS = 900

        const val DEFAULT_CHANGE_THRESHOLD_PCT = 8
        const val MIN_CHANGE_THRESHOLD_PCT = 3
        const val MAX_CHANGE_THRESHOLD_PCT = 25

        const val DEFAULT_BACKEND_URL = "https://ultra-ai-trading.ultraloader.workers.dev"
    }
}

class AppSettings(context: Context) {

    private val dataStore = context.applicationContext.ultraSettingsDataStore
    private val gson = Gson()

    val settingsFlow: Flow<AppSettingsData> = dataStore.data.map { prefs ->
        val rawInterval = prefs[KEY_ANALYSIS_INTERVAL] ?: AppSettingsData.DEFAULT_INTERVAL_SECONDS
        val rawCooldown = prefs[KEY_CLOUD_COOLDOWN] ?: AppSettingsData.DEFAULT_CLOUD_COOLDOWN_SECONDS
        val rawPeriodic = prefs[KEY_PERIODIC_CLOUD_INTERVAL]
            ?: AppSettingsData.DEFAULT_PERIODIC_CLOUD_INTERVAL_SECONDS
        val rawThreshold = prefs[KEY_CHANGE_THRESHOLD_PCT]
            ?: AppSettingsData.DEFAULT_CHANGE_THRESHOLD_PCT
        val storedUrl = prefs[KEY_BACKEND_URL]?.trim().orEmpty()
        val resolvedUrl = if (isValidWorkerUrl(storedUrl)) {
            normalizeHttpsUrl(storedUrl)
        } else {
            AppSettingsData.DEFAULT_BACKEND_URL
        }

        AppSettingsData(
            floatingBubbleEnabled = prefs[KEY_FLOATING_BUBBLE_ENABLED] ?: false,
            analysisIntervalSeconds = rawInterval.coerceIn(
                AppSettingsData.MIN_INTERVAL_SECONDS,
                AppSettingsData.MAX_INTERVAL_SECONDS
            ),
            cloudCooldownSeconds = rawCooldown.coerceIn(
                AppSettingsData.MIN_CLOUD_COOLDOWN_SECONDS,
                AppSettingsData.MAX_CLOUD_COOLDOWN_SECONDS
            ),
            periodicCloudIntervalSeconds = rawPeriodic.coerceIn(
                AppSettingsData.MIN_PERIODIC_CLOUD_INTERVAL_SECONDS,
                AppSettingsData.MAX_PERIODIC_CLOUD_INTERVAL_SECONDS
            ),
            visualChangeThresholdPct = rawThreshold.coerceIn(
                AppSettingsData.MIN_CHANGE_THRESHOLD_PCT,
                AppSettingsData.MAX_CHANGE_THRESHOLD_PCT
            ),
            backendBaseUrl = resolvedUrl
        )
    }

    val historyFlow: Flow<List<AnalysisResult>> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_HISTORY_JSON] ?: return@map emptyList()
        runCatching {
            val type = object : TypeToken<List<AnalysisResult>>() {}.type
            gson.fromJson<List<AnalysisResult>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun getCurrentSettings(): AppSettingsData = settingsFlow.first()

    suspend fun setFloatingBubbleEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_FLOATING_BUBBLE_ENABLED] = enabled }
    }

    suspend fun setAnalysisIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppSettingsData.MIN_INTERVAL_SECONDS,
            AppSettingsData.MAX_INTERVAL_SECONDS
        )
        dataStore.edit { it[KEY_ANALYSIS_INTERVAL] = clamped }
    }

    suspend fun setCloudCooldownSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppSettingsData.MIN_CLOUD_COOLDOWN_SECONDS,
            AppSettingsData.MAX_CLOUD_COOLDOWN_SECONDS
        )
        dataStore.edit { it[KEY_CLOUD_COOLDOWN] = clamped }
    }

    suspend fun setPeriodicCloudIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppSettingsData.MIN_PERIODIC_CLOUD_INTERVAL_SECONDS,
            AppSettingsData.MAX_PERIODIC_CLOUD_INTERVAL_SECONDS
        )
        dataStore.edit { it[KEY_PERIODIC_CLOUD_INTERVAL] = clamped }
    }

    suspend fun setVisualChangeThresholdPct(percent: Int) {
        val clamped = percent.coerceIn(
            AppSettingsData.MIN_CHANGE_THRESHOLD_PCT,
            AppSettingsData.MAX_CHANGE_THRESHOLD_PCT
        )
        dataStore.edit { it[KEY_CHANGE_THRESHOLD_PCT] = clamped }
    }

    suspend fun setBackendBaseUrl(url: String) {
        val normalized = normalizeHttpsUrl(url)
        val safe = if (isValidWorkerUrl(normalized)) normalized else AppSettingsData.DEFAULT_BACKEND_URL
        dataStore.edit { it[KEY_BACKEND_URL] = safe }
    }

    suspend fun appendAnalysisHistory(result: AnalysisResult, maxItems: Int = 25) {
        dataStore.edit { prefs ->
            val current = runCatching {
                val raw = prefs[KEY_HISTORY_JSON] ?: "[]"
                val type = object : TypeToken<List<AnalysisResult>>() {}.type
                gson.fromJson<List<AnalysisResult>>(raw, type) ?: emptyList()
            }.getOrDefault(emptyList())
            val updated = (listOf(result) + current).take(maxItems)
            prefs[KEY_HISTORY_JSON] = gson.toJson(updated)
        }
    }

    suspend fun clearAnalysisHistory() {
        dataStore.edit { it.remove(KEY_HISTORY_JSON) }
    }

    companion object {
        private val KEY_FLOATING_BUBBLE_ENABLED = booleanPreferencesKey("floating_bubble_enabled")
        private val KEY_ANALYSIS_INTERVAL = intPreferencesKey("analysis_interval_seconds")
        private val KEY_CLOUD_COOLDOWN = intPreferencesKey("cloud_cooldown_seconds")
        private val KEY_PERIODIC_CLOUD_INTERVAL = intPreferencesKey("periodic_cloud_interval_seconds")
        private val KEY_CHANGE_THRESHOLD_PCT = intPreferencesKey("visual_change_threshold_pct")
        private val KEY_BACKEND_URL = stringPreferencesKey("backend_base_url")
        private val KEY_HISTORY_JSON = stringPreferencesKey("analysis_history_json")

        fun normalizeHttpsUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return AppSettingsData.DEFAULT_BACKEND_URL
            return if (trimmed.startsWith("https://")) {
                trimmed
            } else if (trimmed.startsWith("http://")) {
                "https://" + trimmed.removePrefix("http://")
            } else {
                "https://$trimmed"
            }
        }

        fun isValidWorkerUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return false
            val normalized = normalizeHttpsUrl(trimmed)
            val parsed = runCatching { URI(normalized) }.getOrNull() ?: return false
            val host = parsed.host?.lowercase()?.trim() ?: return false
            if (host.isBlank() || !host.contains('.')) return false
            if (host == "localhost" || host == "127.0.0.1" || host.endsWith(".local")) return false
            if (host == "example.invalid" || host.endsWith(".invalid")) return false
            if (host.contains("your-subdomain")) return false
            if (host.startsWith("ultra-ai-trader-worker.")) return false
            return true
        }
    }
}
