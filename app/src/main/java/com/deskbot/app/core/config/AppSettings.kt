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
 * Primary display modes introduced in Phase 5–5.6:
 * - AVATAR: Default full-screen OLED black pixel-art face (camera tracks in background).
 * - SPARK_ROOM: Interactive 2.5D pixel-art virtual room with storage shelves & desk notebook.
 * - AVATAR_PIP: Pixel-art face with a draggable corner mini camera window.
 * - CAMERA_DEBUG: Full-screen camera preview + tracking boxes, skeletons, and motor HUD.
 */
enum class DisplayMode(val displayLabel: String, val shortLabel: String) {
    AVATAR("Pixel Face (Default)", "FACE"),
    SPARK_ROOM("Spark's Room", "ROOM"),
    AVATAR_PIP("Pixel Face + Mini Camera", "PIP"),
    CAMERA_DEBUG("Full Camera & Debug HUD", "CAM");

    fun next(): DisplayMode = when (this) {
        AVATAR -> SPARK_ROOM
        SPARK_ROOM -> AVATAR_PIP
        AVATAR_PIP -> CAMERA_DEBUG
        CAMERA_DEBUG -> AVATAR
    }

    companion object {
        fun fromNameOrAlias(raw: String): DisplayMode? {
            val norm = raw.trim().uppercase()
                .replace("'", "")
                .replace("-", "_")
                .replace(" ", "_")
            return when {
                norm in setOf("AVATAR", "FACE", "PIXEL_FACE", "DEFAULT", "NORMAL") -> AVATAR
                norm in setOf("SPARK_ROOM", "SPARKS_ROOM", "ROOM", "VIRTUAL_ROOM", "DESK", "NOTEBOOK_ROOM") -> SPARK_ROOM
                norm in setOf("AVATAR_PIP", "PIP", "MINI_CAM", "MINI_CAMERA") -> AVATAR_PIP
                norm in setOf("CAMERA_DEBUG", "CAMERA", "CAM", "DEBUG", "VIDEO") -> CAMERA_DEBUG
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

/**
 * Optional idle timeout after which Spark gently transitions from Pixel Face into Spark's Room (Phase 5.6).
 */
enum class RoomIdleAutoEnterOption(val displayLabel: String, val idleThresholdMs: Long) {
    OFF("OFF", Long.MAX_VALUE),
    ONE_MIN("1m", 60_000L),
    THREE_MIN("3m", 180_000L),
    FIVE_MIN("5m", 300_000L)
}

/**
 * Color themes selectable for DeskBot's pixel-art companion face (Phase 5).
 */
enum class AvatarPalette(
    val displayLabel: String,
    val primaryArgb: Long,
    val secondaryArgb: Long,
    val accentArgb: Long,
    val blushArgb: Long
) {
    NEON_LIME(
        displayLabel = "Neon Lime",
        primaryArgb = 0xFFB8FF00,
        secondaryArgb = 0xFFFFFFFF,
        accentArgb = 0xFF7ACC00,
        blushArgb = 0xFFFF5F7E
    ),
    CYBER_CYAN(
        displayLabel = "Cyber Cyan",
        primaryArgb = 0xFF00F0FF,
        secondaryArgb = 0xFFFFFFFF,
        accentArgb = 0xFF009EC4,
        blushArgb = 0xFFFF6CA8
    ),
    PURE_WHITE(
        displayLabel = "Pure White",
        primaryArgb = 0xFFFFFFFF,
        secondaryArgb = 0xFFD0D8DC,
        accentArgb = 0xFF8C9AA1,
        blushArgb = 0xFFFF7A90
    ),
    RETRO_AMBER(
        displayLabel = "Retro Amber",
        primaryArgb = 0xFFFFB000,
        secondaryArgb = 0xFFFFF4D2,
        accentArgb = 0xFFC77800,
        blushArgb = 0xFFFF5B4F
    ),
    ARCADE_PINK(
        displayLabel = "Arcade Pink",
        primaryArgb = 0xFFFF4FD8,
        secondaryArgb = 0xFFFFFFFF,
        accentArgb = 0xFFB324A8,
        blushArgb = 0xFFFF85E0
    );

    companion object {
        fun fromNameOrAlias(raw: String): AvatarPalette? {
            val norm = raw.trim().uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when {
                norm in setOf("NEON_LIME", "LIME", "GREEN", "DEFAULT") -> NEON_LIME
                norm in setOf("CYBER_CYAN", "CYAN", "BLUE", "AQUA") -> CYBER_CYAN
                norm in setOf("PURE_WHITE", "WHITE", "MONO") -> PURE_WHITE
                norm in setOf("RETRO_AMBER", "AMBER", "ORANGE", "GOLD") -> RETRO_AMBER
                norm in setOf("ARCADE_PINK", "PINK", "MAGENTA", "PURPLE") -> ARCADE_PINK
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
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
    CHARON("Charon", "Charon (British Male)"),
    ORUS("Orus", "Orus (Crisp Male)"),
    FENRIR("Fenrir", "Fenrir (Deep)"),
    PUCK("Puck", "Puck (Balanced)"),
    KORE("Kore", "Kore (Crisp)"),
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
    val displayMode: DisplayMode = DisplayMode.AVATAR,
    val autoEnterRoomIdle: RoomIdleAutoEnterOption = RoomIdleAutoEnterOption.OFF,
    val avatarPalette: AvatarPalette = AvatarPalette.NEON_LIME,
    val customAccentHex: String? = null,
    val customAccentReason: String = "",
    val allowAutonomousColors: Boolean = true,
    val mirrorUserActivitiesInRoom: Boolean = true,
    val retroPixelGridEffect: Boolean = true,
    val followFaceOnScreen: Boolean = false,
    val allowAiEmotionControl: Boolean = true,
    val playRetroReactionSfx: Boolean = true,
    val cameraSensorEnabled: Boolean = true,
    val showCameraOverlay: Boolean = false,
    val showMotorTelemetry: Boolean = true,
    val showFaceContours: Boolean = true,
    val enableHandTracking: Boolean = true,
    val gloveAssistedHandTracking: Boolean = true,
    val preferredCameraLens: CameraLens = CameraLens.FRONT,
    val hasGeminiApiKey: Boolean = false,
    val liveModel: LiveVoiceModel = LiveVoiceModel.GEMINI_LIVE_1,
    val assistantVoice: AssistantVoice = AssistantVoice.CHARON,
    val streamCameraToVoiceAi: Boolean = true,
    val askOutLoudOnUnknownGestures: Boolean = true,
    val autoReactToKnownGestures: Boolean = false,
    val showLiveVoiceCaptions: Boolean = true,
    val companionProactivity: SocialProactivityMode = SocialProactivityMode.FRIEND,
    val reactToAbsenceAndSuddenAppearance: Boolean = true,
    val empatheticEmotionCheckIns: Boolean = true,
    val enableLocalPhoneControl: Boolean = true
)
