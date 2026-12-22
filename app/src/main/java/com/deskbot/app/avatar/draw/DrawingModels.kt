package com.deskbot.app.avatar.draw

/**
 * Normalized point inside `0.0..1.0` screen coordinate space.
 */
data class NormalizedDrawPoint(
    val x: Float,
    val y: Float
)

/**
 * One natural hand-drawn vector stroke rendered with smooth quadratic Bézier interpolation.
 */
data class DrawStroke(
    val id: String,
    val points: List<NormalizedDrawPoint>,
    val colorArgb: Long,
    val strokeWidthDp: Float = 4.2f,
    val closed: Boolean = false
)

enum class EraseDrawingMode {
    ALL,
    LAST_STROKE;

    companion object {
        fun fromNameOrAlias(raw: String): EraseDrawingMode {
            val norm = raw.trim().uppercase().replace('-', '_').replace(' ', '_')
            return if (norm in setOf("LAST", "LAST_STROKE", "UNDO", "BACK", "ONE")) {
                LAST_STROKE
            } else {
                ALL
            }
        }
    }
}

/**
 * Live 60 FPS animated sketch overlay state rendered seamlessly across AVATAR & SPARK_ROOM.
 */
data class SparkDrawingState(
    val title: String = "",
    val strokes: List<DrawStroke> = emptyList(),
    val activeStrokeIndex: Int = 0,
    val activeStrokeProgress: Float = 1f,
    val erasingAllProgress: Float = -1f,
    val penTipNormalized: NormalizedDrawPoint? = null
) {
    val isDrawingActive: Boolean
        get() = strokes.isNotEmpty() && erasingAllProgress < 0f &&
            (activeStrokeIndex < strokes.size - 1 || activeStrokeProgress < 1f)
}
