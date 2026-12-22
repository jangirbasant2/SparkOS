package com.deskbot.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.core.config.AssistantVoice
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.LiveVoiceModel
import com.deskbot.app.core.config.RoomIdleAutoEnterOption
import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.ui.DeskBotUiState
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.recognition.FaceProfile

@Composable
fun SettingsScreen(
    uiState: DeskBotUiState,
    onBack: () -> Unit,
    onSelectDisplayMode: (DisplayMode) -> Unit,
    onSelectAutoEnterRoomIdle: (RoomIdleAutoEnterOption) -> Unit,
    onTestMemoryNotebook: () -> Unit,
    onToggleAllowAutonomousColors: (Boolean) -> Unit,
    onResetCustomAccentColor: () -> Unit,
    onToggleMirrorUserActivities: (Boolean) -> Unit,
    onSubmitWebsiteLink: (String, String) -> Unit,
    onSelectAvatarPalette: (AvatarPalette) -> Unit,
    onToggleRetroPixelGrid: (Boolean) -> Unit,
    onToggleFollowFaceOnScreen: (Boolean) -> Unit,
    onToggleAllowAiEmotionControl: (Boolean) -> Unit,
    onTogglePlayRetroSfx: (Boolean) -> Unit,
    onOpenPixelStudio: () -> Unit,
    onOpenFreeMixStudio: () -> Unit,
    onOpenFacesGuide: () -> Unit,
    onToggleCameraSensor: (Boolean) -> Unit,
    onToggleCameraOverlay: (Boolean) -> Unit,
    onToggleMotorTelemetry: (Boolean) -> Unit,
    onToggleFaceContours: (Boolean) -> Unit,
    onToggleHandTracking: (Boolean) -> Unit,
    onToggleGloveAssist: (Boolean) -> Unit,
    onSelectLiveModel: (LiveVoiceModel) -> Unit,
    onSelectAssistantVoice: (AssistantVoice) -> Unit,
    onToggleStreamCameraToVoice: (Boolean) -> Unit,
    onToggleAskUnknownGestures: (Boolean) -> Unit,
    onToggleAutoReactKnownGestures: (Boolean) -> Unit,
    onToggleLiveCaptions: (Boolean) -> Unit,
    onSelectCompanionProactivity: (SocialProactivityMode) -> Unit,
    onToggleReactAbsenceAppearance: (Boolean) -> Unit,
    onToggleEmpatheticCheckIns: (Boolean) -> Unit,
    onToggleLocalPhoneControl: (Boolean) -> Unit,
    onCompressMemoryNow: () -> Unit,
    onStartFreshSession: () -> Unit,
    onDeleteMemoryFact: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenWriteSettingsPermission: () -> Unit,
    onStartFaceEnrollment: (String) -> Unit,
    onDeleteFaceProfile: (String) -> Unit,
    onRenameCustomGesture: (String, String) -> Unit,
    onDeleteCustomGesture: (String) -> Unit,
    onApiKeyDraftChanged: (String) -> Unit,
    onSaveApiKey: () -> Unit,
    onClearApiKey: () -> Unit,
    onTestApiKey: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRefreshPermissions: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        onRefreshPermissions()
    }
    var revealApiKey by remember { mutableStateOf(false) }
    var enrollNameDraft by remember { mutableStateOf("") }
    var urlDraft by remember { mutableStateOf("") }
    var renameTargetGesture by remember { mutableStateOf<CustomGesture?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeskBotColors.SurfaceElevated)
                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to HUD",
                        tint = DeskBotColors.TextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "SPARK // SETTINGS",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "PHASE 1–5.7 JARVIS VOICE, ROOM MIRRORING, WEB ANALYZER & DRAWING",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                }
            }

            Text(
                text = "LANDSCAPE LOCK · SENSOR",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Two-column landscape layout
        Row(
            modifier = Modifier
                .fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Left Column: Display & Permissions
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
            ) {
                SectionCard(title = "PHASE 5 · PIXEL FACE & SPARK'S ROOM") {
                    Text("Display Mode", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DisplayMode.entries.forEach { mode ->
                            val selected = uiState.settings.displayMode == mode
                            Button(
                                onClick = { onSelectDisplayMode(mode) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) DeskBotColors.LimeTrack else DeskBotColors.SurfaceElevated,
                                    contentColor = if (selected) DeskBotColors.BlackVoid else DeskBotColors.TextPrimary
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = mode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) Color.Black else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Auto-Enter Spark's Room When Idle", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RoomIdleAutoEnterOption.entries.forEach { opt ->
                            val selected = uiState.settings.autoEnterRoomIdle == opt
                            Button(
                                onClick = { onSelectAutoEnterRoomIdle(opt) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) DeskBotColors.LimeTrack else DeskBotColors.SurfaceElevated,
                                    contentColor = if (selected) DeskBotColors.BlackVoid else DeskBotColors.TextPrimary
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = opt.displayLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) Color.Black else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onTestMemoryNotebook,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Test Memory Notebook Animation (Enter Spark's Room)",
                            style = MaterialTheme.typography.labelSmall,
                            color = DeskBotColors.LimeTrack
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Avatar Palette", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AvatarPalette.entries.forEach { pal ->
                            val selected = uiState.settings.avatarPalette == pal
                            Button(
                                onClick = { onSelectAvatarPalette(pal) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) Color(pal.primaryArgb) else DeskBotColors.SurfaceElevated,
                                    contentColor = if (selected) Color.Black else DeskBotColors.TextPrimary
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = pal.displayLabel.split(" ").last().uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) Color.Black else Color(pal.primaryArgb)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingSwitchRow(
                        title = "Retro Pixel Grid / LED Matrix Glow",
                        subtitle = "Crisp 1px matrix gap and subtle neon glow across 64×36 virtual blocks.",
                        checked = uiState.settings.retroPixelGridEffect,
                        onCheckedChange = onToggleRetroPixelGrid
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Follow Face on Screen (Off for Motor Body)",
                        subtitle = "Default OFF: keeps face dead-center for future pan-tilt motors while background offsetX/Y keeps tracking.",
                        checked = uiState.settings.followFaceOnScreen,
                        onCheckedChange = onToggleFollowFaceOnScreen
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Allow Spark Autonomous Color Changes",
                        subtitle = "Lets Spark shift its active hex color by mood across its face, room lights & drawing pen.",
                        checked = uiState.settings.allowAutonomousColors,
                        onCheckedChange = onToggleAllowAutonomousColors
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DeskBotColors.SurfaceElevated)
                            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(uiState.activeAccentTheme.primaryArgb))
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val moodSuffix = if (uiState.activeAccentTheme.moodReason.isNotBlank()) {
                                " · ${uiState.activeAccentTheme.moodReason}"
                            } else {
                                ""
                            }
                            Text(
                                text = "Live Color: ${uiState.activeAccentTheme.hex}$moodSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = DeskBotColors.TextPrimary
                            )
                        }
                        if (uiState.settings.customAccentHex != null) {
                            TextButton(onClick = onResetCustomAccentColor) {
                                Text("Reset", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.LimeTrack)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Mirror Basant's Activities in Room",
                        subtitle = "Mirrors real-world phone, laptop/work, eating, drinking & step-away cues cleanly in Spark's Room.",
                        checked = uiState.settings.mirrorUserActivitiesInRoom,
                        onCheckedChange = onToggleMirrorUserActivities
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Allow AI to Control Face Emotions",
                        subtitle = "Lets Gemini Live call set_bot_emotion while speaking and keeps face/voice self-aware.",
                        checked = uiState.settings.allowAiEmotionControl,
                        onCheckedChange = onToggleAllowAiEmotionControl
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Play Retro Reaction SFX",
                        subtitle = "Synthesized 8-bit zap sound effect on Finger-Gun shot reactions (auto-ducked during speech).",
                        checked = uiState.settings.playRetroReactionSfx,
                        onCheckedChange = onTogglePlayRetroSfx
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenPixelStudio,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (uiState.customPixelPack.enabled) "Studio (Custom)" else "Open Studio",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenFreeMixStudio,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Free-Mix Composer",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenFacesGuide,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Faces Guide",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                SectionCard(title = "VISION & HUD OVERLAY") {
                    SettingSwitchRow(
                        title = "Camera Sensor (Settings Only)",
                        subtitle = "OFF completely unbinds CameraX, removes the green privacy dot, and pauses presence triggers while keeping voice, face, memory & phone control running.",
                        checked = uiState.settings.cameraSensorEnabled,
                        onCheckedChange = onToggleCameraSensor
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Show Camera Feed & Debug HUD",
                        subtitle = "Switches between Full Camera Debug HUD (ON) and Pixel-Art Face (OFF). Background tracking stays active when Camera Sensor is ON.",
                        checked = uiState.settings.showCameraOverlay,
                        onCheckedChange = onToggleCameraOverlay
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Show Motor Offset Telemetry",
                        subtitle = "Display live pan (offsetX), tilt (offsetY), face scale, and FPS.",
                        checked = uiState.settings.showMotorTelemetry,
                        onCheckedChange = onToggleMotorTelemetry
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Show Face Contours",
                        subtitle = "Draw full eye outlines, iris centers, and inner/outer lip contours.",
                        checked = uiState.settings.showFaceContours,
                        onCheckedChange = onToggleFaceContours
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Enable 10-Finger Hand Tracking",
                        subtitle = "Run Phase 2 dual-hand 21-landmark skeleton and finger counter.",
                        checked = uiState.settings.enableHandTracking,
                        onCheckedChange = onToggleHandTracking
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Glove / Arm-Assisted Hand Tracking",
                        subtitle = "Use Pose wrist fallback & ROI contrast retry when wearing thick gloves.",
                        checked = uiState.settings.gloveAssistedHandTracking,
                        onCheckedChange = onToggleGloveAssist
                    )
                }

                SectionCard(title = "HARDWARE PERMISSIONS") {
                    PermissionRow(
                        name = "Camera (Phase 1+ Vision)",
                        granted = uiState.permissions.cameraGranted,
                        grantedLabel = "GRANTED",
                        deniedLabel = "REQUIRED",
                        onGrant = onRequestCameraPermission,
                        onOpenSettings = onOpenAppSettings
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionRow(
                        name = "Microphone (Phase 3–4 Gemini Live)",
                        granted = uiState.permissions.microphoneGranted,
                        grantedLabel = "READY",
                        deniedLabel = "NOT GRANTED",
                        onGrant = onRequestMicPermission,
                        onOpenSettings = onOpenAppSettings
                    )
                }

                SectionCard(title = "CUSTOM GESTURES (${uiState.customGestures.size})") {
                    Text(
                        text = "Hold an unknown 1H or 2H pose steady for 1.5s on the HUD to ask via Voice or teach manually.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DeskBotColors.TextSecondary
                    )
                    if (uiState.customGestures.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            uiState.customGestures.forEach { gesture ->
                                CustomGestureRow(
                                    gesture = gesture,
                                    onRename = {
                                        renameTargetGesture = gesture
                                        renameDraft = gesture.name
                                    },
                                    onDelete = { onDeleteCustomGesture(gesture.id) }
                                )
                            }
                        }
                    }
                }

                SectionCard(title = "LIVE VOICE & GEMINI LIVE AI") {
                    Text("Live Model", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveVoiceModel.entries.forEach { model ->
                            val selected = uiState.settings.liveModel == model
                            OutlinedButton(
                                onClick = { onSelectLiveModel(model) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) DeskBotColors.LimeTrackDim else Color.Transparent
                                )
                            ) {
                                Text(
                                    text = model.displayLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Assistant Voice", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistantVoice.entries.chunked(3).forEach { rowVoices ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowVoices.forEach { voice ->
                                    val selected = uiState.settings.assistantVoice == voice
                                    OutlinedButton(
                                        onClick = { onSelectAssistantVoice(voice) },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = if (selected) DeskBotColors.LimeTrackDim else Color.Transparent
                                        )
                                    ) {
                                        Text(
                                            text = voice.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingSwitchRow(
                        title = "Stream Camera to Voice AI (Low Data 0.5 FPS)",
                        subtitle = "Send a compact 512px JPEG every 2s so Gemini Live sees your desk.",
                        checked = uiState.settings.streamCameraToVoiceAi,
                        onCheckedChange = onToggleStreamCameraToVoice
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Ask Out Loud on Unknown Gestures",
                        subtitle = "When a 1.5s unknown hand pose occurs, ask verbally and learn via save_custom_gesture.",
                        checked = uiState.settings.askOutLoudOnUnknownGestures,
                        onCheckedChange = onToggleAskUnknownGestures
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Auto-React to Known Gestures",
                        subtitle = "Optional brief reaction when you show HEART/OK/etc. (10s cooldown).",
                        checked = uiState.settings.autoReactToKnownGestures,
                        onCheckedChange = onToggleAutoReactKnownGestures
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Show Live Voice Captions",
                        subtitle = "Render live user & Spark speech subtitles along the HUD bottom.",
                        checked = uiState.settings.showLiveVoiceCaptions,
                        onCheckedChange = onToggleLiveCaptions
                    )
                }

                SectionCard(title = "SOCIAL COMPANION & PHONE CONTROL") {
                    Text("Companion Proactivity", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SocialProactivityMode.entries.forEach { mode ->
                            val selected = uiState.settings.companionProactivity == mode
                            OutlinedButton(
                                onClick = { onSelectCompanionProactivity(mode) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) DeskBotColors.LimeTrackDim else Color.Transparent
                                )
                            ) {
                                Text(
                                    text = mode.displayLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingSwitchRow(
                        title = "React to Leave / Return",
                        subtitle = "Notice absences >4.5s and greet normal or sudden pop-in returns naturally.",
                        checked = uiState.settings.reactToAbsenceAndSuddenAppearance,
                        onCheckedChange = onToggleReactAbsenceAppearance
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Empathetic Emotion Check-Ins",
                        subtitle = "Respond gently after sustained (1.8s+) happy, frustrated, or sad expressions.",
                        checked = uiState.settings.empatheticEmotionCheckIns,
                        onCheckedChange = onToggleEmpatheticCheckIns
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Enable Local Phone Control",
                        subtitle = "Allow Spark Live tools to read/control UI, volume, media, torch, apps & navigation on this phone.",
                        checked = uiState.settings.enableLocalPhoneControl,
                        onCheckedChange = onToggleLocalPhoneControl
                    )
                }

                SectionCard(title = "PHONE CONTROL PERMISSIONS") {
                    PermissionRow(
                        name = "Spark Accessibility Service (Screen Control)",
                        granted = uiState.permissions.accessibilityEnabled,
                        grantedLabel = "ENABLED",
                        deniedLabel = "DISABLED",
                        onGrant = onOpenAccessibilitySettings,
                        onOpenSettings = onOpenAccessibilitySettings
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Blocked by Restricted Setting? Open App Info \u2192 \u22EE menu \u2192 Allow restricted settings, then return to Accessibility.",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenAppSettings) {
                        Text("Open App Info", style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionRow(
                        name = "Display Over Other Apps (Floating Bubble)",
                        granted = uiState.permissions.overlayGranted,
                        grantedLabel = "GRANTED",
                        deniedLabel = "REQUIRED FOR MINI",
                        onGrant = onOpenOverlaySettings,
                        onOpenSettings = onOpenOverlaySettings
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    PermissionRow(
                        name = "Modify System Settings (Brightness)",
                        granted = uiState.permissions.writeSettingsGranted,
                        grantedLabel = "GRANTED",
                        deniedLabel = "WINDOW ONLY",
                        onGrant = onOpenWriteSettingsPermission,
                        onOpenSettings = onOpenWriteSettingsPermission
                    )
                }
            }

            // Right Column: Face Profiles, Encrypted Gemini API Key & Architecture status
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
            ) {
                SectionCard(title = "ENROLLED FACES (${uiState.enrolledFaces.size})") {
                    val hasBasant = uiState.enrolledFaces.any { it.name.equals("Basant", ignoreCase = true) }
                    if (!hasBasant) {
                        Button(
                            onClick = { onStartFaceEnrollment("Basant") },
                            enabled = uiState.permissions.cameraGranted,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Enroll Basant (Owner Shortcut)", style = MaterialTheme.typography.labelMedium, color = Color.Black)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = enrollNameDraft,
                            onValueChange = { enrollNameDraft = it },
                            singleLine = true,
                            label = { Text("Enroll Name") },
                            placeholder = { Text("e.g. Basant") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = DeskBotColors.LimeTrack,
                                unfocusedBorderColor = DeskBotColors.BorderSubtle,
                                focusedLabelColor = DeskBotColors.LimeTrack,
                                cursorColor = DeskBotColors.LimeTrack
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onStartFaceEnrollment(enrollNameDraft) },
                            enabled = enrollNameDraft.trim().isNotEmpty() && uiState.permissions.cameraGranted,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PersonAdd,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Enroll", style = MaterialTheme.typography.labelMedium, color = Color.Black)
                        }
                    }
                    if (uiState.enrolledFaces.isEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No faces enrolled yet. Tap Enroll to capture 5 samples in live HUD.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DeskBotColors.TextSecondary
                        )
                    } else {
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            uiState.enrolledFaces.forEach { profile ->
                                FaceProfileRow(
                                    profile = profile,
                                    onDelete = { onDeleteFaceProfile(profile.id) }
                                )
                            }
                        }
                    }
                }
                SectionCard(title = "GEMINI API CREDENTIALS") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = DeskBotColors.LimeTrack,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Stored locally with AES-256 EncryptedSharedPreferences",
                            style = MaterialTheme.typography.labelSmall,
                            color = DeskBotColors.TextSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = uiState.apiKeyDraft,
                        onValueChange = onApiKeyDraftChanged,
                        singleLine = true,
                        label = { Text("Gemini API Key") },
                        placeholder = { Text("AIza...") },
                        visualTransformation = if (revealApiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { revealApiKey = !revealApiKey }) {
                                Icon(
                                    imageVector = if (revealApiKey) {
                                        Icons.Filled.VisibilityOff
                                    } else {
                                        Icons.Filled.Visibility
                                    },
                                    contentDescription = if (revealApiKey) "Hide key" else "Show key"
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeskBotColors.LimeTrack,
                            unfocusedBorderColor = DeskBotColors.BorderSubtle,
                            focusedLabelColor = DeskBotColors.LimeTrack,
                            cursorColor = DeskBotColors.LimeTrack
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onTestApiKey,
                            enabled = uiState.apiKeyStatus !is ApiKeyStatus.Testing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            )
                        ) {
                            if (uiState.apiKeyStatus is ApiKeyStatus.Testing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = DeskBotColors.BlackVoid
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = "Test Key",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.Black
                            )
                        }

                        OutlinedButton(onClick = onSaveApiKey) {
                            Text("Save", style = MaterialTheme.typography.labelMedium)
                        }

                        if (uiState.apiKeyDraft.isNotEmpty() || uiState.settings.hasGeminiApiKey) {
                            OutlinedButton(onClick = onClearApiKey) {
                                Text("Clear", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    ApiKeyStatusBanner(
                        status = uiState.apiKeyStatus,
                        hasSavedKey = uiState.settings.hasGeminiApiKey
                    )
                }

                SectionCard(title = "SEND LINK TO SPARK (WEB ANALYZER)") {
                    Text(
                        text = "Paste a live URL or domain (e.g. allbasant.tech) so headless Chromium renders the page for Spark's critique.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DeskBotColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = urlDraft,
                            onValueChange = { urlDraft = it },
                            singleLine = true,
                            label = { Text("Website URL") },
                            placeholder = { Text("allbasant.tech") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = DeskBotColors.LimeTrack,
                                unfocusedBorderColor = DeskBotColors.BorderSubtle,
                                focusedLabelColor = DeskBotColors.LimeTrack,
                                cursorColor = DeskBotColors.LimeTrack
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSubmitWebsiteLink(urlDraft, "full honest critique") },
                            enabled = urlDraft.trim().isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            )
                        ) {
                            Text("Analyze", style = MaterialTheme.typography.labelMedium, color = Color.Black)
                        }
                    }
                }

                SectionCard(title = "SPARK MEMORY (${uiState.memorySnapshot.facts.size} FACTS · ${uiState.memorySnapshot.sessionCount} SESSIONS)") {
                    val mem = uiState.memorySnapshot
                    Text(
                        text = "Folder: ${mem.folderPathLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                    if (mem.mirrorPathLabel.isNotBlank()) {
                        Text(
                            text = "Mirror: ${mem.mirrorPathLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = DeskBotColors.TextSecondary
                        )
                    }
                    if (mem.isFreshStartActive) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "ACTIVE NOW: FRESH START (Isolated Single Session — Permanent History Safe)",
                            style = MaterialTheme.typography.labelSmall,
                            color = DeskBotColors.AmberWarn
                        )
                    }
                    if (mem.lastCompressionNote.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = mem.lastCompressionNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = DeskBotColors.TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCompressMemoryNow,
                            enabled = !mem.isCompressing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DeskBotColors.LimeTrack,
                                contentColor = DeskBotColors.BlackVoid
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (mem.isCompressing) "Compressing..." else "Compress Memory Now",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black
                            )
                        }
                        OutlinedButton(
                            onClick = onStartFreshSession,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Fresh Start (This Session Only)",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    if (mem.facts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Stored Core Facts (${mem.facts.size})", style = MaterialTheme.typography.labelMedium, color = DeskBotColors.TextPrimary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            mem.facts.reversed().forEach { item ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(DeskBotColors.SurfaceElevated)
                                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.category,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = DeskBotColors.LimeTrack
                                        )
                                        Text(
                                            text = item.fact,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = DeskBotColors.TextPrimary
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteMemoryFact(item.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Delete fact",
                                            tint = DeskBotColors.CoralError,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (mem.compressedHistoryMarkdown.removePrefix("# Spark Memory History").isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Compressed History", style = MaterialTheme.typography.labelMedium, color = DeskBotColors.TextPrimary)
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(96.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(DeskBotColors.SurfaceElevated)
                                .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                                .padding(8.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = mem.compressedHistoryMarkdown,
                                style = MaterialTheme.typography.labelSmall,
                                color = DeskBotColors.TextSecondary
                            )
                        }
                    }
                }

                SectionCard(title = "MODULAR SUBSYSTEM MAP") {
                    Text(
                        text = "ACTIVE NOW:  core/config · vision · voice · memory · social · avatar (Free-Mix) · devicecontrol · overlay",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "STUBS READY: smarthome (Ph.6) · hardware (Ph.10–12)",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.TextSecondary
                    )
                }
            }
        }
    }

    val editingGesture = renameTargetGesture
    if (editingGesture != null) {
        AlertDialog(
            onDismissRequest = { renameTargetGesture = null },
            containerColor = DeskBotColors.SurfaceDark,
            title = {
                Text("RENAME GESTURE", style = MaterialTheme.typography.titleMedium, color = DeskBotColors.LimeTrack)
            },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("Gesture Name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DeskBotColors.LimeTrack,
                        unfocusedBorderColor = DeskBotColors.BorderSubtle,
                        focusedLabelColor = DeskBotColors.LimeTrack,
                        cursorColor = DeskBotColors.LimeTrack
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameCustomGesture(editingGesture.id, renameDraft)
                        renameTargetGesture = null
                    },
                    enabled = renameDraft.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeskBotColors.LimeTrack,
                        contentColor = DeskBotColors.BlackVoid
                    )
                ) {
                    Text("Save", color = Color.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetGesture = null }) {
                    Text("Cancel", color = DeskBotColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun FaceProfileRow(
    profile: FaceProfile,
    onDelete: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(DeskBotColors.SurfaceElevated)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(profile.name, style = MaterialTheme.typography.titleMedium, color = DeskBotColors.TextPrimary)
            Text(
                "${profile.embeddings.size} geometric samples",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.LimeTrack
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Delete ${profile.name}",
                tint = DeskBotColors.CoralError,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun CustomGestureRow(
    gesture: CustomGesture,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(DeskBotColors.SurfaceElevated)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(gesture.name.uppercase(), style = MaterialTheme.typography.titleMedium, color = DeskBotColors.TextPrimary)
            Text(
                "${gesture.handCount}-hand learned pose",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.LimeTrack
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = onRename, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Rename ${gesture.name}",
                    tint = DeskBotColors.TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete ${gesture.name}",
                    tint = DeskBotColors.CoralError,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DeskBotColors.SurfaceDark)
            .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = DeskBotColors.LimeTrack
        )
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = DeskBotColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = DeskBotColors.BlackVoid,
                checkedTrackColor = DeskBotColors.LimeTrack,
                uncheckedThumbColor = DeskBotColors.TextSecondary,
                uncheckedTrackColor = DeskBotColors.SurfaceElevated
            )
        )
    }
}

@Composable
private fun PermissionRow(
    name: String,
    granted: Boolean,
    grantedLabel: String,
    deniedLabel: String,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = if (granted) grantedLabel else deniedLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) DeskBotColors.LimeTrack else DeskBotColors.AmberWarn
            )
        }
        if (!granted) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onGrant) {
                    Text("Grant", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Text("System", style = MaterialTheme.typography.labelSmall)
                }
            }
        } else {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = grantedLabel,
                tint = DeskBotColors.LimeTrack,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ApiKeyStatusBanner(
    status: ApiKeyStatus,
    hasSavedKey: Boolean
) {
    val (label, color, icon) = when (status) {
        is ApiKeyStatus.Idle -> {
            if (hasSavedKey) {
                Triple("Saved locally. Tap Test Key to verify.", DeskBotColors.TextSecondary, null)
            } else {
                Triple("No key stored yet.", DeskBotColors.TextSecondary, null)
            }
        }
        is ApiKeyStatus.Testing -> Triple("Testing against Gemini API...", DeskBotColors.AmberWarn, null)
        is ApiKeyStatus.Connected -> {
            val detail = status.sampleModel?.let { " ($it)" }.orEmpty()
            Triple("Connected$detail", DeskBotColors.LimeTrack, Icons.Filled.CheckCircle)
        }
        is ApiKeyStatus.InvalidKey -> Triple("Invalid Key: ${status.message}", DeskBotColors.CoralError, Icons.Filled.ErrorOutline)
        is ApiKeyStatus.NetworkError -> Triple("Network Error: ${status.message}", DeskBotColors.AmberWarn, Icons.Filled.ErrorOutline)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(DeskBotColors.SurfaceElevated)
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
