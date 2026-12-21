package com.deskbot.app.core.config

/**
 * Active camera lens selector used across the vision pipeline and settings.
 */
enum class CameraLens(val displayLabel: String) {
    FRONT("FRONT"),
    BACK("BACK");

    fun toggled(): CameraLens = if (this == FRONT) BACK else FRONT
}

/**
 * Immutable snapshot of user-configurable DeskBot settings.
 *
 * Designed to grow across future phases without breaking existing consumers:
 * - Phase 1: camera preview/debug overlay, motor offset telemetry, lens preference, Gemini API key
 * - Phase 5: defaults `showCameraOverlay` to `false` once pixel-art avatar face is enabled
 */
data class AppSettings(
    val showCameraOverlay: Boolean = true,
    val showMotorTelemetry: Boolean = true,
    val preferredCameraLens: CameraLens = CameraLens.FRONT,
    val hasGeminiApiKey: Boolean = false
)
