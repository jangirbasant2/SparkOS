package com.deskbot.app.social

import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.devicecontrol.HostPhoneControlGateway
import com.deskbot.app.devicecontrol.PhoneActionToast
import com.deskbot.app.devicecontrol.PhoneControlPermissionStatus
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.NormalizedPoint
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.behavior.FacialBehaviorClassifier
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.junit.Test
import java.util.UUID
import kotlin.random.Random

class Phase45SocialAndControlTest {

    // ---- 1. FACS Emotion Classification + 1.8s Sustained Anti-Flicker Filter ----

    @Test
    fun `facsClassifier differentiates ANGRY vs FOCUSED, is mirror-symmetric, and enforces 1_8s sustained hold`() {
        val classifier = FacialBehaviorClassifier(
            talkingWindowMs = 500L,
            hysteresisMs = 300L,
            sustainedEmotionHoldMs = 1_800L
        )
        val eyeL = NormalizedPoint(0.4f, 0.4f)
        val eyeR = NormalizedPoint(0.6f, 0.4f)
        val nose = NormalizedPoint(0.5f, 0.45f)

        // FOCUSED: moderate browDown, relaxed mouth -> instant == FOCUSED (NOT ANGRY)
        val focused = classifier.analyze(
            blendshapes = mapOf("browDownLeft" to 0.34f, "browDownRight" to 0.36f, "mouthSmileLeft" to 0.05f),
            innerLipRatio = 0.01f,
            leftEyeOuter = eyeL,
            rightEyeOuter = eyeR,
            noseBridge = nose,
            nowMs = 1_000L
        )
        assertEquals(EmotionKind.FOCUSED, focused.instantEmotion)

        // ANGRY: browDown + mouthPress/noseSneer -> instant == ANGRY, sustained waits 1.8s
        classifier.reset()
        val angryMap = mapOf(
            "browDownLeft" to 0.55f,
            "browDownRight" to 0.55f,
            "mouthPressLeft" to 0.35f,
            "mouthPressRight" to 0.35f,
            "noseSneerLeft" to 0.28f
        )
        val angryStart = classifier.analyze(angryMap, 0.02f, eyeL, eyeR, nose, nowMs = 2_000L)
        assertEquals(EmotionKind.ANGRY, angryStart.instantEmotion)
        assertEquals(EmotionKind.NEUTRAL, angryStart.sustainedEmotion)

        val angryMid = classifier.analyze(angryMap, 0.02f, eyeL, eyeR, nose, nowMs = 3_100L)
        assertEquals(EmotionKind.NEUTRAL, angryMid.sustainedEmotion) // 1.1s < 1.8s

        val angrySustained = classifier.analyze(angryMap, 0.02f, eyeL, eyeR, nose, nowMs = 3_850L)
        assertEquals(EmotionKind.ANGRY, angrySustained.sustainedEmotion) // 1.85s >= 1.8s

        // Mirror-symmetric SAD check with eyeLookDown boost + 1.8s hold
        classifier.reset()
        val sadLeftHeavy = mapOf(
            "browInnerUp" to 0.28f,
            "mouthFrownLeft" to 0.40f,
            "mouthFrownRight" to 0.12f,
            "eyeLookDownLeft" to 0.45f,
            "eyeLookDownRight" to 0.25f
        )
        val sadMirrored = mapOf(
            "browInnerUp" to 0.28f,
            "mouthFrownLeft" to 0.12f,
            "mouthFrownRight" to 0.40f,
            "eyeLookDownLeft" to 0.25f,
            "eyeLookDownRight" to 0.45f
        )
        assertEquals(
            EmotionKind.SAD,
            classifier.analyze(sadLeftHeavy, 0.01f, eyeL, eyeR, nose, nowMs = 5_000L).instantEmotion
        )
        assertEquals(
            EmotionKind.SAD,
            classifier.analyze(sadMirrored, 0.01f, eyeL, eyeR, nose, nowMs = 6_900L).sustainedEmotion
        )

        // SURPRISED promotes rapidly within 350ms
        classifier.reset()
        val surprisedMap = mapOf("browInnerUp" to 0.45f, "browOuterUpLeft" to 0.4f, "eyeWideLeft" to 0.35f, "eyeWideRight" to 0.35f, "jawOpen" to 0.35f)
        classifier.analyze(surprisedMap, 0.30f, eyeL, eyeR, nose, nowMs = 8_000L)
        val surprisedSustained = classifier.analyze(surprisedMap, 0.30f, eyeL, eyeR, nose, nowMs = 8_380L)
        assertEquals(EmotionKind.SURPRISED, surprisedSustained.sustainedEmotion)
    }

