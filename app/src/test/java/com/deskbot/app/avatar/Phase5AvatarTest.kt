package com.deskbot.app.avatar

import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarSensorInputs
import com.deskbot.app.avatar.engine.AvatarStateResolver
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.engine.PixelGazeInterpolator
import com.deskbot.app.avatar.engine.PixelStamp16x16
import com.deskbot.app.avatar.studio.CustomPixelPackCodec
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.social.CompanionMood
import com.deskbot.app.social.PresenceState
import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.voice.VoiceState
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5AvatarTest {

    @Test
    fun `appSettings defaults to AVATAR displayMode, cycles cleanly, and aliases palettes`() {
        val defaults = AppSettings()
        assertEquals(DisplayMode.AVATAR, defaults.displayMode)
        assertFalse(defaults.showCameraOverlay)
        assertEquals(AvatarPalette.NEON_LIME, defaults.avatarPalette)
        assertTrue(defaults.retroPixelGridEffect)

        assertEquals(DisplayMode.AVATAR_PIP, DisplayMode.AVATAR.next())
        assertEquals(DisplayMode.CAMERA_DEBUG, DisplayMode.AVATAR_PIP.next())
        assertEquals(DisplayMode.AVATAR, DisplayMode.CAMERA_DEBUG.next())

        assertEquals(AvatarPalette.CYBER_CYAN, AvatarPalette.fromNameOrAlias("cyan"))
        assertEquals(AvatarPalette.RETRO_AMBER, AvatarPalette.fromNameOrAlias("Retro Amber"))
        assertEquals(AvatarPalette.ARCADE_PINK, AvatarPalette.fromNameOrAlias("pink"))
    }

    @Test
    fun `avatarStateResolver maps gaze offsets, gesture priority, sudden jump, and 20s sleep cleanly`() {
        fun inputs(
            nowMs: Long = 10_000L,
            hasTarget: Boolean = true,
            offsetX: Float = 0f,
            offsetY: Float = 0f,
            emotion: EmotionKind = EmotionKind.NEUTRAL,
            gesture: String? = null,
            presence: PresenceState = PresenceState.PRESENT,
            absenceMs: Long = 0L,
            lastEvent: String? = null,
            suddenAtMs: Long = 0L,
            mood: CompanionMood? = null,
            voiceState: VoiceState = VoiceState.OFFLINE,
            ttsRms: Float = 0f,
            micRms: Float = 0f,
            toolBusy: Boolean = false,
            overrideExpr: AvatarFaceExpression? = null
        ) = AvatarSensorInputs(
            nowMs = nowMs,
            hasActiveTarget = hasTarget,
            targetOffsetX = offsetX,
            targetOffsetY = offsetY,
            sustainedEmotion = emotion,
            activeGestureLabel = gesture,
            presenceState = presence,
            absenceDurationMs = absenceMs,
            lastSocialEvent = lastEvent,
            lastSuddenEventAtMs = suddenAtMs,
            lastSuddenMood = mood,
            voiceState = voiceState,
            ttsAudioLevel = ttsRms,
            micAudioLevel = micRms,
            isExecutingToolOrGesture = toolBusy,
            overrideExpression = overrideExpr
        )

        // 1. Live gaze mapping (+1 right, -1 up -> +eyeShiftX, -eyeShiftY)
        val lookRightUp = AvatarStateResolver.resolve(inputs(offsetX = 0.9f, offsetY = -0.8f))
        assertTrue(lookRightUp.eyeShiftGridX >= 2)
        assertTrue(lookRightUp.eyeShiftGridY <= -1)
        assertTrue(lookRightUp.pupilShiftGridX >= lookRightUp.eyeShiftGridX)

        // 2. Gesture priority overrides underlying emotion & listening
        val heart = AvatarStateResolver.resolve(inputs(emotion = EmotionKind.SAD, gesture = "HEART", voiceState = VoiceState.LISTENING))
        assertEquals(AvatarFaceExpression.GESTURE_HEART, heart.expression)
        assertTrue(heart.showHeartBlush)

        assertEquals(AvatarFaceExpression.GESTURE_SPARKLE, AvatarStateResolver.resolve(inputs(gesture = "THUMBS UP")).expression)
        assertEquals(AvatarFaceExpression.GESTURE_CROSS, AvatarStateResolver.resolve(inputs(gesture = "CROSS")).expression)

        // 3. Sudden pop-in triggers 400ms startle jump, then companion mood
        val jump = AvatarStateResolver.resolve(
            inputs(nowMs = 20_250L, lastEvent = "SUDDEN_APPEARANCE", suddenAtMs = 20_000L, mood = CompanionMood.MOCK_ANNOYED)
        )
        assertEquals(AvatarFaceExpression.SURPRISED, jump.expression)
        assertTrue(jump.showStartleSpark)

        val playfulAfterJump = AvatarStateResolver.resolve(
            inputs(nowMs = 20_900L, lastEvent = "SUDDEN_APPEARANCE", suddenAtMs = 20_000L, mood = CompanionMood.MOCK_ANNOYED)
        )
        assertEquals(AvatarFaceExpression.PLAYFUL, playfulAfterJump.expression)

        // 4. Away >= 20s shifts to SLEEPY with floating Zzz particles
        val sleepy = AvatarStateResolver.resolve(
            inputs(hasTarget = false, presence = PresenceState.AWAY_QUIET, absenceMs = 22_000L)
        )
        assertEquals(AvatarFaceExpression.SLEEPY, sleepy.expression)
        assertTrue(sleepy.showZzzParticles)

        // 5. Empathetic emotion & Listening equalizer
        assertEquals(AvatarFaceExpression.EMPATHETIC, AvatarStateResolver.resolve(inputs(emotion = EmotionKind.ANGRY)).expression)
        val listening = AvatarStateResolver.resolve(inputs(voiceState = VoiceState.LISTENING, micRms = 0.65f))
        assertEquals(AvatarFaceExpression.LISTENING, listening.expression)
        assertTrue(listening.isListening)
        assertTrue(listening.equalizerBars.any { it > 0.2f })
    }

    @Test
    fun `voice RMS amplitude maps into 5 crisp mouth lip-sync buckets`() {
        assertEquals(MouthShape.CLOSED, AvatarStateResolver.mapAudioRmsToMouthShape(0.6f, isSpeaking = false, isCheerful = false))
        assertEquals(MouthShape.CLOSED, AvatarStateResolver.mapAudioRmsToMouthShape(0.01f, isSpeaking = true, isCheerful = false))
        assertEquals(MouthShape.SMALL_OVAL, AvatarStateResolver.mapAudioRmsToMouthShape(0.09f, isSpeaking = true, isCheerful = false))
        assertEquals(MouthShape.MEDIUM_OPEN, AvatarStateResolver.mapAudioRmsToMouthShape(0.20f, isSpeaking = true, isCheerful = false))
        assertEquals(MouthShape.HAPPY_TALK, AvatarStateResolver.mapAudioRmsToMouthShape(0.20f, isSpeaking = true, isCheerful = true))
        assertEquals(MouthShape.WIDE_OPEN, AvatarStateResolver.mapAudioRmsToMouthShape(0.45f, isSpeaking = true, isCheerful = false))
    }

    @Test
    fun `customPixelPackCodec round-trips painted 16x16 grids and symmetry`() {
        val painted = PixelStamp16x16.empty()
            .withPixel(2, 4, PixelStamp16x16.CELL_PRIMARY)
            .withPixel(3, 5, PixelStamp16x16.CELL_ACCENT)
        val mirrored = painted.mirroredHorizontally()
        assertEquals(PixelStamp16x16.CELL_PRIMARY, mirrored[13, 4])
        assertEquals(PixelStamp16x16.CELL_ACCENT, mirrored[12, 5])

        val original = CustomPixelPack(
            enabled = true,
            useSymmetryForEyes = true,
            leftEye = painted,
            rightEye = mirrored,
            mouth = PixelStamp16x16.empty().withPixel(8, 8, PixelStamp16x16.CELL_HIGHLIGHT)
        )
        val json = CustomPixelPackCodec.encodeToJson(original)
        val decoded = CustomPixelPackCodec.decodeFromJson(json)
        assertNotNull(decoded)
        decoded!!
        assertTrue(decoded.enabled)
        assertTrue(decoded.useSymmetryForEyes)
        assertEquals(original.leftEye.cells, decoded.leftEye.cells)
        assertEquals(original.rightEye.cells, decoded.rightEye.cells)
        assertEquals(original.mouth.cells, decoded.mouth.cells)
    }

    @Test
    fun `gazeInterpolator converges smoothly toward target without overshoot`() {
        val interpolator = PixelGazeInterpolator()
        repeat(20) {
            interpolator.stepGaze(0.8f, -0.5f, 0.016f)
        }
        assertEquals(0.8f, interpolator.currentX, 0.08f)
        assertEquals(-0.5f, interpolator.currentY, 0.08f)
    }

    @Test
    fun `voice tools declare and execute set_avatar_expression and set_avatar_palette`() {
        val setup = JSONObject(GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore"))
            .getJSONObject("setup")
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.containsAll(listOf("set_camera_preview_visible", "set_avatar_expression", "set_avatar_palette")))

        var lastExpr: String? = null
        var lastPalette: String? = null
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult(telemetry = TrackingTelemetry(faceBehavior = FaceBehaviorState())) },
            onSetPreviewVisible = {},
            onSetAvatarExpression = { expr ->
                lastExpr = AvatarFaceExpression.fromNameOrAlias(expr)?.name
                lastExpr != null
            },
            onSetAvatarPalette = { pal ->
                lastPalette = AvatarPalette.fromNameOrAlias(pal)?.name
                lastPalette != null
            }
        )

        val exprOut = JSONObject(
            handler.execute(LiveFunctionCall("e1", "set_avatar_expression", mapOf("expression" to "HEART")), 1000L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", exprOut.getString("status"))
        assertEquals("GESTURE_HEART", lastExpr)

        val palOut = JSONObject(
            handler.execute(LiveFunctionCall("p1", "set_avatar_palette", mapOf("palette" to "cyan")), 1100L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", palOut.getString("status"))
        assertEquals("CYBER_CYAN", lastPalette)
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
