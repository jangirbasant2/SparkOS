package com.deskbot.app.vision.behavior

import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.NormalizedRect
import com.deskbot.app.vision.TrackingMode
import kotlin.math.abs

/**
 * Lightweight (<0.1ms) local visual activity cue detector feeding `get_live_vision_state()`
 * and `[VISION_CONTEXT]` hints so Spark can mirror Basant's real-world actions promptly
 * alongside low-FPS Gemini video frames.
 */
class UserActivityCueDetector {

    enum class ActivityCue(val label: String) {
        NONE("NONE"),
        USING_PHONE("POSSIBLY_USING_PHONE"),
        WORKING("POSSIBLY_WORKING"),
        EATING_OR_DRINKING("POSSIBLY_EATING_OR_DRINKING"),
        LEFT_TOWARD_WASHROOM("WALKED_LEFT_SIDE"),
        LEFT_TOWARD_OUTSIDE("WALKED_RIGHT_SIDE")
    }

    private var lastKnownCenterX: Float = 0.5f
    private var lastActiveAtMs: Long = 0L
    private var downWithHandStartMs: Long = 0L
    private var focusedSteadyStartMs: Long = 0L
    private var handNearMouthStartMs: Long = 0L
    private var lastExitCue: ActivityCue = ActivityCue.NONE
    private var exitCueUntilMs: Long = 0L

    fun reset() {
        lastKnownCenterX = 0.5f
        lastActiveAtMs = 0L
        downWithHandStartMs = 0L
        focusedSteadyStartMs = 0L
        handNearMouthStartMs = 0L
        lastExitCue = ActivityCue.NONE
        exitCueUntilMs = 0L
    }

    fun detect(
        mode: TrackingMode,
        targetCenterX: Float?,
        faceBox: NormalizedRect?,
        behavior: com.deskbot.app.vision.FaceBehaviorState,
        blendshapes: Map<String, Float>,
        hands: List<HandDetectionData>,
        nowMs: Long
    ): ActivityCue {
        if (mode != TrackingMode.SEARCHING && targetCenterX != null) {
            lastKnownCenterX = targetCenterX
            lastActiveAtMs = nowMs
            lastExitCue = ActivityCue.NONE
        } else {
            downWithHandStartMs = 0L
            focusedSteadyStartMs = 0L
            handNearMouthStartMs = 0L

            // Briefly expose direction of exit right after user steps out left/right
            if (lastActiveAtMs > 0L && (nowMs - lastActiveAtMs) in 200L..6_000L) {
                if (lastExitCue == ActivityCue.NONE) {
                    lastExitCue = when {
                        lastKnownCenterX <= 0.25f -> ActivityCue.LEFT_TOWARD_WASHROOM
                        lastKnownCenterX >= 0.75f -> ActivityCue.LEFT_TOWARD_OUTSIDE
                        else -> ActivityCue.NONE
                    }
                    exitCueUntilMs = nowMs + 6_000L
                }
                if (lastExitCue != ActivityCue.NONE && nowMs <= exitCueUntilMs) {
                    return lastExitCue
                }
            }
            return ActivityCue.NONE
        }

        // 1. Hand near lower face / mouth OR rhythmic chewing hint
        val mouthBandTop = faceBox?.let { it.top + it.height * 0.45f } ?: 0.5f
        val mouthBandBottom = faceBox?.let { it.bottom + 0.08f } ?: 0.85f
        val faceLeft = (faceBox?.left ?: 0.3f) - 0.06f
        val faceRight = (faceBox?.right ?: 0.7f) + 0.06f
        val handNearMouth = hands.any { hand ->
            hand.landmarks.any { pt ->
                pt.x in faceLeft..faceRight && pt.y in mouthBandTop..mouthBandBottom
            }
        }
        val jawOpen = (blendshapes["jawOpen"] ?: 0f).coerceIn(0f, 1f)
        if (handNearMouth || (behavior.mouthState.name == "TALKING" && jawOpen >= 0.25f && hands.isNotEmpty())) {
            if (handNearMouthStartMs == 0L) handNearMouthStartMs = nowMs
            if (nowMs - handNearMouthStartMs >= 650L) {
                return ActivityCue.EATING_OR_DRINKING
            }
        } else {
            handNearMouthStartMs = 0L
        }

        // 2. Looking downward + hand positioned around chest/lower half -> phone usage
        val eyeLookDown = maxOf(
            blendshapes["eyeLookDownLeft"] ?: 0f,
            blendshapes["eyeLookDownRight"] ?: 0f
        )
        val hasLowerHand = hands.any { hand ->
            val wristY = hand.landmarks.firstOrNull()?.y ?: 0f
            wristY >= 0.44f
        }
        if (eyeLookDown >= 0.36f && (hasLowerHand || behavior.attention == AttentionState.LOOKING_AWAY)) {
            if (downWithHandStartMs == 0L) downWithHandStartMs = nowMs
            if (nowMs - downWithHandStartMs >= 1_200L) {
                return ActivityCue.USING_PHONE
            }
        } else {
            downWithHandStartMs = 0L
        }

        // 3. Sustained focused brow/gaze -> working / studying
        if (behavior.sustainedEmotion == EmotionKind.FOCUSED &&
            abs(eyeLookDown) >= 0.15f &&
            behavior.mouthState.name == "IDLE"
        ) {
            if (focusedSteadyStartMs == 0L) focusedSteadyStartMs = nowMs
            if (nowMs - focusedSteadyStartMs >= 1_800L) {
                return ActivityCue.WORKING
            }
        } else {
            focusedSteadyStartMs = 0L
        }

        return ActivityCue.NONE
    }
}
