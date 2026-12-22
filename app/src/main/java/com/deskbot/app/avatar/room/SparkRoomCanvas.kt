package com.deskbot.app.avatar.room

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.EyePrimitive
import com.deskbot.app.avatar.engine.FaceEffectPrimitive
import com.deskbot.app.avatar.engine.MouthPrimitive
import com.deskbot.app.avatar.engine.MouthShape
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.vision.gestures.FingerGunTarget
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 60 FPS integer-scaled 160x90 pixel-art virtual 2.5D room ("Spark's Room").
 *
 * Spatial layout (user's POV):
 * - Back-Left Corner: Washroom Door (`x = 15..35, y = 12..43`)
 * - Center-Back Wall: Memory Storage Archive Shelves (`x = 50..109, y = 6..40`) [tap hotspot]
 * - Back-Right Wall: Main Door Leading Outside (`x = 123..144, y = 11..43`) with time-of-day sky window
 * - Foreground-Center: Cozy Desk & Chair (`x = 50..109, y = 60..85`) where Spark sits & opens notebook
 */
@Composable
fun SparkRoomCanvas(
    roomSnapshot: RoomAgentSnapshot,
    avatarResolved: AvatarResolvedState,
    blinkProgress: Float,
    palette: AvatarPalette,
    retroPixelGridEffect: Boolean,
    accentTheme: ResolvedAccentTheme = AccentColorUtils.fromPalette(palette),
    onFrameTick: (Long) -> Unit,
    onStorageShelfTapped: () -> Unit,
    onDeskNotebookTapped: () -> Unit = {},
    onRoomTapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    var animTimeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(onFrameTick) {
        while (true) {
            withFrameMillis { frameMs ->
                animTimeMs = frameMs
                onFrameTick(frameMs)
            }
        }
    }

    val primaryColor = Color(accentTheme.primaryArgb)
    val secondaryColor = Color(accentTheme.secondaryArgb)
    val accentColor = Color(accentTheme.accentArgb)
    val blushColor = Color(accentTheme.blushArgb)

    // Cozy high-contrast dark studio palette anchored in OLED black & warm charcoal wood
    val ceilingTrim = Color(0xFF0A0D10)
    val wallDark = Color(0xFF12171D)
    val wallShade = Color(0xFF0E1217)
    val wallHighlight = Color(0xFF1B232C)
    val floorTileA = Color(0xFF0B0E12)
    val floorTileB = Color(0xFF10151B)
    val floorGrout = Color(0xFF07090C)
    val floorShadow = Color(0xFF040507)

    val woodDark = Color(0xFF231A14)
    val woodMid = Color(0xFF34271E)
    val woodLight = Color(0xFF473529)
    val woodHighlight = Color(0xFF5A4435)

    val metalDark = Color(0xFF1E262E)
    val metalMid = Color(0xFF2E3A46)
    val metalLight = Color(0xFF4C5D6E)

    val plantPot = Color(0xFF7D4934)
    val plantPotShade = Color(0xFF5A3323)
    val plantLeaf = Color(0xFF3EA86B)
    val plantLeafBright = Color(0xFF66D18F)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    val cellPx = max(
                        1,
                        min(
                            floor(size.width / ROOM_GRID_WIDTH.toFloat()).toInt(),
                            floor(size.height / ROOM_GRID_HEIGHT.toFloat()).toInt()
                        )
                    ).toFloat()
                    val originX = floor((size.width - cellPx * ROOM_GRID_WIDTH) * 0.5f)
                    val originY = floor((size.height - cellPx * ROOM_GRID_HEIGHT) * 0.5f)
                    val gx = ((tap.x - originX) / cellPx).toInt()
                    val gy = ((tap.y - originY) / cellPx).toInt()
                    if (gx in 49..110 && gy in 5..41) {
                        onStorageShelfTapped()
                    } else if (roomSnapshot.notebookSequence == NotebookSequenceState.NOTEBOOK_OPEN && gx in 64..96 && gy in 58..69) {
                        onDeskNotebookTapped()
                    } else {
                        onRoomTapped()
                    }
                }
            }
    ) {
        val cellPx = max(
            1,
            min(
                floor(size.width / ROOM_GRID_WIDTH.toFloat()).toInt(),
                floor(size.height / ROOM_GRID_HEIGHT.toFloat()).toInt()
            )
        ).toFloat()
        val gridPixelW = cellPx * ROOM_GRID_WIDTH
        val gridPixelH = cellPx * ROOM_GRID_HEIGHT
        val originX = floor((size.width - gridPixelW) * 0.5f)
        val originY = floor((size.height - gridPixelH) * 0.5f)
        val pixelGap = if (retroPixelGridEffect && cellPx >= 8f) 0.5f else 0f
        val blockDim = (cellPx - pixelGap).coerceAtLeast(1f)

        fun px(gx: Int, gy: Int, color: Color) {
            if (gx !in 0 until ROOM_GRID_WIDTH || gy !in 0 until ROOM_GRID_HEIGHT) return
            drawRect(
                color = color,
                topLeft = Offset(originX + gx * cellPx, originY + gy * cellPx),
                size = Size(blockDim, blockDim)
            )
        }

        fun rect(gx: Int, gy: Int, w: Int, h: Int, color: Color) {
            val x0 = gx.coerceIn(0, ROOM_GRID_WIDTH)
            val y0 = gy.coerceIn(0, ROOM_GRID_HEIGHT)
            val x1 = (gx + w).coerceIn(0, ROOM_GRID_WIDTH)
            val y1 = (gy + h).coerceIn(0, ROOM_GRID_HEIGHT)
            if (x1 <= x0 || y1 <= y0) return
            drawRect(
                color = color,
                topLeft = Offset(originX + x0 * cellPx, originY + y0 * cellPx),
                size = Size((x1 - x0) * cellPx - pixelGap, (y1 - y0) * cellPx - pixelGap)
            )
        }

        // =========================================================================
        // LAYER 1: FLOOR TILES, BACK + ANGLED SIDE WALLS & ARCHITECTURAL LANDMARKS
        // =========================================================================

        // Ceiling header bevel
        rect(0, 0, ROOM_GRID_WIDTH, 4, ceilingTrim)
        rect(12, 3, 136, 1, wallHighlight)

        // Back wall (y = 4..42, x = 12..147) & angled 2.5D side walls
        rect(12, 4, 136, 39, wallDark)
        rect(0, 4, 12, 43, wallShade)
        rect(148, 4, 12, 43, wallShade)

        // Diagonal wall corner seams giving genuine 2.5D depth
        for (i in 0 until 8) {
            px(12 - i, 42 + i, wallHighlight)
            px(147 + i, 42 + i, wallHighlight)
        }
        // Subtle vertical wall wainscot panels
        for (wx in 42..118 step 38) {
            rect(wx, 6, 1, 35, wallShade)
        }
        // Baseboard skirting
        rect(12, 41, 136, 2, woodDark)
        rect(12, 40, 136, 1, wallHighlight)

        // Perspective tiled floor (y = 43..89)
        rect(0, 43, ROOM_GRID_WIDTH, 47, floorTileA)
        for (row in 0..7) {
            val ty = 43 + row * 6
            val th = min(6, ROOM_GRID_HEIGHT - ty)
            for (col in 0..19) {
                val tx = col * 8
                val isAlt = (row + col) % 2 == 0
                if (isAlt) {
                    rect(tx, ty, 8, th, floorTileB)
                }
                rect(tx, ty, 8, 1, floorGrout)
                rect(tx, ty, 1, th, floorGrout)
            }
        }
        // Left & right angled lower side baseboards along floor edge
        rect(0, 43, 12, 4, woodDark)
        rect(148, 43, 12, 4, woodDark)

        // Lamp warm floor light spill + right outside window floor light cast
        val lampAlpha = 0.08f * roomSnapshot.lampBrightness
        if (lampAlpha > 0.01f) {
            rect(44, 52, 26, 26, primaryColor.copy(alpha = lampAlpha))
        }

        // ---- Landmark 1: BACK-LEFT WASHROOM DOOR (x = 16..34, y = 12..43) ----
        run {
            val doorX = 16
            val doorY = 13
            val doorW = 19
            val doorH = 30
            // Soft doorway mat
            rect(doorX + 1, 44, doorW - 2, 2, metalDark)
            // Outer door frame
            rect(doorX, doorY, doorW, doorH, metalLight)
            rect(doorX + 1, doorY + 1, doorW - 2, doorH - 1, Color(0xFF171F26))

            // Tiny status indicator LED centered above doorframe (pulses bright when occupied!)
            val ledPulse = ((animTimeMs / 380L) % 2L) == 0L
            val ledColor = when {
                roomSnapshot.isInsideWashroom -> if (ledPulse) primaryColor else accentColor
                roomSnapshot.washroomDoorOpenProgress > 0.1f -> primaryColor
                else -> Color(0xFF00C4D4).copy(alpha = 0.72f)
            }
            rect(doorX + 8, doorY - 4, 3, 2, metalDark)
            px(doorX + 9, doorY - 3, ledColor)

            // Interior dark gap as washroom door slides slightly open
            val openCols = (roomSnapshot.washroomDoorOpenProgress * 7f).roundToInt().coerceIn(0, 8)
            if (openCols > 0) {
                rect(doorX + 2 + (doorW - 4 - openCols), doorY + 2, openCols, doorH - 2, Color(0xFF050709))
            }

            // Door leaf surface (shifted left when sliding ajar)
            val leafW = (doorW - 4 - openCols).coerceAtLeast(5)
            rect(doorX + 2, doorY + 2, leafW, doorH - 2, Color(0xFF202A34))
            // Frosted glass upper slit
            if (leafW >= 9) {
                rect(doorX + 5, doorY + 5, leafW - 6, 5, Color(0xFF2E4958))
                rect(doorX + 6, doorY + 6, leafW - 8, 2, Color(0xFF53869C))
            }
            // Washroom badge plaque
            if (leafW >= 9) {
                val bx = doorX + 7
                val by = doorY + 13
                rect(bx, by, 5, 5, Color(0xFF12181E))
                // Mini pixel person symbol
                px(bx + 2, by + 1, secondaryColor)
                rect(bx + 1, by + 2, 3, 2, secondaryColor)
            }
            // Door handle
            if (leafW >= 6) {
                rect(doorX + leafW - 1, doorY + 17, 2, 1, secondaryColor)
            }
        }

        // ---- Landmark 2: CENTER-BACK MEMORY STORAGE SHELF (x = 50..109, y = 6..41) ----
        run {
            val sx = 50
            val sy = 6
            val sw = 60
            val sh = 35
            val glow = roomSnapshot.shelfGlowIntensity.coerceIn(0f, 1f)

            // Contact shadow behind shelf
            rect(sx - 1, 42, sw + 2, 2, floorShadow)

            // Wooden bookcase cabinet + recessed interior bays
            rect(sx, sy, sw, sh, woodDark)
            rect(sx, sy, sw, 2, woodHighlight)
            rect(sx + 2, sy + 4, sw - 4, sh - 6, Color(0xFF0A0D10))

            // Top illuminated neon accent memory strip (always visible subtly, brightens on memory recall)
            val stripAlpha = 0.25f + glow * 0.75f
            rect(sx + 3, sy + 2, sw - 6, 1, primaryColor.copy(alpha = stripAlpha))
            if (glow > 0.2f) {
                rect(sx + 2, sy + 1, sw - 4, 1, primaryColor.copy(alpha = glow * 0.35f))
            }

            // Three horizontal wooden shelves inside cabinet
            rect(sx + 2, sy + 12, sw - 4, 2, woodMid)
            rect(sx + 2, sy + 22, sw - 4, 2, woodMid)
            rect(sx + 2, sy + 32, sw - 4, 2, woodMid)

            // Top bay (sy + 5..11): upright colorful pixel notebooks & binders
            val topBooks = listOf(
                Color(0xFFE05263), Color(0xFF43B581), primaryColor, Color(0xFF3FA7D6),
                Color(0xFFF2C14E), Color(0xFFAB68FF), secondaryColor, Color(0xFFE05263),
                primaryColor, Color(0xFF3FA7D6), Color(0xFFF2C14E), Color(0xFF43B581)
            )
            var bx = sx + 5
            topBooks.forEachIndexed { idx, col ->
                val h = if (idx % 3 == 0) 7 else if (idx % 2 == 0) 6 else 5
                rect(bx, sy + 12 - h, 3, h, col.copy(alpha = 0.85f))
                px(bx + 1, sy + 13 - h, secondaryColor.copy(alpha = 0.55f))
                bx += 4
            }

            // Middle bay (sy + 14..21): Active Memory Notebook slot at center (`x = 76..84`) + flanking folders
            rect(sx + 5, sy + 15, 16, 7, woodLight)
            rect(sx + 6, sy + 16, 6, 5, Color(0xFF3FA7D6))
            rect(sx + 13, sy + 17, 7, 4, Color(0xFFF2C14E))

            val notebookRemoved = roomSnapshot.carryingNotebook ||
                roomSnapshot.notebookSequence == NotebookSequenceState.OPENING_ON_DESK ||
                roomSnapshot.notebookSequence == NotebookSequenceState.NOTEBOOK_OPEN ||
                roomSnapshot.notebookSequence == NotebookSequenceState.PUTTING_AWAY
            val slotX = 76
            val slotY = sy + 14
            if (notebookRemoved) {
                // Highlighted empty gap showing Spark pulled out the Memory Notebook!
                rect(slotX - 1, slotY, 9, 8, Color(0xFF070A0D))
                rect(slotX, slotY, 7, 1, primaryColor.copy(alpha = 0.65f))
                rect(slotX, slotY + 7, 7, 1, primaryColor.copy(alpha = 0.65f))
            } else {
                // Glowing Memory Notebook spine sitting ready on shelf
                val bookTint = if (glow > 0.25f) primaryColor else primaryColor.copy(alpha = 0.85f)
                rect(slotX, slotY + 1, 7, 7, woodLight)
                rect(slotX + 1, slotY + 1, 5, 7, bookTint)
                rect(slotX + 2, slotY + 2, 3, 2, secondaryColor)
                if (glow > 0.15f) {
                    rect(slotX - 1, slotY, 9, 8, primaryColor.copy(alpha = glow * 0.22f))
                }
            }

            // Right side of middle bay: stacked horizontal binders
            rect(sx + 38, sy + 19, 15, 3, Color(0xFF2E3A46))
            rect(sx + 39, sy + 16, 13, 3, Color(0xFFAB68FF))
            rect(sx + 40, sy + 14, 11, 2, Color(0xFFF2C14E))

            // Bottom bay (sy + 24..31): Labeled Archive Storage Boxes
            rect(sx + 5, sy + 24, 14, 8, metalMid)
            rect(sx + 5, sy + 24, 14, 2, metalLight)
            rect(sx + 9, sy + 28, 6, 2, secondaryColor.copy(alpha = 0.8f))

            rect(sx + 23, sy + 24, 14, 8, metalMid)
            rect(sx + 23, sy + 24, 14, 2, metalLight)
            rect(sx + 27, sy + 28, 6, 2, primaryColor.copy(alpha = 0.85f))

            rect(sx + 41, sy + 24, 14, 8, metalMid)
            rect(sx + 41, sy + 24, 14, 2, metalLight)
            rect(sx + 45, sy + 28, 6, 2, accentColor.copy(alpha = 0.85f))
        }

        // ---- Landmark 3: BACK-RIGHT MAIN DOOR LEADING OUTSIDE (x = 123..144, y = 11..43) ----
        run {
            val dx = 123
            val dy = 11
            val dw = 22
            val dh = 32
            // Welcome threshold mat
            rect(dx + 2, 44, dw - 4, 3, woodLight)
            rect(dx + 3, 45, dw - 6, 1, accentColor.copy(alpha = 0.55f))

            // Exterior door frame & sliding door panel
            rect(dx, dy, dw, dh, woodHighlight)
            rect(dx + 2, dy + 2, dw - 4, dh - 2, Color(0xFF0A0F14))

            val outOpenCols = (roomSnapshot.outsideDoorOpenProgress * 10f).roundToInt().coerceIn(0, 11)
            val (skyTop, skyBot, showStars, sunRayColor) = when (roomSnapshot.timeOfDay) {
                RoomTimeOfDay.MORNING -> Quad(
                    Color(0xFF5FA8D3), Color(0xFFF6B08E), false, Color(0xFFFFD8A6).copy(alpha = 0.06f)
                )
                RoomTimeOfDay.AFTERNOON -> Quad(
                    Color(0xFF4CC9F0), Color(0xFF90E0EF), false, Color(0xFFBDF0FF).copy(alpha = 0.07f)
                )
                RoomTimeOfDay.EVENING -> Quad(
                    Color(0xFF5E3C76), Color(0xFFE07A5F), false, Color(0xFFF4A261).copy(alpha = 0.06f)
                )
                RoomTimeOfDay.LATE_NIGHT -> Quad(
                    Color(0xFF0A1026), Color(0xFF152242), true, Color.Transparent
                )
            }
            if (outOpenCols > 0) {
                rect(dx + dw - 2 - outOpenCols, dy + 2, outOpenCols, (dh - 2) / 2, skyTop)
                rect(dx + dw - 2 - outOpenCols, dy + 2 + (dh - 2) / 2, outOpenCols, dh - 2 - (dh - 2) / 2, skyBot)
            }

            // Door leaf surface (shifts left cleanly when opening)
            val outLeafW = (dw - 4 - outOpenCols).coerceAtLeast(6)
            rect(dx + 2, dy + 2, outLeafW, dh - 2, woodDark)
            rect(dx + 3, dy + 3, (outLeafW - 2).coerceAtLeast(4), dh - 3, woodMid)

            // Upper 4-pane window tint shifting smoothly with time of day!
            val winX = dx + 5
            val winY = dy + 5
            if (outLeafW >= 14) {
                rect(winX, winY, 12, 4, skyTop)
                rect(winX, winY + 4, 12, 4, skyBot)
                if (showStars) {
                    val twinkle = ((animTimeMs / 650L) % 2L) == 0L
                    px(winX + 2, winY + 2, secondaryColor.copy(alpha = if (twinkle) 0.9f else 0.4f))
                    px(winX + 9, winY + 1, secondaryColor.copy(alpha = if (twinkle) 0.5f else 0.95f))
                    px(winX + 7, winY + 5, secondaryColor.copy(alpha = 0.7f))
                }
                // Window mullions (crossbar)
                rect(winX + 5, winY, 2, 8, woodLight)
                rect(winX, winY + 3, 12, 1, woodLight)
            }

            // Subtle floor window light cast during daytime
            if (sunRayColor != Color.Transparent) {
                rect(dx + 1, 46, 16, 8, sunRayColor)
            }

            // Lower door recessed molding + lever handle
            if (outLeafW >= 14) {
                rect(dx + 5, dy + 17, 12, 10, woodDark)
                rect(dx + 6, dy + 18, 10, 8, woodMid)
            }
            rect(dx + 3, dy + 15, 2, 1, Color(0xFFE0B458))
        }

        // Desk back chair cushion peeking behind Spark (`x = 73..87, y = 49..59`)
        rect(73, 50, 14, 10, metalDark)
        rect(74, 51, 12, 8, metalMid)

        // Helper to draw Spark sprite cleanly in right Z-order relative to the center desk
        fun drawSparkAgent() {
            if (roomSnapshot.isInsideWashroom) return
            drawPixelSparkCharacter(
                footX = roomSnapshot.sparkX.roundToInt(),
                footY = roomSnapshot.sparkY.roundToInt(),
                snapshot = roomSnapshot,
                avatarResolved = avatarResolved,
                blinkProgress = blinkProgress,
                animTimeMs = animTimeMs,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                accentColor = accentColor,
                blushColor = blushColor,
                drawPx = ::px,
                drawRect = ::rect
            )
        }

        // =========================================================================
        // LAYER 2: SPARK BEHIND DESK (y < 62)
        // =========================================================================
        val sparkInFrontOfDesk = roomSnapshot.sparkY >= 62f
        if (!sparkInFrontOfDesk) {
            drawSparkAgent()
        }

        // =========================================================================
        // LAYER 3: FOREGROUND CENTER DESK & PROPS (x = 50..109, y = 60..85)
        // =========================================================================
        run {
            val deskX = 50
            val deskY = 60
            val deskW = 60

            // Floor contact shadow under desk
            rect(deskX + 2, 84, deskW - 4, 2, floorShadow)

            // Desk legs
            rect(deskX + 2, deskY + 18, 4, 7, woodDark)
            rect(deskX + deskW - 6, deskY + 18, 4, 7, woodDark)

            // Desk front apron + drawers
            rect(deskX, deskY + 9, deskW, 10, woodDark)
            rect(deskX + 3, deskY + 11, 14, 6, woodMid)
            rect(deskX + deskW - 17, deskY + 11, 14, 6, woodMid)
            rect(deskX + 8, deskY + 13, 4, 1, metalLight)
            rect(deskX + deskW - 12, deskY + 13, 4, 1, metalLight)

            // Tabletop surface (clean central workspace at x = 68..92, y = 61..67)
            rect(deskX - 1, deskY, deskW + 2, 9, woodMid)
            rect(deskX - 1, deskY, deskW + 2, 2, woodHighlight)
            rect(deskX, deskY + 2, deskW, 6, woodLight)

            // Left Edge Prop 1: Glowing Desk Lamp (`x = 51..59, y = 51..64`)
            rect(52, 62, 6, 2, metalMid)
            rect(54, 54, 2, 8, metalLight)
            rect(54, 53, 5, 2, metalLight)
            val shadeTint = primaryColor.copy(alpha = (0.45f + 0.55f * roomSnapshot.lampBrightness))
            rect(56, 51, 5, 3, metalMid)
            rect(56, 54, 5, 1, shadeTint)
            if (roomSnapshot.lampBrightness > 0.45f) {
                rect(55, 55, 8, 6, primaryColor.copy(alpha = 0.14f * roomSnapshot.lampBrightness))
            }

            // Left Edge Prop 2: Cozy Coffee Mug (lifts off desk when DRINK_COFFEE is active!)
            if (roomSnapshot.deskActivity != RoomActivityKind.DRINK_COFFEE) {
                rect(61, 62, 4, 3, secondaryColor)
                px(65, 63, secondaryColor)
                rect(62, 62, 2, 1, woodDark)
                if (roomSnapshot.activity != RoomAgentActivity.SLEEPING_AT_DESK) {
                    val steamRise = ((animTimeMs / 480L) % 3L).toInt()
                    px(62 + (steamRise % 2), 60 - steamRise, secondaryColor.copy(alpha = 0.38f))
                }
            } else {
                rect(61, 63, 4, 2, woodDark)
            }

            // Right Edge Prop: Tiny Potted Plant (`x = 97..106, y = 54..65`) + Sparkle on WATER_PLANT!
            rect(99, 61, 6, 4, plantPot)
            rect(98, 60, 8, 2, plantPotShade)
            px(101, 58, plantLeaf)
            px(102, 57, plantLeafBright)
            rect(99, 57, 2, 2, plantLeaf)
            rect(103, 56, 3, 2, plantLeafBright)
            px(101, 55, plantLeafBright)

            if (roomSnapshot.plantSparkleActive) {
                val dropPhase = ((animTimeMs / 180L) % 3L).toInt()
                val sparkPhase = ((animTimeMs / 240L) % 2L) == 0L
                val waterCyan = Color(0xFF4CE8FF)
                px(100, 56 + dropPhase, waterCyan)
                px(102, 57 + ((dropPhase + 1) % 3), waterCyan.copy(alpha = 0.85f))
                val spColor = if (sparkPhase) primaryColor else secondaryColor
                px(104, 52, spColor)
                px(103, 53, plantLeafBright)
                px(105, 53, spColor)
                px(104, 54, primaryColor)
            }

            // Center Desk Tabletop Activity Props (Laptop, Snack Bowl, Water Coaster)
            when (roomSnapshot.deskActivity) {
                RoomActivityKind.WORK_LAPTOP -> {
                    val lx = 72
                    val ly = 58
                    rect(lx, ly + 5, 16, 3, metalMid)
                    rect(lx + 1, ly + 6, 14, 1, metalLight)
                    rect(lx + 2, ly, 12, 5, metalDark)
                    val screenPulse = ((animTimeMs / 420L) % 2L) == 0L
                    rect(lx + 3, ly + 1, 10, 3, if (screenPulse) primaryColor.copy(alpha = 0.45f) else accentColor.copy(alpha = 0.38f))
                    px(lx + 7, ly + 2, secondaryColor.copy(alpha = 0.85f))
                }
                RoomActivityKind.EAT_SNACK -> {
                    rect(75, 62, 8, 3, metalLight)
                    rect(76, 61, 6, 2, Color(0xFFFFB84D))
                    px(78, 61, blushColor)
                }
                RoomActivityKind.DRINK_WATER -> {
                    rect(75, 63, 4, 2, woodDark)
                }
                else -> Unit
            }
        }

        // If Spark is walking in front of the desk, layer in front cleanly
        if (sparkInFrontOfDesk) {
            drawSparkAgent()
        }

        // =========================================================================
        // LAYER 4: PRIVATE ANIMATED DESK NOTEBOOK (NO READABLE TEXT) + Zzz PARTICLES
        // =========================================================================
        if (!roomSnapshot.carryingNotebook && roomSnapshot.notebookOpenFraction > 0.02f) {
            val openFrac = roomSnapshot.notebookOpenFraction.coerceIn(0f, 1f)
            val halfSpread = (3 + (openFrac * 10f).roundToInt()).coerceIn(3, 13)
            val cx = 80
            val ny = 60
            rect(cx - halfSpread - 1, ny, halfSpread * 2 + 2, 7, woodDark)
            // Abstract cream/white pages with animated page flutter & unreadable ink bars only
            rect(cx - halfSpread, ny + 1, halfSpread - 1, 5, Color(0xFFF3F6F9))
            rect(cx + 1, ny + 1, halfSpread - 1, 5, Color(0xFFE7EDF3))
            rect(cx, ny, 1, 7, primaryColor)
            if (openFrac > 0.5f) {
                val flipPhase = ((animTimeMs / 320L) % 4L).toInt()
                rect(cx - halfSpread + 2, ny + 2, (halfSpread - 4).coerceAtLeast(2), 1, metalLight)
                rect(cx - halfSpread + 2, ny + 4, (halfSpread - 5).coerceAtLeast(2), 1, primaryColor.copy(alpha = 0.75f))
                rect(cx + 2, ny + 2, (halfSpread - 4).coerceAtLeast(2), 1, metalMid)
                rect(cx + 2, ny + 4, (halfSpread - 5).coerceAtLeast(2), 1, accentColor)
                if (flipPhase == 1) {
                    rect(cx + 1, ny, halfSpread / 2, 6, secondaryColor)
                } else if (flipPhase == 2) {
                    rect(cx - halfSpread / 2, ny, halfSpread / 2, 6, secondaryColor)
                }
            }
        }

        // Floating `Zzz` sleep particles when Spark is sleeping at the desk
        if (roomSnapshot.activity == RoomAgentActivity.SLEEPING_AT_DESK) {
            val phase = ((animTimeMs / 450L) % 6L).toInt()
            val zx = 92 + (phase % 2)
            val zy = 34 - phase * 2
            val zCol = primaryColor.copy(alpha = (1f - phase * 0.14f).coerceIn(0.25f, 1f))
            // Crisp 3x3 pixel 'z'
            rect(zx, zy, 3, 1, zCol)
            px(zx + 1, zy + 1, zCol)
            rect(zx, zy + 2, 3, 1, zCol)
            if (phase >= 2) {
                val z2x = 96
                val z2y = 30 - phase
                rect(z2x, z2y, 2, 1, zCol.copy(alpha = 0.65f))
                rect(z2x, z2y + 1, 2, 1, zCol.copy(alpha = 0.65f))
            }
        }

        // Subtle OLED frame border glow tying the scene to the active palette
        rect(0, 0, ROOM_GRID_WIDTH, 1, primaryColor.copy(alpha = 0.18f))
        rect(0, ROOM_GRID_HEIGHT - 1, ROOM_GRID_WIDTH, 1, primaryColor.copy(alpha = 0.18f))
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/**
 * Draws Spark's articulated pixel character sprite anchored at `(footX, footY)` with an inline
 * live 18x12 OLED mini-screen rendering Spark's actual [AvatarResolvedState] face & lip-sync!
 */
private fun drawPixelSparkCharacter(
    footX: Int,
    footY: Int,
    snapshot: RoomAgentSnapshot,
    avatarResolved: AvatarResolvedState,
    blinkProgress: Float,
    animTimeMs: Long,
    primaryColor: Color,
    secondaryColor: Color,
    accentColor: Color,
    blushColor: Color,
    drawPx: (Int, Int, Color) -> Unit,
    drawRect: (Int, Int, Int, Int, Color) -> Unit
) {
    val chassisDark = Color(0xFF192128)
    val chassisMid = Color(0xFF2B3742)
    val chassisLight = Color(0xFF47596B)
    val screenBg = Color(0xFF030504)

    // Tiny vertical step bob when walking
    val walkBob = if (snapshot.isWalking && snapshot.walkCyclePhase % 2 == 1) -1 else 0
    val sleepBow = if (snapshot.activity == RoomAgentActivity.SLEEPING_AT_DESK) 2 else 0

    // Base head bounding box: 22x16 (`x = footX - 11 .. footX + 10`, `topY = footY - 23 + walkBob + sleepBow`)
    val headW = 22
    val headH = 16
    val hx = footX - headW / 2
    val hy = footY - 23 + walkBob + sleepBow

    // Legs / treads at bottom (`footY - 3 .. footY`)
    val leftLegDy = if (snapshot.isWalking && snapshot.walkCyclePhase == 1) -1 else 0
    val rightLegDy = if (snapshot.isWalking && snapshot.walkCyclePhase == 3) -1 else 0
    drawRect(footX - 5, footY - 3 + leftLegDy, 3, 3, chassisDark)
    drawRect(footX + 2, footY - 3 + rightLegDy, 3, 3, chassisDark)

    // Compact rounded body torso (`footY - 8 .. footY - 3`)
    val torsoY = footY - 8 + walkBob
    drawRect(footX - 6, torsoY, 12, 5, chassisMid)
    drawRect(footX - 5, torsoY + 1, 10, 3, chassisDark)
    // Tiny chest core LED synced to palette
    drawRect(footX - 1, torsoY + 2, 2, 1, primaryColor.copy(alpha = 0.85f))

    // Articulated side arms + Phase 5.7 Activity Props (Phone, Laptop typing, Eat, Water, Coffee, Watering Can)
    val leftArmDy = if (snapshot.isWalking && snapshot.walkCyclePhase == 3) -1 else 0
    val rightArmDy = when {
        (snapshot.deskActivity == RoomActivityKind.WORK_LAPTOP ||
            snapshot.deskIdleAction == DeskIdleAction.TYPING) && ((animTimeMs / 170L) % 2L == 0L) -> -1
        snapshot.isWalking && snapshot.walkCyclePhase == 1 -> -1
        else -> 0
    }
    val sipLift = ((animTimeMs / 650L) % 2L).toInt()
    when {
        snapshot.carryingNotebook -> {
            drawRect(footX - 7, torsoY + 1, 2, 3, chassisLight)
            drawRect(footX + 5, torsoY + 1, 2, 3, chassisLight)
        }
        snapshot.deskActivity == RoomActivityKind.USE_PHONE -> {
            drawRect(footX - 6, torsoY + 1, 2, 3, chassisLight)
            drawRect(footX + 4, torsoY + 1, 2, 3, chassisLight)
            drawRect(footX - 3, torsoY - 1, 6, 5, chassisDark)
            val scrollBar = ((animTimeMs / 300L) % 3L).toInt()
            drawRect(footX - 2, torsoY, 4, 3, Color(0xFF15384B))
            drawRect(footX - 2, torsoY + scrollBar, 3, 1, primaryColor)
        }
        snapshot.deskActivity == RoomActivityKind.DRINK_COFFEE -> {
            drawRect(footX - 8, torsoY, 2, 3, chassisLight)
            drawRect(footX + 6, torsoY + 1, 2, 4, chassisLight)
            val mugY = torsoY - 2 - sipLift
            drawRect(footX - 10, mugY, 4, 3, secondaryColor)
            drawPx(footX - 11, mugY + 1, secondaryColor)
            drawPx(footX - 9, mugY - 2, secondaryColor.copy(alpha = 0.5f))
        }
        snapshot.deskActivity == RoomActivityKind.DRINK_WATER -> {
            drawRect(footX + 6, torsoY - sipLift, 2, 3, chassisLight)
            drawRect(footX - 8, torsoY + 1, 2, 4, chassisLight)
            val cupY = torsoY - 2 - sipLift
            drawRect(footX + 7, cupY, 3, 4, Color(0xFF5EE8FF))
            drawRect(footX + 7, cupY, 3, 1, secondaryColor)
        }
        snapshot.deskActivity == RoomActivityKind.EAT_SNACK -> {
            drawRect(footX - 8, torsoY + 1, 2, 4, chassisLight)
            drawRect(footX + 6, torsoY - sipLift, 2, 3, chassisLight)
            drawRect(footX + 6, torsoY - 2 - sipLift, 2, 2, Color(0xFFFFB84D))
        }
        snapshot.deskActivity == RoomActivityKind.WATER_PLANT -> {
            drawRect(footX - 8, torsoY + 1, 2, 4, chassisLight)
            drawRect(footX + 5, torsoY - 1, 3, 3, chassisLight)
            drawRect(footX + 6, torsoY - 4, 5, 4, Color(0xFF39C5E6))
            drawRect(footX + 11, torsoY - 3, 3, 1, Color(0xFF7CEEFF))
        }
        else -> {
            drawRect(footX - 8, torsoY + 1 + leftArmDy, 2, 4, chassisLight)
            drawRect(footX + 6, torsoY + 1 + rightArmDy, 2, 4, chassisLight)
            if (snapshot.deskIdleAction == DeskIdleAction.SIPPING_MUG) {
                drawRect(footX - 10, torsoY, 3, 3, secondaryColor)
            }
        }
    }

    // Little pixel antenna
    drawRect(footX - 1, hy - 2, 2, 2, chassisLight)
    val antPulse = ((animTimeMs / 550L) % 2L) == 0L
    drawRect(footX - 1, hy - 3, 2, 1, if (antPulse) primaryColor else accentColor)

    // Main Head Chassis Bezel
    drawRect(hx, hy, headW, headH, chassisMid)
    drawRect(hx + 1, hy, headW - 2, 1, chassisLight)
    drawRect(hx + 1, hy + 1, headW - 2, headH - 2, chassisDark)

    if (snapshot.facing == RoomFacing.BACK) {
        // Sleek rear metal backplate + glowing spine LED strip when facing shelves/doors
        drawRect(hx + 3, hy + 3, headW - 6, headH - 6, chassisDark)
        drawRect(hx + 5, hy + 6, headW - 10, 2, chassisLight)
        drawRect(hx + 8, hy + 10, 6, 1, primaryColor.copy(alpha = 0.7f))
    } else {
        // Live 18x12 OLED Face Display inset (`hx + 2 .. hx + 19, hy + 2 .. hy + 13`)
        val sx = hx + 2
        val sy = hy + 2
        drawRect(sx, sy, 18, 12, screenBg)

        val facingDx = when (snapshot.facing) {
            RoomFacing.LEFT -> -1
            RoomFacing.RIGHT -> 1
            else -> 0
        }
        drawMiniLiveFaceOnScreen(
            sx = sx,
            sy = sy,
            facingDx = facingDx,
            resolved = avatarResolved,
            deskActivity = snapshot.deskActivity,
            forceSleepy = snapshot.activity == RoomAgentActivity.SLEEPING_AT_DESK,
            blinkProgress = blinkProgress,
            animTimeMs = animTimeMs,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            accentColor = accentColor,
            blushColor = blushColor,
            drawPx = drawPx,
            drawRect = drawRect
        )
    }

    // Carried pixel Memory Notebook in front of chest when walking between shelf & desk
    if (snapshot.carryingNotebook) {
        val bx = footX - 4
        val by = torsoY - 1
        drawRect(bx, by, 8, 5, Color(0xFF3E2D20))
        drawRect(bx + 1, by, 6, 4, primaryColor)
        drawRect(bx + 2, by + 1, 4, 2, secondaryColor)
    }
}

/**
 * Renders Spark's real-time [AvatarResolvedState] inside the 18x12 screen-head canvas,
 * faithfully mirroring `compose_face` expressions, blinking, lip-sync, and Finger-Gun sparks!
 */
private fun drawMiniLiveFaceOnScreen(
    sx: Int,
    sy: Int,
    facingDx: Int,
    resolved: AvatarResolvedState,
    deskActivity: RoomActivityKind,
    forceSleepy: Boolean,
    blinkProgress: Float,
    animTimeMs: Long,
    primaryColor: Color,
    secondaryColor: Color,
    accentColor: Color,
    blushColor: Color,
    drawPx: (Int, Int, Color) -> Unit,
    drawRect: (Int, Int, Int, Int, Color) -> Unit
) {
    val expr = if (forceSleepy) AvatarFaceExpression.SLEEPY else resolved.expression
    val composed = if (forceSleepy) null else resolved.composedFace

    val leftEyeX = sx + 2 + facingDx
    val rightEyeX = sx + 12 + facingDx
    val eyeY = sy + 2
    val blinkClosed = !forceSleepy && blinkProgress >= 0.72f

    fun resolveEyeColor(isLeft: Boolean): Color {
        val shotTarget = resolved.shotTarget
        val hit = (shotTarget == FingerGunTarget.LEFT && isLeft) ||
            (shotTarget == FingerGunTarget.RIGHT && !isLeft) ||
            (shotTarget == FingerGunTarget.BOTH)
        return if (hit) Color(0xFFFF6B57) else primaryColor
    }

    fun drawMiniEye(ex: Int, isLeft: Boolean) {
        val col = resolveEyeColor(isLeft)
        val shotHit = (resolved.shotTarget == FingerGunTarget.LEFT && isLeft) ||
            (resolved.shotTarget == FingerGunTarget.RIGHT && !isLeft) ||
            (resolved.shotTarget == FingerGunTarget.BOTH)

        val prim = when {
            shotHit -> EyePrimitive.X_DAMAGED
            composed != null -> if (isLeft) composed.leftEye else composed.rightEye
            expr == AvatarFaceExpression.SLEEPY || expr == AvatarFaceExpression.DROWSY -> EyePrimitive.SLEEPY
            expr == AvatarFaceExpression.COOL -> EyePrimitive.SHADES
            expr == AvatarFaceExpression.HAPPY || expr == AvatarFaceExpression.SHY_BLUSH || expr == AvatarFaceExpression.GESTURE_HEART ->
                if (expr == AvatarFaceExpression.GESTURE_HEART) EyePrimitive.HEART else EyePrimitive.HAPPY_ARC
            expr == AvatarFaceExpression.STARSTRUCK || expr == AvatarFaceExpression.GESTURE_SPARKLE -> EyePrimitive.STAR
            expr == AvatarFaceExpression.WINK -> if (isLeft) EyePrimitive.NORMAL else EyePrimitive.WINK
            expr == AvatarFaceExpression.GRUMPY -> EyePrimitive.ANGRY_SLANT
            expr == AvatarFaceExpression.EMPATHETIC -> EyePrimitive.SAD_DROOP
            expr == AvatarFaceExpression.CURIOUS -> if (isLeft) EyePrimitive.CURIOUS_RAISED else EyePrimitive.NORMAL
            expr == AvatarFaceExpression.SURPRISED || expr == AvatarFaceExpression.NERVOUS_AIM -> EyePrimitive.WIDE
            expr == AvatarFaceExpression.GLITCH_ERROR || expr == AvatarFaceExpression.GESTURE_CROSS -> EyePrimitive.X_DAMAGED
            else -> EyePrimitive.NORMAL
        }

        if (blinkClosed && prim.allowsNaturalBlink() && !shotHit) {
            drawRect(ex, eyeY + 2, 4, 1, col)
            return
        }

        when (prim) {
            EyePrimitive.SLEEPY -> drawRect(ex, eyeY + 3, 4, 1, col.copy(alpha = 0.7f))
            EyePrimitive.WINK -> {
                if (isLeft) {
                    drawPx(ex + 1, eyeY + 1, col); drawPx(ex + 2, eyeY + 2, col); drawPx(ex + 1, eyeY + 3, col)
                } else {
                    drawPx(ex + 2, eyeY + 1, col); drawPx(ex + 1, eyeY + 2, col); drawPx(ex + 2, eyeY + 3, col)
                }
            }
            EyePrimitive.HAPPY_ARC -> {
                drawPx(ex, eyeY + 2, col); drawPx(ex + 1, eyeY + 1, col); drawPx(ex + 2, eyeY + 1, col); drawPx(ex + 3, eyeY + 2, col)
            }
            EyePrimitive.HEART -> {
                val hc = blushColor
                drawPx(ex, eyeY + 1, hc); drawPx(ex + 2, eyeY + 1, hc)
                drawRect(ex, eyeY + 2, 3, 1, hc); drawPx(ex + 1, eyeY + 3, hc)
            }
            EyePrimitive.STAR -> {
                drawPx(ex + 1, eyeY, secondaryColor); drawRect(ex, eyeY + 1, 3, 1, col); drawPx(ex + 1, eyeY + 2, col)
            }
            EyePrimitive.SHADES -> {
                drawRect(ex, eyeY + 1, 4, 2, col)
                drawRect(ex + 1, eyeY + 2, 2, 1, Color(0xFF1A241A))
            }
            EyePrimitive.X_DAMAGED -> {
                val flashCol = if (shotHit && ((animTimeMs / 160L) % 2L == 0L)) secondaryColor else col
                drawPx(ex, eyeY + 1, flashCol); drawPx(ex + 2, eyeY + 1, flashCol)
                drawPx(ex + 1, eyeY + 2, flashCol)
                drawPx(ex, eyeY + 3, flashCol); drawPx(ex + 2, eyeY + 3, flashCol)
            }
            EyePrimitive.ANGRY_SLANT -> {
                drawRect(ex, eyeY + 2, 4, 2, col)
                if (isLeft) drawPx(ex + 3, eyeY + 1, col) else drawPx(ex, eyeY + 1, col)
            }
            EyePrimitive.SAD_DROOP -> {
                drawRect(ex, eyeY + 2, 4, 2, col)
                if (isLeft) drawPx(ex, eyeY + 1, col) else drawPx(ex + 3, eyeY + 1, col)
            }
            EyePrimitive.CURIOUS_RAISED -> {
                drawRect(ex, eyeY, 4, 3, col)
                drawPx(ex + 1, eyeY + 1, secondaryColor)
            }
            EyePrimitive.LOOK_LEFT -> {
                drawRect(ex, eyeY + 1, 4, 3, col)
                drawPx(ex, eyeY + 2, Color.Black)
            }
            EyePrimitive.LOOK_RIGHT -> {
                drawRect(ex, eyeY + 1, 4, 3, col)
                drawPx(ex + 3, eyeY + 2, Color.Black)
            }
            EyePrimitive.WIDE, EyePrimitive.SQUINT, EyePrimitive.SPIRAL, EyePrimitive.NORMAL -> {
                val h = if (prim == EyePrimitive.SQUINT) 2 else if (prim == EyePrimitive.WIDE) 4 else 3
                val oy = if (prim == EyePrimitive.SQUINT) eyeY + 2 else eyeY + 1
                drawRect(ex, oy, 4, h, col)
                drawPx(ex + 1, oy, secondaryColor)
            }
        }
    }

    drawMiniEye(leftEyeX, isLeft = true)
    drawMiniEye(rightEyeX, isLeft = false)

    // Shades bridge bar
    if ((composed == null && expr == AvatarFaceExpression.COOL) ||
        (composed != null && composed.leftEye == EyePrimitive.SHADES && composed.rightEye == EyePrimitive.SHADES)
    ) {
        drawRect(leftEyeX + 4, eyeY + 1, (rightEyeX - leftEyeX - 4).coerceAtLeast(1), 1, primaryColor)
    }

    // Cheek blush pixels
    if (resolved.showHeartBlush && !forceSleepy) {
        drawRect(sx + 1, sy + 6, 2, 1, blushColor.copy(alpha = 0.85f))
        drawRect(sx + 15, sy + 6, 2, 1, blushColor.copy(alpha = 0.85f))
    }

    // Mouth with real-time 24 kHz TTS lip-sync!
    val mx = sx + 6 + facingDx / 2
    val my = sy + 8
    val mouthColor = if (resolved.expression == AvatarFaceExpression.LOW_BATTERY) primaryColor.copy(alpha = 0.6f) else primaryColor
    when {
        resolved.isSpeaking && !forceSleepy -> when (resolved.mouthShape) {
            MouthShape.WIDE_OPEN -> {
                drawRect(mx + 1, my, 4, 2, mouthColor)
                drawRect(mx + 2, my + 1, 2, 1, secondaryColor)
            }
            MouthShape.MEDIUM_OPEN, MouthShape.HAPPY_TALK -> drawRect(mx + 1, my + 1, 4, 1, mouthColor)
            MouthShape.SMALL_OVAL -> drawRect(mx + 2, my, 2, 2, mouthColor)
            MouthShape.CLOSED -> drawRect(mx + 1, my + 1, 4, 1, mouthColor)
        }
        deskActivity == RoomActivityKind.EAT_SNACK ||
            deskActivity == RoomActivityKind.DRINK_WATER ||
            deskActivity == RoomActivityKind.DRINK_COFFEE -> {
            if (((animTimeMs / 280L) % 2L) == 0L) {
                drawRect(mx + 2, my, 2, 2, mouthColor)
            } else {
                drawRect(mx + 1, my + 1, 4, 1, mouthColor)
            }
        }
        composed?.mouth == MouthPrimitive.BIG_GRIN || expr == AvatarFaceExpression.HAPPY -> {
            drawPx(mx, my, mouthColor); drawRect(mx + 1, my + 1, 4, 1, mouthColor); drawPx(mx + 5, my, mouthColor)
        }
        composed?.mouth == MouthPrimitive.OPEN_O || expr == AvatarFaceExpression.SURPRISED -> {
            drawRect(mx + 2, my, 2, 2, mouthColor)
        }
        composed?.mouth == MouthPrimitive.FROWN || expr == AvatarFaceExpression.GRUMPY -> {
            drawPx(mx, my + 1, mouthColor); drawRect(mx + 1, my, 4, 1, mouthColor); drawPx(mx + 5, my + 1, mouthColor)
        }
        else -> {
            drawRect(mx + 1, my + 1, 4, 1, mouthColor)
        }
    }

    // Mini spark effect cue (`?` / `!`) on upper screen corner
    if (!forceSleepy && (resolved.showQuestionSpark || resolved.showStartleSpark)) {
        drawPx(sx + 16, sy + 1, accentColor)
        drawPx(sx + 16, sy + 3, secondaryColor)
    }
}
