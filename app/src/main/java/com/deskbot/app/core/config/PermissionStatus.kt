package com.deskbot.app.core.config

/**
 * Snapshot of runtime and optional OS permissions across Camera, Microphone, Overlay, and Host Control.
 */
data class PermissionStatus(
    val cameraGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val writeSettingsGranted: Boolean = false
)
