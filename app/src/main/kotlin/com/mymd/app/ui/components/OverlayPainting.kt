package com.mymd.app.ui.components

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.mymd.app.model.Clip
import com.mymd.app.model.TextBoxStyle
import com.mymd.app.model.TextDecor
import com.mymd.app.model.TextFillStyle
import com.mymd.app.model.TextLook
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TEXT_REFERENCE_WIDTH_PX
import com.mymd.app.model.resolveLook
import com.mymd.app.model.estimatedTextWidth
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.textFontPx
import com.mymd.app.model.TextAnimFrame
import com.mymd.app.render.TextAnimationEval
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
    anim: TextAnimFrame? = null,
): TextFrame {
    val frame = textFrameOf(text, centerX, centerY, frameWidthPx, frameHeightPx, placeholder)
    if (frame.isEmpty) return frame
    val scale = if (geometryScale > 0f) geometryScale
    else frameWidthPx / TEXT_REFERENCE_WIDTH_PX
    // RenderPlan resolves animation at plan time and passes the result as
    // [anim]; the local-time fallback keeps older call sites on the same
    // single implementation (issue #98).
    val frameAnim = anim ?: if (clipDurationMs > 0L) {
        TextAnimationEval.frameAt(text, localMs, clipDurationMs)
    } else {
        TextAnimFrame()
    }
    val opacity = (alpha * frameAnim.alpha).coerceIn(0f, 1f)
    val look = text.resolveLook()
    val lines = if (frameAnim.charFraction >= 1f) {
        frame.lines
    } else {
        revealCharacters(frame.lines, frameAnim.charFraction)
    }
    if (lines.all { it.isEmpty() }) return frame

    canvas.save()
    // Wipe/expand clip in the text box's resting coordinates.
    if (frameAnim.clipped) {
        canvas.clipRect(
            frame.left + frame.width * frameAnim.clipLeft,
            frame.top + frame.height * frameAnim.clipTop,
            frame.left + frame.width * frameAnim.clipRight,
            frame.top + frame.height * frameAnim.clipBottom,
        )
    }
    // Animated rise/shake and scale pivot on the text centre. The selection
    // frame is drawn by the caller from the un-animated [frame], so handles
    // never scale with the animation.
    if (frameAnim.scale != 1f) {
        canvas.scale(frameAnim.scale, frameAnim.scale, frame.centerX, frame.centerY)
    }
    val jitterY = frameAnim.riseDp * scale
    val jitterX = frameAnim.shakeDp * scale
    if (jitterX != 0f || jitterY != 0f) {
        canvas.translate(jitterX, jitterY)
    }
    canvas.rotate(rotation + frameAnim.rotationDeg, frame.centerX, frame.centerY)

    // Background / preset box first, behind shadow, stroke and fill.
    drawTextBox(canvas, frame, look, scale, opacity)

    val typeface = typefaceFor(look.fontFamily, look.bold, look.italic)
    val strokePx = look.strokePx.coerceIn(0, 8) * scale
    val shadowPx = look.shadowPx.coerceIn(0, 16) * scale
    val align = paintAlign(look.align)

    fun drawAll(paint: Paint) {
        lines.forEachIndexed { index, line ->
            if (line.isEmpty()) return@forEachIndexed
            val baseline = frame.top + index * frame.lineStep +
                (frame.lineStep - frame.fontPx * TEXT_LINE_HEIGHT_RATIO) / 2f +
                frame.fontPx * TEXT_ASCENT_RATIO
            val x = when (look.align.lowercase()) {
                "left", "左" -> frame.left
                "right", "右" -> frame.right
                else -> frame.centerX
            }
            canvas.drawText(line, x, baseline, paint)
        }
    }

    fun paintOf(
        style: Paint.Style,
        color: Int,
        alphaValue: Float = opacity,
        width: Float = 0f,
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface
        textSize = frame.fontPx
        this.style = style
        textAlign = align
        this.color = color
        this.alpha = (alphaValue * 255f).roundToInt().coerceIn(0, 255)
        if (width > 0f) {
            strokeWidth = width
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    }

    // Comic: red offset silhouette and a hard black offset shadow sit behind
    // everything else. Film/stamp etc. are box decorations drawn above.
    if (look.decor == TextDecor.COMIC) {
        look.accentColor?.let { accentHex ->
            parseColor(accentHex)?.let { accent ->
                val offset = 4f * scale
                canvas.save()
                canvas.translate(-offset, -offset)
                val p = paintOf(Paint.Style.FILL_AND_STROKE, accent, opacity, strokePx * 0.8f)
                drawAll(p)
                canvas.restore()
            }
        }
        if (look.hardShadowPx > 0) {
            val offset = look.hardShadowPx.coerceIn(0, 16) * scale
            canvas.save()
            canvas.translate(offset, offset)
            val shadowColor2 = parseColor(look.hardShadowColor ?: "#000000")
                ?: android.graphics.Color.BLACK
            val p = paintOf(Paint.Style.FILL_AND_STROKE, shadowColor2, opacity, strokePx * 0.8f)
            drawAll(p)
            canvas.restore()
        }
    }

    // Soft drop shadow (classic, gradient, neon etc.). Drawn as a separate
    // pass so gradient and dual-colour fills do not have to share a shader.
    if (shadowPx > 0f) {
        val shadow = parseColor(look.shadowColor) ?: android.graphics.Color.BLACK
        val p = paintOf(Paint.Style.FILL, shadow, opacity * 0.92f)
        p.setShadowLayer(shadowPx, shadowPx, shadowPx, modulate(shadow, opacity))
        drawAll(p)
    }

    // Neon: a blurred accent halo behind the glyphs.
    if (look.glowPx > 0) {
        val glow = parseColor(look.glowColor ?: look.colorHex) ?: android.graphics.Color.WHITE
        val radius = look.glowPx.coerceIn(1, 32) * scale
        val halo = paintOf(Paint.Style.FILL, glow, opacity)
        halo.setShadowLayer(radius, 0f, 0f, modulate(glow, opacity))
        drawAll(halo)
        val haloStroke = paintOf(
            Paint.Style.STROKE,
            glow,
            opacity,
            strokePx.coerceAtLeast(2f * scale),
        )
        haloStroke.setShadowLayer(radius, 0f, 0f, modulate(glow, opacity))
        drawAll(haloStroke)
    }

    // Optional white outer outline (描边 / 漫画).
    if (look.outerStrokePx > 0) {
        val outer = parseColor(look.outerStrokeColor ?: "#FFFFFF")
            ?: android.graphics.Color.WHITE
        drawAll(paintOf(Paint.Style.STROKE, outer, opacity, look.outerStrokePx * scale))
    }

    // Inner stroke.
    if (strokePx > 0f) {
        val stroke = parseColor(look.strokeColor) ?: android.graphics.Color.BLACK
        drawAll(paintOf(Paint.Style.STROKE, stroke, opacity, strokePx))
    }

    // Fill: solid, vertical gradient or top/bottom dual colour.
    val mainColor = parseColor(look.colorHex) ?: android.graphics.Color.WHITE
    when (look.fillStyle) {
        TextFillStyle.SOLID -> drawAll(paintOf(Paint.Style.FILL, mainColor, opacity))
        TextFillStyle.GRADIENT_VERTICAL -> {
            val second = parseColor(look.colorHex2 ?: look.colorHex) ?: mainColor
            val top = modulate(mainColor, opacity)
            val bottom = modulate(second, opacity)
            val colors: IntArray
            val positions: FloatArray?
            if (look.decor == TextDecor.GOLD) {
                colors = intArrayOf(lighten(top, 0.42f), top, bottom)
                positions = floatArrayOf(0f, 0.45f, 1f)
            } else {
                colors = intArrayOf(top, bottom)
                positions = null
            }
            val fill = paintOf(Paint.Style.FILL, android.graphics.Color.WHITE)
            fill.alpha = 255
            fill.shader = LinearGradient(
                frame.centerX,
                frame.top,
                frame.centerX,
                frame.bottom,
                colors,
                positions,
                Shader.TileMode.CLAMP,
            )
            drawAll(fill)
        }
        TextFillStyle.DUAL_SPLIT -> {
            val second = parseColor(look.colorHex2 ?: look.colorHex) ?: mainColor
            val topPaint = paintOf(Paint.Style.FILL, mainColor, opacity)
            val bottomPaint = paintOf(Paint.Style.FILL, second, opacity)
            lines.forEachIndexed { index, line ->
                if (line.isEmpty()) return@forEachIndexed
                val lineTop = frame.top + index * frame.lineStep
                val mid = lineTop + frame.lineStep * 0.5f
                val lineBottom = lineTop + frame.lineStep
                val baseline = lineTop +
                    (frame.lineStep - frame.fontPx * TEXT_LINE_HEIGHT_RATIO) / 2f +
                    frame.fontPx * TEXT_ASCENT_RATIO
                val x = when (look.align.lowercase()) {
                    "left", "左" -> frame.left
                    "right", "右" -> frame.right
                    else -> frame.centerX
                }
                canvas.save()
                canvas.clipRect(-1e5f, lineTop - frame.fontPx * 0.2f, 1e5f, mid)
                canvas.drawText(line, x, baseline, topPaint)
                canvas.restore()
                canvas.save()
                canvas.clipRect(-1e5f, mid, 1e5f, lineBottom + frame.fontPx * 0.2f)
                canvas.drawText(line, x, baseline, bottomPaint)
                canvas.restore()
            }
        }
    }

    if (look.boxStyle == TextBoxStyle.PAPER) {
        drawPaperCursor(canvas, frame, lines, look, scale, opacity)
    }

    canvas.restore()
    return frame
}

/** Draws the background box or preset decoration behind the glyphs. */
private fun drawTextBox(
    canvas: Canvas,
    frame: TextFrame,
    look: TextLook,
    scale: Float,
    opacity: Float,
) {
    if (look.boxStyle == TextBoxStyle.NONE) return
    val boxColor = parseColor(look.boxColor ?: return) ?: return
    val pad = frame.boxPadding
    val rect = RectF(
        frame.left - pad,
        frame.top - pad + frame.fontPx * 0.08f,
        frame.right + pad,
        frame.bottom + pad - frame.fontPx * 0.08f,
    )
    val alphaValue = (opacity * look.boxAlpha).coerceIn(0f, 1f)
    fun fill(color: Int, colorAlpha: Float = alphaValue): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
            alpha = (colorAlpha * 255f).roundToInt().coerceIn(0, 255)
        }
    fun line(color: Int, width: Float, colorAlpha: Float = alphaValue): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            alpha = (colorAlpha * 255f).roundToInt().coerceIn(0, 255)
            strokeWidth = width
            strokeJoin = Paint.Join.ROUND
        }
    val accent = parseColor(look.colorHex) ?: boxColor
    when (look.boxStyle) {
        TextBoxStyle.NONE -> Unit
        TextBoxStyle.ROUNDED -> {
            val radius = 6f * scale
            canvas.drawRoundRect(rect, radius, radius, fill(boxColor))
        }
        TextBoxStyle.PILL -> {
            val radius = rect.height() / 2f
            canvas.drawRoundRect(rect, radius, radius, fill(boxColor))
        }
        TextBoxStyle.STAMP -> {
            val radius = 4f * scale
            canvas.drawRoundRect(rect, radius, radius, fill(boxColor))
            val inset = 4f * scale
            val inner = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            canvas.drawRoundRect(rect, radius, radius, line(accent, 3f * scale))
            canvas.drawRoundRect(inner, radius * 0.6f, radius * 0.6f, line(accent, 1.5f * scale))
        }
        TextBoxStyle.FILM -> {
            canvas.drawRoundRect(rect, 2f * scale, 2f * scale, fill(boxColor))
            val holeH = (frame.fontPx * 0.13f).coerceAtLeast(2.5f * scale)
            val holeW = holeH * 1.45f
            val step = holeW * 2.15f
            val margin = holeH * 0.55f
            val holePaint = fill(parseColor(look.colorHex) ?: 0xFFFFF4D6.toInt(), opacity * 0.78f)
            var x = rect.left + margin
            while (x + holeW <= rect.right - margin + 0.01f) {
                val topHole = RectF(x, rect.top + holeH * 0.55f, x + holeW, rect.top + holeH * 1.55f)
                val bottomHole = RectF(
                    x,
                    rect.bottom - holeH * 1.55f,
                    x + holeW,
                    rect.bottom - holeH * 0.55f,
                )
                canvas.drawRoundRect(topHole, 1.5f * scale, 1.5f * scale, holePaint)
                canvas.drawRoundRect(bottomHole, 1.5f * scale, 1.5f * scale, holePaint)
                x += step
            }
        }
        TextBoxStyle.PAPER -> {
            val radius = 3f * scale
            canvas.drawRoundRect(rect, radius, radius, fill(boxColor))
            canvas.drawRoundRect(rect, radius, radius, line(0xFF8D6E63.toInt(), 1.5f * scale))
            val ruleY = rect.bottom - pad * 0.38f
            canvas.drawLine(
                rect.left + pad * 0.45f,
                ruleY,
                rect.right - pad * 0.45f,
                ruleY,
                line(0xFF8D6E63.toInt(), 1f * scale, opacity * 0.5f),
            )
        }
        TextBoxStyle.TAG -> {
            val radius = rect.height() / 2f
            canvas.drawRoundRect(rect, radius, radius, fill(boxColor))
            // Left-pointing tag tail plus the punched hole.
            val tail = Path()
            val tailH = rect.height() * 0.34f
            tail.moveTo(rect.left + 2f * scale, rect.centerY() - tailH)
            tail.lineTo(rect.left - 9f * scale, rect.centerY())
            tail.lineTo(rect.left + 2f * scale, rect.centerY() + tailH)
            tail.close()
            canvas.drawPath(tail, fill(boxColor))
            val holeR = (pad * 0.22f).coerceIn(2f * scale, 5f * scale)
            canvas.drawCircle(rect.left + pad * 0.62f, rect.centerY(), holeR, fill(0xFFFFFFFF.toInt(), opacity * 0.92f))
        }
    }
}

