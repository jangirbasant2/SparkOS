package com.deskbot.app.vision

import android.os.SystemClock
import android.util.Log
import com.deskbot.app.vision.behavior.FacialBehaviorClassifier
import com.deskbot.app.vision.behavior.UserActivityCueDetector
import com.deskbot.app.vision.gestures.FingerGunDetector
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.gestures.GestureRecognizerEngine
import com.deskbot.app.vision.recognition.FaceRecognitionTracker
import com.deskbot.app.vision.recognition.RecognizedFace
import com.deskbot.app.voice.VoiceGesturePromptBridge
import kotlin.math.roundToInt

/**
 * Thread-safe state aggregator merging concurrent Face, Pose, and Hand results into a
 * unified [VisionResult] with One Euro hand smoothing, velocity-adaptive face smoothing,
 * 400ms dropout hold, glove wrist fallback, and Phase 3 face recognition, expression
 * classification, and built-in/custom gesture recognition (<2ms overhead).
 */
class HybridVisionCoordinator(
    private val faceRecognitionTracker: FaceRecognitionTracker? = null,
    private val gestureRecognizerEngine: GestureRecognizerEngine? = null,
    private val voiceGestureBridge: VoiceGesturePromptBridge? = null
) {

    private val stateLock = Any()
    private val smoother = TrackingSmoother(
        minAlpha = 0.35f,
        maxAlpha = 0.90f,
        dropoutHoldMs = TrackingSmoother.DEFAULT_DROPOUT_HOLD_MS
    )
    private val oneEuroHandFilter = OneEuroHandFilter()
    private val facialBehaviorClassifier = FacialBehaviorClassifier()
    private val fingerGunDetector = FingerGunDetector()
    private val activityCueDetector = UserActivityCueDetector()

    private var latestFaces: List<FaceDetectionData> = emptyList()
    private var latestPoseTargets: List<FaceDetectionData> = emptyList()
    private var latestPoseArmFallbacks: List<HandDetectionData> = emptyList()
    private var latestSkeletonHands: List<HandDetectionData> = emptyList()

    private var faceSequence = 0L
    private var lastProcessedFaceSeq = -1L
    private var handSequence = 0L
    private var lastProcessedHandSeq = -1L
    private var lastGestureEvalMs = 0L

    private var lastFaceUpdateMs = 0L
    private var lastPoseUpdateMs = 0L
    private var lastHandSkeletonUpdateMs = 0L
    private var lastTargetTemplate: FaceDetectionData? = null
    private var latestBehavior = FaceBehaviorState()
    private var latestRecognizedFace = RecognizedFace()
    private var latestGesture: GestureMatch? = null
    private var latestFingerGunAimActive: Boolean = false
    private var latestActivityCue = UserActivityCueDetector.ActivityCue.NONE
    private var latestBlendshapes: Map<String, Float> = emptyMap()

    // FPS tracking across Face/Pose pipeline updates
    private var fpsWindowStartMs = 0L
    private var fpsFrameCount = 0
    private var smoothedFps = 0f

    // Latency stats
    private var latestFaceLatencyMs = 0L
    private var latestHandLatencyMs = 0L

    fun reset() {
        synchronized(stateLock) {
            latestFaces = emptyList()
            latestPoseTargets = emptyList()
            latestPoseArmFallbacks = emptyList()
            latestSkeletonHands = emptyList()
            faceSequence = 0L
            lastProcessedFaceSeq = -1L
            handSequence = 0L
            lastProcessedHandSeq = -1L
            lastGestureEvalMs = 0L
            lastFaceUpdateMs = 0L
            lastPoseUpdateMs = 0L
            lastHandSkeletonUpdateMs = 0L
            lastTargetTemplate = null
            latestBehavior = facialBehaviorClassifier.reset()
            latestRecognizedFace = RecognizedFace()
            latestGesture = null
            latestFingerGunAimActive = false
            latestActivityCue = UserActivityCueDetector.ActivityCue.NONE
            latestBlendshapes = emptyMap()
            faceRecognitionTracker?.resetVotes()
            gestureRecognizerEngine?.resetTransientState()
            fingerGunDetector.reset()
            activityCueDetector.reset()
            smoother.reset()
            oneEuroHandFilter.reset()
        }
    }

    fun onFaceDetected(
        faces: List<FaceDetectionData>,
        latencyMs: Long,
        nowMs: Long
    ) {
        synchronized(stateLock) {
            latestFaces = faces
            latestFaceLatencyMs = latencyMs
            lastFaceUpdateMs = nowMs
            faceSequence++
            if (faces.isNotEmpty() || latestPoseTargets.isEmpty()) {
                updateFps(nowMs)
            }
        }
    }

    fun onPoseDetected(
        poseOutput: PoseOutput,
        nowMs: Long
    ) {
        synchronized(stateLock) {
            latestPoseTargets = poseOutput.fullRoomTargets
            latestPoseArmFallbacks = poseOutput.armFallbacks
            lastPoseUpdateMs = nowMs
            if (latestFaces.isEmpty()) {
                updateFps(nowMs)
            }
        }
    }

    fun onHandsDetected(
        hands: List<HandDetectionData>,
        latencyMs: Long,
        nowMs: Long
    ) {
        synchronized(stateLock) {
            latestSkeletonHands = hands
            latestHandLatencyMs = latencyMs
            lastHandSkeletonUpdateMs = nowMs
            handSequence++
        }
    }

    fun buildSnapshot(
        handTrackingEnabled: Boolean,
        gloveAssistEnabled: Boolean,
        faceDelegate: String,
        handDelegate: String,
        poseDelegate: String,
        frameWidth: Int,
        frameHeight: Int,
        previewWidth: Int,
        previewHeight: Int,
        isMirrored: Boolean
    ): VisionResult {
        var emittedUnknownGesture: GestureEvent.UnknownGestureHeld? = null
        var emittedFingerGunShot: GestureEvent.FingerGunShot? = null
        val snapshot = synchronized(stateLock) {
            val nowMs = SystemClock.uptimeMillis()

            val activeFaces = if (nowMs - lastFaceUpdateMs <= STALE_FACE_MS) latestFaces else emptyList()
            val activePoses = if (nowMs - lastPoseUpdateMs <= STALE_POSE_MS) latestPoseTargets else emptyList()
            val activeArmFallbacks = if (gloveAssistEnabled && nowMs - lastPoseUpdateMs <= STALE_POSE_MS) {
                latestPoseArmFallbacks
            } else {
                emptyList()
            }
            val activeSkeletonHands = if (handTrackingEnabled && nowMs - lastHandSkeletonUpdateMs <= STALE_HAND_MS) {
                latestSkeletonHands
            } else {
                emptyList()
            }

            // Hybrid Face -> Full-Room Pose target selection
            val chosenMode: TrackingMode
            val rawCandidates: List<FaceDetectionData>
            if (activeFaces.isNotEmpty()) {
                chosenMode = TrackingMode.FACE
                rawCandidates = activeFaces
            } else if (activePoses.isNotEmpty()) {
                chosenMode = TrackingMode.FULL_ROOM
                rawCandidates = activePoses
            } else {
                chosenMode = TrackingMode.SEARCHING
                rawCandidates = emptyList()
            }

            val bestIdx = CoordinateMapper.selectBestTargetIndex(
                candidates = rawCandidates,
                previousCenter = smoother.previousCenter
            )
            val activeFaceBox = activeFaces.firstOrNull()?.boundingBox
                ?: rawCandidates.getOrNull(bestIdx.coerceAtLeast(0))?.boundingBox

            val filteredSkeletonHands = CoordinateMapper.filterFalseFaceSkinHands(
                hands = activeSkeletonHands,
                faceBox = activeFaceBox
            )
            val filteredArmFallbacks = CoordinateMapper.filterPoseArmFallbacksOutsideFace(
                armFallbacks = activeArmFallbacks,
                faceBox = activeFaceBox,
                skeletonHandsCount = filteredSkeletonHands.size
            )

            // Merge HandLandmarker skeletons with strict non-face Pose forearm-to-wrist fallbacks
            val mergedHands = if (!handTrackingEnabled) {
                emptyList()
            } else if (gloveAssistEnabled) {
                CoordinateMapper.mergeHandsWithWristFallback(filteredSkeletonHands, filteredArmFallbacks)
            } else {
                filteredSkeletonHands
            }
            val smoothedHands = if (mergedHands.isNotEmpty()) {
                oneEuroHandFilter.smooth(mergedHands, nowMs)
            } else {
                oneEuroHandFilter.smooth(emptyList(), nowMs)
                emptyList()
            }
            val handSummary = HandFingerAnalyzer.summarize(smoothedHands)

            // Phase 3 gesture classification + Phase 5.2 finger-gun aim & recoil detector
            if (gestureRecognizerEngine != null || handTrackingEnabled) {
                val hasSkeletonHands = smoothedHands.any { it.trackingSource == TrackingSource.HAND_SKELETON }
                if (!handTrackingEnabled || !hasSkeletonHands) {
                    val eval = gestureRecognizerEngine?.evaluate(emptyList(), nowMs)
                    latestGesture = eval?.activeGesture
                    val gunEval = fingerGunDetector.evaluate(emptyList(), nowMs)
                    latestFingerGunAimActive = gunEval.nervousAimActive
                    lastGestureEvalMs = nowMs
                } else if (handSequence != lastProcessedHandSeq || (nowMs - lastGestureEvalMs) >= GESTURE_EVAL_MIN_INTERVAL_MS) {
                    val eval = gestureRecognizerEngine?.evaluate(smoothedHands, nowMs)
                    latestGesture = eval?.activeGesture
                    emittedUnknownGesture = eval?.unknownEvent
                    val gunEval = fingerGunDetector.evaluate(smoothedHands, nowMs)
                    latestFingerGunAimActive = gunEval.nervousAimActive
                    emittedFingerGunShot = gunEval.shotEvent
                    lastProcessedHandSeq = handSequence
                    lastGestureEvalMs = nowMs
                }
            }

            val resultFaces: List<FaceDetectionData>
            val telemetry: TrackingTelemetry
            val expressions: List<ExpressionState>

            if (bestIdx >= 0) {
                val primaryRaw = rawCandidates[bestIdx]
                if (chosenMode == TrackingMode.FACE) {
                    if (faceSequence != lastProcessedFaceSeq) {
                        lastProcessedFaceSeq = faceSequence
                        latestBlendshapes = primaryRaw.blendshapes
                        latestBehavior = facialBehaviorClassifier.analyze(
                            blendshapes = primaryRaw.blendshapes,
                            innerLipRatio = primaryRaw.innerLipRatio,
                            leftEyeOuter = primaryRaw.leftEyeOuter,
                            rightEyeOuter = primaryRaw.rightEyeOuter,
                            noseBridge = primaryRaw.noseBridge,
                            nowMs = nowMs
                        )
                        latestRecognizedFace = faceRecognitionTracker?.update(
                            mode = TrackingMode.FACE,
                            extraction = primaryRaw.descriptorExtraction,
                            nowMs = nowMs
                        ) ?: RecognizedFace()
                    }
                } else {
                    latestBlendshapes = emptyMap()
                    latestBehavior = facialBehaviorClassifier.reset()
                    latestRecognizedFace = faceRecognitionTracker?.update(
                        mode = TrackingMode.FULL_ROOM,
                        extraction = null,
                        nowMs = nowMs
                    ) ?: RecognizedFace(name = "TRACKING", confidence = 0f, isKnown = false)
                }

                val (smoothedPrimary, smoothedTelemetry) = smoother.updateWithTarget(
                    target = primaryRaw,
                    mode = chosenMode,
                    faceCount = activeFaces.size,
                    poseCount = activePoses.size,
                    fps = smoothedFps,
                    inferenceLatencyMs = latestFaceLatencyMs,
                    nowMs = nowMs
                )
                lastTargetTemplate = smoothedPrimary
                resultFaces = buildList(rawCandidates.size) {
                    add(smoothedPrimary)
                    rawCandidates.forEachIndexed { idx, candidate ->
                        if (idx != bestIdx) add(candidate)
                    }
                }
                expressions = if (chosenMode == TrackingMode.FACE) {
                    listOf(
                        ExpressionState(
                            faceId = primaryRaw.id,
                            dominantExpression = latestBehavior.expression.name,
                            recognizedGesture = latestGesture?.label,
                            recognizedIdentity = latestRecognizedFace.displayLabel
                        )
                    )
                } else {
                    emptyList()
                }
                latestActivityCue = activityCueDetector.detect(
                    mode = chosenMode,
                    targetCenterX = primaryRaw.center.x,
                    faceBox = primaryRaw.boundingBox,
                    behavior = latestBehavior,
                    blendshapes = latestBlendshapes,
                    hands = smoothedHands,
                    nowMs = nowMs
                )
                telemetry = smoothedTelemetry.copy(
                    faceLatencyMs = latestFaceLatencyMs,
                    handLatencyMs = latestHandLatencyMs,
                    faceDelegate = faceDelegate,
                    handDelegate = handDelegate,
                    poseDelegate = poseDelegate,
                    faceBehavior = latestBehavior,
                    handSummary = handSummary,
                    recognizedFace = latestRecognizedFace,
                    activeGesture = latestGesture,
                    fingerGunAimActive = latestFingerGunAimActive,
                    activityHint = latestActivityCue.label
                )
            } else {
                val (heldTarget, heldTelemetry) = smoother.updateWithNoDetection(
                    lastTargetTemplate = lastTargetTemplate,
                    fps = smoothedFps,
                    inferenceLatencyMs = latestFaceLatencyMs,
                    nowMs = nowMs
                )
                if (heldTarget == null) {
                    lastTargetTemplate = null
                    latestBlendshapes = emptyMap()
                    latestBehavior = facialBehaviorClassifier.reset()
                    latestRecognizedFace = RecognizedFace()
                    faceRecognitionTracker?.resetVotes()
                }
                latestActivityCue = activityCueDetector.detect(
                    mode = TrackingMode.SEARCHING,
                    targetCenterX = null,
                    faceBox = null,
                    behavior = latestBehavior,
                    blendshapes = emptyMap(),
                    hands = smoothedHands,
                    nowMs = nowMs
                )
                resultFaces = if (heldTarget != null) listOf(heldTarget) else emptyList()
                expressions = emptyList()
                telemetry = heldTelemetry.copy(
                    faceLatencyMs = latestFaceLatencyMs,
                    handLatencyMs = latestHandLatencyMs,
                    faceDelegate = faceDelegate,
                    handDelegate = handDelegate,
                    poseDelegate = poseDelegate,
                    faceBehavior = latestBehavior,
                    handSummary = handSummary,
                    recognizedFace = latestRecognizedFace,
                    activeGesture = latestGesture,
                    fingerGunAimActive = latestFingerGunAimActive,
                    activityHint = latestActivityCue.label
                )
            }

            VisionResult(
                faces = resultFaces,
                telemetry = telemetry,
                hands = smoothedHands,
                expressions = expressions,
                unknownGestureEvent = emittedUnknownGesture,
                fingerGunShotEvent = emittedFingerGunShot,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                previewWidth = previewWidth,
                previewHeight = previewHeight,
                isMirrored = isMirrored
            )
        }

        emittedUnknownGesture?.let { event ->
            Log.i(TAG, "UnknownGestureHeld emitted (hands=${event.handCount}) — ready for teach/voice prompt")
            voiceGestureBridge?.publishUnknownGesture(event)
        }
        emittedFingerGunShot?.let { shot ->
            Log.i(TAG, "FINGER_GUN_SHOT emitted hand=${shot.hand} audioBoost=${shot.viaAudioBooster}")
            voiceGestureBridge?.publishFingerGunShot(shot)
        }

        return snapshot
    }

    fun onMicAudioTransient(rmsDelta: Float, rmsLevel: Float, nowMs: Long = SystemClock.uptimeMillis()) {
        val shot = fingerGunDetector.onMicAudioTransient(rmsDelta, rmsLevel, nowMs)
        if (shot != null) {
            Log.i(TAG, "FINGER_GUN_SHOT (Audio Transient) hand=${shot.hand}")
            voiceGestureBridge?.publishFingerGunShot(shot)
        }
    }

    fun onVoiceBangTranscript(transcript: String, nowMs: Long = SystemClock.uptimeMillis()) {
        val shot = fingerGunDetector.onVoiceBangTranscript(transcript, nowMs)
        if (shot != null) {
            Log.i(TAG, "FINGER_GUN_SHOT (Voice Keyword) hand=${shot.hand}")
            voiceGestureBridge?.publishFingerGunShot(shot)
        }
    }

    private fun updateFps(nowMs: Long): Float {
        if (fpsWindowStartMs == 0L) {
            fpsWindowStartMs = nowMs
            fpsFrameCount = 1
            return smoothedFps
        }
        fpsFrameCount++
        val elapsedMs = nowMs - fpsWindowStartMs
        if (elapsedMs >= 500L) {
            val instantFps = (fpsFrameCount * 1000f) / elapsedMs.toFloat()
            smoothedFps = if (smoothedFps == 0f) {
                instantFps
            } else {
                smoothedFps * 0.45f + instantFps * 0.55f
            }
            smoothedFps = (smoothedFps * 10f).roundToInt() / 10f
            fpsWindowStartMs = nowMs
            fpsFrameCount = 0
        }
        return smoothedFps
    }

    companion object {
        private const val TAG = "SparkVision"
        private const val STALE_FACE_MS = 350L
        private const val STALE_POSE_MS = 450L
        private const val STALE_HAND_MS = 350L
        private const val GESTURE_EVAL_MIN_INTERVAL_MS = 65L
    }
}
