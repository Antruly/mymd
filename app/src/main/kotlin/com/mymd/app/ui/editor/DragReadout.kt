package com.mymd.app.ui.editor

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure formatting for the live value readouts (issue #69). Kept free of
 * Android imports so the chips' wording is covered by `testDebugUnitTest`.
 *
 * The labels follow the Capacut comparison: `X +1.2s`, `缩放 120%`,
 * `旋转 15°`, `不透明度 80%`, and for timeline drags `开始 00:03.4` plus the
 * delta in seconds.
 */

/** `m:ss.d`, one decimal: the format timeline chips use for a time. */
fun formatReadoutTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1000.0
    return String.format(Locale.US, "%d:%04.1f", minutes, seconds)
}

/** Signed delta with one decimal second: `+1.2s` / `-0.4s` / `0.0s`. */
fun formatReadoutDelta(deltaMs: Long): String {
    val seconds = deltaMs / 1000.0
    val sign = when {
        deltaMs > 0 -> "+"
        deltaMs < 0 -> "-"
        else -> ""
    }
    return String.format(Locale.US, "%s%.1fs", sign, abs(seconds))
}

/**
 * `开始 00:03.4  +1.2s` for a timeline drag. [anchorMs] is where the drag
 * started, [deltaMs] how far it moved.
 */
fun timelineReadout(anchorMs: Long, deltaMs: Long): String =
    "开始 ${formatReadoutTime(anchorMs)}  ${formatReadoutDelta(deltaMs)}"

/** `位移 +1.2s` for a grouped timeline drag. */
fun groupReadout(deltaMs: Long): String = "位移 ${formatReadoutDelta(deltaMs)}"

/** `缩放 120%` for an overlay scale gesture. */
fun scaleReadout(scale: Float): String = "缩放 ${(scale * 100f).roundToInt()}%"

/** `旋转 15°` for an overlay rotation gesture. */
fun rotationReadout(degrees: Float): String =
    "旋转 ${degrees.roundToInt()}°"

/** `不透明度 80%`. */
fun alphaReadout(alpha: Float): String = "不透明度 ${(alpha * 100f).roundToInt()}%"

/** `X +12%  Y -4%` for an overlay move, as a fraction of the picture. */
fun moveReadout(dxFraction: Float, dyFraction: Float): String {
    fun part(label: String, value: Float): String {
        val percent = (value * 100f).roundToInt()
        val sign = if (percent > 0) "+" else ""
        return "$label $sign$percent%"
    }
    return "${part("X", dxFraction)}  ${part("Y", dyFraction)}"
}

/** A floating chip's text and the overlay box it points at. */
data class OverlayReadout(val text: String, val box: androidx.compose.ui.geometry.Rect)

/** A timeline drag's chip: text, x and lane-top in strip pixels. */
data class TimelineReadout(val text: String, val atX: Float, val laneY: Float)

/**
 * A preview drag's snap state: per-axis snapped values and the guide line
 * positions as fractions of the picture (0.5 = centre, 0/1 = edges). Issue #69.
 */
data class PreviewSnap(val x: FrameSnap?, val y: FrameSnap?)