    // ---- 2. SocialCompanionEngine State Transitions, Cooldowns & Ignore Back-Off ----

    @Test
    fun `socialCompanion transitions PRESENT to BRIEF_ABSENCE to ABSENT_CALLED to AWAY_QUIET to SUDDEN_APPEARANCE cleanly`() {
        val engine = SocialCompanionEngine(random = Random(42))
        engine.reset(nowMs = 1_000L)

        fun eval(
            t: Long,
            present: Boolean = true,
            scale: Float = 0.08f,
            center: NormalizedPoint? = NormalizedPoint(0.5f, 0.5f),
            mouth: MouthState = MouthState.IDLE,
            emotion: EmotionKind = EmotionKind.NEUTRAL,
            proactivity: SocialProactivityMode = SocialProactivityMode.FRIEND,
            assistantSpeaking: Boolean = false
        ) = engine.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = t,
                localHourOfDay = 14,
                hasActiveTarget = present,
                faceScale = scale,
                targetCenter = center,
                recognizedUserName = "Basant",
                mouthState = mouth,
                instantEmotion = emotion,
                sustainedEmotion = emotion,
                isVoiceSessionListening = true,
                isAssistantSpeaking = assistantSpeaking,
                isUserVoiceActive = mouth == MouthState.TALKING,
                isToolOrGestureFlowBusy = false,
                proactivityMode = proactivity,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )

        // Present >= 10s
        assertEquals(PresenceState.PRESENT, eval(t = 1_000L, present = true).snapshot.presenceState)
        assertNull(eval(t = 12_000L, present = true).trigger)

        // Disappear for 3.0s -> BRIEF_ABSENCE (silent, no trigger)
        val brief = eval(t = 15_000L, present = false)
        assertEquals(PresenceState.BRIEF_ABSENCE, brief.snapshot.presenceState)
        assertNull(brief.trigger)

        // Disappear past 4.5s -> ABSENT_CALLED with USER_LEFT_FRAME
        val left = eval(t = 20_000L, present = false)
        assertEquals(PresenceState.ABSENT_CALLED, left.snapshot.presenceState)
        assertEquals("USER_LEFT_FRAME", left.trigger?.eventType)

        // Immediately transitions to AWAY_QUIET and stays quiet
        val quiet = eval(t = 21_000L, present = false)
        assertEquals(PresenceState.AWAY_QUIET, quiet.snapshot.presenceState)
        assertNull(quiet.trigger)

