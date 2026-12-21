package com.deskbot.app.vision.gestures

import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.HandLandmarkPoint
import com.deskbot.app.vision.Handedness
import com.deskbot.app.vision.TrackingSource
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Interactive Phase 5.2 Finger-Gun Aim + Upward Recoil ("Bang!") Detector.
 * - Detects finger-gun aiming both sideways and straight at the camera (with z-foreshortening support),
 *   strictly rejecting FIST and OPEN_PALM.
 * - Emits `NERVOUS_AIM` state when held >250ms before shooting.
 * - Triggers `GestureEvent.FingerGunShot(LEFT | RIGHT | BOTH)` on fast upward recoil (`deltaY <= -0.055f`),
 *   or via optional audio "bang!" transient / transcript booster with softer upward flick (`-0.025f`).
 */
class FingerGunDetector {

    data class AimSample(
        val timestampMs: Long,
        val indexTipY: Float,
        val wristY: Float,
        val palmScale: Float,
        val isAimPose: Boolean
    )

    data class DetectorOutput(
        val nervousAimActive: Boolean = false,
        val aimingHands: List<Handedness> = emptyList(),
        val shotEvent: GestureEvent.FingerGunShot? = null
    )

    private class PerHandTrack {
        val history = ArrayDeque<AimSample>(16)
        var aimStartedAtMs: Long = 0L
        var lastAimSeenAtMs: Long = 0L
        var lastShotTriggeredAtMs: Long = -COOLDOWN_MS
        var lastSamplePalmScale: Float = 0.14f
    }

    private val lock = Any()
    private val leftTrack = PerHandTrack()
    private val rightTrack = PerHandTrack()
    private var lastAnySingleShotSide: FingerGunTarget? = null
    private var lastAnySingleShotAtMs: Long = 0L
    private var pendingAudioKeywordAtMs: Long = 0L

    fun reset() {
        synchronized(lock) {
            leftTrack.history.clear()
            leftTrack.aimStartedAtMs = 0L
            leftTrack.lastAimSeenAtMs = 0L
            leftTrack.lastShotTriggeredAtMs = -COOLDOWN_MS
            rightTrack.history.clear()
            rightTrack.aimStartedAtMs = 0L
            rightTrack.lastAimSeenAtMs = 0L
            rightTrack.lastShotTriggeredAtMs = -COOLDOWN_MS
            lastAnySingleShotSide = null
            lastAnySingleShotAtMs = 0L
            pendingAudioKeywordAtMs = 0L
        }
    }

    /**
     * Evaluates current hand skeletons and updates rolling recoil histories.
     */
    fun evaluate(hands: List<HandDetectionData>, nowMs: Long): DetectorOutput {
        synchronized(lock) {
            val skeletons = hands.filter {
                it.trackingSource == TrackingSource.HAND_SKELETON && it.landmarks.size >= 21
            }

            val leftHand = skeletons.firstOrNull { it.handedness == Handedness.LEFT }
            val rightHand = skeletons.firstOrNull { it.handedness == Handedness.RIGHT }
                ?: skeletons.firstOrNull { it.handedness == Handedness.UNKNOWN && leftHand == null }

            val leftFired = processHand(FingerGunTarget.LEFT, leftTrack, leftHand, nowMs)
            val rightFired = processHand(FingerGunTarget.RIGHT, rightTrack, rightHand, nowMs)

            val shotEvent: GestureEvent.FingerGunShot? = when {
                leftFired && rightFired -> {
                    lastAnySingleShotSide = null
                    GestureEvent.FingerGunShot(FingerGunTarget.BOTH, viaAudioBooster = false)
                }
                leftFired -> combineSingleWithRecentPartner(FingerGunTarget.LEFT, nowMs, viaAudio = false)
                rightFired -> combineSingleWithRecentPartner(FingerGunTarget.RIGHT, nowMs, viaAudio = false)
                else -> checkPendingKeywordTrigger(nowMs)
            }

            val aimingHands = buildList(2) {
                if (leftHand != null && isFingerGunAimPose(leftHand)) add(Handedness.LEFT)
                if (rightHand != null && isFingerGunAimPose(rightHand)) add(Handedness.RIGHT)
            }

            val leftNervous = leftTrack.aimStartedAtMs > 0L && (nowMs - leftTrack.aimStartedAtMs) >= NERVOUS_AIM_DELAY_MS
            val rightNervous = rightTrack.aimStartedAtMs > 0L && (nowMs - rightTrack.aimStartedAtMs) >= NERVOUS_AIM_DELAY_MS

            return DetectorOutput(
                nervousAimActive = shotEvent == null && (leftNervous || rightNervous),
                aimingHands = aimingHands,
                shotEvent = shotEvent
            )
        }
    }

