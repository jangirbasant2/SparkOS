package com.deskbot.app.avatar.room.agent

import android.util.Log
import com.deskbot.app.avatar.room.DeskIdleAction
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.avatar.room.RoomAgentActivity
import com.deskbot.app.avatar.room.RoomAgentSnapshot
import com.deskbot.app.avatar.room.RoomFacing
import com.deskbot.app.avatar.room.RoomTimeOfDay
import com.deskbot.app.avatar.room.RoomWaypoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Frame-driven deterministic pathfinding & autonomous life state machine for Spark's 2.5D Room.
 *
 * Manages:
 * - Smooth waypoint walking (`DESK_SEAT`, `ROOM_CENTER`, `STORAGE_SHELF`, `OUTSIDE_DOOR`, `WASHROOM_DOOR`)
 * - Autonomous `IDLE_WANDER` excursions (35s+ quiet idle) and `SLEEPING_AT_DESK` (`AWAY_QUIET` or late night)
 * - Instant snap-to-attention when user speaks, taps, returns to camera frame, or triggers memory recall
 * - 6-stage Memory Notebook retrieval & return choreography (`WALKING_TO_STORAGE` -> `PICKING_NOTEBOOK`
 *   -> `RETURNING_TO_DESK` -> `OPENING_ON_DESK` -> `NOTEBOOK_OPEN` -> `PUTTING_AWAY`)
 */
