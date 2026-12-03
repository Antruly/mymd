package com.mymd.app.edit

import java.util.Locale
import kotlin.math.roundToInt

/** Normalised crop region, 0..1 of the frame. */
data class MosaicRect(val left: Float, val top: Float, val width: Float, val height: Float)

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
