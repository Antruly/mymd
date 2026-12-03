package com.mymd.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** SPEC §6 palette, shared with the launcher icon. */
object Palette {
    val Canvas = Color(0xFF060A12)
    val CanvasDeep = Color(0xFF080D18)
    val Surface = Color(0xFF16233A)
    val SurfaceHi = Color(0xFF1C2C49)
    val Line = Color(0x16FFFFFF)
    val Ink = Color(0xFFECF4FF)
    val Muted = Color(0xFF93A4BE)
    val Accent = Color(0xFF3BE8C8)
    val Accent2 = Color(0xFF1FBFA6)
    val Blue = Color(0xFF7EA6FF)
    val Warm = Color(0xFFFFC178)
    val Violet = Color(0xFFC2A7FF)
    val OnAccent = Color(0xFF03241F)
    val Danger = Color(0xFFFF8F87)

    val Video = Accent
    val Photo = Blue
    val Audio = Warm
    val Vault = Violet
}

private val MyMDColors = darkColorScheme(
    background = Palette.Canvas,
    onBackground = Palette.Ink,
    surface = Palette.Surface,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.SurfaceHi,
    onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Surface,
    surfaceContainerLow = Palette.Surface,
    surfaceContainerLowest = Palette.Canvas,
    surfaceContainerHigh = Palette.SurfaceHi,
    surfaceContainerHighest = Palette.SurfaceHi,
    outline = Palette.Line,
    outlineVariant = Palette.Line,
    primary = Palette.Accent,
    onPrimary = Palette.OnAccent,
    primaryContainer = Palette.SurfaceHi,
    onPrimaryContainer = Palette.Ink,
    secondary = Palette.Blue,
    onSecondary = Palette.Canvas,
    secondaryContainer = Palette.SurfaceHi,
    onSecondaryContainer = Palette.Ink,
    tertiary = Palette.Violet,
    onTertiary = Palette.Canvas,
    error = Palette.Danger,
    onError = Palette.Canvas,
    scrim = Color.Black,
)

/** 22dp big card, 18dp medium card, 16dp row card, 14dp icon block / thumbnail. */
private val MyMDShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

private val MyMDTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 27.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
    ),
    bodyLarge = TextStyle(fontSize = 14.sp, letterSpacing = 0.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, letterSpacing = 0.sp),
    bodySmall = TextStyle(fontSize = 12.sp, letterSpacing = 0.1.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

@Composable
fun MyMDTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MyMDColors,
        shapes = MyMDShapes,
        typography = MyMDTypography,
        content = content,
    )
}
