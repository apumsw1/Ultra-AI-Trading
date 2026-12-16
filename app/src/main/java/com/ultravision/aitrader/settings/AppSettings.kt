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

private val Context.ultraSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ultra_ai_trader_settings"
)

data class AppSettingsData(
    val floatingBubbleEnabled: Boolean = false,
    val analysisIntervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
    val backendBaseUrl: String = DEFAULT_BACKEND_URL
) {
    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 5
        const val MIN_INTERVAL_SECONDS = 3
        const val MAX_INTERVAL_SECONDS = 60
        const val DEFAULT_BACKEND_URL = "https://ultra-ai-trader.your-subdomain.workers.dev"
    }
}

class AppSettings(context: Context) {

    private val dataStore = context.applicationContext.ultraSettingsDataStore
    private val gson = Gson()

    val settingsFlow: Flow<AppSettingsData> = dataStore.data.map { prefs ->
        val rawInterval = prefs[KEY_ANALYSIS_INTERVAL] ?: AppSettingsData.DEFAULT_INTERVAL_SECONDS
        AppSettingsData(
            floatingBubbleEnabled = prefs[KEY_FLOATING_BUBBLE_ENABLED] ?: false,
            analysisIntervalSeconds = rawInterval.coerceIn(
                AppSettingsData.MIN_INTERVAL_SECONDS,
                AppSettingsData.MAX_INTERVAL_SECONDS
            ),
            backendBaseUrl = prefs[KEY_BACKEND_URL]?.takeIf { it.isNotBlank() }
                ?: AppSettingsData.DEFAULT_BACKEND_URL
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

    suspend fun setBackendBaseUrl(url: String) {
        val normalized = normalizeHttpsUrl(url)
        dataStore.edit { it[KEY_BACKEND_URL] = normalized }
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
    }
}
