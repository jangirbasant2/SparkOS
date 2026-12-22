package com.deskbot.app.avatar.room

/**
 * Crisp 16:9 virtual pixel grid dimensions for "Spark's Room".
 */
const val ROOM_GRID_WIDTH = 160
const val ROOM_GRID_HEIGHT = 90

/**
 * Sandbox interior clamps so Spark always stays safely inside the virtual room bounds.
 */
object RoomSandboxBounds {
    const val MIN_X = 14f
    const val MAX_X = 146f
    const val MIN_Y = 46f
    const val MAX_Y = 83f
}

/**
 * Discrete navigable waypoints across Spark's virtual 2.5D room.
 * All back-area waypoints live behind the foreground center desk (desk tabletop begins at y = 60).
 */
enum class RoomWaypoint(
    val x: Float,
    val y: Float,
    val arrivalFacing: RoomFacing,
    val label: String
) {
    DESK_SEAT(x = 80f, y = 59f, arrivalFacing = RoomFacing.FRONT, label = "Center Desk"),
    PLANT_SIDE_SEAT(x = 91f, y = 59f, arrivalFacing = RoomFacing.RIGHT, label = "Desk Plant Side"),
    ROOM_CENTER(x = 80f, y = 52f, arrivalFacing = RoomFacing.FRONT, label = "Room Center"),
    STORAGE_SHELF(x = 80f, y = 47f, arrivalFacing = RoomFacing.BACK, label = "Memory Storage Shelf"),
    OUTSIDE_DOOR(x = 133f, y = 48f, arrivalFacing = RoomFacing.BACK, label = "Main Outside Door"),
    WINDOW(x = 130f, y = 48f, arrivalFacing = RoomFacing.BACK, label = "Door Window"),
    WASHROOM_DOOR(x = 24f, y = 48f, arrivalFacing = RoomFacing.BACK, label = "Washroom Door")
}

/**
 * Named destinations exposed cleanly to Gemini Live's `room_move_to` tool.
 */
enum class RoomLocationTarget(val waypoint: RoomWaypoint?) {
    DESK(RoomWaypoint.DESK_SEAT),
    STORAGE_SHELF(RoomWaypoint.STORAGE_SHELF),
    WASHROOM(RoomWaypoint.WASHROOM_DOOR),
    OUTSIDE_DOOR(RoomWaypoint.OUTSIDE_DOOR),
    ROOM_CENTER(RoomWaypoint.ROOM_CENTER),
    WINDOW(RoomWaypoint.WINDOW),
    CUSTOM(null);

