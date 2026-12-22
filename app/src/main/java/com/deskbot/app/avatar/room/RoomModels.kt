package com.deskbot.app.avatar.room

/**
 * Crisp 16:9 virtual pixel grid dimensions for "Spark's Room".
 */
const val ROOM_GRID_WIDTH = 160
const val ROOM_GRID_HEIGHT = 90

/**
 * Discrete navigable waypoints across Spark's virtual 2.5D room.
 * Coordinate origin is top-left of the 160x90 grid; y increases downward.
 * All back-area waypoints live behind the foreground center desk (desk tabletop begins at y = 58).
 */
enum class RoomWaypoint(
    val x: Float,
    val y: Float,
    val arrivalFacing: RoomFacing,
    val label: String
) {
    DESK_SEAT(x = 80f, y = 59f, arrivalFacing = RoomFacing.FRONT, label = "Center Desk"),
    ROOM_CENTER(x = 80f, y = 52f, arrivalFacing = RoomFacing.FRONT, label = "Room Center"),
    STORAGE_SHELF(x = 80f, y = 47f, arrivalFacing = RoomFacing.BACK, label = "Memory Storage Shelf"),
    OUTSIDE_DOOR(x = 133f, y = 48f, arrivalFacing = RoomFacing.BACK, label = "Main Outside Door"),
    WASHROOM_DOOR(x = 24f, y = 48f, arrivalFacing = RoomFacing.BACK, label = "Washroom Door")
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

/**
 * One open two-page spread rendered inside the interactive pixel Memory Notebook overlay.
 */
data class NotebookSpread(
    val leftHeader: String,
    val leftLines: List<String>,
    val rightHeader: String,
    val rightLines: List<String>
)

/**
 * Live state for the Memory Notebook UI rendered on Spark's tabletop in SPARK_ROOM.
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
    val isOverlayVisible: Boolean get() = sequenceState == NotebookSequenceState.NOTEBOOK_OPEN
}

/**
 * 60 FPS visual state snapshot of Spark's virtual 2.5D room and character agent.
 */
data class RoomAgentSnapshot(
    val sparkX: Float = RoomWaypoint.DESK_SEAT.x,
    val sparkY: Float = RoomWaypoint.DESK_SEAT.y,
    val facing: RoomFacing = RoomFacing.FRONT,
    val activity: RoomAgentActivity = RoomAgentActivity.AT_DESK_ACTIVE,
    val targetWaypoint: RoomWaypoint = RoomWaypoint.DESK_SEAT,
    val isWalking: Boolean = false,
    val walkCyclePhase: Int = 0,
    val carryingNotebook: Boolean = false,
    val washroomDoorOpenProgress: Float = 0f,
    val shelfGlowIntensity: Float = 0f,
    val lampBrightness: Float = 1f,
    val deskIdleAction: DeskIdleAction = DeskIdleAction.NONE,
    val notebookOpenFraction: Float = 0f,
    val notebookSequence: NotebookSequenceState = NotebookSequenceState.CLOSED,
    val timeOfDay: RoomTimeOfDay = RoomTimeOfDay.AFTERNOON
)
