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
import com.deskbot.app.vision.gestures.FingerGunTarget
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Calendar
import java.util.Locale

/**
 * Live Phase 5.2 controller unifying [AvatarController] backward compatibility with the
 * center-locked 64x36 animated pixel-art face, Gemini Live autonomous AI emotions (`set_bot_emotion`),
 * directional finger-gun shot reactions, timed system events, battery alerts, voice lip-sync,
 * and Studio/Guide previews.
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

    private var manualOverrideExpression: AvatarFaceExpression? = null
    private var manualOverrideSpeakingPreview: Boolean = false
    private var manualOverrideUntilMs: Long = 0L
    private var studioPreviewExpression: AvatarFaceExpression? = null

    // Autonomous Gemini Live AI Emotion window (via compose_face, set_bot_emotion or transcript backup)
    private var aiEmotionOverride: AvatarFaceExpression? = null
    private var aiComposedFaceOverride: ComposedFaceSpec? = null
    private var aiEmotionUntilMs: Long = 0L
    private var lastExplicitAiEmotionAtMs: Long = 0L
    private var studioComposedPreview: ComposedFaceSpec? = null

    // Finger-gun shot timeline (Stage 1 flash -> Stage 2 sparks -> Stage 3 reboot -> 1.5s GRUMPY)
    private var activeShotTarget: FingerGunTarget? = null
    private var shotStartedAtMs: Long = 0L
    private var postShotGrumpyUntilMs: Long = 0L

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
    private var allowAiEmotionControl: Boolean = true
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

    /**
     * Triggered by Gemini Live `set_bot_emotion` / `set_avatar_expression` tool or transcript sentiment backup.
     */
    fun triggerAiEmotion(
        expression: AvatarFaceExpression,
        durationMs: Long = DEFAULT_AI_EMOTION_MS,
        fromExplicitToolCall: Boolean = true,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        val clampedDuration = durationMs.coerceIn(MIN_AI_EMOTION_MS, MAX_AI_EMOTION_MS)
        synchronized(lock) {
            if (!allowAiEmotionControl && !fromExplicitToolCall) return
            aiComposedFaceOverride = null
            aiEmotionOverride = expression
            aiEmotionUntilMs = nowMs + clampedDuration
            if (fromExplicitToolCall) {
                lastExplicitAiEmotionAtMs = nowMs
            }
        }
        Log.i(
            TAG,
            String.format(Locale.US, "AI_EMOTION: %s (%.1fs, explicit=%b)", expression.displayLabel, clampedDuration / 1000f, fromExplicitToolCall)
        )
    }

    /**
     * Triggered by Gemini Live `compose_face` tool or Free-Mix Composer live test.
     */
    fun triggerComposedFace(
        spec: ComposedFaceSpec,
        durationMs: Long = DEFAULT_COMPOSED_FACE_MS,
        fromExplicitToolCall: Boolean = true,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        val clampedDuration = durationMs.coerceIn(MIN_AI_EMOTION_MS, MAX_AI_EMOTION_MS)
        synchronized(lock) {
            if (!allowAiEmotionControl && fromExplicitToolCall) return
            aiEmotionOverride = null
            aiComposedFaceOverride = spec
            aiEmotionUntilMs = nowMs + clampedDuration
            if (fromExplicitToolCall) {
                lastExplicitAiEmotionAtMs = nowMs
            }
        }
        runCatching {
            Log.i(
                TAG,
                String.format(Locale.US, "COMPOSED_FACE: %s (%.1fs)", spec.summaryLabel(), clampedDuration / 1000f)
            )
        }
    }

    fun setStudioComposedPreview(spec: ComposedFaceSpec?) {
        synchronized(lock) {
            studioComposedPreview = spec
        }
    }

    /**
     * Returns true if Gemini has not explicitly called `set_bot_emotion` in the last 3 seconds,
     * allowing zero-latency transcript sentiment backup to run without overriding AI tool intent.
     */
    fun shouldApplyTranscriptSentimentBackup(nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        synchronized(lock) {
            return allowAiEmotionControl && (nowMs - lastExplicitAiEmotionAtMs) >= AI_BACKUP_QUIET_WINDOW_MS
        }
    }

    fun triggerFingerGunShot(
        target: FingerGunTarget,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            activeShotTarget = target
            shotStartedAtMs = nowMs
            postShotGrumpyUntilMs = nowMs + AvatarStateResolver.SHOT_TOTAL_DURATION_MS + POST_SHOT_GRUMPY_MS
        }
        Log.i(TAG, "SHOT_EVENT: hand=${target.name} -> screenEye=${target.name}")
    }

    fun setVoiceExpressionOverride(
        expression: AvatarFaceExpression?,
        durationMs: Long = DEFAULT_VOICE_OVERRIDE_MS,
        speakingPreview: Boolean = false,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            manualOverrideExpression = expression
            manualOverrideSpeakingPreview = speakingPreview && expression != null
            manualOverrideUntilMs = if (expression != null) nowMs + durationMs else 0L
        }
        Log.i(TAG, "Avatar manual override=${expression?.name ?: "CLEARED"} durationMs=$durationMs")
    }

    fun triggerGuidePreview(
        spec: AvatarExpressionSpec,
        durationMs: Long = 3_000L,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            // If testing SHOT_* in Guide, run the real multi-stage shot sequence cleanly!
            when (spec.expression) {
                AvatarFaceExpression.SHOT_LEFT_EYE -> {
                    manualOverrideExpression = null
                    triggerFingerGunShot(FingerGunTarget.LEFT, nowMs)
                    stepAnimationFrame(nowMs)
                    return
                }
                AvatarFaceExpression.SHOT_RIGHT_EYE -> {
                    manualOverrideExpression = null
                    triggerFingerGunShot(FingerGunTarget.RIGHT, nowMs)
                    stepAnimationFrame(nowMs)
                    return
                }
                AvatarFaceExpression.SHOT_BOTH_EYES -> {
                    manualOverrideExpression = null
                    triggerFingerGunShot(FingerGunTarget.BOTH, nowMs)
                    stepAnimationFrame(nowMs)
                    return
                }
                else -> Unit
            }
        }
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
        allowAiEmotions: Boolean = allowAiEmotionControl,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        synchronized(lock) {
            followFaceOnScreen = followFace
            allowAiEmotionControl = allowAiEmotions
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

            if (manualOverrideExpression != null && nowMs > manualOverrideUntilMs) {
                manualOverrideExpression = null
                manualOverrideSpeakingPreview = false
                manualOverrideUntilMs = 0L
            }

            if ((aiEmotionOverride != null || aiComposedFaceOverride != null) && nowMs > aiEmotionUntilMs) {
                aiEmotionOverride = null
                aiComposedFaceOverride = null
                aiEmotionUntilMs = 0L
            }

            // Advance active Finger-Gun Shot stage timeline
            val curShotTarget = activeShotTarget
            val shotElapsed = if (curShotTarget != null) {
                val e = (nowMs - shotStartedAtMs).coerceAtLeast(0L)
                if (e > AvatarStateResolver.SHOT_TOTAL_DURATION_MS) {
                    activeShotTarget = null
                    0L
                } else {
                    e
                }
            } else {
                0L
            }
            val inPostShotGrumpy = activeShotTarget == null && nowMs <= postShotGrumpyUntilMs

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
            val activeManualOverride = studioPreviewExpression ?: manualOverrideExpression
            val cal = Calendar.getInstance()

            val inputs = AvatarSensorInputs(
                nowMs = nowMs,
                followFaceOnScreen = followFaceOnScreen,
                allowAiEmotionControl = allowAiEmotionControl,
                hasActiveTarget = latestVision.telemetry.hasActiveTarget,
                targetOffsetX = gx,
                targetOffsetY = gy,
                sustainedEmotion = latestVision.telemetry.faceBehavior.sustainedEmotion,
                activeGestureLabel = latestVision.telemetry.activeGesture?.label,
                nervousAimActive = latestVision.telemetry.fingerGunAimActive,
                activeShotTarget = activeShotTarget,
                shotElapsedMs = shotElapsed,
                isPostShotGrumpyActive = inPostShotGrumpy,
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
                aiEmotionOverride = aiEmotionOverride,
                aiComposedFaceOverride = aiComposedFaceOverride,
                overrideExpression = activeManualOverride,
                overrideComposedFace = studioComposedPreview,
                overrideSpeakingPreview = manualOverrideSpeakingPreview && studioPreviewExpression == null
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
        AvatarFaceExpression.COOL,
        AvatarFaceExpression.NERVOUS_AIM -> AvatarEmotion.CURIOUS
        AvatarFaceExpression.FOCUSED,
        AvatarFaceExpression.GESTURE_CROSS,
        AvatarFaceExpression.GRUMPY,
        AvatarFaceExpression.GLITCH_ERROR,
        AvatarFaceExpression.SHOT_LEFT_EYE,
        AvatarFaceExpression.SHOT_RIGHT_EYE,
        AvatarFaceExpression.SHOT_BOTH_EYES -> AvatarEmotion.THINKING
        AvatarFaceExpression.LISTENING -> AvatarEmotion.LISTENING
        AvatarFaceExpression.SLEEPY,
        AvatarFaceExpression.DROWSY -> AvatarEmotion.SLEEPY
        AvatarFaceExpression.LOW_BATTERY -> AvatarEmotion.LOW_BATTERY
        AvatarFaceExpression.IDLE -> AvatarEmotion.NEUTRAL
    }

    companion object {
        private const val TAG = "SparkAvatar"
        private const val DEFAULT_VOICE_OVERRIDE_MS = 7_500L
        const val DEFAULT_AI_EMOTION_MS = 4_500L
        const val DEFAULT_COMPOSED_FACE_MS = 5_000L
        const val MIN_AI_EMOTION_MS = 1_500L
        const val MAX_AI_EMOTION_MS = 10_000L
        const val AI_BACKUP_QUIET_WINDOW_MS = 3_000L
        private const val DIAG_LOG_INTERVAL_MS = 3_000L
        private const val CHARGING_EVENT_MS = 4_000L
        private const val GLITCH_EVENT_MS = 2_500L
        private const val COOL_EVENT_MS = 3_000L
        private const val UNKNOWN_GESTURE_HOLD_MS = 3_000L
        private const val POST_HEART_SHY_MS = 2_500L
        private const val POST_SHOT_GRUMPY_MS = 1_500L
        private const val REUNION_STARSTRUCK_MIN_ABSENCE_MS = 15L * 60_000L
        private const val REUNION_STARSTRUCK_DURATION_MS = 4_000L
        private const val PROACTIVE_WINK_MS = 3_000L
    }
}
