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
 * Central catalog used by BOTH [AvatarStateResolver] (via priorities/IDs) and the Settings
 * "Faces & Trigger Guide" UI so displayed rules never drift from runtime behavior.
 */
object AvatarExpressionCatalog {

    val entries: List<AvatarExpressionSpec> = listOf(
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
            id = "SPEAKING",
            expression = AvatarFaceExpression.HAPPY,
            displayName = "SPEAKING",
            category = AvatarExpressionCategory.VOICE,
            priority = 2,
            triggerSummary = "Syncs mouth opening dynamically across 5 pixel frames to 24 kHz Gemini Live speech RMS.",
            exampleCondition = "Assistant speaking aloud",
            isSpeakingPreview = true
        ),
        AvatarExpressionSpec(
            id = "GESTURE_HEART",
            expression = AvatarFaceExpression.GESTURE_HEART,
            displayName = "GESTURE_HEART",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Hold a two-hand Heart gesture in view of the camera.",
            exampleCondition = "Hands form HEART"
        ),
        AvatarExpressionSpec(
            id = "STARSTRUCK",
            expression = AvatarFaceExpression.STARSTRUCK,
            displayName = "STARSTRUCK",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 3,
            triggerSummary = "Show a PEACE gesture or return to the desk after being away > 15 minutes.",
            exampleCondition = "PEACE sign or >15m reunion"
        ),
        AvatarExpressionSpec(
            id = "WINK",
            expression = AvatarFaceExpression.WINK,
            displayName = "WINK",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Hold an OK hand gesture or trigger a friendly proactive check-in.",
            exampleCondition = "OK sign or friendly check-in"
        ),
        AvatarExpressionSpec(
            id = "GESTURE_THUMBS_UP",
            expression = AvatarFaceExpression.GESTURE_SPARKLE,
            displayName = "GESTURE_THUMBS_UP",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Give a Thumbs Up gesture in front of DeskBot.",
            exampleCondition = "Hand shows THUMBS UP"
        ),
        AvatarExpressionSpec(
            id = "GRUMPY",
            expression = AvatarFaceExpression.GRUMPY,
            displayName = "GRUMPY",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 3,
            triggerSummary = "Show a Thumbs Down gesture or trigger Mock Annoyed mood on sudden pop-in.",
            exampleCondition = "THUMBS DOWN or sudden mock-annoyed"
        ),
        AvatarExpressionSpec(
            id = "GESTURE_CROSS",
            expression = AvatarFaceExpression.GESTURE_CROSS,
            displayName = "GESTURE_CROSS",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Form an X Cross gesture with both hands.",
            exampleCondition = "Hands form CROSS"
        ),
        AvatarExpressionSpec(
            id = "CURIOUS",
            expression = AvatarFaceExpression.CURIOUS,
            displayName = "CURIOUS",
            category = AvatarExpressionCategory.GESTURE,
            priority = 3,
            triggerSummary = "Hold an unrecognized gesture steady for 1.5s or while DeskBot asks what it means.",
            exampleCondition = "Unknown gesture held 1.5s"
        ),
        AvatarExpressionSpec(
            id = "SHY_BLUSH",
            expression = AvatarFaceExpression.SHY_BLUSH,
            displayName = "SHY_BLUSH",
            category = AvatarExpressionCategory.GESTURE,
            priority = 4,
            triggerSummary = "Automatically follows GESTURE_HEART for 2.5 seconds after releasing Heart, or requested via voice.",
            exampleCondition = "2.5s post-Heart afterglow"
        ),
        AvatarExpressionSpec(
            id = "COOL",
            expression = AvatarFaceExpression.COOL,
            displayName = "COOL",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 5,
            triggerSummary = "Completing a local phone control action (volume, brightness, app, torch) or saving a custom gesture (3s).",
            exampleCondition = "Phone control or gesture learned"
        ),
        AvatarExpressionSpec(
            id = "SURPRISED",
            expression = AvatarFaceExpression.SURPRISED,
            displayName = "SURPRISED",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 6,
            triggerSummary = "400ms startle jump on sudden pop-in after absence, or user sustained SURPRISED expression.",
            exampleCondition = "Sudden pop-in / wide-eyed shock"
        ),
        AvatarExpressionSpec(
            id = "PLAYFUL",
            expression = AvatarFaceExpression.PLAYFUL,
            displayName = "PLAYFUL",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 6,
            triggerSummary = "Playful reaction immediately after the 400ms startle jump when mood is Playfully Startled.",
            exampleCondition = "Sudden pop-in playful follow-up"
        ),
        AvatarExpressionSpec(
            id = "SLEEPING_AWAY",
            expression = AvatarFaceExpression.SLEEPY,
            displayName = "SLEEPING_AWAY",
            category = AvatarExpressionCategory.SOCIAL,
            priority = 6,
            triggerSummary = "User stays out of camera view for 20+ seconds (animated floating Zzz).",
            exampleCondition = "Absent >= 20 seconds"
        ),
        AvatarExpressionSpec(
            id = "DROWSY",
            expression = AvatarFaceExpression.DROWSY,
            displayName = "DROWSY",
            category = AvatarExpressionCategory.EMOTION,
            priority = 6,
            triggerSummary = "User looks drowsy/yawning, 10–20s away wind-down before sleep, or late-night idle (after 11:30 PM).",
            exampleCondition = "User drowsy / 10–20s away / >=23:30"
        ),
        AvatarExpressionSpec(
            id = "HAPPY",
            expression = AvatarFaceExpression.HAPPY,
            displayName = "HAPPY",
            category = AvatarExpressionCategory.EMOTION,
            priority = 7,
            triggerSummary = "User sustains a genuine smile (1.8s+ FACS HAPPY) or happy social celebration.",
            exampleCondition = "User sustained HAPPY"
        ),
        AvatarExpressionSpec(
            id = "EMPATHETIC",
            expression = AvatarFaceExpression.EMPATHETIC,
            displayName = "EMPATHETIC",
            category = AvatarExpressionCategory.EMOTION,
            priority = 7,
            triggerSummary = "User shows sustained ANGRY or SAD FACS expression (calm supportive eyes).",
            exampleCondition = "User sustained ANGRY / SAD"
        ),
        AvatarExpressionSpec(
            id = "FOCUSED",
            expression = AvatarFaceExpression.FOCUSED,
            displayName = "FOCUSED",
            category = AvatarExpressionCategory.VOICE,
            priority = 7,
            triggerSummary = "User sustains FOCUSED concentration, or Gemini Live is connecting / running a tool call.",
            exampleCondition = "Tool call / Sync / User FOCUSED"
        ),
        AvatarExpressionSpec(
            id = "LOW_BATTERY",
            expression = AvatarFaceExpression.LOW_BATTERY,
            displayName = "LOW_BATTERY",
            category = AvatarExpressionCategory.SYSTEM,
            priority = 8,
            triggerSummary = "Phone battery drops to <= 20% while unplugged (preps Phase 12 autonomous charging dock).",
            exampleCondition = "Battery <= 20% & not charging"
        ),
        AvatarExpressionSpec(
            id = "LISTENING",
            expression = AvatarFaceExpression.LISTENING,
            displayName = "LISTENING",
            category = AvatarExpressionCategory.VOICE,
            priority = 9,
            triggerSummary = "Gemini Live microphone is active & listening with bottom equalizer bars.",
            exampleCondition = "Voice state == LISTENING"
        ),
        AvatarExpressionSpec(
            id = "NEUTRAL",
            expression = AvatarFaceExpression.IDLE,
            displayName = "NEUTRAL",
            category = AvatarExpressionCategory.VOICE,
            priority = 10,
            triggerSummary = "Default relaxed face anchored dead-center when present and calm.",
            exampleCondition = "Default idle presence"
        )
    )

    fun specForExpression(
        expression: AvatarFaceExpression,
        isSpeaking: Boolean = false
    ): AvatarExpressionSpec {
        if (isSpeaking) {
            return entries.first { it.id == "SPEAKING" }
        }
        return entries.firstOrNull { !it.isSpeakingPreview && it.expression == expression }
            ?: entries.last()
    }
}
