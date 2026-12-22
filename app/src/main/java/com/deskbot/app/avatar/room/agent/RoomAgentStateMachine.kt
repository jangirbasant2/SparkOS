package com.deskbot.app.avatar.room.agent

import android.util.Log
import com.deskbot.app.avatar.room.DeskIdleAction
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.avatar.room.RoomActivityKind
import com.deskbot.app.avatar.room.RoomAgentActivity
import com.deskbot.app.avatar.room.RoomAgentSnapshot
import com.deskbot.app.avatar.room.RoomFacing
import com.deskbot.app.avatar.room.RoomLocationTarget
import com.deskbot.app.avatar.room.RoomSandboxBounds
import com.deskbot.app.avatar.room.RoomTimeOfDay
import com.deskbot.app.avatar.room.RoomWaypoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Frame-driven deterministic pathfinding, activity choreography & autonomous life state machine
 * for Spark's 2.5D Room (Phases 5.6–5.7).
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

    private enum class DoorExcursionStage {
        WALKING_TO_DOOR,
        OPENING_DOOR,
        INSIDE_OR_OUTSIDE_HOLD,
        CLOSING_DOOR_AT_THRESHOLD,
        RETURNING_TO_DESK
    }

    private val lock = Any()
    private val _snapshot = MutableStateFlow(RoomAgentSnapshot())
    val snapshot: StateFlow<RoomAgentSnapshot> = _snapshot.asStateFlow()

    private var sparkX: Float = RoomWaypoint.DESK_SEAT.x
    private var sparkY: Float = RoomWaypoint.DESK_SEAT.y
    private var facing: RoomFacing = RoomFacing.FRONT
    private var targetX: Float = RoomWaypoint.DESK_SEAT.x
    private var targetY: Float = RoomWaypoint.DESK_SEAT.y
    private var targetWaypoint: RoomWaypoint = RoomWaypoint.DESK_SEAT
    private var activity: RoomAgentActivity = RoomAgentActivity.AT_DESK_ACTIVE
    private var deskIdleAction: DeskIdleAction = DeskIdleAction.NONE

    private var lastStepMs: Long = initialNowMs
    private var lastUserAttentionMs: Long = initialNowMs
    private var walkDistanceAccum: Float = 0f
    private var rushSnapToDesk: Boolean = false

    // Phase 5.7 Gemini-driven roaming & desk activity state
    private var currentActivity: RoomActivityKind = RoomActivityKind.IDLE
    private var activityStartedAtMs: Long = 0L
    private var activityEndAtMs: Long = 0L
    private var requestedActivityDurationMs: Long = 10_000L
    private var pendingActivityAtArrival: RoomActivityKind? = null
    private var forcedSleepUntilMs: Long = 0L

    private var customRoamActive: Boolean = false
    private var customRoamHoldUntilMs: Long = 0L
    private var roamArrivalFacing: RoomFacing = RoomFacing.FRONT
    private var doorStage: DoorExcursionStage = DoorExcursionStage.WALKING_TO_DOOR
    private var doorStageStartMs: Long = 0L
    private var isInsideWashroom: Boolean = false
    private var isSteppedOutside: Boolean = false

    // Idle wander state
    private var wanderPhase: WanderPhase = WanderPhase.NONE
    private var wanderDest: RoomWaypoint = RoomWaypoint.OUTSIDE_DOOR
    private var wanderPhaseStartMs: Long = 0L
    private var wanderPauseDurationMs: Long = WANDER_PAUSE_MS
    private var wanderIndex: Int = 0
    private var washroomDoorProgress: Float = 0f
    private var outsideDoorProgress: Float = 0f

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
     * Phase 5.7 tool: Free roaming anywhere inside the 2.5D virtual room sandbox.
     */
    fun moveToLocation(
        location: RoomLocationTarget,
        xNorm: Float? = null,
        yNorm: Float? = null,
        holdDurationSec: Float = 10f,
        nowMs: Long
    ): Pair<Float, Float> {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            forcedSleepUntilMs = 0L
            clearNonNotebookExcursionLocked()
            if (notebookSeq != NotebookSequenceState.CLOSED) {
                notebookSeq = NotebookSequenceState.CLOSED
                carryingNotebook = false
                notebookOpenFraction = 0f
            }

            val (destX, destY, arriveFace, waypointTag) = when (location) {
                RoomLocationTarget.CUSTOM -> {
                    val nx = (xNorm ?: 0.5f).coerceIn(0f, 1f)
                    val ny = (yNorm ?: 0.55f).coerceIn(0f, 1f)
                    val rawX = RoomSandboxBounds.MIN_X + nx * (RoomSandboxBounds.MAX_X - RoomSandboxBounds.MIN_X)
                    val rawY = RoomSandboxBounds.MIN_Y + ny * (RoomSandboxBounds.MAX_Y - RoomSandboxBounds.MIN_Y)
                    val (safeX, safeY) = clampOutOfSolidDesk(rawX, rawY)
                    RoamDest(safeX, safeY, RoomFacing.FRONT, RoomWaypoint.ROOM_CENTER)
                }
                else -> {
                    val wp = location.waypoint ?: RoomWaypoint.DESK_SEAT
                    RoamDest(wp.x, wp.y, wp.arrivalFacing, wp)
                }
            }

            targetX = destX
            targetY = destY
            targetWaypoint = waypointTag
            roamArrivalFacing = arriveFace
            currentActivity = RoomActivityKind.IDLE
            customRoamActive = true
            customRoamHoldUntilMs = nowMs + (holdDurationSec.coerceIn(2f, 45f) * 1000f).toLong()
            activity = RoomAgentActivity.ROAM_TARGET
            safeLog("room_move_to -> ${location.name} (${destX.toInt()}, ${destY.toInt()})")
            publishLocked()
            return destX to destY
        }
    }

    /**
     * Phase 5.7 tool: Perform an animated activity at the desk or around the room.
     */
    fun performActivity(
        kind: RoomActivityKind,
        durationSec: Float? = null,
        nowMs: Long
    ) {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            val durMs = ((durationSec ?: defaultDurationSec(kind)).coerceIn(2f, 60f) * 1000f).toLong()

            if (kind == RoomActivityKind.READ_NOTEBOOK) {
                triggerNotebookRetrieval(nowMs)
                return
            }

            clearNonNotebookExcursionLocked()
            if (notebookSeq != NotebookSequenceState.CLOSED) {
                notebookSeq = NotebookSequenceState.CLOSED
                carryingNotebook = false
                notebookOpenFraction = 0f
            }

            if (kind == RoomActivityKind.SLEEP) {
                currentActivity = RoomActivityKind.SLEEP
                forcedSleepUntilMs = nowMs + durMs
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
                targetWaypoint = RoomWaypoint.DESK_SEAT
                activity = RoomAgentActivity.SLEEPING_AT_DESK
                safeLog("room_perform_activity -> SLEEP (${durMs}ms)")
                publishLocked()
                return
            }

            if (kind == RoomActivityKind.IDLE) {
                currentActivity = RoomActivityKind.IDLE
                forcedSleepUntilMs = 0L
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
                targetWaypoint = RoomWaypoint.DESK_SEAT
                activity = RoomAgentActivity.AT_DESK_ACTIVE
                safeLog("room_perform_activity -> IDLE")
                publishLocked()
                return
            }

            forcedSleepUntilMs = 0L
            currentActivity = kind
            activityStartedAtMs = nowMs
            requestedActivityDurationMs = durMs
            activityEndAtMs = nowMs + durMs + 6_000L // capped upon actual arrival/entry below

            when (kind) {
                RoomActivityKind.VISIT_WASHROOM -> {
                    doorStage = DoorExcursionStage.WALKING_TO_DOOR
                    doorStageStartMs = nowMs
                    targetX = RoomWaypoint.WASHROOM_DOOR.x
                    targetY = RoomWaypoint.WASHROOM_DOOR.y
                    targetWaypoint = RoomWaypoint.WASHROOM_DOOR
                    activity = RoomAgentActivity.ROAM_TARGET
                }
                RoomActivityKind.STEP_OUTSIDE -> {
                    doorStage = DoorExcursionStage.WALKING_TO_DOOR
                    doorStageStartMs = nowMs
                    targetX = RoomWaypoint.OUTSIDE_DOOR.x
                    targetY = RoomWaypoint.OUTSIDE_DOOR.y
                    targetWaypoint = RoomWaypoint.OUTSIDE_DOOR
                    activity = RoomAgentActivity.ROAM_TARGET
                }
                RoomActivityKind.WATER_PLANT -> {
                    targetX = RoomWaypoint.PLANT_SIDE_SEAT.x
                    targetY = RoomWaypoint.PLANT_SIDE_SEAT.y
                    targetWaypoint = RoomWaypoint.PLANT_SIDE_SEAT
                    pendingActivityAtArrival = kind
                    activity = RoomAgentActivity.AT_DESK_ACTIVE
                }
                else -> {
                    targetX = RoomWaypoint.DESK_SEAT.x
                    targetY = RoomWaypoint.DESK_SEAT.y
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    pendingActivityAtArrival = kind
                    activity = RoomAgentActivity.AT_DESK_ACTIVE
                }
            }
            safeLog("room_perform_activity -> ${kind.name} (${durMs}ms)")
            publishLocked()
        }
    }

    /**
     * Immediately interrupts idle wander / sleep (or door excursions if recalled) and brings Spark back
     * to the center desk at fast speed so attention feels instantaneous.
     */
    fun onUserAttentionSignal(nowMs: Long, reason: String = "interaction") {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            lastNotebookActiveMs = nowMs
            forcedSleepUntilMs = 0L
            if (currentActivity == RoomActivityKind.SLEEP) {
                currentActivity = RoomActivityKind.IDLE
            }
            if (activity == RoomAgentActivity.IDLE_WANDER || activity == RoomAgentActivity.SLEEPING_AT_DESK) {
                activity = RoomAgentActivity.AT_DESK_ACTIVE
                if (wanderPhase != WanderPhase.NONE) {
                    wanderPhase = WanderPhase.RETURNING_TO_DESK
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    targetX = RoomWaypoint.DESK_SEAT.x
                    targetY = RoomWaypoint.DESK_SEAT.y
                    rushSnapToDesk = true
                    safeLog("Snap-to-attention ($reason) -> returning rapidly to DESK_SEAT")
                } else {
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    targetX = RoomWaypoint.DESK_SEAT.x
                    targetY = RoomWaypoint.DESK_SEAT.y
                    facing = RoomFacing.FRONT
                }
            } else if (!customRoamActive &&
                currentActivity != RoomActivityKind.VISIT_WASHROOM &&
                currentActivity != RoomActivityKind.STEP_OUTSIDE
            ) {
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
            if (!prevSpeaking && isSpeaking) {
                onUserAttentionSignal(nowMs, reason = "voice_speaking")
            }
            publishLocked()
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

    fun triggerNotebookRetrieval(nowMs: Long) {
        synchronized(lock) {
            lastUserAttentionMs = nowMs
            lastNotebookActiveMs = nowMs
            forcedSleepUntilMs = 0L
            clearNonNotebookExcursionLocked()
            postSpeechQuietStartMs = if (isVoiceSpeaking) 0L else nowMs
            wasVoiceSpeakingDuringNotebook = isVoiceSpeaking

            if (notebookSeq == NotebookSequenceState.NOTEBOOK_OPEN ||
                notebookSeq == NotebookSequenceState.WALKING_TO_STORAGE ||
                notebookSeq == NotebookSequenceState.PICKING_NOTEBOOK ||
                notebookSeq == NotebookSequenceState.RETURNING_TO_DESK ||
                notebookSeq == NotebookSequenceState.OPENING_ON_DESK
            ) {
                return
            }

            wanderPhase = WanderPhase.NONE
            rushSnapToDesk = false
            carryingNotebook = false
            notebookOpenFraction = 0f
            currentActivity = RoomActivityKind.READ_NOTEBOOK
            activity = RoomAgentActivity.AT_DESK_ACTIVE
            notebookSeq = NotebookSequenceState.WALKING_TO_STORAGE
            notebookSeqStartMs = nowMs
            targetWaypoint = RoomWaypoint.STORAGE_SHELF
            targetX = RoomWaypoint.STORAGE_SHELF.x
            targetY = RoomWaypoint.STORAGE_SHELF.y
            safeLog("Notebook retrieval triggered -> WALKING_TO_STORAGE")
            publishLocked()
        }
    }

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
                notebookSeq = NotebookSequenceState.CLOSED
                carryingNotebook = false
                notebookOpenFraction = 0f
                shelfGlow = 0f
                currentActivity = RoomActivityKind.IDLE
                targetWaypoint = RoomWaypoint.DESK_SEAT
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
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

            // Track doorway smooth targets alongside door excursions & idle washroom visits
            var targetWashroomDoor = 0f
            var targetOutsideDoor = 0f

            // Step notebook choreography if active
            when (notebookSeq) {
                NotebookSequenceState.WALKING_TO_STORAGE -> {
                    shelfGlow = (shelfGlow + dtSec * 3.0f).coerceAtMost(1f)
                    val speed = computeWalkSpeedTo(RoomWaypoint.STORAGE_SHELF.x, RoomWaypoint.STORAGE_SHELF.y, WALK_TO_STORAGE_MS)
                    val arrived = moveTowardsAvoidingDeskLocked(RoomWaypoint.STORAGE_SHELF.x, RoomWaypoint.STORAGE_SHELF.y, speed * dtSec)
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
                    if (elapsed >= PICKING_NOTEBOOK_MS / 2L) carryingNotebook = true
                    if (elapsed >= PICKING_NOTEBOOK_MS) {
                        carryingNotebook = true
                        notebookSeq = NotebookSequenceState.RETURNING_TO_DESK
                        notebookSeqStartMs = nowMs
                        targetWaypoint = RoomWaypoint.DESK_SEAT
                        targetX = RoomWaypoint.DESK_SEAT.x
                        targetY = RoomWaypoint.DESK_SEAT.y
                        safeLog("Picked notebook -> RETURNING_TO_DESK")
                    }
                }

                NotebookSequenceState.RETURNING_TO_DESK -> {
                    shelfGlow = (shelfGlow - dtSec * 1.4f).coerceAtLeast(0.35f)
                    val speed = computeWalkSpeedTo(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, RETURN_TO_DESK_MS)
                    val arrived = moveTowardsAvoidingDeskLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, speed * dtSec)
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
                        safeLog("Memory Notebook OPEN on desk (private animation only)")
                    }
                }

                NotebookSequenceState.NOTEBOOK_OPEN -> {
                    notebookOpenFraction = 1f
                    shelfGlow = 0.28f
                    snapToLocked(RoomWaypoint.DESK_SEAT)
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
                    if (isVoiceSpeaking) lastUserAttentionMs = nowMs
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
                                targetX = RoomWaypoint.STORAGE_SHELF.x
                                targetY = RoomWaypoint.STORAGE_SHELF.y
                            }
                        }
                        PutAwayStage.WALKING_TO_SHELF -> {
                            shelfGlow = 0.9f
                            val arrived = moveTowardsAvoidingDeskLocked(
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
                                targetX = RoomWaypoint.DESK_SEAT.x
                                targetY = RoomWaypoint.DESK_SEAT.y
                            }
                        }
                        PutAwayStage.RETURNING_TO_DESK -> {
                            shelfGlow = (shelfGlow - dtSec * 2.5f).coerceAtLeast(0f)
                            val arrived = moveTowardsAvoidingDeskLocked(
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
                                currentActivity = RoomActivityKind.IDLE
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

                    when {
                        // Phase 5.7 explicit VISIT_WASHROOM / STEP_OUTSIDE door excursions
                        currentActivity == RoomActivityKind.VISIT_WASHROOM ||
                            currentActivity == RoomActivityKind.STEP_OUTSIDE -> {
                            val pair = stepDoorExcursionLocked(nowMs, dtSec)
                            targetWashroomDoor = pair.first
                            targetOutsideDoor = pair.second
                            lastUserAttentionMs = nowMs
                        }

                        // Phase 5.7 Gemini-driven free room roam (`room_move_to`)
                        customRoamActive -> {
                            stepCustomRoamLocked(nowMs, dtSec)
                            lastUserAttentionMs = nowMs
                        }

                        // Phase 5.7 Desk activities (`USE_PHONE`, `WORK_LAPTOP`, `EAT_SNACK`, `DRINK_WATER`, `DRINK_COFFEE`, `WATER_PLANT`)
                        currentActivity != RoomActivityKind.IDLE &&
                            currentActivity != RoomActivityKind.SLEEP -> {
                            stepActiveDeskActivityLocked(nowMs, dtSec)
                            lastUserAttentionMs = nowMs
                        }

                        else -> {
                            stepAutonomousRoomBehaviorLocked(nowMs, dtSec)
                        }
                    }
                }
            }

            // Washroom door also opens gently during idle wander pause at WASHROOM_DOOR
            val keepWanderWashroomOpen = notebookSeq == NotebookSequenceState.CLOSED &&
                activity == RoomAgentActivity.IDLE_WANDER &&
                wanderPhase == WanderPhase.AT_DEST_PAUSE &&
                wanderDest == RoomWaypoint.WASHROOM_DOOR
            val finalWashroomTarget = maxOf(targetWashroomDoor, if (keepWanderWashroomOpen) 1f else 0f)

            washroomDoorProgress = approach(washroomDoorProgress, finalWashroomTarget, dtSec * 3.0f)
            outsideDoorProgress = approach(outsideDoorProgress, targetOutsideDoor, dtSec * 3.0f)

            // Lamp dims gracefully when sleeping at desk
            val targetLamp = if (activity == RoomAgentActivity.SLEEPING_AT_DESK && atCoordLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y)) {
                0.35f
            } else {
                1f
            }
            lampBrightness += (targetLamp - lampBrightness) * (dtSec * 4.5f).coerceIn(0f, 1f)

            publishLocked()
        }

        reachedNotebookOpenCallback?.invoke()
        return _snapshot.value
    }

    private fun stepCustomRoamLocked(nowMs: Long, dtSec: Float) {
        val arrived = moveTowardsAvoidingDeskLocked(targetX, targetY, ROAM_SPEED * dtSec)
        if (arrived) {
            facing = roamArrivalFacing
            if (targetWaypoint == RoomWaypoint.STORAGE_SHELF) {
                shelfGlow = 0.45f
            }
            if (nowMs >= customRoamHoldUntilMs) {
                customRoamActive = false
                targetWaypoint = RoomWaypoint.DESK_SEAT
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
                activity = RoomAgentActivity.AT_DESK_ACTIVE
            }
        }
    }

    private fun stepActiveDeskActivityLocked(nowMs: Long, dtSec: Float) {
        val arrived = moveTowardsAvoidingDeskLocked(targetX, targetY, SNAP_BACK_SPEED * dtSec)
        if (arrived) {
            facing = if (currentActivity == RoomActivityKind.WATER_PLANT) RoomFacing.RIGHT else RoomFacing.FRONT
            if (pendingActivityAtArrival != null) {
                pendingActivityAtArrival = null
                activityEndAtMs = nowMs + requestedActivityDurationMs
            }
            if (nowMs >= activityEndAtMs) {
                currentActivity = RoomActivityKind.IDLE
                pendingActivityAtArrival = null
                targetWaypoint = RoomWaypoint.DESK_SEAT
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
                activity = RoomAgentActivity.AT_DESK_ACTIVE
            }
        }
    }

    private fun stepDoorExcursionLocked(nowMs: Long, dtSec: Float): Pair<Float, Float> {
        val isWashroom = currentActivity == RoomActivityKind.VISIT_WASHROOM
        val doorWp = if (isWashroom) RoomWaypoint.WASHROOM_DOOR else RoomWaypoint.OUTSIDE_DOOR
        var washTarget = 0f
        var outTarget = 0f
        val elapsed = nowMs - doorStageStartMs

        when (doorStage) {
            DoorExcursionStage.WALKING_TO_DOOR -> {
                val arrived = moveTowardsAvoidingDeskLocked(doorWp.x, doorWp.y, ROAM_SPEED * dtSec)
                if (arrived) {
                    snapToLocked(doorWp)
                    doorStage = DoorExcursionStage.OPENING_DOOR
                    doorStageStartMs = nowMs
                }
            }
            DoorExcursionStage.OPENING_DOOR -> {
                facing = RoomFacing.BACK
                if (isWashroom) washTarget = 1f else outTarget = 1f
                if (elapsed >= 420L) {
                    doorStage = DoorExcursionStage.INSIDE_OR_OUTSIDE_HOLD
                    doorStageStartMs = nowMs
                    activityEndAtMs = nowMs + requestedActivityDurationMs
                    if (isWashroom) {
                        isInsideWashroom = true
                    } else {
                        isSteppedOutside = true
                        // Step strictly inside exterior doorway threshold bounds (inside 160x90 grid)
                        sparkX = doorWp.x
                        sparkY = 43f
                    }
                }
            }
            DoorExcursionStage.INSIDE_OR_OUTSIDE_HOLD -> {
                // While inside washroom, door closes softly with indicator LED active!
                // While stepped outside, outside door remains ajar while standing at exterior threshold
                if (isWashroom) {
                    washTarget = 0f
                } else {
                    outTarget = 1f
                    facing = RoomFacing.FRONT
                }
                if (nowMs >= activityEndAtMs) {
                    doorStage = DoorExcursionStage.CLOSING_DOOR_AT_THRESHOLD
                    doorStageStartMs = nowMs
                }
            }
            DoorExcursionStage.CLOSING_DOOR_AT_THRESHOLD -> {
                if (isWashroom) washTarget = 1f else outTarget = 0f
                isInsideWashroom = false
                isSteppedOutside = false
                sparkX = doorWp.x
                sparkY = doorWp.y
                facing = RoomFacing.FRONT
                if (elapsed >= 380L) {
                    doorStage = DoorExcursionStage.RETURNING_TO_DESK
                    doorStageStartMs = nowMs
                    targetWaypoint = RoomWaypoint.DESK_SEAT
                    targetX = RoomWaypoint.DESK_SEAT.x
                    targetY = RoomWaypoint.DESK_SEAT.y
                }
            }
            DoorExcursionStage.RETURNING_TO_DESK -> {
                val arrived = moveTowardsAvoidingDeskLocked(
                    RoomWaypoint.DESK_SEAT.x,
                    RoomWaypoint.DESK_SEAT.y,
                    ROAM_SPEED * dtSec
                )
                if (arrived) {
                    snapToLocked(RoomWaypoint.DESK_SEAT)
                    currentActivity = RoomActivityKind.IDLE
                    activity = RoomAgentActivity.AT_DESK_ACTIVE
                }
            }
        }
        return washTarget to outTarget
    }

    private fun stepAutonomousRoomBehaviorLocked(nowMs: Long, dtSec: Float) {
        val idleMs = nowMs - lastUserAttentionMs
        val isLateNight = currentHour24 >= 23 || currentHour24 < 5
        val forcedSleep = forcedSleepUntilMs > nowMs
        if (forcedSleepUntilMs in 1L..nowMs) {
            forcedSleepUntilMs = 0L
            currentActivity = RoomActivityKind.IDLE
        }
        val shouldSleep = forcedSleep || isAwayQuiet || (isLateNight && !isVoiceSpeakingOrConnected && idleMs >= 20_000L)

        if (shouldSleep) {
            if (wanderPhase != WanderPhase.NONE) {
                wanderPhase = WanderPhase.RETURNING_TO_DESK
                targetWaypoint = RoomWaypoint.DESK_SEAT
                targetX = RoomWaypoint.DESK_SEAT.x
                targetY = RoomWaypoint.DESK_SEAT.y
                rushSnapToDesk = true
            }
            if (!atCoordLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y)) {
                val arrived = moveTowardsAvoidingDeskLocked(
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

        if (wanderPhase == WanderPhase.RETURNING_TO_DESK) {
            val spd = if (rushSnapToDesk) SNAP_BACK_SPEED else ROOM_WANDER_SPEED
            val arrived = moveTowardsAvoidingDeskLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, spd * dtSec)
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

        if (activity == RoomAgentActivity.IDLE_WANDER && wanderPhase != WanderPhase.NONE) {
            when (wanderPhase) {
                WanderPhase.WALKING_TO_DEST -> {
                    if (wanderDest == RoomWaypoint.STORAGE_SHELF) shelfGlow = 0.55f
                    val arrived = moveTowardsAvoidingDeskLocked(wanderDest.x, wanderDest.y, ROOM_WANDER_SPEED * dtSec)
                    if (arrived) {
                        snapToLocked(wanderDest)
                        wanderPhase = WanderPhase.AT_DEST_PAUSE
                        wanderPhaseStartMs = nowMs
                        safeLog("Idle wander reached ${wanderDest.name}")
                    }
                }
                WanderPhase.AT_DEST_PAUSE -> {
                    facing = wanderDest.arrivalFacing
                    if (wanderDest == RoomWaypoint.STORAGE_SHELF) shelfGlow = 0.65f
                    if ((nowMs - wanderPhaseStartMs) >= wanderPauseDurationMs) {
                        wanderPhase = WanderPhase.RETURNING_TO_DESK
                        wanderPhaseStartMs = nowMs
                        targetWaypoint = RoomWaypoint.DESK_SEAT
                        targetX = RoomWaypoint.DESK_SEAT.x
                        targetY = RoomWaypoint.DESK_SEAT.y
                        rushSnapToDesk = false
                    }
                }
                else -> Unit
            }
            return
        }

        if (!atCoordLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y)) {
            val arrived = moveTowardsAvoidingDeskLocked(RoomWaypoint.DESK_SEAT.x, RoomWaypoint.DESK_SEAT.y, SNAP_BACK_SPEED * dtSec)
            if (arrived) snapToLocked(RoomWaypoint.DESK_SEAT)
            return
        }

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
            targetX = wanderDest.x
            targetY = wanderDest.y
            activity = RoomAgentActivity.IDLE_WANDER
            deskIdleAction = DeskIdleAction.NONE
            lastUserAttentionMs = nowMs
            safeLog("Starting autonomous IDLE_WANDER -> ${wanderDest.name}")
            return
        }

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

    private fun clearNonNotebookExcursionLocked() {
        customRoamActive = false
        isInsideWashroom = false
        isSteppedOutside = false
        pendingActivityAtArrival = null
        wanderPhase = WanderPhase.NONE
        rushSnapToDesk = false
    }

    private fun defaultDurationSec(kind: RoomActivityKind): Float = when (kind) {
        RoomActivityKind.VISIT_WASHROOM, RoomActivityKind.STEP_OUTSIDE -> 6.0f
        RoomActivityKind.WATER_PLANT -> 5.0f
        else -> 10.0f
    }

    private fun clampOutOfSolidDesk(rawX: Float, rawY: Float): Pair<Float, Float> {
        val x = rawX.coerceIn(RoomSandboxBounds.MIN_X, RoomSandboxBounds.MAX_X)
        val y = rawY.coerceIn(RoomSandboxBounds.MIN_Y, RoomSandboxBounds.MAX_Y)
        // Avoid spawning squarely inside oak desk solid footprint (x in 51..108, y in 61..82)
        return if (x in 51f..108f && y in 61f..82f) {
            if (y < 71f) x to RoomWaypoint.DESK_SEAT.y else x to 83f
        } else {
            x to y
        }
    }

    private fun computeWalkSpeedTo(tx: Float, ty: Float, targetMs: Long): Float {
        val dist = hypot((tx - sparkX).toDouble(), (ty - sparkY).toDouble()).toFloat()
        if (dist <= 0.5f) return BASE_WALK_SPEED
        val desiredSpeed = dist / (targetMs / 1000f)
        return desiredSpeed.coerceIn(14f, 120f)
    }

    /**
     * Moves toward `(tx, ty)` while safely routing around the foreground desk (`x in 48..111, y >= 61`)
     * so Spark never clips diagonally through the table when walking between left/right/back/front.
     */
    private fun moveTowardsAvoidingDeskLocked(tx: Float, ty: Float, maxStep: Float): Boolean {
        val (midX, midY) = if ((sparkY >= 61f && ty < 60f) || (ty >= 61f && sparkY < 60f)) {
            if (sparkX in 47f..112f || tx in 47f..112f) {
                val exitSideX = if (sparkX < 80f) 42f else 117f
                exitSideX to 53f
            } else {
                tx to ty
            }
        } else {
            tx to ty
        }

        val reachedFinal = moveTowardsDirectLocked(midX, midY, maxStep)
        return reachedFinal && abs(midX - tx) < 0.8f && abs(midY - ty) < 0.8f
    }

    private fun moveTowardsDirectLocked(tx: Float, ty: Float, maxStep: Float): Boolean {
        val dx = tx - sparkX
        val dy = ty - sparkY
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist <= 0.6f || maxStep >= dist) {
            sparkX = tx.coerceIn(RoomSandboxBounds.MIN_X, RoomSandboxBounds.MAX_X)
            sparkY = if (isSteppedOutside) ty else ty.coerceIn(RoomSandboxBounds.MIN_Y, RoomSandboxBounds.MAX_Y)
            return true
        }
        val ratio = maxStep / dist
        sparkX = (sparkX + dx * ratio).coerceIn(RoomSandboxBounds.MIN_X, RoomSandboxBounds.MAX_X)
        sparkY = (sparkY + dy * ratio).coerceIn(RoomSandboxBounds.MIN_Y, RoomSandboxBounds.MAX_Y)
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
        targetX = wp.x
        targetY = wp.y
        facing = wp.arrivalFacing
    }

    private fun atCoordLocked(x: Float, y: Float): Boolean {
        return abs(sparkX - x) < 0.8f && abs(sparkY - y) < 0.8f
    }

    private fun publishLocked() {
        val walking = !atCoordLocked(targetX, targetY) && !isInsideWashroom && !isSteppedOutside
        val cycle = if (walking) ((walkDistanceAccum / 3.2f).toInt() % 4) else 0
        val effectiveDeskActivity = if (notebookSeq != NotebookSequenceState.CLOSED) {
            RoomActivityKind.READ_NOTEBOOK
        } else if (activity == RoomAgentActivity.SLEEPING_AT_DESK) {
            RoomActivityKind.SLEEP
        } else {
            currentActivity
        }
        val activeElapsed = if (activityStartedAtMs > 0L) (lastStepMs - activityStartedAtMs).coerceAtLeast(0L) else lastStepMs
        val plantSparkle = effectiveDeskActivity == RoomActivityKind.WATER_PLANT &&
            atCoordLocked(RoomWaypoint.PLANT_SIDE_SEAT.x, RoomWaypoint.PLANT_SIDE_SEAT.y)

        _snapshot.value = RoomAgentSnapshot(
            sparkX = sparkX,
            sparkY = sparkY,
            facing = facing,
            activity = activity,
            deskActivity = effectiveDeskActivity,
            activityPhaseMs = activeElapsed,
            targetX = targetX,
            targetY = targetY,
            targetWaypoint = targetWaypoint,
            isWalking = walking,
            walkCyclePhase = cycle,
            carryingNotebook = carryingNotebook,
            washroomDoorOpenProgress = washroomDoorProgress,
            outsideDoorOpenProgress = outsideDoorProgress,
            isInsideWashroom = isInsideWashroom,
            isSteppedOutside = isSteppedOutside,
            plantSparkleActive = plantSparkle,
            shelfGlowIntensity = shelfGlow,
            lampBrightness = lampBrightness,
            deskIdleAction = deskIdleAction,
            notebookOpenFraction = notebookOpenFraction,
            notebookSequence = notebookSeq,
            timeOfDay = RoomTimeOfDay.fromHour24(currentHour24)
        )
    }

    private fun approach(cur: Float, target: Float, step: Float): Float {
        return when {
            abs(target - cur) <= step -> target
            target > cur -> cur + step
            else -> cur - step
        }.coerceIn(0f, 1f)
    }

    private fun safeLog(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    private data class RoamDest(
        val x: Float,
        val y: Float,
        val facing: RoomFacing,
        val wp: RoomWaypoint
    )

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
        private const val ROAM_SPEED = 34f
        private const val SNAP_BACK_SPEED = 68f
        private const val PUT_AWAY_WALK_SPEED = 40f
    }
}
