package com.ultravision.aitrader.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecureConfigStore(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    fun setAppAuthToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_APP_AUTH_TOKEN).apply()
        } else {
            prefs.edit().putString(KEY_APP_AUTH_TOKEN, trimmed).apply()
        }
    }

    fun getAppAuthToken(): String? {
        return prefs.getString(KEY_APP_AUTH_TOKEN, null)?.takeIf { it.isNotBlank() }
    }

    fun hasAppAuthToken(): Boolean = !getAppAuthToken().isNullOrBlank()

    fun clearCredentials() {
        prefs.edit().remove(KEY_APP_AUTH_TOKEN).apply()
    }

    companion object {
        private const val PREF_FILE_NAME = "ultra_ai_trader_secure_prefs"
        private const val KEY_APP_AUTH_TOKEN = "app_auth_token"

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    PREF_FILE_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Exception) {
                // Fallback private preferences if hardware Keystore is unavailable on certain devices
                context.getSharedPreferences(PREF_FILE_NAME, Context.MODE_PRIVATE)
            }
        }
    }
}
