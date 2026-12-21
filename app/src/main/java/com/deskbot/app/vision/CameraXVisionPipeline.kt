package com.deskbot.app.vision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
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
 * CameraX + MediaPipe LIVE_STREAM vision pipeline.
 *
 * Uses `ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST` with `OUTPUT_IMAGE_FORMAT_RGBA_8888`,
 * transforms each frame to upright + preview-mirrored orientation based on live display
 * rotation (including 180-degree `sensorLandscape` flips), and feeds MediaPipe asynchronously.
 *
 * Preview binding is decoupled from MediaPipe initialization so a MediaPipe error never
 * causes a silent black camera screen.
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
    private var handTracker: HandTrackerAnalyzer? = null
    private var blendshapesEnabled = false
    private var mediaPipeInitError: String? = null
    private val isReleased = AtomicBoolean(false)

    // Raw ImageAnalysis FPS diagnostics logged every 2 seconds under DeskBotVision
    private var analysisWindowStartMs = 0L
    private var analysisFramesInWindow = 0

    // 3-slot rotating bitmap ring on the single analysis thread so MediaPipe LIVE_STREAM
    // never reads a buffer currently being overwritten by the next frame.
    private val uprightBitmapPool = arrayOfNulls<Bitmap>(BITMAP_POOL_SIZE)
    private var bitmapPoolIndex = 0
    private val uprightCanvas = Canvas()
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
        ensureFaceTrackerInitialized()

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
        if (boundLifecycleOwner != null) {
            ensureFaceTrackerInitialized()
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

    private fun ensureFaceTrackerInitialized() {
        if (faceTracker != null) return
        mediaPipeInitError = null
        val tracker = MediaPipeFaceTracker(
            context = appContext,
            outputBlendshapes = blendshapesEnabled,
            maxFaces = 2,
            onResult = { visionResult ->
                if (!isReleased.get()) {
                    _results.value = visionResult
                }
            },
            onError = { message ->
                if (!isReleased.get()) {
                    mediaPipeInitError = message
                    _pipelineState.value = VisionPipelineState.Error(message)
                }
            }
        )
        if (!tracker.initialize()) {
            val detail = tracker.lastInitError ?: "Failed to load MediaPipe face_landmarker.task"
            mediaPipeInitError = detail
            Log.e(TAG, "MediaPipe unavailable ($detail); camera preview will still bind")
            tracker.close()
            return
        }
        faceTracker = tracker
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
                    Size(640, 360),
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
                    analyzeFrame(imageProxy, faceTracker, lens == CameraLens.FRONT)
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
            Log.i(
                TAG,
                "CameraX bound: lens=${lens.displayLabel}, previewBound=${preview != null}, rotation=$currentRotation, mediaPipe=${faceTracker?.activeDelegateLabel ?: "UNAVAILABLE"}"
            )
            val initError = mediaPipeInitError
            _pipelineState.value = if (initError != null) {
                VisionPipelineState.Error("MediaPipe error: $initError")
            } else {
                VisionPipelineState.Running(
                    activeLens = lens,
                    delegateLabel = faceTracker?.activeDelegateLabel ?: "NO-MP"
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to bind CameraX use cases", t)
            _pipelineState.value = VisionPipelineState.Error(t.message ?: "Camera bind failed")
        }
    }

    private fun analyzeFrame(
        imageProxy: ImageProxy,
        tracker: MediaPipeFaceTracker?,
        mirrorHorizontally: Boolean
    ) {
        try {
            if (isReleased.get()) return
            logAnalysisFpsIfNeeded(imageProxy.width, imageProxy.height, imageProxy.imageInfo.rotationDegrees)

            val activeTracker = tracker ?: return
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val rawBitmap = imageProxy.toBitmap()
            val upright = toUprightPreviewBitmap(
                source = rawBitmap,
                rotationDegrees = rotationDegrees,
                mirrorHorizontally = mirrorHorizontally
            )
            if (rawBitmap !== upright) {
                rawBitmap.recycle()
            }

            val mpImage = BitmapImageBuilder(upright).build()
            activeTracker.detectAsync(
                mpImage = mpImage,
                frameWidth = upright.width,
                frameHeight = upright.height,
                isMirrored = mirrorHorizontally
            )
            handTracker?.analyzeHandsAsync(mpImage, System.currentTimeMillis())
        } catch (t: Throwable) {
            Log.e(TAG, "Frame analysis exception", t)
        } finally {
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
                    "ImageAnalysis stream: %.1f FPS (raw=%dx%d, rot=%ddeg)",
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

        val slot = bitmapPoolIndex
        bitmapPoolIndex = (bitmapPoolIndex + 1) % BITMAP_POOL_SIZE
        val existing = uprightBitmapPool[slot]
        val target = if (existing != null && existing.width == targetW && existing.height == targetH && !existing.isRecycled) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also {
                uprightBitmapPool[slot] = it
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
        handTracker?.close()
        handTracker = null
        analysisExecutor.execute {
            for (i in uprightBitmapPool.indices) {
                uprightBitmapPool[i]?.recycle()
                uprightBitmapPool[i] = null
            }
        }
        analysisExecutor.shutdown()
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val LOG_INTERVAL_MS = 2_000L
        private const val BITMAP_POOL_SIZE = 3
    }
}
