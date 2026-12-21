package com.deskbot.app.vision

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
 * Pure coordinate geometry utilities for converting MediaPipe landmarks into:
 * 1) Normalized upright bounding boxes and motor-offset telemetry (`offsetX`, `offsetY`, `faceScale`)
 * 2) Screen-space pixel coordinates aligned with CameraX `PreviewView` scaling (`FILL_CENTER` / `FIT_CENTER`)
 */
object CoordinateMapper {

    /**
     * Computes a padded normalized bounding box around a set of upright [0, 1] face landmarks.
     * Asymmetric top padding adds headroom above the eyebrow landmarks so the HUD brackets
     * cleanly enclose the full head/forehead.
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

        return NormalizedRect(
            left = (minX - padX).coerceIn(0f, 1f),
            top = (minY - padTop).coerceIn(0f, 1f),
            right = (maxX + padX).coerceIn(0f, 1f),
            bottom = (maxY + padBottom).coerceIn(0f, 1f)
        )
    }

    /**
     * Computes normalized motor-offset telemetry relative to the frame center `(0.5, 0.5)`.
     *
     * - `offsetX`: -1.0 (far left) .. 0.0 (centered) .. +1.0 (far right)
     * - `offsetY`: -1.0 (far top) .. 0.0 (centered) .. +1.0 (far bottom)
     * - `faceScale`: bounding box area ratio in [0.0, 1.0]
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
            timestampMs = timestampMs
        )
    }

    /**
     * Selects the largest face by area as the primary tracking target so DeskBot stays
     * locked onto the closest/foreground user.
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
     * onto a Compose view of size [viewWidth] x [viewHeight], matching CameraX PreviewView scaling.
     */
    fun mapNormalizedPointToView(
        point: NormalizedPoint,
        frameWidth: Int,
        frameHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        fillCenter: Boolean = true
    ): ViewPoint {
        if (frameWidth <= 0 || frameHeight <= 0 || viewWidth <= 0f || viewHeight <= 0f) {
            return ViewPoint(point.x * viewWidth, point.y * viewHeight)
        }

        val scaleX = viewWidth / frameWidth.toFloat()
        val scaleY = viewHeight / frameHeight.toFloat()
        val scale = if (fillCenter) max(scaleX, scaleY) else min(scaleX, scaleY)

        val scaledWidth = frameWidth * scale
        val scaledHeight = frameHeight * scale
        val offsetX = (viewWidth - scaledWidth) * 0.5f
        val offsetY = (viewHeight - scaledHeight) * 0.5f

        return ViewPoint(
            x = point.x * scaledWidth + offsetX,
            y = point.y * scaledHeight + offsetY
        )
    }

    fun mapNormalizedRectToView(
        rect: NormalizedRect,
        frameWidth: Int,
        frameHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        fillCenter: Boolean = true
    ): ViewRect {
        val topLeft = mapNormalizedPointToView(
            NormalizedPoint(rect.left, rect.top),
            frameWidth,
            frameHeight,
            viewWidth,
            viewHeight,
            fillCenter
        )
        val bottomRight = mapNormalizedPointToView(
            NormalizedPoint(rect.right, rect.bottom),
            frameWidth,
            frameHeight,
            viewWidth,
            viewHeight,
            fillCenter
        )
        return ViewRect(
            left = topLeft.x,
            top = topLeft.y,
            right = bottomRight.x,
            bottom = bottomRight.y
        )
    }
}
