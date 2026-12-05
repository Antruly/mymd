package com.mymd.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * SPEC §6 palette, shared with the launcher icon. Colours are read through
 * [dark], which the activity keeps in sync with the resolved theme mode, so
 * every existing `Palette.X` reference follows light/dark automatically.
 */
object Palette {
    var dark by mutableStateOf(true)

    val Canvas get() = if (dark) Color(0xFF070B12) else Color(0xFFF4F7FC)
    val CanvasDeep get() = if (dark) Color(0xFF080D18) else Color(0xFFF4F7FC)
    val Surface get() = if (dark) Color(0xFF16233A).copy(alpha = .70f) else Color.White.copy(alpha = .92f)
    val SurfaceHi get() = if (dark) Color(0xFF1F3250) else Color(0xFFEDF2FA)
    val Line get() = if (dark) Color.White.copy(alpha = .085f) else Color(0xFFE2E8F2)
    val Ink get() = if (dark) Color(0xFFECF4FF) else Color(0xFF0C1626)
    val Muted get() = if (dark) Color(0xFF93A4BE) else Color(0xFF647184)
    val Accent get() = if (dark) Color(0xFF3A8DFF) else Color(0xFF1E6FE0)
    val Accent2 get() = if (dark) Color(0xFF22D3C5) else Color(0xFF0FA79B)
    val Video get() = Accent2
    val Photo get() = Accent
    val Audio get() = if (dark) Color(0xFFFFB86B) else Color(0xFFC97A16)
    val Vault get() = if (dark) Color(0xFFB79BFF) else Color(0xFF7A5BD6)
    val Danger get() = if (dark) Color(0xFFFF8F87) else Color(0xFFD6453C)
    val OnAccent get() = if (dark) Color(0xFF04241F) else Color.White
    val AccentBrush get() = Brush.linearGradient(listOf(Accent, Accent2))

    /** Legacy aliases kept so older screens follow the same palette. */
    val Blue get() = Accent
    val Warm get() = Audio
    val Violet get() = Vault
}

private fun mymdColorScheme(dark: Boolean): ColorScheme {
    val surface = if (dark) Color(0xFF16233A) else Color.White
    val surfaceHi = if (dark) Color(0xFF1F3250) else Color(0xFFEDF2FA)
    val canvas = if (dark) Color(0xFF070B12) else Color(0xFFF4F7FC)
    val ink = if (dark) Color(0xFFECF4FF) else Color(0xFF0C1626)
    val muted = if (dark) Color(0xFF93A4BE) else Color(0xFF647184)
    val line = if (dark) Color.White.copy(alpha = .085f) else Color(0xFFE2E8F2)
    val accent = if (dark) Color(0xFF3A8DFF) else Color(0xFF1E6FE0)
    val accent2 = if (dark) Color(0xFF22D3C5) else Color(0xFF0FA79B)
    val onAccent = if (dark) Color(0xFF04241F) else Color.White
    val danger = if (dark) Color(0xFFFF8F87) else Color(0xFFD6453C)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        background = canvas,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = surfaceHi,
        onSurfaceVariant = muted,
        surfaceContainer = surface,
        surfaceContainerLow = surface,
        surfaceContainerLowest = canvas,
        surfaceContainerHigh = surfaceHi,
        surfaceContainerHighest = surfaceHi,
        outline = line,
        outlineVariant = line,
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = surfaceHi,
        onPrimaryContainer = ink,
        secondary = accent2,
        onSecondary = onAccent,
        secondaryContainer = surfaceHi,
        onSecondaryContainer = ink,
        tertiary = if (dark) Color(0xFFB79BFF) else Color(0xFF7A5BD6),
        onTertiary = onAccent,
        error = danger,
        onError = onAccent,
        scrim = Color.Black,
    )
}

/**
 * Issue #55/#56: controls are 12 dp rounded rectangles, cards 16 dp and
 * sheets 22 dp. Pills are not part of the Material shape scale.
 */
private val MyMDShapes = Shapes(
    extraSmall = RoundedCornerShape(Radii.control),
    small = RoundedCornerShape(Radii.control),
    medium = RoundedCornerShape(Radii.card),
    large = RoundedCornerShape(Radii.card),
    extraLarge = RoundedCornerShape(Radii.sheet),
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
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

@Composable
fun MyMDTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    Palette.dark = dark
    MaterialTheme(
        colorScheme = mymdColorScheme(dark),
        shapes = MyMDShapes,
        typography = MyMDTypography,
        content = content,
    )
}
