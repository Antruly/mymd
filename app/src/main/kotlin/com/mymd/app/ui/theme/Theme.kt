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
    val Canvas = Color(0xFF0B1220)
    val Surface = Color(0xFF15223A)
    val SurfaceHi = Color(0xFF1C2C49)
    val Line = Color(0xFF2F4260)
    val Ink = Color(0xFFECF4FF)
    val Muted = Color(0xFFA8B6CC)
    val Accent = Color(0xFF3BE8C8)
    val OnAccent = Color(0xFF04241F)
    val Danger = Color(0xFFFF8F87)

    val Video = Accent
    val Photo = Color(0xFF7FB2FF)
    val Audio = Color(0xFFF5B971)
    val Vault = Color(0xFFC9A2FF)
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
    secondary = Palette.Muted,
    onSecondary = Palette.Canvas,
    secondaryContainer = Palette.SurfaceHi,
    onSecondaryContainer = Palette.Ink,
    tertiary = Palette.Vault,
    onTertiary = Palette.Canvas,
    error = Palette.Danger,
    onError = Palette.Canvas,
    scrim = Color.Black,
)

private val MyMDShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val MyMDTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 14.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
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
