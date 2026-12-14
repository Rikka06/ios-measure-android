package com.measure.ios.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object MeasureColors {
    val PureWhite = Color(0xFFFFFFFF)
    val PureBlack = Color(0xFF000000)
    val MeasureYellow = Color(0xFFFFD60A)
    val LevelGreen = Color(0xFF34C759)
    val LevelRed = Color(0xFFFF3B30)
    val GlassBase = Color(0x52222224)
    val GlassActive = Color(0x3DFFFFFF)
    val GlassRimTop = Color(0x6EFFFFFF)
    val GlassRimBottom = Color(0x18FFFFFF)
    val PillBackground = Color(0xEBFFFFFF)
    val PillText = Color(0xFF111111)
    val PolygonFill = Color(0x2EFFFFFF)
    val PolygonFillGolden = Color(0x38FFD60A)
}

private val DarkScheme = darkColorScheme(
    primary = MeasureColors.PureWhite,
    background = MeasureColors.PureBlack,
    surface = Color(0xFF1C1C1E),
    onPrimary = MeasureColors.PureBlack,
    onBackground = MeasureColors.PureWhite,
    onSurface = MeasureColors.PureWhite
)

val MeasureTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 72.sp,
        letterSpacing = (-2).sp,
        fontFeatureSettings = "tnum"
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun IOSMeasureTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = MeasureTypography,
        content = content
    )
}
