package com.deskbot.app.ui.hud

import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.ui.DeskBotUiState
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.TrackingMode
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionPipelineState
import java.util.Locale

@Composable
fun MainHudScreen(
    uiState: DeskBotUiState,
    onBindVision: (LifecycleOwner) -> Unit,
    onUpdatePreviewSurface: (PreviewView?) -> Unit,
    onSwitchCamera: () -> Unit,
    onTogglePreview: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(uiState.permissions.cameraGranted, lifecycleOwner) {
        if (uiState.permissions.cameraGranted) {
            onBindVision(lifecycleOwner)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid)
    ) {
        if (!uiState.permissions.cameraGranted) {
            CameraPermissionGate(
                onRequestCameraPermission = onRequestCameraPermission,
                onOpenAppSettings = onOpenAppSettings
            )
        } else {
            if (uiState.settings.showCameraOverlay) {
                CameraPreviewHost(
                    onPreviewReady = onUpdatePreviewSurface,
                    onPreviewDisposed = { onUpdatePreviewSurface(null) }
                )
                TrackingOverlay(visionResult = uiState.visionResult)
            } else {
                StandbyTrackingScreen(
                    telemetry = uiState.visionResult.telemetry,
                    showMotorTelemetry = uiState.settings.showMotorTelemetry
                )
            }
        }

        // Top-left status badge
        HudTopStatusBar(
            lens = uiState.settings.preferredCameraLens,
            pipelineState = uiState.pipelineState,
            telemetry = uiState.visionResult.telemetry,
            hasApiKey = uiState.settings.hasGeminiApiKey,
            apiKeyStatus = uiState.apiKeyStatus,
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(14.dp)
        )

        // Visible runtime error banner if camera or MediaPipe encounters an error
        val errorState = uiState.pipelineState as? VisionPipelineState.Error
        if (errorState != null) {
            VisionErrorBanner(
                message = errorState.message,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 60.dp, start = 20.dp, end = 90.dp)
            )
        }

        // Bottom-left telemetry panel when preview is visible and telemetry enabled
        if (uiState.permissions.cameraGranted &&
            uiState.settings.showCameraOverlay &&
            uiState.settings.showMotorTelemetry
        ) {
            MotorTelemetryPanel(
                telemetry = uiState.visionResult.telemetry,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .safeDrawingPadding()
                    .padding(14.dp)
            )
        }

        // Non-intrusive floating robotics controls along the right edge
        FloatingControlRail(
            showPreview = uiState.settings.showCameraOverlay,
            activeLens = uiState.settings.preferredCameraLens,
            cameraReady = uiState.permissions.cameraGranted,
            onOpenSettings = onOpenSettings,
            onSwitchCamera = onSwitchCamera,
            onTogglePreview = onTogglePreview,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(end = 14.dp)
        )
    }
}

@Composable
private fun CameraPreviewHost(
    onPreviewReady: (PreviewView) -> Unit,
    onPreviewDisposed: () -> Unit
) {
    DisposableEffect(Unit) {
        onDispose { onPreviewDisposed() }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            PreviewView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                // COMPATIBLE (TextureView) avoids SurfaceView Z-order issues with Compose overlays
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }.also(onPreviewReady)
        }
    )
}

@Composable
private fun HudTopStatusBar(
    lens: CameraLens,
    pipelineState: VisionPipelineState,
    telemetry: TrackingTelemetry,
    hasApiKey: Boolean,
    apiKeyStatus: ApiKeyStatus,
    modifier: Modifier = Modifier
) {
    val delegateText = when (pipelineState) {
        is VisionPipelineState.Running -> pipelineState.delegateLabel
        is VisionPipelineState.Initializing -> "INIT"
        is VisionPipelineState.PermissionRequired -> "NO CAM"
        is VisionPipelineState.Error -> "ERR"
        is VisionPipelineState.Idle -> "IDLE"
    }

    val statusDotColor = when (pipelineState) {
        is VisionPipelineState.Running -> DeskBotColors.LimeTrack
        is VisionPipelineState.Initializing -> DeskBotColors.AmberWarn
        is VisionPipelineState.Error, is VisionPipelineState.PermissionRequired -> DeskBotColors.CoralError
        is VisionPipelineState.Idle -> DeskBotColors.TextSecondary
    }

    val modeColor = when (telemetry.trackingMode) {
        TrackingMode.FACE, TrackingMode.FULL_ROOM -> DeskBotColors.LimeTrack
        TrackingMode.SEARCHING -> DeskBotColors.TextSecondary
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(statusDotColor)
        )
        Text(
            text = "DESKBOT PH.1",
            style = MaterialTheme.typography.labelMedium,
            color = DeskBotColors.TextPrimary
        )
        Text(
            text = "|",
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.BorderSubtle
        )
        Text(
            text = telemetry.trackingMode.hudLabel,
            style = MaterialTheme.typography.labelMedium,
            color = modeColor
        )
        Text(
            text = "|",
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.BorderSubtle
        )
        Text(
            text = "${lens.displayLabel} · $delegateText",
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.TextPrimary
        )
        Text(
            text = "|",
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.BorderSubtle
        )
        Text(
            text = String.format(Locale.US, "%.1f FPS", telemetry.fps),
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.LimeTrack
        )
        val keyBadge = when {
            apiKeyStatus is ApiKeyStatus.Connected -> "KEY OK"
            hasApiKey -> "KEY SAVED"
            else -> "NO KEY"
        }
        val keyColor = when {
            apiKeyStatus is ApiKeyStatus.Connected -> DeskBotColors.LimeTrack
            hasApiKey -> DeskBotColors.TextSecondary
            else -> DeskBotColors.AmberWarn
        }
        Text(
            text = "|",
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.BorderSubtle
        )
        Text(
            text = keyBadge,
            style = MaterialTheme.typography.labelSmall,
            color = keyColor
        )
    }
}

