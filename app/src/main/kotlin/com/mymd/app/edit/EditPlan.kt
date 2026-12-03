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

/** Pure ffmpeg command builder. No Android imports: unit-testable on the JVM. */
object EditPlan {

    private val SAFE_ARG = Regex("[A-Za-z0-9._:/=@%+-]+")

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
