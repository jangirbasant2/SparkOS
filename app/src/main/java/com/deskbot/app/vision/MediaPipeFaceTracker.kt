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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wraps MediaPipe [FaceLandmarker] in [RunningMode.VIDEO] using the bundled `face_landmarker.task`
 * model so the hybrid vision coordinator can run deterministic close-range detection and fall back
 * immediately to full-room pose tracking on the exact same frame when 0 faces are found.
 */
class MediaPipeFaceTracker(
    private val context: Context,
    private val outputBlendshapes: Boolean = false,
    private val maxFaces: Int = 2
) : Closeable {

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private var landmarker: FaceLandmarker? = null
    private var lastSubmittedTimestampMs = 0L
    private var hasSucceededOnce = false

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
            hasSucceededOnce = false
            lastInitError = null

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

            Log.e(TAG, "MediaPipe FaceLandmarker failed on both GPU and CPU: $lastInitError")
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
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(maxFaces)
                .setMinFaceDetectionConfidence(CONFIDENCE_THRESHOLD)
                .setMinFacePresenceConfidence(CONFIDENCE_THRESHOLD)
                .setMinTrackingConfidence(CONFIDENCE_THRESHOLD)
                .setOutputFaceBlendshapes(outputBlendshapes)
                .build()

            FaceLandmarker.createFromOptions(context.applicationContext, options)
        } catch (t: Throwable) {
            lastInitError = "${t::class.java.simpleName}: ${t.message}"
            Log.w(TAG, "Failed to initialize FaceLandmarker with delegate=$delegate", t)
            null
        }
    }

    /**
     * Runs synchronous VIDEO-mode face landmark inference on a pre-rotated, preview-aligned [MPImage].
     */
    fun detect(mpImage: MPImage): List<FaceDetectionData> {
        if (isClosed.get()) return emptyList()

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return emptyList()
            if (isClosed.get()) return emptyList()

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = maxOf(nowMs, lastSubmittedTimestampMs + 1L)
            lastSubmittedTimestampMs = monotonicTs

            val result: FaceLandmarkerResult = try {
                currentLandmarker.detectForVideo(mpImage, monotonicTs)
            } catch (t: Throwable) {
                Log.e(TAG, "FaceLandmarker detectForVideo failed (delegate=$activeDelegateLabel)", t)
                if (activeDelegateLabel == "GPU" && !hasSucceededOnce && fallbackToCpu()) {
                    val cpuLandmarker = landmarker ?: return emptyList()
                    val retryTs = maxOf(SystemClock.uptimeMillis(), lastSubmittedTimestampMs + 1L)
                    lastSubmittedTimestampMs = retryTs
                    runCatching { cpuLandmarker.detectForVideo(mpImage, retryTs) }.getOrNull()
                        ?: return emptyList()
                } else {
                    return emptyList()
                }
            }

            hasSucceededOnce = true
            return extractFaces(result)
        }
    }

    private fun fallbackToCpu(): Boolean {
        if (isClosed.get() || activeDelegateLabel == "CPU") return false
        Log.w(TAG, "Falling back FaceLandmarker from GPU to CPU delegate")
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

    private fun extractFaces(result: FaceLandmarkerResult): List<FaceDetectionData> {
        val rawFaces = result.faceLandmarks()
        if (rawFaces.isEmpty()) return emptyList()
        val blendshapesOpt = result.faceBlendshapes()

        val builtFaces = ArrayList<FaceDetectionData>(rawFaces.size)
        for (i in rawFaces.indices) {
            val landmarks = rawFaces[i]
            if (landmarks.isEmpty()) continue

            // Preserve unclipped coordinates while computing bounding box so edge faces keep true center
            val rawPoints = ArrayList<NormalizedPoint>(landmarks.size)
            for (lm in landmarks) {
                rawPoints.add(NormalizedPoint(lm.x(), lm.y()))
            }

            val box = CoordinateMapper.computeFaceBoundingBox(rawPoints) ?: continue
            val center = NormalizedPoint(
                box.centerX.coerceIn(0f, 1f),
                box.centerY.coerceIn(0f, 1f)
            )

            val keyPoints = buildList {
                for (idx in KEY_LANDMARK_INDICES) {
                    if (idx < rawPoints.size) {
                        add(
                            NormalizedPoint(
                                rawPoints[idx].x.coerceIn(0f, 1f),
                                rawPoints[idx].y.coerceIn(0f, 1f)
                            )
                        )
                    }
                }
            }

            val ovalOutline = buildList {
                for (idx in FACE_OVAL_INDICES) {
                    if (idx < rawPoints.size) {
                        add(
                            NormalizedPoint(
                                rawPoints[idx].x.coerceIn(0f, 1f),
                                rawPoints[idx].y.coerceIn(0f, 1f)
                            )
                        )
                    }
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
                    blendshapes = blendshapeMap,
                    isPoseFallback = false
                )
            )
        }
        return builtFaces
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
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        const val MODEL_ASSET_PATH = "face_landmarker.task"
        const val CONFIDENCE_THRESHOLD = 0.35f

        private val KEY_LANDMARK_INDICES = intArrayOf(
            1,   // Nose tip
            33,  // Eye corner
            263, // Opposite eye corner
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
