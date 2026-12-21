package com.deskbot.app.vision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wraps MediaPipe [PoseLandmarker] in [RunningMode.VIDEO] using `pose_landmarker_lite.task`
 * for full-room, side-profile, and back-turned tracking beyond BlazeFace's ~2m range.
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

            // Prefer CPU delegate for PoseLandmarker Lite so it does not contend with
            // PreviewView + FaceLandmarker on Mali/mobile GPUs; fall back to GPU if needed.
            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe PoseLandmarker Lite initialized successfully (delegate=CPU)")
                return true
            }

            val gpuAttempt = createLandmarker(Delegate.GPU)
            if (gpuAttempt != null) {
                landmarker = gpuAttempt
                activeDelegateLabel = "GPU"
                Log.i(TAG, "MediaPipe PoseLandmarker Lite initialized successfully (delegate=GPU)")
                return true
            }

            Log.e(TAG, "MediaPipe PoseLandmarker Lite failed on both CPU and GPU: $lastInitError")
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

    fun detect(mpImage: MPImage): List<FaceDetectionData> {
        if (isClosed.get()) return emptyList()

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return emptyList()
            if (isClosed.get()) return emptyList()

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = maxOf(nowMs, lastSubmittedTimestampMs + 1L)
            lastSubmittedTimestampMs = monotonicTs

            val result: PoseLandmarkerResult = try {
                currentLandmarker.detectForVideo(mpImage, monotonicTs)
            } catch (t: Throwable) {
                Log.e(TAG, "PoseLandmarker detectForVideo failed (delegate=$activeDelegateLabel)", t)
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
            return extractPoseTargets(result)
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

    private fun extractPoseTargets(result: PoseLandmarkerResult): List<FaceDetectionData> {
        val rawPoses = result.landmarks()
        if (rawPoses.isEmpty()) return emptyList()

        val targets = ArrayList<FaceDetectionData>(rawPoses.size)
        for (i in rawPoses.indices) {
            val poseLandmarks = rawPoses[i]
            val mapped = poseLandmarks.map { lm ->
                PoseLandmarkInput(
                    x = lm.x(),
                    y = lm.y(),
                    visibility = lm.visibility().orElse(1f)
                )
            }
            val target = CoordinateMapper.computePoseTarget(mapped, id = i)
            if (target != null) {
                targets.add(target)
            }
        }
        return targets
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
