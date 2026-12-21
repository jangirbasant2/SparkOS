package com.deskbot.app.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.deskbot.app.avatar.engine.AvatarExpressionCatalog
import com.deskbot.app.avatar.engine.AvatarExpressionCategory
import com.deskbot.app.avatar.engine.AvatarExpressionSpec
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.avatar.engine.PixelFaceCanvas
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.gestures.FingerGunTarget

/**
 * Scrollable landscape visual reference of every Spark pixel-art expression,
 * its exact trigger condition, priority rank, live active status banner, and 3-second test preview.
 */
@Composable
fun FacesAndTriggersScreen(
    resolvedState: AvatarResolvedState,
    blinkProgress: Float,
    palette: AvatarPalette,
    retroPixelGridEffect: Boolean,
    customPack: CustomPixelPack,
    onFrameTick: (Long) -> Unit,
    onPreviewExpression: (AvatarExpressionSpec) -> Unit,
    onOpenFreeMixStudio: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedCategory by remember { mutableStateOf<AvatarExpressionCategory?>(null) }

    val filteredSpecs = remember(selectedCategory) {
        if (selectedCategory == null) {
            AvatarExpressionCatalog.entries
        } else {
            AvatarExpressionCatalog.entries.filter { it.category == selectedCategory }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        // Header Bar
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
                    Text("SPARK // FACES & TRIGGER GUIDE", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "ALL ${AvatarExpressionCatalog.entries.size} PRESETS + UNLIMITED COMPOSED FACES · LIVE PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = DeskBotColors.LimeTrack
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(onClick = onOpenFreeMixStudio) {
                    Text("Free-Mix Composer", style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    text = if (resolvedState.followFaceOnScreen) "GAZE: FOLLOW" else "CENTER LOCKED (MOTOR READY)",
                    style = MaterialTheme.typography.labelSmall,
                    color = DeskBotColors.LimeTrack
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Live Status Banner with live mini preview reflecting any "Test (3s)" click immediately
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(DeskBotColors.SurfaceDark)
                .border(1.dp, DeskBotColors.LimeTrack.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(104.dp)
                    .height(58.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
            ) {
                PixelFaceCanvas(
                    resolvedState = resolvedState,
                    blinkProgress = blinkProgress,
                    palette = palette,
                    retroPixelGridEffect = retroPixelGridEffect,
                    customPack = customPack,
                    onFrameTick = onFrameTick
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "ACTIVE NOW: ${resolvedState.activeSpecId} — ${resolvedState.activeReason}",
                    style = MaterialTheme.typography.titleSmall,
                    color = DeskBotColors.LimeTrack
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Priority hierarchy: System/Error > Speaking > Hand Gestures > Phone Action > Social > Sustained Emotion > Low Battery > Idle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DeskBotColors.TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Category Filter Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CategoryFilterChip(
                label = "ALL (${AvatarExpressionCatalog.entries.size})",
                accentColor = DeskBotColors.LimeTrack,
                selected = selectedCategory == null,
                onClick = { selectedCategory = null }
            )
            AvatarExpressionCategory.entries.forEach { cat ->
                val count = AvatarExpressionCatalog.entries.count { it.category == cat }
                CategoryFilterChip(
                    label = "${cat.label} ($count)",
                    accentColor = Color(cat.badgeArgb),
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Scrollable 2-Column Landscape Grid
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(filteredSpecs, key = { it.id }) { spec ->
                FaceTriggerCard(
                    spec = spec,
                    isActiveNow = resolvedState.activeSpecId == spec.id,
                    palette = palette,
                    retroPixelGridEffect = retroPixelGridEffect,
                    customPack = customPack,
                    onTestClick = { onPreviewExpression(spec) }
                )
            }
        }
    }
}

@Composable
private fun CategoryFilterChip(
    label: String,
    accentColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accentColor.copy(alpha = 0.2f) else DeskBotColors.SurfaceElevated)
            .border(1.dp, if (selected) accentColor else DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) accentColor else DeskBotColors.TextPrimary
        )
    }
}

@Composable
private fun FaceTriggerCard(
    spec: AvatarExpressionSpec,
    isActiveNow: Boolean,
    palette: AvatarPalette,
    retroPixelGridEffect: Boolean,
    customPack: CustomPixelPack,
    onTestClick: () -> Unit
) {
    val categoryColor = Color(spec.category.badgeArgb)
    val cardShotTarget = when (spec.expression) {
        AvatarFaceExpression.SHOT_LEFT_EYE -> FingerGunTarget.LEFT
        AvatarFaceExpression.SHOT_RIGHT_EYE -> FingerGunTarget.RIGHT
        AvatarFaceExpression.SHOT_BOTH_EYES -> FingerGunTarget.BOTH
        else -> null
    }
    val previewResolved = AvatarResolvedState(
        expression = spec.expression,
        activeSpecId = spec.id,
        followFaceOnScreen = false,
        shotTarget = cardShotTarget,
        shotElapsedMs = if (cardShotTarget != null) 1_200L else 0L,
        mouthShape = if (spec.isSpeakingPreview) MouthShape.WIDE_OPEN else MouthShape.CLOSED,
        isSpeaking = spec.isSpeakingPreview,
        isListening = spec.expression == AvatarFaceExpression.LISTENING,
        showZzzParticles = spec.expression == AvatarFaceExpression.SLEEPY,
        showStartleSpark = spec.expression == AvatarFaceExpression.SURPRISED,
        showQuestionSpark = spec.expression == AvatarFaceExpression.CURIOUS,
        showSweatDrop = spec.expression == AvatarFaceExpression.NERVOUS_AIM,
        showSparkleOverlay = spec.expression == AvatarFaceExpression.HAPPY ||
            spec.expression == AvatarFaceExpression.GESTURE_SPARKLE ||
            spec.expression == AvatarFaceExpression.STARSTRUCK,
        showHeartBlush = spec.expression == AvatarFaceExpression.GESTURE_HEART ||
            spec.expression == AvatarFaceExpression.SHY_BLUSH ||
            spec.expression == AvatarFaceExpression.HAPPY,
        showLowBatteryIcon = spec.expression == AvatarFaceExpression.LOW_BATTERY,
        showChargingBolt = spec.expression == AvatarFaceExpression.CHARGING,
        showGlitchEffect = spec.expression == AvatarFaceExpression.GLITCH_ERROR,
        equalizerBars = if (spec.expression == AvatarFaceExpression.LISTENING) {
            listOf(0.4f, 0.7f, 0.9f, 0.6f, 0.8f, 1f, 0.7f, 0.5f, 0.9f, 0.6f, 0.4f, 0.3f)
        } else {
            List(AvatarResolvedState.EQUALIZER_BAR_COUNT) { 0f }
        }
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DeskBotColors.SurfaceDark)
            .border(
                width = if (isActiveNow) 1.5.dp else 1.dp,
                color = if (isActiveNow) DeskBotColors.LimeTrack else DeskBotColors.BorderSubtle,
                shape = RoundedCornerShape(12.dp)
            )
            .padding(12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(120.dp)
                .height(68.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(8.dp))
        ) {
            PixelFaceCanvas(
                resolvedState = previewResolved,
                blinkProgress = 0f,
                palette = palette,
                retroPixelGridEffect = retroPixelGridEffect,
                customPack = customPack
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = spec.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isActiveNow) DeskBotColors.LimeTrack else Color.White,
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(categoryColor.copy(alpha = 0.16f))
                        .border(1.dp, categoryColor.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "${spec.category.label} · P${spec.priority}",
                        style = MaterialTheme.typography.labelSmall,
                        color = categoryColor
                    )
                }
            }

            Text(
                text = spec.triggerSummary,
                style = MaterialTheme.typography.bodySmall,
                color = DeskBotColors.TextSecondary,
                maxLines = 3
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = spec.exampleCondition,
                    style = MaterialTheme.typography.labelSmall,
                    color = DeskBotColors.TextPrimary.copy(alpha = 0.75f),
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = onTestClick,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isActiveNow) DeskBotColors.LimeTrack else DeskBotColors.SurfaceElevated,
                        contentColor = if (isActiveNow) Color.Black else DeskBotColors.LimeTrack
                    ),
                    modifier = Modifier.height(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = "Test (3s)",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}
