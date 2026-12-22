package com.deskbot.app

import com.deskbot.app.avatar.draw.EraseDrawingMode
import com.deskbot.app.avatar.draw.SparkDrawingEngine
import com.deskbot.app.avatar.room.MemoryNotebookUiState
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.avatar.room.RoomActivityKind
import com.deskbot.app.avatar.room.RoomAgentActivity
import com.deskbot.app.avatar.room.RoomLocationTarget
import com.deskbot.app.avatar.room.RoomSandboxBounds
import com.deskbot.app.avatar.room.RoomWaypoint
import com.deskbot.app.avatar.room.SparkRoomController
import com.deskbot.app.avatar.room.agent.RoomAgentStateMachine
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.AssistantVoice
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.memory.InMemoryStorageBackend
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.TrackingMode
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.AttentionState
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.behavior.UserActivityCueDetector
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.recognition.RecognizedFace
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import com.deskbot.app.web.WebLinkAnalyzer
import com.deskbot.app.web.WebLinkEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase57UpgradeTest {

    private class FakeGestureRepo : CustomGestureRepository {
        override val gestures = kotlinx.coroutines.flow.MutableStateFlow(emptyList<CustomGesture>())
        override fun saveGesture(name: String, signature: GestureFeatureVector) =
            CustomGesture("1", name, signature.handCount, signature.values, 0L)
        override fun renameGesture(id: String, newName: String) = Unit
        override fun deleteGesture(id: String) = Unit
        override fun match(signature: GestureFeatureVector): GestureMatch? = null
    }

    @Test
    fun `room agent supports free sandbox roaming and all Phase 5 7 activities`() {
        val sm = RoomAgentStateMachine(initialNowMs = 1_000L)
        var t = 1_000L
        sm.step(t)

        // Custom move clamping keeps Spark strictly inside virtual room sandbox even for out-of-range norms
        val (rx, ry) = sm.moveToLocation(RoomLocationTarget.CUSTOM, xNorm = 5.0f, yNorm = -2.0f, nowMs = t)
        assertTrue(rx in RoomSandboxBounds.MIN_X..RoomSandboxBounds.MAX_X)
        assertTrue(ry in RoomSandboxBounds.MIN_Y..RoomSandboxBounds.MAX_Y)
        repeat(30) { t += 100L; sm.step(t) }
        assertTrue(sm.snapshot.value.sparkX in RoomSandboxBounds.MIN_X..RoomSandboxBounds.MAX_X)

        // Desk activities
        val deskActs = listOf(
            RoomActivityKind.USE_PHONE,
            RoomActivityKind.WORK_LAPTOP,
            RoomActivityKind.EAT_SNACK,
            RoomActivityKind.DRINK_WATER,
            RoomActivityKind.DRINK_COFFEE
        )
        for (act in deskActs) {
            sm.performActivity(act, durationSec = 3f, nowMs = t)
            repeat(5) { t += 100L; sm.step(t) }
            assertEquals(act, sm.snapshot.value.deskActivity)
        }

        // Water plant moves to plant side & activates droplet sparkle
        sm.performActivity(RoomActivityKind.WATER_PLANT, durationSec = 3f, nowMs = t)
        repeat(10) { t += 100L; sm.step(t) }
        assertEquals(RoomActivityKind.WATER_PLANT, sm.snapshot.value.deskActivity)
        assertTrue(sm.snapshot.value.plantSparkleActive)

        // Visit washroom walks to washroom door, enters with indicator LED active, then exits back to desk
        sm.performActivity(RoomActivityKind.VISIT_WASHROOM, durationSec = 2.5f, nowMs = t)
        repeat(28) { t += 100L; sm.step(t) } // walks to door (~2.0s) + opens (0.42s) -> inside!
        assertTrue(sm.snapshot.value.isInsideWashroom)
        repeat(55) { t += 100L; sm.step(t) } // stays 2.5s inside + exits + walks 2.0s back to desk
        assertFalse(sm.snapshot.value.isInsideWashroom)
        assertEquals(RoomActivityKind.IDLE, sm.snapshot.value.deskActivity)

        // Step outside walks to back-right door, opens it & steps outside threshold, then returns inside
        sm.performActivity(RoomActivityKind.STEP_OUTSIDE, durationSec = 2.5f, nowMs = t)
        repeat(25) { t += 100L; sm.step(t) } // walks to door (~1.6s) + opens (0.42s) -> stepped outside!
        assertTrue(sm.snapshot.value.isSteppedOutside)
        assertTrue(sm.snapshot.value.sparkX in RoomSandboxBounds.MIN_X..RoomSandboxBounds.MAX_X)
        repeat(50) { t += 100L; sm.step(t) } // stays 2.5s + closes + walks back to desk
        assertFalse(sm.snapshot.value.isSteppedOutside)
        assertEquals(RoomWaypoint.DESK_SEAT.x, sm.snapshot.value.sparkX, 1.5f)
    }

    @Test
    fun `private memory notebook never exposes text overlay in SPARK_ROOM while Settings Memory stays intact`() {
        val mem = SparkMemoryManager(storage = InMemoryStorageBackend())
        mem.rememberFact("PEOPLE", "Basant prefers brutal honesty")
        mem.rememberFact("PROJECT", "Built Spark DeskBot Android")

        var clock = 100L
        val controller = SparkRoomController(memoryManager = mem, clockUptimeMs = { clock })
        controller.openMemoryNotebook(query = "Basant")
        repeat(35) {
            clock += 100L
            controller.stepRoomFrame(clock)
        }

        // Desk book animation runs & stays open, while UI text overlay stays strictly hidden!
        assertEquals(NotebookSequenceState.NOTEBOOK_OPEN, controller.agentSnapshot.value.notebookSequence)
        val uiState: MemoryNotebookUiState = controller.notebookUiState.value
        assertFalse("Room notebook overlay must remain private/hidden", uiState.isOverlayVisible)

        // Settings still has full readable facts!
        assertEquals(2, mem.uiSnapshot.value.facts.size)
        assertTrue(mem.uiSnapshot.value.facts.any { it.fact.contains("Basant prefers brutal honesty") })
    }

    @Test
    fun `accent color utils clamp near-black hex colors safely and drawing engine honors default color rules`() {
        // Near-black input boosts to safe luminous shade on OLED black
        val safeBlue = AccentColorUtils.resolveFromHexOrAlias("#000018", "Deep night")
        assertNotNull(safeBlue)
        val argb = safeBlue!!.primaryArgb
        val r = ((argb ushr 16) and 0xFF).toInt()
        val g = ((argb ushr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        assertTrue(maxOf(r, g, b) >= 96)

        assertNull(AccentColorUtils.resolveFromHexOrAlias("not_a_color"))

        val engine = SparkDrawingEngine()
        var now = 100L
        val sparkActiveColor = 0xFF70E4FFL // Ice blue
        val drawRes = engine.drawFromJson(
            title = "Smiley",
            strokesJson = """
                [
                  {"type":"circle","cx":0.5,"cy":0.45,"r":0.16},
                  {"type":"arc","cx":0.5,"cy":0.48,"rx":0.09,"ry":0.05,"start_deg":20,"sweep_deg":140}
                ]
            """.trimIndent(),
            colorHex = null,
            defaultAccentArgb = sparkActiveColor,
            nowMs = now
        )
        assertTrue(drawRes.isSuccess)
        assertEquals(2, engine.state.value.strokes.size)
        // Strict rule: blank colorHex defaults to Spark's active accent color
        assertEquals(sparkActiveColor, engine.state.value.strokes[0].colorArgb)

        // Advance progressive stroke-by-stroke drawing animation
        now += 150L
        val midState = engine.stepFrame(now)
        assertTrue(midState.isDrawingActive)
        assertNotNull(midState.penTipNormalized)

        repeat(15) { now += 100L; engine.stepFrame(now) }
        assertFalse(engine.state.value.isDrawingActive)

        // Erase LAST_STROKE then erase ALL sweep
        assertEquals(1, engine.erase(EraseDrawingMode.LAST_STROKE, now))
        assertEquals(0, engine.erase(EraseDrawingMode.ALL, now))
        repeat(6) { now += 100L; engine.stepFrame(now) }
        assertTrue(engine.state.value.strokes.isEmpty())
    }

    @Test
    fun `webLinkAnalyzer normalizes domains, parses HTML content cleanly, and extracts internal routes`() {
        assertEquals("https://allbasant.tech", WebLinkAnalyzer.normalizeUrl("allbasant.tech"))
        assertEquals("https://allbasant.tech/work", WebLinkAnalyzer.normalizeUrl("  \"https://allbasant.tech/work.\" "))
        assertNull(WebLinkAnalyzer.normalizeUrl("javascript:alert(1)"))
        assertNull(WebLinkAnalyzer.normalizeUrl("file:///etc/passwd"))

        val sampleHtml = """
            <html>
              <head>
                <title>Basant Jangir · Portfolio</title>
                <meta name="description" content="Robotics and AI systems builder.">
              </head>
              <body>
                <script>window.secret = 'ignore';</script>
                <nav><a href="/projects">Projects</a> <a href="/about">About Me</a></nav>
                <h1>Building Physical AI</h1>
                <p>Welcome to Spark &amp; Android engineering.</p>
                <img alt="DeskBot Chassis" src="bot.png" />
              </body>
            </html>
        """.trimIndent()

        val parsed = WebLinkAnalyzer.parseHtmlDocument("https://allbasant.tech", "https://allbasant.tech", sampleHtml)
        assertEquals("Basant Jangir · Portfolio", parsed.title)
        assertEquals("Robotics and AI systems builder.", parsed.metaDescription)
        assertTrue(parsed.headings.contains("Building Physical AI"))
        assertTrue(parsed.mainText.contains("Spark & Android engineering"))
        assertFalse(parsed.mainText.contains("window.secret"))
        assertTrue(parsed.imageAlts.contains("DeskBot Chassis"))

        val subCandidates = WebLinkAnalyzer.extractInternalCandidateUrls(
            baseUrl = "https://allbasant.tech",
            links = parsed.links + WebLinkEntry("GitHub", "https://github.com/jangirbasant2"),
            maxCount = 2
        )
        assertEquals(listOf("https://allbasant.tech/projects", "https://allbasant.tech/about"), subCandidates)
    }

    @Test
    fun `jarvis persona, all new Live tools, Basant identity, and autonomous color sync register cleanly`() {
        val defaults = AppSettings()
        assertEquals(AssistantVoice.CHARON, defaults.assistantVoice)
        assertTrue(defaults.allowAutonomousColors)
        assertTrue(defaults.mirrorUserActivitiesInRoom)

        val setup = GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", defaults.assistantVoice.voiceName)
        assertTrue(setup.contains("J.A.R.V.I.S."))
        assertTrue(setup.contains("Basant"))
        assertTrue(setup.contains("brutally honest"))
        listOf(
            "room_move_to",
            "room_perform_activity",
            "set_spark_color",
            "analyze_website",
            "draw_on_screen",
            "erase_drawing"
        ).forEach { toolName ->
            assertTrue("Missing Live tool declaration: $toolName", setup.contains(toolName))
        }

        // Verify cue detector + Basant owner fields + VoiceToolHandler execution
        val cueDetector = UserActivityCueDetector()
        val cue = cueDetector.detect(
            mode = TrackingMode.FACE,
            targetCenterX = 0.5f,
            faceBox = null,
            behavior = FaceBehaviorState(
                sustainedEmotion = EmotionKind.FOCUSED,
                attention = AttentionState.LOOKING_AWAY
            ),
            blendshapes = mapOf("eyeLookDownLeft" to 0.55f),
            hands = emptyList(),
            nowMs = 1_000L
        )
        assertEquals(UserActivityCueDetector.ActivityCue.NONE, cue) // needs 1.2s sustained hold
        val heldCue = cueDetector.detect(
            mode = TrackingMode.FACE,
            targetCenterX = 0.5f,
            faceBox = null,
            behavior = FaceBehaviorState(
                sustainedEmotion = EmotionKind.FOCUSED,
                attention = AttentionState.LOOKING_AWAY
            ),
            blendshapes = mapOf("eyeLookDownLeft" to 0.55f),
            hands = emptyList(),
            nowMs = 2_400L
        )
        assertEquals(UserActivityCueDetector.ActivityCue.USING_PHONE, heldCue)

        val drawing = SparkDrawingEngine()
        var activeTheme = ResolvedAccentTheme()
        val roomController = SparkRoomController()
        var autonomousAllowed = true

        val handler = VoiceToolHandler(
            customGestureRepository = FakeGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = {
                VisionResult(
                    telemetry = TrackingTelemetry(
                        trackingMode = TrackingMode.FACE,
                        recognizedFace = RecognizedFace(name = "Basant", confidence = 0.94f, isKnown = true),
                        activityHint = "POSSIBLY_USING_PHONE"
                    )
                )
            },
            onSetPreviewVisible = {},
            currentDisplayModeProvider = { DisplayMode.SPARK_ROOM },
            onRoomMoveTo = { target, x, y -> roomController.moveToLocation(target, x, y) },
            onRoomPerformActivity = { act, dur -> roomController.performActivity(act, dur); true },
            isAutonomousColorAllowed = { autonomousAllowed },
            activeAccentThemeProvider = { activeTheme },
            onSetSparkColor = { activeTheme = it; true },
            drawingEngine = drawing
        )

        val visionResp = JSONObject(
            handler.execute(LiveFunctionCall("v1", "get_live_vision_state", emptyMap()), 100L).toolResponseJson
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("Basant", visionResp.getString("recognized_person"))
        assertTrue(visionResp.getBoolean("owner_is_basant"))
        assertEquals("POSSIBLY_USING_PHONE", visionResp.getString("activity_hint"))

        // Autonomous color changes update activeTheme cleanly & flow into draw_on_screen default color
        handler.execute(
            LiveFunctionCall("c1", "set_spark_color", mapOf("hex_color" to "#70E4FF", "mood_reason" to "Analytical")),
            200L
        )
        assertEquals("#70E4FF", activeTheme.hex)

        handler.execute(
            LiveFunctionCall(
                "d1",
                "draw_on_screen",
                mapOf("title" to "Gear", "strokes_json" to """[{"type":"circle","cx":0.5,"cy":0.5,"r":0.1}]""")
            ),
            300L
        )
        assertEquals(activeTheme.primaryArgb, drawing.state.value.strokes.first().colorArgb)

        // When autonomous colors toggle is OFF, set_spark_color is rejected safely
        autonomousAllowed = false
        val blockedResp = handler.execute(
            LiveFunctionCall("c2", "set_spark_color", mapOf("hex_color" to "#FF0000", "mood_reason" to "Test")),
            400L
        )
        assertTrue(blockedResp.toolResponseJson.contains("disabled"))
    }
}
