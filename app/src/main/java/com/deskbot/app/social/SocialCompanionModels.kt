package com.deskbot.app.social

import com.deskbot.app.vision.behavior.EmotionKind

/**
 * Presence state machine tracked across camera presence & absence intervals.
 */
enum class PresenceState {
    PRESENT,
    BRIEF_ABSENCE,
    ABSENT_CALLED,
    AWAY_QUIET,
    RETURN_EVENT
}

/**
 * Weighted playful companion mood picked on sudden pop-in appearances.
 */
enum class CompanionMood {
    PLAYFULLY_STARTLED,
    HAPPY_SURPRISED,
    MOCK_ANNOYED,
    AMUSED
}

/**
 * Emitted proactive prompt dispatched to Gemini Live (`clientContent` with `turnComplete = true`).
 */
data class SocialTrigger(
    val eventType: String,
    val prompt: String,
    val mood: CompanionMood? = null
)

/**
 * Live social state summary rendered on the DeskBot HUD and telemetry logs.
 */
data class SocialStateSnapshot(
    val presenceState: PresenceState = PresenceState.AWAY_QUIET,
    val presenceHudLabel: String = "AWAY",
    val sustainedEmotion: EmotionKind = EmotionKind.NEUTRAL,
    val instantEmotion: EmotionKind = EmotionKind.NEUTRAL,
    val presentDurationMs: Long = 0L,
    val ignoredProactiveCount: Int = 0,
    val lastEventType: String? = null
)
