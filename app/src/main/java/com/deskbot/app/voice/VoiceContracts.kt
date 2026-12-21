package com.deskbot.app.voice

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lifecycle state for the Phase 3-4 Gemini Live bidirectional voice loop.
 */
enum class VoiceState {
    IDLE,
    CONNECTING,
    LISTENING,
    SPEAKING,
    UNAVAILABLE
}

/**
 * Events emitted by [VoiceAssistantEngine] for UI captions, avatar lip-sync, and gesture training.
 */
sealed interface VoiceEvent {
    data class TranscriptReceived(val text: String, val isFinal: Boolean) : VoiceEvent
    data class AssistantResponse(val text: String) : VoiceEvent
    data class GestureLabelLearned(val gestureId: String, val meaning: String) : VoiceEvent
    data class Error(val message: String) : VoiceEvent
}

/**
 * Contract for the Phase 3-4 voice companion subsystem (Gemini Live API audio streaming).
 */
interface VoiceAssistantEngine {
    val state: StateFlow<VoiceState>
    val events: Flow<VoiceEvent>

    suspend fun startListening()
    suspend fun stopListening()
    suspend fun askAboutUnrecognizedGesture(gestureSnapshotId: String)
    suspend fun speak(prompt: String)
    fun release()
}

/**
 * Phase 1 no-op stub allowing UI and vision gesture hooks to compile cleanly
 * before Gemini Live WebSocket audio streaming is implemented in Phase 3-4.
 */
class GeminiLiveVoiceStub : VoiceAssistantEngine {
    private val _state = MutableStateFlow(VoiceState.IDLE)
    override val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<VoiceEvent>(extraBufferCapacity = 8)
    override val events: Flow<VoiceEvent> = _events.asSharedFlow()

    override suspend fun startListening() {
        // Phase 3-4: Open Gemini Live API audio stream using RECORD_AUDIO.
    }

    override suspend fun stopListening() {
        _state.value = VoiceState.IDLE
    }

    override suspend fun askAboutUnrecognizedGesture(gestureSnapshotId: String) {
        // Phase 3-4: Prompt user verbally when an unknown hand pose is detected.
    }

    override suspend fun speak(prompt: String) {
        // Phase 3-4: Stream PCM audio playback from Gemini Live API.
    }

    override fun release() {
        _state.value = VoiceState.IDLE
    }
}
