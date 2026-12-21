@file:Suppress("DEPRECATION")

package com.deskbot.app.core.config

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.GeneralSecurityException

/**
 * Abstraction for persisting user configuration and encrypted credentials.
 */
interface SettingsRepository {
    val settings: StateFlow<AppSettings>

    fun setShowCameraOverlay(enabled: Boolean)
    fun setShowMotorTelemetry(enabled: Boolean)
    fun setPreferredCameraLens(lens: CameraLens)

    fun getGeminiApiKey(): String
    fun setGeminiApiKey(apiKey: String)
    fun clearGeminiApiKey()
}

/**
 * Local settings store backed by Android [EncryptedSharedPreferences] (AES256-GCM / AES256-SIV)
 * so the Gemini API key and configuration remain encrypted at rest on-device.
 */
class EncryptedSettingsRepository(context: Context) : SettingsRepository {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createEncryptedPrefs(appContext)

    private val _settings = MutableStateFlow(readSettingsSnapshot())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override fun setShowCameraOverlay(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_CAMERA_OVERLAY, enabled) }
        _settings.update { it.copy(showCameraOverlay = enabled) }
    }

    override fun setShowMotorTelemetry(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_MOTOR_TELEMETRY, enabled) }
        _settings.update { it.copy(showMotorTelemetry = enabled) }
    }

    override fun setPreferredCameraLens(lens: CameraLens) {
        prefs.edit { putString(KEY_CAMERA_LENS, lens.name) }
        _settings.update { it.copy(preferredCameraLens = lens) }
    }

    override fun getGeminiApiKey(): String {
        return prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty()
    }

    override fun setGeminiApiKey(apiKey: String) {
        val normalized = apiKey.trim()
        prefs.edit {
            if (normalized.isEmpty()) {
                remove(KEY_GEMINI_API_KEY)
            } else {
                putString(KEY_GEMINI_API_KEY, normalized)
            }
        }
        _settings.update { it.copy(hasGeminiApiKey = normalized.isNotEmpty()) }
    }

    override fun clearGeminiApiKey() {
        prefs.edit { remove(KEY_GEMINI_API_KEY) }
        _settings.update { it.copy(hasGeminiApiKey = false) }
    }

    private fun readSettingsSnapshot(): AppSettings {
        val lensName = prefs.getString(KEY_CAMERA_LENS, CameraLens.FRONT.name)
        val lens = CameraLens.entries.firstOrNull { it.name == lensName } ?: CameraLens.FRONT
        val storedKey = prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty()
        return AppSettings(
            showCameraOverlay = prefs.getBoolean(KEY_SHOW_CAMERA_OVERLAY, true),
            showMotorTelemetry = prefs.getBoolean(KEY_SHOW_MOTOR_TELEMETRY, true),
            preferredCameraLens = lens,
            hasGeminiApiKey = storedKey.isNotBlank()
        )
    }

    @Suppress("DEPRECATION")
    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            openEncryptedPrefs(context)
        } catch (ex: GeneralSecurityException) {
            // If Android Keystore keys were invalidated (e.g. OS backup/restore or lockscreen reset),
            // purge corrupted cipher prefs and re-initialize cleanly rather than crashing on startup.
            Log.w(TAG, "EncryptedSharedPreferences reset after security exception", ex)
            context.deleteSharedPreferences(PREFS_FILE_NAME)
            openEncryptedPrefs(context)
        } catch (ex: Exception) {
            Log.e(TAG, "Falling back after EncryptedSharedPreferences failure", ex)
            context.deleteSharedPreferences(PREFS_FILE_NAME)
            openEncryptedPrefs(context)
        }
    }

    @Suppress("DEPRECATION")
    private fun openEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    companion object {
        private const val TAG = "DeskBotSettings"
        private const val PREFS_FILE_NAME = "deskbot_secure_prefs"
        private const val KEY_SHOW_CAMERA_OVERLAY = "show_camera_overlay"
        private const val KEY_SHOW_MOTOR_TELEMETRY = "show_motor_telemetry"
        private const val KEY_CAMERA_LENS = "preferred_camera_lens"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
    }
}
