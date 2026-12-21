package com.deskbot.app.avatar.engine

import com.deskbot.app.social.CompanionMood
import com.deskbot.app.social.PresenceState
import com.deskbot.app.vision.behavior.EmotionKind
import com.deskbot.app.vision.gestures.FingerGunTarget
import com.deskbot.app.voice.VoiceState
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Distinct expressive pixel-art face states supported across Phase 5 & Phase 5.2.
 */
enum class AvatarFaceExpression(val displayLabel: String) {
    IDLE("NEUTRAL"),
    HAPPY("HAPPY"),
    EMPATHETIC("EMPATHETIC"),
    SURPRISED("SURPRISED"),
    PLAYFUL("PLAYFUL"),
    FOCUSED("FOCUSED"),
    LISTENING("LISTENING"),
    SLEEPY("SLEEPING_AWAY"),
    GESTURE_HEART("GESTURE_HEART"),
    GESTURE_SPARKLE("GESTURE_THUMBS_UP"),
    GESTURE_CROSS("GESTURE_CROSS"),
    CURIOUS("CURIOUS"),
    STARSTRUCK("STARSTRUCK"),
    COOL("COOL"),
    SHY_BLUSH("SHY_BLUSH"),
    WINK("WINK"),
    GRUMPY("GRUMPY"),
    DROWSY("DROWSY"),
    LOW_BATTERY("LOW_BATTERY"),
    CHARGING("CHARGING"),
    GLITCH_ERROR("GLITCH_ERROR"),
    NERVOUS_AIM("NERVOUS_AIM"),
    SHOT_LEFT_EYE("SHOT_LEFT_EYE"),
    SHOT_RIGHT_EYE("SHOT_RIGHT_EYE"),
    SHOT_BOTH_EYES("SHOT_BOTH_EYES");

