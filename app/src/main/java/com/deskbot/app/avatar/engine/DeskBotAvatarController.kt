package com.deskbot.app.avatar.engine

import android.os.SystemClock
import android.util.Log
import com.deskbot.app.avatar.AvatarController
import com.deskbot.app.avatar.AvatarEmotion
import com.deskbot.app.avatar.AvatarState
import com.deskbot.app.social.CompanionMood
import com.deskbot.app.social.PresenceState
import com.deskbot.app.social.SocialStateSnapshot
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Live Phase 5 controller unifying [AvatarController] backward compatibility with the
 * 64x36 animated pixel-art companion face, gaze tracking, lip-sync, social mood, and Studio overrides.
 */
class DeskBotAvatarController : AvatarController {

    private val _avatarState = MutableStateFlow(AvatarState())
    override val avatarState: StateFlow<AvatarState> = _avatarState.asStateFlow()

    private val _resolvedState = MutableStateFlow(AvatarResolvedState())
    val resolvedState: StateFlow<AvatarResolvedState> = _resolvedState.asStateFlow()

    private val lock = Any()
    private val gazeInterpolator = PixelGazeInterpolator()

    private var lastStepMs: Long = 0L
    private var lastDiagLogMs: Long = 0L
    private var lastLoggedExpr: AvatarFaceExpression? = null
    private var voiceOverrideExpression: AvatarFaceExpression? = null
    private var voiceOverrideUntilMs: Long = 0L
    private var studioPreviewExpression: AvatarFaceExpression? = null

    private var absentSinceMs: Long = 0L
    private var lastSuddenEventAtMs: Long = 0L
    private var lastSuddenMood: CompanionMood? = null
    private var prevSocialEvent: String? = null

    private var latestVision: VisionResult = VisionResult()
    private var latestSocial: SocialStateSnapshot = SocialStateSnapshot()
    private var latestVoiceState: VoiceState = VoiceState.OFFLINE
    private var latestVoiceLive: VoiceLiveSnapshot = VoiceLiveSnapshot()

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

