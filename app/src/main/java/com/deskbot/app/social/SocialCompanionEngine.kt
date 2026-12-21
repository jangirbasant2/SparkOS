package com.deskbot.app.social

import android.util.Log
import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.NormalizedPoint
import com.deskbot.app.vision.behavior.EmotionKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Pure Kotlin human-like Social Companion & Proactive Etiquette Engine (Phase 4.5).
 *
 * Manages:
 * 1. Presence & absence state machine (`PRESENT -> BRIEF_ABSENCE (0..4.5s) -> ABSENT_CALLED -> AWAY_QUIET -> RETURN_EVENT / SUDDEN_APPEARANCE`).
 * 2. Empathetic emotion-response triggers for sustained `HAPPY`, `ANGRY`, and `SAD` states (with 3-minute per-emotion cooldowns).
 * 3. Unprompted friend check-ins with exponential ignore back-off (doubles interval after 15s unacknowledged) and strict anti-interrupt / cooldown guardrails.
 */
class SocialCompanionEngine(
    private val random: Random = Random.Default
) {
    data class EvaluationInput(
        val nowMs: Long,
        val localHourOfDay: Int,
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
    private var absentStartedMs = 0L
    private var hasEverBeenPresent = false
    private var wasPresentLongEnough = false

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

    fun reset(nowMs: Long = 0L) {
        synchronized(lock) {
            presenceState = PresenceState.AWAY_QUIET
            settleAwayQuietNext = false
            presentStartedMs = 0L
            absentStartedMs = 0L
            hasEverBeenPresent = false
            wasPresentLongEnough = false
            lastFaceScale = 0f
            lastTargetCenter = null
            lastTrackSampleMs = 0L
            lastGlobalProactiveMs = nowMs - 75_000L
            lastPresenceEventMs = nowMs - PRESENCE_COOLDOWN_MS
            lastConversationActivityMs = nowMs
            lastEmotionAddressedMs.clear()
            prevSustainedEmotion = EmotionKind.NEUTRAL
            awaitingProactiveReply = false
            lastProactiveInitiatedMs = 0L
            ignoredCount = 0
            lastEventType = null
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

            val canInterruptSafely = input.isVoiceSessionListening &&
                !input.isAssistantSpeaking &&
                !userTalking &&
                !input.isToolOrGestureFlowBusy

            var emittedTrigger: SocialTrigger? = null
            val tod = timeOfDayLabel(input.localHourOfDay)
            val userLabel = input.recognizedUserName.ifBlank { "friend" }

            if (input.hasActiveTarget) {
                settleAwayQuietNext = false

                val entryVelocity = computeEntryVelocity(input.targetCenter, nowMs)
                val scaleJump = input.faceScale - lastFaceScale

                if (!hasEverBeenPresent) {
                    // Initial acquisition on launch: silently enter PRESENT without annoying startup chatter
                    hasEverBeenPresent = true
                    presenceState = PresenceState.PRESENT
                    presentStartedMs = nowMs
                    lastConversationActivityMs = nowMs
                } else if (presenceState == PresenceState.ABSENT_CALLED || presenceState == PresenceState.AWAY_QUIET) {
                    val absenceDurationMs = (nowMs - absentStartedMs).coerceAtLeast(0L)
                    presenceState = PresenceState.RETURN_EVENT
                    presentStartedMs = nowMs
                    lastConversationActivityMs = nowMs

                    val isSuddenPopIn = absenceDurationMs in 1_000L..SUDDEN_ABSENCE_MAX_MS &&
                        (input.faceScale >= SUDDEN_FACE_SCALE_THRESHOLD ||
                            scaleJump >= SUDDEN_SCALE_JUMP_THRESHOLD ||
                            entryVelocity >= SUDDEN_ENTRY_VELOCITY_THRESHOLD)

                    if (input.reactToAbsenceAndSuddenAppearance &&
                        canInterruptSafely &&
                        (nowMs - lastPresenceEventMs) >= PRESENCE_COOLDOWN_MS
                    ) {
                        lastPresenceEventMs = nowMs
                        val absenceSec = (absenceDurationMs / 1000L).coerceAtLeast(1L)
                        emittedTrigger = if (isSuddenPopIn) {
                            val mood = pickWeightedSuddenMood()
                            lastEventType = "SUDDEN_APPEARANCE"
                            SocialTrigger(
                                eventType = "SUDDEN_APPEARANCE",
                                mood = mood,
                                prompt = "[SOCIAL_EVENT: SUDDEN_APPEARANCE mood=${mood.name} absenceSec=$absenceSec timeOfDay=$tod user=$userLabel] " +
                                    "The user suddenly popped back into frame after ${absenceSec}s away! React spontaneously in 1 short line with a ${mood.name.lowercase().replace('_', ' ')} mood."
                            )
                        } else {
                            lastEventType = "USER_RETURNED"
                            val styleHint = when {
                                absenceDurationMs < 60_000L -> "short casual welcome back"
                                absenceDurationMs >= 900_000L -> "warm happy welcome back after a long break"
                                else -> "friendly welcome back"
                            }
                            SocialTrigger(
                                eventType = "USER_RETURNED",
                                prompt = "[SOCIAL_EVENT: USER_RETURNED absenceSec=$absenceSec timeOfDay=$tod user=$userLabel] " +
                                    "Give a $styleHint in 1 short conversational sentence fitting the $tod time of day."
                            )
                        }
                        logInfo("Emitted ${emittedTrigger.eventType} (absence=${absenceSec}s mood=${emittedTrigger.mood})")
                    }
                } else if (presenceState == PresenceState.BRIEF_ABSENCE || presenceState == PresenceState.RETURN_EVENT) {
                    presenceState = PresenceState.PRESENT
                }

                lastFaceScale = input.faceScale
                lastTargetCenter = input.targetCenter
                lastTrackSampleMs = nowMs

                val presentDurationMs = (nowMs - presentStartedMs).coerceAtLeast(0L)

                // Check empathetic sustained emotion triggers (only if no presence event emitted this tick)
                val emotion = input.sustainedEmotion
                val isAffectiveEmotion = emotion == EmotionKind.ANGRY || emotion == EmotionKind.SAD || emotion == EmotionKind.HAPPY
                if (emittedTrigger == null &&
                    isAffectiveEmotion &&
                    input.empatheticEmotionCheckIns &&
                    input.proactivityMode != SocialProactivityMode.OFF &&
                    canInterruptSafely &&
                    (nowMs - lastGlobalProactiveMs) >= input.proactivityMode.globalCooldownMs
                ) {
                    val lastThisEmotionMs = lastEmotionAddressedMs[emotion] ?: (nowMs - SAME_EMOTION_COOLDOWN_MS - 1L)
                    val emotionChanged = emotion != prevSustainedEmotion
                    if ((emotionChanged || (nowMs - lastThisEmotionMs) >= SAME_EMOTION_COOLDOWN_MS) &&
                        (nowMs - lastThisEmotionMs) >= SAME_EMOTION_COOLDOWN_MS
                    ) {
                        lastEmotionAddressedMs[emotion] = nowMs
                        lastGlobalProactiveMs = nowMs
                        lastConversationActivityMs = nowMs
                        emittedTrigger = buildEmotionTrigger(emotion, userLabel)
                        lastEventType = emittedTrigger.eventType
                        logInfo("Emitted ${emittedTrigger.eventType}")
                    }
                }
                prevSustainedEmotion = emotion

                // Check unprompted friend check-in
                if (emittedTrigger == null &&
                    presenceState == PresenceState.PRESENT &&
                    input.proactivityMode != SocialProactivityMode.OFF &&
                    canInterruptSafely &&
                    !awaitingProactiveReply &&
                    presentDurationMs >= MIN_PRESENT_FOR_CHECKIN_MS &&
                    emotion != EmotionKind.FOCUSED &&
                    emotion != EmotionKind.DROWSY
                ) {
                    val effectiveInterval = input.proactivityMode.baseCheckInIntervalMs * (1L shl ignoredCount)
                    val quietForMs = nowMs - lastConversationActivityMs
                    val globalElapsed = nowMs - lastGlobalProactiveMs
                    if (quietForMs >= effectiveInterval && globalElapsed >= input.proactivityMode.globalCooldownMs) {
                        awaitingProactiveReply = true
                        lastProactiveInitiatedMs = nowMs
                        lastGlobalProactiveMs = nowMs
                        lastConversationActivityMs = nowMs
                        lastEventType = "PROACTIVE_CHECKIN"
                        emittedTrigger = SocialTrigger(
                            eventType = "PROACTIVE_CHECKIN",
                            prompt = "[SOCIAL_EVENT: PROACTIVE_CHECKIN user=$userLabel timeOfDay=$tod quietSec=${quietForMs / 1000L}] " +
                                "Things have been quiet for a while and the user looks idle/relaxed. Offer one short, warm, friend-like remark with an easy out (like checking in or seeing if they are deep in something)."
                        )
                        logInfo("Emitted PROACTIVE_CHECKIN (quiet=${quietForMs / 1000}s backoff=x${1 shl ignoredCount})")
                    }
                }
            } else {
                // No target visible
                if (presenceState == PresenceState.PRESENT || presenceState == PresenceState.RETURN_EVENT) {
                    wasPresentLongEnough = (nowMs - presentStartedMs) >= MIN_PRESENT_FOR_ABSENCE_MS
                    presenceState = PresenceState.BRIEF_ABSENCE
                    absentStartedMs = nowMs
                    settleAwayQuietNext = false
                } else if (presenceState == PresenceState.BRIEF_ABSENCE) {
                    val absentElapsed = nowMs - absentStartedMs
                    if (absentElapsed >= BRIEF_ABSENCE_LIMIT_MS) {
                        if (wasPresentLongEnough &&
                            input.reactToAbsenceAndSuddenAppearance &&
                            canInterruptSafely &&
                            (nowMs - lastPresenceEventMs) >= PRESENCE_COOLDOWN_MS
                        ) {
                            presenceState = PresenceState.ABSENT_CALLED
                            settleAwayQuietNext = true
                            wasPresentLongEnough = false
                            lastPresenceEventMs = nowMs
                            lastEventType = "USER_LEFT_FRAME"
                            emittedTrigger = SocialTrigger(
                                eventType = "USER_LEFT_FRAME",
                                prompt = "[SOCIAL_EVENT: USER_LEFT_FRAME user=$userLabel timeOfDay=$tod] " +
                                    "The user was here and just stepped out of frame for several seconds. Say one brief casual line asking where they went (e.g., \"Hey, where'd you go?\")."
                            )
                            logInfo("Emitted USER_LEFT_FRAME -> settling to AWAY_QUIET")
                        } else {
                            presenceState = PresenceState.AWAY_QUIET
                            wasPresentLongEnough = false
                        }
                    }
                } else if (presenceState == PresenceState.ABSENT_CALLED || settleAwayQuietNext) {
                    presenceState = PresenceState.AWAY_QUIET
                    settleAwayQuietNext = false
                }
            }

            val presentDur = if (presenceState == PresenceState.PRESENT || presenceState == PresenceState.RETURN_EVENT) {
                (nowMs - presentStartedMs).coerceAtLeast(0L)
            } else {
                0L
            }

            val snap = SocialStateSnapshot(
                presenceState = presenceState,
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

    private fun buildEmotionTrigger(emotion: EmotionKind, userLabel: String): SocialTrigger {
        return when (emotion) {
            EmotionKind.ANGRY -> SocialTrigger(
                eventType = "USER_LOOKS_ANGRY",
                prompt = "[SOCIAL_EVENT: USER_LOOKS_ANGRY user=$userLabel] The user looks frustrated or tense. " +
                    "Lower your energy, stay calm and supportive, never lecture, and gently offer a quick breather or chill music."
            )
            EmotionKind.SAD -> SocialTrigger(
                eventType = "USER_LOOKS_SAD",
                prompt = "[SOCIAL_EVENT: USER_LOOKS_SAD user=$userLabel] The user looks down or sad. " +
                    "Validate their feelings first (never say \"don't be sad\" or dismiss it), speak warmly like a close friend, ask gently if everything's okay, and offer to listen or distract them."
            )
            else -> SocialTrigger(
                eventType = "USER_LOOKS_HAPPY",
                prompt = "[SOCIAL_EVENT: USER_LOOKS_HAPPY user=$userLabel] The user looks genuinely happy or cheerful! " +
                    "Match their upbeat energy warmly in 1 to 2 short spoken sentences and celebrate with them."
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

    companion object {
        private const val TAG = "DeskBotSocial"
        const val BRIEF_ABSENCE_LIMIT_MS = 4_500L
        const val MIN_PRESENT_FOR_ABSENCE_MS = 10_000L
        const val MIN_PRESENT_FOR_CHECKIN_MS = 10_000L
        const val GLOBAL_COOLDOWN_MS = 75_000L
        const val PRESENCE_COOLDOWN_MS = 20_000L
        const val SAME_EMOTION_COOLDOWN_MS = 180_000L // 3 minutes
        const val IGNORE_WINDOW_MS = 15_000L
        const val MAX_IGNORE_BACKOFF_EXP = 3

        private const val SUDDEN_ABSENCE_MAX_MS = 45_000L
        private const val SUDDEN_FACE_SCALE_THRESHOLD = 0.16f
        private const val SUDDEN_SCALE_JUMP_THRESHOLD = 0.06f
        private const val SUDDEN_ENTRY_VELOCITY_THRESHOLD = 0.65f
    }
}
