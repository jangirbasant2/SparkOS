package com.deskbot.app.vision

import kotlin.math.abs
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
 * Pixel crop rectangle in upright frame coordinates for ROI hand re-lock retries.
 */
data class PixelCropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/**
 * Lightweight normalized pose landmark input decoupled from MediaPipe Java classes for JVM unit testing.
 */
data class PoseLandmarkInput(
    val x: Float,
    val y: Float,
    val visibility: Float,
    val presence: Float = 1f
)

/**
 * Velocity-adaptive (One Euro style) smoother with brief-dropout hold for motor-ready face tracking.
 * Snaps rapidly during fast movements (alpha -> 0.90) and settles cleanly when steady (alpha ~ 0.35).
 */
class TrackingSmoother(
    private val minAlpha: Float = 0.35f,
    private val maxAlpha: Float = 0.90f,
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
            val dtSec = ((nowMs - lastDetectionMs).coerceAtLeast(8L)) / 1000f
            val speed = hypot(rawCenter.x - prevCenter.x, rawCenter.y - prevCenter.y) / dtSec
            val speedNorm = (speed / 0.8f).coerceIn(0f, 1f)
            val alpha = minAlpha + (maxAlpha - minAlpha) * speedNorm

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
 * Pure coordinate geometry utilities for converting raw CameraX / MediaPipe coordinates into:
 * 1) Upright preview-aligned [0, 1] landmarks (`rawToUprightPreview`)
 * 2) Normalized bounding boxes, pose targets, and wrist-fallback hand targets
 * 3) Screen-space pixel coordinates aligned with CameraX `PreviewView` scaling
 */
object CoordinateMapper {

    private val POSE_HEAD_INDICES = intArrayOf(0, 2, 5, 7, 8)
    private const val POSE_LEFT_SHOULDER = 11
    private const val POSE_RIGHT_SHOULDER = 12
    private const val POSE_LEFT_ELBOW = 13
    private const val POSE_RIGHT_ELBOW = 14
    private const val POSE_LEFT_WRIST = 15
    private const val POSE_RIGHT_WRIST = 16
    private const val POSE_LEFT_PINKY = 17
    private const val POSE_RIGHT_PINKY = 18
    private const val POSE_LEFT_INDEX = 19
    private const val POSE_RIGHT_INDEX = 20
    private const val POSE_LEFT_THUMB = 21
    private const val POSE_RIGHT_THUMB = 22

    private const val MIN_POSE_VISIBILITY = 0.65f
    private const val MIN_POSE_PRESENCE = 0.65f
    private const val MIN_ARM_VISIBILITY = 0.70f
    private const val MIN_ARM_PRESENCE = 0.70f

    /**
     * Converts normalized coordinates returned by MediaPipe from an unrotated raw input buffer
     * (with `ImageProcessingOptions.setRotationDegrees(rotationDegrees)`) into upright
     * preview-oriented [0, 1] coordinates, applying horizontal mirroring for front camera.
     */
    fun rawToUprightPreview(
        rawX: Float,
        rawY: Float,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): NormalizedPoint {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        val ux: Float
        val uy: Float
        when (normRot) {
            90 -> {
                ux = 1f - rawY
                uy = rawX
            }
            180 -> {
                ux = 1f - rawX
                uy = 1f - rawY
            }
            270 -> {
                ux = rawY
                uy = 1f - rawX
            }
            else -> {
                ux = rawX
                uy = rawY
            }
        }
        val finalX = if (mirrorHorizontally) 1f - ux else ux
        return NormalizedPoint(finalX, uy)
    }

