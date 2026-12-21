package com.deskbot.app.vision

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.deskbot.app.core.config.CameraLens
import kotlinx.coroutines.flow.StateFlow

/**
 * High-level abstraction over the CameraX + MediaPipe vision subsystem.
 *
 * Phase 1 provides live hybrid face/pose tracking and normalized motor-offset telemetry;
 * Phase 2 adds dual-hand 10-finger tracking and facial behavior state.
 */
interface VisionPipeline {
    val results: StateFlow<VisionResult>
    val pipelineState: StateFlow<VisionPipelineState>
    val activeLens: StateFlow<CameraLens>

    fun bind(
        lifecycleOwner: LifecycleOwner,
        lens: CameraLens
    )

    fun switchCamera(): CameraLens
    fun updatePreviewSurface(previewView: PreviewView?)
    fun setCameraSensorEnabled(enabled: Boolean) = Unit
    fun setPausedForMinimize(paused: Boolean) = Unit
    fun setBlendshapesEnabled(enabled: Boolean)
    fun setHandTrackingEnabled(enabled: Boolean)
    fun setGloveAssistedHandTracking(enabled: Boolean)
    fun attachHandTracker(analyzer: HandTrackerAnalyzer?)

    // Phase 4: Low-data on-demand JPEG frame capture off the analysis thread
    fun setVoiceSnapshotEnabled(enabled: Boolean)
    fun requestImmediateVoiceSnapshot()
    fun captureLatestJpegSnapshot(maxDimension: Int = 512, quality: Int = 65): ByteArray?

    // Phase 5.2: Audio-boosted Finger-Gun "Bang!" triggers
    fun onMicAudioTransient(rmsDelta: Float, rmsLevel: Float) = Unit
    fun onVoiceBangTranscript(transcript: String) = Unit

    fun release()
}
