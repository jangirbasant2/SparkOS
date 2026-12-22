package com.deskbot.app.core.config

import android.graphics.Color
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Resolved OLED-safe accent color theme driving Spark's face, room lights/lamp,
 * HUD badges, floating bubble, and default drawing pen color.
 */
data class ResolvedAccentTheme(
    val hex: String = DEFAULT_HEX,
    val primaryArgb: Long = 0xFFB8FF00,
    val secondaryArgb: Long = 0xFFFFFFFF,
    val accentArgb: Long = 0xFF7ACC00,
    val blushArgb: Long = 0xFFFF5F7E,
    val moodReason: String = ""
) {
    val dimArgb: Long
        get() = (0x4DL shl 24) or (primaryArgb and 0x00FFFFFFL)

    companion object {
        const val DEFAULT_HEX = "#B8FF00"
    }
}

/**
 * Pure color parser & OLED luminance safety helper usable on both Android and JVM tests.
 */
object AccentColorUtils {

    private val NAMED_COLORS = mapOf(
        "NEON_LIME" to "#B8FF00",
        "LIME" to "#B8FF00",
        "GREEN" to "#55FF88",
        "EMERALD" to "#2EE59D",
        "ICE_BLUE" to "#70E4FF",
        "ICEBLUE" to "#70E4FF",
        "BLUE" to "#4DA6FF",
        "CYBER_CYAN" to "#00F0FF",
        "CYAN" to "#00F0FF",
        "CRYSTAL" to "#68F0FF",
        "CRIMSON" to "#FF4A5E",
        "RED" to "#FF5252",
        "CORAL" to "#FF6E6C",
        "AMBER" to "#FFB000",
        "RETRO_AMBER" to "#FFB000",
        "GOLD" to "#FFD147",
        "WARM_GOLD" to "#FFD147",
        "YELLOW" to "#FFE84D",
        "VIOLET" to "#B87BFF",
        "PURPLE" to "#B87BFF",
        "SOFT_VIOLET" to "#C499FF",
        "ARCADE_PINK" to "#FF4FD8",
        "PINK" to "#FF5CE1",
        "PURE_WHITE" to "#FFFFFF",
        "WHITE" to "#FFFFFF",
        "SILVER" to "#DCE6F2"
    )

    private const val MIN_LUMA_FACTOR = 0.22f
    private const val MIN_RGB_CHANNEL = 96

    /**
     * Parses any `#RRGGBB` / `RRGGBB` string or friendly mood-color name and clamps/boosts
     * luminance so it stays crisp and legible against OLED pure black `#000000`.
     */
    fun resolveFromHexOrAlias(
        rawInput: String,
        moodReason: String = ""
    ): ResolvedAccentTheme? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val aliasKey = trimmed.uppercase(Locale.US)
            .replace('-', '_')
            .replace(' ', '_')
        val hexCandidate = NAMED_COLORS[aliasKey] ?: trimmed

        val normalized = hexCandidate.removePrefix("#").trim()
        val rawRgb = when (normalized.length) {
            6 -> normalized.toLongOrNull(16)?.toInt()
            8 -> normalized.substring(2).toLongOrNull(16)?.toInt() // strip alpha if #AARRGGBB provided
            else -> null
        } ?: return null

        var r = (rawRgb shr 16) and 0xFF
        var g = (rawRgb shr 8) and 0xFF
        var b = rawRgb and 0xFF

        // Prevent near-black colors from vanishing against pure black OLED background
        val maxC = max(r, max(g, b))
        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        if (maxC < MIN_RGB_CHANNEL || luma < MIN_LUMA_FACTOR) {
            if (maxC <= 8) {
                r = 180
                g = 220
                b = 255
            } else {
                val scaleByChannel = MIN_RGB_CHANNEL.toFloat() / maxC.toFloat()
                val scaleByLuma = if (luma > 0.01f) MIN_LUMA_FACTOR / luma else 1.5f
                val boost = max(scaleByChannel, scaleByLuma).coerceIn(1f, 8f)
                r = (r * boost).roundToInt().coerceIn(0, 255)
                g = (g * boost).roundToInt().coerceIn(0, 255)
                b = (b * boost).roundToInt().coerceIn(0, 255)
                // Re-ensure minimum perceived luma for deep pure blue (#0000FF -> lighter sky/cobalt)
                val boostedLuma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                if (boostedLuma < MIN_LUMA_FACTOR) {
                    val lift = ((MIN_LUMA_FACTOR - boostedLuma) * 255f * 0.9f).roundToInt().coerceAtLeast(32)
                    r = (r + lift).coerceAtMost(255)
                    g = (g + lift).coerceAtMost(255)
                    b = (b + lift).coerceAtMost(255)
                }
            }
        }

        val primaryArgb = (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
        val accentR = (r * 0.68f).roundToInt().coerceIn(0, 255)
        val accentG = (g * 0.68f).roundToInt().coerceIn(0, 255)
        val accentB = (b * 0.68f).roundToInt().coerceIn(0, 255)
        val accentArgb = (0xFFL shl 24) or (accentR.toLong() shl 16) or (accentG.toLong() shl 8) or accentB.toLong()
        val cleanHex = String.format(Locale.US, "#%02X%02X%02X", r, g, b)

        return ResolvedAccentTheme(
            hex = cleanHex,
            primaryArgb = primaryArgb,
            secondaryArgb = 0xFFFFFFFF,
            accentArgb = accentArgb,
            blushArgb = 0xFFFF5F7E,
            moodReason = moodReason.trim()
        )
    }

    fun fromPalette(palette: AvatarPalette, moodReason: String = ""): ResolvedAccentTheme {
        val rgb = palette.primaryArgb and 0x00FFFFFFL
        val cleanHex = String.format(Locale.US, "#%06X", rgb)
        return ResolvedAccentTheme(
            hex = cleanHex,
            primaryArgb = palette.primaryArgb,
            secondaryArgb = palette.secondaryArgb,
            accentArgb = palette.accentArgb,
            blushArgb = palette.blushArgb,
            moodReason = moodReason
        )
    }

    fun toComposeColor(argb: Long): androidx.compose.ui.graphics.Color {
        return androidx.compose.ui.graphics.Color(argb)
    }

    fun toAndroidColor(argb: Long): Int {
        return Color.argb(
            ((argb ushr 24) and 0xFF).toInt(),
            ((argb ushr 16) and 0xFF).toInt(),
            ((argb ushr 8) and 0xFF).toInt(),
            (argb and 0xFF).toInt()
        )
    }
}