    companion object {
        fun fromNameOrAlias(raw: String): AvatarFaceExpression? {
            val norm = raw.trim().uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when (norm) {
                "IDLE", "NEUTRAL", "NORMAL", "DEFAULT" -> IDLE
                "HAPPY", "CHEERFUL", "SMILE", "SMILING", "EXCITED_SMILE" -> HAPPY
                "EMPATHETIC", "CALM", "WARM", "SAD", "COMFORT" -> EMPATHETIC
                "SURPRISED", "STARTLED", "SHOCKED", "WOW" -> SURPRISED
                "PLAYFUL", "PLAYFULLY_STARTLED", "SMIRK" -> PLAYFUL
                "FOCUSED", "THINKING", "SCANNING", "BUSY" -> FOCUSED
                "LISTENING", "ATTENTIVE", "HEARING" -> LISTENING
                "SLEEPY", "SLEEPING_AWAY", "SLEEP", "ZZZ" -> SLEEPY
                "GESTURE_HEART", "HEART", "LOVE" -> GESTURE_HEART
                "GESTURE_SPARKLE", "GESTURE_THUMBS_UP", "SPARKLE", "THUMBS_UP", "THUMBSUP" -> GESTURE_SPARKLE
                "GESTURE_CROSS", "CROSS", "NO", "X" -> GESTURE_CROSS
                "CURIOUS", "CONFUSED", "QUESTION", "QUESTIONING" -> CURIOUS
                "STARSTRUCK", "STAR_EYES", "STARS", "EXCITED", "IMPRESSED", "PEACE" -> STARSTRUCK
                "COOL", "PROUD", "SHADES", "SUNGLASSES" -> COOL
                "SHY_BLUSH", "SHY", "BLUSH", "APPRECIATIVE" -> SHY_BLUSH
                "WINK", "CHEEKY", "TEASING", "JOKING", "OK" -> WINK
                "GRUMPY", "ANNOYED", "MOCK_ANNOYED", "THUMBS_DOWN", "STERN" -> GRUMPY
                "DROWSY", "TIRED", "YAWN" -> DROWSY
                "LOW_BATTERY", "BATTERY_LOW", "WEAK" -> LOW_BATTERY
                "CHARGING", "ENERGIZED", "PLUGGED_IN" -> CHARGING
                "GLITCH_ERROR", "GLITCH", "DIZZY", "ERROR", "OFFLINE" -> GLITCH_ERROR
                "NERVOUS_AIM", "NERVOUS", "AIM", "FINGER_GUN_AIM" -> NERVOUS_AIM
                "SHOT_LEFT_EYE", "SHOT_LEFT" -> SHOT_LEFT_EYE
                "SHOT_RIGHT_EYE", "SHOT_RIGHT" -> SHOT_RIGHT_EYE
                "SHOT_BOTH_EYES", "SHOT_BOTH", "KO" -> SHOT_BOTH_EYES
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

enum class EyePrimitive {
    NORMAL,
    HAPPY_ARC,
    WIDE,
    SQUINT,
    WINK,
    ANGRY_SLANT,
    SAD_DROOP,
    HEART,
    STAR,
    SHADES,
    SLEEPY,
    X_DAMAGED,
    CURIOUS_RAISED,
    SPIRAL,
    LOOK_LEFT,
    LOOK_RIGHT;

    fun allowsNaturalBlink(): Boolean = when (this) {
        WINK, SLEEPY, SHADES, X_DAMAGED, HAPPY_ARC -> false
        else -> true
    }

    companion object {
        fun fromNameOrAlias(raw: String): EyePrimitive? {
            val norm = raw.trim().uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when (norm) {
                "NORMAL", "IDLE", "OPEN", "DEFAULT" -> NORMAL
                "HAPPY_ARC", "HAPPY", "SMILE", "ARC", "CHEEKY_ARC" -> HAPPY_ARC
                "WIDE", "SURPRISED", "SHOCKED", "BIG" -> WIDE
                "SQUINT", "NARROW", "SUSPICIOUS", "FOCUSED" -> SQUINT
                "WINK", "WINKING" -> WINK
                "ANGRY_SLANT", "ANGRY", "GRUMPY", "FURROWED" -> ANGRY_SLANT
                "SAD_DROOP", "SAD", "EMPATHETIC", "WORRIED", "PUPPY" -> SAD_DROOP
                "HEART", "LOVE" -> HEART
                "STAR", "STARSTRUCK", "SPARKLE" -> STAR
                "SHADES", "COOL", "SUNGLASSES" -> SHADES
                "SLEEPY", "CLOSED", "SLEEP", "DROWSY" -> SLEEPY
                "X_DAMAGED", "X", "DAMAGED", "KO", "CROSS" -> X_DAMAGED
                "CURIOUS_RAISED", "CURIOUS", "RAISED", "BROW_UP" -> CURIOUS_RAISED
                "SPIRAL", "DIZZY", "SWIRL", "HYPNO", "CONFUSED" -> SPIRAL
                "LOOK_LEFT", "LEFT", "SIDE_EYE_LEFT" -> LOOK_LEFT
                "LOOK_RIGHT", "RIGHT", "SIDE_EYE_RIGHT" -> LOOK_RIGHT
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

enum class MouthPrimitive {
    NEUTRAL,
    SMILE,
    BIG_GRIN,
    SMIRK_LEFT,
    SMIRK_RIGHT,
    FROWN,
    OPEN_O,
    CAT_W,
    ZIGZAG,
    TONGUE_OUT,
    FLAT,
    SMALL_DOT,
    YAWN,
    POUT;

    val isCheerful: Boolean
        get() = this == SMILE || this == BIG_GRIN || this == CAT_W ||
            this == TONGUE_OUT || this == SMIRK_LEFT || this == SMIRK_RIGHT

    companion object {
        fun fromNameOrAlias(raw: String): MouthPrimitive? {
            val norm = raw.trim().uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when (norm) {
                "NEUTRAL", "IDLE", "CALM", "DEFAULT" -> NEUTRAL
                "SMILE", "HAPPY" -> SMILE
                "BIG_GRIN", "GRIN", "LAUGH", "EXCITED" -> BIG_GRIN
                "SMIRK_LEFT", "LEFT_SMIRK" -> SMIRK_LEFT
                "SMIRK_RIGHT", "SMIRK", "RIGHT_SMIRK" -> SMIRK_RIGHT
                "FROWN", "SAD", "STERN", "ANGRY" -> FROWN
                "OPEN_O", "O", "SURPRISED", "WOW", "GASP" -> OPEN_O
                "CAT_W", "CAT", "UWU", "OWO", "W", "COLON_THREE" -> CAT_W
                "ZIGZAG", "WAVY", "GLITCH", "NERVOUS", "ZAP" -> ZIGZAG
                "TONGUE_OUT", "TONGUE", "BLEP", "SILLY" -> TONGUE_OUT
                "FLAT", "LINE", "BORED", "SLEEPY" -> FLAT
                "SMALL_DOT", "DOT", "TINY_O", "CURIOUS" -> SMALL_DOT
                "YAWN", "YAWNING", "TIRED" -> YAWN
                "POUT", "POUTING", "SULK" -> POUT
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

enum class FaceEffectPrimitive {
    NONE,
    BLUSH,
    SWEAT_DROP,
    SPARKLES,
    QUESTION,
    EXCLAMATION,
    ANGER_VEIN,
    ZZZ,
    LIGHTNING,
    ELECTRIC_SPARKS;

    companion object {
        fun fromNameOrAlias(raw: String?): FaceEffectPrimitive? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return NONE
            val norm = trimmed.uppercase()
                .replace("-", "_")
                .replace(" ", "_")
            return when (norm) {
                "NONE", "OFF", "CLEAR" -> NONE
                "BLUSH", "SHY", "CHEEKS" -> BLUSH
                "SWEAT_DROP", "SWEAT", "NERVOUS" -> SWEAT_DROP
                "SPARKLES", "SPARKLE", "STARS" -> SPARKLES
                "QUESTION", "QUESTION_MARK", "CONFUSED" -> QUESTION
                "EXCLAMATION", "EXCLAMATION_MARK", "SHOCK", "BANG" -> EXCLAMATION
                "ANGER_VEIN", "VEIN", "ANNOYED", "IRKED" -> ANGER_VEIN
                "ZZZ", "SLEEP", "SLEEPY" -> ZZZ
                "LIGHTNING", "BOLT", "CHARGE", "ENERGY" -> LIGHTNING
                "ELECTRIC_SPARKS", "SPARKS", "ZAP", "SHORT_CIRCUIT" -> ELECTRIC_SPARKS
                else -> entries.firstOrNull { it.name == norm }
            }
        }
    }
}

data class ComposedFaceSpec(
    val leftEye: EyePrimitive = EyePrimitive.NORMAL,
    val rightEye: EyePrimitive = EyePrimitive.NORMAL,
    val mouth: MouthPrimitive = MouthPrimitive.NEUTRAL,
    val effect: FaceEffectPrimitive = FaceEffectPrimitive.NONE
) {
    fun summaryLabel(): String = buildString {
        append(leftEye.name)
        append("+")
        append(rightEye.name)
        append("/")
        append(mouth.name)
        if (effect != FaceEffectPrimitive.NONE) {
            append("+")
            append(effect.name)
        }
    }

    companion object {
        fun parse(
            leftEyeRaw: String,
            rightEyeRaw: String,
            mouthRaw: String,
            effectRaw: String? = null
        ): ComposedFaceSpec? {
            val left = EyePrimitive.fromNameOrAlias(leftEyeRaw) ?: return null
            val right = EyePrimitive.fromNameOrAlias(rightEyeRaw) ?: return null
            val mouth = MouthPrimitive.fromNameOrAlias(mouthRaw) ?: return null
            val effect = FaceEffectPrimitive.fromNameOrAlias(effectRaw) ?: return null
            return ComposedFaceSpec(
                leftEye = left,
                rightEye = right,
                mouth = mouth,
                effect = effect
            )
        }
    }
}

enum class MouthShape {
    CLOSED,
    SMALL_OVAL,
    MEDIUM_OPEN,
    WIDE_OPEN,
    HAPPY_TALK
}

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
        const val CELL_SHADED_LENS = 5

        fun empty(): PixelStamp16x16 = PixelStamp16x16()

        fun fromJsonArray(arr: JSONArray?): PixelStamp16x16? {
            if (arr == null || arr.length() != CELL_COUNT) return null
            val list = ArrayList<Int>(CELL_COUNT)
            for (i in 0 until CELL_COUNT) {
                list.add(arr.optInt(i, CELL_EMPTY).coerceIn(0, 5))
            }
            return PixelStamp16x16(list)
        }
    }
}

data class CustomPixelPack(
    val enabled: Boolean = false,
    val useSymmetryForEyes: Boolean = true,
    val leftEye: PixelStamp16x16 = PixelSprites.defaultCustomEyeLeft,
    val rightEye: PixelStamp16x16 = PixelSprites.defaultCustomEyeRight,
    val mouth: PixelStamp16x16 = PixelSprites.defaultCustomMouth
)

/**
 * Snapshot of live vision, social, battery, finger-gun, AI emotion, and voice signals.
 */
data class AvatarSensorInputs(
    val nowMs: Long,
    val followFaceOnScreen: Boolean = false,
    val allowAiEmotionControl: Boolean = true,
    val hasActiveTarget: Boolean = false,
    val targetOffsetX: Float = 0f,
    val targetOffsetY: Float = 0f,
    val sustainedEmotion: EmotionKind = EmotionKind.NEUTRAL,
    val activeGestureLabel: String? = null,
    val nervousAimActive: Boolean = false,
    val activeShotTarget: FingerGunTarget? = null,
    val shotElapsedMs: Long = 0L,
    val isPostShotGrumpyActive: Boolean = false,
    val presenceState: PresenceState = PresenceState.AWAY_QUIET,
    val absenceDurationMs: Long = 0L,
    val lastSocialEvent: String? = null,
    val lastSuddenEventAtMs: Long = 0L,
    val lastSuddenMood: CompanionMood? = null,
    val voiceState: VoiceState = VoiceState.OFFLINE,
    val ttsAudioLevel: Float = 0f,
    val micAudioLevel: Float = 0f,
    val isExecutingToolOrGesture: Boolean = false,
    val isUnknownGestureRecent: Boolean = false,
    val isPostHeartShyActive: Boolean = false,
    val isCoolFeedbackActive: Boolean = false,
    val isChargingCelebrationActive: Boolean = false,
    val isGlitchErrorActive: Boolean = false,
    val isReunionStarstruckActive: Boolean = false,
    val isProactiveWinkActive: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val localHourOfDay: Int = 12,
    val localMinuteOfDay: Int = 0,
    val aiEmotionOverride: AvatarFaceExpression? = null,
    val aiComposedFaceOverride: ComposedFaceSpec? = null,
    val overrideExpression: AvatarFaceExpression? = null,
    val overrideComposedFace: ComposedFaceSpec? = null,
    val overrideSpeakingPreview: Boolean = false
)

data class AvatarResolvedState(
    val expression: AvatarFaceExpression = AvatarFaceExpression.IDLE,
    val composedFace: ComposedFaceSpec? = null,
    val activeSpecId: String = "NEUTRAL",
    val activeReason: String = "Idle default",
    val followFaceOnScreen: Boolean = false,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val eyeShiftGridX: Int = 0,
    val eyeShiftGridY: Int = 0,
    val pupilShiftGridX: Int = 0,
    val pupilShiftGridY: Int = 0,
    val shotTarget: FingerGunTarget? = null,
    val shotElapsedMs: Long = 0L,
    val mouthShape: MouthShape = MouthShape.CLOSED,
    val isSpeaking: Boolean = false,
    val isListening: Boolean = false,
    val showZzzParticles: Boolean = false,
    val showStartleSpark: Boolean = false,
    val showQuestionSpark: Boolean = false,
    val showSweatDrop: Boolean = false,
    val showSparkleOverlay: Boolean = false,
    val showHeartBlush: Boolean = false,
    val showAngerVein: Boolean = false,
    val showLowBatteryIcon: Boolean = false,
    val showChargingBolt: Boolean = false,
    val showGlitchEffect: Boolean = false,
    val showComposedElectricSparks: Boolean = false,
    val equalizerBars: List<Float> = List(EQUALIZER_BAR_COUNT) { 0f }
) {
    companion object {
        const val EQUALIZER_BAR_COUNT = 12
    }
}

class PixelGazeInterpolator {
    var currentX: Float = 0f
        private set
    var currentY: Float = 0f
        private set

    private var blinkProgress: Float = 0f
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
 * Pure deterministic resolver applying Phase 5.2 priority hierarchy:
 * DAMAGE_REACTION > SYSTEM_EVENT (ERROR/CHARGING) > ACTIVE_GESTURE / NERVOUS_AIM / UNKNOWN
 * > AI_EXPRESSED_EMOTION (Gemini set_bot_emotion) > PHONE_ACTION (COOL) > SOCIAL_REACTION
 * > USER_SUSTAINED_EMOTION / LATE_NIGHT > LOW_BATTERY > LISTENING / IDLE —
 * with live TTS mouth lip-sync layered on top while speaking!
 */
object AvatarStateResolver {
    const val SUDDEN_JUMP_DURATION_MS = 400L
    const val AWAY_DROWSY_THRESHOLD_MS = 10_000L
    const val AWAY_SLEEP_THRESHOLD_MS = 20_000L
    const val LOW_BATTERY_PERCENT = 20

    const val SHOT_FLASH_END_MS = 250L
    const val SHOT_SPARK_END_MS = 3_500L
    const val SHOT_TOTAL_DURATION_MS = 4_200L

    private data class ExpressionResolution(
        val expression: AvatarFaceExpression,
        val specId: String,
        val reason: String,
        val isAiDriven: Boolean = false,
        val composedFace: ComposedFaceSpec? = null
    )

    /**
     * Exact perspective mapping from user's POV looking at screen:
     * User RIGHT hand shoots screen-RIGHT eye; User LEFT hand shoots screen-LEFT eye.
     */
    fun mapFingerGunTargetToExpression(target: FingerGunTarget): AvatarFaceExpression = when (target) {
        FingerGunTarget.LEFT -> AvatarFaceExpression.SHOT_LEFT_EYE
        FingerGunTarget.RIGHT -> AvatarFaceExpression.SHOT_RIGHT_EYE
        FingerGunTarget.BOTH -> AvatarFaceExpression.SHOT_BOTH_EYES
    }

    fun resolve(
        inputs: AvatarSensorInputs,
        smoothedGazeX: Float = inputs.targetOffsetX,
        smoothedGazeY: Float = inputs.targetOffsetY
    ): AvatarResolvedState {
        val resolution = resolveWithReason(inputs)
        val expression = resolution.expression
        val composedFace = resolution.composedFace

        val effectiveGazeX: Float
        val effectiveGazeY: Float
        val eyeShiftX: Int
        val eyeShiftY: Int
        val pupilShiftX: Int
        val pupilShiftY: Int

        if (!inputs.followFaceOnScreen) {
            effectiveGazeX = 0f
            effectiveGazeY = 0f
            eyeShiftX = 0
            eyeShiftY = 0
            pupilShiftX = 0
            pupilShiftY = 0
        } else {
            val (gx, gy) = resolveEffectiveGaze(inputs, expression, smoothedGazeX, smoothedGazeY)
            effectiveGazeX = gx
            effectiveGazeY = gy
            eyeShiftX = (gx * 3.0f).roundToInt().coerceIn(-3, 3)
            eyeShiftY = (gy * 2.0f).roundToInt().coerceIn(-2, 2)
            pupilShiftX = (gx * 4.0f).roundToInt().coerceIn(-4, 4)
            pupilShiftY = (gy * 2.5f).roundToInt().coerceIn(-2, 2)
        }

        val resolvedShotTarget: FingerGunTarget? = when (expression) {
            AvatarFaceExpression.SHOT_LEFT_EYE -> FingerGunTarget.LEFT
            AvatarFaceExpression.SHOT_RIGHT_EYE -> FingerGunTarget.RIGHT
            AvatarFaceExpression.SHOT_BOTH_EYES -> FingerGunTarget.BOTH
            else -> null
        }

        val isSpeaking = inputs.voiceState == VoiceState.SPEAKING || inputs.overrideSpeakingPreview
        val isListening = inputs.voiceState == VoiceState.LISTENING
        val isCheerful = if (composedFace != null) {
            composedFace.mouth.isCheerful
        } else {
            expression == AvatarFaceExpression.HAPPY ||
                expression == AvatarFaceExpression.GESTURE_HEART ||
                expression == AvatarFaceExpression.GESTURE_SPARKLE ||
                expression == AvatarFaceExpression.STARSTRUCK ||
                expression == AvatarFaceExpression.SHY_BLUSH ||
                expression == AvatarFaceExpression.WINK
        }

        val effectiveTtsLevel = if (inputs.overrideSpeakingPreview) 0.35f else inputs.ttsAudioLevel
        val mouthShape = mapAudioRmsToMouthShape(
            rms = effectiveTtsLevel,
            isSpeaking = isSpeaking,
            isCheerful = isCheerful
        )

        val isSuddenJumpWindow = inputs.lastSocialEvent == "SUDDEN_APPEARANCE" &&
            inputs.lastSuddenEventAtMs > 0L &&
            (inputs.nowMs - inputs.lastSuddenEventAtMs) in 0L..SUDDEN_JUMP_DURATION_MS

        val fx = composedFace?.effect
        val showZzz = if (composedFace != null) fx == FaceEffectPrimitive.ZZZ else expression == AvatarFaceExpression.SLEEPY
        val showSpark = if (composedFace != null) {
            fx == FaceEffectPrimitive.EXCLAMATION
        } else {
            expression == AvatarFaceExpression.SURPRISED &&
                (isSuddenJumpWindow || inputs.overrideExpression == AvatarFaceExpression.SURPRISED)
        }
        val showQuestion = if (composedFace != null) fx == FaceEffectPrimitive.QUESTION else expression == AvatarFaceExpression.CURIOUS
        val showSweat = if (composedFace != null) fx == FaceEffectPrimitive.SWEAT_DROP else expression == AvatarFaceExpression.NERVOUS_AIM
        val showSparkle = if (composedFace != null) {
            fx == FaceEffectPrimitive.SPARKLES
        } else {
            expression == AvatarFaceExpression.GESTURE_SPARKLE ||
                expression == AvatarFaceExpression.HAPPY ||
                expression == AvatarFaceExpression.STARSTRUCK
        }
        val showBlush = if (composedFace != null) {
            fx == FaceEffectPrimitive.BLUSH
        } else {
            expression == AvatarFaceExpression.GESTURE_HEART ||
                expression == AvatarFaceExpression.SHY_BLUSH ||
                expression == AvatarFaceExpression.HAPPY
        }
        val showAngerVein = composedFace != null && fx == FaceEffectPrimitive.ANGER_VEIN
        val showLowBatt = expression == AvatarFaceExpression.LOW_BATTERY
        val showCharging = if (composedFace != null) fx == FaceEffectPrimitive.LIGHTNING else expression == AvatarFaceExpression.CHARGING
        val showGlitch = expression == AvatarFaceExpression.GLITCH_ERROR
        val showComposedSparks = composedFace != null && fx == FaceEffectPrimitive.ELECTRIC_SPARKS

        val eqBars = buildEqualizerBars(
            micLevel = inputs.micAudioLevel,
            isListening = isListening || expression == AvatarFaceExpression.LISTENING,
            nowMs = inputs.nowMs
        )

        val keepOwnSpec = resolvedShotTarget != null ||
            expression == AvatarFaceExpression.NERVOUS_AIM ||
            expression == AvatarFaceExpression.GLITCH_ERROR ||
            expression == AvatarFaceExpression.CHARGING ||
            resolution.isAiDriven ||
            composedFace != null ||
            inputs.overrideExpression != null

        val finalSpecId = if (isSpeaking && !keepOwnSpec) "SPEAKING" else resolution.specId
        val finalReason = when {
            isSpeaking && resolution.isAiDriven -> "${resolution.reason} (lip-sync active)"
            isSpeaking && finalSpecId == "SPEAKING" -> "Assistant speaking (${mouthShape.name})"
            else -> resolution.reason
        }

        return AvatarResolvedState(
            expression = expression,
            composedFace = composedFace,
            activeSpecId = finalSpecId,
            activeReason = finalReason,
            followFaceOnScreen = inputs.followFaceOnScreen,
            gazeX = effectiveGazeX,
            gazeY = effectiveGazeY,
            eyeShiftGridX = eyeShiftX,
            eyeShiftGridY = eyeShiftY,
            pupilShiftGridX = pupilShiftX,
            pupilShiftGridY = pupilShiftY,
            shotTarget = resolvedShotTarget,
            shotElapsedMs = if (resolvedShotTarget != null) inputs.shotElapsedMs.coerceAtLeast(0L) else 0L,
            mouthShape = mouthShape,
            isSpeaking = isSpeaking,
            isListening = isListening,
            showZzzParticles = showZzz,
            showStartleSpark = showSpark,
            showQuestionSpark = showQuestion,
            showSweatDrop = showSweat,
            showSparkleOverlay = showSparkle,
            showHeartBlush = showBlush,
            showAngerVein = showAngerVein,
            showLowBatteryIcon = showLowBatt,
            showChargingBolt = showCharging,
            showGlitchEffect = showGlitch,
            showComposedElectricSparks = showComposedSparks,
            equalizerBars = eqBars
        )
    }

    fun resolveExpression(inputs: AvatarSensorInputs): AvatarFaceExpression {
        return resolveWithReason(inputs).expression
    }

    private fun resolveWithReason(inputs: AvatarSensorInputs): ExpressionResolution {
        // 0. Explicit Studio / Guide Test / Direct Voice override
        inputs.overrideComposedFace?.let { composed ->
            return ExpressionResolution(
                expression = AvatarFaceExpression.PLAYFUL,
                specId = "COMPOSED_FACE",
                reason = "Free-Mix Preview (${composed.summaryLabel()})",
                composedFace = composed
            )
        }
        inputs.overrideExpression?.let { expr ->
            val spec = AvatarExpressionCatalog.specForExpression(expr, inputs.overrideSpeakingPreview)
            return ExpressionResolution(expr, spec.id, "Preview / manual override (${spec.displayName})")
        }

        // 1. DAMAGE_REACTION (Highest live reactive priority!)
        if (inputs.activeShotTarget != null && inputs.shotElapsedMs in 0L..SHOT_TOTAL_DURATION_MS) {
            val expr = mapFingerGunTargetToExpression(inputs.activeShotTarget)
            val label = expr.name
            return ExpressionResolution(
                expression = expr,
                specId = label,
                reason = "Finger-gun shot reaction (${inputs.activeShotTarget.name.lowercase()} hand)"
            )
        }
        if (inputs.isPostShotGrumpyActive) {
            return ExpressionResolution(AvatarFaceExpression.GRUMPY, "GRUMPY", "Recovering glare after getting shot")
        }

        // 2. SYSTEM_EVENT: Glitch Error > Charging celebration
        if (inputs.isGlitchErrorActive || inputs.voiceState == VoiceState.ERROR) {
            return ExpressionResolution(AvatarFaceExpression.GLITCH_ERROR, "GLITCH_ERROR", "Voice WebSocket error / disconnect")
        }
        if (inputs.isChargingCelebrationActive) {
            return ExpressionResolution(AvatarFaceExpression.CHARGING, "CHARGING", "Type-C / USB power connected")
        }

        // 3. ACTIVE_HAND_GESTURE / NERVOUS_AIM / UNKNOWN_GESTURE / Post-Heart Shy
        val gestureUpper = inputs.activeGestureLabel.orEmpty().trim().uppercase()
        when (gestureUpper) {
            "HEART" -> return ExpressionResolution(AvatarFaceExpression.GESTURE_HEART, "GESTURE_HEART", "Gesture detected: HEART")
            "PEACE" -> return ExpressionResolution(AvatarFaceExpression.STARSTRUCK, "STARSTRUCK", "Gesture detected: PEACE")
            "OK" -> return ExpressionResolution(AvatarFaceExpression.WINK, "WINK", "Gesture detected: OK")
            "THUMBS UP", "THUMBS_UP" -> return ExpressionResolution(AvatarFaceExpression.GESTURE_SPARKLE, "GESTURE_THUMBS_UP", "Gesture detected: THUMBS UP")
            "THUMBS DOWN", "THUMBS_DOWN" -> return ExpressionResolution(AvatarFaceExpression.GRUMPY, "GRUMPY", "Gesture detected: THUMBS DOWN")
            "CROSS" -> return ExpressionResolution(AvatarFaceExpression.GESTURE_CROSS, "GESTURE_CROSS", "Gesture detected: CROSS")
        }
        if (inputs.nervousAimActive) {
            return ExpressionResolution(AvatarFaceExpression.NERVOUS_AIM, "NERVOUS_AIM", "Finger-gun aiming pose (>250ms)")
        }
        if (inputs.isUnknownGestureRecent || inputs.isExecutingToolOrGesture) {
            val reason = if (inputs.isUnknownGestureRecent) "Unknown gesture held steady (1.5s)" else "Asking / processing gesture"
            return ExpressionResolution(AvatarFaceExpression.CURIOUS, "CURIOUS", reason)
        }
        if (inputs.isPostHeartShyActive) {
            return ExpressionResolution(AvatarFaceExpression.SHY_BLUSH, "SHY_BLUSH", "Post-Heart blush follow-through")
        }

        // 4. AI_EXPRESSED_EMOTION (Gemini compose_face OR set_bot_emotion / transcript sentiment backup)
        if (inputs.allowAiEmotionControl) {
            inputs.aiComposedFaceOverride?.let { composed ->
                return ExpressionResolution(
                    expression = AvatarFaceExpression.PLAYFUL,
                    specId = "COMPOSED_FACE",
                    reason = "AI composed face (${composed.summaryLabel()})",
                    isAiDriven = true,
                    composedFace = composed
                )
            }
            inputs.aiEmotionOverride?.let { aiExpr ->
                val spec = AvatarExpressionCatalog.specForExpression(aiExpr, isSpeaking = false)
                return ExpressionResolution(
                    expression = aiExpr,
                    specId = spec.id,
                    reason = "AI emotion (${spec.displayName})",
                    isAiDriven = true
                )
            }
        }

        // 5. PHONE_ACTION_FEEDBACK
        if (inputs.isCoolFeedbackActive) {
            return ExpressionResolution(AvatarFaceExpression.COOL, "COOL", "Phone control action or gesture saved")
        }

        // 6. Voice connecting
        if (inputs.voiceState == VoiceState.CONNECTING) {
            return ExpressionResolution(AvatarFaceExpression.FOCUSED, "FOCUSED", "Connecting Gemini Live session")
        }

        // 7. SOCIAL_REACTION
        if (inputs.isReunionStarstruckActive) {
            return ExpressionResolution(AvatarFaceExpression.STARSTRUCK, "STARSTRUCK", "Enthusiastic reunion after >15 min away")
        }
        val sinceSudden = if (inputs.lastSuddenEventAtMs > 0L) inputs.nowMs - inputs.lastSuddenEventAtMs else Long.MAX_VALUE
        if (inputs.lastSocialEvent == "SUDDEN_APPEARANCE" && sinceSudden in 0L..1_800L) {
            if (sinceSudden <= SUDDEN_JUMP_DURATION_MS) {
                return ExpressionResolution(AvatarFaceExpression.SURPRISED, "SURPRISED", "Sudden pop-in startle jump")
            }
            return when (inputs.lastSuddenMood) {
                CompanionMood.MOCK_ANNOYED -> ExpressionResolution(AvatarFaceExpression.GRUMPY, "GRUMPY", "Sudden pop-in mood: MOCK_ANNOYED")
                CompanionMood.PLAYFULLY_STARTLED -> ExpressionResolution(AvatarFaceExpression.PLAYFUL, "PLAYFUL", "Sudden pop-in mood: PLAYFUL")
                CompanionMood.HAPPY_SURPRISED, CompanionMood.AMUSED, null ->
                    ExpressionResolution(AvatarFaceExpression.HAPPY, "HAPPY", "Sudden pop-in mood: ${inputs.lastSuddenMood?.name ?: "HAPPY"}")
            }
        }
        if (inputs.isProactiveWinkActive) {
            return ExpressionResolution(AvatarFaceExpression.WINK, "WINK", "Friendly proactive check-in")
        }
        if (!inputs.hasActiveTarget &&
            (inputs.presenceState == PresenceState.BRIEF_ABSENCE ||
                inputs.presenceState == PresenceState.ABSENT_CALLED ||
                inputs.presenceState == PresenceState.AWAY_QUIET)
        ) {
            if (inputs.absenceDurationMs >= AWAY_SLEEP_THRESHOLD_MS) {
                return ExpressionResolution(AvatarFaceExpression.SLEEPY, "SLEEPING_AWAY", "Absent >= 20 seconds")
            } else if (inputs.absenceDurationMs >= AWAY_DROWSY_THRESHOLD_MS) {
                return ExpressionResolution(AvatarFaceExpression.DROWSY, "DROWSY", "Absent 10–20s wind-down")
            }
        }

        // 8. USER_SUSTAINED_EMOTION
        when (inputs.sustainedEmotion) {
            EmotionKind.HAPPY -> return ExpressionResolution(AvatarFaceExpression.HAPPY, "HAPPY", "User sustained HAPPY")
            EmotionKind.ANGRY, EmotionKind.SAD -> return ExpressionResolution(AvatarFaceExpression.EMPATHETIC, "EMPATHETIC", "User sustained ${inputs.sustainedEmotion.name}")
            EmotionKind.SURPRISED -> return ExpressionResolution(AvatarFaceExpression.SURPRISED, "SURPRISED", "User sustained SURPRISED")
            EmotionKind.FOCUSED -> return ExpressionResolution(AvatarFaceExpression.FOCUSED, "FOCUSED", "User sustained FOCUSED")
            EmotionKind.DROWSY -> return ExpressionResolution(AvatarFaceExpression.DROWSY, "DROWSY", "User sustained DROWSY")
            EmotionKind.NEUTRAL -> Unit
        }

        val isLateNight = (inputs.localHourOfDay == 23 && inputs.localMinuteOfDay >= 30) || inputs.localHourOfDay < 5
        if (isLateNight && inputs.voiceState == VoiceState.OFFLINE) {
            return ExpressionResolution(AvatarFaceExpression.DROWSY, "DROWSY", "Late night idle (after 11:30 PM)")
        }

        // 9. LOW_BATTERY
        if (inputs.batteryPercent in 1..LOW_BATTERY_PERCENT && !inputs.isCharging) {
            return ExpressionResolution(AvatarFaceExpression.LOW_BATTERY, "LOW_BATTERY", "Battery at ${inputs.batteryPercent}% unplugged")
        }

        // 10. LISTENING / IDLE (NEUTRAL)
        return if (inputs.voiceState == VoiceState.LISTENING) {
            ExpressionResolution(AvatarFaceExpression.LISTENING, "LISTENING", "Listening via Gemini Live mic")
        } else {
            ExpressionResolution(AvatarFaceExpression.IDLE, "NEUTRAL", "Idle default")
        }
    }

    private fun resolveEffectiveGaze(
        inputs: AvatarSensorInputs,
        expression: AvatarFaceExpression,
        smoothedGazeX: Float,
        smoothedGazeY: Float
    ): Pair<Float, Float> {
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
