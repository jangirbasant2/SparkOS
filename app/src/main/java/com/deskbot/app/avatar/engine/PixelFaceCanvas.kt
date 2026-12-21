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
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_SHADED_LENS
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
 * Centered strictly at `(0, 0)` by default; gaze sliding only engages when `followFaceOnScreen` is ON.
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
        if (onFrameTick != null) {
            while (true) {
                withFrameMillis { frameMs ->
                    animTimeMs = frameMs
                    onFrameTick.invoke(frameMs)
                }
            }
        } else {
            while (true) {
                withFrameMillis { frameMs ->
                    animTimeMs = frameMs
                }
            }
        }
    }

    val primaryColor = Color(palette.primaryArgb)
    val secondaryColor = Color(palette.secondaryArgb)
    val accentColor = Color(palette.accentArgb)
    val blushColor = Color(palette.blushArgb)
    val sunglassesTint = Color(0xFF1A241A)
    val batteryAlertColor = Color(0xFFFF4D5A)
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

        val dimPrimary = if (resolvedState.expression == AvatarFaceExpression.LOW_BATTERY) {
            primaryColor.copy(alpha = 0.55f)
        } else {
            primaryColor
        }

        fun resolveCellColor(cell: Int): Color = when (cell) {
            CELL_PRIMARY, CELL_PUPIL -> dimPrimary
            CELL_HIGHLIGHT -> secondaryColor
            CELL_ACCENT -> if (resolvedState.expression == AvatarFaceExpression.GESTURE_HEART ||
                resolvedState.expression == AvatarFaceExpression.SHY_BLUSH
            ) {
                blushColor
            } else {
                accentColor
            }
            CELL_SHADED_LENS -> sunglassesTint
            else -> Color.Transparent
        }

        // Phase 5.1 Center Lock: keep bobY = 0 when followFaceOnScreen == false
        val bobY = if (!resolvedState.followFaceOnScreen) {
            0
        } else if (resolvedState.showStartleSpark) {
            -1
        } else {
            val wave = sin(animTimeMs * (2.0 * PI / 3400.0))
            if (wave > 0.55) 1 else if (wave < -0.55) -1 else 0
        }

        val useCustom = (customPack.enabled || overrideCustomPackPreview) &&
            (resolvedState.expression == AvatarFaceExpression.IDLE ||
                resolvedState.expression == AvatarFaceExpression.LISTENING) &&
            !resolvedState.isSpeaking

        val glitchAnimPhase = ((animTimeMs / 180L) % 2L).toInt()
        val drowsyAnimPhase = ((animTimeMs / 850L) % 4L).toInt()

        val (defaultLeftEye, defaultRightEye) = PixelSprites.eyesForExpression(
            expression = resolvedState.expression,
            animPhase = glitchAnimPhase
        )
        val leftEyeStamp = if (useCustom) customPack.leftEye else defaultLeftEye
        val rightEyeStamp = if (useCustom) customPack.rightEye else defaultRightEye
        val mouthStamp = if (useCustom) {
            customPack.mouth
        } else {
            PixelSprites.mouthForState(resolvedState.expression, resolvedState.mouthShape, drowsyAnimPhase)
        }

        val shiftX = if (resolvedState.followFaceOnScreen) resolvedState.eyeShiftGridX else 0
        val shiftY = if (resolvedState.followFaceOnScreen) resolvedState.eyeShiftGridY else 0
        val baseLeftEyeX = 10 + shiftX
        val baseRightEyeX = 38 + shiftX
        val baseEyeY = 5 + shiftY + bobY

        // Draw Cool sunglasses bridge across nose (`x = 26..37, y = 7..8`)
        if (resolvedState.expression == AvatarFaceExpression.COOL) {
            for (bx in 26..37) {
                drawGridPixel(bx, baseEyeY + 2, primaryColor, drawHalo = true)
                drawGridPixel(bx, baseEyeY + 3, primaryColor, drawHalo = true)
            }
        }

        // Render left & right 16x16 eye stamps with blinking compression & centered/tracked iris
        val disableBlink = resolvedState.expression == AvatarFaceExpression.SLEEPY ||
            resolvedState.expression == AvatarFaceExpression.COOL ||
            resolvedState.expression == AvatarFaceExpression.GLITCH_ERROR
        val blink = if (disableBlink) 0f else blinkProgress.coerceIn(0f, 1f)

        fun drawEye(stamp: PixelStamp16x16, anchorX: Int, anchorY: Int) {
            val hasDynamicPupil = stamp.cells.any { it == CELL_PUPIL }
            if (blink >= 0.82f) {
                for (x in 1 until 15) {
                    drawGridPixel(anchorX + x, anchorY + 8, dimPrimary, drawHalo = true)
                    drawGridPixel(anchorX + x, anchorY + 9, dimPrimary, drawHalo = true)
                }
                return
            }

            val innerDx = if (resolvedState.followFaceOnScreen) {
                (resolvedState.pupilShiftGridX - resolvedState.eyeShiftGridX).coerceIn(-2, 2)
            } else {
                0
            }
            val innerDy = if (resolvedState.followFaceOnScreen) {
                (resolvedState.pupilShiftGridY - resolvedState.eyeShiftGridY).coerceIn(-2, 2)
            } else {
                0
            }
            val pupilCx = 7 + innerDx
            val pupilCy = 7 + innerDy

            for (sy in 0 until PixelStamp16x16.GRID_DIM) {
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
                            inDarkPupil -> Unit
                            else -> drawGridPixel(gx, gy, resolveCellColor(cell), drawHalo = cell != CELL_SHADED_LENS)
                        }
                    } else {
                        drawGridPixel(gx, gy, resolveCellColor(cell), drawHalo = cell != CELL_SHADED_LENS)
                    }
                }
            }
        }

        drawEye(leftEyeStamp, baseLeftEyeX, baseEyeY)
        drawEye(rightEyeStamp, baseRightEyeX, baseEyeY)

        // Centered 16x16 mouth stamp
        val mouthAnchorX = 24 + (shiftX / 2)
        val mouthAnchorY = 20 + (shiftY / 2) + bobY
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

        // Cheek blush ovals on HAPPY / GESTURE_HEART / SHY_BLUSH
        if (resolvedState.showHeartBlush) {
            val blushY = 19 + bobY
            val alpha = if (resolvedState.expression == AvatarFaceExpression.SHY_BLUSH) 0.92f else 0.72f
            for (dx in 0..4) {
                drawGridPixel(6 + dx, blushY, blushColor.copy(alpha = alpha))
                drawGridPixel(6 + dx, blushY + 1, blushColor.copy(alpha = alpha))
                drawGridPixel(53 + dx, blushY, blushColor.copy(alpha = alpha))
                drawGridPixel(53 + dx, blushY + 1, blushColor.copy(alpha = alpha))
            }
        }

        // Sparkle stars on HAPPY / THUMBS_UP / STARSTRUCK
        if (resolvedState.showSparkleOverlay) {
            val phaseOn = ((animTimeMs / 280L) % 2L) == 0L
            val sx = if (phaseOn) 57 else 5
            val sy = if (phaseOn) 4 else 6
            drawSparkleCross(sx, sy, primaryColor, secondaryColor, ::drawGridPixel)
        }

        // `!` pixel spark on startle jump
        if (resolvedState.showStartleSpark) {
            drawGridPixel(57, 2, secondaryColor, drawHalo = true)
            drawGridPixel(57, 3, secondaryColor, drawHalo = true)
            drawGridPixel(57, 4, primaryColor, drawHalo = true)
            drawGridPixel(57, 6, primaryColor, drawHalo = true)
        }

        // `?` pixel spark on CURIOUS
        if (resolvedState.showQuestionSpark) {
            drawQuestionMarkGlyph(56, 2, primaryColor, secondaryColor, ::drawGridPixel)
        }

        // Blinking Low-Battery pixel icon in upper-right when <= 20% unplugged
        if (resolvedState.showLowBatteryIcon) {
            val blinkOn = ((animTimeMs / 450L) % 2L) == 0L
            drawBatteryLowGlyph(55, 2, if (blinkOn) batteryAlertColor else batteryAlertColor.copy(alpha = 0.35f), ::drawGridPixel)
        }

        // Bright Charging lightning bolt icon in upper-right
        if (resolvedState.showChargingBolt) {
            drawChargingBoltGlyph(56, 2, primaryColor, secondaryColor, ::drawGridPixel)
        }

        // Subtle glitch scan-bars when GLITCH_ERROR
        if (resolvedState.showGlitchEffect) {
            val yBar = if (glitchAnimPhase == 0) 3 else 17
            for (gx in 12..50 step 3) {
                drawGridPixel(gx, yBar, accentColor.copy(alpha = 0.85f), false)
            }
        }

        // Floating `Zzz` particles when asleep (away >= 20s)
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

