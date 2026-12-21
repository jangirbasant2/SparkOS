package com.deskbot.app.social

import android.util.Log
import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.NormalizedPoint
import com.deskbot.app.vision.behavior.EmotionKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Human-like Social Companion & Proactive Etiquette Engine (Phase 4.5):
 * - Tolerates brief <1.5s presence dropouts so a single blurry frame never resets presence arming.
 * - Arms leave-frame detection after 5.0s continuous presence.
 * - Fires ONE casual `USER_LEFT_FRAME` after 3.5s continuous absence (never blocked by residual speech flags),
 *   then settles cleanly into `AWAY_QUIET`.
 * - Fires `USER_RETURNED` or `SUDDEN_APPEARANCE` promptly (<0.5s) upon return, with 12s cooldown.
 * - Enforces empathetic emotion reactions (3m per-emotion, 75s global cooldowns) & 15s ignore back-off.
 */
class SocialCompanionEngine(
    private val random: Random = Random.Default
) {
    data class EvaluationInput(
        val nowMs: Long,
        val localHourOfDay: Int,
        val isCameraSensorEnabled: Boolean = true,
        val hasActiveTarget: Boolean,
        val faceScale: Float,
        val targetCenter: NormalizedPoint?,
        val recognizedUserName: String,
        val mouthState: MouthState,
        val instantEmotion: EmotionKind,
        val sustainedEmotion: EmotionKind,
        val isVoiceSessionListening: Boolean,
        val isAssistantSpeaking: Boolean,
        val isUserVoiceActive: Boolean,
        val isToolOrGestureFlowBusy: Boolean,
        val proactivityMode: SocialProactivityMode,
        val reactToAbsenceAndSuddenAppearance: Boolean,
        val empatheticEmotionCheckIns: Boolean
    )

    data class EvaluationResult(
        val snapshot: SocialStateSnapshot,
        val trigger: SocialTrigger? = null
    )

    private val lock = Any()
    private val _state = MutableStateFlow(SocialStateSnapshot())
    val state: StateFlow<SocialStateSnapshot> = _state.asStateFlow()

    private var presenceState = PresenceState.AWAY_QUIET
    private var settleAwayQuietNext = false

    private var presentStartedMs = 0L
    private var accumulatedPresentMs = 0L
    private var absentStartedMs = 0L
    private var returnDisplayUntilMs = 0L
    private var hasEverBeenPresent = false
    private var wasPresentArmed = false
    private var wasArmedBeforeLeave = false

    private var lastFaceScale = 0f
    private var lastTargetCenter: NormalizedPoint? = null
    private var lastTrackSampleMs = 0L

    private var lastGlobalProactiveMs = -GLOBAL_COOLDOWN_MS
    private var lastPresenceEventMs = -PRESENCE_COOLDOWN_MS
    private var lastConversationActivityMs = 0L
    private val lastEmotionAddressedMs = HashMap<EmotionKind, Long>()
    private var prevSustainedEmotion = EmotionKind.NEUTRAL

    private var awaitingProactiveReply = false
    private var lastProactiveInitiatedMs = 0L
    private var ignoredCount = 0
    private var lastEventType: String? = null

    // Log throttling so state transitions & countdowns stay clean in DeskBotSocial logcat
    private var loggedArmedForCurrentStay = false
    private var lastAbsentLogStep = -1L
    private var lastBlockLogKey: String? = null
    private var lastBlockLogMs = 0L

    fun reset(nowMs: Long = 0L) {
        synchronized(lock) {
            presenceState = PresenceState.AWAY_QUIET
            settleAwayQuietNext = false
            presentStartedMs = 0L
            accumulatedPresentMs = 0L
            absentStartedMs = 0L
            returnDisplayUntilMs = 0L
            hasEverBeenPresent = false
            wasPresentArmed = false
            wasArmedBeforeLeave = false
            lastFaceScale = 0f
            lastTargetCenter = null
            lastTrackSampleMs = 0L
            lastGlobalProactiveMs = nowMs - GLOBAL_COOLDOWN_MS
            lastPresenceEventMs = nowMs - PRESENCE_COOLDOWN_MS
            lastConversationActivityMs = nowMs
            lastEmotionAddressedMs.clear()
            prevSustainedEmotion = EmotionKind.NEUTRAL
            awaitingProactiveReply = false
            lastProactiveInitiatedMs = 0L
            ignoredCount = 0
            lastEventType = null
            loggedArmedForCurrentStay = false
            lastAbsentLogStep = -1L
            lastBlockLogKey = null
            lastBlockLogMs = 0L
            _state.value = SocialStateSnapshot()
        }
    }

    fun recordUserSpoke(nowMs: Long) {
        synchronized(lock) {
            lastConversationActivityMs = nowMs
            awaitingProactiveReply = false
            ignoredCount = 0
        }
    }

    fun recordAssistantOrToolActivity(nowMs: Long) {
        synchronized(lock) {
            lastConversationActivityMs = nowMs
        }
    }

    fun evaluate(input: EvaluationInput): EvaluationResult {
        synchronized(lock) {
            val nowMs = input.nowMs

            if (!input.isCameraSensorEnabled) {
                presenceState = PresenceState.AWAY_QUIET
                settleAwayQuietNext = false
                presentStartedMs = 0L
                accumulatedPresentMs = 0L
                absentStartedMs = 0L
                hasEverBeenPresent = false
                wasPresentArmed = false
                wasArmedBeforeLeave = false
                loggedArmedForCurrentStay = false
                val offSnap = SocialStateSnapshot(
                    presenceState = PresenceState.AWAY_QUIET,
                    presenceHudLabel = "CAM OFF",
                    sustainedEmotion = EmotionKind.NEUTRAL,
                    instantEmotion = EmotionKind.NEUTRAL,
                    presentDurationMs = 0L,
                    ignoredProactiveCount = ignoredCount,
                    lastEventType = lastEventType
                )
                _state.value = offSnap
                return EvaluationResult(snapshot = offSnap, trigger = null)
            }

            if (lastConversationActivityMs == 0L) {
                lastConversationActivityMs = nowMs
            }

            // Detect user speech -> reset ignore back-off & update conversation clock
            val userTalking = input.mouthState == MouthState.TALKING || input.isUserVoiceActive
            if (userTalking) {
                lastConversationActivityMs = nowMs
                awaitingProactiveReply = false
                ignoredCount = 0
            } else if (awaitingProactiveReply && (nowMs - lastProactiveInitiatedMs) >= IGNORE_WINDOW_MS) {
                ignoredCount = (ignoredCount + 1).coerceAtMost(MAX_IGNORE_BACKOFF_EXP)
                awaitingProactiveReply = false
                logInfo("Proactive check-in ignored (${IGNORE_WINDOW_MS}ms); ignore backoff count=$ignoredCount")
            }

            val canVoiceReplyBase = input.isVoiceSessionListening &&
                !input.isAssistantSpeaking &&
                !input.isToolOrGestureFlowBusy
            val canInterruptPresentUser = canVoiceReplyBase && !userTalking

            var emittedTrigger: SocialTrigger? = null
            val userLabel = input.recognizedUserName.ifBlank { "friend" }

            if (input.hasActiveTarget) {
                settleAwayQuietNext = false
                lastAbsentLogStep = -1L

                val entryVelocity = computeEntryVelocity(input.targetCenter, nowMs)
                val scaleJump = input.faceScale - lastFaceScale

                if (!hasEverBeenPresent) {
                    hasEverBeenPresent = true
                    presenceState = PresenceState.PRESENT
                    presentStartedMs = nowMs
                    accumulatedPresentMs = 0L
                    loggedArmedForCurrentStay = false
                    lastConversationActivityMs = nowMs
                    logInfo("PRESENCE: PRESENT 0.0s (initial target acquired)")
                } else if (presenceState == PresenceState.ABSENT_CALLED || presenceState == PresenceState.AWAY_QUIET) {
                    val absenceDurationMs = (nowMs - absentStartedMs).coerceAtLeast(0L)
                    val shouldAnnounceReturn = wasArmedBeforeLeave || absenceDurationMs >= 15_000L
                    wasArmedBeforeLeave = false
                    presentStartedMs = nowMs
                    accumulatedPresentMs = 0L
                    loggedArmedForCurrentStay = false
                    lastConversationActivityMs = nowMs

                    if (!shouldAnnounceReturn) {
                        presenceState = PresenceState.PRESENT
                        logInfo("PRESENCE: PRESENT 0.0s (re-acquired after brief unarmed absence)")
                    } else {
                        presenceState = PresenceState.RETURN_EVENT
                        returnDisplayUntilMs = nowMs + RETURN_HUD_BADGE_MS

                        val isSuddenPopIn = absenceDurationMs in 1_000L..SUDDEN_ABSENCE_MAX_MS &&
                            (input.faceScale >= SUDDEN_FACE_SCALE_THRESHOLD ||
                                scaleJump >= SUDDEN_SCALE_JUMP_THRESHOLD ||
                                entryVelocity >= SUDDEN_ENTRY_VELOCITY_THRESHOLD)

                        val blockReason = presenceBlockReason(
                            reactEnabled = input.reactToAbsenceAndSuddenAppearance,
                            isVoiceListening = input.isVoiceSessionListening,
                            isAssistantSpeaking = input.isAssistantSpeaking,
                            isToolBusy = input.isToolOrGestureFlowBusy,
                            sinceLastPresenceMs = nowMs - lastPresenceEventMs
                        )
                        if (blockReason == null) {
                            lastPresenceEventMs = nowMs
                            val absenceSec = (absenceDurationMs / 1000L).coerceAtLeast(1L)
                            val tod = timeOfDayLabel(input.localHourOfDay)
                            emittedTrigger = if (isSuddenPopIn) {
                                val mood = pickWeightedSuddenMood()
                                lastEventType = "SUDDEN_APPEARANCE"
                                SocialTrigger(
                                    eventType = "SUDDEN_APPEARANCE",
                                    mood = mood,
                                    prompt = "[SYSTEM EVENT] The user just re-entered camera view (sudden=true, away=${absenceSec}s, timeOfDay=$tod, mood=${mood.name}). " +
                                        "Speak aloud right now in one short, natural friend-like reaction."
                                )
                            } else {
                                lastEventType = "USER_RETURNED"
                                SocialTrigger(
                                    eventType = "USER_RETURNED",
                                    prompt = "[SYSTEM EVENT] The user just re-entered camera view (sudden=false, away=${absenceSec}s, timeOfDay=$tod, mood=WARM). " +
                                        "Speak aloud right now in one short, natural friend-like reaction."
                                )
                            }
                            logInfo("PRESENCE: RETURNED (away=${absenceSec}s sudden=$isSuddenPopIn mood=${emittedTrigger.mood}) -> FIRING ${emittedTrigger.eventType}")
                        } else {
                            logBlocked("USER_RETURNED", blockReason, nowMs)
                        }
                    }
                } else if (presenceState == PresenceState.BRIEF_ABSENCE) {
                    val dropoutMs = (nowMs - absentStartedMs).coerceAtLeast(0L)
                    if (dropoutMs < BRIEF_DROPOUT_PRESERVE_MS) {
                        logInfo("PRESENCE: brief dropout ${dropoutMs}ms preserved (${accumulatedPresentMs}ms)")
                    }
                    presentStartedMs = nowMs
                    presenceState = PresenceState.PRESENT
                } else if (presenceState == PresenceState.RETURN_EVENT) {
                    presenceState = PresenceState.PRESENT
                }

                lastFaceScale = input.faceScale
                lastTargetCenter = input.targetCenter
                lastTrackSampleMs = nowMs

                val presentDurationMs = (accumulatedPresentMs + (nowMs - presentStartedMs)).coerceAtLeast(0L)
                if (!loggedArmedForCurrentStay && presentDurationMs >= MIN_PRESENT_FOR_ABSENCE_MS) {
                    loggedArmedForCurrentStay = true
                    logInfo(String.format(Locale.US, "PRESENCE: PRESENT %.1fs (ARMED)", presentDurationMs / 1000f))
                }

                // Empathetic sustained emotion triggers (1.8s+ sustained filter handled in classifier)
                val emotion = input.sustainedEmotion
                val isAffectiveEmotion = emotion == EmotionKind.ANGRY || emotion == EmotionKind.SAD || emotion == EmotionKind.HAPPY
                if (emittedTrigger == null &&
                    isAffectiveEmotion &&
                    input.empatheticEmotionCheckIns &&
                    input.proactivityMode != SocialProactivityMode.OFF
                ) {
                    val lastThisEmotionMs = lastEmotionAddressedMs[emotion] ?: (nowMs - SAME_EMOTION_COOLDOWN_MS - 1L)
                    val emotionChanged = emotion != prevSustainedEmotion
                    if ((emotionChanged || (nowMs - lastThisEmotionMs) >= SAME_EMOTION_COOLDOWN_MS) &&
                        (nowMs - lastThisEmotionMs) >= SAME_EMOTION_COOLDOWN_MS
                    ) {
                        val globalElapsed = nowMs - lastGlobalProactiveMs
                        when {
                            !canInterruptPresentUser -> {
                                val reason = when {
                                    !input.isVoiceSessionListening -> "voice_offline"
                                    input.isAssistantSpeaking -> "assistant_speaking"
                                    userTalking -> "user_speaking"
                                    else -> "tool_busy"
                                }
                                logBlocked("EMOTION_$emotion", reason, nowMs)
                            }
                            globalElapsed < input.proactivityMode.globalCooldownMs -> {
                                logBlocked("EMOTION_$emotion", "global_cooldown_${globalElapsed}ms", nowMs)
                            }
                            else -> {
                                lastEmotionAddressedMs[emotion] = nowMs
                                lastGlobalProactiveMs = nowMs
                                lastConversationActivityMs = nowMs
                                emittedTrigger = buildEmotionTrigger(emotion, userLabel)
                                lastEventType = emittedTrigger.eventType
                                logInfo("EMOTION: ${emittedTrigger.eventType} -> FIRING")
                            }
                        }
                    }
                }
                prevSustainedEmotion = emotion

                // Unprompted friend check-in
                if (emittedTrigger == null &&
                    presenceState == PresenceState.PRESENT &&
                    input.proactivityMode != SocialProactivityMode.OFF &&
                    !awaitingProactiveReply &&
                    presentDurationMs >= MIN_PRESENT_FOR_CHECKIN_MS &&
                    emotion != EmotionKind.FOCUSED &&
                    emotion != EmotionKind.DROWSY
                ) {
                    val effectiveInterval = input.proactivityMode.baseCheckInIntervalMs * (1L shl ignoredCount)
                    val quietForMs = nowMs - lastConversationActivityMs
                    val globalElapsed = nowMs - lastGlobalProactiveMs
                    if (quietForMs >= effectiveInterval) {
                        if (!canInterruptPresentUser) {
                            val reason = when {
                                !input.isVoiceSessionListening -> "voice_offline"
                                input.isAssistantSpeaking -> "assistant_speaking"
                                userTalking -> "user_speaking"
                                else -> "tool_busy"
                            }
                            logBlocked("PROACTIVE_CHECKIN", reason, nowMs)
                        } else if (globalElapsed < input.proactivityMode.globalCooldownMs) {
                            logBlocked("PROACTIVE_CHECKIN", "global_cooldown", nowMs)
                        } else {
                            awaitingProactiveReply = true
                            lastProactiveInitiatedMs = nowMs
                            lastGlobalProactiveMs = nowMs
                            lastConversationActivityMs = nowMs
                            lastEventType = "PROACTIVE_CHECKIN"
                            val tod = timeOfDayLabel(input.localHourOfDay)
                            emittedTrigger = SocialTrigger(
                                eventType = "PROACTIVE_CHECKIN",
                                prompt = "[SYSTEM EVENT] The user ($userLabel) has been quietly sitting in front of you at $tod. " +
                                    "Say one brief, warm, casual friend-like check-in sentence giving them an easy out."
                            )
                            logInfo("PROACTIVE_CHECKIN fired (quiet=${quietForMs / 1000}s backoff=x${1 shl ignoredCount})")
                        }
                    }
                }
            } else {
                // No target visible
                if (presenceState == PresenceState.PRESENT || presenceState == PresenceState.RETURN_EVENT) {
                    val totalPresent = accumulatedPresentMs + (nowMs - presentStartedMs).coerceAtLeast(0L)
                    accumulatedPresentMs = totalPresent
                    presentStartedMs = nowMs
                    wasPresentArmed = totalPresent >= MIN_PRESENT_FOR_ABSENCE_MS
                    presenceState = PresenceState.BRIEF_ABSENCE
                    absentStartedMs = nowMs
                    settleAwayQuietNext = false
                    lastAbsentLogStep = 0L
                } else if (presenceState == PresenceState.BRIEF_ABSENCE) {
                    val absentElapsed = nowMs - absentStartedMs
                    val step = absentElapsed / 1_000L
                    if (step > lastAbsentLogStep && absentElapsed < BRIEF_ABSENCE_LIMIT_MS) {
                        lastAbsentLogStep = step
                        logInfo(String.format(Locale.US, "PRESENCE: ABSENT %.1fs (armed=%b)", absentElapsed / 1000f, wasPresentArmed))
                    }

                    if (absentElapsed >= BRIEF_ABSENCE_LIMIT_MS) {
                        if (wasPresentArmed) {
                            wasArmedBeforeLeave = true
                            // NOTE: USER_LEFT_FRAME is NEVER blocked by isUserSpeaking because user is absent!
                            val blockReason = presenceBlockReason(
                                reactEnabled = input.reactToAbsenceAndSuddenAppearance,
                                isVoiceListening = input.isVoiceSessionListening,
                                isAssistantSpeaking = input.isAssistantSpeaking,
                                isToolBusy = input.isToolOrGestureFlowBusy,
                                sinceLastPresenceMs = nowMs - lastPresenceEventMs
                            )
                            if (blockReason == null) {
                                presenceState = PresenceState.ABSENT_CALLED
                                settleAwayQuietNext = true
                                wasPresentArmed = false
                                lastPresenceEventMs = nowMs
                                lastEventType = "USER_LEFT_FRAME"
                                emittedTrigger = SocialTrigger(
                                    eventType = "USER_LEFT_FRAME",
                                    prompt = "[SYSTEM EVENT] The user just walked out of camera view. Speak aloud right now in one short, casual friend-like sentence asking where they went."
                                )
                                logInfo(String.format(Locale.US, "PRESENCE: ABSENT %.1fs -> FIRING USER_LEFT_FRAME", absentElapsed / 1000f))
                            } else {
                                logBlocked("USER_LEFT_FRAME", blockReason, nowMs)
                                presenceState = PresenceState.AWAY_QUIET
                                wasPresentArmed = false
                            }
                        } else {
                            wasArmedBeforeLeave = false
                            presenceState = PresenceState.AWAY_QUIET
                            wasPresentArmed = false
                        }
                    }
                } else if (presenceState == PresenceState.ABSENT_CALLED || settleAwayQuietNext) {
                    presenceState = PresenceState.AWAY_QUIET
                    settleAwayQuietNext = false
                }
            }

            val presentDur = if (presenceState == PresenceState.PRESENT || presenceState == PresenceState.RETURN_EVENT) {
                (accumulatedPresentMs + (nowMs - presentStartedMs)).coerceAtLeast(0L)
            } else {
                0L
            }

            val hudLabel = when {
                presenceState == PresenceState.RETURN_EVENT || nowMs < returnDisplayUntilMs -> "RETURNED"
                presenceState == PresenceState.PRESENT -> {
                    if (presentDur >= MIN_PRESENT_FOR_ABSENCE_MS) {
                        "PRESENT (ARMED)"
                    } else {
                        String.format(Locale.US, "PRESENT %.1fs", presentDur / 1000f)
                    }
                }
                presenceState == PresenceState.BRIEF_ABSENCE -> {
                    val absSec = (nowMs - absentStartedMs).coerceAtLeast(0L) / 1000f
                    String.format(Locale.US, "ABSENT %.1fs", absSec)
                }
                presenceState == PresenceState.ABSENT_CALLED -> "CALLED"
                else -> "AWAY"
            }

            val snap = SocialStateSnapshot(
                presenceState = presenceState,
                presenceHudLabel = hudLabel,
                sustainedEmotion = input.sustainedEmotion,
                instantEmotion = input.instantEmotion,
                presentDurationMs = presentDur,
                ignoredProactiveCount = ignoredCount,
                lastEventType = lastEventType
            )
            _state.value = snap
            return EvaluationResult(snapshot = snap, trigger = emittedTrigger)
        }
    }

    private fun presenceBlockReason(
        reactEnabled: Boolean,
        isVoiceListening: Boolean,
        isAssistantSpeaking: Boolean,
        isToolBusy: Boolean,
        sinceLastPresenceMs: Long
    ): String? {
        return when {
            !reactEnabled -> "react_leave_return_off"
            !isVoiceListening -> "voice_not_listening"
            isAssistantSpeaking -> "assistant_speaking"
            isToolBusy -> "tool_or_gesture_busy"
            sinceLastPresenceMs < PRESENCE_COOLDOWN_MS -> "presence_cooldown_${PRESENCE_COOLDOWN_MS - sinceLastPresenceMs}ms"
            else -> null
        }
    }

    private fun buildEmotionTrigger(emotion: EmotionKind, userLabel: String): SocialTrigger {
        return when (emotion) {
            EmotionKind.ANGRY -> SocialTrigger(
                eventType = "USER_LOOKS_ANGRY",
                prompt = "[SYSTEM EVENT] $userLabel looks frustrated or tense. Lower your energy, stay calm and supportive, never lecture, and gently offer a quick breather or chill music."
            )
            EmotionKind.SAD -> SocialTrigger(
                eventType = "USER_LOOKS_SAD",
                prompt = "[SYSTEM EVENT] $userLabel looks down or sad. Validate their feelings first (never say \"don't be sad\" or dismiss it), speak warmly like a close friend, ask gently if everything's okay, and offer to listen or distract them."
            )
            else -> SocialTrigger(
                eventType = "USER_LOOKS_HAPPY",
                prompt = "[SYSTEM EVENT] $userLabel looks genuinely happy! Match their upbeat energy warmly in 1 to 2 short spoken sentences."
            )
        }
    }

    private fun pickWeightedSuddenMood(): CompanionMood {
        val roll = random.nextInt(100)
        return when {
            roll < 35 -> CompanionMood.HAPPY_SURPRISED
            roll < 65 -> CompanionMood.PLAYFULLY_STARTLED
            roll < 90 -> CompanionMood.AMUSED
            else -> CompanionMood.MOCK_ANNOYED
        }
    }

    private fun computeEntryVelocity(center: NormalizedPoint?, nowMs: Long): Float {
        val prev = lastTargetCenter ?: return 0f
        val cur = center ?: return 0f
        val dtMs = (nowMs - lastTrackSampleMs).coerceAtLeast(1L)
        if (dtMs > 3_000L) return 0f
        val dist = hypot(cur.x - prev.x, cur.y - prev.y)
        return dist / (dtMs / 1000f)
    }

    private fun timeOfDayLabel(hour: Int): String = when (hour) {
        in 5..11 -> "MORNING"
        in 12..16 -> "AFTERNOON"
        in 17..21 -> "EVENING"
        else -> "LATE_NIGHT"
    }

    private fun logInfo(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    private fun logBlocked(event: String, reason: String, nowMs: Long) {
        val key = "$event:$reason"
        if (key != lastBlockLogKey || (nowMs - lastBlockLogMs) >= 2_500L) {
            lastBlockLogKey = key
            lastBlockLogMs = nowMs
            logInfo("BLOCKED_BY: $reason (event=$event)")
        }
    }

    companion object {
        private const val TAG = "SparkSocial"
        const val MIN_PRESENT_FOR_ABSENCE_MS = 5_000L
        const val BRIEF_DROPOUT_PRESERVE_MS = 1_500L
        const val BRIEF_ABSENCE_LIMIT_MS = 3_500L
        const val MIN_PRESENT_FOR_CHECKIN_MS = 5_000L
        const val GLOBAL_COOLDOWN_MS = 75_000L
        const val PRESENCE_COOLDOWN_MS = 12_000L
        const val SAME_EMOTION_COOLDOWN_MS = 180_000L // 3 minutes
        const val IGNORE_WINDOW_MS = 15_000L
        const val MAX_IGNORE_BACKOFF_EXP = 3

        private const val RETURN_HUD_BADGE_MS = 1_500L
        private const val SUDDEN_ABSENCE_MAX_MS = 45_000L
        private const val SUDDEN_FACE_SCALE_THRESHOLD = 0.16f
        private const val SUDDEN_SCALE_JUMP_THRESHOLD = 0.06f
        private const val SUDDEN_ENTRY_VELOCITY_THRESHOLD = 0.65f
    }
}
