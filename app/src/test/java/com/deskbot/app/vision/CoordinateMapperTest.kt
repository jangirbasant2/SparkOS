package com.deskbot.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateMapperTest {

    @Test
    fun `computeFaceBoundingBox returns null for empty landmarks`() {
        assertNull(CoordinateMapper.computeFaceBoundingBox(emptyList()))
    }

    @Test
    fun `computeFaceBoundingBox adds padding and clamps to unit bounds`() {
        val landmarks = listOf(
            NormalizedPoint(0.2f, 0.3f),
            NormalizedPoint(0.6f, 0.7f)
        )
        val box = CoordinateMapper.computeFaceBoundingBox(landmarks)
        assertNotNull(box)
        box!!
        assertTrue(box.left < 0.2f && box.left >= 0f)
        assertTrue(box.top < 0.3f && box.top >= 0f)
        assertTrue(box.right > 0.6f && box.right <= 1f)
        assertTrue(box.bottom > 0.7f && box.bottom <= 1f)
    }

    @Test
    fun `computePoseTarget extracts head center from head landmarks when visible`() {
        val landmarks = MutableList(15) { PoseLandmarkInput(0.5f, 0.5f, 0.0f) }
        landmarks[0] = PoseLandmarkInput(0.30f, 0.25f, 0.9f) // nose
        landmarks[2] = PoseLandmarkInput(0.28f, 0.22f, 0.9f) // left eye
        landmarks[5] = PoseLandmarkInput(0.32f, 0.22f, 0.9f) // right eye
        landmarks[11] = PoseLandmarkInput(0.20f, 0.45f, 0.9f)
        landmarks[12] = PoseLandmarkInput(0.40f, 0.45f, 0.9f)

        val target = CoordinateMapper.computePoseTarget(landmarks)
        assertNotNull(target)
        target!!
        assertTrue(target.isPoseFallback)
        assertEquals(0.30f, target.center.x, 0.02f)
        assertEquals(0.23f, target.center.y, 0.02f)
    }

    @Test
    fun `computePoseTarget shifts upward from shoulders when back is turned`() {
        val landmarks = MutableList(15) { PoseLandmarkInput(0.5f, 0.5f, 0.1f) } // low head visibility
        landmarks[11] = PoseLandmarkInput(0.60f, 0.60f, 0.9f) // left shoulder
        landmarks[12] = PoseLandmarkInput(0.80f, 0.60f, 0.9f) // right shoulder (span = 0.20)

        val target = CoordinateMapper.computePoseTarget(landmarks)
        assertNotNull(target)
        target!!
        assertTrue(target.isPoseFallback)
        assertEquals(0.70f, target.center.x, 0.01f)
        assertTrue(target.center.y < 0.60f) // shifted upward toward head
    }

    @Test
    fun `selectBestTargetIndex prioritizes closest candidate to previous center`() {
        val leftPerson = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0.10f, 0.20f, 0.20f, 0.40f),
            center = NormalizedPoint(0.15f, 0.30f)
        )
        val rightPerson = FaceDetectionData(
            id = 1,
            boundingBox = NormalizedRect(0.65f, 0.15f, 0.95f, 0.65f),
            center = NormalizedPoint(0.80f, 0.40f)
        )
        // Fresh acquisition -> larger/centered wins (rightPerson has much larger area)
        assertEquals(1, CoordinateMapper.selectBestTargetIndex(listOf(leftPerson, rightPerson), null))
        // Tracked previously near leftPerson -> sticks to leftPerson
        assertEquals(0, CoordinateMapper.selectBestTargetIndex(listOf(leftPerson, rightPerson), NormalizedPoint(0.17f, 0.31f)))
    }

    @Test
    fun `tracking smoother applies velocity-adaptive smoothing and holds 400ms dropout`() {
        val smoother = TrackingSmoother(minAlpha = 0.35f, maxAlpha = 0.90f, dropoutHoldMs = 400L)
        val first = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0.4f, 0.4f, 0.6f, 0.6f),
            center = NormalizedPoint(0.5f, 0.5f)
        )
        val (_, t1) = smoother.updateWithTarget(first, TrackingMode.FACE, 1, 0, 25f, 15L, 1000L)
        assertEquals(0f, t1.offsetX, 1e-4f)
        assertEquals(TrackingMode.FACE, t1.trackingMode)

        // Sudden fast jump in raw center to 1.0 (0.5 in 40ms -> speed 12.5/s -> maxAlpha 0.90 snaps cleanly)
        val second = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0.8f, 0.4f, 1.0f, 0.6f),
            center = NormalizedPoint(1.0f, 0.5f),
            isPoseFallback = true
        )
        val (_, t2) = smoother.updateWithTarget(second, TrackingMode.FULL_ROOM, 0, 1, 25f, 15L, 1040L)
        assertEquals(0.90f, t2.offsetX, 1e-4f)
        assertEquals(TrackingMode.FULL_ROOM, t2.trackingMode)

        // Brief dropout at +250ms (<= 400ms): holds target smoothly
        val (heldTarget, tHold) = smoother.updateWithNoDetection(second, 25f, 10L, 1290L)
        assertNotNull(heldTarget)
        assertTrue(tHold.hasActiveTarget)
        assertTrue(tHold.isHoldActive)
        assertEquals(0.90f, tHold.offsetX, 1e-4f)

        // Long dropout at +500ms (> 400ms): resets to SEARCHING
        val (clearedTarget, tLost) = smoother.updateWithNoDetection(second, 25f, 10L, 1541L)
        assertNull(clearedTarget)
        assertFalse(tLost.hasActiveTarget)
        assertEquals(TrackingMode.SEARCHING, tLost.trackingMode)
    }

    @Test
    fun `rawToUprightPreview handles rotations and front camera mirroring`() {
        val rot0Mirror = CoordinateMapper.rawToUprightPreview(0.2f, 0.3f, 0, mirrorHorizontally = true)
        assertEquals(0.8f, rot0Mirror.x, 1e-4f)
        assertEquals(0.3f, rot0Mirror.y, 1e-4f)

        val rot90 = CoordinateMapper.rawToUprightPreview(0.2f, 0.1f, 90, mirrorHorizontally = false)
        assertEquals(0.9f, rot90.x, 1e-4f)
        assertEquals(0.2f, rot90.y, 1e-4f)

        val rot180Mirror = CoordinateMapper.rawToUprightPreview(0.2f, 0.3f, 180, mirrorHorizontally = true)
        assertEquals(0.2f, rot180Mirror.x, 1e-4f)
        assertEquals(0.7f, rot180Mirror.y, 1e-4f)
    }

    @Test
    fun `extractPoseArmFallbacks and mergeHandsWithWristFallback track gloved hands`() {
        val poseLandmarks = MutableList(23) { PoseLandmarkInput(0.5f, 0.5f, 0.0f) }
        poseLandmarks[11] = PoseLandmarkInput(0.18f, 0.45f, 0.9f, presence = 0.9f) // left shoulder
        poseLandmarks[13] = PoseLandmarkInput(0.25f, 0.70f, 0.9f, presence = 0.9f) // left elbow
        poseLandmarks[15] = PoseLandmarkInput(0.30f, 0.50f, 0.9f, presence = 0.9f) // left wrist
        poseLandmarks[19] = PoseLandmarkInput(0.32f, 0.42f, 0.8f, presence = 0.8f) // left index

        val fallbacks = CoordinateMapper.extractPoseArmFallbacks(poseLandmarks, poseInputIsMirrored = false)
        assertEquals(1, fallbacks.size)
        assertEquals(Handedness.LEFT, fallbacks[0].handedness)
        assertEquals(TrackingSource.WRIST_FALLBACK, fallbacks[0].trackingSource)

        val merged = CoordinateMapper.mergeHandsWithWristFallback(emptyList(), fallbacks)
        assertEquals(1, merged.size)
        assertEquals(TrackingSource.WRIST_FALLBACK, merged[0].trackingSource)
    }

    @Test
    fun `computeTelemetry returns centered zero offsets when face is centered`() {
        val face = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0.4f, 0.3f, 0.6f, 0.7f),
            center = NormalizedPoint(0.5f, 0.5f)
        )
        val telemetry = CoordinateMapper.computeTelemetry(
            primaryFace = face,
            faceCount = 1,
            fps = 29.8f,
            inferenceLatencyMs = 14L,
            timestampMs = 100L
        )
        assertTrue(telemetry.hasActiveTarget)
        assertEquals(0f, telemetry.offsetX, 1e-4f)
        assertEquals(0f, telemetry.offsetY, 1e-4f)
        assertEquals(0.08f, telemetry.faceScale, 1e-4f)
        assertEquals(1, telemetry.faceCount)
    }

    @Test
    fun `mapNormalizedPointToView preserves center and applies FILL_CENTER crop`() {
        val center = CoordinateMapper.mapNormalizedPointToView(
            point = NormalizedPoint(0.5f, 0.5f),
            frameWidth = 1280,
            frameHeight = 720,
            viewWidth = 2400f,
            viewHeight = 1080f,
            fillCenter = true
        )
        assertEquals(1200f, center.x, 1e-3f)
        assertEquals(540f, center.y, 1e-3f)

        val rightEdge = CoordinateMapper.mapNormalizedPointToView(
            point = NormalizedPoint(1f, 0.5f),
            frameWidth = 1280,
            frameHeight = 720,
            viewWidth = 2400f,
            viewHeight = 1080f,
            fillCenter = true
        )
        assertEquals(2400f, rightEdge.x, 1e-3f)
        assertEquals(540f, rightEdge.y, 1e-3f)
    }
}
