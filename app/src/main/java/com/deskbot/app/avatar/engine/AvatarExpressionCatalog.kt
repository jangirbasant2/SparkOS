package com.deskbot.app.avatar.engine

/**
 * Categories shown as filter tabs in Settings -> Faces & Trigger Guide.
 */
enum class AvatarExpressionCategory(val label: String, val badgeArgb: Long) {
    GESTURE("GESTURE", 0xFFB8FF00),
    EMOTION("EMOTION", 0xFF00F0FF),
    SOCIAL("SOCIAL", 0xFFFFB000),
    VOICE("VOICE", 0xFF7BFFB2),
    SYSTEM("SYSTEM", 0xFFFF5F7E)
}

/**
 * Unified single-source-of-truth specification for every pixel-art face state and its trigger rule.
 */
data class AvatarExpressionSpec(
    val id: String,
    val expression: AvatarFaceExpression,
    val displayName: String,
    val category: AvatarExpressionCategory,
    val priority: Int,
    val triggerSummary: String,
    val exampleCondition: String,
    val isSpeakingPreview: Boolean = false
)

/**
 * Central catalog used by BOTH [AvatarStateResolver] (priorities/IDs), Gemini Live's
 * self-aware `systemInstruction`, and Settings -> Faces & Trigger Guide.
 */
object AvatarExpressionCatalog {

