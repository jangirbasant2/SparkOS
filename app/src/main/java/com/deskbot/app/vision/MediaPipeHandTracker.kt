package com.deskbot.app.vision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Wraps MediaPipe [HandLandmarker] in [RunningMode.VIDEO] with glove-friendly thresholds
 * (0.25/0.25/0.20), GPU delegate with automatic CPU fallback, and ROI retry support.
 */
class MediaPipeHandTracker(
    private val context: Context,
    private val maxHands: Int = 2
) : Closeable {

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private var landmarker: HandLandmarker? = null
    private var lastSubmittedTimestampMs = 0L
    private var hasSucceededOnce = false

    val framesProcessed = AtomicLong(0L)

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
                Log.i(TAG, "MediaPipe HandLandmarker initialized (delegate=GPU, numHands=$maxHands, conf=0.25/0.25/0.20)")
                return true
            }

            val cpuAttempt = createLandmarker(Delegate.CPU)
            if (cpuAttempt != null) {
                landmarker = cpuAttempt
                activeDelegateLabel = "CPU"
                Log.i(TAG, "MediaPipe HandLandmarker initialized (delegate=CPU, numHands=$maxHands, conf=0.25/0.25/0.20)")
                return true
            }

            Log.e(TAG, "MediaPipe HandLandmarker failed on GPU and CPU: $lastInitError")
            return false
        }
    }

    private fun createLandmarker(delegate: Delegate): HandLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setDelegate(delegate)
                .setModelAssetPath(MODEL_ASSET_PATH)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(maxHands)
                .setMinHandDetectionConfidence(MIN_DETECTION_CONFIDENCE)
                .setMinHandPresenceConfidence(MIN_PRESENCE_CONFIDENCE)
                .setMinTrackingConfidence(MIN_TRACKING_CONFIDENCE)
                .build()

            HandLandmarker.createFromOptions(context.applicationContext, options)
        } catch (t: Throwable) {
            lastInitError = "${t::class.java.simpleName}: ${t.message}"
            Log.w(TAG, "Failed to initialize HandLandmarker with delegate=$delegate", t)
            null
        }
    }

    fun detect(
        mpImage: MPImage,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): List<HandDetectionData> {
        val result = runDetect(mpImage, rotationDegrees) ?: return emptyList()
        return extractHands(result, rotationDegrees, mirrorHorizontally, crop = null, frameW = 0, frameH = 0)
    }

    /**
     * Runs detection on an upright contrast-enhanced cropped wrist ROI (already rotated & mirrored),
     * mapping returned landmarks back into full-frame normalized coordinates.
     */
    fun detectInUprightRoi(
        roiMpImage: MPImage,
        crop: PixelCropRect,
        uprightFrameWidth: Int,
        uprightFrameHeight: Int,
        isMirrored: Boolean
    ): List<HandDetectionData> {
        val result = runDetect(roiMpImage, rotationDegrees = 0) ?: return emptyList()
        return extractHands(
            result = result,
            rotationDegrees = 0,
            mirrorHorizontally = false,
            crop = crop,
            frameW = uprightFrameWidth,
            frameH = uprightFrameHeight,
            roiAlreadyMirrored = isMirrored
        )
    }

    private fun runDetect(mpImage: MPImage, rotationDegrees: Int): HandLandmarkerResult? {
        if (isClosed.get()) return null

        synchronized(lock) {
            val currentLandmarker = landmarker ?: return null
            if (isClosed.get()) return null

            val processingOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(rotationDegrees)
                .build()

            val nowMs = SystemClock.uptimeMillis()
            val monotonicTs = maxOf(nowMs, lastSubmittedTimestampMs + 1L)
            lastSubmittedTimestampMs = monotonicTs

            val result: HandLandmarkerResult = try {
                currentLandmarker.detectForVideo(mpImage, processingOptions, monotonicTs)
            } catch (t: Throwable) {
                Log.e(TAG, "HandLandmarker detectForVideo failed (delegate=$activeDelegateLabel)", t)
                if (activeDelegateLabel == "GPU" && !hasSucceededOnce && fallbackToCpu()) {
                    val cpuLandmarker = landmarker ?: return null
                    val retryTs = maxOf(SystemClock.uptimeMillis(), lastSubmittedTimestampMs + 1L)
                    lastSubmittedTimestampMs = retryTs
                    runCatching {
                        cpuLandmarker.detectForVideo(mpImage, processingOptions, retryTs)
                    }.getOrNull() ?: return null
                } else {
                    return null
                }
            }

            hasSucceededOnce = true
            framesProcessed.incrementAndGet()
            return result
        }
    }

    private fun fallbackToCpu(): Boolean {
        if (isClosed.get() || activeDelegateLabel == "CPU") return false
        Log.w(TAG, "Falling back HandLandmarker from GPU to CPU delegate")
        closeInternal()
        val cpuAttempt = createLandmarker(Delegate.CPU)
        if (cpuAttempt != null) {
            landmarker = cpuAttempt
            activeDelegateLabel = "CPU"
            Log.i(TAG, "MediaPipe HandLandmarker recovered on CPU delegate")
            return true
        }
        return false
    }

    private fun extractHands(
        result: HandLandmarkerResult,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean,
        crop: PixelCropRect?,
        frameW: Int,
        frameH: Int,
        roiAlreadyMirrored: Boolean = false
    ): List<HandDetectionData> {
        val rawHands = result.landmarks()
        if (rawHands.isEmpty()) return emptyList()
        val handednessLists = result.handedness()

        return buildList(rawHands.size) {
            for (i in rawHands.indices) {
                val lmList = rawHands[i]
                if (lmList.isEmpty()) continue

                val points = lmList.map { lm ->
                    if (crop != null && frameW > 0 && frameH > 0) {
                        val mapped = CoordinateMapper.mapRoiPointToFrame(
                            roiX = lm.x(),
                            roiY = lm.y(),
                            crop = crop,
                            frameWidth = frameW,
                            frameHeight = frameH
                        )
                        HandLandmarkPoint(mapped.x, mapped.y, lm.z())
                    } else {
                        val pt = CoordinateMapper.rawToUprightPreview(
                            rawX = lm.x(),
                            rawY = lm.y(),
                            rotationDegrees = rotationDegrees,
                            mirrorHorizontally = mirrorHorizontally
                        )
                        HandLandmarkPoint(
                            x = pt.x.coerceIn(0f, 1f),
                            y = pt.y.coerceIn(0f, 1f),
                            z = lm.z()
                        )
                    }
                }

                val category = handednessLists.getOrNull(i)?.firstOrNull()
                // Full-frame input is unmirrored so raw handedness matches physical side;
                // cropped upright ROI is already mirrored on front camera, so flip only then.
                val resolvedHandedness = HandFingerAnalyzer.resolveHandedness(
                    rawCategoryName = category?.categoryName(),
                    isMirrored = if (crop != null) roiAlreadyMirrored else false
                )
                val fingerStates = HandFingerAnalyzer.extractFingerStates(points)

                add(
                    HandDetectionData(
                        handIndex = i,
                        handedness = resolvedHandedness,
                        confidence = category?.score() ?: 0f,
                        landmarks = points,
                        boneConnections = HAND_CONNECTIONS_LIST,
                        fingers = fingerStates,
                        raisedFingerCount = fingerStates.raisedCount,
                        trackingSource = TrackingSource.HAND_SKELETON,
                        wristPoint = points.firstOrNull()
                    )
                )
            }
        }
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
            Log.w(TAG, "Error closing HandLandmarker", t)
        } finally {
            landmarker = null
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        const val MODEL_ASSET_PATH = "hand_landmarker.task"
        const val MIN_DETECTION_CONFIDENCE = 0.25f
        const val MIN_PRESENCE_CONFIDENCE = 0.25f
        const val MIN_TRACKING_CONFIDENCE = 0.20f

        private val HAND_CONNECTIONS_LIST: List<Pair<Int, Int>> by lazy {
            HandLandmarker.HAND_CONNECTIONS.map { it.start() to it.end() }
        }
    }
}
