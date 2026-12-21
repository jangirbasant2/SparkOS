package com.deskbot.app.vision.behavior

import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.NormalizedPoint
import com.deskbot.app.vision.recognition.FaceDescriptorExtractor
import kotlin.math.abs
import kotlin.math.max

/**
 * Legacy Phase 3 expression tag (kept for HUD & Phase 3 compatibility).
 */
enum class ExpressionKind {
    NEUTRAL,
    SMILING,
    SURPRISED,
    FOCUSED,
    DROWSY,
    TALKING
}

/**
 * FACS-accurate 7-state emotional & behavioral classifier (Phase 4.5).
 * Left/right ARKit blendshape pairs are averaged so front-camera mirroring never corrupts scores.
 */
enum class EmotionKind {
    NEUTRAL,
    HAPPY,
    ANGRY,
    SAD,
    SURPRISED,
    FOCUSED,
    DROWSY
}

/**
 * Head-pose attention estimate relative to the camera.
 */
enum class AttentionState(val hudLabel: String) {
    LOOKING_AT_ME("LOOKING"),
    LOOKING_AWAY("AWAY")
}

/**
 * Classifies live FACS emotions ([EmotionKind]) with anti-flicker sustained promotion
 * (`HAPPY`, `ANGRY`, `SAD` require 1.8s continuous evidence; `SURPRISED` promotes in 350ms),
 * mouth activity (`IDLE`, `OPEN`, `TALKING`), and head-pose attention (`LOOKING` / `AWAY`).
 */
