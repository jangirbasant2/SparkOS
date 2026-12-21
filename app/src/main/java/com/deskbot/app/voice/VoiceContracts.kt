package com.deskbot.app.voice

import com.deskbot.app.vision.gestures.GestureEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lifecycle state for the Phase 4+ Gemini Live bidirectional voice assistant.
 */
enum class VoiceState(val hudLabel: String) {
    OFFLINE("OFF"),
    CONNECTING("CONNECTING"),
    LISTENING("LISTENING"),
    SPEAKING("SPEAKING"),
    ERROR("ERROR");

    val isConnected: Boolean
        get() = this == LISTENING || this == SPEAKING
}

/**
 * Live audio/caption/mute snapshot exposed for the landscape HUD, floating overlay & pixel face.
 */
data class VoiceLiveSnapshot(
    val userCaption: String = "",
    val assistantCaption: String = "",
    val audioLevel: Float = 0f,
    val micAudioLevel: Float = 0f,
    val voiceLatencyMs: Long = 0L,
    val isMuted: Boolean = false,
    val isFreshStartSession: Boolean = false,
    val errorMessage: String? = null,
    val isWaitingForGestureAnswer: Boolean = false,
    val audioHardwareReady: Boolean = false,
    val audioHardwareSummary: String = ""
)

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
 * Phase 3 -> Phase 4+ bridge enabling the voice subsystem to subscribe directly to
 * unrecognized hand poses (`UnknownGestureHeld`) and finger-gun shot events.
 */
interface VoiceGesturePromptBridge {
    val unknownGesturePrompts: SharedFlow<GestureEvent.UnknownGestureHeld>
    val fingerGunShots: SharedFlow<GestureEvent.FingerGunShot>
    fun publishUnknownGesture(event: GestureEvent.UnknownGestureHeld)
    fun publishFingerGunShot(event: GestureEvent.FingerGunShot)
}

class SharedVoiceGesturePromptBridge : VoiceGesturePromptBridge {
    private val _unknownGesturePrompts = MutableSharedFlow<GestureEvent.UnknownGestureHeld>(
        extraBufferCapacity = 4
    )
    override val unknownGesturePrompts: SharedFlow<GestureEvent.UnknownGestureHeld> =
        _unknownGesturePrompts.asSharedFlow()

    private val _fingerGunShots = MutableSharedFlow<GestureEvent.FingerGunShot>(
        extraBufferCapacity = 4
    )
    override val fingerGunShots: SharedFlow<GestureEvent.FingerGunShot> =
        _fingerGunShots.asSharedFlow()

    override fun publishUnknownGesture(event: GestureEvent.UnknownGestureHeld) {
        _unknownGesturePrompts.tryEmit(event)
    }

    override fun publishFingerGunShot(event: GestureEvent.FingerGunShot) {
        _fingerGunShots.tryEmit(event)
    }
}

/**
 * Contract for the Gemini Live bidirectional voice companion subsystem.
 */
interface VoiceAssistantEngine {
    val state: StateFlow<VoiceState>
    val liveSnapshot: StateFlow<VoiceLiveSnapshot>
    val events: Flow<VoiceEvent>

    suspend fun startSession(freshStart: Boolean = false)
    suspend fun stopSession()
    fun setMuted(muted: Boolean)
    fun toggleMute(): Boolean
    fun verifyAudioHardwareReadiness(hasMicPermission: Boolean)
    fun clearError()
    fun release()
}

/**
 * Pure fallback stub kept cleanly for non-Android JVM unit tests when needed.
 */
class GeminiLiveVoiceStub(
    val gesturePromptBridge: VoiceGesturePromptBridge = SharedVoiceGesturePromptBridge()
) : VoiceAssistantEngine {
    private val _state = MutableStateFlow(VoiceState.OFFLINE)
    override val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _liveSnapshot = MutableStateFlow(VoiceLiveSnapshot())
    override val liveSnapshot: StateFlow<VoiceLiveSnapshot> = _liveSnapshot.asStateFlow()

    private val _events = MutableSharedFlow<VoiceEvent>(extraBufferCapacity = 8)
    override val events: Flow<VoiceEvent> = _events.asSharedFlow()

    override suspend fun startSession(freshStart: Boolean) {
        _liveSnapshot.value = _liveSnapshot.value.copy(isFreshStartSession = freshStart)
    }

    override suspend fun stopSession() {
        _state.value = VoiceState.OFFLINE
    }

    override fun setMuted(muted: Boolean) = Unit
    override fun toggleMute(): Boolean = false
    override fun verifyAudioHardwareReadiness(hasMicPermission: Boolean) = Unit
    override fun clearError() = Unit

    override fun release() {
        _state.value = VoiceState.OFFLINE
    }
}