@Composable
private fun MotorTelemetryPanel(
    telemetry: TrackingTelemetry,
    modifier: Modifier = Modifier
) {
    val targetCount = if (telemetry.trackingMode == TrackingMode.FULL_ROOM) {
        telemetry.poseCount
    } else {
        telemetry.faceCount
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .width(285.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (telemetry.isHoldActive) "${telemetry.trackingMode.hudLabel} · HOLD" else telemetry.trackingMode.hudLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (telemetry.hasActiveTarget) DeskBotColors.LimeTrack else DeskBotColors.TextSecondary
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.1f FPS · %d TGT · %dms",
                    telemetry.fps,
                    targetCount,
                    telemetry.inferenceLatencyMs
                ),
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextPrimary
            )
        }

        AxisGaugeRow(label = "PAN  X", value = telemetry.offsetX)
        AxisGaugeRow(label = "TILT Y", value = telemetry.offsetY)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "SCALE",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary
            )
            Text(
                text = String.format(Locale.US, "%.3f", telemetry.faceScale),
                style = MaterialTheme.typography.labelMedium,
                color = DeskBotColors.LimeTrack
            )
        }
    }
}

@Composable
private fun AxisGaugeRow(
    label: String,
    value: Float
) {
    val clamped = value.coerceIn(-1f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = DeskBotColors.TextSecondary,
            modifier = Modifier.width(46.dp)
        )
        // Centered bipolar bar [-1, +1]
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
        ) {
            drawRoundRect(
                color = DeskBotColors.SurfaceElevated,
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
            val midX = size.width * 0.5f
            drawLine(
                color = DeskBotColors.TextSecondary.copy(alpha = 0.55f),
                start = Offset(midX, 0f),
                end = Offset(midX, size.height),
                strokeWidth = 1.dp.toPx()
            )
            val barEnd = midX + clamped * midX
            val barLeft = minOf(midX, barEnd)
            val barWidth = kotlin.math.abs(barEnd - midX)
            if (barWidth >= 1f) {
                drawRoundRect(
                    color = DeskBotColors.LimeTrack,
                    topLeft = Offset(barLeft, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }
        }
        Text(
            text = String.format(Locale.US, "%+.2f", clamped),
            style = MaterialTheme.typography.labelMedium,
            color = DeskBotColors.LimeTrack,
            modifier = Modifier.width(46.dp)
        )
    }
}

@Composable
private fun FloatingControlRail(
    showPreview: Boolean,
    activeLens: CameraLens,
    cameraReady: Boolean,
    onOpenSettings: () -> Unit,
    onSwitchCamera: () -> Unit,
    onTogglePreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(16.dp))
            .padding(vertical = 10.dp, horizontal = 8.dp)
    ) {
        HudRailButton(
            icon = Icons.Filled.Settings,
            label = "CFG",
            highlighted = false,
            onClick = onOpenSettings
        )
        HudRailButton(
            icon = Icons.Filled.Cameraswitch,
            label = activeLens.displayLabel,
            highlighted = false,
            enabled = cameraReady,
            onClick = onSwitchCamera
        )
        HudRailButton(
            icon = if (showPreview) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
            label = if (showPreview) "LIVE" else "HIDE",
            highlighted = !showPreview,
            enabled = cameraReady,
            onClick = onTogglePreview
        )
    }
}

@Composable
private fun HudRailButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (highlighted) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated
                )
                .border(
                    width = 1.dp,
                    color = if (highlighted) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle,
                    shape = RoundedCornerShape(12.dp)
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    !enabled -> DeskBotColors.TextSecondary.copy(alpha = 0.4f)
                    highlighted -> DeskBotColors.LimeTrack
                    else -> DeskBotColors.TextPrimary
                }
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) DeskBotColors.LimeTrack else DeskBotColors.TextSecondary
        )
    }
}

@Composable
private fun VisionErrorBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xE63B0D10))
            .border(1.5.dp, DeskBotColors.CoralError, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = "Vision Error",
            tint = DeskBotColors.CoralError,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White
        )
    }
}

@Composable
private fun CameraPermissionGate(
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(DeskBotColors.SurfaceDark)
                .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Videocam,
                contentDescription = null,
                tint = DeskBotColors.LimeTrack,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = "CAMERA ACCESS REQUIRED",
                style = MaterialTheme.typography.titleMedium,
                color = DeskBotColors.TextPrimary
            )
            Text(
                text = "DeskBot processes camera frames 100% on-device with MediaPipe Face Landmarker to compute pan/tilt tracking offsets.",
                style = MaterialTheme.typography.bodyMedium,
                color = DeskBotColors.TextSecondary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onRequestCameraPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeskBotColors.LimeTrack,
                        contentColor = DeskBotColors.BlackVoid
                    )
                ) {
                    Text("Grant Camera", style = MaterialTheme.typography.labelMedium, color = Color.Black)
                }
                OutlinedButton(onClick = onOpenAppSettings) {
                    Text("App Settings", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
