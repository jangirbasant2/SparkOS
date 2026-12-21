package com.deskbot.app.vision

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * View-space point in pixels for Compose Canvas rendering.
 */
data class ViewPoint(
    val x: Float,
    val y: Float
)

/**
 * View-space rectangle in pixels for Compose Canvas rendering.
 */
data class ViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

/**
 * Lightweight normalized pose landmark input decoupled from MediaPipe Java classes for JVM unit testing.
 */
data class PoseLandmarkInput(
    val x: Float,
    val y: Float,
    val visibility: Float
)

/**
 * Exponential Moving Average (EMA) smoother with brief-dropout hold for motor-ready tracking output.
 */
class TrackingSmoother(
    private val alpha: Float = DEFAULT_EMA_ALPHA,
    private val dropoutHoldMs: Long = DEFAULT_DROPOUT_HOLD_MS
) {
    private var smoothedBox: NormalizedRect? = null
    private var smoothedCenter: NormalizedPoint? = null
    private var smoothedOffsetX: Float = 0f
    private var smoothedOffsetY: Float = 0f
    private var smoothedScale: Float = 0f
    private var lastDetectionMs: Long = 0L
    private var lastActiveMode: TrackingMode = TrackingMode.SEARCHING

    val previousCenter: NormalizedPoint?
        get() = smoothedCenter

    fun updateWithTarget(
        target: FaceDetectionData,
        mode: TrackingMode,
        faceCount: Int,
        poseCount: Int,
        fps: Float,
        inferenceLatencyMs: Long,
        nowMs: Long
    ): Pair<FaceDetectionData, TrackingTelemetry> {
        val rawCenter = NormalizedPoint(
            target.center.x.coerceIn(0f, 1f),
            target.center.y.coerceIn(0f, 1f)
        )
        val rawOffsetX = ((rawCenter.x - 0.5f) * 2f).coerceIn(-1f, 1f)
        val rawOffsetY = ((rawCenter.y - 0.5f) * 2f).coerceIn(-1f, 1f)
        val rawScale = target.boundingBox.areaRatio

        val prevBox = smoothedBox
        val prevCenter = smoothedCenter
        if (prevBox == null || prevCenter == null) {
            smoothedBox = target.boundingBox
            smoothedCenter = rawCenter
            smoothedOffsetX = rawOffsetX
            smoothedOffsetY = rawOffsetY
            smoothedScale = rawScale
        } else {
            smoothedBox = NormalizedRect(
                left = lerp(prevBox.left, target.boundingBox.left, alpha).coerceIn(0f, 1f),
                top = lerp(prevBox.top, target.boundingBox.top, alpha).coerceIn(0f, 1f),
                right = lerp(prevBox.right, target.boundingBox.right, alpha).coerceIn(0f, 1f),
                bottom = lerp(prevBox.bottom, target.boundingBox.bottom, alpha).coerceIn(0f, 1f)
            )
            smoothedCenter = NormalizedPoint(
                x = lerp(prevCenter.x, rawCenter.x, alpha).coerceIn(0f, 1f),
                y = lerp(prevCenter.y, rawCenter.y, alpha).coerceIn(0f, 1f)
            )
            smoothedOffsetX = lerp(smoothedOffsetX, rawOffsetX, alpha).coerceIn(-1f, 1f)
            smoothedOffsetY = lerp(smoothedOffsetY, rawOffsetY, alpha).coerceIn(-1f, 1f)
            smoothedScale = lerp(smoothedScale, rawScale, alpha).coerceIn(0f, 1f)
        }

        lastDetectionMs = nowMs
        lastActiveMode = mode

        val activeBox = smoothedBox!!
        val activeCenter = smoothedCenter!!
        val smoothedTarget = target.copy(
            boundingBox = activeBox,
            center = activeCenter
        )
        val telemetry = TrackingTelemetry(
            offsetX = smoothedOffsetX,
            offsetY = smoothedOffsetY,
            faceScale = smoothedScale,
            fps = fps,
            faceCount = faceCount,
            poseCount = poseCount,
            inferenceLatencyMs = inferenceLatencyMs,
            hasActiveTarget = true,
            isHoldActive = false,
            trackingMode = mode,
            timestampMs = nowMs
        )
        return smoothedTarget to telemetry
    }

    fun updateWithNoDetection(
        lastTargetTemplate: FaceDetectionData?,
        fps: Float,
        inferenceLatencyMs: Long,
        nowMs: Long
    ): Pair<FaceDetectionData?, TrackingTelemetry> {
        val heldBox = smoothedBox
        val heldCenter = smoothedCenter
        val withinHoldWindow = (nowMs - lastDetectionMs) <= dropoutHoldMs

        if (withinHoldWindow && heldBox != null && heldCenter != null) {
            val heldTarget = (lastTargetTemplate ?: FaceDetectionData(
                id = 0,
                boundingBox = heldBox,
                center = heldCenter,
                isPoseFallback = lastActiveMode == TrackingMode.FULL_ROOM
            )).copy(
                boundingBox = heldBox,
                center = heldCenter
            )
            val telemetry = TrackingTelemetry(
                offsetX = smoothedOffsetX,
                offsetY = smoothedOffsetY,
                faceScale = smoothedScale,
                fps = fps,
                faceCount = 0,
                poseCount = 0,
                inferenceLatencyMs = inferenceLatencyMs,
                hasActiveTarget = true,
                isHoldActive = true,
                trackingMode = lastActiveMode,
                timestampMs = nowMs
            )
            return heldTarget to telemetry
        }

        reset()
        return null to TrackingTelemetry(
            offsetX = 0f,
            offsetY = 0f,
            faceScale = 0f,
            fps = fps,
            faceCount = 0,
            poseCount = 0,
            inferenceLatencyMs = inferenceLatencyMs,
            hasActiveTarget = false,
            isHoldActive = false,
            trackingMode = TrackingMode.SEARCHING,
            timestampMs = nowMs
        )
    }

    fun reset() {
        smoothedBox = null
        smoothedCenter = null
        smoothedOffsetX = 0f
        smoothedOffsetY = 0f
        smoothedScale = 0f
        lastDetectionMs = 0L
        lastActiveMode = TrackingMode.SEARCHING
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        const val DEFAULT_EMA_ALPHA = 0.35f
        const val DEFAULT_DROPOUT_HOLD_MS = 400L
    }
}

