package com.deskbot.app.vision.gestures

/**
 * Built-in single-hand and two-hand gestures recognized out-of-the-box.
 */
enum class BuiltInGesture(val displayLabel: String, val isTwoHand: Boolean) {
    HEART("HEART", isTwoHand = true),
    CROSS("CROSS", isTwoHand = true),
    THUMBS_UP("THUMBS UP", isTwoHand = false),
    THUMBS_DOWN("THUMBS DOWN", isTwoHand = false),
    OK("OK", isTwoHand = false),
    PEACE("PEACE", isTwoHand = false),
    OPEN_PALM("OPEN PALM", isTwoHand = false),
    FIST("FIST", isTwoHand = false),
    POINTING("POINTING", isTwoHand = false)
}

/**
 * Recognized built-in or user-taught custom gesture.
 */
data class GestureMatch(
    val label: String,
    val confidence: Float,
    val isCustom: Boolean,
    val isTwoHand: Boolean
)

/**
 * Translation- and scale-invariant pose signature for 1-hand or 2-hand custom gesture matching.
 */
data class GestureFeatureVector(
    val handCount: Int,
    val values: FloatArray
)

/**
 * Persisted user-taught gesture saved via Settings or the "TAP TO TEACH" prompt.
 */
data class CustomGesture(
    val id: String,
    val name: String,
    val handCount: Int,
    val featureVector: FloatArray,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Side of the shot from the user's real-world perspective facing the screen.
 */
enum class FingerGunTarget {
    LEFT,
    RIGHT,
    BOTH
}

/**
 * Events emitted by [GestureRecognizerEngine] / [FingerGunDetector] for HUD, Avatar, and Voice.
 */
sealed interface GestureEvent {
    data class Recognized(val match: GestureMatch) : GestureEvent
    data class UnknownGestureHeld(
        val signature: GestureFeatureVector,
        val handCount: Int
    ) : GestureEvent
    data class FingerGunShot(
        val hand: FingerGunTarget,
        val viaAudioBooster: Boolean = false
    ) : GestureEvent
}
