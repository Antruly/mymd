package com.mymd.app.ui.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.mymd.app.data.FontStore
import com.mymd.app.model.Clip
import com.mymd.app.model.TextBubble
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TEXT_REFERENCE_WIDTH_PX
import com.mymd.app.model.estimatedTextWidth
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.textFontPx
import com.mymd.app.model.textAnimAt
import com.mymd.app.model.wrapTextLines
import kotlin.math.roundToInt

/**
 * Line advance as a multiple of the font size; shared by frame and drawing.
 * The value and the layout live in `model/TextLayout.kt`, so the render plan,
 * the preview and the exporter cannot drift (issue #73).
 */
const val TEXT_LINE_HEIGHT_RATIO = com.mymd.app.model.TEXT_LINE_HEIGHT_RATIO

/** The shared text block, exported under its historical name (issue #73). */
typealias TextFrame = com.mymd.app.model.TextFrame

/** Distance from the top of the text block to the first baseline. */
private const val TEXT_ASCENT_RATIO = 0.93f

/**
 * Maps the three built-in model families to the closest platform typeface and
 * resolves `custom:<name>` imports from app files (issue #96).
 */
fun typefaceFor(fontFamily: String, bold: Boolean, italic: Boolean): Typeface {
    if (FontStore.isCustom(fontFamily)) {
        FontStore.typefaceFor(fontFamily, bold, italic)?.let { return it }
    }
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
): TextFrame = com.mymd.app.model.textFrameOf(
    text,
    centerX,
    centerY,
    frameWidthPx,
    frameHeightPx,
    placeholder,
)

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

    // Background first, behind shadow, stroke and fill: a bubble (four
    // presets) or the plain rounded background box (issue #96).
    drawTextBackdrop(canvas, frame, text, opacity, scale)

    val typeface = typefaceFor(text.fontFamily, text.bold, text.italic)
    val strokePx = text.strokePx.coerceIn(0, 8) * scale
    val shadowPx = text.shadowPx.coerceIn(0, 16) * scale

    val fill = textPaint(typeface, frame.fontPx, color, opacity)
    val stroke = if (strokePx > 0f) {
        textPaint(typeface, frame.fontPx, parseColor(text.strokeColor) ?: android.graphics.Color.BLACK, opacity)
            .apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
    } else {
        null
    }
    // Shadow is drawn as its own pass so it stays independent of the stroke
    // width and colour. Zero offsets keep the legacy diagonal drop shadow.
    val shadow = if (text.shadowPx > 0) {
        val shadowArgb = parseColor(text.shadowColor)?.let { shadowColor ->
            android.graphics.Color.argb(
                android.graphics.Color.alpha(shadowColor),
                android.graphics.Color.red(shadowColor),
                android.graphics.Color.green(shadowColor),
                android.graphics.Color.blue(shadowColor),
            )
        } ?: android.graphics.Color.argb(115, 0, 0, 0)
        val paint = textPaint(typeface, frame.fontPx, shadowArgb, opacity).apply {
            setShadowLayer(shadowPx, 0f, 0f, shadowArgb)
        }
        val legacy = text.shadowOffsetX == 0 && text.shadowOffsetY == 0
        paint to (
            (if (legacy) text.shadowPx else text.shadowOffsetX) * scale to
                (if (legacy) text.shadowPx else text.shadowOffsetY) * scale
            )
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
        shadow?.let { (paint, offset) ->
            drawLineText(
                canvas, line, x + offset.first, baseline + offset.second,
                text.align, frame.letterSpacingPx, paint,
            )
        }
        stroke?.let {
            drawLineText(canvas, line, x, baseline, text.align, frame.letterSpacingPx, it)
        }
        drawLineText(canvas, line, x, baseline, text.align, frame.letterSpacingPx, fill)
    }

    canvas.restore()
    return frame
}

/** Default translucent fill for a bubble when [TextOverlay.boxColor] is null. */
private const val DEFAULT_BUBBLE_COLOR = "#CC101010"

/**
 * Draws the background block or one of the four bubble shapes behind the
 * shared text frame. Only the shape differs; padding and colours come from
 * [TextOverlay] so preview and GL export share one drawing path.
 */
