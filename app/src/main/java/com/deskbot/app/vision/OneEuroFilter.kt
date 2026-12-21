package com.deskbot.app.vision

import kotlin.math.PI
import kotlin.math.abs

/**
 * Lightweight 1D One Euro Filter (Casiez et al.) for velocity-adaptive smoothing:
 * - Low jitter (`alpha` ~ 0.35) when holding steady
 * - Instant snap (`alpha` -> 0.90+) during rapid motion with zero rubber-banding lag
 */
class OneEuroFilter1D(
    private val minCutoff: Float = 1.6f,
    private val beta: Float = 10.0f,
    private val dCutoff: Float = 1.0f
) {
    private var initialized = false
    private var prevValue = 0f
    private var prevFilteredDerivative = 0f
    private var prevTimestampMs = 0L

    fun filter(rawValue: Float, timestampMs: Long): Float {
        if (!initialized || (timestampMs - prevTimestampMs) > RESET_GAP_MS) {
            initialized = true
            prevValue = rawValue
            prevFilteredDerivative = 0f
            prevTimestampMs = timestampMs
            return rawValue
        }

        val dtSec = ((timestampMs - prevTimestampMs).coerceAtLeast(1L)) / 1000f
        prevTimestampMs = timestampMs

        val rawDerivative = (rawValue - prevValue) / dtSec
        val alphaD = smoothingAlpha(dtSec, dCutoff)
        val filteredDerivative = exponentialSmooth(rawDerivative, prevFilteredDerivative, alphaD)
        prevFilteredDerivative = filteredDerivative

        val cutoff = minCutoff + beta * abs(filteredDerivative)
        val alpha = smoothingAlpha(dtSec, cutoff)
        val filtered = exponentialSmooth(rawValue, prevValue, alpha)
        prevValue = filtered
        return filtered
    }

    fun reset() {
        initialized = false
        prevValue = 0f
        prevFilteredDerivative = 0f
        prevTimestampMs = 0L
    }

    private fun smoothingAlpha(dtSec: Float, cutoffHz: Float): Float {
        val safeCutoff = cutoffHz.coerceAtLeast(0.05f)
        val tau = 1f / (2f * PI.toFloat() * safeCutoff)
        return (1f / (1f + tau / dtSec)).coerceIn(0.15f, 0.98f)
    }

    private fun exponentialSmooth(current: Float, previous: Float, alpha: Float): Float {
        return previous + alpha * (current - previous)
    }

    companion object {
        private const val RESET_GAP_MS = 350L
    }
}

/**
 * 2D One Euro Filter for normalized `(x, y)` coordinates.
 */
class OneEuroPointFilter(
    minCutoff: Float = 1.6f,
    beta: Float = 10.0f,
    dCutoff: Float = 1.0f
) {
    private val filterX = OneEuroFilter1D(minCutoff, beta, dCutoff)
    private val filterY = OneEuroFilter1D(minCutoff, beta, dCutoff)

    fun filter(x: Float, y: Float, timestampMs: Long): NormalizedPoint {
        return NormalizedPoint(
            x = filterX.filter(x, timestampMs).coerceIn(0f, 1f),
            y = filterY.filter(y, timestampMs).coerceIn(0f, 1f)
        )
    }

    fun reset() {
        filterX.reset()
        filterY.reset()
    }
}

/**
 * Per-hand One Euro Filter manager keyed by [Handedness] slot (`LEFT`, `RIGHT`, `UNKNOWN`),
 * automatically resetting slots when a hand leaves view so re-entry snaps immediately.
 */
class OneEuroHandFilter {

    private class HandSlotFilter {
        val landmarks = Array(21) { OneEuroPointFilter(minCutoff = 1.8f, beta = 12.0f) }
        val elbow = OneEuroPointFilter(minCutoff = 1.8f, beta = 12.0f)
        val wrist = OneEuroPointFilter(minCutoff = 1.8f, beta = 12.0f)
        val palmPointer = OneEuroPointFilter(minCutoff = 1.8f, beta = 12.0f)
        var lastSeenMs: Long = 0L

        fun reset() {
            for (f in landmarks) f.reset()
            elbow.reset()
            wrist.reset()
            palmPointer.reset()
            lastSeenMs = 0L
        }
    }

    private val slots = mapOf(
        Handedness.LEFT to HandSlotFilter(),
        Handedness.RIGHT to HandSlotFilter(),
        Handedness.UNKNOWN to HandSlotFilter()
    )

    fun smooth(hands: List<HandDetectionData>, nowMs: Long): List<HandDetectionData> {
        // Reset slots absent for > 320ms so next entry snaps cleanly
        val seenThisFrame = HashSet<Handedness>(hands.size)
        val smoothedHands = hands.map { hand ->
            val key = hand.handedness
            seenThisFrame.add(key)
            val slot = slots.getValue(key)
            if (slot.lastSeenMs > 0L && (nowMs - slot.lastSeenMs) > 320L) {
                slot.reset()
            }
            slot.lastSeenMs = nowMs

            val filteredLandmarks = if (hand.landmarks.isNotEmpty()) {
                hand.landmarks.mapIndexed { idx, lm ->
                    if (idx < slot.landmarks.size) {
                        val pt = slot.landmarks[idx].filter(lm.x, lm.y, nowMs)
                        HandLandmarkPoint(pt.x, pt.y, lm.z)
                    } else {
                        lm
                    }
                }
            } else {
                emptyList()
            }

            val filteredElbow = hand.elbowPoint?.let {
                val p = slot.elbow.filter(it.x, it.y, nowMs)
                HandLandmarkPoint(p.x, p.y, it.z)
            }
            val filteredWrist = hand.wristPoint?.let {
                val p = slot.wrist.filter(it.x, it.y, nowMs)
                HandLandmarkPoint(p.x, p.y, it.z)
            } ?: filteredLandmarks.firstOrNull()
            val filteredPalm = hand.palmPointerPoint?.let {
                val p = slot.palmPointer.filter(it.x, it.y, nowMs)
                HandLandmarkPoint(p.x, p.y, it.z)
            }

            hand.copy(
                landmarks = filteredLandmarks,
                elbowPoint = filteredElbow,
                wristPoint = filteredWrist,
                palmPointerPoint = filteredPalm
            )
        }

        for ((key, slot) in slots) {
            if (key !in seenThisFrame && slot.lastSeenMs > 0L && (nowMs - slot.lastSeenMs) > 320L) {
                slot.reset()
            }
        }
        return smoothedHands
    }

    fun reset() {
        for (slot in slots.values) {
            slot.reset()
        }
    }
}
