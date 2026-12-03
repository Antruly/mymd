package com.mymd.app.edit

import java.util.Locale
import kotlin.math.roundToInt

/** Normalised crop region, 0..1 of the frame. */
data class MosaicRect(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * Sticker draw rect in output pixels (top-left + size) and the optional display
 * window. [alpha] is 0..1; ffmpeg rounds it to two decimals.
 */
data class StickerSpec(
    val path: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val startMs: Long,
    val endMs: Long,
    val alpha: Float,
)

/**
 * Text overlay in normalised picture coordinates. The centre is 0..1 of the
 * frame; [sizePx] and the style pixel sizes are relative to a 1080-wide frame
 * (SPEC §6.1), [frameWidth] the actual output width, [colorHex] is `#RRGGBB`
 * and [textFile] is a temporary UTF-8 file holding the literal text so quotes
 * and colons in user input can never break the filter graph.
 */
data class TextSpec(
    val text: String,
    val cx: Float,
    val cy: Float,
    val sizePx: Int,
    val colorHex: String,
    val alpha: Float,
    val startMs: Long,
    val endMs: Long,
    val textFile: String,
    val fontFamily: String = "sans",
    val bold: Boolean = true,
    val italic: Boolean = false,
    val strokePx: Int = 0,
    val strokeColor: String = "#000000",
    val shadowPx: Int = 0,
    val shadowColor: String = "#000000",
    val boxColor: String? = null,
    val boxPaddingPx: Int = 12,
    val align: String = "center",
    val lineSpacing: Float = 1.0f,
    val frameWidth: Int = 1080,
)

/**
 * Font file mapping shared by the exporter and the preview: the same three
 * families map onto the closest system file, with a bold variant first when
 * requested and available. Candidate paths are Android system fonts.
 */
object TextFonts {

    fun candidates(fontFamily: String, bold: Boolean = false, italic: Boolean = false): List<String> {
        val style = if (bold && italic) "BoldItalic" else if (bold) "Bold" else if (italic) "Italic" else "Regular"
        val names = when (fontFamily.lowercase()) {
            "serif" -> listOf(
                "/system/fonts/NotoSerifCJK-$style.ttc",
                "/system/fonts/NotoSerifCJK-Regular.ttc",
                "/system/fonts/NotoSerif-$style.ttf",
                "/system/fonts/NotoSerif-Regular.ttf",
            )
            "mono" -> listOf(
                "/system/fonts/DroidSansMono.ttf",
                "/system/fonts/CutiveMono.ttf",
                "/system/fonts/NotoSansMono-$style.ttf",
                "/system/fonts/NotoSansMono-Regular.ttf",
            )
            else -> listOf(
                "/system/fonts/NotoSansCJK-$style.ttc",
                "/system/fonts/NotoSansCJK-Regular.ttc",
                "/system/fonts/NotoSansSC-$style.otf",
                "/system/fonts/NotoSansSC-Regular.otf",
                "/system/fonts/DroidSansFallback.ttf",
            )
        }
        return names.distinct()
    }

    /** First candidate accepted by [exists], or null when the device has none. */
    fun resolve(
        fontFamily: String,
        bold: Boolean = false,
        italic: Boolean = false,
        exists: (String) -> Boolean,
    ): String? = candidates(fontFamily, bold, italic).firstOrNull(exists)
}

/** Pure ffmpeg command builder. No Android imports: unit-testable on the JVM. */
object EditPlan {

    private val SAFE_ARG = Regex("[A-Za-z0-9._:/=@%+-]+")
    private val COLOR_HEX = Regex("#[0-9A-Fa-f]{6}")
    private val COMMON_ENCODE = listOf(
        "-c:v", "libx264",
        "-preset", "veryfast",
        "-crf", "21",
        "-c:a", "copy",
        "-movflags", "+faststart",
    )

    /** 3500 -> "3.500" */
    fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    /** x, y, w, h in pixels: clamped to the frame, forced even, w/h >= 2. */
    fun pixelRect(rect: MosaicRect, videoWidth: Int, videoHeight: Int): IntArray {
        require(rect.left.isFinite() && rect.top.isFinite() &&
            rect.width.isFinite() && rect.height.isFinite()) {
            "rect values must be finite"
        }
        require(videoWidth >= 2 && videoHeight >= 2) { "video size must be at least 2x2" }

        val left = rect.left.coerceIn(0f, 1f)
        val top = rect.top.coerceIn(0f, 1f)
        val width = rect.width.coerceIn(0f, 1f)
        val height = rect.height.coerceIn(0f, 1f)

        val x = evenDown((left * videoWidth).roundToInt().coerceIn(0, videoWidth - 2))
        val y = evenDown((top * videoHeight).roundToInt().coerceIn(0, videoHeight - 2))
        val w = evenDown((width * videoWidth).roundToInt().coerceIn(2, videoWidth - x))
            .coerceAtLeast(2)
        val h = evenDown((height * videoHeight).roundToInt().coerceIn(2, videoHeight - y))
            .coerceAtLeast(2)
        return intArrayOf(x, y, w, h)
    }

    fun trimCopyArgs(input: String, output: String, startMs: Long, endMs: Long): List<String> {
        requireTrim(input, output, startMs, endMs)
        return listOf(
            "-y",
            "-ss", seconds(startMs),
            "-to", seconds(endMs),
            "-i", input,
            "-map", "0:v:0",
            "-map", "0:a?",
            "-c", "copy",
            "-avoid_negative_ts", "make_zero",
            output,
        )
    }

    fun trimReencodeArgs(input: String, output: String, startMs: Long, endMs: Long): List<String> {
        requireTrim(input, output, startMs, endMs)
        return listOf(
            "-y",
            "-ss", seconds(startMs),
            "-to", seconds(endMs),
            "-i", input,
            "-map", "0:v:0",
            "-map", "0:a?",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "23",
            "-c:a", "aac",
            "-movflags", "+faststart",
            output,
        )
    }

    fun mosaicArgs(
        input: String,
        output: String,
        rect: MosaicRect,
        blockPx: Int,
        videoWidth: Int,
        videoHeight: Int,
    ): List<String> {
        requirePaths(input, output)
        val block = requireBlock(blockPx)
        val (x, y, w, h) = pix(rect, videoWidth, videoHeight)
        val filter = "[0:v]split=2[base][c];" +
            "[c]crop=$w:$h:$x:$y,pixelize=w=$block:h=$block[m];" +
            "[base][m]overlay=$x:$y[v]"
        return mosaicArgsFor(input, output, filter)
    }

    fun mosaicFallbackArgs(
        input: String,
        output: String,
        rect: MosaicRect,
        blockPx: Int,
        videoWidth: Int,
        videoHeight: Int,
    ): List<String> {
        requirePaths(input, output)
        val block = requireBlock(blockPx)
        val (x, y, w, h) = pix(rect, videoWidth, videoHeight)
        val n = maxOf(2, (w.toDouble() / block).roundToInt())
        val filter = "[0:v]split=2[base][c];" +
            "[c]crop=$w:$h:$x:$y,scale=iw/$n:ih/$n,scale=$w:$h[m];" +
            "[base][m]overlay=$x:$y[v]"
        return mosaicArgsFor(input, output, filter)
    }

    /**
     * Overlays one PNG sticker over the whole video, optionally limited to
     * `[startMs, endMs]`. The sticker is drawn at its top-left pixel position.
     */
    fun stickerArgs(
        input: String,
        sticker: StickerSpec,
        output: String,
        durationMs: Long,
    ): List<String> {
        requirePaths(input, output)
        require(sticker.path.isNotBlank()) { "sticker path must not be blank" }
        val (x, y, w, h) = stickerPixels(sticker)
        val (start, end) = window(sticker.startMs, sticker.endMs, durationMs)
        val alpha = alphaText(sticker.alpha)
        val filter = "[1:v]scale=$w:$h,format=rgba,colorchannelmixer=aa=$alpha[st];" +
            "[0:v][st]overlay=$x:$y:enable=between(t\\,${seconds(start)}\\,${seconds(end)})[v]"
        return listOf(
            "-y",
            "-i", input,
            "-i", sticker.path,
            "-filter_complex", filter,
            "-map", "[v]",
            "-map", "0:a?",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "20",
            "-c:a", "copy",
            "-movflags", "+faststart",
            output,
        )
    }

    /**
     * Mosaic region first, then the sticker on top of the mosaic output. Both
     * chains share the same video stream; the sticker comes from input 1.
     */
    fun mosaicAndStickerArgs(
        input: String,
        rect: MosaicRect,
        blockPx: Int,
        videoWidth: Int,
        videoHeight: Int,
        sticker: StickerSpec,
        durationMs: Long,
        output: String,
    ): List<String> {
        requirePaths(input, output)
        require(sticker.path.isNotBlank()) { "sticker path must not be blank" }
        val block = requireBlock(blockPx)
        val (mx, my, mw, mh) = pix(rect, videoWidth, videoHeight)
        val (sx, sy, sw, sh) = stickerPixels(sticker)
        val (start, end) = window(sticker.startMs, sticker.endMs, durationMs)
        val alpha = alphaText(sticker.alpha)
        val filter = "[0:v]split=2[base][c];" +
            "[c]crop=$mw:$mh:$mx:$my,pixelize=w=$block:h=$block[m];" +
            "[base][m]overlay=$mx:$my[v0];" +
            "[1:v]scale=$sw:$sh,format=rgba,colorchannelmixer=aa=$alpha[st];" +
            "[v0][st]overlay=$sx:$sy:enable=between(t\\,${seconds(start)}\\,${seconds(end)})[v]"
        return listOf(
            "-y",
            "-i", input,
            "-i", sticker.path,
            "-filter_complex", filter,
            "-map", "[v]",
            "-map", "0:a?",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "21",
            "-c:a", "copy",
            "-movflags", "+faststart",
            output,
        )
    }

    /**
     * Draws one text overlay with `drawtext`. The literal string lives in
     * [TextSpec.textFile] so quotes/colons in user input never reach the
     * filter graph. Font and temp file paths are single-quoted inside the
     * filter, which survives ffmpeg-kit's argument parser intact.
     */
    fun textArgs(
        input: String,
        text: TextSpec,
        output: String,
        fontFile: String,
        durationMs: Long,
    ): List<String> {
        requirePaths(input, output)
        val (start, end) = window(text.startMs, text.endMs, durationMs)
        val filter = "${drawtext(text, fontFile, start, end)}[v]"
        return filterArgs(input, filter, output)
    }

    /**
     * Mosaic region, then sticker, then text, all in one pass, in that fixed
     * order. Sticker and text are optional; the mosaic chain is always part of
     * this variant because callers use [textArgs] / [stickerArgs] for the
     * mosaic-free cases.
     */
    fun mosaicStickerTextArgs(
        input: String,
        rect: MosaicRect,
        blockPx: Int,
        videoWidth: Int,
        videoHeight: Int,
        sticker: StickerSpec?,
        text: TextSpec?,
        fontFile: String,
        durationMs: Long,
        output: String,
    ): List<String> {
        requirePaths(input, output)
        require(sticker != null || text != null) { "at least one overlay is required" }
        val block = requireBlock(blockPx)

        val chain = StringBuilder()
        chain.append("[0:v]split=2[base][c];")
        val (mx, my, mw, mh) = pix(rect, videoWidth, videoHeight)
        chain.append("[c]crop=$mw:$mh:$mx:$my,pixelize=w=$block:h=$block[m];")

        // Segments are joined with ';'. Every intermediate pad is named and
        // consumed by exactly one later segment; text always consumes [v1].
        val mosaicOut = when {
            sticker != null -> "v0"
            text != null -> "v1"
            else -> "v"
        }
        chain.append("[base][m]overlay=$mx:$my[$mosaicOut];")

        if (sticker != null) {
            require(sticker.path.isNotBlank()) { "sticker path must not be blank" }
            val (sx, sy, sw, sh) = stickerPixels(sticker)
            val (sStart, sEnd) = window(sticker.startMs, sticker.endMs, durationMs)
            val stickerOut = if (text != null) "v1" else "v"
            chain.append("[1:v]scale=$sw:$sh,format=rgba," +
                "colorchannelmixer=aa=${alphaText(sticker.alpha)}[st];")
            chain.append("[v0][st]overlay=$sx:$sy:enable=" +
                "between(t\\,${seconds(sStart)}\\,${seconds(sEnd)})[$stickerOut];")
        }

        if (text != null) {
            val (start, end) = window(text.startMs, text.endMs, durationMs)
            chain.append("[v1]")
            chain.append(drawtext(text, fontFile, start, end))
            chain.append("[v]")
        } else {
            // The last segment already wrote the mapped label.
            chain.setLength(chain.length - 1)
        }

        val inputs = mutableListOf("-y", "-i", input)
        if (sticker != null) inputs += listOf("-i", sticker.path)
        inputs += listOf("-filter_complex", chain.toString(), "-map", "[v]", "-map", "0:a?")
        inputs += COMMON_ENCODE
        inputs += output
        return inputs
    }

    /** The `drawtext` segment (without the trailing output label). */
    private fun drawtext(text: TextSpec, fontFile: String, startMs: Long, endMs: Long): String {
        require(text.text.isNotBlank()) { "text must not be blank" }
        require(text.textFile.isNotBlank()) { "textFile must not be blank" }
        require(fontFile.isNotBlank()) { "fontFile must not be blank" }
        require(text.sizePx > 0) { "sizePx must be positive" }
        require(text.alpha.isFinite()) { "alpha must be finite" }
        require(text.cx.isFinite() && text.cy.isFinite()) { "centre must be finite" }
        val frameWidth = text.frameWidth.coerceAtLeast(1)
        val scale = frameWidth / 1080f
        val size = (text.sizePx * scale).roundToInt().coerceIn(8, 256)
        val cx = text.cx.coerceIn(0f, 1f)
        val cy = text.cy.coerceIn(0f, 1f)
        val color = ffmpegColor(requireColor(text.colorHex))
        val filterPath = filterQuote(text.textFile)
        val font = filterQuote(fontFile)
        val a = alphaText(text.alpha)
        val align = when (text.align.lowercase()) {
            "left" -> "left"
            "right" -> "right"
            else -> "center"
        }
        val border = text.strokePx.coerceIn(0, 8).let { stroke ->
            if (stroke == 0) "" else {
                val width = (stroke * scale).roundToInt().coerceAtLeast(1)
                ":borderw=$width:bordercolor=${ffmpegColor(requireColor(text.strokeColor))}@$a"
            }
        }
        val shadow = text.shadowPx.coerceIn(0, 16).let { shadowPx ->
            if (shadowPx == 0) "" else {
                val offset = (shadowPx * scale).roundToInt().coerceAtLeast(1)
                ":shadowx=$offset:shadowy=$offset:" +
                    "shadowcolor=${ffmpegColor(requireColor(text.shadowColor))}@$a"
            }
        }
        val box = text.boxColor?.let { boxHex ->
            val padding = (text.boxPaddingPx.coerceIn(0, 64) * scale).roundToInt()
            ":box=1:boxcolor=${ffmpegColor(requireColor(boxHex))}@$a:boxborderw=$padding"
        }.orEmpty()
        val lineSpacing = text.lineSpacing.coerceIn(0.8f, 1.6f).let { spacing ->
            if (spacing == 1f) "" else ":line_spacing=${decimal(spacing)}"
        }
        return "drawtext=fontfile='$font':textfile='$filterPath':fontsize=$size:" +
            "fontcolor=$color@$a:" +
            "x=(w*${decimal(cx)})-(text_w/2):y=(h*${decimal(cy)})-(text_h/2):" +
            "text_align=$align$lineSpacing$border$shadow$box:" +
            "enable='between(t\\,${seconds(startMs)}\\,${seconds(endMs)})'"
    }

    /** `#RRGGBB` to the `0xRRGGBB` form ffmpeg colours use. */
    fun ffmpegColor(hex: String): String =
        "0x" + requireColor(hex).removePrefix("#").uppercase(Locale.US)

    /** Text areas of a filter can only escape, not shell-quote. */
    private fun filterQuote(path: String): String =
        path.replace("\\", "\\\\").replace("'", "\\'").replace(":", "\\:")

    private fun requireColor(hex: String): String {
        require(COLOR_HEX.matches(hex)) { "color must be #RRGGBB" }
        return hex
    }

    /** 0.5 -> "0.5", avoiding long floating tails in the expression. */
    private fun decimal(value: Float): String =
        java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()

    private fun filterArgs(input: String, filter: String, output: String): List<String> {
        val args = mutableListOf("-y", "-i", input, "-filter_complex", filter)
        args += listOf("-map", "[v]", "-map", "0:a?")
        args += COMMON_ENCODE
        args += output
        return args
    }

    fun extractAudioArgs(input: String, output: String): List<String> {
        requirePaths(input, output)
        return listOf(
            "-y",
            "-i", input,
            "-map", "0:a:0",
            "-vn",
            "-c:a", "copy",
            "-movflags", "+faststart",
            output,
        )
    }

    fun extractAudioReencodeArgs(input: String, output: String): List<String> {
        requirePaths(input, output)
        return listOf(
            "-y",
            "-i", input,
            "-map", "0:a:0",
            "-vn",
            "-c:a", "aac",
            "-b:a", "192k",
            output,
        )
    }

    fun extractSilentVideoArgs(input: String, output: String): List<String> {
        requirePaths(input, output)
        return listOf(
            "-y",
            "-i", input,
            "-map", "0:v:0",
            "-an",
            "-c:v", "copy",
            "-movflags", "+faststart",
            output,
        )
    }

    fun extractSilentVideoReencodeArgs(input: String, output: String): List<String> {
        requirePaths(input, output)
        return listOf(
            "-y",
            "-i", input,
            "-map", "0:v:0",
            "-an",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "21",
            output,
        )
    }

    /** Shell-quotes one argument; ffmpeg-kit parses the concatenated string. */
    fun quote(arg: String): String {
        if (arg.isNotEmpty() && SAFE_ARG.matches(arg)) return arg
        return "'" + arg.replace("'", "'\\''") + "'"
    }

    fun toCommandLine(args: List<String>): String = args.joinToString(" ") { quote(it) }

    private fun mosaicArgsFor(input: String, output: String, filter: String): List<String> =
        listOf(
            "-y",
            "-i", input,
            "-filter_complex", filter,
            "-map", "[v]",
            "-map", "0:a?",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "21",
            "-c:a", "copy",
            "-movflags", "+faststart",
            output,
        )

    private data class Pix(val x: Int, val y: Int, val w: Int, val h: Int)

    private fun pix(rect: MosaicRect, videoWidth: Int, videoHeight: Int): Pix {
        val r = pixelRect(rect, videoWidth, videoHeight)
        return Pix(r[0], r[1], r[2], r[3])
    }

    /** Sticker pixel rect: top-left clamped to >= 0, size at least 1x1. */
    private fun stickerPixels(sticker: StickerSpec): Pix {
        require(sticker.alpha.isFinite()) { "alpha must be finite" }
        return Pix(
            x = sticker.x.coerceAtLeast(0),
            y = sticker.y.coerceAtLeast(0),
            w = sticker.w.coerceAtLeast(1),
            h = sticker.h.coerceAtLeast(1),
        )
    }

    /** Clamps the display window to the clip; an empty window is an error. */
    private fun window(startMs: Long, endMs: Long, durationMs: Long): Pair<Long, Long> {
        require(durationMs > 0L) { "durationMs must be positive" }
        val start = startMs.coerceIn(0L, durationMs)
        val end = endMs.coerceIn(0L, durationMs)
        require(end > start) { "sticker time window is empty" }
        return start to end
    }

    private fun alphaText(alpha: Float): String =
        String.format(Locale.US, "%.2f", alpha.coerceIn(0f, 1f))

    private fun evenDown(value: Int): Int = value and 1.inv()

    private fun requireTrim(input: String, output: String, startMs: Long, endMs: Long) {
        requirePaths(input, output)
        require(endMs > startMs) { "endMs must be greater than startMs" }
        require(startMs >= 0) { "startMs must not be negative" }
    }

    private fun requirePaths(input: String, output: String) {
        require(input.isNotBlank()) { "input path must not be blank" }
        require(output.isNotBlank()) { "output path must not be blank" }
    }

    private fun requireBlock(blockPx: Int): Int {
        require(blockPx >= 8) { "blockPx must be at least 8" }
        return evenDown(blockPx).coerceAtLeast(8)
    }
}
