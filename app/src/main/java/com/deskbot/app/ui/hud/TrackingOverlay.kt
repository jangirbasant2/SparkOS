package com.deskbot.app.ui.hud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.CoordinateMapper
import com.deskbot.app.vision.FaceDetectionData
import com.deskbot.app.vision.VisionResult
import kotlin.math.min

/**
 * Full-screen Compose Canvas HUD overlay drawing the lime-green (#B8FF00) robotics
 * bounding box, center crosshair reticle, error tether vector, and subtle landmarks
 * for both close-range `MODE: FACE` and full-room `MODE: FULL-ROOM` tracking.
 */
@Composable
fun TrackingOverlay(
    visionResult: VisionResult,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val viewW = size.width
        val viewH = size.height
        val center = Offset(viewW * 0.5f, viewH * 0.5f)

        drawCenterReticle(center = center, viewW = viewW, viewH = viewH)

        val frameW = visionResult.frameWidth
        val frameH = visionResult.frameHeight
        if (frameW <= 0 || frameH <= 0) return@Canvas

        val isHold = visionResult.telemetry.isHoldActive
        visionResult.faces.forEachIndexed { index, target ->
            drawHudTarget(
                target = target,
                isPrimary = index == 0,
                isHoldActive = isHold,
                frameW = frameW,
                frameH = frameH,
                previewW = visionResult.previewWidth,
                previewH = visionResult.previewHeight,
                viewW = viewW,
                viewH = viewH,
                frameCenter = center
            )
        }
    }
}

private fun DrawScope.drawCenterReticle(
    center: Offset,
    viewW: Float,
    viewH: Float
) {
    val reticleRadius = min(viewW, viewH) * 0.032f
    val tick = reticleRadius * 0.85f
    val reticleColor = Color.White.copy(alpha = 0.28f)

    drawCircle(
        color = reticleColor,
        radius = reticleRadius,
        center = center,
        style = Stroke(width = 1.2.dp.toPx())
    )
    drawLine(
        color = reticleColor,
        start = Offset(center.x - reticleRadius - tick, center.y),
        end = Offset(center.x - reticleRadius * 0.4f, center.y),
        strokeWidth = 1.2.dp.toPx()
    )
    drawLine(
        color = reticleColor,
        start = Offset(center.x + reticleRadius * 0.4f, center.y),
        end = Offset(center.x + reticleRadius + tick, center.y),
        strokeWidth = 1.2.dp.toPx()
    )
    drawLine(
        color = reticleColor,
        start = Offset(center.x, center.y - reticleRadius - tick),
        end = Offset(center.x, center.y - reticleRadius * 0.4f),
        strokeWidth = 1.2.dp.toPx()
    )
    drawLine(
        color = reticleColor,
        start = Offset(center.x, center.y + reticleRadius * 0.4f),
        end = Offset(center.x, center.y + reticleRadius + tick),
        strokeWidth = 1.2.dp.toPx()
    )
}

