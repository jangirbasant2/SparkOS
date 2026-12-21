package com.deskbot.app.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.ComposedFaceSpec
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.EyePrimitive
import com.deskbot.app.avatar.engine.FaceEffectPrimitive
import com.deskbot.app.avatar.engine.MouthPrimitive
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.engine.PixelFaceCanvas
import com.deskbot.app.avatar.engine.PixelStamp16x16
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_ACCENT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_EMPTY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_HIGHLIGHT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PRIMARY
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.gestures.FingerGunTarget

private enum class StudioModeTab(val label: String) {
    STAMP_EDITOR("16×16 STAMP EDITOR"),
    FREE_MIX("FREE-MIX COMPOSER")
}

private enum class StudioStampSlot(val label: String) {
    LEFT_EYE("LEFT EYE"),
    RIGHT_EYE("RIGHT EYE"),
    MOUTH("MOUTH")
}

private enum class StudioPreviewPreset(
    val label: String,
    val expression: AvatarFaceExpression,
    val mouthShape: MouthShape = MouthShape.CLOSED,
    val speaking: Boolean = false,
    val useCustom: Boolean = false
) {
    CUSTOM("CUSTOM PACK", AvatarFaceExpression.IDLE, useCustom = true),
    IDLE("IDLE", AvatarFaceExpression.IDLE),
    HAPPY("HAPPY", AvatarFaceExpression.HAPPY),
    EMPATHETIC("CALM", AvatarFaceExpression.EMPATHETIC),
    SURPRISED("SURPRISED", AvatarFaceExpression.SURPRISED),
    PLAYFUL("PLAYFUL", AvatarFaceExpression.PLAYFUL),
    FOCUSED("THINKING", AvatarFaceExpression.FOCUSED),
    SLEEPY("SLEEPY", AvatarFaceExpression.SLEEPY),
    HEART("HEART", AvatarFaceExpression.GESTURE_HEART),
    SPARKLE("THUMBS UP", AvatarFaceExpression.GESTURE_SPARKLE),
    CROSS("CROSS", AvatarFaceExpression.GESTURE_CROSS),
    CURIOUS("CURIOUS", AvatarFaceExpression.CURIOUS),
    STARSTRUCK("STARSTRUCK", AvatarFaceExpression.STARSTRUCK),
    COOL("COOL", AvatarFaceExpression.COOL),
    SHY_BLUSH("SHY BLUSH", AvatarFaceExpression.SHY_BLUSH),
    WINK("WINK", AvatarFaceExpression.WINK),
    GRUMPY("GRUMPY", AvatarFaceExpression.GRUMPY),
    DROWSY("DROWSY", AvatarFaceExpression.DROWSY),
    LOW_BATTERY("LOW BATT", AvatarFaceExpression.LOW_BATTERY),
    CHARGING("CHARGING", AvatarFaceExpression.CHARGING),
    GLITCH_ERROR("GLITCH", AvatarFaceExpression.GLITCH_ERROR),
    NERVOUS_AIM("NERVOUS AIM", AvatarFaceExpression.NERVOUS_AIM),
    SHOT_LEFT_EYE("SHOT LEFT", AvatarFaceExpression.SHOT_LEFT_EYE),
    SHOT_RIGHT_EYE("SHOT RIGHT", AvatarFaceExpression.SHOT_RIGHT_EYE),
    SHOT_BOTH_EYES("SHOT BOTH", AvatarFaceExpression.SHOT_BOTH_EYES),
    SPEAKING("SPEAKING", AvatarFaceExpression.HAPPY, mouthShape = MouthShape.WIDE_OPEN, speaking = true),
    LISTENING("LISTENING", AvatarFaceExpression.LISTENING)
}

