package com.deskbot.app.ui.hud

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.deskbot.app.ui.theme.DeskBotColors
import com.deskbot.app.vision.CoordinateMapper
import com.deskbot.app.vision.FaceDetectionData
import com.deskbot.app.vision.HandDetectionData
import com.deskbot.app.vision.HandFingerAnalyzer
import com.deskbot.app.vision.NormalizedPoint
import com.deskbot.app.vision.TrackingSource
import com.deskbot.app.vision.VisionResult
import kotlin.math.min

/**
 * Full-screen Compose Canvas HUD overlay drawing:
 * - Screen-center crosshair reticle
 * - Close-range inner face contours (eye outlines, irises, outer/inner lips, nose tip) when enabled
 * - Dual-hand 21-landmark bone skeletons + L/R badges OR Pose-assisted forearm-to-wrist reticles
 * - Lime-green (#B8FF00) outer motor-target bounding box, dashed error tether, and center dot on top
 */
@Composable
fun TrackingOverlay(
    visionResult: VisionResult,
    showFaceContours: Boolean = true,
    enableHandTracking: Boolean = true,
    modifier: Modifier = Modifier
) {
    val wristLabelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#B8FF00")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val viewW = size.width
        val viewH = size.height
        val center = Offset(viewW * 0.5f, viewH * 0.5f)
        wristLabelPaint.textSize = 11.dp.toPx()

        drawCenterReticle(center = center, viewW = viewW, viewH = viewH)

        val frameW = visionResult.frameWidth
        val frameH = visionResult.frameHeight
        if (frameW <= 0 || frameH <= 0) return@Canvas

        if (enableHandTracking) {
            for (hand in visionResult.hands) {
                when (hand.trackingSource) {
                    TrackingSource.HAND_SKELETON -> drawHandSkeleton(
                        hand = hand,
                        frameW = frameW,
                        frameH = frameH,
                        previewW = visionResult.previewWidth,
                        previewH = visionResult.previewHeight,
                        viewW = viewW,
                        viewH = viewH,
                        wristPaint = wristLabelPaint
                    )
                    TrackingSource.WRIST_FALLBACK -> drawWristFallback(
                        hand = hand,
                        frameW = frameW,
                        frameH = frameH,
                        previewW = visionResult.previewWidth,
                        previewH = visionResult.previewHeight,
                        viewW = viewW,
                        viewH = viewH,
                        wristPaint = wristLabelPaint
                    )
                }
            }
        }

        val isHold = visionResult.telemetry.isHoldActive
        val recognizedLabel = visionResult.telemetry.recognizedFace.displayLabel
        visionResult.faces.forEachIndexed { index, target ->
            drawHudTarget(
                target = target,
                recognizedLabel = recognizedLabel,
                faceLabelPaint = wristLabelPaint,
                isPrimary = index == 0,
                isHoldActive = isHold,
                showFaceContours = showFaceContours,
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

private fun DrawScope.drawHandSkeleton(
    hand: HandDetectionData,
    frameW: Int,
    frameH: Int,
    previewW: Int,
    previewH: Int,
    viewW: Float,
    viewH: Float,
    wristPaint: Paint
) {
    val pts = hand.landmarks
    if (pts.isEmpty()) return

    val mappedPoints = pts.map { lm ->
        val vp = CoordinateMapper.mapNormalizedPointToView(
            point = NormalizedPoint(lm.x, lm.y),
            frameWidth = frameW,
            frameHeight = frameH,
            viewWidth = viewW,
            viewHeight = viewH,
            fillCenter = true,
            previewWidth = previewW,
            previewHeight = previewH
        )
        Offset(vp.x, vp.y)
    }

    val boneColor = Color.White.copy(alpha = 0.85f)
    val boneStroke = 1.8.dp.toPx()
    for ((startIdx, endIdx) in hand.boneConnections) {
        if (startIdx < mappedPoints.size && endIdx < mappedPoints.size) {
            drawLine(
                color = boneColor,
                start = mappedPoints[startIdx],
                end = mappedPoints[endIdx],
                strokeWidth = boneStroke,
                cap = StrokeCap.Round
            )
        }
    }

    val tipSet = HandFingerAnalyzer.FINGERTIP_INDICES.toSet()
    mappedPoints.forEachIndexed { idx, offset ->
        if (idx !in tipSet) {
            drawCircle(
                color = Color.White,
                radius = 2.4.dp.toPx(),
                center = offset
            )
        }
    }

    val raisedStates = listOf(
        hand.fingers.thumb,
        hand.fingers.index,
        hand.fingers.middle,
        hand.fingers.ring,
        hand.fingers.pinky
    )
    HandFingerAnalyzer.FINGERTIP_INDICES.forEachIndexed { fingerIdx, lmIdx ->
        if (lmIdx < mappedPoints.size) {
            val pt = mappedPoints[lmIdx]
            val isRaised = raisedStates[fingerIdx]
            if (isRaised) {
                drawCircle(color = DeskBotColors.BlackVoid, radius = 5.5.dp.toPx(), center = pt)
                drawCircle(color = DeskBotColors.LimeTrack, radius = 4.2.dp.toPx(), center = pt)
            } else {
                drawCircle(color = DeskBotColors.BlackVoid, radius = 4.dp.toPx(), center = pt)
                drawCircle(
                    color = DeskBotColors.LimeTrack.copy(alpha = 0.65f),
                    radius = 3.5.dp.toPx(),
                    center = pt,
                    style = Stroke(width = 1.4.dp.toPx())
                )
            }
        }
    }

    val wrist = mappedPoints.firstOrNull() ?: return
    drawBadgeAt(
        anchor = Offset(wrist.x, wrist.y + 18.dp.toPx()),
        label = hand.handedness.shortLabel,
        badgeWidth = 22.dp.toPx(),
        badgeHeight = 20.dp.toPx(),
        paint = wristPaint
    )
}

private fun DrawScope.drawWristFallback(
    hand: HandDetectionData,
    frameW: Int,
    frameH: Int,
    previewW: Int,
    previewH: Int,
    viewW: Float,
    viewH: Float,
    wristPaint: Paint
) {
    val wristLm = hand.wristPoint ?: return
    val wristVp = CoordinateMapper.mapNormalizedPointToView(
        NormalizedPoint(wristLm.x, wristLm.y),
        frameW, frameH, viewW, viewH, true, previewW, previewH
    )
    val wristOffset = Offset(wristVp.x, wristVp.y)

    val palmOffset = hand.palmPointerPoint?.let { p ->
        val vp = CoordinateMapper.mapNormalizedPointToView(
            NormalizedPoint(p.x, p.y),
            frameW, frameH, viewW, viewH, true, previewW, previewH
        )
        Offset(vp.x, vp.y)
    } ?: wristOffset

    hand.elbowPoint?.let { elbowLm ->
        val elbowVp = CoordinateMapper.mapNormalizedPointToView(
            NormalizedPoint(elbowLm.x, elbowLm.y),
            frameW, frameH, viewW, viewH, true, previewW, previewH
        )
        val elbowOffset = Offset(elbowVp.x, elbowVp.y)
        drawLine(
            color = Color.White.copy(alpha = 0.72f),
            start = elbowOffset,
            end = wristOffset,
            strokeWidth = 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
        )
        drawCircle(color = Color.White.copy(alpha = 0.85f), radius = 3.2.dp.toPx(), center = elbowOffset)
    }

    drawLine(
        color = DeskBotColors.LimeTrack.copy(alpha = 0.85f),
        start = wristOffset,
        end = palmOffset,
        strokeWidth = 2.dp.toPx()
    )

    // Crisp wrist target reticle
    val reticleR = 14.dp.toPx()
    drawCircle(
        color = DeskBotColors.LimeTrack,
        radius = reticleR,
        center = palmOffset,
        style = Stroke(width = 1.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
    )
    drawCircle(color = DeskBotColors.BlackVoid, radius = 4.5.dp.toPx(), center = palmOffset)
    drawCircle(color = DeskBotColors.LimeTrack, radius = 3.2.dp.toPx(), center = palmOffset)

    val tagText = "${hand.handedness.shortLabel}-WRIST"
    drawBadgeAt(
        anchor = Offset(palmOffset.x, palmOffset.y + reticleR + 14.dp.toPx()),
        label = tagText,
        badgeWidth = 64.dp.toPx(),
        badgeHeight = 20.dp.toPx(),
        paint = wristPaint
    )
}

private fun DrawScope.drawBadgeAt(
    anchor: Offset,
    label: String,
    badgeWidth: Float,
    badgeHeight: Float,
    paint: Paint
) {
    val clampedX = anchor.x.coerceIn(badgeWidth * 0.5f + 6.dp.toPx(), size.width - badgeWidth * 0.5f - 6.dp.toPx())
    val clampedY = anchor.y.coerceIn(badgeHeight * 0.5f + 6.dp.toPx(), size.height - badgeHeight * 0.5f - 6.dp.toPx())
    val topLeft = Offset(clampedX - badgeWidth * 0.5f, clampedY - badgeHeight * 0.5f)
    drawRoundRect(
        color = DeskBotColors.HudScrim,
        topLeft = topLeft,
        size = Size(badgeWidth, badgeHeight),
        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
    )
    drawRoundRect(
        color = DeskBotColors.LimeTrack,
        topLeft = topLeft,
        size = Size(badgeWidth, badgeHeight),
        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
        style = Stroke(width = 1.2.dp.toPx())
    )
    val baseline = topLeft.y + badgeHeight * 0.5f - (paint.descent() + paint.ascent()) * 0.5f
    drawContext.canvas.nativeCanvas.drawText(
        label,
        topLeft.x + badgeWidth * 0.5f,
        baseline,
        paint
    )
}

private fun DrawScope.drawHudTarget(
    target: FaceDetectionData,
    recognizedLabel: String,
    faceLabelPaint: Paint,
    isPrimary: Boolean,
    isHoldActive: Boolean,
    showFaceContours: Boolean,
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

    if (isPrimary && showFaceContours && !target.isPoseFallback) {
        drawClosedContour(
            target.ovalOutline, DeskBotColors.LimeTrack.copy(alpha = 0.22f), 1.dp.toPx(),
            frameW, frameH, previewW, previewH, viewW, viewH
        )
        drawClosedContour(
            target.leftEyeOutline, Color.White.copy(alpha = 0.88f), 1.3.dp.toPx(),
            frameW, frameH, previewW, previewH, viewW, viewH
        )
        drawClosedContour(
            target.rightEyeOutline, Color.White.copy(alpha = 0.88f), 1.3.dp.toPx(),
            frameW, frameH, previewW, previewH, viewW, viewH
        )
        drawClosedContour(
            target.outerLipOutline, Color.White.copy(alpha = 0.80f), 1.2.dp.toPx(),
            frameW, frameH, previewW, previewH, viewW, viewH
        )
        drawClosedContour(
            target.innerLipOutline, DeskBotColors.LimeTrack.copy(alpha = 0.92f), 1.3.dp.toPx(),
            frameW, frameH, previewW, previewH, viewW, viewH
        )

        target.leftIrisCenter?.let { iris ->
            val mapped = CoordinateMapper.mapNormalizedPointToView(
                iris, frameW, frameH, viewW, viewH, true, previewW, previewH
            )
            drawCircle(color = DeskBotColors.LimeTrack, radius = 2.6.dp.toPx(), center = Offset(mapped.x, mapped.y))
        }
        target.rightIrisCenter?.let { iris ->
            val mapped = CoordinateMapper.mapNormalizedPointToView(
                iris, frameW, frameH, viewW, viewH, true, previewW, previewH
            )
            drawCircle(color = DeskBotColors.LimeTrack, radius = 2.6.dp.toPx(), center = Offset(mapped.x, mapped.y))
        }
        target.noseTip?.let { nose ->
            val mapped = CoordinateMapper.mapNormalizedPointToView(
                nose, frameW, frameH, viewW, viewH, true, previewW, previewH
            )
            drawCircle(color = Color.White.copy(alpha = 0.8f), radius = 2.dp.toPx(), center = Offset(mapped.x, mapped.y))
        }
    } else if (isPrimary && target.isPoseFallback) {
        for (pt in target.keyPoints) {
            val mapped = CoordinateMapper.mapNormalizedPointToView(
                pt, frameW, frameH, viewW, viewH, true, previewW, previewH
            )
            drawCircle(
                color = DeskBotColors.LimeTrack.copy(alpha = 0.85f),
                radius = 2.8.dp.toPx(),
                center = Offset(mapped.x, mapped.y)
            )
        }
    }

    drawRect(
        color = primaryColor.copy(alpha = if (isPrimary) 0.30f else 0.16f),
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width, rect.height),
        style = Stroke(width = boxStroke, pathEffect = dashEffect)
    )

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

    if (recognizedLabel.isNotBlank()) {
        val textW = faceLabelPaint.measureText(recognizedLabel)
        val badgeW = (textW + 18.dp.toPx()).coerceAtLeast(68.dp.toPx())
        val badgeH = 20.dp.toPx()
        drawBadgeAt(
            anchor = Offset(rect.left + badgeW * 0.5f, rect.top - badgeH * 0.65f),
            label = recognizedLabel,
            badgeWidth = badgeW,
            badgeHeight = badgeH,
            paint = faceLabelPaint
        )
    }

    val targetOffset = Offset(targetCenter.x, targetCenter.y)
    drawLine(
        color = DeskBotColors.LimeTrack.copy(alpha = 0.72f * baseAlpha),
        start = frameCenter,
        end = targetOffset,
        strokeWidth = 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
    )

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
    drawCircle(color = DeskBotColors.BlackVoid, radius = 5.5.dp.toPx(), center = targetOffset)
    drawCircle(color = primaryColor, radius = 4.dp.toPx(), center = targetOffset)
}

private fun DrawScope.drawClosedContour(
    points: List<NormalizedPoint>,
    color: Color,
    strokeWidth: Float,
    frameW: Int,
    frameH: Int,
    previewW: Int,
    previewH: Int,
    viewW: Float,
    viewH: Float
) {
    if (points.size < 2) return
    val path = Path()
    points.forEachIndexed { idx, pt ->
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
        if (idx == 0) path.moveTo(mapped.x, mapped.y) else path.lineTo(mapped.x, mapped.y)
    }
    path.close()
    drawPath(path = path, color = color, style = Stroke(width = strokeWidth))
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
