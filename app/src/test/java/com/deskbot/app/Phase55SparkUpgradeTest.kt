package com.deskbot.app

import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarSensorInputs
import com.deskbot.app.avatar.engine.AvatarStateResolver
import com.deskbot.app.avatar.engine.ComposedFaceSpec
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.engine.EyePrimitive
import com.deskbot.app.avatar.engine.FaceEffectPrimitive
import com.deskbot.app.avatar.engine.MouthPrimitive
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.engine.PixelSprites
import com.deskbot.app.avatar.engine.PixelStamp16x16
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.devicecontrol.HostPhoneControlGateway
import com.deskbot.app.devicecontrol.PhoneActionToast
import com.deskbot.app.devicecontrol.PhoneControlPermissionStatus
import com.deskbot.app.devicecontrol.RawUiNodeInfo
import com.deskbot.app.devicecontrol.UiTreeSerializer
import com.deskbot.app.memory.InMemoryStorageBackend
import com.deskbot.app.memory.MemoryCompressionOutput
import com.deskbot.app.memory.MemoryFact
import com.deskbot.app.memory.MemorySummarizationClient
import com.deskbot.app.memory.SparkMemoryCompressor
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.social.SocialCompanionEngine
import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.NormalizedPoint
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.random.Random

class Phase55SparkUpgradeTest {

    // ---- 1. Combinatorial Emotional Freedom (`ComposedFaceSpec` + `compose_face`) ----

    @Test
    fun `all 16 eye, 14 mouth, and 10 effect primitives map cleanly and execute via compose_face`() {
        assertEquals(16, EyePrimitive.entries.size)
        assertEquals(14, MouthPrimitive.entries.size)
        assertEquals(10, FaceEffectPrimitive.entries.size)

        for (eye in EyePrimitive.entries) {
            assertEquals(PixelStamp16x16.CELL_COUNT, PixelSprites.eyeForPrimitive(eye, isRightEye = false).cells.size)
            assertEquals(PixelStamp16x16.CELL_COUNT, PixelSprites.eyeForPrimitive(eye, isRightEye = true).cells.size)
        }
        for (mouth in MouthPrimitive.entries) {
            assertEquals(PixelStamp16x16.CELL_COUNT, PixelSprites.mouthForPrimitive(mouth).cells.size)
        }

        // Open eyes allow blink; closed/covered shapes do not
        assertTrue(EyePrimitive.NORMAL.allowsNaturalBlink())
        assertTrue(EyePrimitive.CURIOUS_RAISED.allowsNaturalBlink())
        assertTrue(EyePrimitive.LOOK_LEFT.allowsNaturalBlink())
        assertFalse(EyePrimitive.WINK.allowsNaturalBlink())
        assertFalse(EyePrimitive.SLEEPY.allowsNaturalBlink())
        assertFalse(EyePrimitive.SHADES.allowsNaturalBlink())
        assertFalse(EyePrimitive.X_DAMAGED.allowsNaturalBlink())

        val setupJson = GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore")
        val setup = JSONObject(setupJson).getJSONObject("setup")
        val sysText = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysText.contains("Your name is Spark"))
        assertTrue(sysText.contains("compose_face"))
        assertTrue(sysText.contains("SAFETY GUARDRAIL"))

