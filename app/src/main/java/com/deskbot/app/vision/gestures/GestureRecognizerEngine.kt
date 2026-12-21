package com.deskbot.app.vision.gestures

import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.HandLandmarkPoint
import com.deskbot.app.vision.TrackingSource
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Pure Kotlin Phase 3 gesture engine classifying built-in two-hand (`HEART`, `CROSS`) and
 * single-hand (`THUMBS_UP`, `THUMBS_DOWN`, `OK`, `PEACE`, `OPEN_PALM`, `FIST`, `POINTING`)
 * gestures plus persisted custom gestures, with a 300ms stability debouncer and 1.5s unknown
 * gesture detector (8s cooldown).
 */
class GestureRecognizerEngine(
    private val customRepository: CustomGestureRepository,
    private val stabilityMs: Long = STABILITY_MS,
    private val unknownHoldMs: Long = UNKNOWN_HOLD_MS,
    private val unknownCooldownMs: Long = UNKNOWN_COOLDOWN_MS
) {
    data class EvaluationOutput(
        val activeGesture: GestureMatch? = null,
        val unknownEvent: GestureEvent.UnknownGestureHeld? = null,
        val isFingerGunPoseHeld: Boolean = false
    )

    private var candidateLabel: String? = null
    private var candidateMatch: GestureMatch? = null
    private var candidateStartMs: Long = 0L
    private var debouncedMatch: GestureMatch? = null

    // Unknown gesture steady-hold state
    private var unknownStartMs: Long = 0L
    private var lastAnchorPoints: List<HandLandmarkPoint> = emptyList()
    private var lastUnknownTriggerMs: Long = 0L

    fun evaluate(hands: List<HandDetectionData>, nowMs: Long): EvaluationOutput {
        val skeletonHands = hands.filter {
            it.trackingSource == TrackingSource.HAND_SKELETON && it.landmarks.size >= 21
        }
        if (skeletonHands.isEmpty()) {
            resetTransientState()
            return EvaluationOutput()
        }

        val isFingerGunAim = skeletonHands.any { FingerGunDetector.isFingerGunAimPose(it) }
        val rawMatch = if (isFingerGunAim) null else classifyRaw(skeletonHands)

        // 300ms stability debouncer
        val matchLabel = rawMatch?.label
        if (matchLabel == candidateLabel) {
            if (matchLabel != null && (nowMs - candidateStartMs) >= stabilityMs) {
                debouncedMatch = rawMatch
            } else if (matchLabel == null && (nowMs - candidateStartMs) >= stabilityMs) {
                debouncedMatch = null
            }
        } else {
            candidateLabel = matchLabel
            candidateMatch = rawMatch
            candidateStartMs = nowMs
            if (matchLabel == null) {
                // Allow brief dip before dropping debouncedMatch
            }
        }

        // Unknown gesture steady-hold detector (suppressed while aiming a finger gun)
        var emittedUnknown: GestureEvent.UnknownGestureHeld? = null
        if (rawMatch == null && !isFingerGunAim) {
            val currentAnchors = extractMotionAnchors(skeletonHands)
            val isSteady = isPoseSteady(currentAnchors, lastAnchorPoints)
            lastAnchorPoints = currentAnchors

            if (isSteady) {
                if (unknownStartMs == 0L) {
                    unknownStartMs = nowMs
                } else if ((nowMs - unknownStartMs) >= unknownHoldMs &&
                    (lastUnknownTriggerMs == 0L || (nowMs - lastUnknownTriggerMs) >= unknownCooldownMs)
                ) {
                    val signature = GestureFeatureExtractor.extract(skeletonHands)
                    if (signature != null) {
                        lastUnknownTriggerMs = nowMs
                        unknownStartMs = 0L
                        emittedUnknown = GestureEvent.UnknownGestureHeld(
                            signature = signature,
                            handCount = signature.handCount
                        )
                    }
                }
            } else {
                unknownStartMs = nowMs
            }
        } else {
            unknownStartMs = 0L
            lastAnchorPoints = emptyList()
        }

        return EvaluationOutput(
            activeGesture = debouncedMatch,
            unknownEvent = emittedUnknown,
            isFingerGunPoseHeld = isFingerGunAim
        )
    }

    fun classifyRaw(skeletonHands: List<HandDetectionData>): GestureMatch? {
        if (skeletonHands.isEmpty()) return null

        // 1. Built-in Two-Hand Gestures (checked before single-hand)
        if (skeletonHands.size >= 2) {
            classifyTwoHandBuiltIn(skeletonHands[0], skeletonHands[1])?.let { return it }
        }

        // 2. Single-Hand Built-In Gestures
        for (hand in skeletonHands) {
            classifySingleHandBuiltIn(hand)?.let { return it }
        }

        // 3. Saved Custom Gestures (1-hand or 2-hand)
        val signature = GestureFeatureExtractor.extract(skeletonHands)
        if (signature != null) {
            customRepository.match(signature)?.let { return it }
        }

        return null
    }

    fun resetTransientState() {
        candidateLabel = null
        candidateMatch = null
        candidateStartMs = 0L
        debouncedMatch = null
        unknownStartMs = 0L
        lastAnchorPoints = emptyList()
    }

    private fun classifyTwoHandBuiltIn(h1: HandDetectionData, h2: HandDetectionData): GestureMatch? {
        val l1 = h1.landmarks
        val l2 = h2.landmarks
        val palm1 = dist(l1[0], l1[9]).coerceAtLeast(0.03f)
        val palm2 = dist(l2[0], l2[9]).coerceAtLeast(0.03f)
        val avgPalm = (palm1 + palm2) * 0.5f

        // HEART: both index tips near each other, both thumb tips near each other below index tips,
        // and wrists spread wider than fingertip pinch
        val indexTipDist = dist(l1[8], l2[8])
        val thumbTipDist = dist(l1[4], l2[4])
        val wristDist = dist(l1[0], l2[0])
        val indexMidY = (l1[8].y + l2[8].y) * 0.5f
        val thumbMidY = (l1[4].y + l2[4].y) * 0.5f
        val archOk = thumbMidY > indexMidY + avgPalm * 0.12f

        if (indexTipDist < avgPalm * 1.15f &&
            thumbTipDist < avgPalm * 1.15f &&
            archOk &&
            wristDist > indexTipDist * 1.25f
        ) {
            return GestureMatch(
                label = BuiltInGesture.HEART.displayLabel,
                confidence = 0.94f,
                isCustom = false,
                isTwoHand = true
            )
        }

        // CROSS: index fingers (5->8) or forearm/palm vectors (0->9) crossing near each other in an X
        val indexCross = segmentsCrossOrNearX(l1[5], l1[8], l2[5], l2[8], avgPalm)
        val palmCross = segmentsCrossOrNearX(l1[0], l1[12], l2[0], l2[12], avgPalm)
        if (indexCross || palmCross) {
            return GestureMatch(
                label = BuiltInGesture.CROSS.displayLabel,
                confidence = 0.91f,
                isCustom = false,
                isTwoHand = true
            )
        }

        return null
    }

    private fun classifySingleHandBuiltIn(hand: HandDetectionData): GestureMatch? {
        val lms = hand.landmarks
        if (lms.size < 21) return null
        val f = hand.fingers
        val wrist = lms[0]
        val palmScale = dist(wrist, lms[9]).coerceAtLeast(0.03f)

        // OK: thumb tip (4) touching/very close to index tip (8), middle/ring/pinky extended
        val thumbIndexDist = dist(lms[4], lms[8])
        if (thumbIndexDist < palmScale * 0.44f && f.middle && f.ring && f.pinky) {
            return GestureMatch(
                label = BuiltInGesture.OK.displayLabel,
                confidence = 0.93f,
                isCustom = false,
                isTwoHand = false
            )
        }

        // THUMBS_UP / THUMBS_DOWN: thumb extended, other 4 fingers curled
        if (f.thumb && !f.index && !f.middle && !f.ring && !f.pinky) {
            val thumbTip = lms[4]
            val thumbMcp = lms[2]
            val dy = thumbTip.y - thumbMcp.y
            val dx = abs(thumbTip.x - thumbMcp.x)
            if (dy < -palmScale * 0.18f && abs(dy) > dx * 0.7f) {
                return GestureMatch(
                    label = BuiltInGesture.THUMBS_UP.displayLabel,
                    confidence = 0.95f,
                    isCustom = false,
                    isTwoHand = false
                )
            }
            if (dy > palmScale * 0.18f && dy > dx * 0.7f) {
                return GestureMatch(
                    label = BuiltInGesture.THUMBS_DOWN.displayLabel,
                    confidence = 0.95f,
                    isCustom = false,
                    isTwoHand = false
                )
            }
        }

        // PEACE: index + middle extended and spread, ring + pinky curled
        if (f.index && f.middle && !f.ring && !f.pinky) {
            val spread = dist(lms[8], lms[12])
            if (spread > palmScale * 0.24f) {
                return GestureMatch(
                    label = BuiltInGesture.PEACE.displayLabel,
                    confidence = 0.93f,
                    isCustom = false,
                    isTwoHand = false
                )
            }
        }

        // POINTING: only index extended (do not swallow FINGER_GUN_AIM where thumb hammer is raised)
        if (f.index && !f.middle && !f.ring && !f.pinky && !FingerGunDetector.isFingerGunAimPose(hand)) {
            return GestureMatch(
                label = BuiltInGesture.POINTING.displayLabel,
                confidence = 0.90f,
                isCustom = false,
                isTwoHand = false
            )
        }

        // OPEN_PALM: all 5 fingers extended
        if (f.thumb && f.index && f.middle && f.ring && f.pinky) {
            return GestureMatch(
                label = BuiltInGesture.OPEN_PALM.displayLabel,
                confidence = 0.94f,
                isCustom = false,
                isTwoHand = false
            )
        }

        // FIST: all 5 fingers curled
        if (!f.thumb && !f.index && !f.middle && !f.ring && !f.pinky) {
            return GestureMatch(
                label = BuiltInGesture.FIST.displayLabel,
                confidence = 0.92f,
                isCustom = false,
                isTwoHand = false
            )
        }

        return null
    }

    private fun segmentsCrossOrNearX(
        a1: HandLandmarkPoint,
        a2: HandLandmarkPoint,
        b1: HandLandmarkPoint,
        b2: HandLandmarkPoint,
        avgPalm: Float
    ): Boolean {
        val v1x = a2.x - a1.x
        val v1y = a2.y - a1.y
        val v2x = b2.x - b1.x
        val v2y = b2.y - b1.y
        val m1 = hypot(v1x, v1y)
        val m2 = hypot(v2x, v2y)
        if (m1 < avgPalm * 0.45f || m2 < avgPalm * 0.45f) return false

        val cosAngle = abs((v1x * v2x + v1y * v2y) / (m1 * m2))
        if (cosAngle > 0.72f) return false // nearly parallel, not crossing X

        if (segmentsIntersect(a1, a2, b1, b2)) return true

        val midAx = (a1.x + a2.x) * 0.5f
        val midAy = (a1.y + a2.y) * 0.5f
        val midBx = (b1.x + b2.x) * 0.5f
        val midBy = (b1.y + b2.y) * 0.5f
        return hypot(midAx - midBx, midAy - midBy) < avgPalm * 1.15f
    }

    private fun segmentsIntersect(
        p1: HandLandmarkPoint,
        p2: HandLandmarkPoint,
        q1: HandLandmarkPoint,
        q2: HandLandmarkPoint
    ): Boolean {
        fun orient(a: HandLandmarkPoint, b: HandLandmarkPoint, c: HandLandmarkPoint): Float {
            return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
        }
        val d1 = orient(q1, q2, p1)
        val d2 = orient(q1, q2, p2)
        val d3 = orient(p1, p2, q1)
        val d4 = orient(p1, p2, q2)
        return ((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
            ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
    }

    private fun extractMotionAnchors(hands: List<HandDetectionData>): List<HandLandmarkPoint> {
        return buildList(hands.size * 3) {
            for (h in hands) {
                add(h.landmarks[0])  // wrist
                add(h.landmarks[8])  // index tip
                add(h.landmarks[12]) // middle tip
            }
        }
    }

    private fun isPoseSteady(
        current: List<HandLandmarkPoint>,
        previous: List<HandLandmarkPoint>
    ): Boolean {
        if (previous.size != current.size || current.isEmpty()) return false
        var maxMove = 0f
        for (i in current.indices) {
            val d = dist(current[i], previous[i])
            if (d > maxMove) maxMove = d
        }
        return maxMove <= STEADY_MOTION_MAX
    }

    private fun dist(a: HandLandmarkPoint, b: HandLandmarkPoint): Float {
        return hypot(a.x - b.x, a.y - b.y)
    }

    companion object {
        const val STABILITY_MS = 300L
        const val UNKNOWN_HOLD_MS = 1500L
        const val UNKNOWN_COOLDOWN_MS = 8000L
        private const val STEADY_MOTION_MAX = 0.038f
    }
}