@Composable
fun PixelStudioScreen(
    savedPack: CustomPixelPack,
    palette: AvatarPalette,
    retroPixelGridEffect: Boolean,
    blinkProgress: Float,
    initialFreeMixTab: Boolean = false,
    onFrameTick: (Long) -> Unit,
    onSavePack: (CustomPixelPack) -> Unit,
    onResetPack: () -> Unit,
    onTestComposedFace: (ComposedFaceSpec) -> Unit = {},
    onOpenFacesGuide: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember(initialFreeMixTab) {
        mutableStateOf(if (initialFreeMixTab) StudioModeTab.FREE_MIX else StudioModeTab.STAMP_EDITOR)
    }
    var draftPack by remember(savedPack) { mutableStateOf(savedPack) }
    var activeSlot by remember { mutableStateOf(StudioStampSlot.LEFT_EYE) }
    var brushCell by remember { mutableIntStateOf(CELL_PRIMARY) }
    var selectedPreset by remember { mutableStateOf(StudioPreviewPreset.CUSTOM) }
    var savedBannerVisible by remember { mutableStateOf(false) }

    var freeLeftEye by remember { mutableStateOf(EyePrimitive.CURIOUS_RAISED) }
    var freeRightEye by remember { mutableStateOf(EyePrimitive.WINK) }
    var freeMouth by remember { mutableStateOf(MouthPrimitive.CAT_W) }
    var freeEffect by remember { mutableStateOf(FaceEffectPrimitive.SPARKLES) }

    val composedSpec = ComposedFaceSpec(
        leftEye = freeLeftEye,
        rightEye = freeRightEye,
        mouth = freeMouth,
        effect = freeEffect
    )

    val activeStamp = when (activeSlot) {
        StudioStampSlot.LEFT_EYE -> draftPack.leftEye
        StudioStampSlot.RIGHT_EYE -> draftPack.rightEye
        StudioStampSlot.MOUTH -> draftPack.mouth
    }

    fun paintPixel(gx: Int, gy: Int, cellValue: Int) {
        if (gx !in 0 until PixelStamp16x16.GRID_DIM || gy !in 0 until PixelStamp16x16.GRID_DIM) return
        savedBannerVisible = false
        draftPack = when (activeSlot) {
            StudioStampSlot.LEFT_EYE -> {
                val updatedLeft = draftPack.leftEye.withPixel(gx, gy, cellValue)
                val updatedRight = if (draftPack.useSymmetryForEyes) {
                    draftPack.rightEye.withPixel(PixelStamp16x16.GRID_DIM - 1 - gx, gy, cellValue)
                } else {
                    draftPack.rightEye
                }
                draftPack.copy(leftEye = updatedLeft, rightEye = updatedRight)
            }
            StudioStampSlot.RIGHT_EYE -> {
                val updatedRight = draftPack.rightEye.withPixel(gx, gy, cellValue)
                val updatedLeft = if (draftPack.useSymmetryForEyes) {
                    draftPack.leftEye.withPixel(PixelStamp16x16.GRID_DIM - 1 - gx, gy, cellValue)
                } else {
                    draftPack.leftEye
                }
                draftPack.copy(leftEye = updatedLeft, rightEye = updatedRight)
            }
            StudioStampSlot.MOUTH -> {
                draftPack.copy(mouth = draftPack.mouth.withPixel(gx, gy, cellValue))
            }
        }
        selectedPreset = StudioPreviewPreset.CUSTOM
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp)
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
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeskBotColors.SurfaceElevated)
                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = DeskBotColors.TextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("SPARK // PIXEL FACE STUDIO", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "16×16 STAMP EDITOR, FREE-MIX COMPOSER & 64×36 PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onOpenFacesGuide) {
                    Text("Faces Guide", style = MaterialTheme.typography.labelSmall)
                }
                if (activeTab == StudioModeTab.STAMP_EDITOR) {
                    Text("Use Custom Pack", style = MaterialTheme.typography.labelMedium, color = DeskBotColors.TextSecondary)
                    Switch(
                        checked = draftPack.enabled,
                        onCheckedChange = { enabled ->
                            val next = draftPack.copy(enabled = enabled)
                            draftPack = next
                            onSavePack(next)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = DeskBotColors.BlackVoid,
                            checkedTrackColor = DeskBotColors.LimeTrack
                        )
                    )
                    OutlinedButton(
                        onClick = {
                            onResetPack()
                            savedBannerVisible = false
                            draftPack = CustomPixelPack()
                        }
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset")
                    }
                    Button(
                        onClick = {
                            val toSave = draftPack.copy(enabled = true)
                            draftPack = toSave
                            onSavePack(toSave)
                            savedBannerVisible = true
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DeskBotColors.LimeTrack,
                            contentColor = DeskBotColors.BlackVoid
                        )
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (savedBannerVisible) "Saved & Active" else "Save Pack", color = Color.Black)
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            freeLeftEye = EyePrimitive.entries.random()
                            freeRightEye = EyePrimitive.entries.random()
                            freeMouth = MouthPrimitive.entries.random()
                            freeEffect = FaceEffectPrimitive.entries.random()
                        }
                    ) {
                        Text("Random Mix", style = MaterialTheme.typography.labelSmall)
                    }
                    Button(
                        onClick = { onTestComposedFace(composedSpec) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DeskBotColors.LimeTrack,
                            contentColor = DeskBotColors.BlackVoid
                        )
                    ) {
                        Text("Test on HUD (5s)", style = MaterialTheme.typography.labelSmall, color = Color.Black)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Studio Mode Tabs
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            StudioModeTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceDark)
                        .border(1.dp, if (selected) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                        .clickable { activeTab = tab }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Main two-pane Studio layout
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (activeTab == StudioModeTab.STAMP_EDITOR) {
                // Left Pane: 16x16 Interactive Stamp Grid + Brushes
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DeskBotColors.SurfaceDark)
                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioStampSlot.entries.forEach { slot ->
                            val selected = slot == activeSlot
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated)
                                    .border(1.dp, if (selected) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable { activeSlot = slot }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = slot.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StudioPixelGridCanvas(
                            stamp = activeStamp,
                            palette = palette,
                            onPaintCell = { gx, gy -> paintPixel(gx, gy, brushCell) },
                            modifier = Modifier
                                .size(216.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black)
                                .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
                        )

                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("BRUSH", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.TextSecondary)
                            BrushOptionChip("Primary LED", Color(palette.primaryArgb), brushCell == CELL_PRIMARY) { brushCell = CELL_PRIMARY }
                            BrushOptionChip("Highlight White", Color(palette.secondaryArgb), brushCell == CELL_HIGHLIGHT) { brushCell = CELL_HIGHLIGHT }
                            BrushOptionChip("Accent / Blush", Color(palette.blushArgb), brushCell == CELL_ACCENT) { brushCell = CELL_ACCENT }
                            BrushOptionChip("Eraser (Off)", Color.DarkGray, brushCell == CELL_EMPTY) { brushCell = CELL_EMPTY }

                            if (activeSlot != StudioStampSlot.MOUTH) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("L/R Symmetry", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.TextPrimary)
                                    Switch(
                                        checked = draftPack.useSymmetryForEyes,
                                        onCheckedChange = { draftPack = draftPack.copy(useSymmetryForEyes = it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = DeskBotColors.BlackVoid,
                                            checkedTrackColor = DeskBotColors.LimeTrack
                                        )
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    draftPack = when (activeSlot) {
                                        StudioStampSlot.LEFT_EYE -> if (draftPack.useSymmetryForEyes) {
                                            draftPack.copy(leftEye = PixelStamp16x16.empty(), rightEye = PixelStamp16x16.empty())
                                        } else {
                                            draftPack.copy(leftEye = PixelStamp16x16.empty())
                                        }
                                        StudioStampSlot.RIGHT_EYE -> if (draftPack.useSymmetryForEyes) {
                                            draftPack.copy(leftEye = PixelStamp16x16.empty(), rightEye = PixelStamp16x16.empty())
                                        } else {
                                            draftPack.copy(rightEye = PixelStamp16x16.empty())
                                        }
                                        StudioStampSlot.MOUTH -> draftPack.copy(mouth = PixelStamp16x16.empty())
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Clear ${activeSlot.label}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            } else {
                // Left Pane: Combinatorial Free-Mix Composer
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DeskBotColors.SurfaceDark)
                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    PrimitiveChipRowSelector(
                        title = "LEFT EYE (${EyePrimitive.entries.size})",
                        items = EyePrimitive.entries,
                        selected = freeLeftEye,
                        labelOf = { it.name },
                        onSelect = { freeLeftEye = it }
                    )
                    PrimitiveChipRowSelector(
                        title = "RIGHT EYE (${EyePrimitive.entries.size})",
                        items = EyePrimitive.entries,
                        selected = freeRightEye,
                        labelOf = { it.name },
                        onSelect = { freeRightEye = it }
                    )
                    PrimitiveChipRowSelector(
                        title = "MOUTH (${MouthPrimitive.entries.size})",
                        items = MouthPrimitive.entries,
                        selected = freeMouth,
                        labelOf = { it.name },
                        onSelect = { freeMouth = it }
                    )
                    PrimitiveChipRowSelector(
                        title = "EFFECT (${FaceEffectPrimitive.entries.size})",
                        items = FaceEffectPrimitive.entries,
                        selected = freeEffect,
                        labelOf = { it.name },
                        onSelect = { freeEffect = it }
                    )
                }
            }

            // Right Pane: Live 64x36 Animated Preview + Preset Tester
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(DeskBotColors.SurfaceDark)
                    .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("LIVE 64×36 PREVIEW", style = MaterialTheme.typography.labelMedium, color = DeskBotColors.TextPrimary)
                    Text(
                        text = if (activeTab == StudioModeTab.FREE_MIX) {
                            composedSpec.summaryLabel()
                        } else {
                            "PRESET: ${selectedPreset.label}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                }

                val previewState = if (activeTab == StudioModeTab.FREE_MIX) {
                    AvatarResolvedState(
                        expression = AvatarFaceExpression.PLAYFUL,
                        composedFace = composedSpec,
                        activeSpecId = "COMPOSED_FACE",
                        followFaceOnScreen = false,
                        showZzzParticles = freeEffect == FaceEffectPrimitive.ZZZ,
                        showStartleSpark = freeEffect == FaceEffectPrimitive.EXCLAMATION,
                        showQuestionSpark = freeEffect == FaceEffectPrimitive.QUESTION,
                        showSweatDrop = freeEffect == FaceEffectPrimitive.SWEAT_DROP,
                        showSparkleOverlay = freeEffect == FaceEffectPrimitive.SPARKLES,
                        showHeartBlush = freeEffect == FaceEffectPrimitive.BLUSH,
                        showAngerVein = freeEffect == FaceEffectPrimitive.ANGER_VEIN,
                        showChargingBolt = freeEffect == FaceEffectPrimitive.LIGHTNING,
                        showComposedElectricSparks = freeEffect == FaceEffectPrimitive.ELECTRIC_SPARKS
                    )
                } else {
                    val studioShotTarget = when (selectedPreset) {
                        StudioPreviewPreset.SHOT_LEFT_EYE -> FingerGunTarget.LEFT
                        StudioPreviewPreset.SHOT_RIGHT_EYE -> FingerGunTarget.RIGHT
                        StudioPreviewPreset.SHOT_BOTH_EYES -> FingerGunTarget.BOTH
                        else -> null
                    }
                    AvatarResolvedState(
                        expression = selectedPreset.expression,
                        followFaceOnScreen = false,
                        shotTarget = studioShotTarget,
                        shotElapsedMs = if (studioShotTarget != null) 1_200L else 0L,
                        mouthShape = selectedPreset.mouthShape,
                        isSpeaking = selectedPreset.speaking,
                        isListening = selectedPreset == StudioPreviewPreset.LISTENING,
                        showZzzParticles = selectedPreset == StudioPreviewPreset.SLEEPY,
                        showStartleSpark = selectedPreset == StudioPreviewPreset.SURPRISED,
                        showQuestionSpark = selectedPreset == StudioPreviewPreset.CURIOUS,
                        showSweatDrop = selectedPreset == StudioPreviewPreset.NERVOUS_AIM,
                        showSparkleOverlay = selectedPreset == StudioPreviewPreset.HAPPY ||
                            selectedPreset == StudioPreviewPreset.SPARKLE ||
                            selectedPreset == StudioPreviewPreset.STARSTRUCK,
                        showHeartBlush = selectedPreset == StudioPreviewPreset.HAPPY ||
                            selectedPreset == StudioPreviewPreset.HEART ||
                            selectedPreset == StudioPreviewPreset.SHY_BLUSH,
                        showLowBatteryIcon = selectedPreset == StudioPreviewPreset.LOW_BATTERY,
                        showChargingBolt = selectedPreset == StudioPreviewPreset.CHARGING,
                        showGlitchEffect = selectedPreset == StudioPreviewPreset.GLITCH_ERROR,
                        equalizerBars = if (selectedPreset == StudioPreviewPreset.LISTENING) {
                            listOf(0.3f, 0.7f, 0.9f, 0.5f, 0.8f, 1.0f, 0.7f, 0.4f, 0.9f, 0.6f, 0.4f, 0.2f)
                        } else {
                            List(AvatarResolvedState.EQUALIZER_BAR_COUNT) { 0f }
                        }
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(10.dp))
                ) {
                    PixelFaceCanvas(
                        resolvedState = previewState,
                        blinkProgress = if (activeTab == StudioModeTab.STAMP_EDITOR && selectedPreset == StudioPreviewPreset.SLEEPY) 0f else blinkProgress,
                        palette = palette,
                        retroPixelGridEffect = retroPixelGridEffect,
                        customPack = draftPack,
                        overrideCustomPackPreview = activeTab == StudioModeTab.STAMP_EDITOR && selectedPreset.useCustom,
                        onFrameTick = onFrameTick
                    )
                }

                if (activeTab == StudioModeTab.STAMP_EDITOR) {
                    Text("EXPRESSION TESTER (TAP TO PREVIEW)", style = MaterialTheme.typography.labelSmall, color = DeskBotColors.TextSecondary)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioPreviewPreset.entries.forEach { preset ->
                            val active = preset == selectedPreset
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated)
                                    .border(1.dp, if (active) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable { selectedPreset = preset }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Tip: Spark can also call `compose_face(left_eye, right_eye, mouth, effect)` live while speaking!",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> PrimitiveChipRowSelector(
    title: String,
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = DeskBotColors.LimeTrack)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items.forEach { item ->
                val isSelected = item == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (isSelected) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated)
                        .border(1.dp, if (isSelected) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle, RoundedCornerShape(7.dp))
                        .clickable { onSelect(item) }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = labelOf(item),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun BrushOptionChip(
    label: String,
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) DeskBotColors.LimeTrackDim else DeskBotColors.SurfaceElevated)
            .border(1.dp, if (selected) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(swatchColor)
                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(3.dp))
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) DeskBotColors.LimeTrack else DeskBotColors.TextPrimary
        )
    }
}