    /**
     * Computes a padded normalized bounding box around a set of upright face landmarks.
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
     */
    fun computePoseTarget(
        landmarks: List<PoseLandmarkInput>,
        id: Int = 0
    ): FaceDetectionData? {
        if (landmarks.isEmpty()) return null

        val leftShoulder = landmarks.getOrNull(POSE_LEFT_SHOULDER)?.takeIf {
            isHighConfidenceInBounds(it, MIN_POSE_VISIBILITY, MIN_POSE_PRESENCE, 0.02f, 0.98f)
        }
        val rightShoulder = landmarks.getOrNull(POSE_RIGHT_SHOULDER)?.takeIf {
            isHighConfidenceInBounds(it, MIN_POSE_VISIBILITY, MIN_POSE_PRESENCE, 0.02f, 0.98f)
        }
        val shoulderSpan = if (leftShoulder != null && rightShoulder != null) {
            hypot(leftShoulder.x - rightShoulder.x, leftShoulder.y - rightShoulder.y)
        } else {
            null
        }

        val visibleHead = buildList {
            for (idx in POSE_HEAD_INDICES) {
                val lm = landmarks.getOrNull(idx)
                if (lm != null && isHighConfidenceInBounds(lm, MIN_POSE_VISIBILITY, MIN_POSE_PRESENCE, 0.02f, 0.98f)) {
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
     * Extracts glove-friendly wrist/forearm fallback targets from Pose arm landmarks:
     * - Pose Left arm: elbow 13 -> wrist 15 -> pinky/index/thumb (17, 19, 21)
     * - Pose Right arm: elbow 14 -> wrist 16 -> pinky/index/thumb (18, 20, 22)
     */
    fun extractPoseArmFallbacks(
        landmarks: List<PoseLandmarkInput>,
        poseInputIsMirrored: Boolean
    ): List<HandDetectionData> {
        if (landmarks.size < 23) return emptyList()

        val result = ArrayList<HandDetectionData>(2)

        fun buildArm(
            rawSide: String,
            shoulderIdx: Int,
            elbowIdx: Int,
            wristIdx: Int,
            tipIndices: IntArray
        ) {
            val shoulderLm = landmarks[shoulderIdx]
            val elbowLm = landmarks[elbowIdx]
            val wristLm = landmarks[wristIdx]

            // Strictly require shoulder, elbow, and wrist ALL visible, present (>=0.70), and inside frame
            if (!isHighConfidenceInBounds(shoulderLm, MIN_ARM_VISIBILITY, MIN_ARM_PRESENCE, 0.03f, 0.97f)) return
            if (!isHighConfidenceInBounds(elbowLm, MIN_ARM_VISIBILITY, MIN_ARM_PRESENCE, 0.03f, 0.97f)) return
            if (!isHighConfidenceInBounds(wristLm, MIN_ARM_VISIBILITY, MIN_ARM_PRESENCE, 0.03f, 0.97f)) return

            val wristPt = HandLandmarkPoint(
                x = wristLm.x.coerceIn(0f, 1f),
                y = wristLm.y.coerceIn(0f, 1f)
            )
            val elbowPt = HandLandmarkPoint(
                x = elbowLm.x.coerceIn(0f, 1f),
                y = elbowLm.y.coerceIn(0f, 1f)
            )

            val visibleTips = buildList {
                for (idx in tipIndices) {
                    val lm = landmarks[idx]
                    if (isHighConfidenceInBounds(lm, MIN_ARM_VISIBILITY, MIN_ARM_PRESENCE, 0.02f, 0.98f)) {
                        add(lm)
                    }
                }
            }
            val palmPt = if (visibleTips.isNotEmpty()) {
                val avgX = visibleTips.sumOf { it.x.toDouble() }.toFloat() / visibleTips.size
                val avgY = visibleTips.sumOf { it.y.toDouble() }.toFloat() / visibleTips.size
                HandLandmarkPoint(x = avgX.coerceIn(0f, 1f), y = avgY.coerceIn(0f, 1f))
            } else {
                val dx = wristPt.x - elbowPt.x
                val dy = wristPt.y - elbowPt.y
                HandLandmarkPoint(
                    x = (wristPt.x + dx * 0.25f).coerceIn(0f, 1f),
                    y = (wristPt.y + dy * 0.25f).coerceIn(0f, 1f)
                )
            }

            val handedness = HandFingerAnalyzer.resolveHandedness(
                rawCategoryName = rawSide,
                isMirrored = poseInputIsMirrored
            )

            result.add(
                HandDetectionData(
                    handIndex = result.size,
                    handedness = handedness,
                    confidence = minOf(shoulderLm.visibility, elbowLm.visibility, wristLm.visibility),
                    landmarks = emptyList(),
                    boneConnections = emptyList(),
                    fingers = FingerStates(),
                    raisedFingerCount = 0,
                    trackingSource = TrackingSource.WRIST_FALLBACK,
                    elbowPoint = elbowPt,
                    wristPoint = wristPt,
                    palmPointerPoint = palmPt
                )
            )
        }

        buildArm("Left", POSE_LEFT_SHOULDER, POSE_LEFT_ELBOW, POSE_LEFT_WRIST, intArrayOf(POSE_LEFT_PINKY, POSE_LEFT_INDEX, POSE_LEFT_THUMB))
        buildArm("Right", POSE_RIGHT_SHOULDER, POSE_RIGHT_ELBOW, POSE_RIGHT_WRIST, intArrayOf(POSE_RIGHT_PINKY, POSE_RIGHT_INDEX, POSE_RIGHT_THUMB))
        return result
    }

    /**
     * Rejects false-positive Pose wrist/forearm fallbacks whose wrist, palm, or forearm segment
     * intersects the expanded face bounding box when 0 real skeleton hands exist.
     */
    fun filterPoseArmFallbacksOutsideFace(
        armFallbacks: List<HandDetectionData>,
        faceBox: NormalizedRect?,
        skeletonHandsCount: Int
    ): List<HandDetectionData> {
        if (armFallbacks.isEmpty() || faceBox == null || skeletonHandsCount > 0) {
            return armFallbacks
        }
        val expanded = expandRect(faceBox, 0.10f)
        return armFallbacks.filter { arm ->
            val wrist = arm.wristPoint ?: return@filter false
            val palm = arm.palmPointerPoint ?: wrist
            val elbow = arm.elbowPoint ?: wrist
            val pointInside = pointInRect(wrist.x, wrist.y, expanded) || pointInRect(palm.x, palm.y, expanded)
            val segmentCrosses = segmentIntersectsRect(elbow.x, elbow.y, wrist.x, wrist.y, expanded) ||
                segmentIntersectsRect(wrist.x, wrist.y, palm.x, palm.y, expanded)
            !pointInside && !segmentCrosses
        }
    }

    /**
     * Rejects false-positive face-skin hand detections inside [faceBox]:
     * 1) Any detection with confidence < 0.55 whose centroid or wrist sits inside [faceBox].
     * 2) Any miniature multi-landmark skeleton (even if MediaPipe handedness score is high) whose
     *    wrist & >= 65% of landmarks lie inside [faceBox] with bounding area <= 80% of [faceBox],
     *    preventing false skeletons hallucinated across nose/lips/cheeks.
     */
    fun filterFalseFaceSkinHands(
        hands: List<HandDetectionData>,
        faceBox: NormalizedRect?
    ): List<HandDetectionData> {
        if (hands.isEmpty() || faceBox == null) return hands
        val faceArea = faceBox.areaRatio.coerceAtLeast(1e-4f)
        return hands.filter { hand ->
            if (hand.trackingSource != TrackingSource.HAND_SKELETON) return@filter true
            val lms = hand.landmarks
            if (lms.isEmpty()) return@filter true
            val centroidX = lms.sumOf { it.x.toDouble() }.toFloat() / lms.size
            val centroidY = lms.sumOf { it.y.toDouble() }.toFloat() / lms.size
            val wrist = lms.first()
            val wristInFace = pointInRect(wrist.x, wrist.y, faceBox)
            val centroidInFace = pointInRect(centroidX, centroidY, faceBox)
            if (hand.confidence < 0.55f && (centroidInFace || wristInFace)) {
                return@filter false
            }
            if (lms.size >= 5 && wristInFace && centroidInFace) {
                var minX = 1f
                var minY = 1f
                var maxX = 0f
                var maxY = 0f
                var insideCount = 0
                for (lm in lms) {
                    if (lm.x < minX) minX = lm.x
                    if (lm.y < minY) minY = lm.y
                    if (lm.x > maxX) maxX = lm.x
                    if (lm.y > maxY) maxY = lm.y
                    if (pointInRect(lm.x, lm.y, faceBox)) insideCount++
                }
                val insideFraction = insideCount.toFloat() / lms.size.toFloat()
                val handArea = ((maxX - minX).coerceAtLeast(0f)) * ((maxY - minY).coerceAtLeast(0f))
                if (insideFraction >= 0.65f && handArea <= faceArea * 0.80f) {
                    return@filter false
                }
            }
            true
        }
    }

    private fun isHighConfidenceInBounds(
        lm: PoseLandmarkInput,
        minVis: Float,
        minPres: Float,
        minBound: Float,
        maxBound: Float
    ): Boolean {
        return lm.visibility >= minVis &&
            lm.presence >= minPres &&
            lm.x in minBound..maxBound &&
            lm.y in minBound..maxBound
    }

    private fun expandRect(rect: NormalizedRect, ratio: Float): NormalizedRect {
        val px = rect.width * ratio
        val py = rect.height * ratio
        return NormalizedRect(
            left = (rect.left - px).coerceIn(0f, 1f),
            top = (rect.top - py).coerceIn(0f, 1f),
            right = (rect.right + px).coerceIn(0f, 1f),
            bottom = (rect.bottom + py).coerceIn(0f, 1f)
        )
    }

    private fun pointInRect(x: Float, y: Float, rect: NormalizedRect): Boolean {
        return x in rect.left..rect.right && y in rect.top..rect.bottom
    }

    private fun segmentIntersectsRect(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        rect: NormalizedRect
    ): Boolean {
        // Sample along the forearm segment plus endpoints (exact, fast for 2 arms)
        val steps = 8
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val sx = x1 + (x2 - x1) * t
            val sy = y1 + (y2 - y1) * t
            if (pointInRect(sx, sy, rect)) return true
        }
        return false
    }

    /**
     * Merges full 21-landmark [HandDetectionData] from HandLandmarker with Pose wrist fallbacks
     * when fewer than 2 hands are locked (e.g., wearing gloves or rapid motion).
     */
    fun mergeHandsWithWristFallback(
        skeletonHands: List<HandDetectionData>,
        poseFallbacks: List<HandDetectionData>
    ): List<HandDetectionData> {
        if (skeletonHands.size >= 2 || poseFallbacks.isEmpty()) {
            return skeletonHands
        }
        val merged = ArrayList<HandDetectionData>(2)
        merged.addAll(skeletonHands)

        for (fallback in poseFallbacks) {
            if (merged.size >= 2) break
            val hasSameSide = merged.any { existing ->
                existing.handedness != Handedness.UNKNOWN && existing.handedness == fallback.handedness
            }
            val anchor = fallback.palmPointerPoint ?: fallback.wristPoint
            val overlapsExisting = anchor != null && merged.any { existing ->
                val wrist = existing.wristPoint ?: existing.landmarks.firstOrNull()
                wrist != null && hypot(wrist.x - anchor.x, wrist.y - anchor.y) < 0.16f
            }
            if (!hasSameSide && !overlapsExisting) {
                merged.add(fallback.copy(handIndex = merged.size))
            }
        }
        return merged
    }

    /**
     * Computes an upright pixel crop region centered around a wrist/palm anchor for contrast-enhanced ROI retry.
     */
    fun computeWristRoiCropRect(
        anchor: NormalizedPoint,
        frameWidth: Int,
        frameHeight: Int,
        roiFractionOfWidth: Float = 0.28f
    ): PixelCropRect? {
        if (frameWidth <= 0 || frameHeight <= 0) return null
        val size = (frameWidth * roiFractionOfWidth).toInt().coerceIn(96, min(frameWidth, frameHeight))
        val cx = (anchor.x * frameWidth).toInt()
        val cy = (anchor.y * frameHeight).toInt()
        val half = size / 2
        val left = (cx - half).coerceIn(0, (frameWidth - size).coerceAtLeast(0))
        val top = (cy - half).coerceIn(0, (frameHeight - size).coerceAtLeast(0))
        val right = (left + size).coerceAtMost(frameWidth)
        val bottom = (top + size).coerceAtMost(frameHeight)
        if (right <= left || bottom <= top) return null
        return PixelCropRect(left, top, right, bottom)
    }

    fun mapRoiPointToFrame(
        roiX: Float,
        roiY: Float,
        crop: PixelCropRect,
        frameWidth: Int,
        frameHeight: Int
    ): NormalizedPoint {
        val x = ((crop.left + roiX * crop.width) / frameWidth.toFloat()).coerceIn(0f, 1f)
        val y = ((crop.top + roiY * crop.height) / frameHeight.toFloat()).coerceIn(0f, 1f)
        return NormalizedPoint(x, y)
    }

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

        if (previewWidth > 0 && previewHeight > 0) {
            val frameAspect = frameWidth.toFloat() / frameHeight.toFloat()
            val previewAspect = previewWidth.toFloat() / previewHeight.toFloat()
            if (abs(frameAspect - previewAspect) > 0.02f) {
                val cropScaleX = if (previewAspect > frameAspect) 1f else previewAspect / frameAspect
                val cropScaleY = if (previewAspect > frameAspect) frameAspect / previewAspect else 1f
                val adjustedX = (point.x - 0.5f) / cropScaleX + 0.5f
                val adjustedY = (point.y - 0.5f) / cropScaleY + 0.5f
                return projectToView(
                    adjustedX,
                    adjustedY,
                    previewWidth.toFloat(),
                    previewHeight.toFloat(),
                    viewWidth,
                    viewHeight,
                    fillCenter
                )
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
