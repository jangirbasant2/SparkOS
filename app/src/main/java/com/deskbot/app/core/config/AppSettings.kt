package com.deskbot.app.core.config

/**
 * Active camera lens selector used across the vision pipeline and settings.
 */
enum class CameraLens(val displayLabel: String) {
    FRONT("FRONT"),
    BACK("BACK");

    fun toggled(): CameraLens = if (this == FRONT) BACK else FRONT
}

/**
 * Gemini Live WebSocket models configurable in Settings.
 */
enum class LiveVoiceModel(val modelId: String, val displayLabel: String) {
    GEMINI_LIVE_1("models/gemini-live-1", "gemini-live-1"),
    GEMINI_4_LIVE("models/gemini-4-live", "gemini-4-live")
}

/**
 * Prebuilt natural assistant voices supported by Gemini Live speechConfig.
 */
enum class AssistantVoice(val voiceName: String, val displayLabel: String) {
    KORE("Kore", "Kore (Crisp)"),
    PUCK("Puck", "Puck (Balanced)"),
    CHARON("Charon", "Charon (Warm)"),
    FENRIR("Fenrir", "Fenrir (Deep)"),
    AOEDE("Aoede", "Aoede (Bright)")
}

/**
 * Companion proactivity presets controlling unprompted check-ins and social reactions (Phase 4.5).
 */
enum class SocialProactivityMode(
    val displayLabel: String,
    val baseCheckInIntervalMs: Long,
    val globalCooldownMs: Long
) {
    OFF("OFF", Long.MAX_VALUE, Long.MAX_VALUE),
    CHILL("CHILL", 480_000L, 120_000L),
    FRIEND("FRIEND", 240_000L, 75_000L),
    LIVELY("LIVELY", 120_000L, 60_000L)
}

/**
 * Immutable snapshot of user-configurable DeskBot settings.
 */
data class AppSettings(
    val showCameraOverlay: Boolean = true,
    val showMotorTelemetry: Boolean = true,
    val showFaceContours: Boolean = true,
    val enableHandTracking: Boolean = true,
    val gloveAssistedHandTracking: Boolean = true,
    val preferredCameraLens: CameraLens = CameraLens.FRONT,
    val hasGeminiApiKey: Boolean = false,
    val liveModel: LiveVoiceModel = LiveVoiceModel.GEMINI_LIVE_1,
    val assistantVoice: AssistantVoice = AssistantVoice.KORE,
    val streamCameraToVoiceAi: Boolean = true,
    val askOutLoudOnUnknownGestures: Boolean = true,
    val autoReactToKnownGestures: Boolean = false,
    val showLiveVoiceCaptions: Boolean = true,
    val companionProactivity: SocialProactivityMode = SocialProactivityMode.FRIEND,
    val reactToAbsenceAndSuddenAppearance: Boolean = true,
    val empatheticEmotionCheckIns: Boolean = true,
    val enableLocalPhoneControl: Boolean = true
)
