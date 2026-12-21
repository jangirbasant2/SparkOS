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
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.ui.DeskBotUiState
import com.deskbot.app.ui.theme.DeskBotColors

@Composable
fun SettingsScreen(
    uiState: DeskBotUiState,
    onBack: () -> Unit,
    onToggleCameraOverlay: (Boolean) -> Unit,
    onToggleMotorTelemetry: (Boolean) -> Unit,
    onApiKeyDraftChanged: (String) -> Unit,
    onSaveApiKey: () -> Unit,
    onClearApiKey: () -> Unit,
    onTestApiKey: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var revealApiKey by remember { mutableStateOf(false) }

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
                        text = "DESKBOT // SETTINGS",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "PHASE 1 CONFIGURATION & MODULAR READINESS",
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
                SectionCard(title = "VISION & HUD OVERLAY") {
                    SettingSwitchRow(
                        title = "Show Camera Feed & Debug Overlay",
                        subtitle = "Default ON for Phases 1–4. Turn OFF for Standby mode (preps Phase 5 pixel-art face).",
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
            }

            // Right Column: Encrypted Gemini API Key + Architecture status
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
            ) {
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

                SectionCard(title = "MODULAR SUBSYSTEM MAP") {
                    Text(
                        text = "ACTIVE NOW:  core/config · vision (FaceLandmarker LIVE_STREAM)",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "STUBS READY: voice (Ph.3–4) · avatar (Ph.5) · smarthome (Ph.6) · hardware (Ph.10–12)",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.TextSecondary
                    )
                }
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
