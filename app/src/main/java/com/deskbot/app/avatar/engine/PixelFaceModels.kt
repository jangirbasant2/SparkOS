package com.deskbot.app.avatar.engine

import com.deskbot.app.social.CompanionMood
import com.deskbot.app.social.PresenceState
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.voice.VoiceState
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Distinct expressive pixel-art face states supported in Phase 5.
 */
enum class AvatarFaceExpression(val displayLabel: String) {
    IDLE("IDLE"),
    HAPPY("HAPPY"),
    EMPATHETIC("CALM"),
    SURPRISED("SURPRISED"),
    PLAYFUL("PLAYFUL"),
    FOCUSED("THINKING"),
    LISTENING("LISTENING"),
    SLEEPY("SLEEPY"),
    GESTURE_HEART("HEART"),
    GESTURE_SPARKLE("SPARKLE"),
    GESTURE_CROSS("CROSS");

    companion object {
        fun fromNameOrAlias(raw: String): AvatarFaceExpression? {
            val norm = raw.trim().uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when {
                norm in setOf("IDLE", "NEUTRAL", "NORMAL", "DEFAULT") -> IDLE
                norm in setOf("HAPPY", "CHEERFUL", "SMILE", "SMILING", "EXCITED") -> HAPPY
                norm in setOf("EMPATHETIC", "CALM", "WARM", "SAD", "COMFORT") -> EMPATHETIC
                norm in setOf("SURPRISED", "STARTLED", "SHOCKED", "WOW") -> SURPRISED
                norm in setOf("PLAYFUL", "MOCK_ANNOYED", "SMIRK", "CHEEKY", "WINK") -> PLAYFUL
                norm in setOf("FOCUSED", "THINKING", "CURIOUS", "SCANNING", "BUSY") -> FOCUSED
                norm in setOf("LISTENING", "ATTENTIVE", "HEARING") -> LISTENING
                norm in setOf("SLEEPY", "DROWSY", "SLEEP", "TIRED", "ZZZ") -> SLEEPY
                norm in setOf("GESTURE_HEART", "HEART", "LOVE") -> GESTURE_HEART
                norm in setOf("GESTURE_SPARKLE", "SPARKLE", "THUMBS_UP", "THUMBSUP", "OK", "PEACE") -> GESTURE_SPARKLE
                norm in setOf("GESTURE_CROSS", "CROSS", "NO", "X") -> GESTURE_CROSS
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

/**
 * 5 discrete mouth animation buckets synced to live 24 kHz TTS amplitude.
 */
enum class MouthShape {
    CLOSED,
    SMALL_OVAL,
    MEDIUM_OPEN,
    WIDE_OPEN,
    HAPPY_TALK
}

/**
 * 16x16 virtual stamp matrix (`256` integer color indices):
 * `0` = transparent, `1` = primary palette color, `2` = crisp white highlight, `3` = accent/heart/blush,
 * `4` = pupil cutout slot shifted dynamically by gaze offsets inside standard eyes.
 */
data class PixelStamp16x16(
    val cells: List<Int> = List(CELL_COUNT) { CELL_EMPTY }
) {
    init {
        require(cells.size == CELL_COUNT) { "Expected $CELL_COUNT cells, got ${cells.size}" }
    }

    operator fun get(x: Int, y: Int): Int {
        if (x !in 0 until GRID_DIM || y !in 0 until GRID_DIM) return CELL_EMPTY
        return cells[y * GRID_DIM + x]
    }

    fun withPixel(x: Int, y: Int, value: Int): PixelStamp16x16 {
        if (x !in 0 until GRID_DIM || y !in 0 until GRID_DIM) return this
        val next = cells.toMutableList()
        next[y * GRID_DIM + x] = value
        return PixelStamp16x16(next)
    }

    fun mirroredHorizontally(): PixelStamp16x16 {
        val next = MutableList(CELL_COUNT) { CELL_EMPTY }
        for (y in 0 until GRID_DIM) {
            for (x in 0 until GRID_DIM) {
                next[y * GRID_DIM + (GRID_DIM - 1 - x)] = this[x, y]
            }
        }
        return PixelStamp16x16(next)
    }

    fun toJsonArray(): JSONArray {
        val arr = JSONArray()
        for (cell in cells) arr.put(cell)
        return arr
    }

    companion object {
        const val GRID_DIM = 16
        const val CELL_COUNT = GRID_DIM * GRID_DIM

        const val CELL_EMPTY = 0
        const val CELL_PRIMARY = 1
        const val CELL_HIGHLIGHT = 2
        const val CELL_ACCENT = 3
        const val CELL_PUPIL = 4

        fun empty(): PixelStamp16x16 = PixelStamp16x16()

        fun fromJsonArray(arr: JSONArray?): PixelStamp16x16? {
            if (arr == null || arr.length() != CELL_COUNT) return null
            val list = ArrayList<Int>(CELL_COUNT)
            for (i in 0 until CELL_COUNT) {
                list.add(arr.optInt(i, CELL_EMPTY).coerceIn(0, 4))
            }
            return PixelStamp16x16(list)
        }
    }
}

/**
 * Persisted user-drawn Studio stamp pack overriding Eyes and/or Mouth cleanly on the 64x36 grid.
 */
data class CustomPixelPack(
    val enabled: Boolean = false,
    val useSymmetryForEyes: Boolean = true,
    val leftEye: PixelStamp16x16 = PixelSprites.defaultCustomEyeLeft,
    val rightEye: PixelStamp16x16 = PixelSprites.defaultCustomEyeRight,
    val mouth: PixelStamp16x16 = PixelSprites.defaultCustomMouth
)

/**
 * Snapshot of live vision, social, and voice signals consumed by [AvatarStateResolver].
 */
data class AvatarSensorInputs(
    val nowMs: Long,
    val hasActiveTarget: Boolean,
    val targetOffsetX: Float,
    val targetOffsetY: Float,
    val sustainedEmotion: EmotionKind,
    val activeGestureLabel: String?,
    val presenceState: PresenceState,
    val absenceDurationMs: Long,
    val lastSocialEvent: String?,
    val lastSuddenEventAtMs: Long,
    val lastSuddenMood: CompanionMood?,
    val voiceState: VoiceState,
    val ttsAudioLevel: Float,
    val micAudioLevel: Float,
    val isExecutingToolOrGesture: Boolean,
    val overrideExpression: AvatarFaceExpression?
)

/**
 * Complete resolved animation frame data fed into the 60 FPS [PixelFaceCanvas].
 */
data class AvatarResolvedState(
    val expression: AvatarFaceExpression = AvatarFaceExpression.IDLE,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val eyeShiftGridX: Int = 0,
    val eyeShiftGridY: Int = 0,
    val pupilShiftGridX: Int = 0,
    val pupilShiftGridY: Int = 0,
    val mouthShape: MouthShape = MouthShape.CLOSED,
    val isSpeaking: Boolean = false,
    val isListening: Boolean = false,
    val showZzzParticles: Boolean = false,
    val showStartleSpark: Boolean = false,
    val showSparkleOverlay: Boolean = false,
    val showHeartBlush: Boolean = false,
    val equalizerBars: List<Float> = List(EQUALIZER_BAR_COUNT) { 0f }
) {
    companion object {
        const val EQUALIZER_BAR_COUNT = 12
    }
}

/**
 * Pure spring-smoothed gaze & autonomous blinking / idle animator state machine.
 */
class PixelGazeInterpolator {
    var currentX: Float = 0f
        private set
    var currentY: Float = 0f
        private set

    private var blinkProgress: Float = 0f // 0 = open, 1 = fully closed
    private var nextBlinkAtMs: Long = 3_400L
    private var blinkStartMs: Long = 0L
    private var doubleBlinkPending: Boolean = false

    fun stepGaze(targetX: Float, targetY: Float, dtSec: Float): Pair<Float, Float> {
        val alpha = (dtSec * 8.5f).coerceIn(0.05f, 0.45f)
        currentX += (targetX.coerceIn(-1f, 1f) - currentX) * alpha
        currentY += (targetY.coerceIn(-1f, 1f) - currentY) * alpha
        if (abs(currentX) < 0.002f && targetX == 0f) currentX = 0f
        if (abs(currentY) < 0.002f && targetY == 0f) currentY = 0f
        return currentX to currentY
    }

    fun stepBlink(nowMs: Long, pseudoRand: Long): Float {
        if (nowMs >= nextBlinkAtMs && blinkStartMs == 0L) {
            blinkStartMs = nowMs
            if (!doubleBlinkPending && (pseudoRand % 5L == 0L)) {
                doubleBlinkPending = true
            }
        }
        if (blinkStartMs > 0L) {
            val elapsed = nowMs - blinkStartMs
            when {
                elapsed < 75L -> blinkProgress = (elapsed / 75f).coerceIn(0f, 1f)
                elapsed < 155L -> blinkProgress = (1f - ((elapsed - 75L) / 80f)).coerceIn(0f, 1f)
                else -> {
                    blinkProgress = 0f
                    blinkStartMs = 0L
                    if (doubleBlinkPending) {
                        doubleBlinkPending = false
                        nextBlinkAtMs = nowMs + 160L
                    } else {
                        val extraJitter = (abs(pseudoRand * 1103515245L) % 2_800L)
                        nextBlinkAtMs = nowMs + 3_100L + extraJitter
                    }
                }
            }
        }
        return blinkProgress
    }
}

/**
 * Pure, deterministic resolver translating Phase 1–4.5 telemetry into Phase 5 pixel-art frames.
 */
object AvatarStateResolver {
    const val SUDDEN_JUMP_DURATION_MS = 400L
    const val AWAY_SLEEP_THRESHOLD_MS = 20_000L

    fun resolve(
        inputs: AvatarSensorInputs,
        smoothedGazeX: Float = inputs.targetOffsetX,
        smoothedGazeY: Float = inputs.targetOffsetY
    ): AvatarResolvedState {
        val expression = resolveExpression(inputs)
        val (effectiveGazeX, effectiveGazeY) = resolveEffectiveGaze(inputs, expression, smoothedGazeX, smoothedGazeY)

        // Note: camera pixel offsets follow screen coordinates (-1 left .. +1 right, -1 top .. +1 bottom).
        // Shift whole eyes gently (max +-3 grid cells) & internal glint slightly more (max +-4 cells).
        val eyeShiftX = (effectiveGazeX * 3.0f).roundToInt().coerceIn(-3, 3)
        val eyeShiftY = (effectiveGazeY * 2.0f).roundToInt().coerceIn(-2, 2)
        val pupilShiftX = (effectiveGazeX * 4.0f).roundToInt().coerceIn(-4, 4)
        val pupilShiftY = (effectiveGazeY * 2.5f).roundToInt().coerceIn(-2, 2)

        val isSpeaking = inputs.voiceState == VoiceState.SPEAKING
        val isListening = inputs.voiceState == VoiceState.LISTENING
        val isCheerful = expression == AvatarFaceExpression.HAPPY ||
            expression == AvatarFaceExpression.GESTURE_HEART ||
            expression == AvatarFaceExpression.GESTURE_SPARKLE

        val mouthShape = mapAudioRmsToMouthShape(
            rms = inputs.ttsAudioLevel,
            isSpeaking = isSpeaking,
            isCheerful = isCheerful
        )

        val showZzz = expression == AvatarFaceExpression.SLEEPY &&
            (inputs.overrideExpression == AvatarFaceExpression.SLEEPY ||
                inputs.absenceDurationMs >= AWAY_SLEEP_THRESHOLD_MS ||
                inputs.sustainedEmotion == EmotionKind.DROWSY)

        val isSuddenJumpWindow = inputs.lastSocialEvent == "SUDDEN_APPEARANCE" &&
            inputs.lastSuddenEventAtMs > 0L &&
            (inputs.nowMs - inputs.lastSuddenEventAtMs) in 0L..SUDDEN_JUMP_DURATION_MS

        val showSpark = expression == AvatarFaceExpression.SURPRISED &&
            (isSuddenJumpWindow || inputs.overrideExpression == AvatarFaceExpression.SURPRISED)

        val showSparkle = expression == AvatarFaceExpression.GESTURE_SPARKLE ||
            expression == AvatarFaceExpression.HAPPY

        val showHeartBlush = expression == AvatarFaceExpression.GESTURE_HEART ||
            expression == AvatarFaceExpression.HAPPY

        val eqBars = buildEqualizerBars(
            micLevel = inputs.micAudioLevel,
            isListening = isListening || expression == AvatarFaceExpression.LISTENING,
            nowMs = inputs.nowMs
        )

        return AvatarResolvedState(
            expression = expression,
            gazeX = effectiveGazeX,
            gazeY = effectiveGazeY,
            eyeShiftGridX = eyeShiftX,
            eyeShiftGridY = eyeShiftY,
            pupilShiftGridX = pupilShiftX,
            pupilShiftGridY = pupilShiftY,
            mouthShape = mouthShape,
            isSpeaking = isSpeaking,
            isListening = isListening,
            showZzzParticles = showZzz,
            showStartleSpark = showSpark,
            showSparkleOverlay = showSparkle,
            showHeartBlush = showHeartBlush,
            equalizerBars = eqBars
        )
    }

    fun resolveExpression(inputs: AvatarSensorInputs): AvatarFaceExpression {
        // 1. Explicit voice or Studio expression preview override
        inputs.overrideExpression?.let { return it }

        // 2. Active hand gesture reaction priority
        val gestureUpper = inputs.activeGestureLabel.orEmpty().trim().uppercase()
        when (gestureUpper) {
            "HEART" -> return AvatarFaceExpression.GESTURE_HEART
            "THUMBS UP", "THUMBS_UP", "OK", "PEACE" -> return AvatarFaceExpression.GESTURE_SPARKLE
            "CROSS" -> return AvatarFaceExpression.GESTURE_CROSS
        }

        // 3. Sudden pop-in reaction: crisp 400ms startled jump, then playful or cheerful mood
        val sinceSudden = if (inputs.lastSuddenEventAtMs > 0L) inputs.nowMs - inputs.lastSuddenEventAtMs else Long.MAX_VALUE
        if (inputs.lastSocialEvent == "SUDDEN_APPEARANCE" && sinceSudden in 0L..1_800L) {
            if (sinceSudden <= SUDDEN_JUMP_DURATION_MS) {
                return AvatarFaceExpression.SURPRISED
            }
            return when (inputs.lastSuddenMood) {
                CompanionMood.MOCK_ANNOYED, CompanionMood.PLAYFULLY_STARTLED -> AvatarFaceExpression.PLAYFUL
                CompanionMood.HAPPY_SURPRISED, CompanionMood.AMUSED, null -> AvatarFaceExpression.HAPPY
            }
        }

        // 4. Active voice connecting / tool call / unknown-gesture question focus
        if (inputs.isExecutingToolOrGesture || inputs.voiceState == VoiceState.CONNECTING) {
            return AvatarFaceExpression.FOCUSED
        }

        // 5. Absent / Away -> searching first, then SLEEPY after 20+s away
        if (!inputs.hasActiveTarget &&
            (inputs.presenceState == PresenceState.ABSENT_CALLED || inputs.presenceState == PresenceState.AWAY_QUIET)
        ) {
            return if (inputs.absenceDurationMs >= AWAY_SLEEP_THRESHOLD_MS) {
                AvatarFaceExpression.SLEEPY
            } else {
                AvatarFaceExpression.IDLE
            }
        }

        // 6. User FACS emotion empathy mapping
        when (inputs.sustainedEmotion) {
            EmotionKind.HAPPY -> return AvatarFaceExpression.HAPPY
            EmotionKind.ANGRY, EmotionKind.SAD -> return AvatarFaceExpression.EMPATHETIC
            EmotionKind.SURPRISED -> return AvatarFaceExpression.SURPRISED
            EmotionKind.DROWSY -> return AvatarFaceExpression.SLEEPY
            EmotionKind.FOCUSED -> return AvatarFaceExpression.FOCUSED
            EmotionKind.NEUTRAL -> Unit
        }

        // 7. Voice listening attentive state vs calm idle
        return if (inputs.voiceState == VoiceState.LISTENING) {
            AvatarFaceExpression.LISTENING
        } else {
            AvatarFaceExpression.IDLE
        }
    }

    private fun resolveEffectiveGaze(
        inputs: AvatarSensorInputs,
        expression: AvatarFaceExpression,
        smoothedGazeX: Float,
        smoothedGazeY: Float
    ): Pair<Float, Float> {
        // Searching side-to-side glance when user recently walked out of frame (< 20s away)
        if (!inputs.hasActiveTarget && expression != AvatarFaceExpression.SLEEPY &&
            (inputs.presenceState == PresenceState.BRIEF_ABSENCE ||
                inputs.presenceState == PresenceState.ABSENT_CALLED ||
                inputs.presenceState == PresenceState.AWAY_QUIET)
        ) {
            val scan = sin(inputs.nowMs / 700.0).toFloat() * 0.72f
            return scan to -0.15f
        }
        return smoothedGazeX.coerceIn(-1f, 1f) to smoothedGazeY.coerceIn(-1f, 1f)
    }

    /**
     * Maps normalized 24 kHz TTS PCM loudness in [0, 1] into 5 crisp animated mouth buckets.
     */
    fun mapAudioRmsToMouthShape(
        rms: Float,
        isSpeaking: Boolean,
        isCheerful: Boolean
    ): MouthShape {
        if (!isSpeaking) return MouthShape.CLOSED
        val level = rms.coerceIn(0f, 1f)
        return when {
            level < 0.04f -> MouthShape.CLOSED
            level < 0.14f -> MouthShape.SMALL_OVAL
            level < 0.28f -> if (isCheerful) MouthShape.HAPPY_TALK else MouthShape.MEDIUM_OPEN
            else -> MouthShape.WIDE_OPEN
        }
    }

    private fun buildEqualizerBars(micLevel: Float, isListening: Boolean, nowMs: Long): List<Float> {
        if (!isListening) return List(AvatarResolvedState.EQUALIZER_BAR_COUNT) { 0f }
        val base = micLevel.coerceIn(0.08f, 1f)
        return List(AvatarResolvedState.EQUALIZER_BAR_COUNT) { idx ->
            val phase = idx * 0.75 + nowMs / 130.0
            val wave = ((sin(phase) + 1.0) * 0.5).toFloat()
            val centerWeight = 1f - (abs(idx - (AvatarResolvedState.EQUALIZER_BAR_COUNT - 1) * 0.5f) / 7f)
            (base * (0.35f + 0.65f * wave) * centerWeight.coerceIn(0.35f, 1f)).coerceIn(0.08f, 1f)
        }
    }
}