private fun DrawScope.drawHudTarget(
    target: FaceDetectionData,
    isPrimary: Boolean,
    isHoldActive: Boolean,
    frameW: Int,
    frameH: Int,
    previewW: Int,
    previewH: Int,
    viewW: Float,
    viewH: Float,
    frameCenter: Offset
) {
    val rect = CoordinateMapper.mapNormalizedRectToView(
        rect = target.boundingBox,
        frameWidth = frameW,
        frameHeight = frameH,
        viewWidth = viewW,
        viewHeight = viewH,
        fillCenter = true,
        previewWidth = previewW,
        previewHeight = previewH
    )
    val targetCenter = CoordinateMapper.mapNormalizedPointToView(
        point = target.center,
        frameWidth = frameW,
        frameHeight = frameH,
        viewWidth = viewW,
        viewHeight = viewH,
        fillCenter = true,
        previewWidth = previewW,
        previewHeight = previewH
    )

    val baseAlpha = when {
        !isPrimary -> 0.45f
        isHoldActive -> 0.72f
        else -> 1f
    }
    val primaryColor = DeskBotColors.LimeTrack.copy(alpha = baseAlpha)
    val boxStroke = if (isPrimary) 1.5.dp.toPx() else 1.dp.toPx()
    val bracketStroke = if (isPrimary) 3.2.dp.toPx() else 2.dp.toPx()
    val dashEffect = if (isHoldActive || target.isPoseFallback) {
        PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
    } else {
        null
    }

    // Subtle bounding box frame
    drawRect(
        color = primaryColor.copy(alpha = if (isPrimary) 0.30f else 0.16f),
        topLeft = Offset(rect.left, rect.top),
        size = androidx.compose.ui.geometry.Size(rect.width, rect.height),
        style = Stroke(width = boxStroke, pathEffect = dashEffect)
    )

    // Robotics corner brackets
    val cornerLen = min(rect.width, rect.height).coerceAtLeast(24f) * 0.24f
    drawCornerBrackets(
        left = rect.left,
        top = rect.top,
        right = rect.right,
        bottom = rect.bottom,
        cornerLen = cornerLen,
        color = primaryColor,
        strokeWidth = bracketStroke
    )

    if (!isPrimary) return

    // Face oval telemetry mesh in close-range FACE mode
    if (!target.isPoseFallback && target.ovalOutline.size > 2) {
        val ovalPath = Path()
        target.ovalOutline.forEachIndexed { idx, pt ->
            val mapped = CoordinateMapper.mapNormalizedPointToView(
                point = pt,
                frameWidth = frameW,
                frameHeight = frameH,
                viewWidth = viewW,
                viewHeight = viewH,
                fillCenter = true,
                previewWidth = previewW,
                previewHeight = previewH
            )
            if (idx == 0) ovalPath.moveTo(mapped.x, mapped.y) else ovalPath.lineTo(mapped.x, mapped.y)
        }
        ovalPath.close()
        drawPath(
            path = ovalPath,
            color = DeskBotColors.LimeTrack.copy(alpha = 0.24f),
            style = Stroke(width = 1.dp.toPx())
        )
    }

    // Key landmark pips (eyes/nose in FACE mode, head/shoulders in FULL-ROOM mode)
    for (pt in target.keyPoints) {
        val mapped = CoordinateMapper.mapNormalizedPointToView(
            point = pt,
            frameWidth = frameW,
            frameHeight = frameH,
            viewWidth = viewW,
            viewHeight = viewH,
            fillCenter = true,
            previewWidth = previewW,
            previewHeight = previewH
        )
        drawCircle(
            color = if (target.isPoseFallback) DeskBotColors.LimeTrack.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.85f),
            radius = 2.8.dp.toPx(),
            center = Offset(mapped.x, mapped.y)
        )
    }

    val targetOffset = Offset(targetCenter.x, targetCenter.y)

    // Pan/tilt offset tether line connecting frame center to tracked target center
    drawLine(
        color = DeskBotColors.LimeTrack.copy(alpha = 0.72f * baseAlpha),
        start = frameCenter,
        end = targetOffset,
        strokeWidth = 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
    )

    // Target center dot + crisp crosshair
    val crossArm = 10.dp.toPx()
    drawLine(
        color = primaryColor,
        start = Offset(targetOffset.x - crossArm, targetOffset.y),
        end = Offset(targetOffset.x + crossArm, targetOffset.y),
        strokeWidth = 1.8.dp.toPx()
    )
    drawLine(
        color = primaryColor,
        start = Offset(targetOffset.x, targetOffset.y - crossArm),
        end = Offset(targetOffset.x, targetOffset.y + crossArm),
        strokeWidth = 1.8.dp.toPx()
    )
    drawCircle(
        color = DeskBotColors.BlackVoid,
        radius = 5.5.dp.toPx(),
        center = targetOffset
    )
    drawCircle(
        color = primaryColor,
        radius = 4.dp.toPx(),
        center = targetOffset
    )
}

private fun DrawScope.drawCornerBrackets(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerLen: Float,
    color: Color,
    strokeWidth: Float
) {
    val cap = StrokeCap.Square
    drawLine(color, Offset(left, top), Offset(left + cornerLen, top), strokeWidth, cap)
    drawLine(color, Offset(left, top), Offset(left, top + cornerLen), strokeWidth, cap)

    drawLine(color, Offset(right - cornerLen, top), Offset(right, top), strokeWidth, cap)
    drawLine(color, Offset(right, top), Offset(right, top + cornerLen), strokeWidth, cap)

    drawLine(color, Offset(left, bottom - cornerLen), Offset(left, bottom), strokeWidth, cap)
    drawLine(color, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeWidth, cap)

    drawLine(color, Offset(right - cornerLen, bottom), Offset(right, bottom), strokeWidth, cap)
    drawLine(color, Offset(right, bottom - cornerLen), Offset(right, bottom), strokeWidth, cap)
}