private fun drawSparkleCross(
    sx: Int,
    sy: Int,
    primaryColor: Color,
    secondaryColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    drawPixel(sx, sy - 1, secondaryColor, true)
    drawPixel(sx, sy + 1, secondaryColor, true)
    drawPixel(sx - 1, sy, secondaryColor, true)
    drawPixel(sx + 1, sy, secondaryColor, true)
    drawPixel(sx, sy, primaryColor, true)
}

private fun drawQuestionMarkGlyph(
    x: Int,
    y: Int,
    primaryColor: Color,
    secondaryColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    drawPixel(x + 1, y, secondaryColor, true)
    drawPixel(x + 2, y, secondaryColor, true)
    drawPixel(x + 3, y + 1, secondaryColor, true)
    drawPixel(x + 2, y + 2, primaryColor, true)
    drawPixel(x + 2, y + 4, primaryColor, true)
}

private fun drawBatteryLowGlyph(
    x: Int,
    y: Int,
    alertColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    // 7x4 pixel low-battery outline + 1 red charge bar
    for (bx in 0..5) {
        drawPixel(x + bx, y, alertColor, true)
        drawPixel(x + bx, y + 3, alertColor, true)
    }
    drawPixel(x, y + 1, alertColor, true)
    drawPixel(x, y + 2, alertColor, true)
    drawPixel(x + 5, y + 1, alertColor, true)
    drawPixel(x + 5, y + 2, alertColor, true)
    drawPixel(x + 6, y + 1, alertColor, true)
    drawPixel(x + 6, y + 2, alertColor, true)
    drawPixel(x + 1, y + 1, alertColor, true)
    drawPixel(x + 1, y + 2, alertColor, true)
}

private fun drawChargingBoltGlyph(
    x: Int,
    y: Int,
    primaryColor: Color,
    secondaryColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    drawPixel(x + 2, y, secondaryColor, true)
    drawPixel(x + 1, y + 1, secondaryColor, true)
    drawPixel(x + 1, y + 2, primaryColor, true)
    drawPixel(x + 2, y + 2, secondaryColor, true)
    drawPixel(x + 3, y + 2, primaryColor, true)
    drawPixel(x + 2, y + 3, primaryColor, true)
    drawPixel(x + 1, y + 4, secondaryColor, true)
}

private fun drawMiniZGlyph(
    x: Int,
    y: Int,
    color: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    drawPixel(x, y, color, false)
    drawPixel(x + 1, y, color, false)
    drawPixel(x + 2, y, color, false)
    drawPixel(x + 1, y + 1, color, false)
    drawPixel(x, y + 2, color, false)
    drawPixel(x + 1, y + 2, color, false)
    drawPixel(x + 2, y + 2, color, false)
}
