package com.deskbot.app.vision.gestures

import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.HandLandmarkPoint
import com.deskbot.app.vision.Handedness
import com.deskbot.app.vision.TrackingSource
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Extracts a normalized, translation- and scale-invariant feature vector from 1 or 2 hands
 * (wrist-relative landmarks scaled by palm size + finger curl cosines).
 */
object GestureFeatureExtractor {

    private const val DIMS_PER_HAND = 45 // 20 wrist-relative (x, y) + 5 finger curl cosines

    fun extract(hands: List<HandDetectionData>): GestureFeatureVector? {
        val skeletonHands = hands.filter {
            it.trackingSource == TrackingSource.HAND_SKELETON && it.landmarks.size >= 21
        }
        if (skeletonHands.isEmpty()) return null

        val ordered = skeletonHands.sortedWith(
            compareBy<HandDetectionData>(
                {
                    when (it.handedness) {
                        Handedness.LEFT -> 0
                        Handedness.RIGHT -> 1
                        Handedness.UNKNOWN -> 2
                    }
                },
                { it.landmarks[0].x }
            )
        ).take(2)

        val handCount = ordered.size
        val extraTwoHandDims = if (handCount == 2) 3 else 0
        val vec = FloatArray(handCount * DIMS_PER_HAND + extraTwoHandDims)

        var offset = 0
        val palmScales = FloatArray(handCount)
        for (hIdx in ordered.indices) {
            val lms = ordered[hIdx].landmarks
            val wrist = lms[0]
            val palmScale = hypot(lms[9].x - wrist.x, lms[9].y - wrist.y).coerceAtLeast(0.03f)
            palmScales[hIdx] = palmScale

            for (i in 1 until 21) {
                vec[offset++] = (lms[i].x - wrist.x) / palmScale
                vec[offset++] = (lms[i].y - wrist.y) / palmScale
            }

            // 5 finger curl cosines (MCP->PIP vs PIP->TIP)
            vec[offset++] = jointCosine(lms[2], lms[3], lms[4])
            vec[offset++] = jointCosine(lms[5], lms[6], lms[8])
            vec[offset++] = jointCosine(lms[9], lms[10], lms[12])
            vec[offset++] = jointCosine(lms[13], lms[14], lms[16])
            vec[offset++] = jointCosine(lms[17], lms[18], lms[20])
        }

        if (handCount == 2) {
            val avgPalm = ((palmScales[0] + palmScales[1]) * 0.5f).coerceAtLeast(0.03f)
            val w1 = ordered[0].landmarks[0]
            val w2 = ordered[1].landmarks[0]
            val idx1 = ordered[0].landmarks[8]
            val idx2 = ordered[1].landmarks[8]
            vec[offset++] = (w2.x - w1.x) / avgPalm
            vec[offset++] = (w2.y - w1.y) / avgPalm
            vec[offset] = hypot(idx2.x - idx1.x, idx2.y - idx1.y) / avgPalm
        }

        l2NormalizeInPlace(vec)
        return GestureFeatureVector(handCount = handCount, values = vec)
    }

    private fun jointCosine(a: HandLandmarkPoint, b: HandLandmarkPoint, c: HandLandmarkPoint): Float {
        val v1x = b.x - a.x
        val v1y = b.y - a.y
        val v2x = c.x - b.x
        val v2y = c.y - b.y
        val m1 = hypot(v1x, v1y)
        val m2 = hypot(v2x, v2y)
        if (m1 < 1e-5f || m2 < 1e-5f) return 0f
        return ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1f, 1f)
    }

    private fun l2NormalizeInPlace(vec: FloatArray) {
        var sq = 0f
        for (v in vec) sq += v * v
        val norm = sqrt(sq)
        if (norm > 1e-5f) {
            for (i in vec.indices) vec[i] /= norm
        }
    }
}
