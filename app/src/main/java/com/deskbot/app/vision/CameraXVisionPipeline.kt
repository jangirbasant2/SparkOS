package com.deskbot.app.vision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.vision.gestures.GestureRecognizerEngine
import com.deskbot.app.vision.recognition.FaceRecognitionTracker
import com.deskbot.app.voice.VoiceGesturePromptBridge
import com.google.mediapipe.framework.image.BitmapImageBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Zero-queue, parallel CameraX + MediaPipe vision pipeline:
 * - ImageAnalysis copies RGBA_8888 pixels into pre-allocated buffers (zero per-frame Bitmap
 *   allocations) and closes `ImageProxy` immediately in `finally`.
 * - FaceLandmarker, HandLandmarker (downscaled 480x270), and PoseLandmarker Lite (320x180,
 *   throttled) run on independent single-thread executors gated by `isFaceBusy`, `isHandBusy`,
 *   and `isPoseBusy` AtomicBooleans so stale frames are dropped immediately instead of queueing.
 */
class CameraXVisionPipeline(
    context: Context,
    initialLens: CameraLens = CameraLens.FRONT,
    initialHandTrackingEnabled: Boolean = true,
    initialGloveAssistedEnabled: Boolean = true,
    initialCameraSensorEnabled: Boolean = true,
    faceRecognitionTracker: FaceRecognitionTracker? = null,
    gestureRecognizerEngine: GestureRecognizerEngine? = null,
    voiceGestureBridge: VoiceGesturePromptBridge? = null
) : VisionPipeline {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DeskBot-ImageAnalysis").apply { priority = Thread.NORM_PRIORITY + 1 }
    }
    private val faceExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DeskBot-FaceWorker").apply { priority = Thread.NORM_PRIORITY }
    }
    private val handExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DeskBot-HandWorker").apply { priority = Thread.NORM_PRIORITY }
    }
    private val poseExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DeskBot-PoseWorker").apply { priority = Thread.NORM_PRIORITY }
    }
    private val trackerInitExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DeskBot-TrackerInit").apply { priority = Thread.NORM_PRIORITY }
    }
    private val trackerInitLock = Any()

    private val _results = MutableStateFlow(VisionResult())
    override val results: StateFlow<VisionResult> = _results.asStateFlow()

    private val _pipelineState = MutableStateFlow<VisionPipelineState>(VisionPipelineState.Idle)
    override val pipelineState: StateFlow<VisionPipelineState> = _pipelineState.asStateFlow()

    private val _activeLens = MutableStateFlow(initialLens)
    override val activeLens: StateFlow<CameraLens> = _activeLens.asStateFlow()

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var imageAnalysisUseCase: ImageAnalysis? = null
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var boundPreviewView: PreviewView? = null
    private var observedPreviewView: PreviewView? = null

    @Volatile
    private var faceTracker: MediaPipeFaceTracker? = null
    @Volatile
    private var poseTracker: MediaPipePoseTracker? = null
    @Volatile
    private var handTracker: MediaPipeHandTracker? = null
    private val coordinator = HybridVisionCoordinator(
        faceRecognitionTracker = faceRecognitionTracker,
        gestureRecognizerEngine = gestureRecognizerEngine,
        voiceGestureBridge = voiceGestureBridge
    )
    private var customHandAnalyzer: HandTrackerAnalyzer? = null

    @Volatile
    private var blendshapesEnabled = true

    @Volatile
    private var handTrackingEnabled = initialHandTrackingEnabled

    @Volatile
    private var gloveAssistedEnabled = initialGloveAssistedEnabled

    @Volatile
    private var cameraSensorEnabled = initialCameraSensorEnabled

    @Volatile
    private var pausedForMinimize = false

    @Volatile
    private var mediaPipeInitError: String? = null
    private val trackerInitQueued = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

    // Strict drop-if-busy gates (zero frame queueing)
    private val isFaceBusy = AtomicBoolean(false)
    private val isHandBusy = AtomicBoolean(false)
    private val isPoseBusy = AtomicBoolean(false)

    // Shared fast status for scheduling Face probe & Pose throttling
    private val latestFaceCount = AtomicInteger(0)
    private val latestPoseTargetCount = AtomicInteger(0)
    private val latestHandSkeletonCount = AtomicInteger(0)
    private val frameSequence = AtomicLong(0L)

    @Volatile
    private var latestArmFallbacks: List<HandDetectionData> = emptyList()
    @Volatile
    private var lastRoiRetryMs: Long = 0L
    @Volatile
    private var lastHandDispatchMs: Long = 0L

    // Pre-allocated staging & per-worker bitmaps (owned exclusively while worker busy flag is true)
    private var rawStagingBitmap: Bitmap? = null
    private var packedRowBuffer: ByteBuffer? = null
    private var rowCopyScratch: ByteArray? = null

    private var faceWorkBitmap: Bitmap? = null
    private val faceWorkCanvas = Canvas()
    private val faceScalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val faceSrcRect = Rect()
    private val faceDstRect = Rect()

    private var handWorkBitmap: Bitmap? = null
    private val handWorkCanvas = Canvas()
    private val handScalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val handSrcRect = Rect()
    private val handDstRect = Rect()

    private var handRoiBitmap: Bitmap? = null
    private val handRoiCanvas = Canvas()
    private val handRoiMatrix = Matrix()
    private val handRoiContrastPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    1.45f, 0f, 0f, 0f, -36f,
                    0f, 1.45f, 0f, 0f, -36f,
                    0f, 0f, 1.45f, 0f, -36f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    private var poseWorkBitmap: Bitmap? = null
    private val poseWorkCanvas = Canvas()
    private val poseScalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val poseSrcRect = Rect()
    private val poseDstRect = Rect()

    // Phase 4: Low-data upright frame snapshot buffer (compressed off analysisExecutor)
    private val voiceSnapshotEnabled = AtomicBoolean(false)
    private val voiceSnapshotUrgent = AtomicBoolean(false)
    private val voiceSnapshotLock = Any()
    private var voiceSnapshotBitmap: Bitmap? = null
    private var voiceCompressBuffer: Bitmap? = null
    private val voiceSnapshotCanvas = Canvas()
    private val voiceSnapshotMatrix = Matrix()
    private val voiceSnapshotPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // 2-second diagnostics counters under DeskBotVision
    private val diagLock = Any()
    private var diagWindowStartMs = 0L
    private var diagCameraFrames = 0
    private var diagFaceSamples = 0
    private var diagFaceLatencySumMs = 0L
    private var diagHandSamples = 0
    private var diagHandLatencySumMs = 0L
    private val skippedFaceFrames = AtomicLong(0L)
    private val skippedHandFrames = AtomicLong(0L)
    private val skippedPoseFrames = AtomicLong(0L)

    private val previewStreamObserver = Observer<PreviewView.StreamState> { streamState ->
        Log.i(TAG, "PreviewStreamState=$streamState (lens=${_activeLens.value.displayLabel})")
    }

    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            updateTargetRotations()
        }
    }

    init {
        displayManager.registerDisplayListener(displayListener, mainHandler)
    }

    override fun bind(
        lifecycleOwner: LifecycleOwner,
        lens: CameraLens
    ) {
        if (isReleased.get()) return
        boundLifecycleOwner = lifecycleOwner
        _activeLens.value = lens

        if (!cameraSensorEnabled) {
            Log.i(TAG, "bind() skipped: Camera Sensor is OFF in Settings")
            releaseCameraHardwareOnly(VisionPipelineState.CameraOff)
            return
        }
        if (pausedForMinimize) {
            Log.i(TAG, "bind() deferred: Spark is minimized")
            releaseCameraHardwareOnly(VisionPipelineState.Idle)
            return
        }

        val hasCameraPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        Log.i(TAG, "bind() requested: lens=${lens.displayLabel}, cameraPermissionGranted=$hasCameraPerm")

        if (!hasCameraPerm) {
            _pipelineState.value = VisionPipelineState.PermissionRequired
            return
        }

        _pipelineState.value = VisionPipelineState.Initializing
        ensureTrackersInitializedAsync()

        val providerFuture = ProcessCameraProvider.getInstance(appContext)
        providerFuture.addListener(
            {
                if (isReleased.get()) return@addListener
                try {
                    cameraProvider = providerFuture.get()
                    bindCameraUseCases()
                } catch (t: Throwable) {
                    Log.e(TAG, "CameraProvider initialization failed", t)
                    _pipelineState.value = VisionPipelineState.Error(
                        t.message ?: "Unable to open camera provider"
                    )
                }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    override fun switchCamera(): CameraLens {
        val next = _activeLens.value.toggled()
        _activeLens.value = next
        latestFaceCount.set(0)
        latestHandSkeletonCount.set(0)
        latestArmFallbacks = emptyList()
        coordinator.reset()
        _results.value = VisionResult(isMirrored = next == CameraLens.FRONT)
        val owner = boundLifecycleOwner
        if (owner != null) {
            bind(owner, next)
        }
        return next
    }

    override fun updatePreviewSurface(previewView: PreviewView?) {
        if (boundPreviewView === previewView) return
        detachStreamObserver()
        boundPreviewView = previewView
        if (previewView != null) {
            attachStreamObserver(previewView)
        }
        if (cameraProvider != null && boundLifecycleOwner != null && cameraSensorEnabled && !pausedForMinimize) {
            bindCameraUseCases()
        }
    }

    override fun setCameraSensorEnabled(enabled: Boolean) {
        if (cameraSensorEnabled == enabled) return
        cameraSensorEnabled = enabled
        Log.i(TAG, "Settings Camera Sensor toggled -> enabled=$enabled")
        if (!enabled) {
            releaseCameraHardwareOnly(VisionPipelineState.CameraOff)
        } else if (!pausedForMinimize) {
            val owner = boundLifecycleOwner
            if (owner != null) {
                bind(owner, _activeLens.value)
            }
        }
    }

    override fun setPausedForMinimize(paused: Boolean) {
        if (pausedForMinimize == paused) return
        pausedForMinimize = paused
        Log.i(TAG, "Minimize camera pause -> paused=$paused (sensorEnabled=$cameraSensorEnabled)")
        if (paused) {
            if (cameraSensorEnabled) {
                releaseCameraHardwareOnly(VisionPipelineState.Idle)
            }
        } else if (cameraSensorEnabled) {
            val owner = boundLifecycleOwner
            if (owner != null) {
                bind(owner, _activeLens.value)
            }
        } else {
            _pipelineState.value = VisionPipelineState.CameraOff
        }
    }

    private fun releaseCameraHardwareOnly(nextState: VisionPipelineState) {
        detachStreamObserver()
        val unbindTask = Runnable {
            runCatching { cameraProvider?.unbindAll() }
            previewUseCase = null
            imageAnalysisUseCase = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            unbindTask.run()
        } else {
            mainHandler.post(unbindTask)
        }
        latestFaceCount.set(0)
        latestPoseTargetCount.set(0)
        latestHandSkeletonCount.set(0)
        latestArmFallbacks = emptyList()
        coordinator.reset()
        synchronized(voiceSnapshotLock) {
            voiceSnapshotBitmap?.recycle()
            voiceSnapshotBitmap = null
        }
        _results.value = VisionResult(isMirrored = _activeLens.value == CameraLens.FRONT)
        _pipelineState.value = nextState
    }

    override fun setBlendshapesEnabled(enabled: Boolean) {
        if (blendshapesEnabled == enabled) return
        blendshapesEnabled = enabled
        val previous = faceTracker
        faceTracker = null
        faceExecutor.execute { runCatching { previous?.close() } }
        if (boundLifecycleOwner != null) {
            ensureTrackersInitializedAsync()
        }
    }

    override fun setHandTrackingEnabled(enabled: Boolean) {
        if (handTrackingEnabled == enabled) return
        handTrackingEnabled = enabled
        if (!enabled) {
            latestHandSkeletonCount.set(0)
            coordinator.onHandsDetected(emptyList(), 0L, SystemClock.uptimeMillis())
        }
    }

    override fun setGloveAssistedHandTracking(enabled: Boolean) {
        gloveAssistedEnabled = enabled
        if (!enabled) {
            latestArmFallbacks = emptyList()
        }
    }

    override fun attachHandTracker(analyzer: HandTrackerAnalyzer?) {
        customHandAnalyzer = analyzer
    }

    override fun onMicAudioTransient(rmsDelta: Float, rmsLevel: Float) {
        coordinator.onMicAudioTransient(rmsDelta, rmsLevel)
    }

    override fun onVoiceBangTranscript(transcript: String) {
        coordinator.onVoiceBangTranscript(transcript)
    }

    override fun setVoiceSnapshotEnabled(enabled: Boolean) {
        voiceSnapshotEnabled.set(enabled)
        if (enabled) {
            voiceSnapshotUrgent.set(true)
        }
    }

    override fun requestImmediateVoiceSnapshot() {
        voiceSnapshotUrgent.set(true)
    }

    override fun captureLatestJpegSnapshot(maxDimension: Int, quality: Int): ByteArray? {
        val copyBmp = synchronized(voiceSnapshotLock) {
            val src = voiceSnapshotBitmap ?: return null
            if (src.isRecycled) return null
            val existing = voiceCompressBuffer
            val buf = if (existing != null &&
                !existing.isRecycled &&
                existing.width == src.width &&
                existing.height == src.height
            ) {
                existing
            } else {
                existing?.recycle()
                Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                    .also { voiceCompressBuffer = it }
            }
            Canvas(buf).drawBitmap(src, 0f, 0f, null)
            buf
        }
        val bos = ByteArrayOutputStream(24 * 1024)
        return if (copyBmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), bos)) {
            bos.toByteArray()
        } else {
            null
        }
    }

    private fun updateVoiceSnapshotBuffer(
        staging: Bitmap,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ) {
        val rawW = staging.width
        val rawH = staging.height
        val swap = rotationDegrees == 90 || rotationDegrees == 270
        val uprightW = if (swap) rawH else rawW
        val uprightH = if (swap) rawW else rawH
        val scale = if (maxOf(uprightW, uprightH) > VOICE_SNAPSHOT_MAX_DIM) {
            VOICE_SNAPSHOT_MAX_DIM.toFloat() / maxOf(uprightW, uprightH).toFloat()
        } else {
            1f
        }
        val dstW = (uprightW * scale).toInt().coerceAtLeast(1)
        val dstH = (uprightH * scale).toInt().coerceAtLeast(1)

        synchronized(voiceSnapshotLock) {
            val existing = voiceSnapshotBitmap
            val target = if (existing != null &&
                !existing.isRecycled &&
                existing.width == dstW &&
                existing.height == dstH
            ) {
                existing
            } else {
                existing?.recycle()
                Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
                    .also { voiceSnapshotBitmap = it }
            }

            voiceSnapshotMatrix.reset()
            voiceSnapshotMatrix.postTranslate(-rawW * 0.5f, -rawH * 0.5f)
            if (rotationDegrees != 0) voiceSnapshotMatrix.postRotate(rotationDegrees.toFloat())
            if (mirrorHorizontally) voiceSnapshotMatrix.postScale(-1f, 1f)
            voiceSnapshotMatrix.postTranslate(uprightW * 0.5f, uprightH * 0.5f)
            voiceSnapshotMatrix.postScale(scale, scale)

            voiceSnapshotCanvas.setBitmap(target)
            voiceSnapshotCanvas.drawBitmap(staging, voiceSnapshotMatrix, voiceSnapshotPaint)
        }
    }

    private fun attachStreamObserver(previewView: PreviewView) {
        val owner = boundLifecycleOwner ?: return
        observedPreviewView = previewView
        mainHandler.post {
            if (!isReleased.get() && observedPreviewView === previewView) {
                previewView.previewStreamState.removeObserver(previewStreamObserver)
                previewView.previewStreamState.observe(owner, previewStreamObserver)
            }
        }
    }

    private fun detachStreamObserver() {
        val prev = observedPreviewView ?: return
        observedPreviewView = null
        mainHandler.post {
            prev.previewStreamState.removeObserver(previewStreamObserver)
        }
    }

    private fun ensureTrackersInitializedAsync() {
        if (isReleased.get()) return
        if (!trackerInitQueued.compareAndSet(false, true)) return
        trackerInitExecutor.execute {
            try {
                if (!isReleased.get()) {
                    ensureTrackersInitialized()
                    updatePipelineStateAfterInit()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Background MediaPipe initialization failed", t)
                mediaPipeInitError = t.message ?: "MediaPipe init failed"
                updatePipelineStateAfterInit()
            } finally {
                trackerInitQueued.set(false)
            }
        }
    }

    private fun updatePipelineStateAfterInit() {
        if (isReleased.get()) return
        val initError = mediaPipeInitError
        val lens = _activeLens.value
        val currentState = _pipelineState.value
        if (initError != null && faceTracker == null && poseTracker == null) {
            _pipelineState.value = VisionPipelineState.Error("MediaPipe error: $initError")
        } else if (cameraProvider != null || currentState is VisionPipelineState.Running) {
            val delegateSummary = faceTracker?.activeDelegateLabel
                ?: handTracker?.activeDelegateLabel
                ?: poseTracker?.activeDelegateLabel
                ?: if (trackerInitQueued.get()) "INIT" else "NO-MP"
            _pipelineState.value = VisionPipelineState.Running(
                activeLens = lens,
                delegateLabel = delegateSummary
            )
        }
    }

    private fun ensureTrackersInitialized() = synchronized(trackerInitLock) {
        mediaPipeInitError = null

        if (faceTracker == null) {
            val candidate = MediaPipeFaceTracker(
                context = appContext,
                outputBlendshapes = blendshapesEnabled,
                maxFaces = 2
            )
            if (candidate.initialize()) {
                faceTracker = candidate
                updatePipelineStateAfterInit()
            } else {
                mediaPipeInitError = candidate.lastInitError ?: "Failed to load face_landmarker.task"
                candidate.close()
            }
        }

        if (handTracker == null) {
            val candidate = MediaPipeHandTracker(
                context = appContext,
                maxHands = 2
            )
            if (candidate.initialize()) {
                handTracker = candidate
                updatePipelineStateAfterInit()
            } else {
                val err = candidate.lastInitError ?: "Failed to load hand_landmarker.task"
                mediaPipeInitError = listOfNotNull(mediaPipeInitError, err).joinToString(" | ")
                candidate.close()
            }
        }

        if (poseTracker == null) {
            val candidate = MediaPipePoseTracker(
                context = appContext,
                maxPoses = 2
            )
            if (candidate.initialize()) {
                poseTracker = candidate
            } else {
                val err = candidate.lastInitError ?: "Failed to load pose_landmarker_lite.task"
                mediaPipeInitError = listOfNotNull(mediaPipeInitError, err).joinToString(" | ")
                candidate.close()
            }
        }

        Log.i(
            TAG,
            "Zero-Queue Pipeline ready: face=${faceTracker?.activeDelegateLabel ?: "FAILED"}, hand=${handTracker?.activeDelegateLabel ?: "FAILED"}, pose=${poseTracker?.activeDelegateLabel ?: "FAILED"}"
        )
    }

    private fun bindCameraUseCases() {
        if (isReleased.get() || !cameraSensorEnabled || pausedForMinimize) return
        val provider = cameraProvider ?: return
        val owner = boundLifecycleOwner ?: return

        val lens = _activeLens.value
        val cameraSelector = if (lens == CameraLens.FRONT) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        if (!provider.hasCamera(cameraSelector)) {
            val msg = "Selected ${lens.displayLabel} camera unavailable"
            Log.e(TAG, msg)
            _pipelineState.value = VisionPipelineState.Error(msg)
            return
        }

        val currentRotation = currentDisplayRotation()

        val previewResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .build()

        val analysisResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(TARGET_ANALYSIS_WIDTH, TARGET_ANALYSIS_HEIGHT),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val targetFpsRange = chooseSupportedFpsRange(lens)
        val analysisBuilder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(analysisResolutionSelector)
            .setTargetRotation(currentRotation)
        applyFpsRangeIfSupported(analysisBuilder, targetFpsRange)
        val analysis = analysisBuilder
            .build()
            .also { useCase ->
                useCase.setAnalyzer(analysisExecutor) { imageProxy ->
                    analyzeFrameZeroQueue(imageProxy, lens == CameraLens.FRONT)
                }
            }

        val surfaceView = boundPreviewView
        val useCases = mutableListOf<UseCase>(analysis)
        val preview = if (surfaceView != null) {
            attachStreamObserver(surfaceView)
            val previewBuilder = Preview.Builder()
                .setResolutionSelector(previewResolutionSelector)
                .setTargetRotation(currentRotation)
            applyFpsRangeIfSupported(previewBuilder, targetFpsRange)
            previewBuilder
                .build()
                .also { p ->
                    p.surfaceProvider = surfaceView.surfaceProvider
                    useCases.add(0, p)
                }
        } else {
            null
        }

        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, cameraSelector, *useCases.toTypedArray())
            previewUseCase = preview
            imageAnalysisUseCase = analysis

            val previewRes = preview?.resolutionInfo?.resolution
            val analysisRes = analysis.resolutionInfo?.resolution
            Log.i(
                TAG,
                "CameraX bound: lens=${lens.displayLabel}, previewRes=${previewRes?.width}x${previewRes?.height}, analysisRes=${analysisRes?.width}x${analysisRes?.height}, rotation=$currentRotation, delegates=[face=${faceTracker?.activeDelegateLabel ?: "OFF"}, hand=${handTracker?.activeDelegateLabel ?: "OFF"}, pose=${poseTracker?.activeDelegateLabel ?: "OFF"}]"
            )

            val initError = mediaPipeInitError
            _pipelineState.value = if (initError != null && faceTracker == null && poseTracker == null) {
                VisionPipelineState.Error("MediaPipe error: $initError")
            } else {
                val delegateSummary = faceTracker?.activeDelegateLabel
                    ?: handTracker?.activeDelegateLabel
                    ?: poseTracker?.activeDelegateLabel
                    ?: if (trackerInitQueued.get()) "INIT" else "NO-MP"
                VisionPipelineState.Running(
                    activeLens = lens,
                    delegateLabel = delegateSummary
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to bind CameraX use cases", t)
            _pipelineState.value = VisionPipelineState.Error(t.message ?: "Camera bind failed")
        }
    }

    private fun chooseSupportedFpsRange(lens: CameraLens): Range<Int>? {
        return runCatching {
            val camMgr = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val facing = if (lens == CameraLens.FRONT) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            val camId = camMgr.cameraIdList.firstOrNull { id ->
                camMgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == facing
            } ?: return@runCatching null
            val ranges = camMgr.getCameraCharacteristics(camId)
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return@runCatching null
            // Prefer ranges with high upper bound (24..30 FPS) and >=15 FPS floor so AE stays fluid
            ranges
                .filter { it.upper >= 24 && it.lower in 15..30 }
                .maxWithOrNull(compareBy<Range<Int>> { it.lower }.thenBy { it.upper })
        }.getOrNull()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun <T> applyFpsRangeIfSupported(
        builder: androidx.camera.core.ExtendableBuilder<T>,
        range: Range<Int>?
    ) {
        if (range == null) return
        runCatching {
            Camera2Interop.Extender(builder)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
        }
    }

    private fun analyzeFrameZeroQueue(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean
    ) {
        val captureMs = SystemClock.uptimeMillis()
        val rawW = imageProxy.width
        val rawH = imageProxy.height
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees

        val staging: Bitmap
        try {
            if (isReleased.get() || !cameraSensorEnabled || pausedForMinimize) return
            staging = copyRgbaImageProxyToStagingBitmap(imageProxy)
        } catch (t: Throwable) {
            Log.e(TAG, "ImageProxy RGBA copy failed", t)
            return
        } finally {
            imageProxy.close()
        }

        val swapDimensions = rotationDegrees == 90 || rotationDegrees == 270
        val uprightW = if (swapDimensions) rawH else rawW
        val uprightH = if (swapDimensions) rawW else rawH

        val previewInfo = previewUseCase?.resolutionInfo
        val previewRes = previewInfo?.resolution
        val previewRot = previewInfo?.rotationDegrees ?: 0
        val previewSwap = previewRot == 90 || previewRot == 270
        val previewUprightW = if (previewRes != null) {
            if (previewSwap) previewRes.height else previewRes.width
        } else {
            0
        }
        val previewUprightH = if (previewRes != null) {
            if (previewSwap) previewRes.width else previewRes.height
        } else {
            0
        }

        val seq = frameSequence.incrementAndGet()

        // Capture upright compact snapshot for Phase 4 Gemini Live vision stream (0.0ms overhead when OFF)
        if (voiceSnapshotEnabled.get() && (voiceSnapshotUrgent.compareAndSet(true, false) || seq % VOICE_SNAPSHOT_FRAME_STRIDE == 0L)) {
            updateVoiceSnapshotBuffer(
                staging = staging,
                rotationDegrees = rotationDegrees,
                mirrorHorizontally = mirrorHorizontally
            )
        }

        // 1. Face Worker (downscaled 640x360, guarded by isFaceBusy; when locked in FULL-ROOM, probe every 8th frame)
        val activeFaceTracker = faceTracker
        val inFullRoomMode = latestFaceCount.get() == 0 && latestPoseTargetCount.get() > 0
        val shouldRunFace = !inFullRoomMode || (seq % FACE_PROBE_IN_FULL_ROOM_INTERVAL == 0L)
        if (activeFaceTracker != null && shouldRunFace) {
            if (isFaceBusy.compareAndSet(false, true)) {
                try {
                    val faceBmp = downscaleIntoReusableBitmap(
                        src = staging,
                        existing = faceWorkBitmap,
                        canvas = faceWorkCanvas,
                        paint = faceScalePaint,
                        srcRect = faceSrcRect,
                        dstRect = faceDstRect,
                        maxDimension = FACE_MAX_DIMENSION
                    ).also { faceWorkBitmap = it }
                    faceExecutor.execute {
                        try {
                            if (!isReleased.get()) {
                                val mpImage = BitmapImageBuilder(faceBmp).build()
                                val faces = activeFaceTracker.detect(mpImage, rotationDegrees, mirrorHorizontally)
                                latestFaceCount.set(faces.size)
                                val nowMs = SystemClock.uptimeMillis()
                                val faceLatency = (nowMs - captureMs).coerceAtLeast(0L)
                                coordinator.onFaceDetected(faces, faceLatency, nowMs)
                                recordFaceSample(faceLatency)
                                publishSnapshot(
                                    uprightW = uprightW,
                                    uprightH = uprightH,
                                    previewW = previewUprightW,
                                    previewH = previewUprightH,
                                    isMirrored = mirrorHorizontally
                                )
                                customHandAnalyzer?.analyzeHandsAsync(mpImage, nowMs)
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "Face worker exception", t)
                        } finally {
                            isFaceBusy.set(false)
                        }
                    }
                } catch (t: Throwable) {
                    isFaceBusy.set(false)
                    Log.e(TAG, "Face dispatch failed", t)
                }
            } else {
                skippedFaceFrames.incrementAndGet()
            }
        }

        // 2. Hand Worker (downscaled 320x180, yielded between Face passes so Face keeps >=15 FPS)
        val activeHandTracker = handTracker
        val nowDispatchMs = SystemClock.uptimeMillis()
        if (handTrackingEnabled && activeHandTracker != null && (nowDispatchMs - lastHandDispatchMs) >= HAND_DISPATCH_MIN_INTERVAL_MS) {
            if (isHandBusy.compareAndSet(false, true)) {
                lastHandDispatchMs = nowDispatchMs
                try {
                    val handBmp = downscaleIntoReusableBitmap(
                        src = staging,
                        existing = handWorkBitmap,
                        canvas = handWorkCanvas,
                        paint = handScalePaint,
                        srcRect = handSrcRect,
                        dstRect = handDstRect,
                        maxDimension = HAND_MAX_DIMENSION
                    ).also { handWorkBitmap = it }

                    handExecutor.execute {
                        try {
                            if (!isReleased.get() && handTrackingEnabled) {
                                val mpImage = BitmapImageBuilder(handBmp).build()
                                var hands = activeHandTracker.detect(mpImage, rotationDegrees, mirrorHorizontally)
                                latestHandSkeletonCount.set(hands.size)

                                // Throttled contrast-enhanced ROI retry ONLY when 0 hands detected (avoids stalling active Face+Hand GPU)
                                if (gloveAssistedEnabled && hands.isEmpty()) {
                                    val nowRoi = SystemClock.uptimeMillis()
                                    if (nowRoi - lastRoiRetryMs >= ROI_RETRY_COOLDOWN_MS) {
                                        val missedWrist = findMissedPoseWristAnchor(hands, latestArmFallbacks)
                                        if (missedWrist != null) {
                                            lastRoiRetryMs = nowRoi
                                            val roiHands = runWristRoiRetry(
                                                tracker = activeHandTracker,
                                                sourceRawBitmap = handBmp,
                                                wristAnchor = missedWrist,
                                                rotationDegrees = rotationDegrees,
                                                mirrorHorizontally = mirrorHorizontally
                                            )
                                            if (roiHands.isNotEmpty()) {
                                                hands = mergeDetectedHands(hands, roiHands)
                                                latestHandSkeletonCount.set(hands.size)
                                            }
                                        }
                                    }
                                }

                                val nowMs = SystemClock.uptimeMillis()
                                val handLatency = (nowMs - captureMs).coerceAtLeast(0L)
                                coordinator.onHandsDetected(hands, handLatency, nowMs)
                                recordHandSample(handLatency)
                                publishSnapshot(
                                    uprightW = uprightW,
                                    uprightH = uprightH,
                                    previewW = previewUprightW,
                                    previewH = previewUprightH,
                                    isMirrored = mirrorHorizontally
                                )
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "Hand worker exception", t)
                        } finally {
                            isHandBusy.set(false)
                        }
                    }
                } catch (t: Throwable) {
                    isHandBusy.set(false)
                    Log.e(TAG, "Hand dispatch failed", t)
                }
            } else {
                skippedHandFrames.incrementAndGet()
            }
        }

        // 3. Pose Worker (tiny 320x180, runs for FULL-ROOM when 0 faces OR every 3rd frame for glove wrist fallback)
        val activePoseTracker = poseTracker
        val needFullRoom = latestFaceCount.get() == 0
        val needArmFallback = gloveAssistedEnabled && handTrackingEnabled &&
            latestHandSkeletonCount.get() < 2 && (seq % POSE_ASSIST_FRAME_INTERVAL == 0L)

        if (activePoseTracker != null && (needFullRoom || needArmFallback)) {
            if (isPoseBusy.compareAndSet(false, true)) {
                try {
                    val poseBmp = downscaleIntoReusableBitmap(
                        src = staging,
                        existing = poseWorkBitmap,
                        canvas = poseWorkCanvas,
                        paint = poseScalePaint,
                        srcRect = poseSrcRect,
                        dstRect = poseDstRect,
                        maxDimension = POSE_MAX_DIMENSION
                    ).also { poseWorkBitmap = it }

                    poseExecutor.execute {
                        try {
                            if (!isReleased.get()) {
                                val mpImage = BitmapImageBuilder(poseBmp).build()
                                val poseOutput = activePoseTracker.detect(mpImage, rotationDegrees, mirrorHorizontally)
                                latestPoseTargetCount.set(poseOutput.fullRoomTargets.size)
                                latestArmFallbacks = poseOutput.armFallbacks
                                val nowMs = SystemClock.uptimeMillis()
                                coordinator.onPoseDetected(poseOutput, nowMs)
                                publishSnapshot(
                                    uprightW = uprightW,
                                    uprightH = uprightH,
                                    previewW = previewUprightW,
                                    previewH = previewUprightH,
                                    isMirrored = mirrorHorizontally
                                )
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "Pose worker exception", t)
                        } finally {
                            isPoseBusy.set(false)
                        }
                    }
                } catch (t: Throwable) {
                    isPoseBusy.set(false)
                    Log.e(TAG, "Pose dispatch failed", t)
                }
            } else {
                skippedPoseFrames.incrementAndGet()
            }
        }

        recordCameraFrameAndLogSummary(rawW, rawH, rotationDegrees)
    }

    private fun publishSnapshot(
        uprightW: Int,
        uprightH: Int,
        previewW: Int,
        previewH: Int,
        isMirrored: Boolean
    ) {
        if (isReleased.get()) return
        val snapshot = coordinator.buildSnapshot(
            handTrackingEnabled = handTrackingEnabled,
            gloveAssistEnabled = gloveAssistedEnabled,
            faceDelegate = faceTracker?.activeDelegateLabel ?: "OFF",
            handDelegate = handTracker?.activeDelegateLabel ?: "OFF",
            poseDelegate = poseTracker?.activeDelegateLabel ?: "OFF",
            frameWidth = uprightW,
            frameHeight = uprightH,
            previewWidth = previewW,
            previewHeight = previewH,
            isMirrored = isMirrored
        )
        _results.value = snapshot
    }

    private fun copyRgbaImageProxyToStagingBitmap(imageProxy: ImageProxy): Bitmap {
        val w = imageProxy.width
        val h = imageProxy.height
        val plane = imageProxy.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val expectedRowBytes = w * 4

        val existing = rawStagingBitmap
        val target = if (existing != null && existing.width == w && existing.height == h && !existing.isRecycled) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { rawStagingBitmap = it }
        }

        buffer.rewind()
        if (rowStride == expectedRowBytes) {
            target.copyPixelsFromBuffer(buffer)
            return target
        }

        val totalBytes = expectedRowBytes * h
        val packed = packedRowBuffer?.takeIf { it.capacity() >= totalBytes }
            ?: ByteBuffer.allocateDirect(totalBytes).also { packedRowBuffer = it }
        val scratch = rowCopyScratch?.takeIf { it.size >= expectedRowBytes }
            ?: ByteArray(expectedRowBytes).also { rowCopyScratch = it }

        packed.clear()
        for (row in 0 until h) {
            buffer.position(row * rowStride)
            buffer.get(scratch, 0, expectedRowBytes)
            packed.put(scratch, 0, expectedRowBytes)
        }
        packed.rewind()
        target.copyPixelsFromBuffer(packed)
        return target
    }

    private fun downscaleIntoReusableBitmap(
        src: Bitmap,
        existing: Bitmap?,
        canvas: Canvas,
        paint: Paint,
        srcRect: Rect,
        dstRect: Rect,
        maxDimension: Int
    ): Bitmap {
        val srcW = src.width
        val srcH = src.height
        val scale = if (maxOf(srcW, srcH) > maxDimension) {
            maxDimension.toFloat() / maxOf(srcW, srcH).toFloat()
        } else {
            1f
        }
        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)

        val target = if (existing != null && existing.width == dstW && existing.height == dstH && !existing.isRecycled) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        }
        srcRect.set(0, 0, srcW, srcH)
        dstRect.set(0, 0, dstW, dstH)
        canvas.setBitmap(target)
        canvas.drawBitmap(src, srcRect, dstRect, paint)
        return target
    }

    private fun findMissedPoseWristAnchor(
        detectedHands: List<HandDetectionData>,
        poseFallbacks: List<HandDetectionData>
    ): NormalizedPoint? {
        for (fallback in poseFallbacks) {
            val alreadyLocked = detectedHands.any { existing ->
                existing.handedness != Handedness.UNKNOWN && existing.handedness == fallback.handedness
            }
            if (!alreadyLocked) {
                val pt = fallback.palmPointerPoint ?: fallback.wristPoint
                // Only spend an ROI contrast retry when the hand is actively raised inside frame bounds
                if (pt != null && pt.y < 0.85f && pt.x in 0.05f..0.95f) {
                    return NormalizedPoint(pt.x, pt.y)
                }
            }
        }
        return null
    }

    private fun runWristRoiRetry(
        tracker: MediaPipeHandTracker,
        sourceRawBitmap: Bitmap,
        wristAnchor: NormalizedPoint,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): List<HandDetectionData> {
        val rawW = sourceRawBitmap.width
        val rawH = sourceRawBitmap.height
        val swap = rotationDegrees == 90 || rotationDegrees == 270
        val uprightW = if (swap) rawH else rawW
        val uprightH = if (swap) rawW else rawH

        val crop = CoordinateMapper.computeWristRoiCropRect(wristAnchor, uprightW, uprightH) ?: return emptyList()
        val roiBmp = handRoiBitmap?.takeIf { !it.isRecycled }
            ?: Bitmap.createBitmap(ROI_SIZE, ROI_SIZE, Bitmap.Config.ARGB_8888).also { handRoiBitmap = it }

        handRoiMatrix.reset()
        handRoiMatrix.postTranslate(-rawW * 0.5f, -rawH * 0.5f)
        if (rotationDegrees != 0) handRoiMatrix.postRotate(rotationDegrees.toFloat())
        if (mirrorHorizontally) handRoiMatrix.postScale(-1f, 1f)
        handRoiMatrix.postTranslate(uprightW * 0.5f, uprightH * 0.5f)
        handRoiMatrix.postTranslate(-crop.left.toFloat(), -crop.top.toFloat())
        handRoiMatrix.postScale(ROI_SIZE / crop.width.toFloat(), ROI_SIZE / crop.height.toFloat())

        handRoiCanvas.setBitmap(roiBmp)
        handRoiCanvas.drawBitmap(sourceRawBitmap, handRoiMatrix, handRoiContrastPaint)

        val roiMpImage = BitmapImageBuilder(roiBmp).build()
        return tracker.detectInUprightRoi(
            roiMpImage = roiMpImage,
            crop = crop,
            uprightFrameWidth = uprightW,
            uprightFrameHeight = uprightH,
            isMirrored = mirrorHorizontally
        )
    }

    private fun mergeDetectedHands(
        base: List<HandDetectionData>,
        roiHands: List<HandDetectionData>
    ): List<HandDetectionData> {
        val merged = ArrayList(base)
        for (h in roiHands) {
            if (merged.size >= 2) break
            val duplicate = merged.any { existing ->
                existing.handedness != Handedness.UNKNOWN && existing.handedness == h.handedness
            }
            if (!duplicate) {
                merged.add(h.copy(handIndex = merged.size))
            }
        }
        return merged
    }

    private fun recordFaceSample(latencyMs: Long) {
        synchronized(diagLock) {
            diagFaceSamples++
            diagFaceLatencySumMs += latencyMs
        }
    }

    private fun recordHandSample(latencyMs: Long) {
        synchronized(diagLock) {
            diagHandSamples++
            diagHandLatencySumMs += latencyMs
        }
    }

    private fun recordCameraFrameAndLogSummary(rawW: Int, rawH: Int, rotationDegrees: Int) {
        val nowMs = SystemClock.uptimeMillis()
        synchronized(diagLock) {
            if (diagWindowStartMs == 0L) {
                diagWindowStartMs = nowMs
                diagCameraFrames = 1
                return
            }
            diagCameraFrames++
            val elapsedMs = nowMs - diagWindowStartMs
            if (elapsedMs >= LOG_INTERVAL_MS) {
                val camFps = (diagCameraFrames * 1000f) / elapsedMs.toFloat()
                val faceFps = (diagFaceSamples * 1000f) / elapsedMs.toFloat()
                val handFps = (diagHandSamples * 1000f) / elapsedMs.toFloat()
                val avgFaceMs = if (diagFaceSamples > 0) diagFaceLatencySumMs / diagFaceSamples else 0L
                val avgHandMs = if (diagHandSamples > 0) diagHandLatencySumMs / diagHandSamples else 0L
                val skipF = skippedFaceFrames.getAndSet(0L)
                val skipH = skippedHandFrames.getAndSet(0L)
                val skipP = skippedPoseFrames.getAndSet(0L)

                val snap = _results.value.telemetry
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "Summary (res=%dx%d, rot=%d): camFPS=%.1f, faceFPS=%.1f, handFPS=%.1f, avgFaceMs=%d, avgHandMs=%d, skipped(F/H/P)=%d/%d/%d, delegates=[F:%s H:%s P:%s] | %s id=%s expr=%s attn=%s gesture=%s off=(%+.2f,%+.2f) mouth=%s(%.2f) hands=%d(L:%d R:%d TOT:%d)",
                        rawW,
                        rawH,
                        rotationDegrees,
                        camFps,
                        faceFps,
                        handFps,
                        avgFaceMs,
                        avgHandMs,
                        skipF,
                        skipH,
                        skipP,
                        faceTracker?.activeDelegateLabel ?: "OFF",
                        handTracker?.activeDelegateLabel ?: "OFF",
                        poseTracker?.activeDelegateLabel ?: "OFF",
                        snap.trackingMode.hudLabel,
                        snap.recognizedFace.displayLabel,
                        snap.faceBehavior.expression.name,
                        snap.faceBehavior.attention.hudLabel,
                        snap.activeGesture?.label ?: "NONE",
                        snap.offsetX,
                        snap.offsetY,
                        snap.faceBehavior.mouthState.name,
                        snap.faceBehavior.jawOpen,
                        snap.handSummary.handCount,
                        snap.handSummary.leftRaisedCount,
                        snap.handSummary.rightRaisedCount,
                        snap.handSummary.totalRaisedCount
                    )
                )

                diagWindowStartMs = nowMs
                diagCameraFrames = 0
                diagFaceSamples = 0
                diagFaceLatencySumMs = 0L
                diagHandSamples = 0
                diagHandLatencySumMs = 0L
            }
        }
    }

    private fun currentDisplayRotation(): Int {
        val previewRotation = boundPreviewView?.display?.rotation
        if (previewRotation != null) return previewRotation
        val defaultDisplay = displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        return defaultDisplay?.rotation ?: Surface.ROTATION_90
    }

    private fun updateTargetRotations() {
        val rotation = currentDisplayRotation()
        imageAnalysisUseCase?.targetRotation = rotation
        previewUseCase?.targetRotation = rotation
    }

    override fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        detachStreamObserver()
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        mainHandler.post {
            runCatching { cameraProvider?.unbindAll() }
            cameraProvider = null
            previewUseCase = null
            imageAnalysisUseCase = null
        }
        faceTracker?.close()
        faceTracker = null
        poseTracker?.close()
        poseTracker = null
        handTracker?.close()
        handTracker = null
        customHandAnalyzer?.close()
        customHandAnalyzer = null

        analysisExecutor.execute {
            rawStagingBitmap?.recycle()
            rawStagingBitmap = null
            packedRowBuffer = null
            rowCopyScratch = null
            faceWorkBitmap?.recycle()
            faceWorkBitmap = null
            handWorkBitmap?.recycle()
            handWorkBitmap = null
            poseWorkBitmap?.recycle()
            poseWorkBitmap = null
        }
        handExecutor.execute {
            handRoiBitmap?.recycle()
            handRoiBitmap = null
        }
        synchronized(voiceSnapshotLock) {
            voiceSnapshotBitmap?.recycle()
            voiceSnapshotBitmap = null
            voiceCompressBuffer?.recycle()
            voiceCompressBuffer = null
        }
        trackerInitExecutor.shutdown()
        analysisExecutor.shutdown()
        faceExecutor.shutdown()
        handExecutor.shutdown()
        poseExecutor.shutdown()
    }

    companion object {
        private const val TAG = "SparkVision"
        private const val LOG_INTERVAL_MS = 2_000L
        private const val TARGET_ANALYSIS_WIDTH = 1280
        private const val TARGET_ANALYSIS_HEIGHT = 720
        private const val FACE_MAX_DIMENSION = 512
        private const val HAND_MAX_DIMENSION = 320
        private const val POSE_MAX_DIMENSION = 256
        private const val FACE_PROBE_IN_FULL_ROOM_INTERVAL = 8L
        private const val POSE_ASSIST_FRAME_INTERVAL = 8L
        private const val HAND_DISPATCH_MIN_INTERVAL_MS = 100L
        private const val ROI_SIZE = 224
        private const val ROI_RETRY_COOLDOWN_MS = 1_100L
        private const val VOICE_SNAPSHOT_MAX_DIM = 512
        private const val VOICE_SNAPSHOT_FRAME_STRIDE = 12L
    }
}