        // Abrupt re-entry after 20s cooldown -> SUDDEN_APPEARANCE + CompanionMood
        val sudden = eval(t = 42_000L, present = true, scale = 0.22f, center = NormalizedPoint(0.55f, 0.45f))
        assertEquals(PresenceState.RETURN_EVENT, sudden.snapshot.presenceState)
        assertEquals("SUDDEN_APPEARANCE", sudden.trigger?.eventType)
        assertNotNull(sudden.trigger?.mood)
        assertTrue(sudden.trigger?.prompt?.contains("AFTERNOON") == true)
    }

    @Test
    fun `socialCompanion enforces cooldowns, never interrupts, and applies ignore backoff`() {
        val engine = SocialCompanionEngine(random = Random(7))
        engine.reset(nowMs = 0L)

        fun evalFriend(
            t: Long,
            emotion: EmotionKind = EmotionKind.NEUTRAL,
            mouth: MouthState = MouthState.IDLE,
            assistantSpeaking: Boolean = false
        ) = engine.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = t,
                localHourOfDay = 20,
                hasActiveTarget = true,
                faceScale = 0.08f,
                targetCenter = NormalizedPoint(0.5f, 0.5f),
                recognizedUserName = "Basant",
                mouthState = mouth,
                instantEmotion = emotion,
                sustainedEmotion = emotion,
                isVoiceSessionListening = true,
                isAssistantSpeaking = assistantSpeaking,
                isUserVoiceActive = mouth == MouthState.TALKING,
                isToolOrGestureFlowBusy = false,
                proactivityMode = SocialProactivityMode.FRIEND,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )

        // Initial presence at t = 1_000
        evalFriend(t = 1_000L)

        // Never interrupts if user or assistant is speaking
        assertNull(evalFriend(t = 90_000L, emotion = EmotionKind.SAD, mouth = MouthState.TALKING).trigger)
        assertNull(evalFriend(t = 95_000L, emotion = EmotionKind.SAD, assistantSpeaking = true).trigger)

        // Valid empathetic SAD trigger once quiet
        val sadRes = evalFriend(t = 100_000L, emotion = EmotionKind.SAD)
        assertEquals("USER_LOOKS_SAD", sadRes.trigger?.eventType)
        assertTrue(sadRes.trigger?.prompt?.contains("Validate their feelings first") == true)

        // Global 75s cooldown blocks immediate HAPPY trigger
        assertNull(evalFriend(t = 120_000L, emotion = EmotionKind.HAPPY).trigger)

        // Proactive check-in after 4m quiet from last conversation activity (t = 100_000 + 240_000 = 340_000)
        val checkin1 = evalFriend(t = 345_000L, emotion = EmotionKind.NEUTRAL)
        assertEquals("PROACTIVE_CHECKIN", checkin1.trigger?.eventType)

        // User ignores > 15s -> ignoredCount increments to 1, doubling interval from 240s to 480s
        val afterIgnore = evalFriend(t = 362_000L, emotion = EmotionKind.NEUTRAL)
        assertEquals(1, afterIgnore.snapshot.ignoredProactiveCount)

        // At 245s later (t = 590_000), STILL blocked because doubled interval is 480s!
        assertNull(evalFriend(t = 590_000L, emotion = EmotionKind.NEUTRAL).trigger)

        // At 485s later (t = 830_000), check-in fires again!
        val checkin2 = evalFriend(t = 830_000L, emotion = EmotionKind.NEUTRAL)
        assertEquals("PROACTIVE_CHECKIN", checkin2.trigger?.eventType)

        // User talks -> ignoredCount resets cleanly to 0
        val spoke = evalFriend(t = 835_000L, mouth = MouthState.TALKING)
        assertEquals(0, spoke.snapshot.ignoredProactiveCount)
    }

    // ---- 3. Gemini Live v1beta VAD Setup JSON + LocalPhoneController Tool Dispatch ----

    @Test
    fun `setup JSON configures v1beta tuned VAD, compression, and local phone tools`() {
        val setup = JSONObject(GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore"))
            .getJSONObject("setup")

        // No unstable v1alpha-only proactivity/affectiveDialog keys in setup
        assertFalse(setup.has("proactivity"))
        assertFalse(setup.has("enableAffectiveDialog"))

        val vad = setup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection")
        assertEquals("START_SENSITIVITY_HIGH", vad.getString("startOfSpeechSensitivity"))
        assertEquals("END_SENSITIVITY_HIGH", vad.getString("endOfSpeechSensitivity"))
        assertEquals(150, vad.getInt("prefixPaddingMs"))
        assertEquals(550, vad.getInt("silenceDurationMs"))

        assertTrue(setup.getJSONObject("contextWindowCompression").has("slidingWindow"))

        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val toolNames = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(toolNames.containsAll(listOf(
            "get_phone_status", "control_volume", "control_media", "toggle_flashlight",
            "set_screen_brightness", "open_installed_app", "set_timer_or_alarm", "phone_navigate"
        )))
    }

    @Test
    fun `voiceToolHandler dispatches local host phone tools cleanly and formats toolResponse`() {
        val fakeGateway = FakePhoneControlGateway()
        var phoneControlEnabled = true
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult() },
            onSetPreviewVisible = {},
            phoneControlGateway = fakeGateway,
            isPhoneControlEnabled = { phoneControlEnabled }
        )

        val volOut = JSONObject(
            handler.execute(LiveFunctionCall("c1", "control_volume", mapOf("action" to "SET", "percent" to 60)), 1000L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", volOut.getString("status"))
        assertEquals(60, volOut.getInt("volume_percent"))
        assertEquals("SET:60", fakeGateway.lastVolumeCall)

        val appOut = JSONObject(
            handler.execute(LiveFunctionCall("c2", "open_installed_app", mapOf("app_name" to "Spotify")), 1100L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("opened", appOut.getString("status"))
        assertEquals("Spotify", fakeGateway.lastAppOpened)

        // When Local Phone Control setting is OFF -> cleanly refuses
        phoneControlEnabled = false
        val disabledOut = JSONObject(
            handler.execute(LiveFunctionCall("c3", "toggle_flashlight", mapOf("enabled" to true)), 1200L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("disabled", disabledOut.getString("status"))
    }

    private fun assertEquals(expected: Any?, actual: Any?) = org.junit.Assert.assertEquals(expected, actual)
    private fun assertNull(obj: Any?) = org.junit.Assert.assertNull(obj)
    private fun assertNotNull(obj: Any?) = org.junit.Assert.assertNotNull(obj)
    private fun assertTrue(cond: Boolean) = org.junit.Assert.assertTrue(cond)
    private fun assertFalse(cond: Boolean) = org.junit.Assert.assertFalse(cond)

    private class FakePhoneControlGateway : HostPhoneControlGateway {
        override val actionToasts: SharedFlow<PhoneActionToast> = MutableSharedFlow()
        override val permissionStatus: StateFlow<PhoneControlPermissionStatus> =
            MutableStateFlow(PhoneControlPermissionStatus())

        var lastVolumeCall: String? = null
        var lastAppOpened: String? = null

        override fun refreshPermissions() = permissionStatus.value
        override fun getPhoneStatusJson() = JSONObject().put("status", "ok").put("battery_percent", 88)
        override fun controlVolumeJson(action: String, percent: Int?): JSONObject {
            lastVolumeCall = "$action:${percent ?: -1}"
            return JSONObject().put("status", "ok").put("volume_percent", percent ?: 50)
        }
        override fun controlMediaJson(command: String) = JSONObject().put("status", "ok").put("command", command)
        override fun toggleFlashlightJson(enabled: Boolean) = JSONObject().put("status", "ok").put("flashlight_on", enabled)
        override fun setScreenBrightnessJson(percent: Int) = JSONObject().put("status", "ok").put("brightness_percent", percent)
        override fun openInstalledAppJson(appName: String): JSONObject {
            lastAppOpened = appName
            return JSONObject().put("status", "opened").put("app_name", appName)
        }
        override fun setTimerOrAlarmJson(type: String, secondsOrHour: Int, minute: Int?, label: String?) =
            JSONObject().put("status", "ok").put("type", type)
        override fun phoneNavigateJson(action: String) =
            JSONObject().put("status", "accessibility_not_enabled")
    }

    private class DummyGestureRepo : CustomGestureRepository {
        private val _g = MutableStateFlow<List<CustomGesture>>(emptyList())
        override val gestures: StateFlow<List<CustomGesture>> = _g
        override fun saveGesture(name: String, signature: GestureFeatureVector) =
            CustomGesture(UUID.randomUUID().toString(), name, signature.handCount, signature.values)
        override fun renameGesture(id: String, newName: String) = Unit
        override fun deleteGesture(id: String) = Unit
        override fun match(signature: GestureFeatureVector): GestureMatch? = CustomGestureMatcher.match(signature, _g.value)
    }
}
