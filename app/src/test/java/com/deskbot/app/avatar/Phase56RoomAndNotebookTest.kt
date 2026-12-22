package com.deskbot.app.avatar

import com.deskbot.app.avatar.room.NotebookSection
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.avatar.room.RoomAgentActivity
import com.deskbot.app.avatar.room.RoomTimeOfDay
import com.deskbot.app.avatar.room.RoomWaypoint
import com.deskbot.app.avatar.room.SparkRoomController
import com.deskbot.app.avatar.room.agent.RoomAgentStateMachine
import com.deskbot.app.avatar.room.memory.MemoryNotebookHelper
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.RoomIdleAutoEnterOption
import com.deskbot.app.memory.InMemoryStorageBackend
import com.deskbot.app.memory.MemoryFact
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.memory.SparkMemoryUiSnapshot
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase56RoomAndNotebookTest {

    private class FakeGestureRepo : CustomGestureRepository {
        override val gestures = kotlinx.coroutines.flow.MutableStateFlow(emptyList<CustomGesture>())
        override fun saveGesture(name: String, signature: GestureFeatureVector): CustomGesture =
            CustomGesture("1", name, signature.handCount, signature.values, 0L)
        override fun renameGesture(id: String, newName: String) = Unit
        override fun deleteGesture(id: String) = Unit
        override fun match(signature: GestureFeatureVector): GestureMatch? = null
    }

    @Test
    fun `room spatial layout places doors and storage shelf accurately behind foreground desk`() {
        assertTrue(RoomWaypoint.WASHROOM_DOOR.x < RoomWaypoint.STORAGE_SHELF.x)
        assertTrue(RoomWaypoint.STORAGE_SHELF.x < RoomWaypoint.OUTSIDE_DOOR.x)
        assertEquals(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.STORAGE_SHELF.x, 0.01f)
        RoomWaypoint.entries.forEach { wp ->
            assertTrue("${wp.name} should stay behind desk occlusion threshold", wp.y < 62f)
        }

        assertEquals(RoomTimeOfDay.MORNING, RoomTimeOfDay.fromHour24(8))
        assertEquals(RoomTimeOfDay.AFTERNOON, RoomTimeOfDay.fromHour24(14))
        assertEquals(RoomTimeOfDay.EVENING, RoomTimeOfDay.fromHour24(19))
        assertEquals(RoomTimeOfDay.LATE_NIGHT, RoomTimeOfDay.fromHour24(1))
    }

    @Test
    fun `displayMode aliases resolve cleanly and auto-enter options match expected thresholds`() {
        assertEquals(DisplayMode.SPARK_ROOM, DisplayMode.fromNameOrAlias("Spark's Room"))
        assertEquals(DisplayMode.SPARK_ROOM, DisplayMode.fromNameOrAlias("room"))
        assertEquals(DisplayMode.AVATAR, DisplayMode.fromNameOrAlias("face"))
        assertEquals(DisplayMode.AVATAR_PIP, DisplayMode.fromNameOrAlias("pip"))
        assertEquals(DisplayMode.CAMERA_DEBUG, DisplayMode.fromNameOrAlias("cam"))

        assertEquals(60_000L, RoomIdleAutoEnterOption.ONE_MIN.idleThresholdMs)
        assertEquals(180_000L, RoomIdleAutoEnterOption.THREE_MIN.idleThresholdMs)
        assertEquals(300_000L, RoomIdleAutoEnterOption.FIVE_MIN.idleThresholdMs)
    }

    @Test
    fun `notebook retrieval completes 6-stage animation sequence, auto-closes after speech idle, and puts away cleanly`() {
        val sm = RoomAgentStateMachine(initialNowMs = 1_000L)
        var t = 1_000L
        sm.step(t)

        sm.triggerNotebookRetrieval(t)
        assertEquals(NotebookSequenceState.WALKING_TO_STORAGE, sm.snapshot.value.notebookSequence)

        // Advance in 100ms increments up to storage arrival (~900ms)
        repeat(10) {
            t += 100L
            sm.step(t)
        }
        assertEquals(NotebookSequenceState.PICKING_NOTEBOOK, sm.snapshot.value.notebookSequence)
        assertTrue(sm.snapshot.value.shelfGlowIntensity > 0.5f)

        // Advance past picking (~600ms) -> RETURNING_TO_DESK carrying notebook
        repeat(7) {
            t += 100L
            sm.step(t)
        }
        assertEquals(NotebookSequenceState.RETURNING_TO_DESK, sm.snapshot.value.notebookSequence)
        assertTrue(sm.snapshot.value.carryingNotebook)

        // Advance back to desk (~900ms) -> OPENING_ON_DESK -> NOTEBOOK_OPEN
        repeat(14) {
            t += 100L
            sm.step(t)
        }
        assertEquals(NotebookSequenceState.NOTEBOOK_OPEN, sm.snapshot.value.notebookSequence)
        assertFalse(sm.snapshot.value.carryingNotebook)
        assertEquals(1f, sm.snapshot.value.notebookOpenFraction, 0.01f)

        // Speaking keeps notebook open past 25s
        sm.updateEnvironment(isVoiceConnected = true, isSpeaking = true, isAwayQuiet = false, hourOfDay24 = 15, nowMs = t)
        repeat(300) {
            t += 100L
            sm.step(t)
        }
        assertEquals(NotebookSequenceState.NOTEBOOK_OPEN, sm.snapshot.value.notebookSequence)

        // Stop speaking -> 26s quiet triggers automatic PUTTING_AWAY -> CLOSED
        sm.updateEnvironment(isVoiceConnected = true, isSpeaking = false, isAwayQuiet = false, hourOfDay24 = 15, nowMs = t)
        repeat(260) {
            t += 100L
            sm.step(t)
        }
        assertTrue(
            sm.snapshot.value.notebookSequence == NotebookSequenceState.PUTTING_AWAY ||
                sm.snapshot.value.notebookSequence == NotebookSequenceState.CLOSED
        )

        repeat(20) {
            t += 100L
            sm.step(t)
        }
        assertEquals(NotebookSequenceState.CLOSED, sm.snapshot.value.notebookSequence)
        assertEquals(RoomWaypoint.DESK_SEAT.x, sm.snapshot.value.sparkX, 1.0f)
        assertEquals(RoomWaypoint.DESK_SEAT.y, sm.snapshot.value.sparkY, 1.0f)
    }

    @Test
    fun `idle wander cycles excursions and snap-to-attention hurries Spark back to desk`() {
        val sm = RoomAgentStateMachine(initialNowMs = 1_000L)
        var t = 1_000L

        // Stay idle > 35s to enter IDLE_WANDER
        repeat(365) {
            t += 100L
            sm.step(t)
        }
        assertEquals(RoomAgentActivity.IDLE_WANDER, sm.snapshot.value.activity)

        // Step slightly toward target so Spark leaves DESK_SEAT
        repeat(10) {
            t += 100L
            sm.step(t)
        }
        assertTrue(sm.snapshot.value.sparkX != RoomWaypoint.DESK_SEAT.x)

        // User speaks/taps -> instant snap-to-attention rushes back to DESK_SEAT
        sm.onUserAttentionSignal(t, reason = "test_tap")
        assertEquals(RoomAgentActivity.AT_DESK_ACTIVE, sm.snapshot.value.activity)
        repeat(25) {
            t += 100L
            sm.step(t)
        }
        assertEquals(RoomWaypoint.DESK_SEAT.x, sm.snapshot.value.sparkX, 1.0f)
        assertEquals(RoomWaypoint.DESK_SEAT.y, sm.snapshot.value.sparkY, 1.0f)
    }

    @Test
    fun `away quiet puts Spark to sleep and dims desk lamp`() {
        val sm = RoomAgentStateMachine(initialNowMs = 1_000L)
        var t = 1_000L
        sm.updateEnvironment(isVoiceConnected = false, isSpeaking = false, isAwayQuiet = true, hourOfDay24 = 20, nowMs = t)
        repeat(15) {
            t += 100L
            sm.step(t)
        }
        assertEquals(RoomAgentActivity.SLEEPING_AT_DESK, sm.snapshot.value.activity)
        assertTrue(sm.snapshot.value.lampBrightness < 0.65f)
    }

    @Test
    fun `memoryNotebookHelper builds paginated spreads and respects Fresh Start blank notebook`() {
        val facts = (1..8).map { i ->
            MemoryFact(id = "f$i", category = "PROJECT", fact = "Build Spark Phase $i milestone detail", createdAtMs = i.toLong())
        }
        val normalSnapshot = SparkMemoryUiSnapshot(
            facts = facts,
            compressedHistoryMarkdown = "## Summary\nWorking on Spark Room and memory notebook modes.",
            sessionCount = 4,
            isFreshStartActive = false
        )

        val allState = MemoryNotebookHelper.buildNotebookState(
            snapshot = normalSnapshot,
            sequenceState = NotebookSequenceState.NOTEBOOK_OPEN,
            section = NotebookSection.ALL
        )
        assertFalse(allState.isFreshStartBlank)
        assertTrue(allState.totalPages >= 2)
        assertTrue(allState.currentSpread.leftLines.isNotEmpty())

        val freshSnapshot = normalSnapshot.copy(isFreshStartActive = true)
        val blankState = MemoryNotebookHelper.buildNotebookState(
            snapshot = freshSnapshot,
            sequenceState = NotebookSequenceState.NOTEBOOK_OPEN
        )
        assertTrue(blankState.isFreshStartBlank)
        assertTrue(blankState.currentSpread.leftLines.any { it.contains("Fresh Start") })
        assertTrue(blankState.currentSpread.leftLines.any { it.contains("History Safe in Storage") })
    }

    @Test
    fun `gemini Live protocol and VoiceToolHandler support room switching and notebook tools`() {
        val setup = GeminiLiveProtocol.buildSetupJson("models/gemini-live-1", "Kore")
        assertTrue(setup.contains("set_display_mode"))
        assertTrue(setup.contains("show_memory_notebook"))
        assertTrue(setup.contains("close_memory_notebook"))
        assertTrue(setup.contains("Memory Notebook"))

        val memManager = SparkMemoryManager(storage = InMemoryStorageBackend())
        memManager.rememberFact("PREFERENCE", "Loves black coffee at desk")

        var activeMode = DisplayMode.AVATAR
        var openedQuery: String? = null
        var openedSection: NotebookSection? = null
        var closedCount = 0

        val handler = VoiceToolHandler(
            customGestureRepository = FakeGestureRepo(),
            pendingGestureCache = PendingUnknownGestureCache(),
            visionStateProvider = { VisionResult() },
            onSetPreviewVisible = {},
            memoryManager = memManager,
            onSetDisplayMode = { mode -> activeMode = mode },
            onShowMemoryNotebook = { q, sec ->
                activeMode = DisplayMode.SPARK_ROOM
                openedQuery = q
                openedSection = sec
                true
            },
            onCloseMemoryNotebook = {
                closedCount++
                true
            },
            isInSparkRoomProvider = { activeMode == DisplayMode.SPARK_ROOM }
        )

        val modeRes = handler.execute(
            LiveFunctionCall("c1", "set_display_mode", mapOf("mode" to "SPARK_ROOM")),
            100L
        )
        assertEquals(DisplayMode.SPARK_ROOM, activeMode)
        assertTrue(modeRes.toolResponseJson.contains("SPARK_ROOM"))

        // Calling search_memory while in SPARK_ROOM automatically triggers Memory Notebook retrieval
        val searchRes = handler.execute(
            LiveFunctionCall("c2", "search_memory", mapOf("query" to "coffee")),
            200L
        )
        assertEquals("coffee", openedQuery)
        assertEquals(NotebookSection.ALL, openedSection)
        assertTrue(searchRes.toolResponseJson.contains("Loves black coffee"))

        // Explicit show_memory_notebook with section FACTS & close_memory_notebook
        val showRes = handler.execute(
            LiveFunctionCall("c3", "show_memory_notebook", mapOf("query" to "coffee", "section" to "facts")),
            300L
        )
        val showRespObj = JSONObject(showRes.toolResponseJson)
            .getJSONObject("toolResponse")
            .getJSONArray("functionResponses")
            .getJSONObject(0)
            .getJSONObject("response")
        assertEquals("ok", showRespObj.getString("status"))
        assertEquals(NotebookSection.FACTS, openedSection)

        handler.execute(LiveFunctionCall("c4", "close_memory_notebook", emptyMap()), 400L)
        assertEquals(1, closedCount)

        // Controller integrates smoothly
        var clock = 100L
        val controller = SparkRoomController(memoryManager = memManager, clockUptimeMs = { clock })
        controller.openMemoryNotebook(query = "coffee")
        clock += 50L
        val snap = controller.stepRoomFrame(clock)
        assertEquals(NotebookSequenceState.WALKING_TO_STORAGE, snap.notebookSequence)
    }
}