class FacialBehaviorClassifier(
    private val talkingWindowMs: Long = TALKING_WINDOW_MS,
    private val hysteresisMs: Long = HYSTERESIS_MS,
    private val sustainedEmotionHoldMs: Long = SUSTAINED_EMOTION_HOLD_MS
) {
    private data class JawSample(val timestampMs: Long, val openness: Float)

    private val jawHistory = ArrayDeque<JawSample>()
    private var blinkStartMs: Long = 0L

    private var stableExpression = ExpressionKind.NEUTRAL
    private var pendingExpression = ExpressionKind.NEUTRAL
    private var pendingExpressionStartMs = 0L

    private var stableEmotion = EmotionKind.NEUTRAL
    private var candidateEmotion = EmotionKind.NEUTRAL
    private var candidateEmotionStartMs = 0L
    private var candidateBreakStartMs = 0L

    private var stableAttention = AttentionState.LOOKING_AT_ME
    private var pendingAttention = AttentionState.LOOKING_AT_ME
    private var pendingAttentionStartMs = 0L

    fun analyze(
        blendshapes: Map<String, Float>,
        innerLipRatio: Float,
        leftEyeOuter: NormalizedPoint?,
        rightEyeOuter: NormalizedPoint?,
        noseBridge: NormalizedPoint?,
        nowMs: Long
    ): FaceBehaviorState {
        val jawOpen = (blendshapes["jawOpen"] ?: 0f).coerceIn(0f, 1f)
        val effectiveOpen = max(jawOpen, innerLipRatio).coerceIn(0f, 1f)

        // Averaged bilateral blendshapes for mirror-invariant FACS scoring
        val smileScore = avgPair(blendshapes, "mouthSmileLeft", "mouthSmileRight")
        val cheekSquint = avgPair(blendshapes, "cheekSquintLeft", "cheekSquintRight")
        val browDown = avgPair(blendshapes, "browDownLeft", "browDownRight")
        val browInnerUp = (blendshapes["browInnerUp"] ?: 0f).coerceIn(0f, 1f)
        val browOuterUp = avgPair(blendshapes, "browOuterUpLeft", "browOuterUpRight")
        val mouthPress = avgPair(blendshapes, "mouthPressLeft", "mouthPressRight")
        val mouthFrown = avgPair(blendshapes, "mouthFrownLeft", "mouthFrownRight")
        val noseSneer = avgPair(blendshapes, "noseSneerLeft", "noseSneerRight")
        val eyeSquint = avgPair(blendshapes, "eyeSquintLeft", "eyeSquintRight")
        val eyeWide = avgPair(blendshapes, "eyeWideLeft", "eyeWideRight")
        val eyeBlinkAvg = avgPair(blendshapes, "eyeBlinkLeft", "eyeBlinkRight")
        val eyeLookDown = avgPair(blendshapes, "eyeLookDownLeft", "eyeLookDownRight")

        val isBlinking = max(
            blendshapes["eyeBlinkLeft"] ?: 0f,
            blendshapes["eyeBlinkRight"] ?: 0f
        ) >= BLINK_THRESHOLD

        if (eyeBlinkAvg >= DROWSY_BLINK_THRESHOLD) {
            if (blinkStartMs == 0L) blinkStartMs = nowMs
        } else {
            blinkStartMs = 0L
        }
        val prolongedBlink = blinkStartMs > 0L && (nowMs - blinkStartMs) >= DROWSY_BLINK_DURATION_MS

        jawHistory.addLast(JawSample(nowMs, effectiveOpen))
        val cutoff = nowMs - talkingWindowMs
        while (jawHistory.isNotEmpty() && jawHistory.first().timestampMs < cutoff) {
            jawHistory.removeFirst()
        }

        val mouthState = classifyMouthState(effectiveOpen)

        val rawAttention = if (leftEyeOuter != null && rightEyeOuter != null && noseBridge != null) {
            val yawAsym = FaceDescriptorExtractor.computeYawAsymmetry(leftEyeOuter, rightEyeOuter, noseBridge)
            if (yawAsym <= ATTENTION_YAW_THRESHOLD) AttentionState.LOOKING_AT_ME else AttentionState.LOOKING_AWAY
        } else {
            AttentionState.LOOKING_AT_ME
        }

        if (rawAttention == pendingAttention) {
            if (nowMs - pendingAttentionStartMs >= hysteresisMs) {
                stableAttention = rawAttention
            }
        } else {
            pendingAttention = rawAttention
            pendingAttentionStartMs = nowMs
        }

        // FACS instant emotion classification (prioritized cleanly so ANGRY vs FOCUSED stays sharp)
        val instantEmotion = when {
            prolongedBlink || (effectiveOpen >= YAWN_JAW_THRESHOLD && mouthState != MouthState.TALKING) ->
                EmotionKind.DROWSY

            (browInnerUp >= 0.25f && eyeWide >= 0.20f) ||
                (browOuterUp >= 0.28f && eyeWide >= 0.20f) ||
                (browInnerUp >= 0.28f && effectiveOpen >= 0.24f) ->
                EmotionKind.SURPRISED

            browDown >= ANGRY_BROW_DOWN_THRESHOLD && (
                mouthPress >= 0.18f ||
                    mouthFrown >= 0.18f ||
                    noseSneer >= 0.18f ||
                    eyeSquint >= 0.32f
                ) ->
                EmotionKind.ANGRY

            smileScore >= SMILE_THRESHOLD && (cheekSquint >= 0.14f || smileScore >= 0.48f) ->
                EmotionKind.HAPPY

            (browInnerUp >= 0.20f && mouthFrown >= 0.18f && smileScore < 0.18f) ||
                (browInnerUp >= 0.15f && mouthFrown >= 0.14f && eyeLookDown >= 0.28f && smileScore < 0.16f) ->
                EmotionKind.SAD

            browDown >= FOCUSED_BROW_THRESHOLD &&
                smileScore < 0.18f &&
                mouthFrown < 0.16f &&
                mouthPress < 0.16f &&
                noseSneer < 0.16f ->
                EmotionKind.FOCUSED

            else ->
                EmotionKind.NEUTRAL
        }

        updateSustainedEmotion(instantEmotion, nowMs)

        // Legacy Phase 3 HUD expression compatibility
        val rawExpression = when {
            instantEmotion == EmotionKind.DROWSY -> ExpressionKind.DROWSY
            instantEmotion == EmotionKind.SURPRISED -> ExpressionKind.SURPRISED
            smileScore >= SMILE_THRESHOLD -> ExpressionKind.SMILING
            mouthState == MouthState.TALKING -> ExpressionKind.TALKING
            instantEmotion == EmotionKind.FOCUSED || instantEmotion == EmotionKind.ANGRY -> ExpressionKind.FOCUSED
            else -> ExpressionKind.NEUTRAL
        }

        if (rawExpression == pendingExpression) {
            if (nowMs - pendingExpressionStartMs >= hysteresisMs) {
                stableExpression = rawExpression
            }
        } else {
            pendingExpression = rawExpression
            pendingExpressionStartMs = nowMs
        }

        return FaceBehaviorState(
            mouthState = mouthState,
            jawOpen = jawOpen,
            innerLipRatio = innerLipRatio.coerceIn(0f, 1f),
            smileScore = smileScore,
            isBlinking = isBlinking,
            expression = stableExpression,
            instantEmotion = instantEmotion,
            sustainedEmotion = stableEmotion,
            attention = stableAttention
        )
    }

    private fun updateSustainedEmotion(instant: EmotionKind, nowMs: Long) {
        if (instant == candidateEmotion) {
            candidateBreakStartMs = 0L
            val requiredHold = requiredHoldMsFor(instant)
            if ((nowMs - candidateEmotionStartMs) >= requiredHold) {
                stableEmotion = instant
            }
        } else {
            // Tolerate brief <=220ms blink/sneeze glitches during long affective holds (HAPPY/ANGRY/SAD)
            val holdingAffective = candidateEmotion == EmotionKind.HAPPY ||
                candidateEmotion == EmotionKind.ANGRY ||
                candidateEmotion == EmotionKind.SAD
            if (holdingAffective && instant != EmotionKind.DROWSY) {
                if (candidateBreakStartMs == 0L) {
                    candidateBreakStartMs = nowMs
                } else if ((nowMs - candidateBreakStartMs) > FLICKER_GRACE_MS) {
                    candidateEmotion = instant
                    candidateEmotionStartMs = nowMs
                    candidateBreakStartMs = 0L
                }
            } else {
                candidateEmotion = instant
                candidateEmotionStartMs = nowMs
                candidateBreakStartMs = 0L
            }
        }
    }

    private fun requiredHoldMsFor(emotion: EmotionKind): Long = when (emotion) {
        EmotionKind.HAPPY, EmotionKind.ANGRY, EmotionKind.SAD -> sustainedEmotionHoldMs
        EmotionKind.SURPRISED -> SURPRISED_HOLD_MS
        EmotionKind.FOCUSED, EmotionKind.DROWSY -> HYSTERESIS_MS
        EmotionKind.NEUTRAL -> NEUTRAL_RESET_HOLD_MS
    }

    fun reset(): FaceBehaviorState {
        jawHistory.clear()
        blinkStartMs = 0L
        stableExpression = ExpressionKind.NEUTRAL
        pendingExpression = ExpressionKind.NEUTRAL
        pendingExpressionStartMs = 0L
        stableEmotion = EmotionKind.NEUTRAL
        candidateEmotion = EmotionKind.NEUTRAL
        candidateEmotionStartMs = 0L
        candidateBreakStartMs = 0L
        stableAttention = AttentionState.LOOKING_AT_ME
        pendingAttention = AttentionState.LOOKING_AT_ME
        pendingAttentionStartMs = 0L
        return FaceBehaviorState()
    }

    private fun classifyMouthState(currentOpen: Float): MouthState {
        if (jawHistory.size < 3) {
            return if (currentOpen >= STEADY_OPEN_THRESHOLD) MouthState.OPEN else MouthState.IDLE
        }

        var minOpen = Float.POSITIVE_INFINITY
        var maxOpen = Float.NEGATIVE_INFINITY
        var totalVariation = 0f
        var prev: Float? = null

        for (sample in jawHistory) {
            if (sample.openness < minOpen) minOpen = sample.openness
            if (sample.openness > maxOpen) maxOpen = sample.openness
            if (prev != null) {
                totalVariation += abs(sample.openness - prev)
            }
            prev = sample.openness
        }

        val range = maxOpen - minOpen
        return when {
            maxOpen >= TALK_PEAK_THRESHOLD &&
                (range >= TALK_RANGE_THRESHOLD || totalVariation >= TALK_VARIATION_THRESHOLD) -> MouthState.TALKING

            currentOpen >= STEADY_OPEN_THRESHOLD -> MouthState.OPEN
            else -> MouthState.IDLE
        }
    }

    private fun avgPair(map: Map<String, Float>, leftKey: String, rightKey: String): Float {
        val l = map[leftKey] ?: 0f
        val r = map[rightKey] ?: 0f
        return ((l + r) * 0.5f).coerceIn(0f, 1f)
    }

    companion object {
        const val TALKING_WINDOW_MS = 500L
        const val HYSTERESIS_MS = 300L
        const val SUSTAINED_EMOTION_HOLD_MS = 1_800L
        const val SURPRISED_HOLD_MS = 350L
        private const val NEUTRAL_RESET_HOLD_MS = 650L
        private const val FLICKER_GRACE_MS = 220L

        private const val BLINK_THRESHOLD = 0.45f
        private const val DROWSY_BLINK_THRESHOLD = 0.45f
        private const val DROWSY_BLINK_DURATION_MS = 450L
        private const val YAWN_JAW_THRESHOLD = 0.55f
        private const val SMILE_THRESHOLD = 0.35f
        private const val ANGRY_BROW_DOWN_THRESHOLD = 0.30f
        private const val FOCUSED_BROW_THRESHOLD = 0.22f
        private const val ATTENTION_YAW_THRESHOLD = 0.28f
        private const val STEADY_OPEN_THRESHOLD = 0.14f
        private const val TALK_PEAK_THRESHOLD = 0.09f
        private const val TALK_RANGE_THRESHOLD = 0.065f
        private const val TALK_VARIATION_THRESHOLD = 0.14f
    }
}