    /**
     * Triggered by Gemini Live voice tool `set_avatar_expression`. Auto-expires cleanly.
     */
    fun setVoiceExpressionOverride(
        expression: AvatarFaceExpression?,
        durationMs: Long = DEFAULT_VOICE_OVERRIDE_MS,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            voiceOverrideExpression = expression
            voiceOverrideUntilMs = if (expression != null) nowMs + durationMs else 0L
        }
        Log.i(TAG, "Voice avatar expression override=${expression?.name ?: "CLEARED"}")
    }

    /**
     * Triggered by Pixel Studio Expression Tester (null = auto live sensors).
     */
    fun setStudioPreviewExpression(expression: AvatarFaceExpression?) {
        synchronized(lock) {
            studioPreviewExpression = expression
        }
    }

    fun updateSensorSnapshot(
        visionResult: VisionResult,
        socialState: SocialStateSnapshot,
        voiceState: VoiceState,
        voiceLive: VoiceLiveSnapshot,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            latestVision = visionResult
            latestSocial = socialState
            latestVoiceState = voiceState
            latestVoiceLive = voiceLive

            val prevAbsent = absentSinceMs > 0L
            val currentlyAbsent = !visionResult.telemetry.hasActiveTarget &&
                (socialState.presenceState == PresenceState.BRIEF_ABSENCE ||
                    socialState.presenceState == PresenceState.ABSENT_CALLED ||
                    socialState.presenceState == PresenceState.AWAY_QUIET)
            if (currentlyAbsent) {
                if (!prevAbsent) absentSinceMs = nowMs
            } else {
                absentSinceMs = 0L
            }

            if (socialState.lastEventType == "SUDDEN_APPEARANCE" && prevSocialEvent != "SUDDEN_APPEARANCE") {
                lastSuddenEventAtMs = nowMs
                lastSuddenMood = CompanionMood.HAPPY_SURPRISED
            }
            prevSocialEvent = socialState.lastEventType
        }
    }

    /**
     * Advances animation step cleanly from Compose's 60 FPS frame clock.
     */
    fun stepAnimationFrame(nowMs: Long) {
        val stateSnapshot: AvatarResolvedState
        val legacyBlink: Float
        val legacyEmotion: AvatarEmotion
        val speakingNow: Boolean

        synchronized(lock) {
            val dtSec = if (lastStepMs == 0L) {
                0.016f
            } else {
                ((nowMs - lastStepMs).coerceIn(1L, 100L)) / 1000f
            }
            lastStepMs = nowMs

            if (voiceOverrideExpression != null && nowMs > voiceOverrideUntilMs) {
                voiceOverrideExpression = null
                voiceOverrideUntilMs = 0L
            }

            val targetX = if (latestVision.telemetry.hasActiveTarget) latestVision.telemetry.offsetX else 0f
            val targetY = if (latestVision.telemetry.hasActiveTarget) latestVision.telemetry.offsetY else 0f
            val (gx, gy) = gazeInterpolator.stepGaze(targetX, targetY, dtSec)
            legacyBlink = gazeInterpolator.stepBlink(nowMs, nowMs / 17L)

            val absenceMs = if (absentSinceMs > 0L) (nowMs - absentSinceMs).coerceAtLeast(0L) else 0L
            val activeOverride = studioPreviewExpression ?: voiceOverrideExpression
            val inputs = AvatarSensorInputs(
                nowMs = nowMs,
                hasActiveTarget = latestVision.telemetry.hasActiveTarget,
                targetOffsetX = gx,
                targetOffsetY = gy,
                sustainedEmotion = latestVision.telemetry.faceBehavior.sustainedEmotion,
                activeGestureLabel = latestVision.telemetry.activeGesture?.label,
                presenceState = latestSocial.presenceState,
                absenceDurationMs = absenceMs,
                lastSocialEvent = latestSocial.lastEventType,
                lastSuddenEventAtMs = lastSuddenEventAtMs,
                lastSuddenMood = lastSuddenMood,
                voiceState = latestVoiceState,
                ttsAudioLevel = latestVoiceLive.audioLevel,
                micAudioLevel = latestVoiceLive.micAudioLevel,
                isExecutingToolOrGesture = latestVoiceLive.isWaitingForGestureAnswer,
                overrideExpression = activeOverride
            )
            stateSnapshot = AvatarStateResolver.resolve(inputs, gx, gy)
            speakingNow = stateSnapshot.isSpeaking
            legacyEmotion = mapLegacyEmotion(stateSnapshot.expression)

            _avatarState.value = AvatarState(
                gazeX = gx,
                gazeY = gy,
                emotion = legacyEmotion,
                isSpeaking = speakingNow,
                blinkProgress = legacyBlink
            )
            _resolvedState.value = stateSnapshot

            if (stateSnapshot.expression != lastLoggedExpr || (nowMs - lastDiagLogMs) >= DIAG_LOG_INTERVAL_MS) {
                lastLoggedExpr = stateSnapshot.expression
                lastDiagLogMs = nowMs
                runCatching {
                    Log.i(
                        TAG,
                        "expr=${stateSnapshot.expression.name} gaze=(${String.format(java.util.Locale.US, "%+.2f", gx)},${String.format(java.util.Locale.US, "%+.2f", gy)}) mouth=${stateSnapshot.mouthShape.name} speaking=$speakingNow target=${latestVision.telemetry.hasActiveTarget}"
                    )
                }
            }
        }
    }

    private fun mapLegacyEmotion(expr: AvatarFaceExpression): AvatarEmotion = when (expr) {
        AvatarFaceExpression.HAPPY,
        AvatarFaceExpression.GESTURE_HEART,
        AvatarFaceExpression.GESTURE_SPARKLE -> AvatarEmotion.HAPPY
        AvatarFaceExpression.EMPATHETIC,
        AvatarFaceExpression.SURPRISED,
        AvatarFaceExpression.PLAYFUL -> AvatarEmotion.CURIOUS
        AvatarFaceExpression.FOCUSED,
        AvatarFaceExpression.GESTURE_CROSS -> AvatarEmotion.THINKING
        AvatarFaceExpression.LISTENING -> AvatarEmotion.LISTENING
        AvatarFaceExpression.SLEEPY -> AvatarEmotion.SLEEPY
        AvatarFaceExpression.IDLE -> AvatarEmotion.NEUTRAL
    }

    companion object {
        private const val TAG = "DeskBotAvatar"
        private const val DEFAULT_VOICE_OVERRIDE_MS = 7_500L
        private const val DIAG_LOG_INTERVAL_MS = 3_000L
    }
}
