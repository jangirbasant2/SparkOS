package com.deskbot.app.vision

import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.vision.behavior.AttentionState
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.behavior.ExpressionKind
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.recognition.FaceDescriptorExtractor
import com.deskbot.app.vision.recognition.RecognizedFace

/**
 * Active tracking mode of the hybrid close-range / full-room vision pipeline.
 */
enum class TrackingMode(val hudLabel: String) {
    FACE("MODE: FACE"),
    FULL_ROOM("MODE: FULL-ROOM"),
    SEARCHING("SEARCHING")
}

/**
 * Real-time mouth activity derived from MediaPipe `jawOpen` blendshape & inner lip gap.
 */
enum class MouthState {
    IDLE,
    OPEN,
    TALKING
}

/**
 * Real-time facial expression, talking, and attention state (Phases 2–3).
 */
data class FaceBehaviorState(
    val mouthState: MouthState = MouthState.IDLE,
    val jawOpen: Float = 0f,
    val innerLipRatio: Float = 0f,
    val smileScore: Float = 0f,
    val isBlinking: Boolean = false,
    val expression: ExpressionKind = ExpressionKind.NEUTRAL,
    val instantEmotion: EmotionKind = EmotionKind.NEUTRAL,
    val sustainedEmotion: EmotionKind = EmotionKind.NEUTRAL,
    val attention: AttentionState = AttentionState.LOOKING_AT_ME
)

/**
 * Anatomical handedness corrected for front-camera horizontal mirroring.
 */
enum class Handedness(val shortLabel: String) {
    LEFT("L"),
    RIGHT("R"),
    UNKNOWN("?")
}

/**
 * Indicates whether a tracked hand comes from full 21-landmark HandLandmarker
 * or Pose-assisted forearm-to-wrist fallback (e.g., thick gloves or fast motion).
 */
enum class TrackingSource {
    HAND_SKELETON,
    WRIST_FALLBACK
}

/**
 * Extension status for all 5 fingers on a single tracked hand.
 */
data class FingerStates(
    val thumb: Boolean = false,
    val index: Boolean = false,
    val middle: Boolean = false,
    val ring: Boolean = false,
    val pinky: Boolean = false
) {
    val raisedCount: Int
        get() = (if (thumb) 1 else 0) +
            (if (index) 1 else 0) +
            (if (middle) 1 else 0) +
            (if (ring) 1 else 0) +
            (if (pinky) 1 else 0)
}

/**
 * 2D point in normalized upright frame coordinates [0.0, 1.0].
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

/**
 * 3D normalized hand landmark point (x, y in [0, 1], z relative wrist depth).
 */
data class HandLandmarkPoint(
    val x: Float,
    val y: Float,
    val z: Float = 0f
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
 * Summary across both hands (0-2 hands, 0-5 fingers per hand, 0-10 combined).
 */
data class HandTrackingSummary(
    val handCount: Int = 0,
    val leftRaisedCount: Int = 0,
    val rightRaisedCount: Int = 0,
    val totalRaisedCount: Int = 0,
    val leftSource: TrackingSource? = null,
    val rightSource: TrackingSource? = null
)

/**
 * Real-time motor-offset, behavior, latency, recognition, and gesture telemetry.
 */
data class TrackingTelemetry(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val faceScale: Float = 0f,
    val fps: Float = 0f,
    val faceCount: Int = 0,
    val poseCount: Int = 0,
    val inferenceLatencyMs: Long = 0L,
    val faceLatencyMs: Long = 0L,
    val handLatencyMs: Long = 0L,
    val faceDelegate: String = "CPU",
    val handDelegate: String = "CPU",
    val poseDelegate: String = "CPU",
    val hasActiveTarget: Boolean = false,
    val isHoldActive: Boolean = false,
    val trackingMode: TrackingMode = TrackingMode.SEARCHING,
    val faceBehavior: FaceBehaviorState = FaceBehaviorState(),
    val handSummary: HandTrackingSummary = HandTrackingSummary(),
    val recognizedFace: RecognizedFace = RecognizedFace(),
    val activeGesture: GestureMatch? = null,
    val fingerGunAimActive: Boolean = false,
    val activityHint: String = "NONE",
    val timestampMs: Long = 0L
)

/**
 * Tracked target geometry (from either FaceLandmarker or PoseLandmarker full-room fallback).
 */
data class FaceDetectionData(
    val id: Int,
    val boundingBox: NormalizedRect,
    val center: NormalizedPoint,
    val keyPoints: List<NormalizedPoint> = emptyList(),
    val ovalOutline: List<NormalizedPoint> = emptyList(),
    val leftEyeOutline: List<NormalizedPoint> = emptyList(),
    val rightEyeOutline: List<NormalizedPoint> = emptyList(),
    val leftIrisCenter: NormalizedPoint? = null,
    val rightIrisCenter: NormalizedPoint? = null,
    val outerLipOutline: List<NormalizedPoint> = emptyList(),
    val innerLipOutline: List<NormalizedPoint> = emptyList(),
    val noseTip: NormalizedPoint? = null,
    val leftEyeOuter: NormalizedPoint? = null,
    val rightEyeOuter: NormalizedPoint? = null,
    val noseBridge: NormalizedPoint? = null,
    val descriptorExtraction: FaceDescriptorExtractor.ExtractionResult? = null,
    val blendshapes: Map<String, Float> = emptyMap(),
    val innerLipRatio: Float = 0f,
    val isPoseFallback: Boolean = false
)

/**
 * Phase 2 dual-hand detection supporting full 21-landmark skeletons and glove-friendly wrist fallback.
 */
data class HandDetectionData(
    val handIndex: Int,
    val handedness: Handedness = Handedness.UNKNOWN,
    val confidence: Float = 0f,
    val landmarks: List<HandLandmarkPoint> = emptyList(),
    val boneConnections: List<Pair<Int, Int>> = emptyList(),
    val fingers: FingerStates = FingerStates(),
    val raisedFingerCount: Int = fingers.raisedCount,
    val trackingSource: TrackingSource = TrackingSource.HAND_SKELETON,
    val elbowPoint: HandLandmarkPoint? = null,
    val wristPoint: HandLandmarkPoint? = null,
    val palmPointerPoint: HandLandmarkPoint? = null
)

/**
 * Phase 3 expression/identity state summary.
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
    val unknownGestureEvent: GestureEvent.UnknownGestureHeld? = null,
    val fingerGunShotEvent: GestureEvent.FingerGunShot? = null,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val previewWidth: Int = 0,
    val previewHeight: Int = 0,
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
    data object CameraOff : VisionPipelineState
    data class Running(val activeLens: CameraLens, val delegateLabel: String) : VisionPipelineState
    data class Error(val message: String) : VisionPipelineState
}