private fun drawTextBackdrop(
    canvas: Canvas,
    frame: TextFrame,
    text: TextOverlay,
    opacity: Float,
    scale: Float,
) {
    val bubble = TextBubble.of(text.bubbleStyle)
    val boxColor = text.boxColor?.let(::parseColor)
    if (bubble == TextBubble.NONE) {
        if (boxColor == null) return
        val pad = frame.boxPadding
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = boxColor
            alpha = (opacity * android.graphics.Color.alpha(boxColor)).roundToInt().coerceIn(0, 255)
        }
        val rect = RectF(
            frame.left - pad,
            frame.top - pad + frame.fontPx * 0.08f,
            frame.right + pad,
            frame.bottom + pad - frame.fontPx * 0.08f,
        )
        canvas.drawRoundRect(rect, 6f * scale, 6f * scale, paint)
        return
    }
    val fillArgb = boxColor ?: (parseColor(DEFAULT_BUBBLE_COLOR) ?: android.graphics.Color.BLACK)
    val pad = frame.boxPadding + frame.fontPx * 0.18f
    val tail = if (bubble == TextBubble.SPEECH) frame.fontPx * 0.35f else 0f
    val rect = RectF(
        frame.left - pad,
        frame.top - pad,
        frame.right + pad,
        frame.bottom + pad - tail,
    )
    val alpha = (opacity * android.graphics.Color.alpha(fillArgb)).roundToInt().coerceIn(0, 255)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillArgb
        this.alpha = alpha
    }
    when (bubble) {
        TextBubble.ROUND -> {
            val radius = frame.fontPx * 0.38f
            canvas.drawRoundRect(rect, radius, radius, fill)
        }
        TextBubble.CAPSULE -> {
            val radius = minOf(rect.height(), rect.width()) / 2f
            canvas.drawRoundRect(rect, radius, radius, fill)
        }
        TextBubble.SPEECH -> {
            val radius = frame.fontPx * 0.32f
            canvas.drawRoundRect(rect, radius, radius, fill)
            val tailPath = Path().apply {
                val x0 = rect.left + pad + frame.fontPx * 0.35f
                val x1 = x0 + frame.fontPx * 0.55f
                moveTo(x0, rect.bottom - 1f)
                lineTo(x1, rect.bottom - 1f)
                lineTo(x0 + frame.fontPx * 0.08f, rect.bottom + tail)
                close()
            }
            canvas.drawPath(tailPath, fill)
        }
        TextBubble.FRAME -> {
            val radius = frame.fontPx * 0.20f
            canvas.drawRoundRect(rect, radius, radius, fill)
            val borderColor = parseColor("#FFFFFF") ?: android.graphics.Color.WHITE
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = borderColor
                this.alpha = (opacity * 0.9f * 255f).roundToInt().coerceIn(0, 255)
                strokeWidth = (frame.fontPx * 0.09f).coerceAtLeast(2f * scale)
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawRoundRect(rect, radius, radius, border)
        }
        else -> canvas.drawRoundRect(rect, frame.fontPx * 0.38f, frame.fontPx * 0.38f, fill)
    }
}

/**
 * Draws one line anchored at [x] according to [align]. With zero letter
 * spacing the whole line is one `drawText` (keeping kerning); positive spacing
 * lays out code points with `frame.letterSpacingPx` between them.
 */
private fun drawLineText(
    canvas: Canvas,
    line: String,
    x: Float,
    baseline: Float,
    align: String,
    spacingPx: Float,
    paint: Paint,
) {
    if (spacingPx <= 0f) {
        paint.textAlign = paintAlign(align)
        canvas.drawText(line, x, baseline, paint)
        return
    }
    val pieces = ArrayList<String>()
    var index = 0
    while (index < line.length) {
        val codePoint = line.codePointAt(index)
        val count = Character.charCount(codePoint)
        pieces += line.substring(index, index + count)
        index += count
    }
    val widths = FloatArray(pieces.size) { paint.measureText(pieces[it]) }
    var total = spacingPx * (pieces.size - 1).coerceAtLeast(0)
    for (width in widths) total += width
    var cursor = when (align.lowercase()) {
        "left", "左" -> x
        "right", "右" -> x - total
        else -> x - total / 2f
    }
    paint.textAlign = Paint.Align.LEFT
    pieces.forEachIndexed { i, piece ->
        canvas.drawText(piece, cursor, baseline, paint)
        cursor += widths[i] + spacingPx
    }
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
    alpha = (opacity * android.graphics.Color.alpha(color)).roundToInt().coerceIn(0, 255)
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

/**
 * Rotates [point] around [pivot] by [degrees]. Kept as the shared entry point
 * for overlay code; the implementation lives with the rest of the overlay
 * geometry so drawing and hit-testing cannot disagree (issue #35).
 */
fun rotatePoint(point: Offset, pivot: Offset, degrees: Float): Offset =
    com.mymd.app.ui.editor.rotateAround(point, pivot, degrees)
