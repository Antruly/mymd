package com.mymd.app.ui.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.mymd.app.model.Clip
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TEXT_REFERENCE_WIDTH_PX
import com.mymd.app.model.estimatedTextWidth
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.textFontPx
import com.mymd.app.model.textAnimAt
import com.mymd.app.model.wrapTextLines
import kotlin.math.roundToInt

/** Line advance as a multiple of the font size; shared by frame and drawing. */
const val TEXT_LINE_HEIGHT_RATIO = 1.17f

/** Distance from the top of the text block to the first baseline. */
private const val TEXT_ASCENT_RATIO = 0.93f

/** One laid-out text block in picture (preview) pixels. */
data class TextFrame(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val lines: List<String>,
    val fontPx: Float,
    val lineStep: Float,
    val align: String,
    val boxPadding: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = lines.isEmpty() || width <= 0f || height <= 0f
}

/** Maps the three model families to the closest platform typeface. */
fun typefaceFor(fontFamily: String, bold: Boolean, italic: Boolean): Typeface {
    val base = when (fontFamily.lowercase()) {
        "serif" -> Typeface.SERIF
        "mono" -> Typeface.MONOSPACE
        else -> Typeface.SANS_SERIF
    }
    val style = when {
        bold && italic -> Typeface.BOLD_ITALIC
        bold -> Typeface.BOLD
        italic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }
    return Typeface.create(base, style)
}

/**
 * Lays out [text] centred on normalised ([centerX], [centerY]) of the picture.
 * Wrapping, font size and alignment here are the single source of truth that
 * [drawTextOverlay] and the exporter's `textfile=` both use. [placeholder]
 * substitutes for blank text so the user still sees something to double-tap.
 */
fun textFrameOf(
    text: TextOverlay,
    centerX: Float,
    centerY: Float,
    frameWidthPx: Float,
    frameHeightPx: Float,
    placeholder: String? = null,
): TextFrame {
    val content = text.text.ifBlank { placeholder.orEmpty() }
    val fontPx = textFontPx(text.sizePx, frameWidthPx)
    val scale = frameWidthPx / TEXT_REFERENCE_WIDTH_PX
    val pad = text.boxPaddingPx * scale
    if (content.isEmpty() || frameWidthPx <= 0f || frameHeightPx <= 0f) {
        return TextFrame(0f, 0f, 0f, 0f, emptyList(), fontPx, fontPx, text.align, pad)
    }
    val maxWidth = (frameWidthPx * text.maxWidthFrac.coerceIn(0.1f, 1f))
        .coerceAtLeast(fontPx)
    val lines = wrapTextLines(content, maxWidth) { estimatedTextWidth(it, fontPx) }
    val step = fontPx * TEXT_LINE_HEIGHT_RATIO * text.lineSpacing.coerceIn(0.8f, 1.6f)
    val blockHeight = step * (lines.size - 1) + fontPx * TEXT_LINE_HEIGHT_RATIO
    val width = lines.maxOf { estimatedTextWidth(it, fontPx) }.coerceAtLeast(1f)
    val cx = centerX.coerceIn(0f, 1f) * frameWidthPx
    val cy = centerY.coerceIn(0f, 1f) * frameHeightPx
    return TextFrame(
        left = cx - width / 2f,
        top = cy - blockHeight / 2f,
        right = cx + width / 2f,
        bottom = cy + blockHeight / 2f,
        lines = lines,
        fontPx = fontPx,
        lineStep = step,
        align = text.align,
        boxPadding = pad,
    )
}

/**
 * Draws a text overlay onto a picture-sized [canvas]. Shared by the Compose
 * preview (via `drawContext.canvas.nativeCanvas`) and bitmap paths, so geometry, colours,
 * stroke, shadow and box cannot drift from each other.
 *
 * [geometryScale] multiplies every pixel metric; callers pass
 * `frameWidth / 1080` (or let it derive from [frameWidthPx] when 0).
 * [localMs]/[clipDurationMs] drive the enter/exit/loop animation (issue #17);
 * passing the default 0/0 draws the resting pose.
 * Returns the laid-out frame for hit-testing and selection handles.
 */
