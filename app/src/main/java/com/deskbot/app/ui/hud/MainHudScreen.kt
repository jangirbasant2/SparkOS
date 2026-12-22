package com.deskbot.app.ui.hud

import android.os.SystemClock
import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskbot.app.avatar.draw.SparkDrawingLayer
import com.deskbot.app.avatar.engine.PixelFaceCanvas
import com.deskbot.app.avatar.room.NotebookSection
import com.deskbot.app.avatar.room.SparkRoomCanvas
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.core.config.DisplayMode
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.deskbot.app.devicecontrol.PhoneActionToast
import com.deskbot.app.social.SocialStateSnapshot
import com.deskbot.app.ui.DeskBotUiState
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.TrackingMode
import com.deskbot.app.vision.TrackingSource
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionPipelineState
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.recognition.FaceEnrollmentState
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import java.util.Locale

@Composable
fun MainHudScreen(
    uiState: DeskBotUiState,
    onBindVision: (LifecycleOwner) -> Unit,
    onUpdatePreviewSurface: (PreviewView?) -> Unit,
    onSwitchCamera: () -> Unit,
    onTogglePreview: () -> Unit,
    onStepAvatarFrame: (Long) -> Unit,
    onStepRoomFrame: (Long) -> Unit,
    onRoomStorageShelfTapped: () -> Unit,
    onRoomScreenTapped: () -> Unit,
    onSelectNotebookSection: (NotebookSection) -> Unit,
    onTurnNotebookPage: (Int) -> Unit,
    onPutNotebookAway: () -> Unit,
    onStepDrawingFrame: (Long) -> Unit,
    onClearDrawing: () -> Unit,
    onSubmitWebsiteLink: (String, String) -> Unit,
    onDismissWebSummary: () -> Unit,
    onOpenPixelStudio: () -> Unit,
    onMinimize: () -> Unit,
    onToggleLiveVoice: () -> Unit,
    onFreshStartSession: () -> Unit,
    onToggleVoiceMute: () -> Unit,
    onDismissVoiceBanner: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onDismissOverlayBanner: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartFaceEnrollment: (String) -> Unit,
    onCancelFaceEnrollment: () -> Unit,
    onSaveCustomGesture: (String, GestureFeatureVector) -> Unit,
    onDismissUnknownGesturePrompt: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var showEnrollDialog by remember { mutableStateOf(false) }
    var enrollNameDraft by remember { mutableStateOf("") }
    var showSendLinkDialog by remember { mutableStateOf(false) }
    var linkUrlDraft by remember { mutableStateOf("") }
    var pendingTeachSignature by remember { mutableStateOf<GestureFeatureVector?>(null) }
    var teachGestureNameDraft by remember { mutableStateOf("") }

    val displayMode = uiState.settings.displayMode
    var lastTouchUptimeMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var chromeAutoVisible by remember { mutableStateOf(true) }
    var pipOffsetX by remember { mutableFloatStateOf(16f) }
    var pipOffsetY by remember { mutableFloatStateOf(96f) }

    val forceKeepChrome = (displayMode == DisplayMode.CAMERA_DEBUG && uiState.settings.cameraSensorEnabled) ||
        (displayMode == DisplayMode.SPARK_ROOM && uiState.notebookUiState.sequenceState.isActiveOrOpen()) ||
        uiState.enrollmentState.isActive ||
        uiState.showVoiceMissingKeyBanner ||
        uiState.showOverlayPermissionBanner ||
        uiState.voiceLive.errorMessage != null ||
        uiState.webAnalyzeStatus != null ||
        showEnrollDialog ||
        showSendLinkDialog ||
        pendingTeachSignature != null

    LaunchedEffect(lastTouchUptimeMs, forceKeepChrome, displayMode) {
        chromeAutoVisible = true
        if (!forceKeepChrome) {
            delay(5_000L)
            chromeAutoVisible = false
        }
    }

    val chromeVisible = chromeAutoVisible || forceKeepChrome

    LaunchedEffect(uiState.permissions.cameraGranted, uiState.settings.cameraSensorEnabled, lifecycleOwner) {
        if (uiState.permissions.cameraGranted && uiState.settings.cameraSensorEnabled) {
            onBindVision(lifecycleOwner)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastTouchUptimeMs = SystemClock.uptimeMillis()
                        chromeAutoVisible = true
                    }
                }
            }
    ) {
        if (!uiState.settings.cameraSensorEnabled) {
            if (displayMode == DisplayMode.SPARK_ROOM) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .zIndex(1f)
                ) {
                    SparkRoomCanvas(
                        roomSnapshot = uiState.roomSnapshot,
                        avatarResolved = uiState.avatarResolved,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        accentTheme = uiState.activeAccentTheme,
                        onFrameTick = { nowMs ->
                            onStepAvatarFrame(nowMs)
                            onStepRoomFrame(nowMs)
                        },
                        onStorageShelfTapped = onRoomStorageShelfTapped,
                        onDeskNotebookTapped = onPutNotebookAway,
                        onRoomTapped = onRoomScreenTapped
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .zIndex(1f)
                ) {
                    PixelFaceCanvas(
                        resolvedState = uiState.avatarResolved,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        customPack = uiState.customPixelPack,
                        accentTheme = uiState.activeAccentTheme,
                        onFrameTick = onStepAvatarFrame
                    )
                }
            }
        } else if (!uiState.permissions.cameraGranted) {
            CameraPermissionGate(
                onRequestCameraPermission = onRequestCameraPermission,
                onOpenAppSettings = onOpenAppSettings
            )
        } else {
            // Single always-mounted CameraPreviewHost keeps TextureView & ImageAnalysis streaming at >=15 FPS
            // across AVATAR/SPARK_ROOM (hidden behind opaque scene), AVATAR_PIP, and CAMERA_DEBUG.
            val cameraHostModifier = when (displayMode) {
                DisplayMode.CAMERA_DEBUG -> Modifier
                    .fillMaxSize()
                    .zIndex(1f)
                DisplayMode.AVATAR, DisplayMode.SPARK_ROOM -> Modifier
                    .fillMaxSize()
                    .zIndex(0f)
                DisplayMode.AVATAR_PIP -> Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(top = 12.dp, end = 86.dp)
                    .offset { IntOffset(pipOffsetX.roundToInt(), pipOffsetY.roundToInt()) }
                    .size(width = 208.dp, height = 117.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.5.dp, Color(uiState.activeAccentTheme.primaryArgb), RoundedCornerShape(12.dp))
                    .zIndex(2f)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            pipOffsetX += dragAmount.x
                            pipOffsetY += dragAmount.y
                        }
                    }
            }

            Box(modifier = cameraHostModifier) {
                CameraPreviewHost(
                    onPreviewReady = onUpdatePreviewSurface,
                    onPreviewDisposed = { onUpdatePreviewSurface(null) }
                )
                if (displayMode != DisplayMode.AVATAR && displayMode != DisplayMode.SPARK_ROOM) {
                    TrackingOverlay(
                        visionResult = uiState.visionResult,
                        showFaceContours = uiState.settings.showFaceContours,
                        enableHandTracking = uiState.settings.enableHandTracking
                    )
                }
            }

            if (displayMode == DisplayMode.SPARK_ROOM) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .zIndex(1f)
                ) {
                    SparkRoomCanvas(
                        roomSnapshot = uiState.roomSnapshot,
                        avatarResolved = uiState.avatarResolved,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        accentTheme = uiState.activeAccentTheme,
                        onFrameTick = { nowMs ->
                            onStepAvatarFrame(nowMs)
                            onStepRoomFrame(nowMs)
                        },
                        onStorageShelfTapped = onRoomStorageShelfTapped,
                        onDeskNotebookTapped = onPutNotebookAway,
                        onRoomTapped = onRoomScreenTapped
                    )
                }
            } else if (displayMode == DisplayMode.AVATAR || displayMode == DisplayMode.AVATAR_PIP) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .zIndex(if (displayMode == DisplayMode.AVATAR) 1f else 0f)
                ) {
                    PixelFaceCanvas(
                        resolvedState = uiState.avatarResolved,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        customPack = uiState.customPixelPack,
                        accentTheme = uiState.activeAccentTheme,
                        onFrameTick = onStepAvatarFrame
                    )
                }
            }
        }

        // Transparent, touch-safe animated vector drawing canvas over AVATAR and SPARK_ROOM
        if (displayMode != DisplayMode.CAMERA_DEBUG && uiState.drawingState.strokes.isNotEmpty()) {
            SparkDrawingLayer(
                drawingState = uiState.drawingState,
                onFrameTick = onStepDrawingFrame,
                modifier = Modifier.zIndex(2f)
            )
        }

        // Top-left status badge + Phase 2–3 expression, identity, gesture & hand readout bar
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(450)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(14.dp)
                .zIndex(3f)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HudTopStatusBar(
                    lens = uiState.settings.preferredCameraLens,
                    pipelineState = uiState.pipelineState,
                    telemetry = uiState.visionResult.telemetry,
                    hasApiKey = uiState.settings.hasGeminiApiKey,
                    apiKeyStatus = uiState.apiKeyStatus
                )
                if (uiState.settings.cameraSensorEnabled && uiState.permissions.cameraGranted && displayMode == DisplayMode.CAMERA_DEBUG) {
                    Phase2StatusBar(
                        telemetry = uiState.visionResult.telemetry,
                        socialState = uiState.socialState,
                        voiceLive = uiState.voiceLive,
                        voiceState = uiState.voiceState,
                        handTrackingEnabled = uiState.settings.enableHandTracking,
                        showLatencyTelemetry = uiState.settings.showMotorTelemetry
                    )
                }
                if (uiState.settings.cameraSensorEnabled) {
                    uiState.visionResult.telemetry.activeGesture?.let { gesture ->
                        ActiveGestureBadge(gesture = gesture)
                    }
                }
                if (uiState.voiceState != VoiceState.OFFLINE) {
                    VoiceStatusPulsePill(
                        voiceState = uiState.voiceState,
                        voiceLive = uiState.voiceLive,
                        onFreshStartClick = onFreshStartSession
                    )
                }
            }
        }

        // Top-center active face enrollment progress banner OR Phone Control 2.5s toast
        val enroll = uiState.enrollmentState
        val actionToast = uiState.phoneActionToast
        val webStatus = uiState.webAnalyzeStatus ?: uiState.lastWebSummaryMessage
        if (enroll.isActive || (enroll.capturedSamples >= enroll.requiredSamples && enroll.targetName.isNotEmpty())) {
            EnrollmentStatusBanner(
                state = enroll,
                onCancel = onCancelFaceEnrollment,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 14.dp)
                    .zIndex(4f)
            )
        } else if (webStatus != null) {
            VoiceActionBanner(
                message = webStatus,
                showSettingsShortcut = false,
                shortcutLabel = "",
                onOpenSettings = {},
                onDismiss = onDismissWebSummary,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 14.dp, start = 20.dp, end = 90.dp)
                    .zIndex(4f)
            )
        } else if (actionToast != null) {
            PhoneActionToastPill(
                toast = actionToast,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 14.dp)
                    .zIndex(4f)
            )
        }

        // Visible runtime error banner if camera or MediaPipe encounters an error
        val errorState = uiState.pipelineState as? VisionPipelineState.Error
        if (errorState != null) {
            VisionErrorBanner(
                message = errorState.message,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 70.dp, start = 20.dp, end = 90.dp)
                    .zIndex(4f)
            )
        }

        // Missing Gemini API Key, Overlay permission prompt, or Voice Error inline banner
        val voiceError = uiState.voiceLive.errorMessage
        if (uiState.showOverlayPermissionBanner) {
            VoiceActionBanner(
                message = "Allow 'Display over other apps' so Spark can minimize to a floating bubble.",
                showSettingsShortcut = true,
                shortcutLabel = "Grant Overlay",
                onOpenSettings = {
                    onDismissOverlayBanner()
                    onOpenOverlaySettings()
                },
                onDismiss = onDismissOverlayBanner,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 18.dp, start = 20.dp, end = 90.dp)
                    .zIndex(4f)
            )
        } else if (uiState.showVoiceMissingKeyBanner || voiceError != null) {
            VoiceActionBanner(
                message = if (uiState.showVoiceMissingKeyBanner) {
                    "Add a Gemini API key in Settings to start Live Voice."
                } else {
                    voiceError.orEmpty()
                },
                showSettingsShortcut = uiState.showVoiceMissingKeyBanner || !uiState.settings.hasGeminiApiKey,
                shortcutLabel = "Open Settings",
                onOpenSettings = {
                    onDismissVoiceBanner()
                    onOpenSettings()
                },
                onDismiss = onDismissVoiceBanner,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 18.dp, start = 20.dp, end = 90.dp)
                    .zIndex(4f)
            )
        }

        // Bottom-center live subtitles (when Live captions enabled) OR offline Unknown Gesture TAP TO TEACH pill
        val unknownPrompt = uiState.unknownGesturePrompt
        val offlineTeachPrompt = if (
            unknownPrompt != null &&
            pendingTeachSignature == null &&
            (!uiState.voiceState.isConnected || !uiState.settings.askOutLoudOnUnknownGestures)
        ) {
            unknownPrompt
        } else {
            null
        }
        val showTelemetryBox = uiState.settings.cameraSensorEnabled &&
            uiState.permissions.cameraGranted &&
            displayMode == DisplayMode.CAMERA_DEBUG &&
            uiState.settings.showMotorTelemetry
        val hasCaptions = uiState.settings.showLiveVoiceCaptions &&
            (uiState.voiceLive.userCaption.isNotBlank() || uiState.voiceLive.assistantCaption.isNotBlank())

        val captionsShiftForNotebook = displayMode == DisplayMode.SPARK_ROOM && uiState.notebookUiState.isOverlayVisible
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(if (showTelemetryBox) Alignment.BottomEnd else if (captionsShiftForNotebook) Alignment.TopCenter else Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(
                    start = if (showTelemetryBox) 268.dp else 24.dp,
                    end = 82.dp,
                    top = if (captionsShiftForNotebook) 12.dp else 0.dp,
                    bottom = if (captionsShiftForNotebook) 0.dp else 14.dp
                )
                .zIndex(3f)
        ) {
            if (hasCaptions) {
                LiveVoiceCaptionBar(
                    userCaption = uiState.voiceLive.userCaption,
                    assistantCaption = uiState.voiceLive.assistantCaption
                )
            }
            if (offlineTeachPrompt != null) {
                UnknownGestureTeachPill(
                    handCount = offlineTeachPrompt.handCount,
                    onTeachClick = {
                        pendingTeachSignature = offlineTeachPrompt.signature
                        teachGestureNameDraft = ""
                        onDismissUnknownGesturePrompt()
                    },
                    onDismiss = onDismissUnknownGesturePrompt
                )
            }
        }

        // Bottom-left telemetry panel when preview is visible and telemetry enabled
        if (showTelemetryBox) {
            MotorTelemetryPanel(
                telemetry = uiState.visionResult.telemetry,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .safeDrawingPadding()
                    .padding(14.dp)
                    .zIndex(3f)
            )
        }

        // Non-intrusive floating robotics controls along the right edge (auto-fades in AVATAR modes)
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(450)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(end = 14.dp)
                .zIndex(3f)
        ) {
            FloatingControlRail(
                displayMode = displayMode,
                activeLens = uiState.settings.preferredCameraLens,
                cameraReady = uiState.permissions.cameraGranted && uiState.settings.cameraSensorEnabled,
                isEnrolling = uiState.enrollmentState.isActive,
                voiceState = uiState.voiceState,
                isVoiceMuted = uiState.voiceLive.isMuted,
                onToggleLiveVoice = onToggleLiveVoice,
                onToggleVoiceMute = onToggleVoiceMute,
                onOpenSettings = onOpenSettings,
                onOpenPixelStudio = onOpenPixelStudio,
                onSendLinkClick = {
                    linkUrlDraft = ""
                    showSendLinkDialog = true
                },
                hasActiveDrawing = uiState.drawingState.strokes.isNotEmpty(),
                onClearDrawing = onClearDrawing,
                onMinimize = onMinimize,
                onSwitchCamera = onSwitchCamera,
                onCycleDisplayMode = onTogglePreview,
                onStartEnrollClick = {
                    enrollNameDraft = ""
                    showEnrollDialog = true
                }
            )
        }
    }

    if (showSendLinkDialog) {
        AlertDialog(
            onDismissRequest = { showSendLinkDialog = false },
            containerColor = DeskBotColors.SurfaceDark,
            title = {
                Text("SEND LINK TO SPARK", style = MaterialTheme.typography.titleMedium, color = Color(uiState.activeAccentTheme.primaryArgb))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste any website or portfolio domain (e.g. allbasant.tech). Spark will render it with headless Chromium and deliver a direct critique.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DeskBotColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = linkUrlDraft,
                        onValueChange = { linkUrlDraft = it },
                        singleLine = true,
                        label = { Text("URL / Domain") },
                        placeholder = { Text("https://allbasant.tech") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(uiState.activeAccentTheme.primaryArgb),
                            unfocusedBorderColor = DeskBotColors.BorderSubtle,
                            focusedLabelColor = Color(uiState.activeAccentTheme.primaryArgb),
                            cursorColor = Color(uiState.activeAccentTheme.primaryArgb)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSubmitWebsiteLink(linkUrlDraft, "full honest critique")
                        showSendLinkDialog = false
                    },
                    enabled = linkUrlDraft.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(uiState.activeAccentTheme.primaryArgb),
                        contentColor = DeskBotColors.BlackVoid
                    )
                ) {
                    Text("Analyze", color = Color.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSendLinkDialog = false }) {
                    Text("Cancel", color = DeskBotColors.TextSecondary)
                }
            }
        )
    }

    if (showEnrollDialog) {
        AlertDialog(
            onDismissRequest = { showEnrollDialog = false },
            containerColor = DeskBotColors.SurfaceDark,
            title = {
                Text("ENROLL FACE PROFILE", style = MaterialTheme.typography.titleMedium, color = DeskBotColors.LimeTrack)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a name, look straight at the camera, and Spark will capture 5 geometric samples.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DeskBotColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = enrollNameDraft,
                        onValueChange = { enrollNameDraft = it },
                        singleLine = true,
                        label = { Text("Name") },
                        placeholder = { Text("e.g. Basant") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeskBotColors.LimeTrack,
                            unfocusedBorderColor = DeskBotColors.BorderSubtle,
                            focusedLabelColor = DeskBotColors.LimeTrack,
                            cursorColor = DeskBotColors.LimeTrack
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onStartFaceEnrollment(enrollNameDraft)
                        showEnrollDialog = false
                    },
                    enabled = enrollNameDraft.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeskBotColors.LimeTrack,
                        contentColor = DeskBotColors.BlackVoid
                    )
                ) {
                    Text("Start", color = Color.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEnrollDialog = false }) {
                    Text("Cancel", color = DeskBotColors.TextSecondary)
                }
            }
        )
    }

    val teachSig = pendingTeachSignature
    if (teachSig != null) {
        AlertDialog(
            onDismissRequest = { pendingTeachSignature = null },
            containerColor = DeskBotColors.SurfaceDark,
            title = {
                Text("TEACH CUSTOM GESTURE", style = MaterialTheme.typography.titleMedium, color = DeskBotColors.LimeTrack)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Name this captured ${if (teachSig.handCount == 2) "2-hand" else "1-hand"} pose. Making this pose again will recognize it immediately.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DeskBotColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = teachGestureNameDraft,
                        onValueChange = { teachGestureNameDraft = it },
                        singleLine = true,
                        label = { Text("Gesture Label") },
                        placeholder = { Text("e.g. SALUTE, SHAKA") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeskBotColors.LimeTrack,
                            unfocusedBorderColor = DeskBotColors.BorderSubtle,
                            focusedLabelColor = DeskBotColors.LimeTrack,
                            cursorColor = DeskBotColors.LimeTrack
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveCustomGesture(teachGestureNameDraft, teachSig)
                        pendingTeachSignature = null
                    },
                    enabled = teachGestureNameDraft.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeskBotColors.LimeTrack,
                        contentColor = DeskBotColors.BlackVoid
                    )
                ) {
                    Text("Save Gesture", color = Color.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTeachSignature = null }) {
                    Text("Cancel", color = DeskBotColors.TextSecondary)
                }
            }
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
        is VisionPipelineState.CameraOff -> "CAM OFF"
        is VisionPipelineState.Error -> "ERR"
        is VisionPipelineState.Idle -> "IDLE"
    }

    val statusDotColor = when (pipelineState) {
        is VisionPipelineState.Running -> DeskBotColors.LimeTrack
        is VisionPipelineState.Initializing -> DeskBotColors.AmberWarn
        is VisionPipelineState.Error, is VisionPipelineState.PermissionRequired -> DeskBotColors.CoralError
        is VisionPipelineState.Idle, is VisionPipelineState.CameraOff -> DeskBotColors.TextSecondary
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
            text = "SPARK PH.5.7",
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
private fun Phase2StatusBar(
    telemetry: TrackingTelemetry,
    socialState: SocialStateSnapshot,
    voiceLive: VoiceLiveSnapshot,
    voiceState: VoiceState,
    handTrackingEnabled: Boolean,
    showLatencyTelemetry: Boolean,
    modifier: Modifier = Modifier
) {
    val mouthColor = when (telemetry.faceBehavior.mouthState) {
        MouthState.TALKING -> DeskBotColors.LimeTrack
        MouthState.OPEN -> DeskBotColors.AmberWarn
        MouthState.IDLE -> DeskBotColors.TextSecondary
    }
    val summary = telemetry.handSummary
    val leftTag = if (summary.leftSource == TrackingSource.WRIST_FALLBACK) "L:W" else "L:${summary.leftRaisedCount}"
    val rightTag = if (summary.rightSource == TrackingSource.WRIST_FALLBACK) "R:W" else "R:${summary.rightRaisedCount}"
    val handsText = if (handTrackingEnabled) {
        "HANDS: ${summary.handCount} ($leftTag $rightTag)"
    } else {
        "HANDS: OFF"
    }
    val handsColor = when {
        !handTrackingEnabled -> DeskBotColors.TextSecondary
        summary.handCount > 0 -> DeskBotColors.LimeTrack
        else -> DeskBotColors.TextPrimary
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "EMOTION: ${telemetry.faceBehavior.sustainedEmotion.name}",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.LimeTrack
            )
            Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
            Text(
                text = "SOCIAL: ${socialState.presenceHudLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextPrimary
            )
            Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
            Text(
                text = "ID: ${telemetry.recognizedFace.displayLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = if (telemetry.recognizedFace.isKnown) DeskBotColors.LimeTrack else DeskBotColors.TextSecondary
            )
            Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
            Text(
                text = "MOUTH: ${telemetry.faceBehavior.mouthState.name}",
                style = MaterialTheme.typography.labelSmall,
                color = mouthColor
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "ATTN: ${telemetry.faceBehavior.attention.hudLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextPrimary
            )
            Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
            Text(
                text = handsText,
                style = MaterialTheme.typography.labelSmall,
                color = handsColor
            )
            if (showLatencyTelemetry) {
                Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
                Text(
                    text = "F:${telemetry.faceLatencyMs}ms H:${telemetry.handLatencyMs}ms ${telemetry.faceDelegate}/${telemetry.handDelegate}",
                    style = MaterialTheme.typography.labelSmall,
                    color = DeskBotColors.LimeTrack
                )
                if (voiceLive.voiceLatencyMs > 0L || voiceState.isConnected) {
                    Text(text = "|", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.BorderSubtle)
                    Text(
                        text = if (voiceLive.voiceLatencyMs > 0L) "VOICE LAT: ${voiceLive.voiceLatencyMs}ms" else "VOICE LAT: --",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneActionToastPill(
    toast: PhoneActionToast,
    modifier: Modifier = Modifier
) {
    val accent = if (toast.isError) DeskBotColors.AmberWarn else DeskBotColors.LimeTrack
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.5.dp, accent, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            text = toast.message,
            style = MaterialTheme.typography.labelMedium,
            color = accent
        )
    }
}

@Composable
private fun ActiveGestureBadge(
    gesture: GestureMatch,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.5.dp, DeskBotColors.LimeTrack, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = "GESTURE: ${gesture.label}",
            style = MaterialTheme.typography.labelMedium,
            color = DeskBotColors.LimeTrack
        )
        if (gesture.isCustom) {
            Text(
                text = "CUSTOM",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary
            )
        }
    }
}

@Composable
private fun UnknownGestureTeachPill(
    handCount: Int,
    onTeachClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.5.dp, DeskBotColors.LimeTrack, RoundedCornerShape(12.dp))
            .clickable(onClick = onTeachClick)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
    ) {
        Text(
            text = "UNKNOWN GESTURE (${handCount}H) — TAP TO TEACH",
            style = MaterialTheme.typography.labelMedium,
            color = DeskBotColors.LimeTrack
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Dismiss",
                tint = DeskBotColors.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun EnrollmentStatusBanner(
    state: FaceEnrollmentState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.5.dp, DeskBotColors.LimeTrack, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.width(220.dp)) {
            Text(
                text = if (state.isActive) {
                    "ENROLLING ${state.targetName.uppercase()} (${state.capturedSamples}/${state.requiredSamples})"
                } else {
                    state.statusHint.uppercase()
                },
                style = MaterialTheme.typography.labelMedium,
                color = DeskBotColors.LimeTrack
            )
            if (state.isActive) {
                Text(
                    text = state.statusHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = DeskBotColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (state.capturedSamples.toFloat() / state.requiredSamples.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    color = DeskBotColors.LimeTrack,
                    trackColor = DeskBotColors.SurfaceElevated,
                    modifier = Modifier.fillMaxWidth().height(4.dp)
                )
            }
        }
        if (state.isActive) {
            IconButton(
                onClick = onCancel,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Cancel Enrollment",
                    tint = DeskBotColors.TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun MotorTelemetryPanel(
    telemetry: TrackingTelemetry,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .width(244.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (telemetry.isHoldActive) "${telemetry.trackingMode.hudLabel}·H" else telemetry.trackingMode.hudLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (telemetry.hasActiveTarget) DeskBotColors.LimeTrack else DeskBotColors.TextSecondary,
                maxLines = 1
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.1f FPS · F:%dms H:%dms",
                    telemetry.fps,
                    telemetry.faceLatencyMs,
                    telemetry.handLatencyMs
                ),
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextPrimary,
                maxLines = 1
            )
        }

        AxisGaugeRow(label = "PAN  X", value = telemetry.offsetX)
        AxisGaugeRow(label = "TILT Y", value = telemetry.offsetY)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "SCALE (${telemetry.faceDelegate}/${telemetry.handDelegate})",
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
    displayMode: DisplayMode,
    activeLens: CameraLens,
    cameraReady: Boolean,
    isEnrolling: Boolean,
    voiceState: VoiceState,
    isVoiceMuted: Boolean,
    onToggleLiveVoice: () -> Unit,
    onToggleVoiceMute: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPixelStudio: () -> Unit,
    onSendLinkClick: () -> Unit,
    hasActiveDrawing: Boolean,
    onClearDrawing: () -> Unit,
    onMinimize: () -> Unit,
    onSwitchCamera: () -> Unit,
    onCycleDisplayMode: () -> Unit,
    onStartEnrollClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(14.dp))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 5.dp, horizontal = 6.dp)
    ) {
        HudRailButton(
            icon = Icons.Filled.GraphicEq,
            label = if (voiceState.isConnected) "LIVE" else if (voiceState == VoiceState.CONNECTING) "SYNC" else "VOICE",
            highlighted = voiceState.isConnected || voiceState == VoiceState.CONNECTING,
            onClick = onToggleLiveVoice
        )
        if (voiceState.isConnected) {
            HudRailButton(
                icon = if (isVoiceMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                label = if (isVoiceMuted) "MUTED" else "MIC",
                highlighted = isVoiceMuted,
                onClick = onToggleVoiceMute
            )
        }
        HudRailButton(
            icon = Icons.Filled.CloseFullscreen,
            label = "MINI",
            highlighted = false,
            onClick = onMinimize
        )
        HudRailButton(
            icon = Icons.Filled.Settings,
            label = "CFG",
            highlighted = false,
            onClick = onOpenSettings
        )
        HudRailButton(
            icon = Icons.Filled.Brush,
            label = "STUDIO",
            highlighted = false,
            onClick = onOpenPixelStudio
        )
        HudRailButton(
            icon = Icons.Filled.Link,
            label = "LINK",
            highlighted = false,
            onClick = onSendLinkClick
        )
        if (hasActiveDrawing) {
            HudRailButton(
                icon = Icons.Filled.Clear,
                label = "SKETCH",
                highlighted = true,
                onClick = onClearDrawing
            )
        }
        HudRailButton(
            icon = Icons.Filled.Cameraswitch,
            label = activeLens.displayLabel,
            highlighted = false,
            enabled = cameraReady,
            onClick = onSwitchCamera
        )
        HudRailButton(
            icon = Icons.Filled.PersonAdd,
            label = "ENROLL",
            highlighted = isEnrolling,
            enabled = cameraReady,
            onClick = onStartEnrollClick
        )
        val modeIcon = when (displayMode) {
            DisplayMode.AVATAR -> Icons.Filled.Face
            DisplayMode.SPARK_ROOM -> Icons.Filled.Home
            DisplayMode.AVATAR_PIP -> Icons.Filled.PictureInPictureAlt
            DisplayMode.CAMERA_DEBUG -> Icons.Filled.Videocam
        }
        HudRailButton(
            icon = modeIcon,
            label = displayMode.shortLabel,
            highlighted = displayMode != DisplayMode.CAMERA_DEBUG,
            enabled = true,
            onClick = onCycleDisplayMode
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
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .width(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (highlighted) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated
                )
                .border(
                    width = 1.dp,
                    color = if (highlighted) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle,
                    shape = RoundedCornerShape(8.dp)
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    !enabled -> DeskBotColors.TextSecondary.copy(alpha = 0.4f)
                    highlighted -> DeskBotColors.LimeTrack
                    else -> DeskBotColors.TextPrimary
                },
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) DeskBotColors.LimeTrack else DeskBotColors.TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun VoiceStatusPulsePill(
    voiceState: VoiceState,
    voiceLive: VoiceLiveSnapshot,
    onFreshStartClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val accent = when (voiceState) {
        VoiceState.SPEAKING, VoiceState.LISTENING -> DeskBotColors.LimeTrack
        VoiceState.CONNECTING -> DeskBotColors.AmberWarn
        VoiceState.ERROR -> DeskBotColors.CoralError
        VoiceState.OFFLINE -> DeskBotColors.TextSecondary
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, accent, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            text = "VOICE: ${voiceState.hudLabel}${if (voiceLive.isMuted) " (MUTED)" else ""}",
            style = MaterialTheme.typography.labelSmall,
            color = accent
        )
        if (voiceLive.isFreshStartSession) {
            Text(
                text = "FRESH START",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.AmberWarn
            )
        } else if (voiceState.isConnected) {
            Text(
                text = "· FRESH",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary,
                modifier = Modifier.clickable(onClick = onFreshStartClick)
            )
        }
        // Minimal live audio level bar
        val level = voiceLive.audioLevel.coerceIn(0f, 1f)
        Canvas(
            modifier = Modifier
                .width(44.dp)
                .height(6.dp)
        ) {
            drawRoundRect(
                color = DeskBotColors.SurfaceElevated,
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
            val fillW = (size.width * level).coerceAtLeast(if (level > 0.02f) 4f else 0f)
            if (fillW > 0f) {
                drawRoundRect(
                    color = accent,
                    size = Size(fillW, size.height),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
            }
        }
        if (voiceLive.isWaitingForGestureAnswer) {
            Text(
                text = "ASKING GESTURE",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.AmberWarn
            )
        }
    }
}

@Composable
private fun LiveVoiceCaptionBar(
    userCaption: String,
    assistantCaption: String,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .width(440.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        if (userCaption.isNotBlank()) {
            Text(
                text = "YOU: $userCaption",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary,
                maxLines = 1
            )
        }
        if (assistantCaption.isNotBlank()) {
            Text(
                text = "SPARK: $assistantCaption",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun VoiceActionBanner(
    message: String,
    showSettingsShortcut: Boolean,
    shortcutLabel: String = "Open Settings",
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeskBotColors.HudScrim)
            .border(1.5.dp, DeskBotColors.AmberWarn, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = DeskBotColors.AmberWarn,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (showSettingsShortcut) {
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DeskBotColors.LimeTrack,
                    contentColor = DeskBotColors.BlackVoid
                )
            ) {
                Text(shortcutLabel, style = MaterialTheme.typography.labelSmall, color = Color.Black)
            }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Dismiss",
                tint = DeskBotColors.TextSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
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
                text = "Spark processes camera frames 100% on-device with MediaPipe Face Landmarker to compute pan/tilt tracking offsets (can be disabled in Settings).",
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
