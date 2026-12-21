package com.deskbot.app.avatar.engine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_ACCENT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_EMPTY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_HIGHLIGHT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PRIMARY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PUPIL
import com.deskbot.app.core.config.AvatarPalette
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

const val AVATAR_GRID_WIDTH = 64
const val AVATAR_GRID_HEIGHT = 36

/**
 * 60 FPS integer-scaled Jetpack Compose pixel-art companion face on pure OLED black `#000000`.
 */
@Composable
fun PixelFaceCanvas(
    resolvedState: AvatarResolvedState,
    blinkProgress: Float,
    palette: AvatarPalette,
    retroPixelGridEffect: Boolean,
    customPack: CustomPixelPack,
    overrideCustomPackPreview: Boolean = false,
    onFrameTick: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var animTimeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(onFrameTick) {
        while (true) {
            withFrameMillis { frameMs ->
                animTimeMs = frameMs
                onFrameTick?.invoke(frameMs)
            }
        }
    }

    val primaryColor = Color(palette.primaryArgb)
    val secondaryColor = Color(palette.secondaryArgb)
    val accentColor = Color(palette.accentArgb)
    val blushColor = Color(palette.blushArgb)
    val glowColor = primaryColor.copy(alpha = 0.22f)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val cellPx = max(
            1,
            min(
                floor(size.width / AVATAR_GRID_WIDTH.toFloat()).toInt(),
                floor(size.height / AVATAR_GRID_HEIGHT.toFloat()).toInt()
            )
        ).toFloat()

        val gridPixelW = cellPx * AVATAR_GRID_WIDTH
        val gridPixelH = cellPx * AVATAR_GRID_HEIGHT
        val originX = floor((size.width - gridPixelW) * 0.5f)
        val originY = floor((size.height - gridPixelH) * 0.5f)
        val pixelGap = if (retroPixelGridEffect && cellPx >= 6f) 1f else 0f
        val blockDim = (cellPx - pixelGap).coerceAtLeast(1f)

        fun drawGridPixel(gx: Int, gy: Int, color: Color, drawHalo: Boolean = false) {
            if (gx !in 0 until AVATAR_GRID_WIDTH || gy !in 0 until AVATAR_GRID_HEIGHT) return
            val px = originX + gx * cellPx
            val py = originY + gy * cellPx
            if (drawHalo && retroPixelGridEffect && cellPx >= 5f) {
                drawRect(
                    color = glowColor,
                    topLeft = Offset(px - 1f, py - 1f),
                    size = Size(blockDim + 2f, blockDim + 2f)
                )
            }
            drawRect(
                color = color,
                topLeft = Offset(px, py),
                size = Size(blockDim, blockDim)
            )
        }

        fun resolveCellColor(cell: Int): Color = when (cell) {
            CELL_PRIMARY, CELL_PUPIL -> primaryColor
            CELL_HIGHLIGHT -> secondaryColor
            CELL_ACCENT -> if (resolvedState.expression == AvatarFaceExpression.GESTURE_HEART) blushColor else accentColor
            else -> Color.Transparent
        }

        // Subtle 1-pixel autonomous vertical breathing bob
        val bobY = if (resolvedState.showStartleSpark) {
            -1
        } else {
            val wave = sin(animTimeMs * (2.0 * PI / 3400.0))
            if (wave > 0.55) 1 else if (wave < -0.55) -1 else 0
        }

        val useCustom = (customPack.enabled || overrideCustomPackPreview) &&
            (resolvedState.expression == AvatarFaceExpression.IDLE ||
                resolvedState.expression == AvatarFaceExpression.LISTENING) &&
            !resolvedState.isSpeaking

        val (defaultLeftEye, defaultRightEye) = PixelSprites.eyesForExpression(resolvedState.expression)
        val leftEyeStamp = if (useCustom) customPack.leftEye else defaultLeftEye
        val rightEyeStamp = if (useCustom) customPack.rightEye else defaultRightEye
        val mouthStamp = if (useCustom) {
            customPack.mouth
        } else {
            PixelSprites.mouthForState(resolvedState.expression, resolvedState.mouthShape)
        }

        val baseLeftEyeX = 10 + resolvedState.eyeShiftGridX
        val baseRightEyeX = 38 + resolvedState.eyeShiftGridX
        val baseEyeY = 5 + resolvedState.eyeShiftGridY + bobY

        // Render left & right 16x16 eye stamps with blinking eyelid compression + dynamic iris pupil
        val blink = blinkProgress.coerceIn(0f, 1f)
        fun drawEye(stamp: PixelStamp16x16, anchorX: Int, anchorY: Int) {
            val hasDynamicPupil = stamp.cells.any { it == CELL_PUPIL }
            if (blink >= 0.82f) {
                for (x in 1 until 15) {
                    drawGridPixel(anchorX + x, anchorY + 8, primaryColor, drawHalo = true)
                    drawGridPixel(anchorX + x, anchorY + 9, primaryColor, drawHalo = true)
                }
                return
            }

            // Compute dark pupil core & catchlight center inside pupil-enabled eyes
            val innerDx = (resolvedState.pupilShiftGridX - resolvedState.eyeShiftGridX).coerceIn(-2, 2)
            val innerDy = (resolvedState.pupilShiftGridY - resolvedState.eyeShiftGridY).coerceIn(-2, 2)
            val pupilCx = 7 + innerDx
            val pupilCy = 7 + innerDy

            for (sy in 0 until PixelStamp16x16.GRID_DIM) {
                // Compress vertical rows cleanly toward eye mid-row during natural blinks
                val mappedY = if (blink > 0.05f) {
                    val mid = 7.5f
                    (mid + (sy - mid) * (1f - blink)).roundToInt()
                } else {
                    sy
                }
                for (sx in 0 until PixelStamp16x16.GRID_DIM) {
                    val cell = stamp[sx, sy]
                    if (cell == CELL_EMPTY) continue
                    val gx = anchorX + sx
                    val gy = anchorY + mappedY

                    if (hasDynamicPupil && blink < 0.35f) {
                        val inWhiteGlint = sx in (pupilCx - 1)..pupilCx && sy in (pupilCy - 2)..(pupilCy - 1)
                        val inDarkPupil = sx in (pupilCx - 1)..(pupilCx + 1) && sy in (pupilCy - 1)..(pupilCy + 1)
                        when {
                            inWhiteGlint -> drawGridPixel(gx, gy, secondaryColor, drawHalo = true)
                            inDarkPupil -> Unit // Crisp OLED black iris cutout inside glowing eye
                            else -> drawGridPixel(gx, gy, resolveCellColor(cell), drawHalo = true)
                        }
                    } else {
                        drawGridPixel(gx, gy, resolveCellColor(cell), drawHalo = true)
                    }
                }
            }
        }

        drawEye(leftEyeStamp, baseLeftEyeX, baseEyeY)
        drawEye(rightEyeStamp, baseRightEyeX, baseEyeY)

        // Render centered 16x16 mouth stamp synced to voice RMS or expression
        val mouthAnchorX = 24 + (resolvedState.eyeShiftGridX / 2)
        val mouthAnchorY = 20 + (resolvedState.eyeShiftGridY / 2) + bobY
        for (sy in 0 until PixelStamp16x16.GRID_DIM) {
            for (sx in 0 until PixelStamp16x16.GRID_DIM) {
                val cell = mouthStamp[sx, sy]
                if (cell == CELL_EMPTY) continue
                drawGridPixel(
                    gx = mouthAnchorX + sx,
                    gy = mouthAnchorY + sy,
                    color = resolveCellColor(cell),
                    drawHalo = true
                )
            }
        }

        // Warm cheek blush ovals on HAPPY / HEART
        if (resolvedState.showHeartBlush) {
            val blushY = 19 + bobY
            for (dx in 0..3) {
                drawGridPixel(7 + dx, blushY, blushColor.copy(alpha = 0.72f))
                drawGridPixel(7 + dx, blushY + 1, blushColor.copy(alpha = 0.72f))
                drawGridPixel(53 + dx, blushY, blushColor.copy(alpha = 0.72f))
                drawGridPixel(53 + dx, blushY + 1, blushColor.copy(alpha = 0.72f))
            }
        }

        // Sparkle stars on HAPPY / THUMBS_UP / OK gestures
        if (resolvedState.showSparkleOverlay) {
            val phaseOn = ((animTimeMs / 280L) % 2L) == 0L
            val sx = if (phaseOn) 57 else 5
            val sy = if (phaseOn) 4 else 6
            drawGridPixel(sx, sy - 1, secondaryColor, drawHalo = true)
            drawGridPixel(sx, sy + 1, secondaryColor, drawHalo = true)
            drawGridPixel(sx - 1, sy, secondaryColor, drawHalo = true)
            drawGridPixel(sx + 1, sy, secondaryColor, drawHalo = true)
            drawGridPixel(sx, sy, primaryColor, drawHalo = true)
        }

        // Tiny `!` pixel alert spark on sudden startled appearance
        if (resolvedState.showStartleSpark) {
            drawGridPixel(57, 2, secondaryColor, drawHalo = true)
            drawGridPixel(57, 3, secondaryColor, drawHalo = true)
            drawGridPixel(57, 4, primaryColor, drawHalo = true)
            drawGridPixel(57, 6, primaryColor, drawHalo = true)
        }

        // Floating `Zzz` particles when asleep (away >= 20s or SLEEPY)
        if (resolvedState.showZzzParticles) {
            val floatStep = ((animTimeMs / 450L) % 4L).toInt()
            drawMiniZGlyph(53 + (floatStep / 2), 6 - floatStep, primaryColor, ::drawGridPixel)
            drawMiniZGlyph(57, 3 - (floatStep % 2), accentColor, ::drawGridPixel)
        }

        // Bottom minimalist pixel equalizer bar along row 34..35 synced to mic amplitude
        if (resolvedState.isListening) {
            val bars = resolvedState.equalizerBars
            val startCol = 20
            bars.forEachIndexed { idx, amp ->
                val gx = startCol + idx * 2
                drawGridPixel(gx, 35, primaryColor.copy(alpha = 0.85f), drawHalo = true)
                if (amp > 0.35f) {
                    drawGridPixel(gx, 34, secondaryColor.copy(alpha = 0.9f), drawHalo = true)
                }
            }
        }
    }
}

private fun drawMiniZGlyph(
    x: Int,
    y: Int,
    color: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    // 3x3 pixel Z glyph
    drawPixel(x, y, color, false)
    drawPixel(x + 1, y, color, false)
    drawPixel(x + 2, y, color, false)
    drawPixel(x + 1, y + 1, color, false)
    drawPixel(x, y + 2, color, false)
    drawPixel(x + 1, y + 2, color, false)
    drawPixel(x + 2, y + 2, color, false)
}