/**
 * Pure coordinate geometry utilities for converting MediaPipe face/pose landmarks into:
 * 1) Normalized upright bounding boxes and motor-offset telemetry (`offsetX`, `offsetY`, `faceScale`)
 * 2) Screen-space pixel coordinates aligned with CameraX `PreviewView` scaling (`FILL_CENTER` / `FIT_CENTER`)
 */
object CoordinateMapper {

    private val POSE_HEAD_INDICES = intArrayOf(0, 2, 5, 7, 8)
    private const val POSE_LEFT_SHOULDER = 11
    private const val POSE_RIGHT_SHOULDER = 12
    private const val MIN_POSE_VISIBILITY = 0.35f

    /**
     * Computes a padded normalized bounding box around a set of upright face landmarks.
     * Supports raw landmarks slightly beyond [0, 1] near extreme screen edges and clamps
     * only the final box so center tracking remains accurate right up to the edges.
     */
    fun computeFaceBoundingBox(
        landmarks: List<NormalizedPoint>,
        horizontalPaddingRatio: Float = 0.08f,
        topPaddingRatio: Float = 0.16f,
        bottomPaddingRatio: Float = 0.06f
    ): NormalizedRect? {
        if (landmarks.isEmpty()) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (pt in landmarks) {
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }

        val rawWidth = (maxX - minX).coerceAtLeast(0.01f)
        val rawHeight = (maxY - minY).coerceAtLeast(0.01f)

        val padX = rawWidth * horizontalPaddingRatio
        val padTop = rawHeight * topPaddingRatio
        val padBottom = rawHeight * bottomPaddingRatio

        val left = (minX - padX).coerceIn(0f, 1f)
        val top = (minY - padTop).coerceIn(0f, 1f)
        val right = (maxX + padX).coerceIn(0f, 1f)
        val bottom = (maxY + padBottom).coerceIn(0f, 1f)
        if (right <= left || bottom <= top) return null

        return NormalizedRect(left = left, top = top, right = right, bottom = bottom)
    }

