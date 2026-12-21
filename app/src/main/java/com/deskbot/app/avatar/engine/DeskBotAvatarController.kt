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
import java.util.Calendar
import java.util.Locale

/**
 * Live Phase 5.1 controller unifying [AvatarController] backward compatibility with the
 * center-locked 64x36 animated pixel-art face, 22 catalog expressions, timed system reactions,
 * battery alerts, voice lip-sync, and Studio/Guide test previews.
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
    private var lastLoggedSpecId: String? = null

    private var voiceOverrideExpression: AvatarFaceExpression? = null
    private var voiceOverrideSpeakingPreview: Boolean = false
    private var voiceOverrideUntilMs: Long = 0L
    private var studioPreviewExpression: AvatarFaceExpression? = null

    // Timed event windows
    private var glitchErrorUntilMs: Long = 0L
    private var chargingCelebrationUntilMs: Long = 0L
    private var coolFeedbackUntilMs: Long = 0L
    private var unknownGestureUntilMs: Long = 0L
    private var postHeartShyUntilMs: Long = 0L
    private var reunionStarstruckUntilMs: Long = 0L
    private var proactiveWinkUntilMs: Long = 0L

    private var absentSinceMs: Long = 0L
    private var lastKnownAbsenceMs: Long = 0L
    private var lastSuddenEventAtMs: Long = 0L
    private var lastSuddenMood: CompanionMood? = null
    private var prevSocialEvent: String? = null
    private var prevWasHeartGesture: Boolean = false

    private var followFaceOnScreen: Boolean = false
    private var batteryPercent: Int = 100
    private var isCharging: Boolean = false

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

    fun setVoiceExpressionOverride(
        expression: AvatarFaceExpression?,
        durationMs: Long = DEFAULT_VOICE_OVERRIDE_MS,
        speakingPreview: Boolean = false,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            voiceOverrideExpression = expression
            voiceOverrideSpeakingPreview = speakingPreview && expression != null
            voiceOverrideUntilMs = if (expression != null) nowMs + durationMs else 0L
        }
        Log.i(TAG, "Avatar expression override=${expression?.name ?: "CLEARED"} durationMs=$durationMs")
    }

    fun triggerGuidePreview(
        spec: AvatarExpressionSpec,
        durationMs: Long = 3_000L,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        setVoiceExpressionOverride(
            expression = spec.expression,
            durationMs = durationMs,
            speakingPreview = spec.isSpeakingPreview,
            nowMs = nowMs
        )
        stepAnimationFrame(nowMs)
    }

    fun setStudioPreviewExpression(expression: AvatarFaceExpression?) {
        synchronized(lock) {
            studioPreviewExpression = expression
        }
    }

    fun triggerChargingCelebration(nowMs: Long = SystemClock.uptimeMillis()) {
        synchronized(lock) {
            chargingCelebrationUntilMs = nowMs + CHARGING_EVENT_MS
        }
    }

    fun triggerGlitchError(nowMs: Long = SystemClock.uptimeMillis()) {
        synchronized(lock) {
            glitchErrorUntilMs = nowMs + GLITCH_EVENT_MS
        }
    }

    fun triggerCoolFeedback(nowMs: Long = SystemClock.uptimeMillis()) {
        synchronized(lock) {
            coolFeedbackUntilMs = nowMs + COOL_EVENT_MS
        }
    }

    fun triggerUnknownGesturePrompt(nowMs: Long = SystemClock.uptimeMillis()) {
        synchronized(lock) {
            unknownGestureUntilMs = nowMs + UNKNOWN_GESTURE_HOLD_MS
        }
    }

    fun updateBatteryStatus(percent: Int, charging: Boolean) {
        synchronized(lock) {
            batteryPercent = percent.coerceIn(0, 100)
            isCharging = charging
        }
    }

    fun updateSensorSnapshot(
        visionResult: VisionResult,
        socialState: SocialStateSnapshot,
        voiceState: VoiceState,
        voiceLive: VoiceLiveSnapshot,
        followFace: Boolean = followFaceOnScreen,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            followFaceOnScreen = followFace
            latestVision = visionResult
            latestSocial = socialState
            latestVoiceState = voiceState
            latestVoiceLive = voiceLive

            val isHeartNow = visionResult.telemetry.activeGesture?.label?.equals("HEART", ignoreCase = true) == true
            if (prevWasHeartGesture && !isHeartNow) {
                postHeartShyUntilMs = nowMs + POST_HEART_SHY_MS
            }
            prevWasHeartGesture = isHeartNow

            val prevAbsent = absentSinceMs > 0L
            val currentlyAbsent = !visionResult.telemetry.hasActiveTarget &&
                (socialState.presenceState == PresenceState.BRIEF_ABSENCE ||
                    socialState.presenceState == PresenceState.ABSENT_CALLED ||
                    socialState.presenceState == PresenceState.AWAY_QUIET)
            if (currentlyAbsent) {
                if (!prevAbsent) absentSinceMs = nowMs
                lastKnownAbsenceMs = (nowMs - absentSinceMs).coerceAtLeast(0L)
            } else {
                absentSinceMs = 0L
            }

            if (socialState.lastEventType != prevSocialEvent) {
                when (socialState.lastEventType) {
                    "SUDDEN_APPEARANCE" -> {
                        lastSuddenEventAtMs = nowMs
                        lastSuddenMood = CompanionMood.HAPPY_SURPRISED
                    }
                    "USER_RETURNED" -> {
                        if (lastKnownAbsenceMs >= REUNION_STARSTRUCK_MIN_ABSENCE_MS) {
                            reunionStarstruckUntilMs = nowMs + REUNION_STARSTRUCK_DURATION_MS
                        }
                        lastKnownAbsenceMs = 0L
                    }
                    "PROACTIVE_CHECKIN" -> {
                        proactiveWinkUntilMs = nowMs + PROACTIVE_WINK_MS
                    }
                }
            }
            prevSocialEvent = socialState.lastEventType
        }
    }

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
                voiceOverrideSpeakingPreview = false
                voiceOverrideUntilMs = 0L
            }

            val targetX = if (followFaceOnScreen && latestVision.telemetry.hasActiveTarget) {
                latestVision.telemetry.offsetX
            } else {
                0f
            }
            val targetY = if (followFaceOnScreen && latestVision.telemetry.hasActiveTarget) {
                latestVision.telemetry.offsetY
            } else {
                0f
            }
            val (gx, gy) = if (followFaceOnScreen) {
                gazeInterpolator.stepGaze(targetX, targetY, dtSec)
            } else {
                gazeInterpolator.stepGaze(0f, 0f, 1f)
                0f to 0f
            }
            legacyBlink = gazeInterpolator.stepBlink(nowMs, nowMs / 17L)

            val absenceMs = if (absentSinceMs > 0L) (nowMs - absentSinceMs).coerceAtLeast(0L) else 0L
            val activeOverride = studioPreviewExpression ?: voiceOverrideExpression
            val cal = Calendar.getInstance()

            val inputs = AvatarSensorInputs(
                nowMs = nowMs,
                followFaceOnScreen = followFaceOnScreen,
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
                isUnknownGestureRecent = nowMs <= unknownGestureUntilMs,
                isPostHeartShyActive = nowMs <= postHeartShyUntilMs,
                isCoolFeedbackActive = nowMs <= coolFeedbackUntilMs,
                isChargingCelebrationActive = nowMs <= chargingCelebrationUntilMs,
                isGlitchErrorActive = nowMs <= glitchErrorUntilMs,
                isReunionStarstruckActive = nowMs <= reunionStarstruckUntilMs,
                isProactiveWinkActive = nowMs <= proactiveWinkUntilMs,
                batteryPercent = batteryPercent,
                isCharging = isCharging,
                localHourOfDay = cal.get(Calendar.HOUR_OF_DAY),
                localMinuteOfDay = cal.get(Calendar.MINUTE),
                overrideExpression = activeOverride,
                overrideSpeakingPreview = voiceOverrideSpeakingPreview && studioPreviewExpression == null
            )

            stateSnapshot = AvatarStateResolver.resolve(inputs, gx, gy)
            speakingNow = stateSnapshot.isSpeaking
            legacyEmotion = mapLegacyEmotion(stateSnapshot.expression)

            _avatarState.value = AvatarState(
                gazeX = stateSnapshot.gazeX,
                gazeY = stateSnapshot.gazeY,
                emotion = legacyEmotion,
                isSpeaking = speakingNow,
                blinkProgress = legacyBlink
            )
            _resolvedState.value = stateSnapshot

            if (stateSnapshot.activeSpecId != lastLoggedSpecId || (nowMs - lastDiagLogMs) >= DIAG_LOG_INTERVAL_MS) {
                lastLoggedSpecId = stateSnapshot.activeSpecId
                lastDiagLogMs = nowMs
                runCatching {
                    Log.i(
                        TAG,
                        "face=${stateSnapshot.activeSpecId} follow=$followFaceOnScreen gaze=(${String.format(Locale.US, "%+.2f", stateSnapshot.gazeX)},${String.format(Locale.US, "%+.2f", stateSnapshot.gazeY)}) mouth=${stateSnapshot.mouthShape.name} reason=\"${stateSnapshot.activeReason}\""
                    )
                }
            }
        }
    }

    private fun mapLegacyEmotion(expr: AvatarFaceExpression): AvatarEmotion = when (expr) {
        AvatarFaceExpression.HAPPY,
        AvatarFaceExpression.GESTURE_HEART,
        AvatarFaceExpression.GESTURE_SPARKLE,
        AvatarFaceExpression.STARSTRUCK,
        AvatarFaceExpression.SHY_BLUSH,
        AvatarFaceExpression.WINK,
        AvatarFaceExpression.CHARGING -> AvatarEmotion.HAPPY
        AvatarFaceExpression.EMPATHETIC,
        AvatarFaceExpression.SURPRISED,
        AvatarFaceExpression.PLAYFUL,
        AvatarFaceExpression.CURIOUS,
        AvatarFaceExpression.COOL -> AvatarEmotion.CURIOUS
        AvatarFaceExpression.FOCUSED,
        AvatarFaceExpression.GESTURE_CROSS,
        AvatarFaceExpression.GRUMPY,
        AvatarFaceExpression.GLITCH_ERROR -> AvatarEmotion.THINKING
        AvatarFaceExpression.LISTENING -> AvatarEmotion.LISTENING
        AvatarFaceExpression.SLEEPY,
        AvatarFaceExpression.DROWSY -> AvatarEmotion.SLEEPY
        AvatarFaceExpression.LOW_BATTERY -> AvatarEmotion.LOW_BATTERY
        AvatarFaceExpression.IDLE -> AvatarEmotion.NEUTRAL
    }

    companion object {
        private const val TAG = "DeskBotAvatar"
        private const val DEFAULT_VOICE_OVERRIDE_MS = 7_500L
        private const val DIAG_LOG_INTERVAL_MS = 3_000L
        private const val CHARGING_EVENT_MS = 4_000L
        private const val GLITCH_EVENT_MS = 2_500L
        private const val COOL_EVENT_MS = 3_000L
        private const val UNKNOWN_GESTURE_HOLD_MS = 3_000L
        private const val POST_HEART_SHY_MS = 2_500L
        private const val REUNION_STARSTRUCK_MIN_ABSENCE_MS = 15L * 60_000L
        private const val REUNION_STARSTRUCK_DURATION_MS = 4_000L
        private const val PROACTIVE_WINK_MS = 3_000L
    }
}
