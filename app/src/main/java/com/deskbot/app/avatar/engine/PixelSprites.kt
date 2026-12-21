package com.deskbot.app.avatar.engine

import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_ACCENT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_EMPTY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_HIGHLIGHT
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PRIMARY
import com.deskbot.app.avatar.engine.PixelStamp16x16.Companion.CELL_PUPIL

/**
 * Handcrafted 16x16 pixel-art eye and mouth stamp library for the 64x36 companion grid.
 *
 * Character legend:
 * - `.` = empty (`0`)
 * - `#` = primary palette color (`1`)
 * - `W` = white highlight/catchlight (`2`)
 * - `A` = accent tint (`3`: heart fill / blush / sparkle)
 * - `P` = dynamic pupil anchor slot (`4`: moves smoothly with gazeX/gazeY)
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
                        else -> CELL_EMPTY
                    }
                )
            }
        }
        return PixelStamp16x16(cells)
    }

    // ---- Standard Open Robot Eye (16x16) with gaze-driven white catchlights ----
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

    // Wide surprised eye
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

    // Softened empathetic calm eye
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

    // Happy cheerful curved `^` eye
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

    // Playful squinty eye (left open smirk, right wink)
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

    // Focused / Thinking narrowed visor eye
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

    // Attentive wider Listening eye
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

    // Relaxed closed Sleepy U-arc eye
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

    // Heart gesture eyes (bright glowing heart fill with crisp highlight glint)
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

    // Cross gesture eyes (`X X`)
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

    // ---- 16x16 Mouth Stamps (active mouth drawn in middle/lower portion of box) ----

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

    val defaultCustomEyeLeft: PixelStamp16x16 = eyeIdle
    val defaultCustomEyeRight: PixelStamp16x16 = eyeIdle
    val defaultCustomMouth: PixelStamp16x16 = mouthClosedIdle

    fun eyesForExpression(expression: AvatarFaceExpression): Pair<PixelStamp16x16, PixelStamp16x16> {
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
        }
    }

    fun mouthForState(expression: AvatarFaceExpression, mouthShape: MouthShape): PixelStamp16x16 {
        return when (mouthShape) {
            MouthShape.SMALL_OVAL -> mouthSmallOval
            MouthShape.MEDIUM_OPEN -> mouthMediumOpen
            MouthShape.WIDE_OPEN -> mouthWideOpen
            MouthShape.HAPPY_TALK -> mouthHappyTalk
            MouthShape.CLOSED -> when (expression) {
                AvatarFaceExpression.HAPPY,
                AvatarFaceExpression.GESTURE_HEART,
                AvatarFaceExpression.GESTURE_SPARKLE -> mouthHappySmile
                AvatarFaceExpression.EMPATHETIC -> mouthEmpathetic
                AvatarFaceExpression.SURPRISED,
                AvatarFaceExpression.GESTURE_CROSS -> mouthSurprisedO
                AvatarFaceExpression.PLAYFUL -> mouthPlayfulSmirk
                AvatarFaceExpression.FOCUSED -> mouthFocusedLine
                AvatarFaceExpression.SLEEPY -> mouthSleepyFlat
                AvatarFaceExpression.IDLE,
                AvatarFaceExpression.LISTENING -> mouthClosedIdle
            }
        }
    }
}