        val declNames = (0 until setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").length())
            .map { setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(it).getString("name") }
            .toSet()
        assertTrue(
            declNames.containsAll(
                listOf(
                    "compose_face", "remember_fact", "search_memory", "start_fresh_session",
                    "read_screen_ui", "see_current_screen", "click_element", "tap_screen",
                    "swipe_screen", "type_text", "minimize_spark", "maximize_spark"
                )
            )
        )

        val controller = DeskBotAvatarController()
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult(telemetry = TrackingTelemetry(faceBehavior = FaceBehaviorState())) },
            onSetPreviewVisible = {},
            avatarStateProvider = { controller.resolvedState.value },
            onComposeFace = { spec, dur ->
                controller.triggerComposedFace(spec, ((dur ?: 5.0f) * 1000f).toLong(), fromExplicitToolCall = true, nowMs = 1_000L)
                true
            }
        )

        val res = JSONObject(
            handler.execute(
                LiveFunctionCall(
                    id = "cmp-1",
                    name = "compose_face",
                    args = mapOf(
                        "left_eye" to "CURIOUS_RAISED",
                        "right_eye" to "WINK",
                        "mouth" to "CAT_W",
                        "effect" to "ANGER_VEIN",
                        "duration_sec" to 6.0
                    )
                ),
                nowMs = 1_000L
            ).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", res.getString("status"))
        assertEquals("CURIOUS_RAISED", res.getString("left_eye"))
        assertEquals("WINK", res.getString("right_eye"))
        assertEquals("CAT_W", res.getString("mouth"))
        assertEquals("ANGER_VEIN", res.getString("effect"))

        controller.stepAnimationFrame(1_200L)
        val resolved = controller.resolvedState.value
        assertEquals("COMPOSED_FACE", resolved.activeSpecId)
        assertNotNull(resolved.composedFace)
        assertEquals(EyePrimitive.CURIOUS_RAISED, resolved.composedFace?.leftEye)
        assertEquals(EyePrimitive.WINK, resolved.composedFace?.rightEye)
        assertEquals(MouthPrimitive.CAT_W, resolved.composedFace?.mouth)
        assertEquals(FaceEffectPrimitive.ANGER_VEIN, resolved.composedFace?.effect)
        assertTrue(resolved.showAngerVein)

        // While Spark is speaking, dynamic lip-sync mouth overlays on top cleanly while keeping eyes & effect
        val speakingComposed = AvatarStateResolver.resolve(
            AvatarSensorInputs(
                nowMs = 1_500L,
                voiceState = VoiceState.SPEAKING,
                ttsAudioLevel = 0.50f,
                aiComposedFaceOverride = resolved.composedFace
            )
        )
        assertEquals("COMPOSED_FACE", speakingComposed.activeSpecId)
        assertEquals(MouthShape.WIDE_OPEN, speakingComposed.mouthShape)
        assertEquals(EyePrimitive.CURIOUS_RAISED, speakingComposed.composedFace?.leftEye)
        assertEquals(EyePrimitive.WINK, speakingComposed.composedFace?.rightEye)
    }

    // ---- 2. SparkMemoryManager Persistence, Compression, Normal Continuity & Fresh Start Isolation ----

    @Test
    fun `memoryManager persists compressed history, restores across Normal sessions, and isolates Fresh Start without deleting history`() = runBlocking {
        val backend = InMemoryStorageBackend()
        var clock = 1_734_800_000_000L
        val fakeSummarizer = object : MemorySummarizationClient {
            var calls = 0
            override suspend fun compress(
                apiKey: String,
                existingFacts: List<MemoryFact>,
                existingHistoryMarkdown: String,
                rawTranscript: String,
                dateLabel: String
            ): Result<MemoryCompressionOutput> {
                calls++
                return Result.success(
                    MemoryCompressionOutput(
                        extractedFacts = listOf("PREFERENCE" to "User drinks black coffee every morning"),
                        sessionSummary = "Discussed morning coffee and Spark setup.",
                        rolledHistoryMarkdown = "# Spark Memory History\n\n## $dateLabel\n- Discussed morning coffee and Spark setup.\n"
                    )
                )
            }
        }

        val mgr = SparkMemoryManager(
            storage = backend,
            summarizationClient = fakeSummarizer,
            apiKeyProvider = { "AIzaTest" },
            nowMsProvider = { clock }
        )

        // 1. Store and deduplicate facts
        mgr.rememberFact("PEOPLE", "User's name is Basant")
        mgr.rememberFact("PEOPLE", "User's name is Basant.") // deduplicated!
        mgr.rememberFact("PROJECT", "Building Spark desktop AI companion")
        assertEquals(2, mgr.uiSnapshot.value.facts.size)

        // 2. Normal session records transcript and compresses cleanly
        val normalPrompt1 = mgr.startSession(freshStart = false)
        assertTrue(normalPrompt1.contains("Basant"))
        mgr.recordTurn("user", "Hey Spark, I love black coffee in the morning.")
        mgr.recordTurn("assistant", "Noted! Morning black coffee sounds great.")
        val compressed = mgr.compressPendingTranscriptsAsync(reason = "manual")
        assertNotNull(compressed)
        assertEquals(1, fakeSummarizer.calls)
        assertTrue(backend.readText(SparkMemoryManager.COMPRESSED_HISTORY_FILE)?.contains("morning coffee") == true)
        assertEquals(3, mgr.uiSnapshot.value.facts.size)
        assertTrue(backend.listFiles(SparkMemoryManager.SESSIONS_DIR).isNotEmpty())

        // 3. Subsequent Normal session loads core facts + compressed history automatically
        val normalPrompt2 = mgr.startSession(freshStart = false)
        assertTrue(normalPrompt2.contains("LONG_TERM_MEMORY"))
        assertTrue(normalPrompt2.contains("Basant"))
        assertTrue(normalPrompt2.contains("Discussed morning coffee"))

        // 4. Fresh Start (Single-Session Clean Slate ONLY) injects ZERO historical context
        val freshPrompt = mgr.startSession(freshStart = true)
        assertEquals("", freshPrompt)
        assertTrue(mgr.isFreshStartSession)

        // Chat recorded during Fresh Start stays isolated from sessions/ & disk history
        val sessionFilesBeforeFresh = backend.listFiles(SparkMemoryManager.SESSIONS_DIR).size
        val historyBeforeFresh = backend.readText(SparkMemoryManager.COMPRESSED_HISTORY_FILE)
        mgr.recordTurn("user", "Secret temporary fresh-start chatter that should stay isolated")
        mgr.recordTurn("assistant", "Keeping this clean-slate session temporary!")
        assertEquals(sessionFilesBeforeFresh, backend.listFiles(SparkMemoryManager.SESSIONS_DIR).size)
        assertEquals(historyBeforeFresh, backend.readText(SparkMemoryManager.COMPRESSED_HISTORY_FILE))

        // Explicit remember_fact STILL persists cleanly even during Fresh Start!
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult() },
            onSetPreviewVisible = {},
            memoryManager = mgr
        )
        val remRes = JSONObject(
            handler.execute(
                LiveFunctionCall("mem1", "remember_fact", mapOf("category" to "PREFERENCE", "fact" to "Prefers synthwave music at night")),
                1_000L
            ).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("saved", remRes.getString("status"))

        // Search finds newly saved fact & earlier compressed history
        val searchRes = JSONObject(
            handler.execute(LiveFunctionCall("mem2", "search_memory", mapOf("query" to "synthwave")), 1_100L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals(1, searchRes.getJSONArray("facts").length())

        // End Fresh Start -> permanent disk intact -> NEXT Normal session immediately restores full history!
        mgr.endSession()
        assertFalse(mgr.isFreshStartSession)
        val restoredNormalPrompt = mgr.startSession(freshStart = false)
        assertTrue(restoredNormalPrompt.contains("Basant"))
        assertTrue(restoredNormalPrompt.contains("Discussed morning coffee"))
        assertTrue(restoredNormalPrompt.contains("synthwave"))
    }

    @Test
    fun `memoryCompressor extractive fallback summarizes offline conversations reliably`() {
        val raw = """
            USER: My name is Basant and I am working on DeskBot.
            SPARK: Nice to meet you!
            USER: I really love retro pixel art displays.
        """.trimIndent()
        val out = SparkMemoryCompressor.extractiveFallback(
            existingHistoryMarkdown = "# Spark Memory History\n",
            rawTranscript = raw,
            dateLabel = "2026-12-21 23:00"
        )
        assertTrue(out.extractedFacts.any { it.second.contains("Basant") })
        assertTrue(out.extractedFacts.any { it.second.contains("retro pixel art") })
        assertTrue(out.rolledHistoryMarkdown.contains("2026-12-21 23:00"))
    }

    // ---- 3. Settings-Only Camera OFF pauses presence triggers safely ----

    @Test
    fun `cameraOff disables presence triggers in SocialCompanionEngine without false left-frame events`() {
        assertTrue(AppSettings().cameraSensorEnabled)
        val social = SocialCompanionEngine(random = Random(12))
        social.reset(nowMs = 0L)

        // Arm presence while Camera Sensor is ON for 6 seconds
        social.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = 1_000L,
                localHourOfDay = 15,
                isCameraSensorEnabled = true,
                hasActiveTarget = true,
                faceScale = 0.09f,
                targetCenter = NormalizedPoint(0.5f, 0.5f),
                recognizedUserName = "Basant",
                mouthState = MouthState.IDLE,
                instantEmotion = EmotionKind.NEUTRAL,
                sustainedEmotion = EmotionKind.NEUTRAL,
                isVoiceSessionListening = true,
                isAssistantSpeaking = false,
                isUserVoiceActive = false,
                isToolOrGestureFlowBusy = false,
                proactivityMode = SocialProactivityMode.FRIEND,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )
        val armed = social.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = 7_000L,
                localHourOfDay = 15,
                isCameraSensorEnabled = true,
                hasActiveTarget = true,
                faceScale = 0.09f,
                targetCenter = NormalizedPoint(0.5f, 0.5f),
                recognizedUserName = "Basant",
                mouthState = MouthState.IDLE,
                instantEmotion = EmotionKind.NEUTRAL,
                sustainedEmotion = EmotionKind.NEUTRAL,
                isVoiceSessionListening = true,
                isAssistantSpeaking = false,
                isUserVoiceActive = false,
                isToolOrGestureFlowBusy = false,
                proactivityMode = SocialProactivityMode.FRIEND,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )
        assertEquals("PRESENT (ARMED)", armed.snapshot.presenceHudLabel)

        // User turns Camera Sensor OFF in Settings -> zero targets visible -> MUST NOT fire USER_LEFT_FRAME!
        val offEval = social.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = 12_000L,
                localHourOfDay = 15,
                isCameraSensorEnabled = false,
                hasActiveTarget = false,
                faceScale = 0f,
                targetCenter = null,
                recognizedUserName = "",
                mouthState = MouthState.IDLE,
                instantEmotion = EmotionKind.NEUTRAL,
                sustainedEmotion = EmotionKind.NEUTRAL,
                isVoiceSessionListening = true,
                isAssistantSpeaking = false,
                isUserVoiceActive = false,
                isToolOrGestureFlowBusy = false,
                proactivityMode = SocialProactivityMode.FRIEND,
                reactToAbsenceAndSuddenAppearance = true,
                empatheticEmotionCheckIns = true
            )
        )
        assertEquals("CAM OFF", offEval.snapshot.presenceHudLabel)
        assertNull(offEval.trigger)
    }

    // ---- 4. Screen UI Serializer, Coordinate Tap/Swipe Math & Screen Control Tool Dispatch ----

    @Test
    fun `uiTreeSerializer filters decorative nodes, bounds up to 60 elements, and computes accurate tap and swipe math`() {
        val rawNodes = listOf(
            // Invisible node -> filtered
            RawUiNodeInfo(text = "Hidden", isClickable = true, isVisibleToUser = false, left = 0, top = 0, right = 100, bottom = 50),
            // Decorative empty container -> filtered
            RawUiNodeInfo(className = "android.widget.FrameLayout", isVisibleToUser = true, left = 0, top = 0, right = 1080, bottom = 1920),
            // Valid Search button at pixel center (540, 200) on 1080x2400 -> (0.5, ~0.0833)
            RawUiNodeInfo(
                viewId = "com.example:id/search_btn",
                text = "Search",
                className = "android.widget.Button",
                isClickable = true,
                isVisibleToUser = true,
                left = 440,
                top = 150,
                right = 640,
                bottom = 250
            ),
            // Valid EditText
            RawUiNodeInfo(
                viewId = "com.example:id/query_input",
                contentDescription = "Type query",
                isEditable = true,
                isFocused = true,
                isVisibleToUser = true,
                left = 100,
                top = 300,
                right = 900,
                bottom = 420
            )
        )

        val serialized = UiTreeSerializer.serializeUiElements(
            rawNodes = rawNodes,
            foregroundPackage = "com.example.browser",
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertEquals(2, serialized.elements.size)
        assertEquals(0, serialized.elements[0].index)
        assertEquals("Search", serialized.elements[0].text)
        assertEquals("search_btn", serialized.elements[0].viewId)
        assertEquals(0.5f, serialized.elements[0].centerXNorm, 0.01f)

        val json = serialized.toJson()
        assertEquals("com.example.browser", json.getString("foreground_package"))
        assertEquals(2, json.getInt("element_count"))

        // Norm -> Pixel clamping
        val (px, py) = UiTreeSerializer.normToPixel(0.5f, 1.5f, 1080, 2400)
        assertEquals(539.5f, px, 1f)
        assertEquals(2399f, py, 1f)

        // Swipe math UP moves finger bottom-to-top
        val upSwipe = UiTreeSerializer.computeSwipeSegment("UP", 0.5f, 1000, 2000)!!
        assertTrue(upSwipe.startY > upSwipe.endY)
        assertNull(UiTreeSerializer.computeSwipeSegment("DIAGONAL", 0.5f, 1000, 2000))

        // Screen control tools dispatch cleanly via VoiceToolHandler
        val fakeGateway = FakeScreenGateway()
        var minimizedCalled = false
        val handler = VoiceToolHandler(
            customGestureRepository = DummyGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult() },
            onSetPreviewVisible = {},
            phoneControlGateway = fakeGateway,
            isPhoneControlEnabled = { true },
            onMinimizeSpark = { minimizedCalled = true; true }
        )

        val tapRes = JSONObject(
            handler.execute(LiveFunctionCall("t1", "tap_screen", mapOf("x_norm" to 0.25, "y_norm" to 0.75)), 1_000L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", tapRes.getString("status"))
        assertEquals("0.25:0.75", fakeGateway.lastTap)

        val miniRes = JSONObject(
            handler.execute(LiveFunctionCall("m1", "minimize_spark", emptyMap()), 1_100L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("ok", miniRes.getString("status"))
        assertTrue(minimizedCalled)
    }

    private class FakeScreenGateway : HostPhoneControlGateway {
        override val actionToasts: SharedFlow<PhoneActionToast> = MutableSharedFlow()
        override val permissionStatus: StateFlow<PhoneControlPermissionStatus> =
            MutableStateFlow(PhoneControlPermissionStatus(accessibilityEnabled = true, writeSettingsGranted = true, overlayGranted = true))

        var lastTap: String? = null

        override fun refreshPermissions() = permissionStatus.value
        override fun getPhoneStatusJson() = JSONObject().put("status", "ok")
        override fun controlVolumeJson(action: String, percent: Int?) = JSONObject().put("status", "ok")
        override fun controlMediaJson(command: String) = JSONObject().put("status", "ok")
        override fun toggleFlashlightJson(enabled: Boolean) = JSONObject().put("status", "ok")
        override fun setScreenBrightnessJson(percent: Int) = JSONObject().put("status", "ok")
        override fun openInstalledAppJson(appName: String) = JSONObject().put("status", "opened")
        override fun setTimerOrAlarmJson(type: String, secondsOrHour: Int, minute: Int?, label: String?) = JSONObject().put("status", "ok")
        override fun phoneNavigateJson(action: String) = JSONObject().put("status", "ok")
        override fun readScreenUiJson() = JSONObject().put("status", "ok").put("element_count", 0)
        override fun seeCurrentScreenJson(onPushJpegFrame: (ByteArray) -> Boolean) = JSONObject().put("status", "ok")
        override fun clickElementJson(index: Int?, textQuery: String?) = JSONObject().put("status", "ok")
        override fun tapScreenJson(xNorm: Float, yNorm: Float): JSONObject {
            lastTap = "$xNorm:$yNorm"
            return JSONObject().put("status", "ok")
        }
        override fun swipeScreenJson(direction: String, distanceRatio: Float?) = JSONObject().put("status", "ok")
        override fun typeTextJson(text: String, submit: Boolean?) = JSONObject().put("status", "ok")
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
