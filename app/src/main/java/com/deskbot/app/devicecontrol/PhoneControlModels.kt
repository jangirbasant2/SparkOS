package com.deskbot.app.devicecontrol

/**
 * Brief HUD / overlay notification emitted whenever a local host-phone control action runs.
 */
data class PhoneActionToast(
    val message: String,
    val isError: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Visual tap/swipe feedback drawn briefly on top of apps when Spark automates the screen.
 */
data class OverlayActionFeedback(
    val label: String,
    val isSwipe: Boolean = false,
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.5f,
    val endXNorm: Float = 0.5f,
    val endYNorm: Float = 0.5f
)

/**
 * Snapshot of optional local OS permissions enabling full host-phone and overlay control.
 */
data class PhoneControlPermissionStatus(
    val accessibilityEnabled: Boolean = false,
    val writeSettingsGranted: Boolean = false,
    val overlayGranted: Boolean = false
)