    companion object {
        fun fromNameOrAlias(raw: String): RoomLocationTarget? {
            val norm = raw.trim().uppercase()
                .replace('-', '_')
                .replace(' ', '_')
            return when {
                norm in setOf("DESK", "DESK_SEAT", "CHAIR", "WORKSTATION", "HOME") -> DESK
                norm in setOf("STORAGE_SHELF", "STORAGE", "SHELF", "SHELVES", "BOOKS", "BOOKSHELF") -> STORAGE_SHELF
                norm in setOf("WASHROOM", "WASHROOM_DOOR", "BATHROOM", "RESTROOM") -> WASHROOM
                norm in setOf("OUTSIDE_DOOR", "MAIN_DOOR", "OUTSIDE", "FRONT_DOOR", "DOOR") -> OUTSIDE_DOOR
                norm in setOf("ROOM_CENTER", "CENTER", "MIDDLE", "FLOOR") -> ROOM_CENTER
                norm in setOf("WINDOW", "VIEW", "PEEK_WINDOW") -> WINDOW
                norm == "CUSTOM" -> CUSTOM
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

/**
 * Expressive pixel-art activities Spark performs on the desk or around the room (Phase 5.7).
 */
enum class RoomActivityKind(val label: String) {
    IDLE("Idle"),
    USE_PHONE("Using Phone"),
    WORK_LAPTOP("Working on Laptop"),
    EAT_SNACK("Eating Snack"),
    DRINK_WATER("Drinking Water"),
    DRINK_COFFEE("Drinking Coffee"),
    WATER_PLANT("Watering Plant"),
    VISIT_WASHROOM("Visiting Washroom"),
    STEP_OUTSIDE("Stepping Outside"),
    READ_NOTEBOOK("Consulting Memory Notebook"),
    SLEEP("Sleeping");

    companion object {
        fun fromNameOrAlias(raw: String): RoomActivityKind? {
            val norm = raw.trim().uppercase()
                .replace('-', '_')
                .replace(' ', '_')
            return when {
                norm in setOf("IDLE", "RELAX", "REST", "STOP", "NONE") -> IDLE
                norm in setOf("USE_PHONE", "PHONE", "TEXTING", "SCROLLING", "ON_PHONE") -> USE_PHONE
                norm in setOf("WORK_LAPTOP", "LAPTOP", "WORKING", "CODING", "STUDYING", "WORK") -> WORK_LAPTOP
                norm in setOf("EAT_SNACK", "EAT", "EATING", "SNACK", "FOOD") -> EAT_SNACK
                norm in setOf("DRINK_WATER", "WATER", "HYDRATE") -> DRINK_WATER
                norm in setOf("DRINK_COFFEE", "COFFEE", "SIP_COFFEE", "TEA") -> DRINK_COFFEE
                norm in setOf("WATER_PLANT", "PLANT", "GARDENING") -> WATER_PLANT
                norm in setOf("VISIT_WASHROOM", "WASHROOM", "BATHROOM", "RESTROOM") -> VISIT_WASHROOM
                norm in setOf("STEP_OUTSIDE", "OUTSIDE", "GO_OUTSIDE", "FRESH_AIR", "STEP_OUT") -> STEP_OUTSIDE
                norm in setOf("READ_NOTEBOOK", "NOTEBOOK", "MEMORY", "READ_MEMORY") -> READ_NOTEBOOK
                norm in setOf("SLEEP", "NAP", "SLEEPING") -> SLEEP
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

enum class RoomFacing {
    FRONT,
    BACK,
    LEFT,
    RIGHT
}

enum class RoomAgentActivity(val label: String) {
    AT_DESK_ACTIVE("At Desk (Active)"),
    AT_DESK_IDLE("At Desk (Idle)"),
    IDLE_WANDER("Roaming Room"),
    ROAM_TARGET("Moving in Room"),
    SLEEPING_AT_DESK("Sleeping at Desk")
}

enum class DeskIdleAction {
    NONE,
    TYPING,
    SIPPING_MUG,
    GLANCING
}

/**
 * Ambient sky/lighting tint visible through the Main Outside Door window and subtle room cast.
 */
enum class RoomTimeOfDay(val label: String) {
    MORNING("Morning"),
    AFTERNOON("Afternoon"),
    EVENING("Evening"),
    LATE_NIGHT("Night");

    companion object {
        fun fromHour24(hour: Int): RoomTimeOfDay = when (hour) {
            in 5..10 -> MORNING
            in 11..16 -> AFTERNOON
            in 17..20 -> EVENING
            else -> LATE_NIGHT
        }
    }
}

/**
 * Ordered choreography stages for retrieving/reading/returning Spark's Memory Notebook.
 */
enum class NotebookSequenceState(val statusLabel: String) {
    CLOSED("Closed"),
    WALKING_TO_STORAGE("Walking to Storage"),
    PICKING_NOTEBOOK("Picking Memory Notebook"),
    RETURNING_TO_DESK("Returning to Desk"),
    OPENING_ON_DESK("Opening Notebook"),
    NOTEBOOK_OPEN("Notebook Open"),
    PUTTING_AWAY("Putting Notebook Away");

    fun isBusyAnimating(): Boolean = when (this) {
        WALKING_TO_STORAGE,
        PICKING_NOTEBOOK,
        RETURNING_TO_DESK,
        OPENING_ON_DESK,
        PUTTING_AWAY -> true
        CLOSED, NOTEBOOK_OPEN -> false
    }

    fun isActiveOrOpen(): Boolean = this != CLOSED
}

enum class NotebookSection(val label: String) {
    ALL("ALL"),
    FACTS("FACTS"),
    HISTORY("HISTORY");

    companion object {
        fun fromNameOrAlias(raw: String?): NotebookSection {
            val norm = raw?.trim()?.uppercase().orEmpty()
            return when {
                norm.contains("FACT") || norm == "CORE" -> FACTS
                norm.contains("HIST") || norm.contains("SUMMARY") || norm.contains("SESSION") -> HISTORY
                else -> ALL
            }
        }
    }
}

data class NotebookSpread(
    val leftHeader: String,
    val leftLines: List<String>,
    val rightHeader: String,
    val rightLines: List<String>
)

/**
 * Live state for the private Memory Notebook. Note: in Phase 5.7+, `isOverlayVisible` is strictly
 * kept `false` inside `SPARK_ROOM` so NO private memory text is ever rendered on the room screen;
 * full memory remains readable strictly inside Settings -> Spark Memory.
 */
data class MemoryNotebookUiState(
    val sequenceState: NotebookSequenceState = NotebookSequenceState.CLOSED,
    val query: String = "",
    val activeSection: NotebookSection = NotebookSection.ALL,
    val currentPage: Int = 0,
    val spreads: List<NotebookSpread> = listOf(
        NotebookSpread(
            leftHeader = "CORE FACTS",
            leftLines = listOf("No facts stored yet."),
            rightHeader = "HISTORY",
            rightLines = listOf("No history compressed yet.")
        )
    ),
    val isFreshStartBlank: Boolean = false,
    val subtitle: String = ""
) {
    val totalPages: Int get() = spreads.size.coerceAtLeast(1)
    val safePageIndex: Int get() = currentPage.coerceIn(0, totalPages - 1)
    val currentSpread: NotebookSpread get() = spreads[safePageIndex]
    val isOverlayVisible: Boolean get() = false
}

/**
 * 60 FPS visual state snapshot of Spark's virtual 2.5D room and character agent.
 */
data class RoomAgentSnapshot(
    val sparkX: Float = RoomWaypoint.DESK_SEAT.x,
    val sparkY: Float = RoomWaypoint.DESK_SEAT.y,
    val facing: RoomFacing = RoomFacing.FRONT,
    val activity: RoomAgentActivity = RoomAgentActivity.AT_DESK_ACTIVE,
    val deskActivity: RoomActivityKind = RoomActivityKind.IDLE,
    val activityPhaseMs: Long = 0L,
    val targetX: Float = RoomWaypoint.DESK_SEAT.x,
    val targetY: Float = RoomWaypoint.DESK_SEAT.y,
    val targetWaypoint: RoomWaypoint = RoomWaypoint.DESK_SEAT,
    val isWalking: Boolean = false,
    val walkCyclePhase: Int = 0,
    val carryingNotebook: Boolean = false,
    val washroomDoorOpenProgress: Float = 0f,
    val outsideDoorOpenProgress: Float = 0f,
    val isInsideWashroom: Boolean = false,
    val isSteppedOutside: Boolean = false,
    val plantSparkleActive: Boolean = false,
    val shelfGlowIntensity: Float = 0f,
    val lampBrightness: Float = 1f,
    val deskIdleAction: DeskIdleAction = DeskIdleAction.NONE,
    val notebookOpenFraction: Float = 0f,
    val notebookSequence: NotebookSequenceState = NotebookSequenceState.CLOSED,
    val timeOfDay: RoomTimeOfDay = RoomTimeOfDay.AFTERNOON
)
