package com.deskbot.app.vision

import com.deskbot.app.core.config.CameraLens

/**
 * 2D point in normalized upright frame coordinates [0.0, 1.0].
 * (0, 0) is top-left of the upright, preview-aligned frame; (1, 1) is bottom-right.
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

/**
 * Axis-aligned bounding box in normalized upright frame coordinates [0.0, 1.0].
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val areaRatio: Float get() = (width * height).coerceIn(0f, 1f)
}

/**
 * Real-time motor-offset telemetry derived from the primary tracked face.
 *
 * @property offsetX Normalized horizontal tracking error in [-1.0, +1.0] (negative = left, positive = right).
 * @property offsetY Normalized vertical tracking error in [-1.0, +1.0] (negative = up, positive = down).
 * @property faceScale Bounding-box area ratio in [0.0, 1.0] used as a rough distance proxy.
 * @property fps Smoothed vision pipeline throughput in frames per second.
 * @property faceCount Number of faces detected in the latest frame.
 * @property inferenceLatencyMs MediaPipe inference time for the latest frame in milliseconds.
 * @property hasActiveTarget True when at least one face is locked.
 * @property timestampMs Frame timestamp in milliseconds.
 */
data class TrackingTelemetry(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val faceScale: Float = 0f,
    val fps: Float = 0f,
    val faceCount: Int = 0,
    val inferenceLatencyMs: Long = 0L,
    val hasActiveTarget: Boolean = false,
    val timestampMs: Long = 0L
)

/**
 * Tracked face geometry and optional expression data (Phase 3 ready).
 */
data class FaceDetectionData(
    val id: Int,
    val boundingBox: NormalizedRect,
    val center: NormalizedPoint,
    val keyPoints: List<NormalizedPoint> = emptyList(),
    val ovalOutline: List<NormalizedPoint> = emptyList(),
    val blendshapes: Map<String, Float> = emptyMap()
)

/**
 * Phase 2 placeholder model for two-hand, 10-finger landmark tracking (21 points per hand).
 */
data class HandDetectionData(
    val handIndex: Int,
    val isRightHand: Boolean,
    val landmarks: List<NormalizedPoint> = emptyList()
)

/**
 * Phase 3 placeholder model for recognized gestures and facial expressions.
 */
data class ExpressionState(
    val faceId: Int,
    val dominantExpression: String = "NEUTRAL",
    val recognizedGesture: String? = null,
    val recognizedIdentity: String? = null
)

/**
 * Unified output emitted by [VisionPipeline] for the HUD overlay, standby avatar, and actuator stubs.
 */
data class VisionResult(
    val faces: List<FaceDetectionData> = emptyList(),
    val telemetry: TrackingTelemetry = TrackingTelemetry(),
    val hands: List<HandDetectionData> = emptyList(),
    val expressions: List<ExpressionState> = emptyList(),
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val isMirrored: Boolean = false
) {
    val primaryFace: FaceDetectionData? get() = faces.firstOrNull()
}

/**
 * Lifecycle and health state of the CameraX + MediaPipe vision pipeline.
 */
sealed interface VisionPipelineState {
    data object Idle : VisionPipelineState
    data object Initializing : VisionPipelineState
    data object PermissionRequired : VisionPipelineState
    data class Running(val activeLens: CameraLens, val delegateLabel: String) : VisionPipelineState
    data class Error(val message: String) : VisionPipelineState
}