fun drawTextOverlay(
    canvas: Canvas,
    text: TextOverlay,
    frameWidthPx: Float,
    frameHeightPx: Float,
    centerX: Float = 0.5f,
    centerY: Float = 0.5f,
    rotation: Float = 0f,
    alpha: Float = 1f,
    placeholder: String? = null,
    geometryScale: Float = 0f,
    localMs: Long = 0L,
    clipDurationMs: Long = 0L,
): TextFrame {
    val frame = textFrameOf(text, centerX, centerY, frameWidthPx, frameHeightPx, placeholder)
    if (frame.isEmpty) return frame
    val scale = if (geometryScale > 0f) geometryScale
    else frameWidthPx / TEXT_REFERENCE_WIDTH_PX
    val anim = textAnimAt(text, localMs, clipDurationMs)
    val opacity = (alpha * anim.alpha).coerceIn(0f, 1f)
    val color = parseColor(text.colorHex) ?: android.graphics.Color.WHITE
    // Typewriter: reveal only the first [charFraction] of the characters.
    val lines = if (anim.charFraction >= 1f) {
        frame.lines
    } else {
        revealCharacters(frame.lines, anim.charFraction)
    }
    if (lines.all { it.isEmpty() }) return frame

    canvas.save()
    // Animated rise/shake and scale pivot on the text centre. The selection
    // frame is drawn by the caller from the un-animated [frame], so handles
    // never scale with the animation.
    if (anim.scale != 1f) {
        canvas.scale(anim.scale, anim.scale, frame.centerX, frame.centerY)
    }
    val jitterY = anim.riseDp * scale
    val jitterX = anim.shakeDp * scale
    if (jitterX != 0f || jitterY != 0f) {
        canvas.translate(jitterX, jitterY)
    }
    canvas.rotate(rotation, frame.centerX, frame.centerY)

    // Background box first, behind stroke and fill.
    text.boxColor?.let { box ->
        parseColor(box)?.let { boxArgb ->
            val pad = frame.boxPadding
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                setColor(boxArgb)
                this.alpha = (opacity * 255f).roundToInt().coerceIn(0, 255)
            }
            val rect = RectF(
                frame.left - pad,
                frame.top - pad + frame.fontPx * 0.08f,
                frame.right + pad,
                frame.bottom + pad - frame.fontPx * 0.08f,
            )
            canvas.drawRoundRect(rect, 6f * scale, 6f * scale, paint)
        }
    }

    val typeface = typefaceFor(text.fontFamily, text.bold, text.italic)
    val strokePx = text.strokePx.coerceIn(0, 8) * scale
    val shadowPx = text.shadowPx.coerceIn(0, 16) * scale

    val fill = textPaint(typeface, frame.fontPx, color, opacity).apply {
        textAlign = paintAlign(text.align)
        if (shadowPx > 0f) {
            setShadowLayer(
                shadowPx,
                shadowPx,
                shadowPx,
                parseColor(text.shadowColor)?.let {
                    android.graphics.Color.argb(
                        (opacity * 255f).roundToInt().coerceIn(0, 255),
                        android.graphics.Color.red(it),
                        android.graphics.Color.green(it),
                        android.graphics.Color.blue(it),
                    )
                } ?: android.graphics.Color.argb(115, 0, 0, 0),
            )
        }
    }
    val stroke = if (strokePx > 0f) {
        textPaint(typeface, frame.fontPx, parseColor(text.strokeColor) ?: android.graphics.Color.BLACK, opacity)
            .apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                textAlign = paintAlign(text.align)
            }
    } else {
        null
    }

    lines.forEachIndexed { index, line ->
        if (line.isEmpty()) return@forEachIndexed
        val baseline = frame.top + index * frame.lineStep +
            (frame.lineStep - frame.fontPx * TEXT_LINE_HEIGHT_RATIO) / 2f +
            frame.fontPx * TEXT_ASCENT_RATIO
        val x = when (text.align.lowercase()) {
            "left", "左" -> frame.left
            "right", "右" -> frame.right
            else -> frame.centerX
        }
        stroke?.let { canvas.drawText(line, x, baseline, it) }
        canvas.drawText(line, x, baseline, fill)
    }

    canvas.restore()
    return frame
}

