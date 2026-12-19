package com.mymd.app.model

/**
 * One laid-out text block in **frame pixels**, shared by the editor preview,
 * the GL overlay canvas and the export plan (issue #73).
 *
 * The geometry rules (font scaling, wrapping, line height, box padding) live
 * here and nowhere else: `textFrameOf` is the single implementation, the
 * Compose overlay draws it and `RenderPlanBuilder` turns it into a layer rect.
 *
 * Pure Kotlin (no Android imports) so it runs in `testDebugUnitTest`.
 */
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
    /** Extra advance between adjacent characters, already scaled to frame pixels. */
    val letterSpacingPx: Float = 0f,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = lines.isEmpty() || width <= 0f || height <= 0f
}

/** Line advance as a multiple of the font size; shared by frame and drawing. */
const val TEXT_LINE_HEIGHT_RATIO = 1.17f

/**
 * Lays out [text] centred on normalised ([centerX], [centerY]) of a frame
 * `frameWidthPx` × `frameHeightPx` pixels. [placeholder] substitutes for
 * blank text so the user still sees something to double-tap.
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
    val letterSpacingPx = fontPx * text.letterSpacing.coerceIn(0f, MAX_TEXT_LETTER_SPACING)
    if (content.isEmpty() || frameWidthPx <= 0f || frameHeightPx <= 0f) {
        return TextFrame(
            0f, 0f, 0f, 0f, emptyList(), fontPx, fontPx, text.align, pad, letterSpacingPx,
        )
    }
    val maxWidth = (frameWidthPx * text.maxWidthFrac.coerceIn(0.1f, 1f))
        .coerceAtLeast(fontPx)
    val lines = wrapTextLines(content, maxWidth) {
        estimatedTextWidth(it, fontPx, letterSpacingPx)
    }
    val step = fontPx * TEXT_LINE_HEIGHT_RATIO * text.lineSpacing.coerceIn(0.8f, 1.6f)
    val blockHeight = step * (lines.size - 1) + fontPx * TEXT_LINE_HEIGHT_RATIO
    val width = lines.maxOf { estimatedTextWidth(it, fontPx, letterSpacingPx) }
        .coerceAtLeast(1f)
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
        letterSpacingPx = letterSpacingPx,
    )
}
