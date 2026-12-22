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
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.vision.gestures.FingerGunTarget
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
    accentTheme: ResolvedAccentTheme = AccentColorUtils.fromPalette(palette),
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

    val primaryColor = Color(accentTheme.primaryArgb)
    val secondaryColor = Color(accentTheme.secondaryArgb)
    val accentColor = Color(accentTheme.accentArgb)
    val blushColor = Color(accentTheme.blushArgb)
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
                resolvedState.expression == AvatarFaceExpression.SHY_BLUSH ||
                resolvedState.composedFace?.mouth == MouthPrimitive.TONGUE_OUT ||
                resolvedState.composedFace?.effect == FaceEffectPrimitive.BLUSH
            ) {
                blushColor
            } else {
                accentColor
            }
            CELL_SHADED_LENS -> sunglassesTint
            else -> Color.Transparent
        }

        // Phase 5.1 Center Lock + Phase 5.2 brief 2-px impact hit-shake jitter during 0..250ms Stage 1 shot
        val inShotFlash = resolvedState.shotTarget != null &&
            resolvedState.shotElapsedMs in 0L..AvatarStateResolver.SHOT_FLASH_END_MS
        val impactShakePhase = ((animTimeMs / 45L) % 4L).toInt()
        val shakeX = if (inShotFlash) {
            when (impactShakePhase) { 0 -> -2; 1 -> 2; 2 -> -1; else -> 1 }
        } else {
            0
        }
        val shakeY = if (inShotFlash) {
            when (impactShakePhase) { 0 -> 1; 1 -> -2; 2 -> 2; else -> -1 }
        } else {
            0
        }

        val bobY = if (!resolvedState.followFaceOnScreen) {
            0
        } else if (resolvedState.showStartleSpark) {
            -1
        } else {
            val wave = sin(animTimeMs * (2.0 * PI / 3400.0))
            if (wave > 0.55) 1 else if (wave < -0.55) -1 else 0
        }

        val composed = resolvedState.composedFace
        val useCustom = composed == null &&
            (customPack.enabled || overrideCustomPackPreview) &&
            (resolvedState.expression == AvatarFaceExpression.IDLE ||
                resolvedState.expression == AvatarFaceExpression.LISTENING) &&
            !resolvedState.isSpeaking

        val glitchAnimPhase = ((animTimeMs / 160L) % 6L).toInt()
        val drowsyAnimPhase = ((animTimeMs / 850L) % 4L).toInt()

        val (defaultLeftEye, defaultRightEye) = if (composed != null) {
            PixelSprites.eyeForPrimitive(composed.leftEye, isRightEye = false, animPhase = glitchAnimPhase) to
                PixelSprites.eyeForPrimitive(composed.rightEye, isRightEye = true, animPhase = glitchAnimPhase)
        } else {
            PixelSprites.eyesForExpression(
                expression = resolvedState.expression,
                animPhase = glitchAnimPhase
            )
        }
        val leftEyeStamp = if (useCustom) customPack.leftEye else defaultLeftEye
        val rightEyeStamp = if (useCustom) customPack.rightEye else defaultRightEye
        val mouthStamp = when {
            useCustom -> customPack.mouth
            composed != null -> {
                if (resolvedState.isSpeaking && resolvedState.mouthShape != MouthShape.CLOSED) {
                    PixelSprites.mouthForState(resolvedState.expression, resolvedState.mouthShape, drowsyAnimPhase)
                } else {
                    PixelSprites.mouthForPrimitive(composed.mouth)
                }
            }
            else -> PixelSprites.mouthForState(resolvedState.expression, resolvedState.mouthShape, drowsyAnimPhase)
        }

        val shiftX = (if (resolvedState.followFaceOnScreen) resolvedState.eyeShiftGridX else 0) + shakeX
        val shiftY = (if (resolvedState.followFaceOnScreen) resolvedState.eyeShiftGridY else 0) + shakeY
        val baseLeftEyeX = 10 + shiftX
        val baseRightEyeX = 38 + shiftX
        val baseEyeY = 5 + shiftY + bobY

        // Draw Cool sunglasses bridge across nose (`x = 26..37, y = 7..8`)
        val bothShades = (composed == null && resolvedState.expression == AvatarFaceExpression.COOL) ||
            (composed != null && composed.leftEye == EyePrimitive.SHADES && composed.rightEye == EyePrimitive.SHADES)
        if (bothShades) {
            for (bx in 26..37) {
                drawGridPixel(bx, baseEyeY + 2, primaryColor, drawHalo = true)
                drawGridPixel(bx, baseEyeY + 3, primaryColor, drawHalo = true)
            }
        }

        // Render left & right 16x16 eye stamps with blinking compression & centered/side-looking iris
        val disableBlink = if (composed != null) {
            false
        } else {
            resolvedState.expression == AvatarFaceExpression.SLEEPY ||
                resolvedState.expression == AvatarFaceExpression.COOL ||
                resolvedState.expression == AvatarFaceExpression.GLITCH_ERROR ||
                resolvedState.shotTarget != null
        }
        val globalBlink = if (disableBlink) 0f else blinkProgress.coerceIn(0f, 1f)

        // Stage 3 Reboot flicker (3.5s..4.2s) flickers ONLY the damaged eye(s)
        val shotElapsed = resolvedState.shotElapsedMs
        val inShotRebootFlicker = resolvedState.shotTarget != null &&
            shotElapsed in AvatarStateResolver.SHOT_SPARK_END_MS..AvatarStateResolver.SHOT_TOTAL_DURATION_MS
        val rebootBlinkVal = if (inShotRebootFlicker && ((shotElapsed / 140L) % 2L == 1L)) 0.92f else 0f

        fun drawEye(
            stamp: PixelStamp16x16,
            anchorX: Int,
            anchorY: Int,
            forcedInnerDx: Int = 0,
            localBlink: Float = globalBlink
        ) {
            val hasDynamicPupil = stamp.cells.any { it == CELL_PUPIL }
            if (localBlink >= 0.82f) {
                for (x in 1 until 15) {
                    drawGridPixel(anchorX + x, anchorY + 8, dimPrimary, drawHalo = true)
                    drawGridPixel(anchorX + x, anchorY + 9, dimPrimary, drawHalo = true)
                }
                return
            }

            val innerDx = when {
                forcedInnerDx != 0 -> forcedInnerDx
                resolvedState.followFaceOnScreen -> (resolvedState.pupilShiftGridX - resolvedState.eyeShiftGridX).coerceIn(-2, 2)
                else -> 0
            }
            val innerDy = if (resolvedState.followFaceOnScreen) {
                (resolvedState.pupilShiftGridY - resolvedState.eyeShiftGridY).coerceIn(-2, 2)
            } else {
                0
            }
            val pupilCx = 7 + innerDx
            val pupilCy = 7 + innerDy

            for (sy in 0 until PixelStamp16x16.GRID_DIM) {
                val mappedY = if (localBlink > 0.05f) {
                    val mid = 7.5f
                    (mid + (sy - mid) * (1f - localBlink)).roundToInt()
                } else {
                    sy
                }
                for (sx in 0 until PixelStamp16x16.GRID_DIM) {
                    val cell = stamp[sx, sy]
                    if (cell == CELL_EMPTY) continue
                    val gx = anchorX + sx
                    val gy = anchorY + mappedY

                    if (hasDynamicPupil && localBlink < 0.35f) {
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

        // Perspective-accurate glance + independent LOOK_LEFT/LOOK_RIGHT primitives & per-eye blink
        val leftInnerDx = when {
            resolvedState.shotTarget == FingerGunTarget.RIGHT -> 3
            composed?.leftEye == EyePrimitive.LOOK_LEFT -> -3
            composed?.leftEye == EyePrimitive.LOOK_RIGHT -> 3
            else -> 0
        }
        val rightInnerDx = when {
            resolvedState.shotTarget == FingerGunTarget.LEFT -> -3
            composed?.rightEye == EyePrimitive.LOOK_LEFT -> -3
            composed?.rightEye == EyePrimitive.LOOK_RIGHT -> 3
            else -> 0
        }
        val leftBlink = when {
            resolvedState.shotTarget == FingerGunTarget.LEFT || resolvedState.shotTarget == FingerGunTarget.BOTH -> rebootBlinkVal
            composed != null && !composed.leftEye.allowsNaturalBlink() -> 0f
            else -> globalBlink
        }
        val rightBlink = when {
            resolvedState.shotTarget == FingerGunTarget.RIGHT || resolvedState.shotTarget == FingerGunTarget.BOTH -> rebootBlinkVal
            composed != null && !composed.rightEye.allowsNaturalBlink() -> 0f
            else -> globalBlink
        }

        drawEye(leftEyeStamp, baseLeftEyeX, baseEyeY, forcedInnerDx = leftInnerDx, localBlink = leftBlink)
        drawEye(rightEyeStamp, baseRightEyeX, baseEyeY, forcedInnerDx = rightInnerDx, localBlink = rightBlink)

        // Stage 1 (0..250ms): Crisp starburst impact flash directly over hit eye(s)
        if (inShotFlash) {
            if (resolvedState.shotTarget == FingerGunTarget.LEFT || resolvedState.shotTarget == FingerGunTarget.BOTH) {
                drawImpactStarburstFlash(18 + shakeX, 13 + shakeY, primaryColor, secondaryColor, ::drawGridPixel)
            }
            if (resolvedState.shotTarget == FingerGunTarget.RIGHT || resolvedState.shotTarget == FingerGunTarget.BOTH) {
                drawImpactStarburstFlash(46 + shakeX, 13 + shakeY, primaryColor, secondaryColor, ::drawGridPixel)
            }
        }

        // Stage 2 (250ms..3.5s): Crackling electric sparks popping around ONLY the hit eye(s) every ~220ms
        val inShotSparks = resolvedState.shotTarget != null &&
            shotElapsed in AvatarStateResolver.SHOT_FLASH_END_MS..AvatarStateResolver.SHOT_SPARK_END_MS
        if (inShotSparks) {
            val sparkCycle = ((animTimeMs / 220L) % 4L).toInt()
            if (resolvedState.shotTarget == FingerGunTarget.LEFT || resolvedState.shotTarget == FingerGunTarget.BOTH) {
                drawElectricSparks(10, 5, sparkCycle, primaryColor, secondaryColor, ::drawGridPixel)
            }
            if (resolvedState.shotTarget == FingerGunTarget.RIGHT || resolvedState.shotTarget == FingerGunTarget.BOTH) {
                drawElectricSparks(38, 5, (sparkCycle + 2) % 4, primaryColor, secondaryColor, ::drawGridPixel)
            }
        }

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

        // Cheek blush ovals on HAPPY / GESTURE_HEART / SHY_BLUSH / Composed BLUSH
        if (resolvedState.showHeartBlush) {
            val blushY = 19 + bobY
            val alpha = if (resolvedState.expression == AvatarFaceExpression.SHY_BLUSH ||
                composed?.effect == FaceEffectPrimitive.BLUSH
            ) {
                0.92f
            } else {
                0.72f
            }
            for (dx in 0..4) {
                drawGridPixel(6 + dx, blushY, blushColor.copy(alpha = alpha))
                drawGridPixel(6 + dx, blushY + 1, blushColor.copy(alpha = alpha))
                drawGridPixel(53 + dx, blushY, blushColor.copy(alpha = alpha))
                drawGridPixel(53 + dx, blushY + 1, blushColor.copy(alpha = alpha))
            }
        }

        // Anime anger pop vein mark
        if (resolvedState.showAngerVein) {
            drawAngerVeinGlyph(55, 2, blushColor, secondaryColor, ::drawGridPixel)
        }

        // Composed electric sparks around both eyes
        if (resolvedState.showComposedElectricSparks) {
            val sparkCycle = ((animTimeMs / 220L) % 4L).toInt()
            drawElectricSparks(10, 5, sparkCycle, primaryColor, secondaryColor, ::drawGridPixel)
            drawElectricSparks(38, 5, (sparkCycle + 2) % 4, primaryColor, secondaryColor, ::drawGridPixel)
        }

        // Sparkle stars on HAPPY / THUMBS_UP / STARSTRUCK
        if (resolvedState.showSparkleOverlay) {
            val phaseOn = ((animTimeMs / 280L) % 2L) == 0L
            val sx = if (phaseOn) 57 else 5
            val sy = if (phaseOn) 4 else 6
            drawSparkleCross(sx, sy, primaryColor, secondaryColor, ::drawGridPixel)
        }

        // Animated pixel sweat-drop on NERVOUS_AIM
        if (resolvedState.showSweatDrop) {
            val dropOffset = ((animTimeMs / 320L) % 3L).toInt()
            drawSweatDropGlyph(56, 3 + dropOffset, Color(0xFF00F0FF), secondaryColor, ::drawGridPixel)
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

private fun drawImpactStarburstFlash(
    cx: Int,
    cy: Int,
    primaryColor: Color,
    secondaryColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    for (r in -7..7) {
        drawPixel(cx + r, cy, secondaryColor, true)
        drawPixel(cx, cy + r, secondaryColor, true)
        if (r in -5..5) {
            drawPixel(cx + r, cy + r, primaryColor, true)
            drawPixel(cx + r, cy - r, primaryColor, true)
        }
    }
    for (dx in -2..2) {
        for (dy in -2..2) {
            drawPixel(cx + dx, cy + dy, secondaryColor, true)
        }
    }
}

private fun drawElectricSparks(
    eyeX: Int,
    eyeY: Int,
    cycle: Int,
    primaryColor: Color,
    secondaryColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    val sparkCyan = Color(0xFF00F0FF)
    when (cycle) {
        0 -> {
            drawPixel(eyeX - 2, eyeY + 1, secondaryColor, true)
            drawPixel(eyeX - 3, eyeY + 2, sparkCyan, true)
            drawPixel(eyeX - 2, eyeY + 3, primaryColor, true)
            drawPixel(eyeX + 16, eyeY + 11, secondaryColor, true)
            drawPixel(eyeX + 17, eyeY + 12, sparkCyan, true)
        }
        1 -> {
            drawPixel(eyeX + 6, eyeY - 2, sparkCyan, true)
            drawPixel(eyeX + 7, eyeY - 1, secondaryColor, true)
            drawPixel(eyeX - 2, eyeY + 13, sparkCyan, true)
            drawPixel(eyeX - 1, eyeY + 14, secondaryColor, true)
        }
        2 -> {
            drawPixel(eyeX + 16, eyeY + 2, secondaryColor, true)
            drawPixel(eyeX + 17, eyeY + 3, sparkCyan, true)
            drawPixel(eyeX + 15, eyeY + 4, primaryColor, true)
            drawPixel(eyeX + 4, eyeY + 16, secondaryColor, true)
            drawPixel(eyeX + 5, eyeY + 17, sparkCyan, true)
        }
        else -> {
            drawPixel(eyeX + 11, eyeY - 2, secondaryColor, true)
            drawPixel(eyeX + 12, eyeY - 1, sparkCyan, true)
            drawPixel(eyeX + 17, eyeY + 7, primaryColor, true)
            drawPixel(eyeX + 18, eyeY + 8, secondaryColor, true)
        }
    }
}

private fun drawSweatDropGlyph(
    x: Int,
    y: Int,
    dropColor: Color,
    shineColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    drawPixel(x + 1, y, shineColor, true)
    drawPixel(x, y + 1, dropColor, true)
    drawPixel(x + 1, y + 1, shineColor, true)
    drawPixel(x + 2, y + 1, dropColor, true)
    drawPixel(x, y + 2, dropColor, true)
    drawPixel(x + 1, y + 2, dropColor, true)
    drawPixel(x + 2, y + 2, dropColor, true)
    drawPixel(x + 1, y + 3, dropColor, true)
}

private fun drawAngerVeinGlyph(
    x: Int,
    y: Int,
    veinColor: Color,
    highlightColor: Color,
    drawPixel: (Int, Int, Color, Boolean) -> Unit
) {
    // Classic 5x5 anime anger pop mark
    drawPixel(x, y, veinColor, true)
    drawPixel(x + 1, y + 1, highlightColor, true)
    drawPixel(x + 4, y, veinColor, true)
    drawPixel(x + 3, y + 1, highlightColor, true)
    drawPixel(x, y + 4, veinColor, true)
    drawPixel(x + 1, y + 3, highlightColor, true)
    drawPixel(x + 4, y + 4, veinColor, true)
    drawPixel(x + 3, y + 3, highlightColor, true)
}