class RoomAgentStateMachine(
    initialNowMs: Long = 0L
) {
    private enum class WanderPhase {
        NONE,
        WALKING_TO_DEST,
        AT_DEST_PAUSE,
        RETURNING_TO_DESK
    }

    private enum class PutAwayStage {
        CLOSING_BOOK,
        WALKING_TO_SHELF,
        STORING_BOOK,
        RETURNING_TO_DESK
    }

    private val lock = Any()
    private val _snapshot = MutableStateFlow(RoomAgentSnapshot())
    val snapshot: StateFlow<RoomAgentSnapshot> = _snapshot.asStateFlow()

    private var sparkX: Float = RoomWaypoint.DESK_SEAT.x
    private var sparkY: Float = RoomWaypoint.DESK_SEAT.y
    private var facing: RoomFacing = RoomFacing.FRONT
    private var targetWaypoint: RoomWaypoint = RoomWaypoint.DESK_SEAT
    private var activity: RoomAgentActivity = RoomAgentActivity.AT_DESK_ACTIVE
    private var deskIdleAction: DeskIdleAction = DeskIdleAction.NONE

    private var lastStepMs: Long = initialNowMs
    private var lastUserAttentionMs: Long = initialNowMs
    private var walkDistanceAccum: Float = 0f
    private var rushSnapToDesk: Boolean = false

    // Idle wander state
    private var wanderPhase: WanderPhase = WanderPhase.NONE
    private var wanderDest: RoomWaypoint = RoomWaypoint.OUTSIDE_DOOR
    private var wanderPhaseStartMs: Long = 0L
    private var wanderPauseDurationMs: Long = WANDER_PAUSE_MS
    private var wanderIndex: Int = 0
    private var washroomDoorProgress: Float = 0f

    // Sleeping / away signals
    private var isAwayQuiet: Boolean = false
    private var currentHour24: Int = 14
    private var isVoiceSpeakingOrConnected: Boolean = false
    private var isVoiceSpeaking: Boolean = false

    // Notebook sequence state
    private var notebookSeq: NotebookSequenceState = NotebookSequenceState.CLOSED
    private var notebookSeqStartMs: Long = 0L
    private var putAwayStage: PutAwayStage = PutAwayStage.CLOSING_BOOK
    private var putAwayStageStartMs: Long = 0L
    private var notebookOpenFraction: Float = 0f
    private var carryingNotebook: Boolean = false
    private var shelfGlow: Float = 0f
    private var lampBrightness: Float = 1f
    private var lastNotebookActiveMs: Long = 0L
    private var wasVoiceSpeakingDuringNotebook: Boolean = false
    private var postSpeechQuietStartMs: Long = 0L
    private var onNotebookAutoOpenedCallback: (() -> Unit)? = null

    fun setOnNotebookReachedDeskListener(listener: (() -> Unit)?) {
        synchronized(lock) {
            onNotebookAutoOpenedCallback = listener
        }
    }

    /**
     * Immediately interrupts idle wander / sleep (or active put-away return) and brings Spark back
     * to the center desk at fast speed so attention feels instantaneous.
     */
    fun onUserAttentionSignal(nowMs: Long, reason: String = "interaction") {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            lastNotebookActiveMs = nowMs
            if (notebookSeq == NotebookSequenceState.PUTTING_AWAY) {
                // Keep put-away clean only if still holding/closing book? Prompt says snap-to-attention interrupts idle wander;
                // let's leave active retrieval untouched, interrupt wander & sleep immediately!
            }
            if (activity == RoomAgentActivity.IDLE_WANDER || activity == RoomAgentActivity.SLEEPING_AT_DESK) {
                activity = RoomAgentActivity.AT_DESK_ACTIVE
                if (wanderPhase != WanderPhase.NONE) {
                    wanderPhase = WanderPhase.RETURNING_TO_DESK
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    rushSnapToDesk = true
                    safeLog("Snap-to-attention ($reason) -> returning rapidly to DESK_SEAT")
                } else {
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    facing = RoomFacing.FRONT
                }
            } else {
                activity = RoomAgentActivity.AT_DESK_ACTIVE
            }
            publishLocked()
        }
    }

    fun updateEnvironment(
        isVoiceConnected: Boolean,
        isSpeaking: Boolean,
        isAwayQuiet: Boolean,
        hourOfDay24: Int,
        nowMs: Long
    ) {
        synchronized(lock) {
            val prevSpeaking = this.isVoiceSpeaking
            this.isVoiceVoiceActiveUpdateLocked(isVoiceConnected, isSpeaking, isAwayQuiet, hourOfDay24, nowMs)
            if (!prevSpeaking && isSpeaking) {
                onUserAttentionSignal(nowMs, reason = "voice_speaking")
            }
            publishLocked()
        }
    }

    private fun isVoiceVoiceActiveUpdateLocked(
        isVoiceConnected: Boolean,
        isSpeaking: Boolean,
        isAwayQuiet: Boolean,
        hourOfDay24: Int,
        nowMs: Long
    ) {
        this.isVoiceSpeakingOrConnected = isVoiceConnected
        this.isVoiceSpeaking = isSpeaking
        this.isAwayQuiet = isAwayQuiet
        this.currentHour24 = hourOfDay24
        if (notebookSeq == NotebookSequenceState.NOTEBOOK_OPEN) {
            if (isSpeaking) {
                wasVoiceSpeakingDuringNotebook = true
                postSpeechQuietStartMs = 0L
            } else if (wasVoiceSpeakingDuringNotebook && postSpeechQuietStartMs == 0L) {
                postSpeechQuietStartMs = nowMs
            } else if (postSpeechQuietStartMs == 0L) {
                postSpeechQuietStartMs = lastNotebookActiveMs.takeIf { it > 0L } ?: nowMs
            }
        }
    }

    fun touchNotebookInteraction(nowMs: Long) {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            lastNotebookActiveMs = nowMs
            if (postSpeechQuietStartMs > 0L) {
                postSpeechQuietStartMs = nowMs
            }
        }
    }

    /**
     * Kicks off the 6-stage Memory Storage Shelf -> Desk Notebook animation sequence.
     */
    fun triggerNotebookRetrieval(nowMs: Long) {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            lastNotebookActiveMs = nowMs
            postSpeechQuietStartMs = if (isVoiceSpeaking) 0L else nowMs
            wasVoiceSpeakingDuringNotebook = isVoiceSpeaking

            if (notebookSeq == NotebookSequenceState.NOTEBOOK_OPEN ||
                notebookSeq == NotebookSequenceState.WALKING_TO_STORAGE ||
                notebookSeq == NotebookSequenceState.PICKING_NOTEBOOK ||
                notebookSeq == NotebookSequenceState.RETURNING_TO_DESK ||
                notebookSeq == NotebookSequenceState.OPENING_ON_DESK
            ) {
                // Already open or retrieving; keep smooth & reset timeout
                return
            }

            wanderPhase = WanderPhase.NONE
            rushSnapToDesk = false
            carryingNotebook = false
            notebookOpenFraction = 0f
            activity = RoomAgentActivity.AT_DESK_ACTIVE
            notebookSeq = NotebookSequenceState.WALKING_TO_STORAGE
            notebookSeqStartMs = nowMs
            targetWaypoint = RoomWaypoint.STORAGE_SHELF
            safeLog("Notebook retrieval triggered -> WALKING_TO_STORAGE")
            publishLocked()
        }
    }

    /**
     * Starts putting the open notebook back on the Storage Shelf and returning to Desk Seat.
     */
    fun triggerPutNotebookAway(nowMs: Long) {
        synchronized(lock) {
            if (notebookSeq == NotebookSequenceState.CLOSED ||
                notebookSeq == NotebookSequenceState.PUTTING_AWAY
            ) {
                return
            }
            if (notebookSeq != NotebookSequenceState.NOTEBOOK_OPEN &&
                notebookSeq != NotebookSequenceState.OPENING_ON_DESK &&
                notebookSeq != NotebookSequenceState.RETURNING_TO_DESK
            ) {
                // Cancel early retrieval cleanly back to desk
                notebookSeq = NotebookSequenceState.CLOSED
                carryingNotebook = false
                notebookOpenFraction = 0f
                shelfGlow = 0f
                targetWaypoint = RoomWaypoint.DESK_SEAT
                publishLocked()
                return
            }

            notebookSeq = NotebookSequenceState.PUTTING_AWAY
            notebookSeqStartMs = nowMs
            putAwayStage = PutAwayStage.CLOSING_BOOK
            putAwayStageStartMs = nowMs
            carryingNotebook = false
            safeLog("Putting Memory Notebook away -> STORAGE_SHELF")
            publishLocked()
        }
    }

    /**
     * Advances animations, walking, wander/sleep state transitions, and notebook sequence timers.
     * Safe to invoke at 60 FPS from Canvas frame loop OR directly with synthetic timestamps in unit tests.
     */
    fun step(nowMs: Long): RoomAgentSnapshot {
        var reachedNotebookOpenCallback: (() -> Unit)? = null

        synchronized(lock) {
            if (lastStepMs == 0L) {
                lastStepMs = nowMs
                lastUserAttentionMs = nowMs
                publishLocked()
                return _snapshot.value
            }
            val dtMs = (nowMs - lastStepMs).coerceIn(0L, 120L)
            lastStepMs = nowMs
            val dtSec = dtMs / 1000f

            // Step notebook choreography if not CLOSED
            when (notebookSeq) {
                NotebookSequenceState.WALKING_TO_STORAGE -> {
                    shelfGlow = (shelfGlow + dtSec * 3.0f).coerceAtMost(1f)
                    val speed = computeWalkSpeedTo(RoomWaypoint.STORAGE_SHELF, WALK_TO_STORAGE_MS)
                    val arrived = moveTowardsLocked(RoomWaypoint.STORAGE_SHELF.x, RoomWaypoint.STORAGE_SHELF.y, speed * dtSec)
                    if (arrived || (nowMs - notebookSeqStartMs) >= WALK_TO_STORAGE_MS + 350L) {
                        snapToLocked(RoomWaypoint.STORAGE_SHELF)
                        notebookSeq = NotebookSequenceState.PICKING_NOTEBOOK
                        notebookSeqStartMs = nowMs
                        safeLog("Arrived at storage -> PICKING_NOTEBOOK")
                    }
                }

                NotebookSequenceState.PICKING_NOTEBOOK -> {
                    shelfGlow = 1f
                    facing = RoomFacing.BACK
                    val elapsed = nowMs - notebookSeqStartMs
                    if (elapsed >= PICKING_NOTEBOOK_MS / 2L) {
                        carryingNotebook = true
                    }
                    if (elapsed >= PICKING_NOTEBOOK_MS) {
                        carryingNotebook = true
                        notebookSeq = NotebookSequenceState.RETURNING_TO_DESK
                        notebookSeqStartMs = nowMs
                        targetWaypoint = RoomWaypoint.DESK_SEAT
                        safeLog("Picked notebook -> RETURNING_TO_DESK")
                    }
                }

                NotebookSequenceState.RETURNING_TO_DESK -> {
                    shelfGlow = (shelfGlow - dtSec * 1.4f).coerceAtLeast(0.35f)
                    val speed = computeWalkSpeedTo(RoomWaypoint.DESK_SEAT, RETURN_TO_DESK_MS)
                    val arrived = moveTowardsLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, speed * dtSec)
                    if (arrived || (nowMs - notebookSeqStartMs) >= RETURN_TO_DESK_MS + 350L) {
                        snapToLocked(RoomWaypoint.DESK_SEAT)
                        carryingNotebook = false
                        notebookSeq = NotebookSequenceState.OPENING_ON_DESK
                        notebookSeqStartMs = nowMs
                        notebookOpenFraction = 0.05f
                        safeLog("Back at desk -> OPENING_ON_DESK")
                    }
                }

                NotebookSequenceState.OPENING_ON_DESK -> {
                    shelfGlow = (shelfGlow - dtSec * 1.5f).coerceAtLeast(0.25f)
                    val elapsed = nowMs - notebookSeqStartMs
                    notebookOpenFraction = (elapsed.toFloat() / OPENING_ON_DESK_MS.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= OPENING_ON_DESK_MS) {
                        notebookOpenFraction = 1f
                        notebookSeq = NotebookSequenceState.NOTEBOOK_OPEN
                        notebookSeqStartMs = nowMs
                        lastNotebookActiveMs = nowMs
                        postSpeechQuietStartMs = if (isVoiceSpeaking) 0L else nowMs
                        reachedNotebookOpenCallback = onNotebookAutoOpenedCallback
                        safeLog("Memory Notebook OPEN on desk")
                    }
                }

                NotebookSequenceState.NOTEBOOK_OPEN -> {
                    notebookOpenFraction = 1f
                    shelfGlow = 0.28f
                    snapToLocked(RoomWaypoint.DESK_SEAT)
                    // Auto-close ~25s after finishing speaking (or 25s of inactivity when voice offline)
                    val quietStart = if (isVoiceSpeaking) {
                        postSpeechQuietStartMs = 0L
                        0L
                    } else {
                        if (postSpeechQuietStartMs == 0L) postSpeechQuietStartMs = lastNotebookActiveMs
                        postSpeechQuietStartMs
                    }
                    if (!isVoiceSpeaking && quietStart > 0L && (nowMs - quietStart) >= NOTEBOOK_AUTO_CLOSE_IDLE_MS) {
                        notebookSeq = NotebookSequenceState.PUTTING_AWAY
                        notebookSeqStartMs = nowMs
                        putAwayStage = PutAwayStage.CLOSING_BOOK
                        putAwayStageStartMs = nowMs
                        safeLog("Notebook idle 25s after speech -> auto PUTTING_AWAY")
                    }
                    if (isVoiceSpeaking) {
                        lastUserAttentionMs = nowMs
                    }
                }

                NotebookSequenceState.PUTTING_AWAY -> {
                    val stageElapsed = nowMs - putAwayStageStartMs
                    when (putAwayStage) {
                        PutAwayStage.CLOSING_BOOK -> {
                            notebookOpenFraction = (1f - stageElapsed.toFloat() / 250f).coerceIn(0f, 1f)
                            shelfGlow = 0.65f
                            if (stageElapsed >= 250L) {
                                notebookOpenFraction = 0f
                                carryingNotebook = true
                                putAwayStage = PutAwayStage.WALKING_TO_SHELF
                                putAwayStageStartMs = nowMs
                                targetWaypoint = RoomWaypoint.STORAGE_SHELF
                            }
                        }
                        PutAwayStage.WALKING_TO_SHELF -> {
                            shelfGlow = 0.9f
                            val arrived = moveTowardsLocked(
                                RoomWaypoint.STORAGE_SHELF.x,
                                RoomWaypoint.STORAGE_SHELF.y,
                                PUT_AWAY_WALK_SPEED * dtSec
                            )
                            if (arrived || stageElapsed >= 450L) {
                                snapToLocked(RoomWaypoint.STORAGE_SHELF)
                                putAwayStage = PutAwayStage.STORING_BOOK
                                putAwayStageStartMs = nowMs
                            }
                        }
                        PutAwayStage.STORING_BOOK -> {
                            facing = RoomFacing.BACK
                            carryingNotebook = false
                            shelfGlow = 1f
                            if (stageElapsed >= 250L) {
                                putAwayStage = PutAwayStage.RETURNING_TO_DESK
                                putAwayStageStartMs = nowMs
                                targetWaypoint = RoomWaypoint.DESK_SEAT
                            }
                        }
                        PutAwayStage.RETURNING_TO_DESK -> {
                            shelfGlow = (shelfGlow - dtSec * 2.5f).coerceAtLeast(0f)
                            val arrived = moveTowardsLocked(
                                RoomWaypoint.DESK_SEAT.x,
                                RoomWaypoint.DESK_SEAT.y,
                                PUT_AWAY_WALK_SPEED * dtSec
                            )
                            if (arrived || stageElapsed >= 450L) {
                                snapToLocked(RoomWaypoint.DESK_SEAT)
                                carryingNotebook = false
                                notebookOpenFraction = 0f
                                shelfGlow = 0f
                                notebookSeq = NotebookSequenceState.CLOSED
                                activity = RoomAgentActivity.AT_DESK_ACTIVE
                                lastUserAttentionMs = nowMs
                                safeLog("Memory Notebook returned cleanly -> CLOSED")
                            }
                        }
                    }
                }

                NotebookSequenceState.CLOSED -> {
                    shelfGlow = (shelfGlow - dtSec * 2.5f).coerceAtLeast(0f)
                    notebookOpenFraction = 0f
                    carryingNotebook = false
                    stepAutonomousRoomBehaviorLocked(nowMs, dtSec)
                }
            }

            // Smooth washroom door close whenever Spark isn't actively paused at WASHROOM_DOOR
            val keepDoorOpen = activity == RoomAgentActivity.IDLE_WANDER &&
                wanderPhase == WanderPhase.AT_DEST_PAUSE &&
                wanderDest == RoomWaypoint.WASHROOM_DOOR
            washroomDoorProgress = if (keepDoorOpen) {
                (washroomDoorProgress + dtSec * 2.5f).coerceAtMost(1f)
            } else {
                (washroomDoorProgress - dtSec * 3.0f).coerceAtLeast(0f)
            }

            // Lamp dims gracefully when sleeping at desk
            val targetLamp = if (activity == RoomAgentActivity.SLEEPING_AT_DESK && atDeskLocked()) 0.35f else 1f
            lampBrightness = lampBrightness + (targetLamp - lampBrightness) * (dtSec * 4.5f).coerceIn(0f, 1f)

            publishLocked()
        }

        reachedNotebookOpenCallback?.invoke()
        return _snapshot.value
    }

    private fun stepAutonomousRoomBehaviorLocked(nowMs: Long, dtSec: Float) {
        val idleMs = nowMs - lastUserAttentionMs
        val isLateNight = currentHour24 >= 23 || currentHour24 < 5
        val shouldSleep = isAwayQuiet || (isLateNight && !isVoiceSpeakingOrConnected && idleMs >= 20_000L)

        if (shouldSleep) {
            if (wanderPhase != WanderPhase.NONE) {
                wanderPhase = WanderPhase.RETURNING_TO_DESK
                targetWaypoint = RoomWaypoint.DESK_SEAT
                rushSnapToDesk = true
            }
            if (!atDeskLocked()) {
                val arrived = moveTowardsLocked(
                    RoomWaypoint.DESK_SEAT.x,
                    RoomWaypoint.DESK_SEAT.y,
                    SNAP_BACK_SPEED * dtSec
                )
                if (arrived) {
                    snapToLocked(RoomWaypoint.DESK_SEAT)
                    wanderPhase = WanderPhase.NONE
                    rushSnapToDesk = false
                }
            } else {
                snapToLocked(RoomWaypoint.DESK_SEAT)
                wanderPhase = WanderPhase.NONE
                rushSnapToDesk = false
            }
            activity = RoomAgentActivity.SLEEPING_AT_DESK
            deskIdleAction = DeskIdleAction.NONE
            return
        }

        // Returning rapidly after an interruption / snap-to-attention
        if (wanderPhase == WanderPhase.RETURNING_TO_DESK) {
            val spd = if (rushSnapToDesk) SNAP_BACK_SPEED else ROOM_WANDER_SPEED
            val arrived = moveTowardsLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, spd * dtSec)
            if (arrived) {
                snapToLocked(RoomWaypoint.DESK_SEAT)
                wanderPhase = WanderPhase.NONE
                rushSnapToDesk = false
                activity = if (isVoiceSpeakingOrConnected || idleMs < 8_000L) {
                    RoomAgentActivity.AT_DESK_ACTIVE
                } else {
                    RoomAgentActivity.AT_DESK_IDLE
                }
                lastUserAttentionMs = if (activity == RoomAgentActivity.AT_DESK_ACTIVE) nowMs else lastUserAttentionMs
            }
            return
        }

        // Active wander excursion cycle when quiet & idle >= 35s
        if (activity == RoomAgentActivity.IDLE_WANDER && wanderPhase != WanderPhase.NONE) {
            when (wanderPhase) {
                WanderPhase.WALKING_TO_DEST -> {
                    if (wanderDest == RoomWaypoint.STORAGE_SHELF) {
                        shelfGlow = 0.55f
                    }
                    val arrived = moveTowardsLocked(wanderDest.x, wanderDest.y, ROOM_WANDER_SPEED * dtSec)
                    if (arrived) {
                        snapToLocked(wanderDest)
                        wanderPhase = WanderPhase.AT_DEST_PAUSE
                        wanderPhaseStartMs = nowMs
                        safeLog("Idle wander reached ${wanderDest.name}")
                    }
                }
                WanderPhase.AT_DEST_PAUSE -> {
                    facing = wanderDest.arrivalFacing
                    if (wanderDest == RoomWaypoint.STORAGE_SHELF) {
                        shelfGlow = 0.65f
                    }
                    if ((nowMs - wanderPhaseStartMs) >= wanderPauseDurationMs) {
                        wanderPhase = WanderPhase.RETURNING_TO_DESK
                        wanderPhaseStartMs = nowMs
                        targetWaypoint = RoomWaypoint.DESK_SEAT
                        rushSnapToDesk = false
                    }
                }
                else -> Unit
            }
            return
        }

        // Return to desk if somehow displaced
        if (!atDeskLocked()) {
            val arrived = moveTowardsLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, SNAP_BACK_SPEED * dtSec)
            if (arrived) snapToLocked(RoomWaypoint.DESK_SEAT)
            return
        }

        // Seated at desk: trigger periodic IDLE_WANDER after 35s quiet & not speaking
        if (!isVoiceSpeaking && idleMs >= IDLE_WANDER_TRIGGER_MS) {
            val cycle = listOf(
                RoomWaypoint.OUTSIDE_DOOR,
                RoomWaypoint.STORAGE_SHELF,
                RoomWaypoint.WASHROOM_DOOR
            )
            wanderDest = cycle[wanderIndex % cycle.size]
            wanderIndex++
            wanderPauseDurationMs = when (wanderDest) {
                RoomWaypoint.WASHROOM_DOOR -> 4_000L
                RoomWaypoint.STORAGE_SHELF -> 3_500L
                else -> WANDER_PAUSE_MS
            }
            wanderPhase = WanderPhase.WALKING_TO_DEST
            wanderPhaseStartMs = nowMs
            targetWaypoint = wanderDest
            activity = RoomAgentActivity.IDLE_WANDER
            deskIdleAction = DeskIdleAction.NONE
            lastUserAttentionMs = nowMs // reset so next wander waits another 35s after returning
            safeLog("Starting autonomous IDLE_WANDER -> ${wanderDest.name}")
            return
        }

        // Seated desk life
        snapToLocked(RoomWaypoint.DESK_SEAT)
        activity = if (isVoiceSpeakingOrConnected || idleMs < 8_000L) {
            RoomAgentActivity.AT_DESK_ACTIVE
        } else {
            RoomAgentActivity.AT_DESK_IDLE
        }

        deskIdleAction = if (isVoiceSpeaking) {
            DeskIdleAction.NONE
        } else {
            when (((nowMs / 3_500L) % 6L).toInt()) {
                1 -> DeskIdleAction.TYPING
                3 -> DeskIdleAction.GLANCING
                5 -> DeskIdleAction.SIPPING_MUG
                else -> DeskIdleAction.NONE
            }
        }
    }

    private fun computeWalkSpeedTo(dest: RoomWaypoint, targetMs: Long): Float {
        val dist = hypot((dest.x - sparkX).toDouble(), (dest.y - sparkY).toDouble()).toFloat()
        if (dist <= 0.5f) return BASE_WALK_SPEED
        val desiredSpeed = dist / (targetMs / 1000f)
        return desiredSpeed.coerceIn(14f, 120f)
    }

    private fun moveTowardsLocked(tx: Float, ty: Float, maxStep: Float): Boolean {
        val dx = tx - sparkX
        val dy = ty - sparkY
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist <= 0.6f || maxStep >= dist) {
            sparkX = tx
            sparkY = ty
            return true
        }
        val ratio = maxStep / dist
        sparkX += dx * ratio
        sparkY += dy * ratio
        walkDistanceAccum += maxStep

        facing = when {
            abs(dx) >= abs(dy) * 0.9f -> if (dx < 0f) RoomFacing.LEFT else RoomFacing.RIGHT
            dy < 0f -> RoomFacing.BACK
            else -> RoomFacing.FRONT
        }
        return false
    }

    private fun snapToLocked(wp: RoomWaypoint) {
        sparkX = wp.x
        sparkY = wp.y
        targetWaypoint = wp
        facing = wp.arrivalFacing
    }

    private fun atDeskLocked(): Boolean {
        return abs(sparkX - RoomWaypoint.DESK_SEAT.x) < 0.8f &&
            abs(sparkY - RoomWaypoint.DESK_SEAT.y) < 0.8f
    }

    private fun publishLocked() {
        val walking = !atDistanceZeroLocked()
        val cycle = if (walking) ((walkDistanceAccum / 3.2f).toInt() % 4) else 0
        _snapshot.value = RoomAgentSnapshot(
            sparkX = sparkX,
            sparkY = sparkY,
            facing = facing,
            activity = activity,
            targetWaypoint = targetWaypoint,
            isWalking = walking,
            walkCyclePhase = cycle,
            carryingNotebook = carryingNotebook,
            washroomDoorOpenProgress = washroomDoorProgress,
            shelfGlowIntensity = shelfGlow,
            lampBrightness = lampBrightness,
            deskIdleAction = deskIdleAction,
            notebookOpenFraction = notebookOpenFraction,
            notebookSequence = notebookSeq,
            timeOfDay = RoomTimeOfDay.fromHour24(currentHour24)
        )
    }

    private fun atDistanceZeroLocked(): Boolean {
        return abs(sparkX - targetWaypoint.x) < 0.7f && abs(sparkY - targetWaypoint.y) < 0.7f
    }

    private fun safeLog(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    companion object {
        private const val TAG = "SparkRoom"
        const val IDLE_WANDER_TRIGGER_MS = 35_000L
        const val WALK_TO_STORAGE_MS = 900L
        const val PICKING_NOTEBOOK_MS = 600L
        const val RETURN_TO_DESK_MS = 900L
        const val OPENING_ON_DESK_MS = 400L
        const val NOTEBOOK_AUTO_CLOSE_IDLE_MS = 25_000L
        private const val WANDER_PAUSE_MS = 3_800L
        private const val BASE_WALK_SPEED = 36f
        private const val ROOM_WANDER_SPEED = 24f
        private const val SNAP_BACK_SPEED = 68f
        private const val PUT_AWAY_WALK_SPEED = 40f
    }
}
