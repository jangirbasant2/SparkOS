package com.deskbot.app.vision

import com.deskbot.app.vision.behavior.ExpressionKind
import com.deskbot.app.vision.behavior.FacialBehaviorClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandAndBehaviorTest {

    @Test
    fun `resolveHandedness flips labels when front camera is mirrored`() {
        assertEquals(Handedness.RIGHT, HandFingerAnalyzer.resolveHandedness("Left", isMirrored = true))
        assertEquals(Handedness.LEFT, HandFingerAnalyzer.resolveHandedness("Right", isMirrored = true))
        assertEquals(Handedness.LEFT, HandFingerAnalyzer.resolveHandedness("Left", isMirrored = false))
        assertEquals(Handedness.RIGHT, HandFingerAnalyzer.resolveHandedness("Right", isMirrored = false))
    }

    @Test
    fun `extractFingerStates detects open palm 5 fingers and fist 0 fingers`() {
        val openPalm = buildSyntheticHand(
            thumbRaised = true,
            indexRaised = true,
            middleRaised = true,
            ringRaised = true,
            pinkyRaised = true
        )
        val openState = HandFingerAnalyzer.extractFingerStates(openPalm)
        assertEquals(5, openState.raisedCount)
        assertTrue(openState.thumb && openState.index && openState.middle && openState.ring && openState.pinky)

        val closedFist = buildSyntheticHand(
            thumbRaised = false,
            indexRaised = false,
            middleRaised = false,
            ringRaised = false,
            pinkyRaised = false
        )
        val fistState = HandFingerAnalyzer.extractFingerStates(closedFist)
        assertEquals(0, fistState.raisedCount)
        assertFalse(fistState.thumb || fistState.index || fistState.middle || fistState.ring || fistState.pinky)
    }

    @Test
    fun `extractFingerStates detects peace sign 2 fingers and summarizes dual hands`() {
        val peaceHand = buildSyntheticHand(
            thumbRaised = false,
            indexRaised = true,
            middleRaised = true,
            ringRaised = false,
            pinkyRaised = false
        )
        val peaceState = HandFingerAnalyzer.extractFingerStates(peaceHand)
        assertEquals(2, peaceState.raisedCount)
        assertTrue(peaceState.index && peaceState.middle)
        assertFalse(peaceState.thumb || peaceState.ring || peaceState.pinky)

        val openFive = buildSyntheticHand(true, true, true, true, true)
        val fiveState = HandFingerAnalyzer.extractFingerStates(openFive)

        val summary = HandFingerAnalyzer.summarize(
            listOf(
                HandDetectionData(0, Handedness.LEFT, 0.95f, peaceHand, emptyList(), peaceState),
                HandDetectionData(1, Handedness.RIGHT, 0.96f, openFive, emptyList(), fiveState)
            )
        )
        assertEquals(2, summary.handCount)
        assertEquals(2, summary.leftRaisedCount)
        assertEquals(5, summary.rightRaisedCount)
        assertEquals(7, summary.totalRaisedCount)
    }

    @Test
    fun `facialBehaviorClassifier distinguishes IDLE, OPEN, and TALKING over 500ms window`() {
        val classifier = FacialBehaviorClassifier(talkingWindowMs = 500L, hysteresisMs = 300L)
        val eyeL = NormalizedPoint(0.4f, 0.4f)
        val eyeR = NormalizedPoint(0.6f, 0.4f)
        val nose = NormalizedPoint(0.5f, 0.45f)

        // Closed mouth
        val idle = classifier.analyze(
            blendshapes = mapOf("jawOpen" to 0.02f),
            innerLipRatio = 0.01f,
            leftEyeOuter = eyeL,
            rightEyeOuter = eyeR,
            noseBridge = nose,
            nowMs = 100L
        )
        assertEquals(MouthState.IDLE, idle.mouthState)

        // Steady open mouth across > 500ms
        classifier.reset()
        classifier.analyze(mapOf("jawOpen" to 0.35f), 0.30f, eyeL, eyeR, nose, nowMs = 1000L)
        classifier.analyze(mapOf("jawOpen" to 0.36f), 0.31f, eyeL, eyeR, nose, nowMs = 1250L)
        val steadyOpen = classifier.analyze(mapOf("jawOpen" to 0.35f), 0.30f, eyeL, eyeR, nose, nowMs = 1500L)
        assertEquals(MouthState.OPEN, steadyOpen.mouthState)

        // Oscillating jaw movement -> TALKING + 300ms hysteresis expression
        classifier.reset()
        classifier.analyze(mapOf("jawOpen" to 0.04f), 0.02f, eyeL, eyeR, nose, nowMs = 2000L)
        classifier.analyze(mapOf("jawOpen" to 0.28f), 0.22f, eyeL, eyeR, nose, nowMs = 2120L)
        classifier.analyze(mapOf("jawOpen" to 0.06f), 0.04f, eyeL, eyeR, nose, nowMs = 2240L)
        val talking = classifier.analyze(
            mapOf("jawOpen" to 0.32f, "mouthSmileLeft" to 0.6f, "mouthSmileRight" to 0.7f, "eyeBlinkLeft" to 0.8f),
            innerLipRatio = 0.26f,
            leftEyeOuter = eyeL,
            rightEyeOuter = eyeR,
            noseBridge = nose,
            nowMs = 2360L
        )
        assertEquals(MouthState.TALKING, talking.mouthState)
        assertEquals(0.65f, talking.smileScore, 1e-4f)
        assertTrue(talking.isBlinking)

        // Hold smile past 300ms hysteresis -> SMILING
        val smiling = classifier.analyze(
            mapOf("mouthSmileLeft" to 0.6f, "mouthSmileRight" to 0.7f),
            innerLipRatio = 0.05f,
            leftEyeOuter = eyeL,
            rightEyeOuter = eyeR,
            noseBridge = nose,
            nowMs = 2700L
        )
        assertEquals(ExpressionKind.SMILING, smiling.expression)
    }

    @Test
    fun `oneEuroFilter adapts smoothly when steady and snaps fast on sudden motion`() {
        val filter = OneEuroFilter1D(minCutoff = 1.6f, beta = 10.0f)
        assertEquals(0.20f, filter.filter(0.20f, 1000L), 1e-4f)
        // Steady small jitter -> heavily damped
        val steady = filter.filter(0.21f, 1050L)
        assertTrue(steady < 0.206f)
        // Sudden fast snap from ~0.20 to 0.80 in 40ms -> snaps fast (> 0.65)
        val snapped = filter.filter(0.80f, 1090L)
        assertTrue(snapped > 0.65f)
    }

    private fun buildSyntheticHand(
        thumbRaised: Boolean,
        indexRaised: Boolean,
        middleRaised: Boolean,
        ringRaised: Boolean,
        pinkyRaised: Boolean
    ): List<HandLandmarkPoint> {
        val pts = MutableList(21) { HandLandmarkPoint(0.5f, 0.6f) }
        pts[0] = HandLandmarkPoint(0.50f, 0.75f) // wrist

        // Thumb (1..4)
        pts[1] = HandLandmarkPoint(0.45f, 0.70f)
        pts[2] = HandLandmarkPoint(0.42f, 0.64f)
        if (thumbRaised) {
            pts[3] = HandLandmarkPoint(0.36f, 0.59f)
            pts[4] = HandLandmarkPoint(0.30f, 0.54f)
        } else {
            pts[3] = HandLandmarkPoint(0.48f, 0.61f)
            pts[4] = HandLandmarkPoint(0.54f, 0.62f)
        }

        // Index (5..8), Middle (9..12), Ring (13..16), Pinky (17..20)
        fun setFinger(baseIdx: Int, x: Float, raised: Boolean) {
            pts[baseIdx] = HandLandmarkPoint(x, 0.55f)
            if (raised) {
                pts[baseIdx + 1] = HandLandmarkPoint(x, 0.45f)
                pts[baseIdx + 2] = HandLandmarkPoint(x, 0.37f)
                pts[baseIdx + 3] = HandLandmarkPoint(x, 0.30f)
            } else {
                pts[baseIdx + 1] = HandLandmarkPoint(x, 0.50f)
                pts[baseIdx + 2] = HandLandmarkPoint(x, 0.58f)
                pts[baseIdx + 3] = HandLandmarkPoint(x, 0.64f)
            }
        }

        setFinger(5, 0.45f, indexRaised)
        setFinger(9, 0.50f, middleRaised)
        setFinger(13, 0.55f, ringRaised)
        setFinger(17, 0.60f, pinkyRaised)
        return pts
    }
}
