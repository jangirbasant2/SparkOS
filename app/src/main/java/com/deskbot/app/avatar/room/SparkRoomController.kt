package com.deskbot.app.avatar.room

import android.os.SystemClock
import com.deskbot.app.avatar.room.agent.RoomAgentStateMachine
import com.deskbot.app.avatar.room.memory.MemoryNotebookHelper
import com.deskbot.app.memory.MemorySearchResult
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.memory.SparkMemoryUiSnapshot
import com.deskbot.app.social.PresenceState
import com.deskbot.app.social.SocialStateSnapshot
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

/**
 * Coordinates [RoomAgentStateMachine] + [MemoryNotebookHelper] + [SparkMemoryManager] so UI composables
 * and Gemini Live tools share one synchronized, thread-safe Virtual Room state.
 */
class SparkRoomController(
    private val memoryManager: SparkMemoryManager? = null,
    private val stateMachine: RoomAgentStateMachine = RoomAgentStateMachine(0L),
    private val clockUptimeMs: () -> Long = { SystemClock.uptimeMillis() },
    private val hour24Provider: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
) {
    private val lock = Any()

    val agentSnapshot: StateFlow<RoomAgentSnapshot> = stateMachine.snapshot

    private val _notebookUiState = MutableStateFlow(MemoryNotebookUiState())
    val notebookUiState: StateFlow<MemoryNotebookUiState> = _notebookUiState.asStateFlow()

    private var latestMemorySnapshot: SparkMemoryUiSnapshot =
        memoryManager?.uiSnapshot?.value ?: SparkMemoryUiSnapshot()
    private var latestQuery: String = ""
    private var latestSection: NotebookSection = NotebookSection.ALL
    private var latestPage: Int = 0
    private var latestSearchResult: MemorySearchResult? = null

    init {
        stateMachine.setOnNotebookReachedDeskListener {
            refreshNotebookStateLockedSnapshot()
        }
    }

    fun updateMemorySnapshot(snapshot: SparkMemoryUiSnapshot) {
        synchronized(lock) {
            latestMemorySnapshot = snapshot
            val mgr = memoryManager
            if (latestQuery.isNotBlank() && mgr != null) {
                latestSearchResult = runCatching { mgr.searchMemory(latestQuery) }.getOrNull()
            }
            refreshNotebookStateLockedSnapshot(stateMachine.snapshot.value.notebookSequence)
        }
    }

    fun updateEnvironment(
        socialState: SocialStateSnapshot,
        voiceState: VoiceState,
        voiceLive: VoiceLiveSnapshot
    ) {
        val nowMs = clockUptimeMs()
        val isAwayQuiet = socialState.presenceState == PresenceState.AWAY_QUIET
        val isSpeaking = voiceState == VoiceState.SPEAKING
        val isVoiceConnected = voiceState.isConnected
        if (voiceLive.userCaption.isNotBlank() ||
            socialState.lastEventType == "USER_RETURNED" ||
            socialState.lastEventType == "SUDDEN_APPEARANCE"
        ) {
            stateMachine.onUserAttentionSignal(nowMs, reason = "voice_or_social")
        }
        stateMachine.updateEnvironment(
            isVoiceConnected = isVoiceConnected,
            isSpeaking = isSpeaking,
            isAwayQuiet = isAwayQuiet,
            hourOfDay24 = hour24Provider(),
            nowMs = nowMs
        )
    }

    fun onUserScreenInteraction(nowMs: Long = clockUptimeMs()) {
        stateMachine.onUserAttentionSignal(nowMs, reason = "screen_tap")
    }

    /**
     * Triggers Spark walking to the back-center Memory Storage Shelf, picking the notebook,
     * returning to desk, and flipping open the interactive two-page Memory Notebook.
     */
    fun openMemoryNotebook(
        query: String = "",
        section: NotebookSection = NotebookSection.ALL,
        nowMs: Long = clockUptimeMs()
    ) {
        synchronized(lock) {
            latestMemorySnapshot = memoryManager?.uiSnapshot?.value ?: latestMemorySnapshot
            latestQuery = query.trim()
            latestSection = section
            latestPage = 0
            val mgr = memoryManager
            latestSearchResult = if (latestQuery.isNotBlank() && mgr != null) {
                runCatching { mgr.searchMemory(latestQuery) }.getOrNull()
            } else {
                null
            }
            stateMachine.triggerNotebookRetrieval(nowMs)
            refreshNotebookStateLockedSnapshot(stateMachine.snapshot.value.notebookSequence)
        }
    }

    fun closeMemoryNotebook(nowMs: Long = clockUptimeMs()) {
        synchronized(lock) {
            stateMachine.triggerPutNotebookAway(nowMs)
            refreshNotebookStateLockedSnapshot(stateMachine.snapshot.value.notebookSequence)
        }
    }

    fun moveToLocation(
        location: RoomLocationTarget,
        xNorm: Float? = null,
        yNorm: Float? = null,
        holdDurationSec: Float = 10f,
        nowMs: Long = clockUptimeMs()
    ): Pair<Float, Float> {
        return stateMachine.moveToLocation(
            location = location,
            xNorm = xNorm,
            yNorm = yNorm,
            holdDurationSec = holdDurationSec,
            nowMs = nowMs
        )
    }

    fun performActivity(
        activity: RoomActivityKind,
        durationSec: Float? = null,
        nowMs: Long = clockUptimeMs()
    ) {
        stateMachine.performActivity(
            kind = activity,
            durationSec = durationSec,
            nowMs = nowMs
        )
    }

    fun selectNotebookSection(section: NotebookSection, nowMs: Long = clockUptimeMs()) {
        synchronized(lock) {
            stateMachine.touchNotebookInteraction(nowMs)
            latestSection = section
            latestPage = 0
            refreshNotebookStateLockedSnapshot(stateMachine.snapshot.value.notebookSequence)
        }
    }

    fun turnNotebookPage(delta: Int, nowMs: Long = clockUptimeMs()) {
        synchronized(lock) {
            stateMachine.touchNotebookInteraction(nowMs)
            val total = _notebookUiState.value.totalPages
            latestPage = (latestPage + delta).coerceIn(0, (total - 1).coerceAtLeast(0))
            refreshNotebookStateLockedSnapshot(stateMachine.snapshot.value.notebookSequence)
        }
    }

    fun stepRoomFrame(nowMs: Long): RoomAgentSnapshot {
        val snap = stateMachine.step(nowMs)
        synchronized(lock) {
            if (_notebookUiState.value.sequenceState != snap.notebookSequence) {
                refreshNotebookStateLockedSnapshot(snap.notebookSequence)
            }
        }
        return snap
    }

    private fun refreshNotebookStateLockedSnapshot(seq: NotebookSequenceState = stateMachine.snapshot.value.notebookSequence) {
        val rebuilt = MemoryNotebookHelper.buildNotebookState(
            snapshot = latestMemorySnapshot,
            sequenceState = seq,
            query = latestQuery,
            section = latestSection,
            requestedPage = latestPage,
            searchResult = latestSearchResult
        )
        latestPage = rebuilt.safePageIndex
        _notebookUiState.value = rebuilt
    }
}
