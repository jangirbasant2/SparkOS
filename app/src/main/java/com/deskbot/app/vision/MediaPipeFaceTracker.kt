package com.deskbot.app.vision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.deskbot.app.vision.recognition.FaceDescriptorExtractor
import com.deskbot.app.vision.recognition.FaceLandmark3D
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/**
 * Wraps MediaPipe [FaceLandmarker] in [RunningMode.VIDEO] using the bundled 478-landmark
 * `face_landmarker.task` model with blendshapes enabled. Accepts raw unrotated frames via
 * [ImageProcessingOptions] to avoid 1280x720 CPU bitmap rotations.
 */
class MediaPipeFaceTracker(
    private val context: Context,
    private val outputBlendshapes: Boolean = true,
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
                Log.i(TAG, "MediaPipe FaceLandmarker initialized (delegate=GPU, blendshapes=$outputBlendshapes)")
                return true
            }

            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe FaceLandmarker initialized (delegate=CPU, blendshapes=$outputBlendshapes)")
                return true
            }

            Log.e(TAG, "MediaPipe FaceLandmarker failed on GPU and CPU: $lastInitError")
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

    fun detect(
        mpImage: MPImage,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): List<FaceDetectionData> {
        if (isClosed.get()) return emptyList()

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return emptyList()
            if (isClosed.get()) return emptyList()

            val processingOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(rotationDegrees)
                .build()

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = maxOf(nowMs, lastSubmittedTimestampMs + 1L)
            lastSubmittedTimestampMs = monotonicTs

            val result: FaceLandmarkerResult = try {
                currentLandmarker.detectForVideo(mpImage, processingOptions, monotonicTs)
            } catch (t: Throwable) {
                Log.e(TAG, "FaceLandmarker detectForVideo failed (delegate=$activeDelegateLabel)", t)
                if (activeDelegateLabel == "GPU" && !hasSucceededOnce && fallbackToCpu()) {
                    val cpuLandmarker = landmarker ?: return emptyList()
                    val retryTs = maxOf(SystemClock.uptimeMillis(), lastSubmittedTimestampMs + 1L)
                    lastSubmittedTimestampMs = retryTs
                    runCatching {
                        cpuLandmarker.detectForVideo(mpImage, processingOptions, retryTs)
                    }.getOrNull() ?: return emptyList()
                } else {
                    return emptyList()
                }
            }

            hasSucceededOnce = true
            return extractFaces(result, rotationDegrees, mirrorHorizontally)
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

    private fun extractFaces(
        result: FaceLandmarkerResult,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): List<FaceDetectionData> {
        val rawFaces = result.faceLandmarks()
        if (rawFaces.isEmpty()) return emptyList()
        val blendshapesOpt = result.faceBlendshapes()

        val builtFaces = ArrayList<FaceDetectionData>(rawFaces.size)
        for (i in rawFaces.indices) {
            val landmarks = rawFaces[i]
            if (landmarks.isEmpty()) continue

            val uprightPoints = ArrayList<NormalizedPoint>(landmarks.size)
            val upright3D = ArrayList<FaceLandmark3D>(landmarks.size)
            for (lm in landmarks) {
                val pt = CoordinateMapper.rawToUprightPreview(
                    rawX = lm.x(),
                    rawY = lm.y(),
                    rotationDegrees = rotationDegrees,
                    mirrorHorizontally = mirrorHorizontally
                )
                uprightPoints.add(pt)
                upright3D.add(FaceLandmark3D(pt.x, pt.y, lm.z()))
            }

            val box = CoordinateMapper.computeFaceBoundingBox(uprightPoints) ?: continue
            val center = NormalizedPoint(
                box.centerX.coerceIn(0f, 1f),
                box.centerY.coerceIn(0f, 1f)
            )

            val ovalOutline = sampleLoop(uprightPoints, FACE_OVAL_INDICES)
            val leftEyeOutline = sampleLoop(uprightPoints, LEFT_EYE_INDICES)
            val rightEyeOutline = sampleLoop(uprightPoints, RIGHT_EYE_INDICES)
            val outerLipOutline = sampleLoop(uprightPoints, OUTER_LIPS_INDICES)
            val innerLipOutline = sampleLoop(uprightPoints, INNER_LIPS_INDICES)

            val leftIris = uprightPoints.getOrNull(LEFT_IRIS_CENTER_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                ?: midpoint(uprightPoints.getOrNull(33), uprightPoints.getOrNull(133))
            val rightIris = uprightPoints.getOrNull(RIGHT_IRIS_CENTER_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                ?: midpoint(uprightPoints.getOrNull(362), uprightPoints.getOrNull(263))
            val noseTip = uprightPoints.getOrNull(NOSE_TIP_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val leftEyeOuter = uprightPoints.getOrNull(LEFT_EYE_OUTER_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val rightEyeOuter = uprightPoints.getOrNull(RIGHT_EYE_OUTER_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val noseBridge = uprightPoints.getOrNull(NOSE_BRIDGE_INDEX)
                ?.let { NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }

            val descriptorExtraction = FaceDescriptorExtractor.extract(upright3D)

            val upperInnerLip = uprightPoints.getOrNull(UPPER_INNER_LIP_INDEX)
            val lowerInnerLip = uprightPoints.getOrNull(LOWER_INNER_LIP_INDEX)
            val innerLipRatio = if (upperInnerLip != null && lowerInnerLip != null && box.height > 0.02f) {
                val lipGap = hypot(upperInnerLip.x - lowerInnerLip.x, upperInnerLip.y - lowerInnerLip.y)
                ((lipGap / box.height) * 2.4f).coerceIn(0f, 1f)
            } else {
                0f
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
                    keyPoints = listOfNotNull(noseTip, leftIris, rightIris),
                    ovalOutline = ovalOutline,
                    leftEyeOutline = leftEyeOutline,
                    rightEyeOutline = rightEyeOutline,
                    leftIrisCenter = leftIris,
                    rightIrisCenter = rightIris,
                    outerLipOutline = outerLipOutline,
                    innerLipOutline = innerLipOutline,
                    noseTip = noseTip,
                    leftEyeOuter = leftEyeOuter,
                    rightEyeOuter = rightEyeOuter,
                    noseBridge = noseBridge,
                    descriptorExtraction = descriptorExtraction,
                    blendshapes = blendshapeMap,
                    innerLipRatio = innerLipRatio,
                    isPoseFallback = false
                )
            )
        }
        return builtFaces
    }

    private fun sampleLoop(points: List<NormalizedPoint>, indices: IntArray): List<NormalizedPoint> {
        return buildList(indices.size) {
            for (idx in indices) {
                if (idx < points.size) {
                    val p = points[idx]
                    add(NormalizedPoint(p.x.coerceIn(0f, 1f), p.y.coerceIn(0f, 1f)))
                }
            }
        }
    }

    private fun midpoint(a: NormalizedPoint?, b: NormalizedPoint?): NormalizedPoint? {
        if (a == null || b == null) return null
        return NormalizedPoint(
            ((a.x + b.x) * 0.5f).coerceIn(0f, 1f),
            ((a.y + b.y) * 0.5f).coerceIn(0f, 1f)
        )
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

        private const val NOSE_TIP_INDEX = 1
        private const val NOSE_BRIDGE_INDEX = 6
        private const val LEFT_EYE_OUTER_INDEX = 33
        private const val RIGHT_EYE_OUTER_INDEX = 263
        private const val UPPER_INNER_LIP_INDEX = 13
        private const val LOWER_INNER_LIP_INDEX = 14
        private const val LEFT_IRIS_CENTER_INDEX = 468
        private const val RIGHT_IRIS_CENTER_INDEX = 473

        private val LEFT_EYE_INDICES = intArrayOf(
            33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246
        )

        private val RIGHT_EYE_INDICES = intArrayOf(
            362, 382, 381, 380, 374, 373, 390, 249, 263, 466, 388, 387, 386, 385, 384, 398
        )

        private val OUTER_LIPS_INDICES = intArrayOf(
            61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 409, 270, 269, 267, 0, 37, 39, 40, 185
        )

        private val INNER_LIPS_INDICES = intArrayOf(
            78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308, 415, 310, 311, 312, 13, 82, 81, 80, 191
        )

        private val FACE_OVAL_INDICES = intArrayOf(
            10, 338, 297, 332, 284, 251, 389, 356, 454,
            323, 361, 288, 397, 365, 379, 378, 400, 377,
            152, 148, 176, 149, 150, 136, 172, 58, 132,
            93, 234, 127, 162, 21, 54, 103, 67, 109
        )
    }
}
