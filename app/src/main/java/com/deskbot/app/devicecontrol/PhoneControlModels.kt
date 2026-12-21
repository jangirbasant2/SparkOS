package com.deskbot.app.devicecontrol

/**
 * Brief HUD notification emitted whenever a local host-phone control action runs.
 */
data class PhoneActionToast(
    val message: String,
    val isError: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Snapshot of optional local OS permissions enabling full host-phone control.
 */
data class PhoneControlPermissionStatus(
    val accessibilityEnabled: Boolean = false,
    val writeSettingsGranted: Boolean = false
)