/** Small dark caret at the end of the last line for the 打字机 paper card. */
private fun drawPaperCursor(
    canvas: Canvas,
    frame: TextFrame,
    lines: List<String>,
    look: TextLook,
    scale: Float,
    opacity: Float,
) {
    val last = lines.lastOrNull { it.isNotEmpty() } ?: return
    val index = lines.indexOfLast { it.isNotEmpty() }
    val lineWidth = estimatedTextWidth(last, frame.fontPx)
    val x = when (look.align.lowercase()) {
        "left", "左" -> frame.left + lineWidth
        "right", "右" -> frame.right
        else -> frame.centerX + lineWidth / 2f
    }
    val baseline = frame.top + index * frame.lineStep +
        (frame.lineStep - frame.fontPx * TEXT_LINE_HEIGHT_RATIO) / 2f +
        frame.fontPx * TEXT_ASCENT_RATIO
    val cursorW = (frame.fontPx * 0.34f).coerceAtLeast(2f * scale)
    val cursorH = frame.fontPx * 0.14f
    val rect = RectF(
        x + frame.fontPx * 0.12f,
        baseline - cursorH,
        x + frame.fontPx * 0.12f + cursorW,
        baseline,
    )
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = parseColor(look.colorHex) ?: android.graphics.Color.DKGRAY
        alpha = (opacity * 220f).roundToInt().coerceIn(0, 255)
    }
    canvas.drawRect(rect, paint)
}

/** Multiplies [color]'s alpha channel by [alpha] (0..1). */
private fun modulate(color: Int, alpha: Float): Int {
    val a = (((color ushr 24) and 0xFF) * alpha.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (color and 0x00FFFFFF)
}

/** Moves a colour towards white by [amount] (0..1), keeping its alpha. */
private fun lighten(color: Int, amount: Float): Int {
    val t = amount.coerceIn(0f, 1f)
    val r = ((color ushr 16) and 0xFF)
    val g = ((color ushr 8) and 0xFF)
    val b = (color and 0xFF)
    val nr = (r + (255 - r) * t).roundToInt().coerceIn(0, 255)
    val ng = (g + (255 - g) * t).roundToInt().coerceIn(0, 255)
    val nb = (b + (255 - b) * t).roundToInt().coerceIn(0, 255)
    return (color and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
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
    anim: TextAnimFrame? = null,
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
    anim = anim,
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