    /**
     * Called when mic captures a sudden loud sound ("bang!" / snap / pop) while audio is live.
     */
    fun onMicAudioTransient(rmsDelta: Float, rmsLevel: Float, nowMs: Long): GestureEvent.FingerGunShot? {
        if (rmsLevel < AUDIO_SPIKE_MIN_RMS || rmsDelta < AUDIO_SPIKE_MIN_DELTA) return null
        synchronized(lock) {
            return tryAudioBoostedShot(nowMs, minUpwardDelta = -0.025f)
        }
    }

    /**
     * Called when Gemini Live input transcription hears "bang", "pew", or "boom".
     */
    fun onVoiceBangTranscript(transcript: String, nowMs: Long): GestureEvent.FingerGunShot? {
        val norm = transcript.lowercase()
        if (!BANG_REGEX.containsMatchIn(norm)) return null
        synchronized(lock) {
            pendingAudioKeywordAtMs = nowMs
            val immediate = tryAudioBoostedShot(nowMs, minUpwardDelta = 0.02f) // transcript while aiming fires immediately!
            if (immediate != null) {
                pendingAudioKeywordAtMs = 0L
            }
            return immediate
        }
    }

    private fun processHand(
        side: FingerGunTarget,
        track: PerHandTrack,
        hand: HandDetectionData?,
        nowMs: Long
    ): Boolean {
        if (hand == null || hand.landmarks.size < 21) {
            if (nowMs - track.lastAimSeenAtMs > AIM_GRACE_MS) {
                track.aimStartedAtMs = 0L
                track.history.clear()
            }
            return false
        }

        val lms = hand.landmarks
        val palmScale = hypot(lms[9].x - lms[0].x, lms[9].y - lms[0].y).coerceAtLeast(0.03f)
        track.lastSamplePalmScale = palmScale
        val isAim = isFingerGunAimPose(hand)

        if (isAim) {
            if (track.aimStartedAtMs == 0L) track.aimStartedAtMs = nowMs
            track.lastAimSeenAtMs = nowMs
        } else if (nowMs - track.lastAimSeenAtMs > AIM_GRACE_MS) {
            track.aimStartedAtMs = 0L
        }

        track.history.addLast(
            AimSample(
                timestampMs = nowMs,
                indexTipY = lms[8].y,
                wristY = lms[0].y,
                palmScale = palmScale,
                isAimPose = isAim
            )
        )
        while (track.history.isNotEmpty() && (nowMs - track.history.first().timestampMs) > HISTORY_WINDOW_MS) {
            track.history.removeFirst()
        }

        // Check recoil if aiming now or aimed within the last 180ms
        val wasAimingRecently = track.lastAimSeenAtMs > 0L && (nowMs - track.lastAimSeenAtMs) <= AIM_GRACE_MS
        if (!wasAimingRecently || (nowMs - track.lastShotTriggeredAtMs) < COOLDOWN_MS) {
            return false
        }

        val scaleFactor = (palmScale / 0.14f).coerceIn(0.65f, 1.35f)
        val requiredDeltaY = VISUAL_RECOIL_BASE_DELTA_Y * scaleFactor
        val currentTipY = lms[8].y

        // Compare against earlier baseline points 25..220ms back inside rolling window
        for (sample in track.history) {
            val dt = nowMs - sample.timestampMs
            if (dt in 20L..HISTORY_WINDOW_MS) {
                val deltaTipY = currentTipY - sample.indexTipY
                if (deltaTipY <= requiredDeltaY) {
                    track.lastShotTriggeredAtMs = nowMs
                    track.history.clear()
                    track.aimStartedAtMs = 0L
                    return true
                }
            }
        }
        return false
    }

    private fun tryAudioBoostedShot(nowMs: Long, minUpwardDelta: Float): GestureEvent.FingerGunShot? {
        val leftReady = isTrackAudioReady(leftTrack, nowMs, minUpwardDelta)
        val rightReady = isTrackAudioReady(rightTrack, nowMs, minUpwardDelta)
        val target = when {
            leftReady && rightReady -> FingerGunTarget.BOTH
            leftReady -> FingerGunTarget.LEFT
            rightReady -> FingerGunTarget.RIGHT
            else -> return null
        }
        if (target == FingerGunTarget.LEFT || target == FingerGunTarget.BOTH) {
            leftTrack.lastShotTriggeredAtMs = nowMs
            leftTrack.history.clear()
        }
        if (target == FingerGunTarget.RIGHT || target == FingerGunTarget.BOTH) {
            rightTrack.lastShotTriggeredAtMs = nowMs
            rightTrack.history.clear()
        }
        return GestureEvent.FingerGunShot(target, viaAudioBooster = true)
    }