@Composable
private fun StudioPixelGridCanvas(
    stamp: PixelStamp16x16,
    palette: AvatarPalette,
    onPaintCell: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = Color(palette.primaryArgb)
    val secondary = Color(palette.secondaryArgb)
    val blush = Color(palette.blushArgb)

    fun mapPosition(pos: Offset, canvasSize: Size): Pair<Int, Int> {
        val cellW = canvasSize.width / PixelStamp16x16.GRID_DIM
        val cellH = canvasSize.height / PixelStamp16x16.GRID_DIM
        val gx = (pos.x / cellW).toInt().coerceIn(0, PixelStamp16x16.GRID_DIM - 1)
        val gy = (pos.y / cellH).toInt().coerceIn(0, PixelStamp16x16.GRID_DIM - 1)
        return gx to gy
    }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val (gx, gy) = mapPosition(offset, Size(size.width.toFloat(), size.height.toFloat()))
                    onPaintCell(gx, gy)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val (gx, gy) = mapPosition(change.position, Size(size.width.toFloat(), size.height.toFloat()))
                    onPaintCell(gx, gy)
                }
            }
    ) {
        val cellW = size.width / PixelStamp16x16.GRID_DIM
        val cellH = size.height / PixelStamp16x16.GRID_DIM
        for (y in 0 until PixelStamp16x16.GRID_DIM) {
            for (x in 0 until PixelStamp16x16.GRID_DIM) {
                val cell = stamp[x, y]
                val color = when (cell) {
                    CELL_PRIMARY, PixelStamp16x16.CELL_PUPIL -> primary
                    CELL_HIGHLIGHT -> secondary
                    CELL_ACCENT -> blush
                    else -> Color(0xFF14181C)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(x * cellW + 1f, y * cellH + 1f),
                    size = Size((cellW - 2f).coerceAtLeast(1f), (cellH - 2f).coerceAtLeast(1f))
                )
            }
        }
    }
}
