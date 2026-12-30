package com.dsh.ears.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object DshColors {
    val Background = Color(0xFF0A0E14)
    val Surface = Color(0xFF121821)
    val SurfaceElevated = Color(0xFF192230)
    val Border = Color(0xFF223044)
    val Mint = Color(0xFF3EE6B5)
    val MintDim = Color(0xFF163D34)
    val Sky = Color(0xFF6EB5FF)
    val SkyDim = Color(0xFF182F4A)
    val Amber = Color(0xFFF5B951)
    val AmberDim = Color(0xFF3A2D15)
    val Coral = Color(0xFFF27474)
    val CoralDim = Color(0xFF3B1B1D)
    val TextPrimary = Color(0xFFE6ECF3)
    val TextSecondary = Color(0xFF8B9BB0)
    val TextMuted = Color(0xFF5D6D82)
}

private val DshDarkColorScheme = darkColorScheme(
    primary = DshColors.Mint,
    onPrimary = Color(0xFF052019),
    primaryContainer = DshColors.MintDim,
    onPrimaryContainer = DshColors.Mint,
    secondary = DshColors.Sky,
    onSecondary = Color(0xFF071B30),
    secondaryContainer = DshColors.SkyDim,
    onSecondaryContainer = DshColors.Sky,
    tertiary = DshColors.Amber,
    background = DshColors.Background,
    onBackground = DshColors.TextPrimary,
    surface = DshColors.Surface,
    onSurface = DshColors.TextPrimary,
    surfaceVariant = DshColors.SurfaceElevated,
    onSurfaceVariant = DshColors.TextSecondary,
    outline = DshColors.Border,
    error = DshColors.Coral,
    onError = Color(0xFF2A090B),
    errorContainer = DshColors.CoralDim,
    onErrorContainer = DshColors.Coral,
)

private val DshTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.SansSerif,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
    ),
)

@Composable
fun DshEarsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DshDarkColorScheme,
        typography = DshTypography,
        content = content,
    )
}