    val entries: List<AvatarExpressionSpec> = listOf(
        AvatarExpressionSpec(
            id = "SHOT_LEFT_EYE",
            expression = AvatarFaceExpression.SHOT_LEFT_EYE,
            displayName = "SHOT_LEFT_EYE",
            category = AvatarExpressionCategory.GESTURE,
            priority = 0,
            triggerSummary = "Shoot screen-left eye with a LEFT-hand finger gun recoil (or 'bang!') — flashes, sparks 3.5s, reboots, then flashes GRUMPY.",
            exampleCondition = "LEFT hand Finger-Gun 'Bang!'"
        ),
        AvatarExpressionSpec(
            id = "SHOT_RIGHT_EYE",
            expression = AvatarFaceExpression.SHOT_RIGHT_EYE,
            displayName = "SHOT_RIGHT_EYE",
            category = AvatarExpressionCategory.GESTURE,
            priority = 0,
            triggerSummary = "Shoot screen-right eye with a RIGHT-hand finger gun recoil (or 'bang!') — flashes, sparks 3.5s, reboots, then flashes GRUMPY.",
            exampleCondition = "RIGHT hand Finger-Gun 'Bang!'"
        ),
        AvatarExpressionSpec(
            id = "SHOT_BOTH_EYES",
            expression = AvatarFaceExpression.SHOT_BOTH_EYES,
            displayName = "SHOT_BOTH_EYES",
            category = AvatarExpressionCategory.GESTURE,
            priority = 0,
            triggerSummary = "Double finger-gun recoil with BOTH hands within 250ms — sparks both eyes with dizzy wavy mouth & reboot.",
            exampleCondition = "BOTH hands Finger-Gun 'Bang!'"
        ),
        AvatarExpressionSpec(
            id = "GLITCH_ERROR",
            expression = AvatarFaceExpression.GLITCH_ERROR,
            displayName = "GLITCH_ERROR",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 1,
            triggerSummary = "Gemini Live WebSocket drops unexpectedly or a voice/API tool error occurs (2.5s).",
            exampleCondition = "Voice error / WebSocket disconnect"
        ),
        AvatarExpressionSpec(
            id = "CHARGING",
            expression = AvatarFaceExpression.CHARGING,
            displayName = "CHARGING",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 1,
            triggerSummary = "Brief 4-second celebration animation the moment USB / Type-C power is connected.",
            exampleCondition = "Plug in Type-C cable or ask voice"
        ),
        AvatarExpressionSpec(
            id = "NERVOUS_AIM",
            expression = AvatarFaceExpression.NERVOUS_AIM,
            displayName = "NERVOUS_AIM",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Hold a finger-gun aim pose (>250ms) before shooting — wide nervous eyes & animated sweat drop.",
            exampleCondition = "Hold Finger-Gun aim pose"
        ),
        AvatarExpressionSpec(
            id = "GESTURE_HEART",
            expression = AvatarFaceExpression.GESTURE_HEART,
            displayName = "GESTURE_HEART",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Hold a two-hand Heart gesture in view of the camera.",
            exampleCondition = "Hands form HEART"
        ),
        AvatarExpressionSpec(
            id = "STARSTRUCK",
            expression = AvatarFaceExpression.STARSTRUCK,
            displayName = "STARSTRUCK",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 2,
            triggerSummary = "Show a PEACE gesture, reunite after > 15 min away, or Gemini expresses excitement (`set_bot_emotion`).",
            exampleCondition = "PEACE / >15m reunion / AI"
        ),
        AvatarExpressionSpec(
            id = "WINK",
            expression = AvatarFaceExpression.WINK,
            displayName = "WINK",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Show OK hand gesture, friendly proactive check-in, or Gemini teasing/joking (`set_bot_emotion`).",
            exampleCondition = "OK sign / check-in / AI"
        ),
        AvatarExpressionSpec(
            id = "GESTURE_THUMBS_UP",
            expression = AvatarFaceExpression.GESTURE_SPARKLE,
            displayName = "GESTURE_THUMBS_UP",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Give a Thumbs Up gesture in front of DeskBot.",
            exampleCondition = "Hand shows THUMBS UP"
        ),
        AvatarExpressionSpec(
            id = "GRUMPY",
            expression = AvatarFaceExpression.GRUMPY,
            displayName = "GRUMPY",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 2,
            triggerSummary = "THUMBS DOWN gesture, MOCK_ANNOYED pop-in, 1.5s recovery glare after getting shot, or AI emotion.",
            exampleCondition = "THUMBS DOWN / post-shot / AI"
        ),
        AvatarExpressionSpec(
            id = "GESTURE_CROSS",
            expression = AvatarFaceExpression.GESTURE_CROSS,
            displayName = "GESTURE_CROSS",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Form an X Cross gesture with both hands.",
            exampleCondition = "Hands form CROSS"
        ),
        AvatarExpressionSpec(
            id = "CURIOUS",
            expression = AvatarFaceExpression.CURIOUS,
            displayName = "CURIOUS",
            category = AvatarExpressionCategory.GESTURE,
            priority = 2,
            triggerSummary = "Unknown gesture held 1.5s, asking what a pose means, or Gemini curious tone (`set_bot_emotion`).",
            exampleCondition = "Unknown gesture / AI curious"
        ),
        AvatarExpressionSpec(
            id = "SHY_BLUSH",
            expression = AvatarFaceExpression.SHY_BLUSH,
            displayName = "SHY_BLUSH",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Automatically follows GESTURE_HEART for 2.5 seconds, or triggered by Gemini Live (`set_bot_emotion`).",
            exampleCondition = "2.5s post-Heart / AI shy"
        ),
        AvatarExpressionSpec(
            id = "COOL",
            expression = AvatarFaceExpression.COOL,
            displayName = "COOL",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 4,
            triggerSummary = "Phone control action completed, custom gesture saved (3s), or Gemini proud tone (`set_bot_emotion`).",
            exampleCondition = "Phone control / AI proud"
        ),
        AvatarExpressionSpec(
            id = "SPEAKING",
            expression = AvatarFaceExpression.HAPPY,
            displayName = "SPEAKING",
            category = AvatarExpressionCategory.VOICE,
            priority = 4,
            triggerSummary = "Syncs mouth opening dynamically to 24 kHz Gemini Live speech while layering AI face emotions underneath.",
            exampleCondition = "Assistant speaking aloud",
            isSpeakingPreview = true
        ),
        AvatarExpressionSpec(
            id = "SURPRISED",
            expression = AvatarFaceExpression.SURPRISED,
            displayName = "SURPRISED",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 5,
            triggerSummary = "400ms sudden pop-in jump, user SURPRISED expression, or Gemini surprised reaction.",
            exampleCondition = "Sudden pop-in / AI surprised"
        ),
        AvatarExpressionSpec(
            id = "PLAYFUL",
            expression = AvatarFaceExpression.PLAYFUL,
            displayName = "PLAYFUL",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 5,
            triggerSummary = "Playful reaction after startle jump, or Gemini joking/teasing (`set_bot_emotion`).",
            exampleCondition = "Sudden pop-in / AI playful"
        ),
        AvatarExpressionSpec(
            id = "SLEEPING_AWAY",
            expression = AvatarFaceExpression.SLEEPY,
            displayName = "SLEEPING_AWAY",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 5,
            triggerSummary = "User stays out of camera view for 20+ seconds (animated floating Zzz).",
            exampleCondition = "Absent >= 20 seconds"
        ),
        AvatarExpressionSpec(
            id = "DROWSY",
            expression = AvatarFaceExpression.DROWSY,
            displayName = "DROWSY",
            category = AvatarExpressionCategory.EMOTION,
            priority = 5,
            triggerSummary = "User looks drowsy/yawning, 10–20s away wind-down before sleep, or late-night idle (after 11:30 PM).",
            exampleCondition = "Drowsy / 10–20s away / >=23:30"
        ),
        AvatarExpressionSpec(
            id = "HAPPY",
            expression = AvatarFaceExpression.HAPPY,
            displayName = "HAPPY",
            category = AvatarExpressionCategory.EMOTION,
            priority = 6,
            triggerSummary = "User sustains HAPPY smile, cheerful reunion, or Gemini cheerful reply.",
            exampleCondition = "User HAPPY / AI cheerful"
        ),
        AvatarExpressionSpec(
            id = "EMPATHETIC",
            expression = AvatarFaceExpression.EMPATHETIC,
            displayName = "EMPATHETIC",
            category = AvatarExpressionCategory.EMOTION,
            priority = 6,
            triggerSummary = "User shows sustained ANGRY or SAD FACS expression, or Gemini comforting reply.",
            exampleCondition = "User ANGRY/SAD / AI comfort"
        ),
        AvatarExpressionSpec(
            id = "FOCUSED",
            expression = AvatarFaceExpression.FOCUSED,
            displayName = "FOCUSED",
            category = AvatarExpressionCategory.VOICE,
            priority = 6,
            triggerSummary = "User sustains FOCUSED concentration, or Gemini Live is connecting / running a tool.",
            exampleCondition = "Tool call / Sync / User FOCUSED"
        ),
        AvatarExpressionSpec(
            id = "LOW_BATTERY",
            expression = AvatarFaceExpression.LOW_BATTERY,
            displayName = "LOW_BATTERY",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 7,
            triggerSummary = "Phone battery drops to <= 20% while unplugged (preps Phase 12 autonomous charging dock).",
            exampleCondition = "Battery <= 20% & not charging"
        ),
        AvatarExpressionSpec(
            id = "LISTENING",
            expression = AvatarFaceExpression.LISTENING,
            displayName = "LISTENING",
            category = AvatarExpressionCategory.VOICE,
            priority = 8,
            triggerSummary = "Gemini Live microphone is active & listening with bottom equalizer bars.",
            exampleCondition = "Voice state == LISTENING"
        ),
        AvatarExpressionSpec(
            id = "NEUTRAL",
            expression = AvatarFaceExpression.IDLE,
            displayName = "NEUTRAL",
            category = AvatarExpressionCategory.VOICE,
            priority = 9,
            triggerSummary = "Default relaxed face anchored dead-center when present and calm.",
            exampleCondition = "Default idle presence"
        )
    )

    fun aiControllableExpressionNames(): List<String> = listOf(
        "NEUTRAL", "HAPPY", "EMPATHETIC", "SURPRISED", "PLAYFUL", "FOCUSED",
        "CURIOUS", "STARSTRUCK", "COOL", "SHY_BLUSH", "WINK", "GRUMPY", "DROWSY"
    )

    fun specForExpression(
        expression: AvatarFaceExpression,
        isSpeaking: Boolean = false
    ): AvatarExpressionSpec {
        if (isSpeaking && !expression.isDamageOrAimReaction()) {
            return entries.first { it.id == "SPEAKING" }
        }
        return entries.firstOrNull { !it.isSpeakingPreview && it.expression == expression }
            ?: entries.last()
    }
}

private fun AvatarFaceExpression.isDamageOrAimReaction(): Boolean = when (this) {
    AvatarFaceExpression.SHOT_LEFT_EYE,
    AvatarFaceExpression.SHOT_RIGHT_EYE,
    AvatarFaceExpression.SHOT_BOTH_EYES,
    AvatarFaceExpression.NERVOUS_AIM -> true
    else -> false
}
