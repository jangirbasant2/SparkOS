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
    fun `computeTelemetry maps extreme edges to -1 and +1`() {
        val topLeftFace = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0f, 0f, 0.2f, 0.2f),
            center = NormalizedPoint(0f, 0f)
        )
        val topLeftTelemetry = CoordinateMapper.computeTelemetry(topLeftFace, 1, 30f, 10L, 1L)
        assertEquals(-1f, topLeftTelemetry.offsetX, 1e-4f)
        assertEquals(-1f, topLeftTelemetry.offsetY, 1e-4f)

        val bottomRightFace = FaceDetectionData(
            id = 0,
            boundingBox = NormalizedRect(0.8f, 0.8f, 1f, 1f),
            center = NormalizedPoint(1f, 1f)
        )
        val bottomRightTelemetry = CoordinateMapper.computeTelemetry(bottomRightFace, 1, 30f, 10L, 2L)
        assertEquals(1f, bottomRightTelemetry.offsetX, 1e-4f)
        assertEquals(1f, bottomRightTelemetry.offsetY, 1e-4f)
    }

    @Test
    fun `computeTelemetry clears target when no faces detected`() {
        val telemetry = CoordinateMapper.computeTelemetry(null, 0, 28f, 12L, 50L)
        assertFalse(telemetry.hasActiveTarget)
        assertEquals(0f, telemetry.offsetX, 1e-4f)
        assertEquals(0f, telemetry.offsetY, 1e-4f)
        assertEquals(0f, telemetry.faceScale, 1e-4f)
    }

    @Test
    fun `selectPrimaryFaceIndex picks largest face area`() {
        val boxes = listOf(
            NormalizedRect(0.1f, 0.1f, 0.2f, 0.2f), // area 0.01
            NormalizedRect(0.3f, 0.2f, 0.7f, 0.8f), // area 0.24
            NormalizedRect(0.8f, 0.8f, 0.9f, 0.95f) // area 0.015
        )
        assertEquals(1, CoordinateMapper.selectPrimaryFaceIndex(boxes))
    }

    @Test
    fun `mapNormalizedPointToView preserves center and applies FILL_CENTER crop`() {
        // 16:9 frame (1280x720) mapped into 20:9 landscape screen (2400x1080)
        // scaleX = 2400/1280 = 1.875, scaleY = 1080/720 = 1.5 -> scale = 1.875
        // scaledWidth = 2400, scaledHeight = 1350 -> offsetY = -135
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

        val topEdge = CoordinateMapper.mapNormalizedPointToView(
            point = NormalizedPoint(0f, 0f),
            frameWidth = 1280,
            frameHeight = 720,
            viewWidth = 2400f,
            viewHeight = 1080f,
            fillCenter = true
        )
        assertEquals(0f, topEdge.x, 1e-3f)
        assertEquals(-135f, topEdge.y, 1e-3f)
    }
}