    /**
     * Computes a full-room head/upper-torso target from MediaPipe Pose 33-landmark output.
     *
     * - When head landmarks (nose `0`, eyes `2/5`, ears `7/8`) are visible, frames the head directly.
     * - When the user's back is turned or head visibility is low, computes the shoulder midpoint
     *   (`11`, `12`) shifted upward toward the head.
     */
    fun computePoseTarget(
        landmarks: List<PoseLandmarkInput>,
        id: Int = 0
    ): FaceDetectionData? {
        if (landmarks.isEmpty()) return null

        val leftShoulder = landmarks.getOrNull(POSE_LEFT_SHOULDER)?.takeIf { it.visibility >= MIN_POSE_VISIBILITY }
        val rightShoulder = landmarks.getOrNull(POSE_RIGHT_SHOULDER)?.takeIf { it.visibility >= MIN_POSE_VISIBILITY }
        val shoulderSpan = if (leftShoulder != null && rightShoulder != null) {
            hypot(leftShoulder.x - rightShoulder.x, leftShoulder.y - rightShoulder.y)
        } else {
            null
        }

        val visibleHead = buildList {
            for (idx in POSE_HEAD_INDICES) {
                val lm = landmarks.getOrNull(idx)
                if (lm != null && lm.visibility >= MIN_POSE_VISIBILITY) {
                    add(lm)
                }
            }
        }

        val keyPoints = buildList {
            visibleHead.forEach { add(NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f))) }
            leftShoulder?.let { add(NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f))) }
            rightShoulder?.let { add(NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f))) }
        }

        if (visibleHead.size >= 2) {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            var sumX = 0f
            var sumY = 0f

            for (pt in visibleHead) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
                sumX += pt.x
                sumY += pt.y
            }

            val cx = (sumX / visibleHead.size).coerceIn(0f, 1f)
            val cy = (sumY / visibleHead.size).coerceIn(0f, 1f)
            val headWidthEstimate = max(
                (maxX - minX) * 1.75f,
                shoulderSpan?.times(0.48f) ?: 0.06f
            ).coerceIn(0.05f, 0.55f)
            val halfW = headWidthEstimate * 0.55f
            val halfH = (headWidthEstimate * 0.72f).coerceAtLeast((maxY - minY) * 1.15f)

            val box = NormalizedRect(
                left = (cx - halfW).coerceIn(0f, 0.98f),
                top = (cy - halfH * 1.1f).coerceIn(0f, 0.98f),
                right = (cx + halfW).coerceIn(0.02f, 1f),
                bottom = (cy + halfH * 0.9f).coerceIn(0.02f, 1f)
            )
            return FaceDetectionData(
                id = id,
                boundingBox = box,
                center = NormalizedPoint(cx, cy),
                keyPoints = keyPoints,
                isPoseFallback = true
            )
        }

        // Back turned or low head visibility: fall back to shoulder midpoint shifted upward toward head
        if (leftShoulder != null && rightShoulder != null) {
            val midX = ((leftShoulder.x + rightShoulder.x) * 0.5f).coerceIn(0f, 1f)
            val midY = (leftShoulder.y + rightShoulder.y) * 0.5f
            val span = (shoulderSpan ?: 0.08f).coerceAtLeast(0.05f)
            val headCenterY = (midY - span * 0.42f).coerceIn(0f, 1f)
            val halfW = (span * 0.40f).coerceIn(0.04f, 0.45f)
            val halfH = (span * 0.48f).coerceIn(0.05f, 0.50f)

            val box = NormalizedRect(
                left = (midX - halfW).coerceIn(0f, 0.98f),
                top = (headCenterY - halfH).coerceIn(0f, 0.98f),
                right = (midX + halfW).coerceIn(0.02f, 1f),
                bottom = (headCenterY + halfH).coerceIn(0.02f, 1f)
            )
            return FaceDetectionData(
                id = id,
                boundingBox = box,
                center = NormalizedPoint(midX, headCenterY),
                keyPoints = keyPoints,
                isPoseFallback = true
            )
        }

        // Extreme edge partial person: single visible head landmark or single shoulder
        val fallbackAnchor = visibleHead.firstOrNull() ?: leftShoulder ?: rightShoulder ?: return null
        val cx = fallbackAnchor.x.coerceIn(0f, 1f)
        val cy = (if (visibleHead.isEmpty()) fallbackAnchor.y - 0.07f else fallbackAnchor.y).coerceIn(0f, 1f)
        val half = 0.06f
        val box = NormalizedRect(
            left = (cx - half).coerceIn(0f, 0.98f),
            top = (cy - half).coerceIn(0f, 0.98f),
            right = (cx + half).coerceIn(0.02f, 1f),
            bottom = (cy + half).coerceIn(0.02f, 1f)
        )
        return FaceDetectionData(
            id = id,
            boundingBox = box,
            center = NormalizedPoint(cx, cy),
            keyPoints = keyPoints,
            isPoseFallback = true
        )
    }

    /**
     * Multi-person tie-breaker:
     * - When [previousCenter] is known, prioritizes the target closest to the previous tracked position.
     * - When acquiring fresh, prioritizes the largest and most centered person.
     */
    fun selectBestTargetIndex(
        candidates: List<FaceDetectionData>,
        previousCenter: NormalizedPoint?
    ): Int {
        if (candidates.isEmpty()) return -1
        if (candidates.size == 1) return 0

        if (previousCenter != null) {
            var bestIdx = 0
            var bestDistSq = Float.POSITIVE_INFINITY
            for (i in candidates.indices) {
                val c = candidates[i].center
                val dx = c.x - previousCenter.x
                val dy = c.y - previousCenter.y
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestIdx = i
                }
            }
            return bestIdx
        }

        var bestIdx = 0
        var bestScore = Float.NEGATIVE_INFINITY
        for (i in candidates.indices) {
            val candidate = candidates[i]
            val area = candidate.boundingBox.areaRatio
            val distFromCenter = hypot(candidate.center.x - 0.5f, candidate.center.y - 0.5f)
            val centrality = (1f - (distFromCenter / 0.7071f)).coerceIn(0f, 1f)
            val score = area * 0.75f + centrality * 0.25f
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Computes normalized motor-offset telemetry relative to the frame center `(0.5, 0.5)`.
     */
    fun computeTelemetry(
        primaryFace: FaceDetectionData?,
        faceCount: Int,
        fps: Float,
        inferenceLatencyMs: Long,
        timestampMs: Long
    ): TrackingTelemetry {
        if (primaryFace == null || faceCount <= 0) {
            return TrackingTelemetry(
                offsetX = 0f,
                offsetY = 0f,
                faceScale = 0f,
                fps = fps,
                faceCount = 0,
                inferenceLatencyMs = inferenceLatencyMs,
                hasActiveTarget = false,
                trackingMode = TrackingMode.SEARCHING,
                timestampMs = timestampMs
            )
        }

        val offsetX = ((primaryFace.center.x - 0.5f) * 2f).coerceIn(-1f, 1f)
        val offsetY = ((primaryFace.center.y - 0.5f) * 2f).coerceIn(-1f, 1f)
        val faceScale = primaryFace.boundingBox.areaRatio

        return TrackingTelemetry(
            offsetX = offsetX,
            offsetY = offsetY,
            faceScale = faceScale,
            fps = fps,
            faceCount = faceCount,
            inferenceLatencyMs = inferenceLatencyMs,
            hasActiveTarget = true,
            trackingMode = if (primaryFace.isPoseFallback) TrackingMode.FULL_ROOM else TrackingMode.FACE,
            timestampMs = timestampMs
        )
    }

    /**
     * Selects the largest face by area as the primary tracking target.
     */
    fun selectPrimaryFaceIndex(boxes: List<NormalizedRect>): Int {
        if (boxes.isEmpty()) return -1
        var bestIdx = 0
        var bestArea = boxes[0].areaRatio
        for (i in 1 until boxes.size) {
            val area = boxes[i].areaRatio
            if (area > bestArea) {
                bestArea = area
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Maps a normalized upright point [0, 1] from an analyzed image of size [frameWidth] x [frameHeight]
     * onto a Compose view of size [viewWidth] x [viewHeight], matching CameraX PreviewView scaling
     * (`FILL_CENTER` or `FIT_CENTER`).
     *
     * When [previewWidth] and [previewHeight] are provided and differ in aspect ratio from the
     * analyzed frame, adjusts for sensor center-cropping between Preview and ImageAnalysis.
     */
    fun mapNormalizedPointToView(
        point: NormalizedPoint,
        frameWidth: Int,
        frameHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        fillCenter: Boolean = true,
        previewWidth: Int = 0,
        previewHeight: Int = 0
    ): ViewPoint {
        if (frameWidth <= 0 || frameHeight <= 0 || viewWidth <= 0f || viewHeight <= 0f) {
            return ViewPoint(point.x * viewWidth, point.y * viewHeight)
        }

        val effectiveW: Float
        val effectiveH: Float
        if (previewWidth > 0 && previewHeight > 0) {
            val frameAspect = frameWidth.toFloat() / frameHeight.toFloat()
            val previewAspect = previewWidth.toFloat() / previewHeight.toFloat()
            if (kotlin.math.abs(frameAspect - previewAspect) > 0.02f) {
                // Re-project analysis coordinates into preview FOV if aspect ratios differ slightly
                effectiveW = previewWidth.toFloat()
                effectiveH = previewHeight.toFloat()
                val cropScaleX = if (previewAspect > frameAspect) 1f else previewAspect / frameAspect
                val cropScaleY = if (previewAspect > frameAspect) frameAspect / previewAspect else 1f
                val adjustedX = (point.x - 0.5f) / cropScaleX + 0.5f
                val adjustedY = (point.y - 0.5f) / cropScaleY + 0.5f
                return projectToView(adjustedX, adjustedY, effectiveW, effectiveH, viewWidth, viewHeight, fillCenter)
            }
        }

        return projectToView(
            xNorm = point.x,
            yNorm = point.y,
            srcW = frameWidth.toFloat(),
            srcH = frameHeight.toFloat(),
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            fillCenter = fillCenter
        )
    }

    private fun projectToView(
        xNorm: Float,
        yNorm: Float,
        srcW: Float,
        srcH: Float,
        viewWidth: Float,
        viewHeight: Float,
        fillCenter: Boolean
    ): ViewPoint {
        val scaleX = viewWidth / srcW
        val scaleY = viewHeight / srcH
        val scale = if (fillCenter) max(scaleX, scaleY) else min(scaleX, scaleY)

        val scaledWidth = srcW * scale
        val scaledHeight = srcH * scale
        val offsetX = (viewWidth - scaledWidth) * 0.5f
        val offsetY = (viewHeight - scaledHeight) * 0.5f

        return ViewPoint(
            x = xNorm * scaledWidth + offsetX,
            y = yNorm * scaledHeight + offsetY
        )
    }

    fun mapNormalizedRectToView(
        rect: NormalizedRect,
        frameWidth: Int,
        frameHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        fillCenter: Boolean = true,
        previewWidth: Int = 0,
        previewHeight: Int = 0
    ): ViewRect {
        val topLeft = mapNormalizedPointToView(
            NormalizedPoint(rect.left, rect.top),
            frameWidth,
            frameHeight,
            viewWidth,
            viewHeight,
            fillCenter,
            previewWidth,
            previewHeight
        )
        val bottomRight = mapNormalizedPointToView(
            NormalizedPoint(rect.right, rect.bottom),
            frameWidth,
            frameHeight,
            viewWidth,
            viewHeight,
            fillCenter,
            previewWidth,
            previewHeight
        )
        return ViewRect(
            left = topLeft.x,
            top = topLeft.y,
            right = bottomRight.x,
            bottom = bottomRight.y
        )
    }
}
