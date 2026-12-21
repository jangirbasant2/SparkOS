package com.deskbot.app.vision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Wraps MediaPipe [FaceLandmarker] configured in [RunningMode.LIVE_STREAM] using the bundled
 * `face_landmarker.task` asset for 100% offline face tracking.
 *
 * Input [MPImage] frames are expected to already be rotated upright and horizontally mirrored
 * (for front camera) so returned landmarks are directly in preview-aligned [0, 1] coordinates.
 */
class MediaPipeFaceTracker(
    private val context: Context,
    private val outputBlendshapes: Boolean = false,
    private val maxFaces: Int = 2,
    private val onResult: (VisionResult) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {

    private data class PendingFrameMeta(
        val submitTimeNs: Long,
        val frameWidth: Int,
        val frameHeight: Int,
        val isMirrored: Boolean
    )

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private val hasReceivedInferenceResult = AtomicBoolean(false)
    private var landmarker: FaceLandmarker? = null
    private var lastSubmittedTimestampMs = 0L
    private val pendingMeta = ConcurrentHashMap<Long, PendingFrameMeta>()

    // FPS tracking across delivered MediaPipe callbacks
    private var fpsWindowStartMs = 0L
    private var fpsFrameCount = 0
    private var smoothedFps = 0f
    private var lastTelemetryLogMs = 0L

    @Volatile
    var activeDelegateLabel: String = "CPU"
        private set

    @Volatile
    var lastInitError: String? = null
        private set

    fun initialize(): Boolean {
        synchronized(lock) {
            if (isClosed.get()) return false
            closeInternal()
            hasReceivedInferenceResult.set(false)
            lastInitError = null

            // Try GPU delegate first for low-latency tracking, then fall back cleanly to CPU.
            val gpuAttempt = createLandmarker(Delegate.GPU)
            if (gpuAttempt != null) {
                landmarker = gpuAttempt
                activeDelegateLabel = "GPU"
                Log.i(TAG, "MediaPipe FaceLandmarker initialized successfully (delegate=GPU)")
                return true
            }

            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe FaceLandmarker initialized successfully (delegate=CPU)")
                return true
            }

            Log.e(TAG, "MediaPipe FaceLandmarker initialization failed on both GPU and CPU: $lastInitError")
            return false
        }
    }

    private fun createLandmarker(delegate: Delegate): FaceLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setDelegate(delegate)
                .setModelAssetPath(MODEL_ASSET_PATH)
                .build()

            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumFaces(maxFaces)
                .setMinFaceDetectionConfidence(0.5f)
                .setMinFacePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setOutputFaceBlendshapes(outputBlendshapes)
                .setResultListener { result, input ->
                    handleResult(result, input)
                }
                .setErrorListener { error ->
                    val message = error.message ?: "MediaPipe inference error"
                    Log.e(TAG, "MediaPipe runtime error (delegate=$delegate): $message", error)
                    // Some devices succeed creating GPU delegate but fail at first GPU graph execution;
                    // automatically fall back to CPU if no frames have succeeded yet.
                    if (delegate == Delegate.GPU && !hasReceivedInferenceResult.get() && !isClosed.get()) {
                        if (fallbackToCpu()) {
                            return@setErrorListener
                        }
                    }
                    onError("MediaPipe ($delegate): $message")
                }
                .build()

            FaceLandmarker.createFromOptions(context.applicationContext, options)
        } catch (t: Throwable) {
            lastInitError = "${t::class.java.simpleName}: ${t.message}"
            Log.w(TAG, "Failed to initialize FaceLandmarker with delegate=$delegate", t)
            null
        }
    }

    private fun fallbackToCpu(): Boolean {
        synchronized(lock) {
            if (isClosed.get() || activeDelegateLabel == "CPU") return false
            Log.w(TAG, "Falling back from GPU delegate to CPU delegate after runtime GPU error")
            closeInternal()
            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe FaceLandmarker recovered on CPU delegate")
                return true
            }
            return false
        }
    }

    /**
     * Submits a pre-rotated, preview-aligned [MPImage] to MediaPipe LIVE_STREAM.
     * Enforces strictly monotonic timestamps required by MediaPipe Tasks.
     */
    fun detectAsync(
        mpImage: MPImage,
        frameWidth: Int,
        frameHeight: Int,
        isMirrored: Boolean
    ) {
        if (isClosed.get()) return
        val submitTimeNs = SystemClock.elapsedRealtimeNanos()

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return
            if (isClosed.get()) return

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = if (nowMs <= lastSubmittedTimestampMs) {
                lastSubmittedTimestampMs + 1L
            } else {
                nowMs
            }
            lastSubmittedTimestampMs = monotonicTs

            // Guard against unbounded map growth if MediaPipe drops frames under thermal throttling.
            if (pendingMeta.size > 16) {
                pendingMeta.clear()
            }
            pendingMeta[monotonicTs] = PendingFrameMeta(
                submitTimeNs = submitTimeNs,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                isMirrored = isMirrored
            )

            try {
                currentLandmarker.detectAsync(mpImage, monotonicTs)
            } catch (t: Throwable) {
                pendingMeta.remove(monotonicTs)
                Log.e(TAG, "MediaPipe detectAsync failed", t)
            }
        }
    }

    private fun handleResult(result: FaceLandmarkerResult, input: MPImage) {
        if (isClosed.get()) return
        hasReceivedInferenceResult.set(true)

        try {
            val ts = result.timestampMs()
            val meta = pendingMeta.remove(ts)
            val latencyMs = if (meta != null) {
                ((SystemClock.elapsedRealtimeNanos() - meta.submitTimeNs) / 1_000_000L).coerceAtLeast(0L)
            } else {
                0L
            }

            val nowMs = SystemClock.uptimeMillis()
            val fps = updateFps(nowMs)
            val rawFaces = result.faceLandmarks()
            val blendshapesOpt = result.faceBlendshapes()

            val builtFaces = ArrayList<FaceDetectionData>(rawFaces.size)
            for (i in rawFaces.indices) {
                val landmarks = rawFaces[i]
                if (landmarks.isEmpty()) continue

                val points = ArrayList<NormalizedPoint>(landmarks.size)
                for (lm in landmarks) {
                    points.add(NormalizedPoint(lm.x().coerceIn(0f, 1f), lm.y().coerceIn(0f, 1f)))
                }

                val box = CoordinateMapper.computeFaceBoundingBox(points) ?: continue
                val center = NormalizedPoint(box.centerX, box.centerY)

                val keyPoints = buildList {
                    for (idx in KEY_LANDMARK_INDICES) {
                        if (idx < points.size) add(points[idx])
                    }
                }

                val ovalOutline = buildList {
                    for (idx in FACE_OVAL_INDICES) {
                        if (idx < points.size) add(points[idx])
                    }
                }

                val blendshapeMap = if (outputBlendshapes && blendshapesOpt.isPresent && i < blendshapesOpt.get().size) {
                    blendshapesOpt.get()[i].associate { it.categoryName() to it.score() }
                } else {
                    emptyMap()
                }

                builtFaces.add(
                    FaceDetectionData(
                        id = i,
                        boundingBox = box,
                        center = center,
                        keyPoints = keyPoints,
                        ovalOutline = ovalOutline,
                        blendshapes = blendshapeMap
                    )
                )
            }

            // Put the largest/foreground face first so primaryFace is consistent across frames.
            val primaryIdx = CoordinateMapper.selectPrimaryFaceIndex(builtFaces.map { it.boundingBox })
            val orderedFaces = if (primaryIdx > 0) {
                buildList(builtFaces.size) {
                    add(builtFaces[primaryIdx])
                    builtFaces.forEachIndexed { idx, face -> if (idx != primaryIdx) add(face) }
                }
            } else {
                builtFaces
            }

            val telemetry = CoordinateMapper.computeTelemetry(
                primaryFace = orderedFaces.firstOrNull(),
                faceCount = orderedFaces.size,
                fps = fps,
                inferenceLatencyMs = latencyMs,
                timestampMs = ts
            )

            if (nowMs - lastTelemetryLogMs >= LOG_INTERVAL_MS) {
                lastTelemetryLogMs = nowMs
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "MediaPipe inference (%s): faces=%d, offsetX=%+.3f, offsetY=%+.3f, scale=%.3f, mpFps=%.1f, latency=%dms",
                        activeDelegateLabel,
                        telemetry.faceCount,
                        telemetry.offsetX,
                        telemetry.offsetY,
                        telemetry.faceScale,
                        telemetry.fps,
                        telemetry.inferenceLatencyMs
                    )
                )
            }

            onResult(
                VisionResult(
                    faces = orderedFaces,
                    telemetry = telemetry,
                    frameWidth = meta?.frameWidth ?: input.width,
                    frameHeight = meta?.frameHeight ?: input.height,
                    isMirrored = meta?.isMirrored ?: false
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed handling FaceLandmarkerResult", t)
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
                (smoothedFps * 0.45f + instantFps * 0.55f)
            }
            smoothedFps = (smoothedFps * 10f).roundToInt() / 10f
            fpsWindowStartMs = nowMs
            fpsFrameCount = 0
        }
        return smoothedFps
    }

    override fun close() {
        isClosed.set(true)
        synchronized(lock) {
            closeInternal()
        }
    }

    private fun closeInternal() {
        try {
            landmarker?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Error closing FaceLandmarker", t)
        } finally {
            landmarker = null
            pendingMeta.clear()
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val LOG_INTERVAL_MS = 2_000L
        const val MODEL_ASSET_PATH = "face_landmarker.task"

        private val KEY_LANDMARK_INDICES = intArrayOf(
            1,   // Nose tip
            33,  // Left/right eye outer corner
            263, // Opposite eye outer corner
            13   // Upper lip center
        )

        private val FACE_OVAL_INDICES = intArrayOf(
            10, 338, 297, 332, 284, 251, 389, 356, 454,
            323, 361, 288, 397, 365, 379, 378, 400, 377,
            152, 148, 176, 149, 150, 136, 172, 58, 132,
            93, 234, 127, 162, 21, 54, 103, 67, 109
        )
    }
}
