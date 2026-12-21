package com.deskbot.app.avatar

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Emotional states rendered by the Phase 5 pixel-art companion avatar.
 */
enum class AvatarEmotion {
    NEUTRAL,
    HAPPY,
    CURIOUS,
    LISTENING,
    THINKING,
    SLEEPY,
    LOW_BATTERY
}

/**
 * Render state for the animated pixel-art face.
 *
 * [gazeX] and [gazeY] mirror Phase 1's normalized tracking offsets in [-1.0, +1.0]
 * so the avatar's eyes naturally follow the user.
 */
data class AvatarState(
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val emotion: AvatarEmotion = AvatarEmotion.NEUTRAL,
    val isSpeaking: Boolean = false,
    val blinkProgress: Float = 0f
)

/**
 * Contract for Phase 5 pixel-art face rendering and expression choreography.
 */
interface AvatarController {
    val avatarState: StateFlow<AvatarState>

    fun updateGazeTarget(offsetX: Float, offsetY: Float)
    fun setEmotion(emotion: AvatarEmotion)
    fun setSpeaking(speaking: Boolean)
}

/**
 * Phase 1 standby stub that translates tracking telemetry into gaze coordinates,
 * ready to drive the Phase 5 pixel-art sprite/canvas renderer.
 */
class StandbyAvatarStub : AvatarController {
    private val _avatarState = MutableStateFlow(AvatarState())
    override val avatarState: StateFlow<AvatarState> = _avatarState.asStateFlow()

    override fun updateGazeTarget(offsetX: Float, offsetY: Float) {
        _avatarState.update {
            it.copy(
                gazeX = offsetX.coerceIn(-1f, 1f),
                gazeY = offsetY.coerceIn(-1f, 1f)
            )
        }
    }

    override fun setEmotion(emotion: AvatarEmotion) {
        _avatarState.update { it.copy(emotion = emotion) }
    }

    override fun setSpeaking(speaking: Boolean) {
        _avatarState.update { it.copy(isSpeaking = speaking) }
    }
}
