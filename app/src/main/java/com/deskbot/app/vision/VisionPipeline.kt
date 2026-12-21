package com.deskbot.app.vision

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.deskbot.app.core.config.CameraLens
import kotlinx.coroutines.flow.StateFlow

/**
 * High-level abstraction over the CameraX + MediaPipe vision subsystem.
 *
 * Phase 1 provides live face tracking and normalized motor-offset telemetry;
 * Phase 2+ analyzers (hand landmarks, expression blendshapes) attach without
 * altering the UI or hardware contracts.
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
    fun setBlendshapesEnabled(enabled: Boolean)
    fun attachHandTracker(analyzer: HandTrackerAnalyzer?)
    fun release()
}
