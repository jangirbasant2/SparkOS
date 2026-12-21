package com.deskbot.app.vision

import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Smart hybrid tracking state machine coordinating close-range [MediaPipeFaceTracker]
 * and full-room [MediaPipePoseTracker] with multi-person tie-breaking, EMA smoothing,
 * and brief-dropout hold.
 */
class HybridVisionCoordinator(
    private val faceTracker: MediaPipeFaceTracker?,
    private val poseTracker: MediaPipePoseTracker?
) {
    private val smoother = TrackingSmoother(
        alpha = TrackingSmoother.DEFAULT_EMA_ALPHA,
        dropoutHoldMs = TrackingSmoother.DEFAULT_DROPOUT_HOLD_MS
    )

    private var lockedInFullRoomMode = false
    private var fullRoomFramesSinceFaceProbe = 0
    private var lastTargetTemplate: FaceDetectionData? = null

    private var fpsWindowStartMs = 0L
    private var fpsFrameCount = 0
    private var smoothedFps = 0f
    private var lastTelemetryLogMs = 0L

    fun reset() {
        lockedInFullRoomMode = false
        fullRoomFramesSinceFaceProbe = 0
        lastTargetTemplate = null
        smoother.reset()
    }

    fun processFrame(
        faceMpImage: MPImage,
        poseMpImageProvider: () -> MPImage,
        frameWidth: Int,
        frameHeight: Int,
        previewWidth: Int,
        previewHeight: Int,
        isMirrored: Boolean
    ): VisionResult {
        val startNs = SystemClock.elapsedRealtimeNanos()
        val nowMs = SystemClock.uptimeMillis()

        var faceCandidates: List<FaceDetectionData> = emptyList()
        var poseCandidates: List<FaceDetectionData> = emptyList()
        var chosenMode = TrackingMode.SEARCHING

        val canRunFace = faceTracker != null
        val canRunPose = poseTracker != null

        if (lockedInFullRoomMode && canRunPose) {
            fullRoomFramesSinceFaceProbe++
            if (canRunFace && fullRoomFramesSinceFaceProbe >= FACE_PROBE_INTERVAL_FRAMES) {
                fullRoomFramesSinceFaceProbe = 0
                faceCandidates = faceTracker!!.detect(faceMpImage)
            }
            if (faceCandidates.isNotEmpty()) {
                lockedInFullRoomMode = false
                chosenMode = TrackingMode.FACE
            } else {
                poseCandidates = poseTracker!!.detect(poseMpImageProvider())
                if (poseCandidates.isNotEmpty()) {
                    chosenMode = TrackingMode.FULL_ROOM
                } else {
                    lockedInFullRoomMode = false
                }
            }
        } else {
            if (canRunFace) {
                faceCandidates = faceTracker!!.detect(faceMpImage)
            }
            if (faceCandidates.isNotEmpty()) {
                lockedInFullRoomMode = false
                fullRoomFramesSinceFaceProbe = 0
                chosenMode = TrackingMode.FACE
            } else if (canRunPose) {
                poseCandidates = poseTracker!!.detect(poseMpImageProvider())
                if (poseCandidates.isNotEmpty()) {
                    lockedInFullRoomMode = true
                    fullRoomFramesSinceFaceProbe = 0
                    chosenMode = TrackingMode.FULL_ROOM
                }
            }
        }

        val latencyMs = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
        val fps = updateFps(nowMs)

        val rawCandidates = if (chosenMode == TrackingMode.FACE) faceCandidates else poseCandidates
        val bestIdx = CoordinateMapper.selectBestTargetIndex(
            candidates = rawCandidates,
            previousCenter = smoother.previousCenter
        )

        val resultFaces: List<FaceDetectionData>
        val telemetry: TrackingTelemetry

        if (bestIdx >= 0) {
            val primaryRaw = rawCandidates[bestIdx]
            val (smoothedPrimary, smoothedTelemetry) = smoother.updateWithTarget(
                target = primaryRaw,
                mode = chosenMode,
                faceCount = faceCandidates.size,
                poseCount = poseCandidates.size,
                fps = fps,
                inferenceLatencyMs = latencyMs,
                nowMs = nowMs
            )
            lastTargetTemplate = smoothedPrimary
            resultFaces = buildList(rawCandidates.size) {
                add(smoothedPrimary)
                rawCandidates.forEachIndexed { idx, candidate ->
                    if (idx != bestIdx) add(candidate)
                }
            }
            telemetry = smoothedTelemetry
        } else {
            val (heldTarget, heldTelemetry) = smoother.updateWithNoDetection(
                lastTargetTemplate = lastTargetTemplate,
                fps = fps,
                inferenceLatencyMs = latencyMs,
                nowMs = nowMs
            )
            if (heldTarget == null) {
                lastTargetTemplate = null
            }
            resultFaces = if (heldTarget != null) listOf(heldTarget) else emptyList()
            telemetry = heldTelemetry
        }

        if (nowMs - lastTelemetryLogMs >= LOG_INTERVAL_MS) {
            lastTelemetryLogMs = nowMs
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "%s: faces=%d, poses=%d, offsetX=%+.3f, offsetY=%+.3f, scale=%.3f, fps=%.1f, latency=%dms, hold=%s",
                    telemetry.trackingMode.hudLabel,
                    telemetry.faceCount,
                    telemetry.poseCount,
                    telemetry.offsetX,
                    telemetry.offsetY,
                    telemetry.faceScale,
                    telemetry.fps,
                    telemetry.inferenceLatencyMs,
                    telemetry.isHoldActive
                )
            )
        }

        return VisionResult(
            faces = resultFaces,
            telemetry = telemetry,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            previewWidth = previewWidth,
            previewHeight = previewHeight,
            isMirrored = isMirrored
        )
    }

    private fun updateFps(nowMs: Long): Float {
        if (fpsWindowStartMs == 0L) {
            fpsWindowStartMs = nowMs
            fpsFrameCount = 1
            return smoothedFps
        }
        fpsFrameCount++
        val elapsedMs = nowMs - fpsWindowStartMs
        if (elapsedMs >= 500L) {
            val instantFps = (fpsFrameCount * 1000f) / elapsedMs.toFloat()
            smoothedFps = if (smoothedFps == 0f) {
                instantFps
            } else {
                smoothedFps * 0.45f + instantFps * 0.55f
            }
            smoothedFps = (smoothedFps * 10f).roundToInt() / 10f
            fpsWindowStartMs = nowMs
            fpsFrameCount = 0
        }
        return smoothedFps
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val FACE_PROBE_INTERVAL_FRAMES = 9
        private const val LOG_INTERVAL_MS = 2_000L
    }
}
