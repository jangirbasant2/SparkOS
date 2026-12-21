package com.deskbot.app.avatar.engine

import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_ACCENT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_EMPTY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_HIGHLIGHT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PRIMARY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PUPIL
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_SHADED_LENS

/**
 * Handcrafted 16x16 pixel-art eye and mouth stamp library for the 64x36 companion grid.
 *
 * Character legend:
 * - `.` = empty (`0`)
 * - `#` = primary palette color (`1`)
 * - `W` = white highlight/catchlight (`2`)
 * - `A` = accent tint (`3`: blush / tongue / glint)
 * - `P` = dynamic pupil anchor slot (`4`)
 * - `S` = dark shaded lens tint (`5` for COOL sunglasses)
 */
object PixelSprites {

    fun parse16x16(rows: List<String>): PixelStamp16x16 {
        require(rows.size == 16) { "Expected 16 rows, got ${rows.size}" }
        val cells = ArrayList<Int>(256)
        for (row in rows) {
            require(row.length == 16) { "Expected 16 chars in row '$row', got ${row.length}" }
            for (ch in row) {
                cells.add(
                    when (ch) {
                        '#' -> CELL_PRIMARY
                        'W' -> CELL_HIGHLIGHT
                        'A' -> CELL_ACCENT
                        'P' -> CELL_PUPIL
                        'S' -> CELL_SHADED_LENS
                        else -> CELL_EMPTY
                    }
                )
            }
        }
        return PixelStamp16x16(cells)
    }

    // ---- Existing Expressive Eyes ----

