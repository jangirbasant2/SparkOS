package com.deskbot.app.avatar

import com.deskbot.app.avatar.engine.AvatarExpressionCatalog
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.AvatarSensorInputs
import com.deskbot.app.avatar.engine.AvatarStateResolver
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.sfx.RetroSoundEffectPlayer
import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.FingerStates
import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.HandLandmarkPoint
import com.deskbot.app.vision.Handedness
import com.deskbot.app.vision.TrackingSource
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.FingerGunDetector
import com.deskbot.app.vision.gestures.FingerGunTarget
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.voice.VoiceState
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.TranscriptSentimentMatcher
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase52InteractiveBrainTest {

    private fun buildSidewaysFingerGunHand(
        handedness: Handedness,
        tipY: Float = 0.45f,
        wristY: Float = 0.55f
    ): HandDetectionData {
        val lms = MutableList(21) { HandLandmarkPoint(0.50f, 0.55f, 0f) }
        lms[0] = HandLandmarkPoint(0.45f, wristY, 0f)
        lms[2] = HandLandmarkPoint(0.47f, wristY - 0.05f, 0f)
        lms[4] = HandLandmarkPoint(0.47f, wristY - 0.16f, 0f) // thumb hammer upward
        lms[5] = HandLandmarkPoint(0.54f, wristY - 0.06f, 0f)
        lms[6] = HandLandmarkPoint(0.60f, tipY + 0.01f, 0f)
        lms[8] = HandLandmarkPoint(0.68f, tipY, 0f)           // extended sideways index
        lms[9] = HandLandmarkPoint(0.54f, wristY - 0.12f, 0f) // palm scale ~0.15
        lms[12] = HandLandmarkPoint(0.50f, wristY - 0.03f, 0f)
        return HandDetectionData(
            handIndex = 0,
            handedness = handedness,
            confidence = 0.92f,
            landmarks = lms,
            fingers = FingerStates(thumb = true, index = true, middle = false, ring = false, pinky = false),
            trackingSource = TrackingSource.HAND_SKELETON
        )
    }

    private fun buildForeshortenedStraightAtCameraGunHand(
        handedness: Handedness,
        tipY: Float = 0.48f
    ): HandDetectionData {
        val lms = MutableList(21) { HandLandmarkPoint(0.50f, 0.56f, 0f) }
        lms[0] = HandLandmarkPoint(0.50f, 0.62f, 0f)
        lms[2] = HandLandmarkPoint(0.46f, 0.56f, -0.01f)
        lms[4] = HandLandmarkPoint(0.45f, 0.44f, -0.02f)  // raised thumb hammer
        lms[5] = HandLandmarkPoint(0.52f, 0.49f, -0.02f)
        lms[6] = HandLandmarkPoint(0.52f, 0.49f, -0.045f)
        lms[8] = HandLandmarkPoint(0.52f, tipY, -0.095f)  // foreshortened index pointing straight at camera!
        lms[9] = HandLandmarkPoint(0.50f, 0.48f, -0.01f)  // palm scale ~0.14
        lms[12] = HandLandmarkPoint(0.50f, 0.53f, 0.02f)
        return HandDetectionData(
            handIndex = 0,
            handedness = handedness,
            confidence = 0.89f,
            landmarks = lms,
            // Notice f.index is false due to 2D foreshortening!
            fingers = FingerStates(thumb = true, index = false, middle = false, ring = false, pinky = false),
            trackingSource = TrackingSource.HAND_SKELETON
        )
    }

    @Test
    fun `fingerGunDetector recognizes sideways and foreshortened aim, rejects fist and palm, and triggers recoil`() {
        // 1. Rejects FIST and OPEN_PALM
        val fist = HandDetectionData(
            handIndex = 0,
            handedness = Handedness.RIGHT,
            confidence = 0.9f,
            landmarks = List(21) { HandLandmarkPoint(0.5f, 0.5f, 0f) },
            fingers = FingerStates(thumb = false, index = false, middle = false, ring = false, pinky = false),
            trackingSource = TrackingSource.HAND_SKELETON
        )
        val openPalm = HandDetectionData(
            handIndex = 0,
            handedness = Handedness.RIGHT,
            confidence = 0.9f,
            landmarks = List(21) { HandLandmarkPoint(0.5f, 0.5f, 0f) },
            fingers = FingerStates(thumb = true, index = true, middle = true, ring = true, pinky = true),
            trackingSource = TrackingSource.HAND_SKELETON
        )
        assertFalse(FingerGunDetector.isFingerGunAimPose(fist))
        assertFalse(FingerGunDetector.isFingerGunAimPose(openPalm))

        // 2. Accepts both sideways & straight-at-camera foreshortened poses
        assertTrue(FingerGunDetector.isFingerGunAimPose(buildSidewaysFingerGunHand(Handedness.RIGHT)))
        assertTrue(FingerGunDetector.isFingerGunAimPose(buildForeshortenedStraightAtCameraGunHand(Handedness.LEFT)))

        // 3. Steady aim > 250ms triggers NERVOUS_AIM, sharp upward flick triggers FingerGunShot(RIGHT)
        val detector = FingerGunDetector()
        val e0 = detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.45f)), nowMs = 1_000L)
        assertFalse(e0.nervousAimActive)
        assertNull(e0.shotEvent)

        val eAim = detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.45f)), nowMs = 1_300L)
        assertTrue(eAim.nervousAimActive)
        assertNull(eAim.shotEvent)

        // Sharp upward flick: deltaY = 0.37 - 0.45 = -0.08 (<= -0.055f within 200ms)
        val eShot = detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.37f)), nowMs = 1_390L)
        assertNotNull(eShot.shotEvent)
        assertEquals(FingerGunTarget.RIGHT, eShot.shotEvent?.hand)
        assertFalse(eShot.shotEvent!!.viaAudioBooster)

        // Per-hand cooldown (1500ms) blocks immediate duplicate re-trigger
        val cooldown = detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.25f)), nowMs = 1_500L)
        assertNull(cooldown.shotEvent)

        // 4. Dual-hand simultaneous recoil -> BOTH
        detector.reset()
        detector.evaluate(
            listOf(
                buildSidewaysFingerGunHand(Handedness.LEFT, tipY = 0.50f),
                buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.50f)
            ),
            nowMs = 5_000L
        )
        val dualShot = detector.evaluate(
            listOf(
                buildSidewaysFingerGunHand(Handedness.LEFT, tipY = 0.40f),
                buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.41f)
            ),
            nowMs = 5_100L
        )
        assertEquals(FingerGunTarget.BOTH, dualShot.shotEvent?.hand)
    }

    @Test
    fun `audio booster triggers shot on bang keyword or sharp RMS spike while aiming`() {
        val detector = FingerGunDetector()
        detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.LEFT, tipY = 0.48f)), nowMs = 2_000L)
        detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.LEFT, tipY = 0.445f)), nowMs = 2_090L) // -0.035 < -0.025 (audio threshold)

        val rmsShot = detector.onMicAudioTransient(rmsDelta = 0.32f, rmsLevel = 0.55f, nowMs = 2_100L)
        assertNotNull(rmsShot)
        assertEquals(FingerGunTarget.LEFT, rmsShot?.hand)
        assertTrue(rmsShot!!.viaAudioBooster)

        // Voice keyword "Bang!" trigger
        detector.reset()
        detector.evaluate(listOf(buildSidewaysFingerGunHand(Handedness.RIGHT, tipY = 0.48f)), nowMs = 4_000L)
        val keywordShot = detector.onVoiceBangTranscript("Bang!", nowMs = 4_150L)
        assertNotNull(keywordShot)
        assertEquals(FingerGunTarget.RIGHT, keywordShot?.hand)
        assertTrue(keywordShot!!.viaAudioBooster)
    }

    @Test
    fun `directional perspective maps RIGHT hand to SHOT_RIGHT_EYE and LEFT hand to SHOT_LEFT_EYE`() {
        assertEquals(AvatarFaceExpression.SHOT_RIGHT_EYE, AvatarStateResolver.mapFingerGunTargetToExpression(FingerGunTarget.RIGHT))
        assertEquals(AvatarFaceExpression.SHOT_LEFT_EYE, AvatarStateResolver.mapFingerGunTargetToExpression(FingerGunTarget.LEFT))
        assertEquals(AvatarFaceExpression.SHOT_BOTH_EYES, AvatarStateResolver.mapFingerGunTargetToExpression(FingerGunTarget.BOTH))

        // Priority check: DAMAGE_REACTION overrides AI emotion and HEART gesture
        val shotState = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 3_000L,
                activeShotTarget = FingerGunTarget.RIGHT,
                shotElapsedMs = 800L,
                aiEmotionOverride = AvatarFaceExpression.SHY_BLUSH,
                activeGestureLabel = "HEART"
            )
        )
        assertEquals(AvatarFaceExpression.SHOT_RIGHT_EYE, shotState.expression)
        assertEquals("SHOT_RIGHT_EYE", shotState.activeSpecId)
        assertEquals(FingerGunTarget.RIGHT, shotState.shotTarget)

        // Synthesized retro SFX PCM is non-empty 16-bit audio
        val pcm = RetroSoundEffectPlayer.synthesizeZapPcm24k(gain = 0.42f)
        assertTrue(pcm.size >= 10_000)
    }

    @Test
    fun `set_bot_emotion coexists with live TTS mouth lip-sync and exposes self-aware state in get_live_vision_state`() {
        // 1. Setup JSON declares set_bot_emotion, self-aware instruction, and NO unsafe non-v1beta scheduling keys
        val setupJson = GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore")
        val setup = JSONObject(setupJson).getJSONObject("setup")
        val sysText = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysText.contains("set_bot_emotion"))
        assertTrue(sysText.contains("SHY_BLUSH"))
        assertFalse(setupJson.contains("\"scheduling\""))

        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.contains("set_bot_emotion"))

        // 2. Execute set_bot_emotion in <5ms + inspect get_live_vision_state
        val controller = DeskBotAvatarController()
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult(telemetry = TrackingTelemetry(faceBehavior = FaceBehaviorState())) },
            onSetPreviewVisible = {},
            avatarStateProvider = { controller.resolvedState.value },
            onSetAiEmotion = { expr, sec ->
                val parsed = AvatarFaceExpression.fromNameOrAlias(expr) ?: return@VoiceToolHandler false
                val durMs = ((sec ?: 4.5f) * 1000f).toLong()
                controller.triggerAiEmotion(parsed, durMs, fromExplicitToolCall = true, nowMs = 1_000L)
                true
            }
        )

        val t0 = System.nanoTime()
        val resJson = JSONObject(
            handler.execute(LiveFunctionCall("ai1", "set_bot_emotion", mapOf("expression" to "WINK", "duration_sec" to 5.0)), 1_000L).toolResponseJson
        )
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("Expected <50ms in JVM test (got ${elapsedMs}ms)", elapsedMs < 50L)
        val resp = resJson.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", resp.getString("status"))
        assertEquals(5.0, resp.getDouble("duration_sec"), 1e-3)

        // 3. Verify AI emotion WINK coexists seamlessly with active TTS lip-sync mouth
        val speakingWithAiWink = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 2_000L,
                voiceState = VoiceState.SPEAKING,
                ttsAudioLevel = 0.45f,
                aiEmotionOverride = AvatarFaceExpression.WINK
            )
        )
        assertEquals(AvatarFaceExpression.WINK, speakingWithAiWink.expression)
        assertEquals(MouthShape.WIDE_OPEN, speakingWithAiWink.mouthShape)
        assertTrue(speakingWithAiWink.isSpeaking)

        // 4. Verify get_live_vision_state includes current_avatar_expression & avatar_trigger_reason
        controller.stepAnimationFrame(1_200L)
        val visionJson = JSONObject(
            handler.execute(LiveFunctionCall("v1", "get_live_vision_state", emptyMap()), 1_200L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("WINK", visionJson.getString("current_avatar_expression"))
        assertTrue(visionJson.getString("avatar_trigger_reason").isNotBlank())
    }

    @Test
    fun `transcriptSentimentMatcher maps backup emotional cues when Gemini omitted tool call`() {
        assertEquals(AvatarFaceExpression.PLAYFUL, TranscriptSentimentMatcher.match("Haha that's so good!"))
        assertEquals(AvatarFaceExpression.SURPRISED, TranscriptSentimentMatcher.match("Whoa, wait what happened?"))
        assertEquals(AvatarFaceExpression.EMPATHETIC, TranscriptSentimentMatcher.match("Aww I'm sorry to hear that."))
        assertEquals(AvatarFaceExpression.CURIOUS, TranscriptSentimentMatcher.match("Hmm interesting question..."))
        assertEquals(AvatarFaceExpression.STARSTRUCK, TranscriptSentimentMatcher.match("Awesome job today!"))
        assertNull(TranscriptSentimentMatcher.match("Sure, the time is four PM."))
    }

    @Test
    fun `new expressions exist in AvatarExpressionCatalog with trigger rules`() {
        val ids = AvatarExpressionCatalog.entries.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("NERVOUS_AIM", "SHOT_LEFT_EYE", "SHOT_RIGHT_EYE", "SHOT_BOTH_EYES")))
    }

    private class DummyGestureRepo : CustomGestureRepository {
        private val _g = MutableStateFlow<List<CustomGesture>>(emptyList())
        override val gestures: StateFlow<List<CustomGesture>> = _g
        override fun saveGesture(name: String, signature: GestureFeatureVector) =
            CustomGesture("1", name, signature.handCount, signature.values)
        override fun renameGesture(id: String, newName: String) = Unit
        override fun deleteGesture(id: String) = Unit
        override fun match(signature: GestureFeatureVector): GestureMatch? = CustomGestureMatcher.match(signature, _g.value)
    }
}
