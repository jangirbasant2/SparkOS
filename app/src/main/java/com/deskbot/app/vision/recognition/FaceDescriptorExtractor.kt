package com.deskbot.app.vision.recognition

import com.deskbot.app.vision.NormalizedPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 3D landmark input decoupled from MediaPipe Java classes for unit testing.
 */
data class FaceLandmark3D(
    val x: Float,
    val y: Float,
    val z: Float = 0f
)

/**
 * Extracts a scale-, translation-, and roll-invariant 24-dimensional rigid facial
 * geometric descriptor from MediaPipe's 478 face landmarks (normalized by inter-ocular distance).
 */
object FaceDescriptorExtractor {

    const val DESCRIPTOR_SIZE = 24
    const val MATCH_THRESHOLD = 0.68f
    private const val MAX_YAW_ASYMMETRY = 0.25f

    // Rigid facial anchor indices from MediaPipe 478 FaceMesh
    private const val FOREHEAD_TOP = 10
    private const val NASAL_ROOT = 168
    private const val NASAL_BRIDGE = 6
    private const val NOSE_TIP = 1
    private const val SUBNASALE = 94
    private const val LEFT_NOSE_WING = 98
    private const val RIGHT_NOSE_WING = 327
    private const val LEFT_EYE_OUTER = 33
    private const val LEFT_EYE_INNER = 133
    private const val RIGHT_EYE_INNER = 362
    private const val RIGHT_EYE_OUTER = 263
    private const val LEFT_BROW_MID = 105
    private const val RIGHT_BROW_MID = 334
    private const val LEFT_CHEEK = 234
    private const val RIGHT_CHEEK = 454
    private const val LEFT_CHEEK_UPPER = 123
    private const val RIGHT_CHEEK_UPPER = 352
    private const val LEFT_JAW = 172
    private const val RIGHT_JAW = 397
    private const val CHIN_TIP = 152

    // Canonical baseline ratios (in inter-ocular distance units) for centered cosine discrimination
    private val CANONICAL_BASELINE = floatArrayOf(
        0.44f, 0.44f, 0.72f, 0.56f, 0.85f, 0.82f, 0.82f, 2.15f,
        1.85f, 1.65f, 0.78f, 1.85f, 1.05f, 0.65f, 0.65f, 1.38f,
        1.38f, 1.25f, 1.25f, 0.92f, 0.28f, 0.28f, -0.32f, 0.45f
    )

    data class ExtractionResult(
        val descriptor: FloatArray,
        val isFrontFacing: Boolean,
        val yawAsymmetry: Float
    )

    fun extract(landmarks: List<FaceLandmark3D>): ExtractionResult? {
        if (landmarks.size < 468) return null

        val eyeLeftOuter = landmarks[LEFT_EYE_OUTER]
        val eyeLeftInner = landmarks[LEFT_EYE_INNER]
        val eyeRightInner = landmarks[RIGHT_EYE_INNER]
        val eyeRightOuter = landmarks[RIGHT_EYE_OUTER]

        val eyeL = midpoint(eyeLeftOuter, eyeLeftInner)
        val eyeR = midpoint(eyeRightInner, eyeRightOuter)
        val iod = dist2D(eyeL, eyeR)
        if (iod < 0.02f) return null

        val nasalRoot = landmarks[NASAL_ROOT]
        val nasalBridge = landmarks[NASAL_BRIDGE]
        val noseTip = landmarks[NOSE_TIP]
        val subnasale = landmarks[SUBNASALE]
        val noseWingL = landmarks[LEFT_NOSE_WING]
        val noseWingR = landmarks[RIGHT_NOSE_WING]
        val cheekL = landmarks[LEFT_CHEEK]
        val cheekR = landmarks[RIGHT_CHEEK]
        val cheekUpperL = landmarks[LEFT_CHEEK_UPPER]
        val cheekUpperR = landmarks[RIGHT_CHEEK_UPPER]
        val jawL = landmarks[LEFT_JAW]
        val jawR = landmarks[RIGHT_JAW]
        val browL = landmarks[LEFT_BROW_MID]
        val browR = landmarks[RIGHT_BROW_MID]
        val forehead = landmarks[FOREHEAD_TOP]
        val chin = landmarks[CHIN_TIP]

        // Front-facing yaw symmetry check using rigid bridge-to-cheek distances
        val dLeftCheek = dist2D(nasalBridge, cheekL)
        val dRightCheek = dist2D(nasalBridge, cheekR)
        val yawAsymmetry = abs(dLeftCheek - dRightCheek) / (dLeftCheek + dRightCheek).coerceAtLeast(1e-4f)
        val isFrontFacing = yawAsymmetry <= MAX_YAW_ASYMMETRY

        val vec = floatArrayOf(
            dist2D(eyeLeftOuter, eyeLeftInner) / iod,
            dist2D(eyeRightInner, eyeRightOuter) / iod,
            dist2D(nasalRoot, noseTip) / iod,
            dist2D(noseWingL, noseWingR) / iod,
            dist2D(nasalRoot, subnasale) / iod,
            dist2D(eyeL, noseTip) / iod,
            dist2D(eyeR, noseTip) / iod,
            dist2D(cheekL, cheekR) / iod,
            dist2D(cheekUpperL, cheekUpperR) / iod,
            dist2D(jawL, jawR) / iod,
            dist2D(forehead, nasalRoot) / iod,
            dist2D(nasalRoot, chin) / iod,
            dist2D(subnasale, chin) / iod,
            dist2D(eyeL, cheekL) / iod,
            dist2D(eyeR, cheekR) / iod,
            dist2D(eyeL, jawL) / iod,
            dist2D(eyeR, jawR) / iod,
            dist2D(noseTip, jawL) / iod,
            dist2D(noseTip, jawR) / iod,
            dist2D(browL, browR) / iod,
            dist2D(browL, eyeL) / iod,
            dist2D(browR, eyeR) / iod,
            ((noseTip.z - nasalRoot.z) / iod).coerceIn(-1.5f, 1.5f),
            (((cheekL.z + cheekR.z) * 0.5f - nasalRoot.z) / iod).coerceIn(-1.5f, 1.5f)
        )

        return ExtractionResult(
            descriptor = vec,
            isFrontFacing = isFrontFacing,
            yawAsymmetry = yawAsymmetry
        )
    }

