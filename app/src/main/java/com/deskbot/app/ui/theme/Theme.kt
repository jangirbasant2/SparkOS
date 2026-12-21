package com.deskbot.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object DeskBotColors {
    val BlackVoid = Color(0xFF050708)
    val SurfaceDark = Color(0xFF0D1216)
    val SurfaceElevated = Color(0xFF141B21)
    val HudScrim = Color(0xC8070A0D)
    val BorderSubtle = Color(0xFF222D36)

    val LimeTrack = Color(0xFFB8FF00)
    val LimeTrackDim = Color(0x4DB8FF00)
    val TextPrimary = Color(0xFFF4F7FA)
    val TextSecondary = Color(0xFF93A1AE)

    val AmberWarn = Color(0xFFFFB800)
    val CoralError = Color(0xFFFF4D4F)
}

private val DeskBotDarkScheme = darkColorScheme(
    primary = DeskBotColors.LimeTrack,
    onPrimary = DeskBotColors.BlackVoid,
    secondary = DeskBotColors.LimeTrack,
    onSecondary = DeskBotColors.BlackVoid,
    background = DeskBotColors.BlackVoid,
    onBackground = DeskBotColors.TextPrimary,
    surface = DeskBotColors.SurfaceDark,
    onSurface = DeskBotColors.TextPrimary,
    surfaceVariant = DeskBotColors.SurfaceElevated,
    onSurfaceVariant = DeskBotColors.TextSecondary,
    outline = DeskBotColors.BorderSubtle,
    error = DeskBotColors.CoralError,
    onError = DeskBotColors.BlackVoid
)

private val DeskBotTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = 0.8.sp,
        color = DeskBotColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = 0.4.sp,
        color = DeskBotColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        color = DeskBotColors.TextPrimary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.6.sp,
        color = DeskBotColors.TextPrimary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        letterSpacing = 0.5.sp,
        color = DeskBotColors.TextSecondary
    )
)

@Composable
fun DeskBotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DeskBotDarkScheme,
        typography = DeskBotTypography,
        content = content
    )
}
