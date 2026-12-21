package com.deskbot.app.core.config

/**
 * Snapshot of runtime and optional OS permissions across Camera, Microphone, and Host Control.
 */
data class PermissionStatus(
    val cameraGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val writeSettingsGranted: Boolean = false
)
