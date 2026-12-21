package com.deskbot.app.core.config

/**
 * Snapshot of runtime permissions required across Phase 1 (Camera) and Phase 3-4 (Microphone).
 */
data class PermissionStatus(
    val cameraGranted: Boolean = false,
    val microphoneGranted: Boolean = false
)
