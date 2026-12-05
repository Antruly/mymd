package com.mymd.app.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.mymd.app.ui.editor.HANDLE_VISUAL_DP
import com.mymd.app.ui.editor.OverlayHandle
import com.mymd.app.ui.editor.PictureRect
import com.mymd.app.ui.editor.handlePositions
import com.mymd.app.ui.editor.rotateAround
import com.mymd.app.ui.editor.toScreen
import com.mymd.app.ui.theme.Palette

/**
 * Draws the dashed selection frame and the selected handles for any overlay.
 * The positions come from [com.mymd.app.ui.editor.handlePositions], the same
 * list the hit test uses, so what the user sees is exactly what they can grab
 * (issues #35, #69).
 *
 * [box] is normalised picture coordinates, [rotationDeg] rotates the frame in
 * screen space, and [densityPx] converts the dp handle metrics to pixels.
 * [handles] is the visible set: corners + rotation for text and the mosaic
 * rect, all eight plus rotation for PIP.
 */
fun DrawScope.drawOverlaySelection(
    picture: PictureRect,
    box: Rect,
    rotationDeg: Float,
    accent: Color,
    densityPx: Float,
    selectedHandle: OverlayHandle? = null,
    /** False for renderers (the ffmpeg mosaic path) that cannot rotate. */
    showRotation: Boolean = true,
    handles: Set<OverlayHandle> = OverlayHandle.CORNERS_AND_ROTATION,
) {
    if (picture.width <= 0f || picture.height <= 0f) return
    val pivot = toScreen(box.center.x, box.center.y, picture)
    val topLeft = toScreen(box.left, box.top, picture)
    val bottomRight = toScreen(box.right, box.bottom, picture)
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
    rotate(rotationDeg, pivot) {
        drawRect(
            color = accent,
            topLeft = topLeft,
            size = Size(
                (bottomRight.x - topLeft.x).coerceAtLeast(0f),
                (bottomRight.y - topLeft.y).coerceAtLeast(0f),
            ),
            style = Stroke(width = 2f, pathEffect = dash),
        )
    }
    val visible = if (showRotation) handles else handles - OverlayHandle.ROTATION
    val positions = handlePositions(picture, box, rotationDeg, densityPx, visible)
    val rotateHandle = positions.firstOrNull { it.handle == OverlayHandle.ROTATION }
    if (rotateHandle != null && showRotation) {
        val topCentre = rotateAround(
            toScreen(box.center.x, box.top, picture),
            pivot,
            rotationDeg,
        )
        drawLine(accent, topCentre, rotateHandle.point, strokeWidth = 2f)
    }
    positions.forEach { placed ->
        drawHandle(placed.point, accent, densityPx, selectedHandle == placed.handle)
    }
}

/** One 20 dp handle: white disc, accent centre, optional selection ring. */
private fun DrawScope.drawHandle(
    center: Offset,
    accent: Color,
    densityPx: Float,
    selected: Boolean,
) {
    val radius = HANDLE_VISUAL_DP * densityPx / 2f
    drawCircle(Color.White, radius, center)
    drawCircle(accent, radius * 0.55f, center)
    if (selected) {
        drawCircle(
            color = accent,
            radius = radius + 2f * densityPx,
            center = center,
            style = Stroke(width = 2f * densityPx),
        )
    }
}

/**
 * The floating live-value chip shown above a manipulated overlay (issue #69):
 * a rounded surface with an accent hairline and monospaced 12 sp text.
 * [anchor] is the box's top centre in canvas pixels; the chip is clamped to the
 * canvas and flips below the anchor when there is no room above.
 */
fun DrawScope.drawReadoutChip(
    text: String,
    anchor: Offset,
    densityPx: Float,
    accent: Color = Palette.Accent,
) {
    if (text.isEmpty()) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 12f * densityPx
        color = Palette.Ink.toArgb()
    }
    val padX = 8f * densityPx
    val padY = 5f * densityPx
    val width = paint.measureText(text) + padX * 2f
    val height = paint.fontMetrics.let { (it.descent - it.ascent) + padY * 2f }
    val margin = 4f * densityPx
    val left = (anchor.x - width / 2f).coerceIn(margin, (size.width - width - margin).coerceAtLeast(margin))
    var top = anchor.y - height - 10f * densityPx
    if (top < margin) top = anchor.y + 10f * densityPx
    drawRoundRect(
        color = Palette.Surface.copy(alpha = 0.94f),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f * densityPx),
    )
    drawRoundRect(
        color = accent.copy(alpha = 0.8f),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f * densityPx),
        style = Stroke(width = 1f * densityPx),
    )
    val baseline = top + padY - paint.fontMetrics.ascent
    drawContext.canvas.nativeCanvas.drawText(text, left + padX, baseline, paint)
}

/**
 * A 1 px accent snap line plus a small label (播放头 / 边缘 / 中心), used by the
 * preview's frame snapping and by the timeline's snap indicator (issue #69).
 */
fun DrawScope.drawSnapLine(
    xPx: Float?,
    yPx: Float?,
    label: String,
    densityPx: Float,
    color: Color = Palette.Accent2,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 11f * densityPx
        this.color = Palette.Ink.toArgb()
    }
    val labelWidth = paint.measureText(label) + 10f * densityPx
    val labelHeight = (paint.fontMetrics.descent - paint.fontMetrics.ascent) + 6f * densityPx
    val x = xPx?.coerceIn(0f, size.width)
    val y = yPx?.coerceIn(0f, size.height)
    if (x != null) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
    }
    if (y != null) {
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    }
    val anchorX = x ?: (size.width / 2f)
    val anchorY = y ?: (size.height / 2f)
    val left = (anchorX + 4f * densityPx)
        .coerceAtMost((size.width - labelWidth - 2f).coerceAtLeast(2f))
    val top = (anchorY - labelHeight / 2f).coerceIn(2f, (size.height - labelHeight - 2f).coerceAtLeast(2f))
    drawRoundRect(
        color = Palette.Surface.copy(alpha = 0.92f),
        topLeft = Offset(left, top),
        size = Size(labelWidth, labelHeight),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * densityPx),
    )
    val baseline = top + 3f * densityPx - paint.fontMetrics.ascent
    drawContext.canvas.nativeCanvas.drawText(label, left + 5f * densityPx, baseline, paint)
}
