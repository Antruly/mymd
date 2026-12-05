package com.mymd.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared visual tokens for issues #55/#56.
 *
 * Every control is a compact rounded rectangle. Pills (`Radii.pill`) are kept
 * only for single-word badges and avatars; they are never used for buttons.
 * Anything that draws a surface should take its radius from here instead of
 * inventing a local value.
 */
object Radii {
    /** Buttons, chips, inputs, segmented controls. */
    val control = 12.dp
    /** Cards, dialogs, thumbnails. */
    val card = 16.dp
    /** Bottom sheets. */
    val sheet = 22.dp
    /** Badges and avatars only. */
    val pill = 999.dp

    val controlShape = RoundedCornerShape(control)
    val cardShape = RoundedCornerShape(card)
    val sheetShape = RoundedCornerShape(sheet)
    val pillShape = RoundedCornerShape(pill)
}

/** Control heights. Nothing exceeds [lg] except the export CTA and the FAB. */
object ControlHeight {
    val sm = 32.dp
    val md = 36.dp
    val lg = 44.dp
    /** Primary export CTA in an export flow. */
    val export = 48.dp
    /** Floating action button. */
    val fab = 52.dp
}

/** 4 dp grid used for gutters and gaps. */
object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp

    /** Card gutter inside the editor (12 dp). */
    val editorGutter = md
    /** Card gutter on the workbench (16 dp). */
    val workbenchGutter = lg
}

/** Icon sizes: 18 normal controls, 20 active/emphasis, 24 media controls. */
object IconSize {
    val sm = 18.dp
    val md = 20.dp
    val lg = 24.dp
}

/** Text scale: 11 / 12 / 14 / 16 sp. */
object FontSize {
    val xs = 11.sp
    val sm = 12.sp
    val md = 14.sp
    val lg = 16.sp
}

/** Motion: short, ease-out, no bounce on buttons. */
object Motion {
    const val pressMs = 160
    const val sheetMs = 220
    const val chipMs = 120

    val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
}

/**
 * The single glass style used by [com.mymd.app.ui.components.GlassCard]:
 * 12 % white surface and an 18 % white hairline in dark mode; a near-opaque
 * white surface with the palette line in light mode.
 */
object GlassTokens {
    val radius = Radii.card

    fun surface(dark: Boolean): Color =
        if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.92f)

    fun border(dark: Boolean): Color =
        if (dark) Color.White.copy(alpha = 0.18f) else Palette.Line

    /** Secondary text stays at 4.5:1 or better on canvas and surface. */
    fun muted(dark: Boolean): Color = Palette.Muted
}