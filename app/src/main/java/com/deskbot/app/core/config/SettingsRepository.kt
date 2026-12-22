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

    fun setDisplayMode(mode: DisplayMode)
    fun setAutoEnterRoomIdle(option: RoomIdleAutoEnterOption)
    fun setAvatarPalette(palette: AvatarPalette)
    fun setCustomAccentColor(hexColor: String?, moodReason: String = "")
    fun setAllowAutonomousColors(enabled: Boolean)
    fun setMirrorUserActivitiesInRoom(enabled: Boolean)
    fun setRetroPixelGridEffect(enabled: Boolean)
    fun setFollowFaceOnScreen(enabled: Boolean)
    fun setAllowAiEmotionControl(enabled: Boolean)
    fun setPlayRetroReactionSfx(enabled: Boolean)
    fun setCameraSensorEnabled(enabled: Boolean)

    fun setShowCameraOverlay(enabled: Boolean)
    fun setShowMotorTelemetry(enabled: Boolean)
    fun setShowFaceContours(enabled: Boolean)
    fun setEnableHandTracking(enabled: Boolean)
    fun setGloveAssistedHandTracking(enabled: Boolean)
    fun setPreferredCameraLens(lens: CameraLens)

    fun setLiveModel(model: LiveVoiceModel)
    fun setAssistantVoice(voice: AssistantVoice)
    fun setStreamCameraToVoiceAi(enabled: Boolean)
    fun setAskOutLoudOnUnknownGestures(enabled: Boolean)
    fun setAutoReactToKnownGestures(enabled: Boolean)
    fun setShowLiveVoiceCaptions(enabled: Boolean)

    fun setCompanionProactivity(mode: SocialProactivityMode)
    fun setReactToAbsenceAndSuddenAppearance(enabled: Boolean)
    fun setEmpatheticEmotionCheckIns(enabled: Boolean)
    fun setEnableLocalPhoneControl(enabled: Boolean)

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

    override fun setDisplayMode(mode: DisplayMode) {
        val debugCamera = mode == DisplayMode.CAMERA_DEBUG
        prefs.edit {
            putString(KEY_DISPLAY_MODE, mode.name)
            putBoolean(KEY_SHOW_CAMERA_OVERLAY, debugCamera)
        }
        _settings.update {
            it.copy(
                displayMode = mode,
                showCameraOverlay = debugCamera
            )
        }
    }

    override fun setAvatarPalette(palette: AvatarPalette) {
        prefs.edit {
            putString(KEY_AVATAR_PALETTE, palette.name)
            remove(KEY_CUSTOM_ACCENT_HEX)
            remove(KEY_CUSTOM_ACCENT_REASON)
        }
        _settings.update {
            it.copy(
                avatarPalette = palette,
                customAccentHex = null,
                customAccentReason = ""
            )
        }
    }

    override fun setCustomAccentColor(hexColor: String?, moodReason: String) {
        val clean = hexColor?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit {
            if (clean == null) {
                remove(KEY_CUSTOM_ACCENT_HEX)
                remove(KEY_CUSTOM_ACCENT_REASON)
            } else {
                putString(KEY_CUSTOM_ACCENT_HEX, clean)
                putString(KEY_CUSTOM_ACCENT_REASON, moodReason.trim())
            }
        }
        _settings.update {
            it.copy(
                customAccentHex = clean,
                customAccentReason = if (clean == null) "" else moodReason.trim()
            )
        }
    }

    override fun setAllowAutonomousColors(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ALLOW_AUTONOMOUS_COLORS, enabled) }
        _settings.update { it.copy(allowAutonomousColors = enabled) }
    }

    override fun setMirrorUserActivitiesInRoom(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_MIRROR_USER_ACTIVITIES, enabled) }
        _settings.update { it.copy(mirrorUserActivitiesInRoom = enabled) }
    }

    override fun setAutoEnterRoomIdle(option: RoomIdleAutoEnterOption) {
        prefs.edit { putString(KEY_AUTO_ENTER_ROOM_IDLE, option.name) }
        _settings.update { it.copy(autoEnterRoomIdle = option) }
    }

    override fun setRetroPixelGridEffect(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_RETRO_PIXEL_GRID, enabled) }
        _settings.update { it.copy(retroPixelGridEffect = enabled) }
    }

    override fun setFollowFaceOnScreen(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_FOLLOW_FACE_ON_SCREEN, enabled) }
        _settings.update { it.copy(followFaceOnScreen = enabled) }
    }

    override fun setAllowAiEmotionControl(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ALLOW_AI_EMOTION_CONTROL, enabled) }
        _settings.update { it.copy(allowAiEmotionControl = enabled) }
    }

    override fun setPlayRetroReactionSfx(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_PLAY_RETRO_REACTION_SFX, enabled) }
        _settings.update { it.copy(playRetroReactionSfx = enabled) }
    }

    override fun setCameraSensorEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CAMERA_SENSOR_ENABLED, enabled) }
        _settings.update { it.copy(cameraSensorEnabled = enabled) }
    }

    override fun setShowCameraOverlay(enabled: Boolean) {
        val nextMode = if (enabled) DisplayMode.CAMERA_DEBUG else DisplayMode.AVATAR
        setDisplayMode(nextMode)
    }

    override fun setShowMotorTelemetry(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_MOTOR_TELEMETRY, enabled) }
        _settings.update { it.copy(showMotorTelemetry = enabled) }
    }

    override fun setShowFaceContours(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_FACE_CONTOURS, enabled) }
        _settings.update { it.copy(showFaceContours = enabled) }
    }

    override fun setEnableHandTracking(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLE_HAND_TRACKING, enabled) }
        _settings.update { it.copy(enableHandTracking = enabled) }
    }

    override fun setGloveAssistedHandTracking(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_GLOVE_ASSISTED_HAND_TRACKING, enabled) }
        _settings.update { it.copy(gloveAssistedHandTracking = enabled) }
    }

    override fun setPreferredCameraLens(lens: CameraLens) {
        prefs.edit { putString(KEY_CAMERA_LENS, lens.name) }
        _settings.update { it.copy(preferredCameraLens = lens) }
    }

    override fun setLiveModel(model: LiveVoiceModel) {
        prefs.edit { putString(KEY_LIVE_MODEL, model.name) }
        _settings.update { it.copy(liveModel = model) }
    }

    override fun setAssistantVoice(voice: AssistantVoice) {
        prefs.edit { putString(KEY_ASSISTANT_VOICE, voice.name) }
        _settings.update { it.copy(assistantVoice = voice) }
    }

    override fun setStreamCameraToVoiceAi(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_STREAM_CAMERA_TO_VOICE_AI, enabled) }
        _settings.update { it.copy(streamCameraToVoiceAi = enabled) }
    }

    override fun setAskOutLoudOnUnknownGestures(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ASK_OUT_LOUD_UNKNOWN, enabled) }
        _settings.update { it.copy(askOutLoudOnUnknownGestures = enabled) }
    }

    override fun setAutoReactToKnownGestures(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_REACT_KNOWN_GESTURES, enabled) }
        _settings.update { it.copy(autoReactToKnownGestures = enabled) }
    }

    override fun setShowLiveVoiceCaptions(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_LIVE_VOICE_CAPTIONS, enabled) }
        _settings.update { it.copy(showLiveVoiceCaptions = enabled) }
    }

    override fun setCompanionProactivity(mode: SocialProactivityMode) {
        prefs.edit { putString(KEY_COMPANION_PROACTIVITY, mode.name) }
        _settings.update { it.copy(companionProactivity = mode) }
    }

    override fun setReactToAbsenceAndSuddenAppearance(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REACT_ABSENCE_APPEARANCE, enabled) }
        _settings.update { it.copy(reactToAbsenceAndSuddenAppearance = enabled) }
    }

    override fun setEmpatheticEmotionCheckIns(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_EMPATHETIC_EMOTION_CHECKINS, enabled) }
        _settings.update { it.copy(empatheticEmotionCheckIns = enabled) }
    }

    override fun setEnableLocalPhoneControl(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLE_LOCAL_PHONE_CONTROL, enabled) }
        _settings.update { it.copy(enableLocalPhoneControl = enabled) }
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
        val modelName = prefs.getString(KEY_LIVE_MODEL, LiveVoiceModel.GEMINI_LIVE_1.name)
        val liveModel = LiveVoiceModel.entries.firstOrNull { it.name == modelName } ?: LiveVoiceModel.GEMINI_LIVE_1
        val voiceName = prefs.getString(KEY_ASSISTANT_VOICE, AssistantVoice.CHARON.name)
        val assistantVoice = AssistantVoice.entries.firstOrNull { it.name == voiceName } ?: AssistantVoice.CHARON
        val proactivityName = prefs.getString(KEY_COMPANION_PROACTIVITY, SocialProactivityMode.FRIEND.name)
        val proactivity = SocialProactivityMode.entries.firstOrNull { it.name == proactivityName }
            ?: SocialProactivityMode.FRIEND
        val displayModeName = prefs.getString(KEY_DISPLAY_MODE, DisplayMode.AVATAR.name)
        val displayMode = DisplayMode.entries.firstOrNull { it.name == displayModeName } ?: DisplayMode.AVATAR
        val autoRoomName = prefs.getString(KEY_AUTO_ENTER_ROOM_IDLE, RoomIdleAutoEnterOption.OFF.name)
        val autoEnterRoom = RoomIdleAutoEnterOption.entries.firstOrNull { it.name == autoRoomName }
            ?: RoomIdleAutoEnterOption.OFF
        val paletteName = prefs.getString(KEY_AVATAR_PALETTE, AvatarPalette.NEON_LIME.name)
        val palette = AvatarPalette.entries.firstOrNull { it.name == paletteName } ?: AvatarPalette.NEON_LIME
        val storedKey = prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty()
        return AppSettings(
            displayMode = displayMode,
            autoEnterRoomIdle = autoEnterRoom,
            avatarPalette = palette,
            customAccentHex = prefs.getString(KEY_CUSTOM_ACCENT_HEX, null)?.takeIf { it.isNotBlank() },
            customAccentReason = prefs.getString(KEY_CUSTOM_ACCENT_REASON, "").orEmpty(),
            allowAutonomousColors = prefs.getBoolean(KEY_ALLOW_AUTONOMOUS_COLORS, true),
            mirrorUserActivitiesInRoom = prefs.getBoolean(KEY_MIRROR_USER_ACTIVITIES, true),
            retroPixelGridEffect = prefs.getBoolean(KEY_RETRO_PIXEL_GRID, true),
            followFaceOnScreen = prefs.getBoolean(KEY_FOLLOW_FACE_ON_SCREEN, false),
            allowAiEmotionControl = prefs.getBoolean(KEY_ALLOW_AI_EMOTION_CONTROL, true),
            playRetroReactionSfx = prefs.getBoolean(KEY_PLAY_RETRO_REACTION_SFX, true),
            cameraSensorEnabled = prefs.getBoolean(KEY_CAMERA_SENSOR_ENABLED, true),
            showCameraOverlay = displayMode == DisplayMode.CAMERA_DEBUG,
            showMotorTelemetry = prefs.getBoolean(KEY_SHOW_MOTOR_TELEMETRY, true),
            showFaceContours = prefs.getBoolean(KEY_SHOW_FACE_CONTOURS, true),
            enableHandTracking = prefs.getBoolean(KEY_ENABLE_HAND_TRACKING, true),
            gloveAssistedHandTracking = prefs.getBoolean(KEY_GLOVE_ASSISTED_HAND_TRACKING, true),
            preferredCameraLens = lens,
            hasGeminiApiKey = storedKey.isNotBlank(),
            liveModel = liveModel,
            assistantVoice = assistantVoice,
            streamCameraToVoiceAi = prefs.getBoolean(KEY_STREAM_CAMERA_TO_VOICE_AI, true),
            askOutLoudOnUnknownGestures = prefs.getBoolean(KEY_ASK_OUT_LOUD_UNKNOWN, true),
            autoReactToKnownGestures = prefs.getBoolean(KEY_AUTO_REACT_KNOWN_GESTURES, false),
            showLiveVoiceCaptions = prefs.getBoolean(KEY_SHOW_LIVE_VOICE_CAPTIONS, true),
            companionProactivity = proactivity,
            reactToAbsenceAndSuddenAppearance = prefs.getBoolean(KEY_REACT_ABSENCE_APPEARANCE, true),
            empatheticEmotionCheckIns = prefs.getBoolean(KEY_EMPATHETIC_EMOTION_CHECKINS, true),
            enableLocalPhoneControl = prefs.getBoolean(KEY_ENABLE_LOCAL_PHONE_CONTROL, true)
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
        private const val TAG = "SparkSettings"
        private const val PREFS_FILE_NAME = "deskbot_secure_prefs"
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_AUTO_ENTER_ROOM_IDLE = "auto_enter_room_idle"
        private const val KEY_AVATAR_PALETTE = "avatar_palette"
        private const val KEY_CUSTOM_ACCENT_HEX = "custom_accent_hex"
        private const val KEY_CUSTOM_ACCENT_REASON = "custom_accent_reason"
        private const val KEY_ALLOW_AUTONOMOUS_COLORS = "allow_autonomous_colors"
        private const val KEY_MIRROR_USER_ACTIVITIES = "mirror_user_activities_in_room"
        private const val KEY_RETRO_PIXEL_GRID = "retro_pixel_grid_effect"
        private const val KEY_FOLLOW_FACE_ON_SCREEN = "follow_face_on_screen"
        private const val KEY_ALLOW_AI_EMOTION_CONTROL = "allow_ai_emotion_control"
        private const val KEY_PLAY_RETRO_REACTION_SFX = "play_retro_reaction_sfx"
        private const val KEY_CAMERA_SENSOR_ENABLED = "camera_sensor_enabled"
        private const val KEY_SHOW_CAMERA_OVERLAY = "show_camera_overlay"
        private const val KEY_SHOW_MOTOR_TELEMETRY = "show_motor_telemetry"
        private const val KEY_SHOW_FACE_CONTOURS = "show_face_contours"
        private const val KEY_ENABLE_HAND_TRACKING = "enable_hand_tracking"
        private const val KEY_GLOVE_ASSISTED_HAND_TRACKING = "glove_assisted_hand_tracking"
        private const val KEY_CAMERA_LENS = "preferred_camera_lens"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_LIVE_MODEL = "live_voice_model"
        private const val KEY_ASSISTANT_VOICE = "assistant_voice"
        private const val KEY_STREAM_CAMERA_TO_VOICE_AI = "stream_camera_to_voice_ai"
        private const val KEY_ASK_OUT_LOUD_UNKNOWN = "ask_out_loud_unknown_gestures"
        private const val KEY_AUTO_REACT_KNOWN_GESTURES = "auto_react_known_gestures"
        private const val KEY_SHOW_LIVE_VOICE_CAPTIONS = "show_live_voice_captions"
        private const val KEY_COMPANION_PROACTIVITY = "companion_proactivity"
        private const val KEY_REACT_ABSENCE_APPEARANCE = "react_absence_appearance"
        private const val KEY_EMPATHETIC_EMOTION_CHECKINS = "empathetic_emotion_checkins"
        private const val KEY_ENABLE_LOCAL_PHONE_CONTROL = "enable_local_phone_control"
    }
}
