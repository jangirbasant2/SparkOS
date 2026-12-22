package com.deskbot.app.avatar

import com.deskbot.app.avatar.engine.AvatarExpressionCatalog
import com.deskbot.app.avatar.engine.AvatarExpressionCategory
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarSensorInputs
import com.deskbot.app.avatar.engine.AvatarStateResolver
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.engine.PixelGazeInterpolator
import com.deskbot.app.avatar.engine.PixelSprites
import com.deskbot.app.avatar.engine.PixelStamp16x16
import com.deskbot.app.avatar.studio.CustomPixelPackCodec
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.RoomIdleAutoEnterOption
import com.deskbot.app.social.CompanionMood
import com.deskbot.app.social.PresenceState
import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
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
    fun `appSettings defaults to AVATAR displayMode, center-locked followFace false, and cycles cleanly`() {
        val defaults = AppSettings()
        assertEquals(DisplayMode.AVATAR, defaults.displayMode)
        assertFalse(defaults.showCameraOverlay)
        assertFalse(defaults.followFaceOnScreen)
        assertEquals(AvatarPalette.NEON_LIME, defaults.avatarPalette)
        assertTrue(defaults.retroPixelGridEffect)

        assertEquals(DisplayMode.SPARK_ROOM, DisplayMode.AVATAR.next())
        assertEquals(DisplayMode.AVATAR_PIP, DisplayMode.SPARK_ROOM.next())
        assertEquals(DisplayMode.CAMERA_DEBUG, DisplayMode.AVATAR_PIP.next())
        assertEquals(DisplayMode.AVATAR, DisplayMode.CAMERA_DEBUG.next())
        assertEquals(RoomIdleAutoEnterOption.OFF, defaults.autoEnterRoomIdle)

        assertEquals(AvatarPalette.CYBER_CYAN, AvatarPalette.fromNameOrAlias("cyan"))
        assertEquals(AvatarPalette.RETRO_AMBER, AvatarPalette.fromNameOrAlias("Retro Amber"))
        assertEquals(AvatarPalette.ARCADE_PINK, AvatarPalette.fromNameOrAlias("pink"))
    }

    @Test
    fun `center lock keeps face strictly at zero offset when followFaceOnScreen is false`() {
        val centerLocked = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 10_000L,
                followFaceOnScreen = false,
                hasActiveTarget = true,
                targetOffsetX = 0.92f,
                targetOffsetY = -0.84f
            ),
            smoothedGazeX = 0.92f,
            smoothedGazeY = -0.84f
        )
        assertFalse(centerLocked.followFaceOnScreen)
        assertEquals(0f, centerLocked.gazeX, 1e-5f)
        assertEquals(0f, centerLocked.gazeY, 1e-5f)
        assertEquals(0, centerLocked.eyeShiftGridX)
        assertEquals(0, centerLocked.eyeShiftGridY)
        assertEquals(0, centerLocked.pupilShiftGridX)
        assertEquals(0, centerLocked.pupilShiftGridY)

        // When explicitly enabled, gaze offsets track target coordinates smoothly
        val following = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 10_000L,
                followFaceOnScreen = true,
                hasActiveTarget = true,
                targetOffsetX = 0.92f,
                targetOffsetY = -0.84f
            ),
            smoothedGazeX = 0.92f,
            smoothedGazeY = -0.84f
        )
        assertTrue(following.followFaceOnScreen)
        assertTrue(following.eyeShiftGridX >= 2)
        assertTrue(following.eyeShiftGridY <= -1)
    }

    @Test
    fun `every AvatarExpressionCatalog entry has non-empty trigger rule and valid 16x16 sprites`() {
        assertTrue(AvatarExpressionCatalog.entries.size >= 21)
        val requiredIds = setOf(
            "CURIOUS", "STARSTRUCK", "COOL", "SHY_BLUSH", "WINK",
            "GRUMPY", "DROWSY", "LOW_BATTERY", "CHARGING", "GLITCH_ERROR",
            "NEUTRAL", "HAPPY", "EMPATHETIC", "SURPRISED", "PLAYFUL",
            "FOCUSED", "LISTENING", "SPEAKING", "SLEEPING_AWAY",
            "GESTURE_HEART", "GESTURE_THUMBS_UP", "GESTURE_CROSS"
        )
        val catalogIds = AvatarExpressionCatalog.entries.map { it.id }.toSet()
        assertTrue(catalogIds.containsAll(requiredIds))

        for (spec in AvatarExpressionCatalog.entries) {
            assertTrue("${spec.id} missing triggerSummary", spec.triggerSummary.isNotBlank())
            assertTrue("${spec.id} missing exampleCondition", spec.exampleCondition.isNotBlank())
            val (l, r) = PixelSprites.eyesForExpression(spec.expression, animPhase = 0)
            val m = PixelSprites.mouthForState(
                spec.expression,
                if (spec.isSpeakingPreview) MouthShape.WIDE_OPEN else MouthShape.CLOSED
            )
            assertEquals(PixelStamp16x16.CELL_COUNT, l.cells.size)
            assertEquals(PixelStamp16x16.CELL_COUNT, r.cells.size)
            assertEquals(PixelStamp16x16.CELL_COUNT, m.cells.size)
        }
        assertTrue(AvatarExpressionCatalog.entries.map { it.category }.toSet().containsAll(AvatarExpressionCategory.entries))
    }

    @Test
    fun `deterministic priority resolves all new expressions cleanly`() {
        // 1. GLITCH_ERROR overrides everything non-override
        val glitch = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 1_000L,
                isGlitchErrorActive = true,
                isChargingCelebrationActive = true,
                activeGestureLabel = "HEART"
            )
        )
        assertEquals(AvatarFaceExpression.GLITCH_ERROR, glitch.expression)
        assertTrue(glitch.showGlitchEffect)

        // 2. CHARGING overrides gestures and low battery
        val charging = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 1_000L,
                isChargingCelebrationActive = true,
                activeGestureLabel = "HEART",
                batteryPercent = 12,
                isCharging = true
            )
        )
        assertEquals(AvatarFaceExpression.CHARGING, charging.expression)
        assertTrue(charging.showChargingBolt)

        // 3. Hand gestures & unknown gesture & post-heart shy
        assertEquals(AvatarFaceExpression.STARSTRUCK, AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, activeGestureLabel = "PEACE")).expression)
        assertEquals(AvatarFaceExpression.WINK, AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, activeGestureLabel = "OK")).expression)
        assertEquals(AvatarFaceExpression.GRUMPY, AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, activeGestureLabel = "THUMBS DOWN")).expression)
        val curious = AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, isUnknownGestureRecent = true))
        assertEquals(AvatarFaceExpression.CURIOUS, curious.expression)
        assertTrue(curious.showQuestionSpark)

        val shy = AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, isPostHeartShyActive = true))
        assertEquals(AvatarFaceExpression.SHY_BLUSH, shy.expression)
        assertTrue(shy.showHeartBlush)

        // 4. COOL on phone action completion
        val cool = AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, isCoolFeedbackActive = true))
        assertEquals(AvatarFaceExpression.COOL, cool.expression)

        // 5. Social reactions: sudden jump -> GRUMPY(MOCK_ANNOYED), 10-20s DROWSY, 20s+ SLEEPY, >15m STARSTRUCK
        val jump = AvatarStateResolver.resolve(
            AvatarSensorInputs(nowMs = 20_250L, hasActiveTarget = true, lastSocialEvent = "SUDDEN_APPEARANCE", lastSuddenEventAtMs = 20_000L, lastSuddenMood = CompanionMood.MOCK_ANNOYED)
        )
        assertEquals(AvatarFaceExpression.SURPRISED, jump.expression)

        val grumpyAfterJump = AvatarStateResolver.resolve(
            AvatarSensorInputs(nowMs = 20_900L, hasActiveTarget = true, lastSocialEvent = "SUDDEN_APPEARANCE", lastSuddenEventAtMs = 20_000L, lastSuddenMood = CompanionMood.MOCK_ANNOYED)
        )
        assertEquals(AvatarFaceExpression.GRUMPY, grumpyAfterJump.expression)

        assertEquals(
            AvatarFaceExpression.DROWSY,
            AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, hasActiveTarget = false, presenceState = PresenceState.AWAY_QUIET, absenceDurationMs = 15_000L)).expression
        )
        val sleepy = AvatarStateResolver.resolve(
            AvatarSensorInputs(1_000L, hasActiveTarget = false, presenceState = PresenceState.AWAY_QUIET, absenceDurationMs = 22_000L)
        )
        assertEquals(AvatarFaceExpression.SLEEPY, sleepy.expression)
        assertTrue(sleepy.showZzzParticles)

        // 6. Late night idle -> DROWSY; Battery <= 20% unplugged -> LOW_BATTERY
        assertEquals(
            AvatarFaceExpression.DROWSY,
            AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, hasActiveTarget = true, localHourOfDay = 23, localMinuteOfDay = 45)).expression
        )
        val lowBatt = AvatarStateResolver.resolve(
            AvatarSensorInputs(1_000L, hasActiveTarget = true, batteryPercent = 18, isCharging = false)
        )
        assertEquals(AvatarFaceExpression.LOW_BATTERY, lowBatt.expression)
        assertTrue(lowBatt.showLowBatteryIcon)

        // Battery <= 20% when plugged in does NOT show LOW_BATTERY warning
        assertEquals(
            AvatarFaceExpression.IDLE,
            AvatarStateResolver.resolve(AvatarSensorInputs(1_000L, hasActiveTarget = true, batteryPercent = 18, isCharging = true)).expression
        )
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
    fun `gazeInterpolator converges smoothly toward target and voice tools accept new expressions`() {
        val interpolator = PixelGazeInterpolator()
        repeat(20) {
            interpolator.stepGaze(0.8f, -0.5f, 0.016f)
        }
        assertEquals(0.8f, interpolator.currentX, 0.08f)
        assertEquals(-0.5f, interpolator.currentY, 0.08f)

        val setup = JSONObject(GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore"))
            .getJSONObject("setup")
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.containsAll(listOf("set_camera_preview_visible", "set_avatar_expression", "set_avatar_palette")))

        var lastExpr: String? = null
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult(telemetry = TrackingTelemetry(faceBehavior = FaceBehaviorState())) },
            onSetPreviewVisible = {},
            onSetAvatarExpression = { expr ->
                lastExpr = AvatarFaceExpression.fromNameOrAlias(expr)?.name
                lastExpr != null
            }
        )
        for (alias in listOf("curious", "starstruck", "cool", "shy", "wink", "grumpy", "drowsy", "low_battery", "charging", "glitch_error")) {
            val res = JSONObject(
                handler.execute(LiveFunctionCall("id-$alias", "set_avatar_expression", mapOf("expression" to alias)), 1000L).toolResponseJson
            ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
            assertEquals("ok", res.getString("status"))
        }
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
