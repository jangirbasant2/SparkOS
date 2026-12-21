package com.deskbot.app.vision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

data class PoseOutput(
    val fullRoomTargets: List<FaceDetectionData> = emptyList(),
    val armFallbacks: List<HandDetectionData> = emptyList()
)

/**
 * Wraps MediaPipe [PoseLandmarker] Lite in [RunningMode.VIDEO] using GPU delegate with
 * automatic CPU fallback. Produces both full-room head/torso targets and forearm-to-wrist
 * fallbacks for gloved/partial-arm hand tracking.
 */
class MediaPipePoseTracker(
    private val context: Context,
    private val maxPoses: Int = 2
) : Closeable {

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private var landmarker: PoseLandmarker? = null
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
                Log.i(TAG, "MediaPipe PoseLandmarker Lite initialized (delegate=GPU)")
                return true
            }

            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe PoseLandmarker Lite initialized (delegate=CPU)")
                return true
            }

            Log.e(TAG, "MediaPipe PoseLandmarker Lite failed on GPU and CPU: $lastInitError")
            return false
        }
    }

    private fun createLandmarker(delegate: Delegate): PoseLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setDelegate(delegate)
                .setModelAssetPath(MODEL_ASSET_PATH)
                .build()

            val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(maxPoses)
                .setMinPoseDetectionConfidence(CONFIDENCE_THRESHOLD)
                .setMinPosePresenceConfidence(CONFIDENCE_THRESHOLD)
                .setMinTrackingConfidence(CONFIDENCE_THRESHOLD)
                .build()

            PoseLandmarker.createFromOptions(context.applicationContext, options)
        } catch (t: Throwable) {
            lastInitError = "${t::class.java.simpleName}: ${t.message}"
            Log.w(TAG, "Failed to initialize PoseLandmarker with delegate=$delegate", t)
            null
        }
    }

    fun detect(
        mpImage: MPImage,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): PoseOutput {
        if (isClosed.get()) return PoseOutput()

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return PoseOutput()
            if (isClosed.get()) return PoseOutput()

            val processingOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(rotationDegrees)
                .build()

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = maxOf(nowMs, lastSubmittedTimestampMs + 1L)
            lastSubmittedTimestampMs = monotonicTs

            val result: PoseLandmarkerResult = try {
                currentLandmarker.detectForVideo(mpImage, processingOptions, monotonicTs)
            } catch (t: Throwable) {
                Log.e(TAG, "PoseLandmarker detectForVideo failed (delegate=$activeDelegateLabel)", t)
                if (activeDelegateLabel == "GPU" && !hasSucceededOnce && fallbackToCpu()) {
                    val cpuLandmarker = landmarker ?: return PoseOutput()
                    val retryTs = maxOf(SystemClock.uptimeMillis(), lastSubmittedTimestampMs + 1L)
                    lastSubmittedTimestampMs = retryTs
                    runCatching {
                        cpuLandmarker.detectForVideo(mpImage, processingOptions, retryTs)
                    }.getOrNull() ?: return PoseOutput()
                } else {
                    return PoseOutput()
                }
            }

            hasSucceededOnce = true
            return extractPoseOutput(result, rotationDegrees, mirrorHorizontally)
        }
    }

    private fun fallbackToCpu(): Boolean {
        if (isClosed.get() || activeDelegateLabel == "CPU") return false
        Log.w(TAG, "Falling back PoseLandmarker from GPU to CPU delegate")
        closeInternal()
        val cpuAttempt = createLandmarker(Delegate.CPU)
        if (cpuAttempt != null) {
            landmarker = cpuAttempt
            activeDelegateLabel = "CPU"
            Log.i(TAG, "MediaPipe PoseLandmarker Lite recovered on CPU delegate")
            return true
        }
        return false
    }

    private fun extractPoseOutput(
        result: PoseLandmarkerResult,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): PoseOutput {
        val rawPoses = result.landmarks()
        if (rawPoses.isEmpty()) return PoseOutput()

        val targets = ArrayList<FaceDetectionData>(rawPoses.size)
        var primaryArmFallbacks: List<HandDetectionData> = emptyList()

        for (i in rawPoses.indices) {
            val poseLandmarks = rawPoses[i]
            val mapped = poseLandmarks.map { lm ->
                val upright = CoordinateMapper.rawToUprightPreview(
                    rawX = lm.x(),
                    rawY = lm.y(),
                    rotationDegrees = rotationDegrees,
                    mirrorHorizontally = mirrorHorizontally
                )
                val vis = lm.visibility().orElse(0f)
                PoseLandmarkInput(
                    x = upright.x,
                    y = upright.y,
                    visibility = vis,
                    presence = lm.presence().orElse(vis)
                )
            }
            CoordinateMapper.computePoseTarget(mapped, id = i)?.let(targets::add)

            if (i == 0) {
                // Input frame was unmirrored before MediaPipe, so anatomical sides stay unflipped
                primaryArmFallbacks = CoordinateMapper.extractPoseArmFallbacks(
                    landmarks = mapped,
                    poseInputIsMirrored = false
                )
            }
        }
        return PoseOutput(fullRoomTargets = targets, armFallbacks = primaryArmFallbacks)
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
            Log.w(TAG, "Error closing PoseLandmarker", t)
        } finally {
            landmarker = null
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        const val MODEL_ASSET_PATH = "pose_landmarker_lite.task"
        const val CONFIDENCE_THRESHOLD = 0.35f
    }
}
