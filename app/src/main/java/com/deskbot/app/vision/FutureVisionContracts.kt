package com.deskbot.app.vision

import com.google.mediapipe.framework.image.MPImage

/**
 * Phase 2 extension hook for two-hand, 10-finger MediaPipe HandLandmarker integration.
 */
interface HandTrackerAnalyzer {
    fun analyzeHandsAsync(mpImage: MPImage, timestampMs: Long)
    fun close()
}

/**
 * Phase 3-4 extension hook for on-device face identity embeddings.
 */
interface FaceIdentityRecognizer {
    fun identify(face: FaceDetectionData): String?
}

/**
 * Phase 3-4 extension hook for static/temporal custom hand gesture recognition
 * (HEART, THUMBS_UP, OK, CROSS, and user-taught custom labels).
 */
interface GestureClassifier {
    fun classify(hands: List<HandDetectionData>): String?
}
