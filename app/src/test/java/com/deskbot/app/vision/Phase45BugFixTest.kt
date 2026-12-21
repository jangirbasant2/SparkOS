package com.deskbot.app.vision

import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.social.PresenceState
import com.deskbot.app.social.SocialCompanionEngine
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.voice.live.GeminiLiveProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class Phase45BugFixTest {

    // ---- Bug 1: Phantom Arm & False Face-Skin Hand Prevention ----

    @Test
    fun `extractPoseArmFallbacks rejects low visibility or low presence or edge landmarks`() {
        // Case A: shoulder missing/low visibility (< 0.70f) -> zero arms emitted
        val lowShoulder = MutableList(23) { PoseLandmarkInput(0.5f, 0.5f, 0.0f, presence = 0.0f) }
        lowShoulder[11] = PoseLandmarkInput(0.20f, 0.50f, 0.60f, presence = 0.90f)
        lowShoulder[13] = PoseLandmarkInput(0.25f, 0.70f, 0.90f, presence = 0.90f)
        lowShoulder[15] = PoseLandmarkInput(0.30f, 0.50f, 0.90f, presence = 0.90f)
        assertTrue(CoordinateMapper.extractPoseArmFallbacks(lowShoulder, poseInputIsMirrored = false).isEmpty())

        // Case B: wrist low presence (< 0.70f) -> zero arms emitted
        val lowPresence = MutableList(23) { PoseLandmarkInput(0.5f, 0.5f, 0.0f, presence = 0.0f) }
        lowPresence[11] = PoseLandmarkInput(0.20f, 0.50f, 0.90f, presence = 0.90f)
        lowPresence[13] = PoseLandmarkInput(0.25f, 0.70f, 0.90f, presence = 0.90f)
        lowPresence[15] = PoseLandmarkInput(0.30f, 0.50f, 0.90f, presence = 0.50f)
        assertTrue(CoordinateMapper.extractPoseArmFallbacks(lowPresence, poseInputIsMirrored = false).isEmpty())

        // Case C: wrist out of strict interior bounds (e.g. y = 0.99f outside 0.03..0.97) -> rejected
        val edgeWrist = MutableList(23) { PoseLandmarkInput(0.5f, 0.5f, 0.0f, presence = 0.0f) }
        edgeWrist[11] = PoseLandmarkInput(0.20f, 0.50f, 0.90f, presence = 0.90f)
        edgeWrist[13] = PoseLandmarkInput(0.25f, 0.70f, 0.90f, presence = 0.90f)
        edgeWrist[15] = PoseLandmarkInput(0.30f, 0.99f, 0.90f, presence = 0.90f)
        assertTrue(CoordinateMapper.extractPoseArmFallbacks(edgeWrist, poseInputIsMirrored = false).isEmpty())
    }

    @Test
    fun `filterPoseArmFallbacksOutsideFace suppresses phantom arm overlapping face box when no skeleton hands`() {
        val faceBox = NormalizedRect(0.40f, 0.25f, 0.60f, 0.65f)
        val phantomOverFace = HandDetectionData(
            handIndex = 0,
            handedness = Handedness.LEFT,
            confidence = 0.85f,
            trackingSource = TrackingSource.WRIST_FALLBACK,
            elbowPoint = HandLandmarkPoint(0.35f, 0.80f),
            wristPoint = HandLandmarkPoint(0.50f, 0.50f), // inside face box
            palmPointerPoint = HandLandmarkPoint(0.51f, 0.44f)
        )
        val clearOutsideArm = HandDetectionData(
            handIndex = 1,
            handedness = Handedness.RIGHT,
            confidence = 0.85f,
            trackingSource = TrackingSource.WRIST_FALLBACK,
            elbowPoint = HandLandmarkPoint(0.80f, 0.80f),
            wristPoint = HandLandmarkPoint(0.78f, 0.55f),
            palmPointerPoint = HandLandmarkPoint(0.78f, 0.48f)
        )

        val filtered = CoordinateMapper.filterPoseArmFallbacksOutsideFace(
            armFallbacks = listOf(phantomOverFace, clearOutsideArm),
            faceBox = faceBox,
            skeletonHandsCount = 0
        )
        assertEquals(1, filtered.size)
        assertEquals(Handedness.RIGHT, filtered[0].handedness)
    }

    @Test
    fun `filterFalseFaceSkinHands rejects low-confidence hand inside face box while keeping strong or outside hands`() {
        val faceBox = NormalizedRect(0.35f, 0.25f, 0.65f, 0.70f)
        val falseFaceSkinHand = HandDetectionData(
            handIndex = 0,
            handedness = Handedness.LEFT,
            confidence = 0.42f, // < 0.55f
            landmarks = listOf(HandLandmarkPoint(0.50f, 0.48f))
        )
        val realHandNearFace = HandDetectionData(
            handIndex = 1,
            handedness = Handedness.RIGHT,
            confidence = 0.72f, // >= 0.55f
            landmarks = listOf(HandLandmarkPoint(0.50f, 0.48f))
        )
        val weakHandOutsideFace = HandDetectionData(
            handIndex = 2,
            handedness = Handedness.LEFT,
            confidence = 0.42f,
            landmarks = listOf(HandLandmarkPoint(0.15f, 0.55f))
        )

        val filtered = CoordinateMapper.filterFalseFaceSkinHands(
            hands = listOf(falseFaceSkinHand, realHandNearFace, weakHandOutsideFace),
            faceBox = faceBox
        )
        assertEquals(2, filtered.size)
        assertEquals(listOf(1, 2), filtered.map { it.handIndex })

        // Even with high MediaPipe handedness score (0.95f), a 21-landmark miniature skeleton
        // hallucinated completely inside the face box (across nose/mouth) is rejected, while
        // a real hand whose wrist sits below/outside the face box is preserved.
        val faceMaskHallucination = HandDetectionData(
            handIndex = 3,
            handedness = Handedness.RIGHT,
            confidence = 0.95f,
            landmarks = List(21) { i ->
                HandLandmarkPoint(0.45f + (i % 4) * 0.03f, 0.40f + (i / 4) * 0.04f)
            }
        )
        val realHandBesideChin = HandDetectionData(
            handIndex = 4,
            handedness = Handedness.RIGHT,
            confidence = 0.92f,
            landmarks = List(21) { i ->
                HandLandmarkPoint(0.68f + (i % 4) * 0.03f, 0.50f + (i / 4) * 0.06f)
            }
        )
        val maskFiltered = CoordinateMapper.filterFalseFaceSkinHands(
            hands = listOf(faceMaskHallucination, realHandBesideChin),
            faceBox = faceBox
        )
        assertEquals(listOf(4), maskFiltered.map { it.handIndex })
    }

    @Test
    fun `computePoseTarget ignores low-visibility empty room pose hallucinations`() {
        val ghostPose = MutableList(15) { PoseLandmarkInput(0.5f, 0.5f, 0.45f, presence = 0.45f) }
        assertNull(CoordinateMapper.computePoseTarget(ghostPose))

        val lowPresenceHead = MutableList(15) { PoseLandmarkInput(0.5f, 0.5f, 0.80f, presence = 0.50f) }
        assertNull(CoordinateMapper.computePoseTarget(lowPresenceHead))
    }

    // ---- Bug 4: Proactive Leave/Return Timing, Voice Bridge JSON & HUD Label ----

    @Test
    fun `socialCompanion arms in 5s, preserves under 1_5s dropout, fires leave in 3_5s despite voice flag, and returns fast`() {
        val engine = SocialCompanionEngine(random = Random(99))
        engine.reset(nowMs = 0L)

        fun eval(
            t: Long,
            present: Boolean,
            voiceActive: Boolean = false,
            scale: Float = 0.08f
        ) = engine.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = t,
                localHourOfDay = 10,
                hasActiveTarget = present,
                faceScale = scale,
                targetCenter = if (present) NormalizedPoint(0.5f, 0.5f) else null,
                recognizedUserName = "GUEST",
                mouthState = MouthState.IDLE,
                instantEmotion = EmotionKind.NEUTRAL,
                sustainedEmotion = EmotionKind.NEUTRAL,
                isVoiceSessionListening = true,
                isAssistantSpeaking = false,
                isUserVoiceActive = voiceActive,
                isToolOrGestureFlowBusy = false,
                proactivityMode = SocialProactivityMode.FRIEND,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )

        // Present 3.0s -> not yet armed
        val s1 = eval(t = 1_000L, present = true)
        assertTrue(s1.snapshot.presenceHudLabel.startsWith("PRESENT"))
        eval(t = 4_000L, present = true) // accumulated = 3.0s

        // Brief 1.0s dropout (< 1.5s) keeps accumulated presence intact
        val briefDrop = eval(t = 4_100L, present = false)
        assertEquals(PresenceState.BRIEF_ABSENCE, briefDrop.snapshot.presenceState)
        assertNull(briefDrop.trigger)

        // Back at 5.0s -> continues accumulating -> reaches >= 5.0s armed by t = 7.2s
        eval(t = 5_000L, present = true)
        val armed = eval(t = 7_200L, present = true)
        assertEquals("PRESENT (ARMED)", armed.snapshot.presenceHudLabel)

        // Walk out at t = 7.5s, STILL missing at t = 11.1s (> 3.5s) EVEN with residual voiceActive = true
        val absent1 = eval(t = 7_500L, present = false, voiceActive = true)
        assertEquals(PresenceState.BRIEF_ABSENCE, absent1.snapshot.presenceState)
        val absent2 = eval(t = 9_500L, present = false, voiceActive = true)
        assertTrue(absent2.snapshot.presenceHudLabel.startsWith("ABSENT"))
        val leftTrigger = eval(t = 11_100L, present = false, voiceActive = true)
        assertEquals(PresenceState.ABSENT_CALLED, leftTrigger.snapshot.presenceState)
        assertEquals("CALLED", leftTrigger.snapshot.presenceHudLabel)
        assertEquals("USER_LEFT_FRAME", leftTrigger.trigger?.eventType)

        // Settles to AWAY_QUIET immediately
        val awayQuiet = eval(t = 11_500L, present = false)
        assertEquals(PresenceState.AWAY_QUIET, awayQuiet.snapshot.presenceState)
        assertEquals("AWAY", awayQuiet.snapshot.presenceHudLabel)

        // Re-enter after 12s presence cooldown (t = 23_500L) -> fires USER_RETURNED / SUDDEN_APPEARANCE immediately (< 0.5s)
        val returned = eval(t = 23_500L, present = true, scale = 0.08f)
        assertEquals(PresenceState.RETURN_EVENT, returned.snapshot.presenceState)
        assertEquals("RETURNED", returned.snapshot.presenceHudLabel)
        assertNotNull(returned.trigger)
        assertEquals("USER_RETURNED", returned.trigger?.eventType)
    }

    @Test
    fun `geminiLiveProtocol builds official realtimeInput text and audioStreamEnd payloads`() {
        val textJson = JSONObject(GeminiLiveProtocol.buildRealtimeTextJson("Hello \"DeskBot\""))
        assertTrue(textJson.has("realtimeInput"))
        assertEquals(
            "Hello \"DeskBot\"",
            textJson.getJSONObject("realtimeInput").getString("text")
        )

        val audioEndJson = JSONObject(GeminiLiveProtocol.buildRealtimeAudioStreamEndJson())
        assertTrue(audioEndJson.getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))
    }
}
