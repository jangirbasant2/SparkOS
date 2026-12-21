package com.deskbot.app.vision

import kotlin.math.hypot

/**
 * Pure Kotlin 10-finger extension & mirrored handedness analyzer operating on
 * MediaPipe's 21 hand landmarks per hand.
 */
object HandFingerAnalyzer {

    private const val WRIST = 0
    private const val THUMB_MCP = 2
    private const val THUMB_IP = 3
    private const val THUMB_TIP = 4
    private const val INDEX_MCP = 5
    private const val INDEX_PIP = 6
    private const val INDEX_TIP = 8
    private const val MIDDLE_MCP = 9
    private const val MIDDLE_PIP = 10
    private const val MIDDLE_TIP = 12
    private const val RING_MCP = 13
    private const val RING_PIP = 14
    private const val RING_TIP = 16
    private const val PINKY_MCP = 17
    private const val PINKY_PIP = 18
    private const val PINKY_TIP = 20

    val FINGERTIP_INDICES = intArrayOf(THUMB_TIP, INDEX_TIP, MIDDLE_TIP, RING_TIP, PINKY_TIP)

    /**
     * Corrects MediaPipe handedness for front-camera horizontal mirroring so the user's
     * physical left hand always reports [Handedness.LEFT] (`L`) and right hand reports [Handedness.RIGHT] (`R`).
     */
    fun resolveHandedness(rawCategoryName: String?, isMirrored: Boolean): Handedness {
        val raw = when (rawCategoryName?.lowercase()) {
            "left" -> Handedness.LEFT
            "right" -> Handedness.RIGHT
            else -> Handedness.UNKNOWN
        }
        if (!isMirrored) return raw
        return when (raw) {
            Handedness.LEFT -> Handedness.RIGHT
            Handedness.RIGHT -> Handedness.LEFT
            Handedness.UNKNOWN -> Handedness.UNKNOWN
        }
    }

    /**
     * Rotation-invariant 5-finger extension extraction using wrist-radial distances and joint alignment.
     */
    fun extractFingerStates(landmarks: List<HandLandmarkPoint>): FingerStates {
        if (landmarks.size < 21) return FingerStates()

        val wrist = landmarks[WRIST]
        val middleMcp = landmarks[MIDDLE_MCP]
        val palmScale = dist(wrist, middleMcp).coerceAtLeast(0.02f)

        val thumbExtended = isThumbExtended(landmarks, palmScale)
        val indexExtended = isFingerExtended(wrist, landmarks[INDEX_MCP], landmarks[INDEX_PIP], landmarks[INDEX_TIP])
        val middleExtended = isFingerExtended(wrist, landmarks[MIDDLE_MCP], landmarks[MIDDLE_PIP], landmarks[MIDDLE_TIP])
        val ringExtended = isFingerExtended(wrist, landmarks[RING_MCP], landmarks[RING_PIP], landmarks[RING_TIP])
        val pinkyExtended = isFingerExtended(wrist, landmarks[PINKY_MCP], landmarks[PINKY_PIP], landmarks[PINKY_TIP])

        return FingerStates(
            thumb = thumbExtended,
            index = indexExtended,
            middle = middleExtended,
            ring = ringExtended,
            pinky = pinkyExtended
        )
    }

    fun summarize(hands: List<HandDetectionData>): HandTrackingSummary {
        var leftCount = 0
        var rightCount = 0
        var leftSrc: TrackingSource? = null
        var rightSrc: TrackingSource? = null
        for (hand in hands) {
            when (hand.handedness) {
                Handedness.LEFT -> {
                    leftCount = maxOf(leftCount, hand.raisedFingerCount)
                    if (leftSrc == null || hand.trackingSource == TrackingSource.HAND_SKELETON) {
                        leftSrc = hand.trackingSource
                    }
                }
                Handedness.RIGHT -> {
                    rightCount = maxOf(rightCount, hand.raisedFingerCount)
                    if (rightSrc == null || hand.trackingSource == TrackingSource.HAND_SKELETON) {
                        rightSrc = hand.trackingSource
                    }
                }
                Handedness.UNKNOWN -> Unit
            }
        }
        val total = hands.sumOf { it.raisedFingerCount }.coerceIn(0, 10)
        return HandTrackingSummary(
            handCount = hands.size,
            leftRaisedCount = leftCount.coerceIn(0, 5),
            rightRaisedCount = rightCount.coerceIn(0, 5),
            totalRaisedCount = total,
            leftSource = leftSrc,
            rightSource = rightSrc
        )
    }

    private fun isThumbExtended(landmarks: List<HandLandmarkPoint>, palmScale: Float): Boolean {
        val mcp = landmarks[THUMB_MCP]
        val ip = landmarks[THUMB_IP]
        val tip = landmarks[THUMB_TIP]
        val indexMcp = landmarks[INDEX_MCP]
        val pinkyMcp = landmarks[PINKY_MCP]

        val tipToPinky = dist(tip, pinkyMcp)
        val ipToPinky = dist(ip, pinkyMcp)
        val tipToIndex = dist(tip, indexMcp)
        val straightDot = jointCosine(mcp, ip, tip)

        return tipToPinky > ipToPinky * 1.07f &&
            tipToIndex > palmScale * 0.42f &&
            straightDot > 0.35f
    }

    private fun isFingerExtended(
        wrist: HandLandmarkPoint,
        mcp: HandLandmarkPoint,
        pip: HandLandmarkPoint,
        tip: HandLandmarkPoint
    ): Boolean {
        val wristToTip = dist(wrist, tip)
        val wristToPip = dist(wrist, pip)
        val wristToMcp = dist(wrist, mcp)
        val straightDot = jointCosine(mcp, pip, tip)

        return wristToTip > wristToPip * 1.12f &&
            wristToTip > wristToMcp * 1.25f &&
            straightDot > 0.30f
    }

    private fun dist(a: HandLandmarkPoint, b: HandLandmarkPoint): Float {
        return hypot(a.x - b.x, a.y - b.y)
    }

    private fun jointCosine(a: HandLandmarkPoint, b: HandLandmarkPoint, c: HandLandmarkPoint): Float {
        val v1x = b.x - a.x
        val v1y = b.y - a.y
        val v2x = c.x - b.x
        val v2y = c.y - b.y
        val m1 = hypot(v1x, v1y)
        val m2 = hypot(v2x, v2y)
        if (m1 < 1e-5f || m2 < 1e-5f) return 0f
        return (v1x * v2x + v1y * v2y) / (m1 * m2)
    }
}