    private fun checkPendingKeywordTrigger(nowMs: Long): GestureEvent.FingerGunShot? {
        if (pendingAudioKeywordAtMs <= 0L || (nowMs - pendingAudioKeywordAtMs) > KEYWORD_WINDOW_MS) {
            return null
        }
        val boosted = tryAudioBoostedShot(nowMs, minUpwardDelta = 0.02f)
        if (boosted != null) {
            pendingAudioKeywordAtMs = 0L
        }
        return boosted
    }

    private fun isTrackAudioReady(track: PerHandTrack, nowMs: Long, minUpwardDelta: Float): Boolean {
        if (track.lastAimSeenAtMs <= 0L || (nowMs - track.lastAimSeenAtMs) > KEYWORD_WINDOW_MS) return false
        if ((nowMs - track.lastShotTriggeredAtMs) < COOLDOWN_MS) return false
        if (minUpwardDelta >= 0f) return true
        val latest = track.history.lastOrNull() ?: return false
        return track.history.any { (latest.timestampMs - it.timestampMs) in 15L..HISTORY_WINDOW_MS && (latest.indexTipY - it.indexTipY) <= minUpwardDelta }
    }

    private fun combineSingleWithRecentPartner(
        side: FingerGunTarget,
        nowMs: Long,
        viaAudio: Boolean
    ): GestureEvent.FingerGunShot {
        val partner = lastAnySingleShotSide
        val result = if (partner != null && partner != side && (nowMs - lastAnySingleShotAtMs) <= BOTH_SHOTS_WINDOW_MS) {
            lastAnySingleShotSide = null
            FingerGunTarget.BOTH
        } else {
            lastAnySingleShotSide = side
            lastAnySingleShotAtMs = nowMs
            side
        }
        return GestureEvent.FingerGunShot(hand = result, viaAudioBooster = viaAudio)
    }

    companion object {
        const val NERVOUS_AIM_DELAY_MS = 250L
        const val AIM_GRACE_MS = 180L
        const val HISTORY_WINDOW_MS = 220L
        const val COOLDOWN_MS = 1_500L
        const val BOTH_SHOTS_WINDOW_MS = 250L
        const val KEYWORD_WINDOW_MS = 600L
        private const val VISUAL_RECOIL_BASE_DELTA_Y = -0.055f
        private const val AUDIO_SPIKE_MIN_RMS = 0.42f
        private const val AUDIO_SPIKE_MIN_DELTA = 0.24f
        private val BANG_REGEX = Regex("\\b(bang|pew|boom)\\b", RegexOption.IGNORE_CASE)

        /**
         * Returns true when hand forms a finger gun:
         * - Middle, ring, and pinky curled (`!f.middle && !f.ring && !f.pinky`)
         * - Thumb hammer extended upward/outward (`f.thumb` or clear separation above MCP/index base)
         * - Index extended sideways OR foreshortened straight toward the camera (`z` closer to camera & uncurled).
         */
        fun isFingerGunAimPose(hand: HandDetectionData): Boolean {
            if (hand.trackingSource != TrackingSource.HAND_SKELETON || hand.landmarks.size < 21) return false
            val f = hand.fingers
            if (f.middle || f.ring || f.pinky) return false

            val lms = hand.landmarks
            val wrist = lms[0]
            val palmScale = hypot(lms[9].x - wrist.x, lms[9].y - wrist.y).coerceAtLeast(0.03f)

            // Middle/ring/pinky must genuinely be curled closer to palm than index
            val thumbTip = lms[4]
            val thumbMcp = lms[2]
            val thumbUpward = thumbTip.y < thumbMcp.y - palmScale * 0.14f
            val thumbClearOfIndexBase = hypot(thumbTip.x - lms[5].x, thumbTip.y - lms[5].y) > palmScale * 0.42f
            val thumbHammerOk = f.thumb && (thumbUpward || thumbClearOfIndexBase)
            if (!thumbHammerOk) return false

            // Check index extended (sideways/diagonal OR foreshortened straight toward camera)
            if (f.index) return true

            val dWristTip = hypot(lms[8].x - wrist.x, lms[8].y - wrist.y)
            val dWristPip = hypot(lms[6].x - wrist.x, lms[6].y - wrist.y)

            // When pointing straight toward camera, 2D (x,y) foreshortens near knuckle/palm, while 3D depth (z)
            // places index tip distinctly closer to the camera (-z) than knuckle 5, PIP 6, and curled middle tip 12.
            val pointingTowardCamera = lms[8].z < lms[5].z - 0.025f &&
                lms[8].z < lms[6].z - 0.012f &&
                lms[8].z < lms[12].z - 0.020f &&
                dWristTip >= dWristPip * 0.75f

            return pointingTowardCamera
        }
    }
}
