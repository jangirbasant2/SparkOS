package com.deskbot.app.ui.hud

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.TrackingTelemetry
import java.util.Locale

/**
 * Clean dark standby screen rendered when Camera Preview Visibility is hidden.
 *
 * Preps the visual stage for Phase 5's animated pixel-art companion face while
 * keeping live MediaPipe tracking active and displaying live tracking status & coordinates.
 */
@Composable
fun StandbyTrackingScreen(
    telemetry: TrackingTelemetry,
    showMotorTelemetry: Boolean,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "standbyPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeskBotColors.BlackVoid),
        contentAlignment = Alignment.Center
    ) {
        // Minimalist live gaze/target reticle so tracking responsiveness stays visible without video
        Canvas(modifier = Modifier.size(220.dp)) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val outerRadius = size.minDimension * 0.44f

            drawCircle(
                color = DeskBotColors.BorderSubtle,
                radius = outerRadius,
                center = center,
                style = Stroke(width = 1.4.dp.toPx())
            )
            drawCircle(
                color = DeskBotColors.BorderSubtle.copy(alpha = 0.6f),
                radius = outerRadius * 0.5f,
                center = center,
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                )
            )
            drawLine(
                color = DeskBotColors.BorderSubtle,
                start = Offset(center.x - outerRadius, center.y),
                end = Offset(center.x + outerRadius, center.y),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = DeskBotColors.BorderSubtle,
                start = Offset(center.x, center.y - outerRadius),
                end = Offset(center.x, center.y + outerRadius),
                strokeWidth = 1.dp.toPx()
            )

            if (telemetry.hasActiveTarget) {
                val target = Offset(
                    x = center.x + telemetry.offsetX.coerceIn(-1f, 1f) * (outerRadius * 0.85f),
                    y = center.y + telemetry.offsetY.coerceIn(-1f, 1f) * (outerRadius * 0.85f)
                )
                drawLine(
                    color = DeskBotColors.LimeTrack.copy(alpha = 0.55f),
                    start = center,
                    end = target,
                    strokeWidth = 1.5.dp.toPx()
                )
                val dotRadius = (7.dp.toPx() + telemetry.faceScale * 18.dp.toPx()).coerceIn(7.dp.toPx(), 16.dp.toPx())
                drawCircle(
                    color = DeskBotColors.LimeTrack.copy(alpha = 0.22f),
                    radius = dotRadius * 1.6f,
                    center = target
                )
                drawCircle(
                    color = DeskBotColors.LimeTrack,
                    radius = dotRadius,
                    center = target
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 26.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(DeskBotColors.SurfaceDark)
                    .border(1.dp, DeskBotColors.BorderSubtle, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (telemetry.hasActiveTarget) {
                                DeskBotColors.LimeTrack
                            } else {
                                DeskBotColors.LimeTrack.copy(alpha = pulseAlpha)
                            }
                        )
                )
                Text(
                    text = if (telemetry.hasActiveTarget) {
                        "TRACKING ACTIVE · ${telemetry.trackingMode.hudLabel}"
                    } else {
                        "TRACKING ACTIVE · ${telemetry.trackingMode.hudLabel}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = DeskBotColors.TextPrimary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val coordsLine = if (showMotorTelemetry) {
                String.format(
                    Locale.US,
                    "X %+.2f   Y %+.2f   SCALE %.3f   %.1f FPS",
                    telemetry.offsetX,
                    telemetry.offsetY,
                    telemetry.faceScale,
                    telemetry.fps
                )
            } else {
                String.format(
                    Locale.US,
                    "X %+.2f   Y %+.2f",
                    telemetry.offsetX,
                    telemetry.offsetY
                )
            }

            Text(
                text = coordsLine,
                style = MaterialTheme.typography.labelMedium,
                color = DeskBotColors.LimeTrack
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "PREVIEW HIDDEN · PHASE 5 AVATAR STAGE READY",
                style = MaterialTheme.typography.labelSmall,
                color = DeskBotColors.TextSecondary
            )
        }
    }
}