    /**
     * Computes similarity in [0.0, 1.0] combining normalized Euclidean closeness and
     * centered cosine similarity so different facial geometries separate cleanly.
     */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != DESCRIPTOR_SIZE || b.size != DESCRIPTOR_SIZE) return 0f

        var sqDiffSum = 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f

        for (i in 0 until DESCRIPTOR_SIZE) {
            val diff = a[i] - b[i]
            sqDiffSum += diff * diff

            val ca = a[i] - CANONICAL_BASELINE[i]
            val cb = b[i] - CANONICAL_BASELINE[i]
            dot += ca * cb
            normA += ca * ca
            normB += cb * cb
        }

        val rmsDist = sqrt(sqDiffSum / DESCRIPTOR_SIZE.toFloat())
        val distScore = (1f - (rmsDist / 0.28f)).coerceIn(0f, 1f)

        val denom = sqrt(normA) * sqrt(normB)
        val cosScore = if (denom > 1e-5f) {
            ((dot / denom + 1f) * 0.5f).coerceIn(0f, 1f)
        } else {
            distScore
        }

        return (distScore * 0.65f + cosScore * 0.35f).coerceIn(0f, 1f)
    }

    fun averageDescriptors(samples: List<FloatArray>): FloatArray {
        val out = FloatArray(DESCRIPTOR_SIZE)
        if (samples.isEmpty()) return out
        for (s in samples) {
            if (s.size == DESCRIPTOR_SIZE) {
                for (i in 0 until DESCRIPTOR_SIZE) out[i] += s[i]
            }
        }
        val n = samples.size.toFloat()
        for (i in 0 until DESCRIPTOR_SIZE) out[i] /= n
        return out
    }

    private fun dist2D(a: FaceLandmark3D, b: FaceLandmark3D): Float {
        return hypot(a.x - b.x, a.y - b.y)
    }

    private fun midpoint(a: FaceLandmark3D, b: FaceLandmark3D): FaceLandmark3D {
        return FaceLandmark3D(
            x = (a.x + b.x) * 0.5f,
            y = (a.y + b.y) * 0.5f,
            z = (a.z + b.z) * 0.5f
        )
    }

    fun computeYawAsymmetry(leftEyeOuter: NormalizedPoint, rightEyeOuter: NormalizedPoint, noseBridge: NormalizedPoint): Float {
        val dL = hypot(noseBridge.x - leftEyeOuter.x, noseBridge.y - leftEyeOuter.y)
        val dR = hypot(noseBridge.x - rightEyeOuter.x, noseBridge.y - rightEyeOuter.y)
        return abs(dL - dR) / (dL + dR).coerceAtLeast(1e-4f)
    }
}