    val eyeIdle: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "..############..",
            ".##############.",
            ".##############.",
            "################",
            "#####PPPPPP#####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "#####PPPPPP#####",
            "################",
            ".##############.",
            ".##############.",
            "..############..",
            "................"
        )
    )

    val eyeSurprised: PixelStamp16x16 = parse16x16(
        listOf(
            "..############..",
            ".##############.",
            "################",
            "######WWWW######",
            "#####WWPPPP#####",
            "####WWPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "#####PPPPPP#####",
            "######PPPP######",
            "################",
            ".##############.",
            "..############..",
            "................"
        )
    )

    val eyeEmpathetic: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".....#########..",
            "..############..",
            ".##############.",
            ".###WWPPPPPP###.",
            "###WWPPPPPPPP###",
            "###PPPPPPPPPP###",
            "####PPPPPPPP####",
            "################",
            ".##############.",
            "..############..",
            "................",
            "................",
            "................"
        )
    )

    val eyeHappy: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "......####......",
            "....########....",
            "...##########...",
            "..####....####..",
            ".####......####.",
            "####........####",
            "###..........###",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyePlayfulOpen: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "################",
            "################",
            "###WWPPPPPP#####",
            "###PPPPPPPP#####",
            "################",
            "################",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyePlayfulWink: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "....###.........",
            "......####......",
            "........####....",
            "..........###...",
            "........####....",
            "......####......",
            "....###.........",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyeFocused: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "..############..",
            ".##############.",
            "#####PPPPPP#####",
            "####PPPPPPPP####",
            "#####PPPPPP#####",
            ".##############.",
            "..############..",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyeListening: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            ".##############.",
            "################",
            "################",
            "####WWWWPPPP####",
            "####WWPPPPPP####",
            "###PPPPPPPPPP###",
            "###PPPPPPPPPP###",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "################",
            "################",
            ".##############.",
            "................",
            "................",
            "................"
        )
    )

    val eyeSleepy: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            ".###........###.",
            ".####......####.",
            "..####....####..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyeHeart: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "..####....####..",
            ".##WW##..######.",
            "###WW##########.",
            "################",
            "################",
            ".##############.",
            "..############..",
            "...##########...",
            "....########....",
            ".....######.....",
            "......####......",
            ".......##.......",
            "................",
            "................",
            "................"
        )
    )

    val eyeCross: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            ".###........###.",
            ".####......####.",
            "..####....####..",
            "...####..####...",
            "....########....",
            ".....######.....",
            ".....######.....",
            "....########....",
            "...####..####...",
            "..####....####..",
            ".####......####.",
            ".###........###.",
            "................",
            "................",
            "................"
        )
    )

    // ---- 10 New Phase 5.1 Pixel Eyes ----

    // 1. CURIOUS: raised arched left brow + alert eye vs lower quizzical right eye
    val eyeCuriousRaised: PixelStamp16x16 = parse16x16(
        listOf(
            "...########.....",
            "..##########....",
            "................",
            "..############..",
            ".##############.",
            "#####WWPPPP#####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "####PPPPPPPP####",
            "#####PPPPPP#####",
            "################",
            ".##############.",
            "..############..",
            "................",
            "................",
            "................"
        )
    )

    val eyeCuriousSquint: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "...##########...",
            "..############..",
            ".####WWPPPP####.",
            ".####PPPPPP####.",
            "..############..",
            "...##########...",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // 2. STARSTRUCK: bold glowing 4/5-point pixel star
    val eyeStarstruck: PixelStamp16x16 = parse16x16(
        listOf(
            ".......##.......",
            ".......##.......",
            "......####......",
            "......####......",
            ".##############.",
            "..############..",
            "...###WWWW###...",
            "....#WW####.....",
            "....########....",
            "...#####.####...",
            "..####....####..",
            ".###........###.",
            ".#............#.",
            "................",
            "................",
            "................"
        )
    )

    // 3. COOL: Sleek pixel sunglasses frame + dark shaded lens + white diagonal glint
    val eyeCoolShadesLeft: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "################",
            "################",
            "##WWSSSSSSSSSS##",
            "##WWWSSSSSSSSS##",
            "##SWWWSSSSSSSS##",
            "##SSWWWSSSSSSS##",
            ".##SSWWSSSSSS##.",
            ".##SSSSSSSSSS##.",
            "..##SSSSSSSS##..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................"
        )
    )

    // 4. GRUMPY: Angled furrowed brow (\ on left eye, mirrored / on right eye)
    val eyeGrumpyLeft: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "###.............",
            "######..........",
            ".########.......",
            ".###########....",
            "..#############.",
            "...###WWPPPP###.",
            "...####PPPPPP##.",
            "...############.",
            "....##########..",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // 5. DROWSY: Heavy half-lidded tired eye
    val eyeDrowsyHalf: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "################",
            ".##############.",
            ".####PPPPPP####.",
            "..###PPPPPP###..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // 6. LOW_BATTERY: Dimmed droopy lower-lidded tired eyes
    val eyeLowBattery: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "..############..",
            ".##############.",
            "..####PPPP####..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // 7. GLITCH_ERROR: `@ @` / alternating glitch bars rendered cleanly on pixel grid
    val eyeGlitchAt: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "...##########...",
            "..############..",
            ".###........###.",
            ".##...####...##.",
            ".##..######..##.",
            ".##..##..##..##.",
            ".##..##..##..##.",
            ".##..#######.##.",
            ".###..#####.###.",
            "..###.......##..",
            "...##########...",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyeGlitchBars: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            ".#############..",
            "................",
            "...############.",
            ".###WW####......",
            "....##########..",
            "..####..........",
            ".....#########..",
            ".##########.....",
            "....##########..",
            "................",
            "..###########...",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // 8. SHOT / SHORT-CIRCUITED EYE: Squeezed shut X + damaged glitch frame + reboot half-open
    val eyeShotDamagedX: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "..###......###..",
            "..####....####..",
            "...####..####...",
            "....########....",
            ".....WW##WW.....",
            "......WWWW......",
            ".....##WW##.....",
            "....###..###....",
            "...####..####...",
            "..####....####..",
            "..###......###..",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val eyeShotSqueezed: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "...###..........",
            ".....####.......",
            ".......####.....",
            ".........WW##...",
            ".......####.....",
            ".....####.......",
            "...###..........",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // ---- Mouth Stamps (16x16 centered at bottom face) ----

    val mouthClosedIdle: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "..##........##..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthHappySmile: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            ".###........###.",
            ".####......####.",
            "..############..",
            "...##########...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthStarstruckGrin: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".##############.",
            ".##WWWWWWWWWW##.",
            "..############..",
            "...##########...",
            "....##AAAA##....",
            ".....######.....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthCuriousTilted: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "........#####...",
            ".......##...##..",
            ".......##...##..",
            "........#####...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthEmpathetic: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            ".....######.....",
            "...##########...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthSurprisedO: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".....######.....",
            "....########....",
            "...###....###...",
            "...##......##...",
            "...###....###...",
            "....########....",
            ".....######.....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthPlayfulSmirk: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "...........###..",
            ".........####...",
            "....########....",
            "..########......",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthFocusedLine: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "...##########...",
            "...##########...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthGrumpyStern: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "....########....",
            "...##########...",
            "..###......###..",
            ".###........###.",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthGlitchZigzag: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "..##....##..##..",
            ".####..####.###.",
            "....####..###...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthNervousWavy: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "....####........",
            "..###..###..###.",
            "..........###...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthSleepyFlat: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            ".....######.....",
            ".....######.....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // Voice lip-sync frames (5 shapes)
    val mouthSmallOval: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "....########....",
            "...##......##...",
            "...##......##...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthMediumOpen: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "...##########...",
            "..####....####..",
            "..##........##..",
            "..##........##..",
            "..####....####..",
            "...##########...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthWideOpen: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "..############..",
            ".###WW....WW###.",
            ".##..........##.",
            ".##..........##.",
            ".##...AAAA...##.",
            ".###.AAAAAA.###.",
            "..############..",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthHappyTalk: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".##############.",
            ".###........###.",
            "..##........##..",
            "...##..AA..##...",
            "....########....",
            ".....######.....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    // ---- Phase 5.5 Additional Eye & Mouth Primitives ----

    val eyeSpiral: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "..############..",
            ".##############.",
            ".###........###.",
            ".##..######..##.",
            ".##.##....##.##.",
            ".##.##.##.##.##.",
            ".##.##....##.##.",
            ".##..####.##.##.",
            ".###........##..",
            "..###########...",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthCatW: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "..##...##...##..",
            "..###.####.###..",
            "...####..####...",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthTongueOut: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".##############.",
            "..####AAAA####..",
            "...##AAAAAA##...",
            ".....AAAAAA.....",
            ".....AAAAAA.....",
            "......AAAA......",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthSmallDot: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "......####......",
            "......#WW#......",
            "......####......",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthYawn: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "....########....",
            "...###....###...",
            "..##........##..",
            "..##........##..",
            "..##...AA...##..",
            "..##..AAAA..##..",
            "...###AAAA###...",
            "....########....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val mouthPout: PixelStamp16x16 = parse16x16(
        listOf(
            "................",
            "................",
            "................",
            ".....######.....",
            "...##########...",
            "....##....##....",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................",
            "................"
        )
    )

    val defaultCustomEyeLeft: PixelStamp16x16 = eyeIdle
    val defaultCustomEyeRight: PixelStamp16x16 = eyeIdle
    val defaultCustomMouth: PixelStamp16x16 = mouthClosedIdle

    fun eyeForPrimitive(
        primitive: EyePrimitive,
        isRightEye: Boolean,
        animPhase: Int = 0
    ): PixelStamp16x16 = when (primitive) {
        EyePrimitive.NORMAL, EyePrimitive.LOOK_LEFT, EyePrimitive.LOOK_RIGHT -> eyeIdle
        EyePrimitive.HAPPY_ARC -> eyeHappy
        EyePrimitive.WIDE -> eyeSurprised
        EyePrimitive.SQUINT -> eyePlayfulOpen
        EyePrimitive.WINK -> if (isRightEye) eyePlayfulWink else eyePlayfulWink.mirroredHorizontally()
        EyePrimitive.ANGRY_SLANT -> if (isRightEye) eyeGrumpyLeft.mirroredHorizontally() else eyeGrumpyLeft
        EyePrimitive.SAD_DROOP -> if (isRightEye) eyeEmpathetic.mirroredHorizontally() else eyeEmpathetic
        EyePrimitive.HEART -> eyeHeart
        EyePrimitive.STAR -> eyeStarstruck
        EyePrimitive.SHADES -> if (isRightEye) eyeCoolShadesLeft.mirroredHorizontally() else eyeCoolShadesLeft
        EyePrimitive.SLEEPY -> eyeSleepy
        EyePrimitive.X_DAMAGED -> if (animPhase % 2 == 0) eyeShotDamagedX else eyeCross
        EyePrimitive.CURIOUS_RAISED -> if (isRightEye) eyeCuriousRaised.mirroredHorizontally() else eyeCuriousRaised
        EyePrimitive.SPIRAL -> if (animPhase % 2 == 0) eyeSpiral else eyeSpiral.mirroredHorizontally()
    }

    fun mouthForPrimitive(primitive: MouthPrimitive): PixelStamp16x16 = when (primitive) {
        MouthPrimitive.NEUTRAL -> mouthClosedIdle
        MouthPrimitive.SMILE -> mouthHappySmile
        MouthPrimitive.BIG_GRIN -> mouthStarstruckGrin
        MouthPrimitive.SMIRK_LEFT -> mouthPlayfulSmirk.mirroredHorizontally()
        MouthPrimitive.SMIRK_RIGHT -> mouthPlayfulSmirk
        MouthPrimitive.FROWN -> mouthGrumpyStern
        MouthPrimitive.OPEN_O -> mouthSurprisedO
        MouthPrimitive.CAT_W -> mouthCatW
        MouthPrimitive.ZIGZAG -> mouthGlitchZigzag
        MouthPrimitive.TONGUE_OUT -> mouthTongueOut
        MouthPrimitive.FLAT -> mouthSleepyFlat
        MouthPrimitive.SMALL_DOT -> mouthSmallDot
        MouthPrimitive.YAWN -> mouthYawn
        MouthPrimitive.POUT -> mouthPout
    }

    fun eyesForExpression(
        expression: AvatarFaceExpression,
        animPhase: Int = 0
    ): Pair<PixelStamp16x16, PixelStamp16x16> {
        return when (expression) {
            AvatarFaceExpression.IDLE -> eyeIdle to eyeIdle
            AvatarFaceExpression.HAPPY -> eyeHappy to eyeHappy
            AvatarFaceExpression.EMPATHETIC -> eyeEmpathetic to eyeEmpathetic.mirroredHorizontally()
            AvatarFaceExpression.SURPRISED -> eyeSurprised to eyeSurprised
            AvatarFaceExpression.PLAYFUL -> eyePlayfulOpen to eyePlayfulWink
            AvatarFaceExpression.FOCUSED -> eyeFocused to eyeFocused
            AvatarFaceExpression.LISTENING -> eyeListening to eyeListening
            AvatarFaceExpression.SLEEPY -> eyeSleepy to eyeSleepy
            AvatarFaceExpression.GESTURE_HEART -> eyeHeart to eyeHeart
            AvatarFaceExpression.GESTURE_SPARKLE -> eyeHappy to eyePlayfulWink
            AvatarFaceExpression.GESTURE_CROSS -> eyeCross to eyeCross
            AvatarFaceExpression.CURIOUS -> eyeCuriousRaised to eyeCuriousSquint
            AvatarFaceExpression.STARSTRUCK -> eyeStarstruck to eyeStarstruck
            AvatarFaceExpression.COOL -> eyeCoolShadesLeft to eyeCoolShadesLeft
            AvatarFaceExpression.SHY_BLUSH -> eyeHappy to eyeHappy
            AvatarFaceExpression.WINK -> eyeIdle to eyePlayfulWink
            AvatarFaceExpression.GRUMPY -> eyeGrumpyLeft to eyeGrumpyLeft.mirroredHorizontally()
            AvatarFaceExpression.DROWSY -> eyeDrowsyHalf to eyeDrowsyHalf
            AvatarFaceExpression.LOW_BATTERY -> eyeLowBattery to eyeLowBattery
            AvatarFaceExpression.CHARGING -> eyeSurprised to eyeSurprised
            AvatarFaceExpression.GLITCH_ERROR -> if (animPhase % 2 == 0) {
                eyeGlitchAt to eyeGlitchAt
            } else {
                eyeGlitchBars to eyeGlitchBars.mirroredHorizontally()
            }
            AvatarFaceExpression.NERVOUS_AIM -> eyeSurprised to eyeSurprised
            AvatarFaceExpression.SHOT_LEFT_EYE -> {
                val damaged = if (animPhase % 3 == 0) eyeGlitchBars else if (animPhase % 3 == 1) eyeShotDamagedX else eyeShotSqueezed
                damaged to eyeSurprised
            }
            AvatarFaceExpression.SHOT_RIGHT_EYE -> {
                val damaged = if (animPhase % 3 == 0) eyeGlitchBars else if (animPhase % 3 == 1) eyeShotDamagedX else eyeShotSqueezed.mirroredHorizontally()
                eyeSurprised to damaged
            }
            AvatarFaceExpression.SHOT_BOTH_EYES -> {
                val damaged = if (animPhase % 2 == 0) eyeShotDamagedX else eyeGlitchBars
                damaged to damaged.mirroredHorizontally()
            }
        }
    }

    fun mouthForState(
        expression: AvatarFaceExpression,
        mouthShape: MouthShape,
        animPhase: Int = 0
    ): PixelStamp16x16 {
        return when (mouthShape) {
            MouthShape.SMALL_OVAL -> mouthSmallOval
            MouthShape.MEDIUM_OPEN -> mouthMediumOpen
            MouthShape.WIDE_OPEN -> mouthWideOpen
            MouthShape.HAPPY_TALK -> mouthHappyTalk
            MouthShape.CLOSED -> when (expression) {
                AvatarFaceExpression.HAPPY,
                AvatarFaceExpression.GESTURE_HEART,
                AvatarFaceExpression.GESTURE_SPARKLE,
                AvatarFaceExpression.SHY_BLUSH,
                AvatarFaceExpression.WINK,
                AvatarFaceExpression.CHARGING -> mouthHappySmile
                AvatarFaceExpression.STARSTRUCK -> mouthStarstruckGrin
                AvatarFaceExpression.CURIOUS -> mouthCuriousTilted
                AvatarFaceExpression.COOL,
                AvatarFaceExpression.PLAYFUL -> mouthPlayfulSmirk
                AvatarFaceExpression.EMPATHETIC -> mouthEmpathetic
                AvatarFaceExpression.SURPRISED,
                AvatarFaceExpression.GESTURE_CROSS -> mouthSurprisedO
                AvatarFaceExpression.GRUMPY -> mouthGrumpyStern
                AvatarFaceExpression.FOCUSED -> mouthFocusedLine
                AvatarFaceExpression.DROWSY -> if (animPhase % 4 == 3) mouthMediumOpen else mouthSleepyFlat
                AvatarFaceExpression.LOW_BATTERY -> mouthGrumpyStern
                AvatarFaceExpression.GLITCH_ERROR,
                AvatarFaceExpression.SHOT_LEFT_EYE,
                AvatarFaceExpression.SHOT_RIGHT_EYE,
                AvatarFaceExpression.SHOT_BOTH_EYES -> mouthGlitchZigzag
                AvatarFaceExpression.NERVOUS_AIM -> mouthNervousWavy
                AvatarFaceExpression.SLEEPY -> mouthSleepyFlat
                AvatarFaceExpression.IDLE,
                AvatarFaceExpression.LISTENING -> mouthClosedIdle
            }
        }
    }
}
