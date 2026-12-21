package com.deskbot.app.vision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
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
import com.google.mediapipe.framework.image.BitmapImageBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX + Hybrid MediaPipe (FaceLandmarker + PoseLandmarker Lite) vision pipeline.
 *
 * Targets 16:9 1280x720 HD analysis with `STRATEGY_KEEP_ONLY_LATEST` and
 * `OUTPUT_IMAGE_FORMAT_RGBA_8888`, transforms each frame into upright preview-aligned
 * orientation, and drives [HybridVisionCoordinator] synchronously on the analysis thread.
 */
class CameraXVisionPipeline(
    context: Context,
    initialLens: CameraLens = CameraLens.FRONT
) : VisionPipeline {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "DeskBot-VisionAnalysis").apply { priority = Thread.NORM_PRIORITY }
    }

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

    private var faceTracker: MediaPipeFaceTracker? = null
    private var poseTracker: MediaPipePoseTracker? = null
    private var coordinator: HybridVisionCoordinator? = null
    private var handTracker: HandTrackerAnalyzer? = null

    private var blendshapesEnabled = false
    private var mediaPipeInitError: String? = null
    private val isReleased = AtomicBoolean(false)

    // Raw ImageAnalysis FPS diagnostics logged every 2 seconds under DeskBotVision
    private var analysisWindowStartMs = 0L
    private var analysisFramesInWindow = 0

    // Single reusable upright bitmap on DeskBot-VisionAnalysis (VIDEO mode is synchronous),
    // plus a compact downscaled bitmap for PoseLandmarker Lite (internal tensor is 256x256).
    private var uprightBitmap: Bitmap? = null
    private var poseScaledBitmap: Bitmap? = null
    private val uprightCanvas = Canvas()
    private val poseCanvas = Canvas()
    private val posePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val poseSrcRect = Rect()
    private val poseDstRect = Rect()
    private val transformMatrix = Matrix()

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
        ensureTrackersInitialized()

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
        coordinator?.reset()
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
        if (cameraProvider != null && boundLifecycleOwner != null) {
            bindCameraUseCases()
        }
    }

    override fun setBlendshapesEnabled(enabled: Boolean) {
        if (blendshapesEnabled == enabled) return
        blendshapesEnabled = enabled
        faceTracker?.close()
        faceTracker = null
        coordinator = null
        if (boundLifecycleOwner != null) {
            ensureTrackersInitialized()
        }
    }

    override fun attachHandTracker(analyzer: HandTrackerAnalyzer?) {
        handTracker = analyzer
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

    private fun ensureTrackersInitialized() {
        if (coordinator != null) return
        mediaPipeInitError = null

        val face = faceTracker ?: MediaPipeFaceTracker(
            context = appContext,
            outputBlendshapes = blendshapesEnabled,
            maxFaces = 2
        ).let { candidate ->
            if (candidate.initialize()) {
                candidate
            } else {
                mediaPipeInitError = candidate.lastInitError ?: "Failed to load face_landmarker.task"
                candidate.close()
                null
            }
        }
        faceTracker = face

        val pose = poseTracker ?: MediaPipePoseTracker(
            context = appContext,
            maxPoses = 2
        ).let { candidate ->
            if (candidate.initialize()) {
                candidate
            } else {
                val poseErr = candidate.lastInitError ?: "Failed to load pose_landmarker_lite.task"
                mediaPipeInitError = listOfNotNull(mediaPipeInitError, poseErr).joinToString(" | ")
                candidate.close()
                null
            }
        }
        poseTracker = pose

        coordinator = HybridVisionCoordinator(faceTracker = face, poseTracker = pose)
        Log.i(
            TAG,
            "HybridVisionCoordinator ready: face=${face?.activeDelegateLabel ?: "FAILED"}, pose=${pose?.activeDelegateLabel ?: "FAILED"}"
        )
    }

    private fun bindCameraUseCases() {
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

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(analysisResolutionSelector)
            .setTargetRotation(currentRotation)
            .build()
            .also { useCase ->
                useCase.setAnalyzer(analysisExecutor) { imageProxy ->
                    analyzeFrame(imageProxy, lens == CameraLens.FRONT)
                }
            }

        val surfaceView = boundPreviewView
        val useCases = mutableListOf<UseCase>(analysis)
        val preview = if (surfaceView != null) {
            attachStreamObserver(surfaceView)
            Preview.Builder()
                .setResolutionSelector(previewResolutionSelector)
                .setTargetRotation(currentRotation)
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
                "CameraX bound: lens=${lens.displayLabel}, previewRes=${previewRes?.width}x${previewRes?.height}, analysisRes=${analysisRes?.width}x${analysisRes?.height}, rotation=$currentRotation, face=${faceTracker?.activeDelegateLabel ?: "OFF"}, pose=${poseTracker?.activeDelegateLabel ?: "OFF"}"
            )

            val initError = mediaPipeInitError
            _pipelineState.value = if (initError != null && faceTracker == null && poseTracker == null) {
                VisionPipelineState.Error("MediaPipe error: $initError")
            } else {
                val delegateSummary = faceTracker?.activeDelegateLabel
                    ?: poseTracker?.activeDelegateLabel
                    ?: "NO-MP"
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

    private fun analyzeFrame(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean
    ) {
        var rawBitmap: Bitmap? = null
        var upright: Bitmap? = null
        try {
            if (isReleased.get()) return
            logAnalysisFpsIfNeeded(imageProxy.width, imageProxy.height, imageProxy.imageInfo.rotationDegrees)

            val activeCoordinator = coordinator ?: return
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            rawBitmap = imageProxy.toBitmap()
            upright = toUprightPreviewBitmap(
                source = rawBitmap,
                rotationDegrees = rotationDegrees,
                mirrorHorizontally = mirrorHorizontally
            )
            if (rawBitmap !== upright) {
                rawBitmap.recycle()
                rawBitmap = null
            }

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

            val mpImage = BitmapImageBuilder(upright).build()
            val result = activeCoordinator.processFrame(
                faceMpImage = mpImage,
                poseMpImageProvider = {
                    val poseBmp = toDownscaledPoseBitmap(upright)
                    BitmapImageBuilder(poseBmp).build()
                },
                frameWidth = upright.width,
                frameHeight = upright.height,
                previewWidth = previewUprightW,
                previewHeight = previewUprightH,
                isMirrored = mirrorHorizontally
            )
            if (!isReleased.get()) {
                _results.value = result
            }
            handTracker?.analyzeHandsAsync(mpImage, System.currentTimeMillis())
        } catch (t: Throwable) {
            Log.e(TAG, "Frame analysis exception", t)
        } finally {
            // If rawBitmap was returned directly without drawing into uprightBitmap, recycle it after sync inference
            if (rawBitmap != null && !rawBitmap.isRecycled && rawBitmap !== uprightBitmap) {
                rawBitmap.recycle()
            }
            imageProxy.close()
        }
    }

    private fun logAnalysisFpsIfNeeded(width: Int, height: Int, rotationDegrees: Int) {
        val nowMs = SystemClock.uptimeMillis()
        if (analysisWindowStartMs == 0L) {
            analysisWindowStartMs = nowMs
            analysisFramesInWindow = 1
            return
        }
        analysisFramesInWindow++
        val elapsedMs = nowMs - analysisWindowStartMs
        if (elapsedMs >= LOG_INTERVAL_MS) {
            val fps = (analysisFramesInWindow * 1000f) / elapsedMs.toFloat()
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "ImageAnalysis stream: %.1f FPS (res=%dx%d, rot=%ddeg)",
                    fps,
                    width,
                    height,
                    rotationDegrees
                )
            )
            analysisWindowStartMs = nowMs
            analysisFramesInWindow = 0
        }
    }

    /**
     * Rotates the raw CameraX frame clockwise by [rotationDegrees] into upright landscape display
     * orientation, and applies horizontal mirroring for the front camera so MediaPipe receives
     * frames matching `PreviewView` pixel-for-pixel.
     */
    private fun toUprightPreviewBitmap(
        source: Bitmap,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean
    ): Bitmap {
        val srcW = source.width
        val srcH = source.height
        val swapDimensions = rotationDegrees == 90 || rotationDegrees == 270
        val targetW = if (swapDimensions) srcH else srcW
        val targetH = if (swapDimensions) srcW else srcH

        if (rotationDegrees == 0 && !mirrorHorizontally) {
            return source
        }

        val existing = uprightBitmap
        val target = if (existing != null && existing.width == targetW && existing.height == targetH && !existing.isRecycled) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also {
                uprightBitmap = it
            }
        }

        transformMatrix.reset()
        transformMatrix.postTranslate(-srcW * 0.5f, -srcH * 0.5f)
        if (rotationDegrees != 0) {
            transformMatrix.postRotate(rotationDegrees.toFloat())
        }
        if (mirrorHorizontally) {
            transformMatrix.postScale(-1f, 1f)
        }
        transformMatrix.postTranslate(targetW * 0.5f, targetH * 0.5f)

        uprightCanvas.setBitmap(target)
        uprightCanvas.drawBitmap(source, transformMatrix, null)
        return target
    }

    /**
     * Downscales the upright 1280x720 frame to ~480px wide for PoseLandmarker Lite
     * (whose internal network input is 256x256), cutting memory copy & inference time
     * while preserving exact normalized [0, 1] coordinates.
     */
    private fun toDownscaledPoseBitmap(upright: Bitmap): Bitmap {
        val srcW = upright.width
        val srcH = upright.height
        if (srcW <= POSE_MAX_DIMENSION && srcH <= POSE_MAX_DIMENSION) {
            return upright
        }
        val scale = POSE_MAX_DIMENSION.toFloat() / maxOf(srcW, srcH).toFloat()
        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)

        val existing = poseScaledBitmap
        val target = if (existing != null && existing.width == dstW && existing.height == dstH && !existing.isRecycled) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888).also {
                poseScaledBitmap = it
            }
        }
        poseSrcRect.set(0, 0, srcW, srcH)
        poseDstRect.set(0, 0, dstW, dstH)
        poseCanvas.setBitmap(target)
        poseCanvas.drawBitmap(upright, poseSrcRect, poseDstRect, posePaint)
        return target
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
        coordinator = null
        handTracker?.close()
        handTracker = null
        analysisExecutor.execute {
            uprightBitmap?.recycle()
            uprightBitmap = null
            poseScaledBitmap?.recycle()
            poseScaledBitmap = null
        }
        analysisExecutor.shutdown()
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val LOG_INTERVAL_MS = 2_000L
        private const val TARGET_ANALYSIS_WIDTH = 1280
        private const val TARGET_ANALYSIS_HEIGHT = 720
        private const val POSE_MAX_DIMENSION = 480
    }
}
