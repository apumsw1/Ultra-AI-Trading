package com.ultravision.aitrader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object UltraColors {
    val DeepBlack = Color(0xFF07070A)
    val DarkCharcoal = Color(0xFF111218)
    val ElevatedCharcoal = Color(0xFF181922)
    val Crimson = Color(0xFFDC2626)
    val Ruby = Color(0xFFEF4444)
    val DeepBloodRed = Color(0xFF7F1D1D)
    val RedBorderGlow = Color(0x88EF4444)
    val SubtleBorder = Color(0xFF2B1B1E)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF9CA3AF)
    val BullishGreen = Color(0xFF22C55E)
    val WarningAmber = Color(0xFFF59E0B)
    val BearishRed = Color(0xFFEF4444)
}

private val UltraDarkColorScheme = darkColorScheme(
    primary = UltraColors.Crimson,
    onPrimary = Color.White,
    secondary = UltraColors.Ruby,
    onSecondary = Color.White,
    background = UltraColors.DeepBlack,
    onBackground = UltraColors.TextPrimary,
    surface = UltraColors.DarkCharcoal,
    onSurface = UltraColors.TextPrimary,
    surfaceVariant = UltraColors.ElevatedCharcoal,
    onSurfaceVariant = UltraColors.TextSecondary,
    outline = UltraColors.SubtleBorder,
    error = UltraColors.BearishRed
)

private val UltraTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.2).sp,
        color = UltraColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        color = UltraColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = UltraColors.TextPrimary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        letterSpacing = 0.4.sp,
        color = UltraColors.TextSecondary
    )
)

@Composable
fun UltraRedTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = UltraDarkColorScheme,
        typography = UltraTypography,
        content = content
    )
}