/**
 * Keeps the first `fraction` of the characters in [lines] (counted across
 * line breaks), blanking the rest. Used by the typewriter enter preset.
 */
private fun revealCharacters(lines: List<String>, fraction: Float): List<String> {
    var remaining = (lines.sumOf { it.length } * fraction).toInt()
    return lines.map { line ->
        if (remaining <= 0) {
            ""
        } else if (line.length <= remaining) {
            remaining -= line.length
            line
        } else {
            line.take(remaining).also { remaining = 0 }
        }
    }
}

private fun textPaint(
    typeface: Typeface,
    fontSizePx: Float,
    color: Int,
    opacity: Float,
): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    this.typeface = typeface
    textSize = fontSizePx
    this.color = color
    alpha = (opacity * 255f).roundToInt().coerceIn(0, 255)
}

private fun paintAlign(align: String): Paint.Align = when (align.lowercase()) {
    "left", "左" -> Paint.Align.LEFT
    "right", "右" -> Paint.Align.RIGHT
    else -> Paint.Align.CENTER
}

private fun parseColor(hex: String): Int? = runCatching {
    android.graphics.Color.parseColor(hex)
}.getOrNull()

/**
 * Compose-scope wrapper around [drawTextOverlay]. The selection frame and
 * handles are drawn separately by the editor.
 */
fun DrawScope.drawTextOverlay(
    text: TextOverlay,
    centerX: Float,
    centerY: Float,
    alpha: Float,
    rotation: Float = 0f,
    placeholder: String? = null,
    localMs: Long = 0L,
    clipDurationMs: Long = 0L,
): TextFrame = drawTextOverlay(
    canvas = drawContext.canvas.nativeCanvas,
    text = text,
    frameWidthPx = size.width,
    frameHeightPx = size.height,
    centerX = centerX,
    centerY = centerY,
    rotation = rotation,
    alpha = alpha,
    placeholder = placeholder,
    localMs = localMs,
    clipDurationMs = clipDurationMs,
)

/**
 * Draws an image sticker centred at normalised coordinates with the export's
 * `frameWidth * 0.25 * scale` sizing rule, optionally rotated.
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
    val side = stickerSidePx(size.width, scale)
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

/**
 * Draws either a bundled vector sticker or an imported bitmap, using one
 * geometry rule so preview and export agree (issue #6). [bitmap] may be null
 * while an imported image is still decoding.
 */
fun DrawScope.drawStickerClip(clip: Clip, bitmap: ImageBitmap?) {
    val asset = clip.stickerAsset
    if (asset != null) {
        val side = stickerSidePx(size.width, clip.transform.scale)
        if (side <= 0f) return
        val cx = (0.5f + clip.transform.x).coerceIn(0f, 1f) * size.width
        val cy = (0.5f + clip.transform.y).coerceIn(0f, 1f) * size.height
        drawBuiltinSticker(
            canvas = drawContext.canvas.nativeCanvas,
            id = asset,
            left = cx - side / 2f,
            top = cy - side / 2f,
            side = side,
            rotation = clip.transform.rotation,
            alpha = clip.transform.alpha,
        )
    } else {
        drawStickerOverlay(
            bitmap = bitmap,
            centerX = 0.5f + clip.transform.x,
            centerY = 0.5f + clip.transform.y,
            scale = clip.transform.scale,
            alpha = clip.transform.alpha,
            rotation = clip.transform.rotation,
        )
    }
}

/** Rotates [point] around [pivot] by [degrees]; used for handle hit-testing. */
fun rotatePoint(point: Offset, pivot: Offset, degrees: Float): Offset {
    if (degrees == 0f) return point
    val radians = Math.toRadians(degrees.toDouble())
    val cos = kotlin.math.cos(radians).toFloat()
    val sin = kotlin.math.sin(radians).toFloat()
    val dx = point.x - pivot.x
    val dy = point.y - pivot.y
    return Offset(pivot.x + dx * cos - dy * sin, pivot.y + dx * sin + dy * cos)
}
