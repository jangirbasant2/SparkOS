package com.deskbot.app.avatar.draw

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Transparent, non-touch-consuming 60 FPS natural sketching canvas rendered cleanly over
 * `AVATAR` and `SPARK_ROOM` modes using smooth quadratic Bézier interpolation + glowing pen tip.
 */
@Composable
fun SparkDrawingLayer(
    drawingState: SparkDrawingState,
    onFrameTick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(drawingState.strokes.size, drawingState.erasingAllProgress >= 0f, drawingState.isDrawingActive) {
        if (drawingState.strokes.isNotEmpty() && (drawingState.isDrawingActive || drawingState.erasingAllProgress >= 0f)) {
            while (true) {
                withFrameMillis { frameMs ->
                    onFrameTick(frameMs)
                }
            }
        }
    }

    if (drawingState.strokes.isEmpty()) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val eraseAlpha = if (drawingState.erasingAllProgress >= 0f) {
            (1f - drawingState.erasingAllProgress).coerceIn(0f, 1f)
        } else {
            1f
        }
        if (eraseAlpha <= 0.01f) return@Canvas

        val maxStrokeIdx = drawingState.activeStrokeIndex.coerceAtMost(drawingState.strokes.lastIndex)
        for (i in 0..maxStrokeIdx) {
            val stroke = drawingState.strokes[i]
            val frac = if (i < maxStrokeIdx) 1f else drawingState.activeStrokeProgress.coerceIn(0f, 1f)
            if (frac <= 0.01f || stroke.points.size < 2) continue

            val path = buildSmoothSketchPath(
                points = stroke.points,
                widthPx = w,
                heightPx = h,
                fraction = frac,
                closed = stroke.closed && frac >= 0.99f
            )
            val baseColor = Color(stroke.colorArgb)
            val widthPx = stroke.strokeWidthDp.dp.toPx()

            // Soft outer neon pen glow
            drawPath(
                path = path,
                color = baseColor.copy(alpha = 0.24f * eraseAlpha),
                style = Stroke(width = widthPx * 2.25f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Crisp smooth hand-drawn core line
            drawPath(
                path = path,
                color = baseColor.copy(alpha = 0.95f * eraseAlpha),
                style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // Animated glowing pen-tip starburst while actively sketching
        drawingState.penTipNormalized?.let { tip ->
            val tx = tip.x * w
            val ty = tip.y * h
            val tipColor = drawingState.strokes.getOrNull(drawingState.activeStrokeIndex)?.let { Color(it.colorArgb) }
                ?: Color(0xFFB8FF00)
            drawCircle(color = tipColor.copy(alpha = 0.35f), radius = 11.dp.toPx(), center = Offset(tx, ty))
            drawCircle(color = Color.White, radius = 4.dp.toPx(), center = Offset(tx, ty))
        }
    }
}

private fun buildSmoothSketchPath(
    points: List<NormalizedDrawPoint>,
    widthPx: Float,
    heightPx: Float,
    fraction: Float,
    closed: Boolean
): Path {
    val path = Path()
    val effective = if (closed && points.size >= 3) points + points.first() else points
    val totalSegs = (effective.size - 1).coerceAtLeast(1)
    val scaledLimit = fraction.coerceIn(0f, 1f) * totalSegs
    val fullSegs = scaledLimit.toInt().coerceIn(0, totalSegs)
    val tailFrac = scaledLimit - fullSegs

    fun toOffset(p: NormalizedDrawPoint) = Offset(p.x * widthPx, p.y * heightPx)

    val coords = ArrayList<Offset>(fullSegs + 2)
    coords.add(toOffset(effective[0]))
    for (i in 1..fullSegs) {
        coords.add(toOffset(effective[i]))
    }
    if (fullSegs < totalSegs && tailFrac > 0.01f) {
        val a = toOffset(effective[fullSegs])
        val b = toOffset(effective[fullSegs + 1])
        coords.add(Offset(a.x + (b.x - a.x) * tailFrac, a.y + (b.y - a.y) * tailFrac))
    }

    if (coords.isEmpty()) return path
    path.moveTo(coords[0].x, coords[0].y)
    if (coords.size == 2) {
        path.lineTo(coords[1].x, coords[1].y)
        return path
    }
    for (i in 1 until coords.size - 1) {
        val curr = coords[i]
        val next = coords[i + 1]
        val mid = Offset((curr.x + next.x) * 0.5f, (curr.y + next.y) * 0.5f)
        path.quadraticTo(curr.x, curr.y, mid.x, mid.y)
    }
    val last = coords.last()
    path.lineTo(last.x, last.y)
    return path
}
