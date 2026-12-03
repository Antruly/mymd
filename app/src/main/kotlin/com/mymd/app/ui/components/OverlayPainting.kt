package com.mymd.app.ui.components

import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Draws a text overlay without the interactive selection frame, using the same
 * font sizing and shadow as [TextOverlay]. [sizePx] is in picture pixels and
 * [previewHeight] the on-screen height of the letterboxed picture.
 */
fun DrawScope.drawTextOverlay(
    text: String,
    centerX: Float,
    centerY: Float,
    sizePx: Int,
    colorHex: String,
    alpha: Float,
    previewHeight: Float,
    referenceHeightPx: Float,
    bold: Boolean = true,
) {
    if (text.isEmpty() || previewHeight <= 0f || referenceHeightPx <= 0f) return
    val scale = previewHeight / referenceHeightPx
    val paint = android.graphics.Paint(
        android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG,
    ).apply {
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textSize = (sizePx * scale).coerceAtLeast(1f)
        textAlign = android.graphics.Paint.Align.CENTER
        color = android.graphics.Color.parseColor(
            colorHex.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) } ?: "#FFFFFF",
        )
        this.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        setShadowLayer(
            (sizePx * scale * 0.08f).coerceAtLeast(1f),
            2f * scale,
            2f * scale,
            android.graphics.Color.argb(115, 0, 0, 0),
        )
    }
    val cx = centerX.coerceIn(0f, 1f) * size.width
    val cy = centerY.coerceIn(0f, 1f) * size.height
    val metrics = paint.fontMetrics
    val baseline = cy - (metrics.ascent + metrics.descent) / 2f
    drawContext.canvas.nativeCanvas.save()
    drawContext.canvas.nativeCanvas.rotate(0f, cx, cy)
    drawContext.canvas.nativeCanvas.drawText(text, cx, baseline, paint)
    drawContext.canvas.nativeCanvas.restore()
}

/**
 * Draws an image sticker centred at normalised coordinates with the export's
 * `min(w, h) * 0.28 * scale` sizing rule, optionally rotated.
 */
fun DrawScope.drawStickerOverlay(
    bitmap: ImageBitmap?,
    centerX: Float,
    centerY: Float,
    scale: Float,
    alpha: Float,
    rotation: Float = 0f,
) {
    if (bitmap == null) return
    val side = minOf(size.width, size.height) * 0.28f * scale.coerceIn(0.15f, 3f)
    if (side <= 0f) return
    val cx = centerX.coerceIn(0f, 1f) * size.width
    val cy = centerY.coerceIn(0f, 1f) * size.height
    val left = cx - side / 2f
    val top = cy - side / 2f
    val canvas = drawContext.canvas.nativeCanvas
    canvas.save()
    canvas.rotate(rotation, cx, cy)
    drawImage(
        image = bitmap,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(bitmap.width, bitmap.height),
        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = IntSize(side.roundToInt().coerceAtLeast(1), side.roundToInt().coerceAtLeast(1)),
        alpha = alpha.coerceIn(0f, 1f),
    )
    canvas.restore()
}
