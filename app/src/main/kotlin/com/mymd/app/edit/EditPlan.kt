package com.mymd.app.edit

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Normalised crop region, 0..1 of the frame. [rotation] is the box's screen
 * rotation in degrees; only renderers that can rotate (the photo editor) use
 * it, and the ffmpeg mosaic chain always sees 0 (issue #35).
 */
data class MosaicRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val rotation: Float = 0f,
)

/**
 * Sticker draw rect in output pixels (top-left + size) and the optional display
 * window. [alpha] is 0..1; ffmpeg rounds it to two decimals. [rotation] is in
 * degrees and rotates the PNG about its centre before it is overlaid (#35).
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
    val rotation: Float = 0f,
)

/** One `drawtext` step of an animated text window: the sub-window it is
 * shown in plus the alpha, font scale and pixel offsets that step uses. */
data class TextAnimStep(
    val startMs: Long,
    val endMs: Long,
    val alpha: Float,
    val sizeScale: Float,
    val offsetX: Float,
    val offsetY: Float,
)

/**
 * Splits a text window into `drawtext` steps sampled from the animation curve
 * (issue #17). The ffmpeg `drawtext` path cannot animate scale per frame
 * cheaply, so the enter span gets [TEXT_ANIM_STEPS] steps of `animMs/6` each,
 * the exit span gets the same, and one static step fills any middle. Overlapping
 * (very short) windows fall back to six equal steps. Windows without animation
 * return a single rest step.
 *
 * [resolve] maps a local time to the animation frame for that moment, which
 * keeps this pure and lets tests drive a fixed curve.
 */
fun textAnimSteps(
    windowStartMs: Long,
    windowEndMs: Long,
    animMs: Int,
    enter: Boolean,
    exit: Boolean,
    loop: Boolean,
    resolve: (localMs: Long, durationMs: Long) -> com.mymd.app.model.TextAnimFrame,
): List<TextAnimStep> {
    val start = windowStartMs.coerceAtLeast(0L)
    val end = windowEndMs.coerceAtLeast(start)
    val duration = end - start
    if (duration <= 0L) return emptyList()
    if (!enter && !exit && !loop) {
        return listOf(TextAnimStep(start, end, 1f, 1f, 0f, 0f))
    }
    if (!enter && !exit) {
        // Loop only: sample the whole window so breath/shake are visible.
        return splitSpan(start, end, TEXT_ANIM_STEPS, duration, resolve)
    }
    val anim = animMs.coerceIn(200, 1_500).toLong().coerceAtMost(duration)
    val enterEnd = if (enter) anim else 0L
    val exitStart = if (exit) (duration - anim).coerceAtLeast(enterEnd) else duration
    if (exitStart <= enterEnd) {
        // Too short for separate enter and exit ramps: approximate uniformly.
        return splitSpan(start, end, TEXT_ANIM_STEPS, duration, resolve)
    }
    val steps = mutableListOf<TextAnimStep>()
    if (enterEnd > 0L) {
        steps += splitSpan(start, start + enterEnd, TEXT_ANIM_STEPS, duration, resolve)
    }
    if (exitStart > enterEnd) {
        // Rest between the ramps keeps the middle of the clip at full opacity;
        // a loop still needs samples there, otherwise it would freeze.
        val restSteps = if (loop) TEXT_ANIM_STEPS else 1
        steps += splitSpan(start + enterEnd, start + exitStart, restSteps, duration, resolve)
    }
    if (exitStart < duration) {
        steps += splitSpan(start + exitStart, end, TEXT_ANIM_STEPS, duration, resolve)
    }
    return steps.ifEmpty { listOf(TextAnimStep(start, end, 1f, 1f, 0f, 0f)) }
}

/** Splits `[startMs, endMs]` into [count] equal steps, sampling each midpoint. */
private fun splitSpan(
    startMs: Long,
    endMs: Long,
    count: Int,
    durationMs: Long,
    resolve: (localMs: Long, durationMs: Long) -> com.mymd.app.model.TextAnimFrame,
): List<TextAnimStep> {
    val span = (endMs - startMs).toDouble() / count
    return (0 until count).map { index ->
        val stepStart = startMs + (span * index).toLong()
        val stepEnd = if (index == count - 1) endMs else startMs + (span * (index + 1)).toLong()
        val mid = startMs + (span * (index + 0.5)).toLong()
        val frame = resolve(mid, durationMs)
        TextAnimStep(
            startMs = stepStart,
            endMs = stepEnd.coerceAtLeast(stepStart + 1L),
            alpha = frame.alpha,
            sizeScale = frame.scale,
            offsetX = frame.shakeDp,
            offsetY = frame.riseDp,
        )
    }
}

/** Steps used to approximate an animated text window in the export. */
const val TEXT_ANIM_STEPS = 6

/** One text overlay's styling for the export. [textFile] holds the literal. */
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
    /** Enter/exit/loop presets and length, animated in the timeline export (#17). */
    val enterAnim: String = "NONE",
    val exitAnim: String = "NONE",
    val loopAnim: String = "NONE",
    val animMs: Int = 400,
) {

    /** True when the overlay has any preset that changes over time. */
    val animated: Boolean
        get() = enterAnim != "NONE" || exitAnim != "NONE" || loopAnim != "NONE"

    /** The animation frame at [localMs] into a clip of [clipDurationMs]. */
    fun animFrameAt(localMs: Long, clipDurationMs: Long): com.mymd.app.model.TextAnimFrame =
        com.mymd.app.model.textAnimAt(
            com.mymd.app.model.TextOverlay(
                text = text,
                enterAnim = enterAnim,
                exitAnim = exitAnim,
                loopAnim = loopAnim,
                animMs = animMs,
            ),
            localMs,
            clipDurationMs,
        )
}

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

    /**
     * `setpts` retiming for a 曲线变速 clip (issue #70). Both preview and
     * export read the curve's own [SpeedCurve.retimeSegments]; this function
     * only turns those windows into an ffmpeg expression, so the export cannot
     * drift from the preview's mapping.
     *
     * `PTS*TB` is source seconds. Inside a window the speed changes linearly,
     * so the timeline time is the integral of `1/v`: `t0 + ln(v/v0) / k`.
     * Windows are emitted as a nested `if` on the source time; the last one is
     * the else branch. A uniform curve degenerates to `1/v*PTS`.
     */
    fun speedCurveSetpts(curve: com.mymd.app.model.SpeedCurve, sourceSpanMs: Long): String {
        val span = sourceSpanMs.coerceAtLeast(1L)
        val segments = curve.retimeSegments(span)
        if (segments.size == 1 && segments.first().isFlat) {
            val speed = segments.first().speedFrom.coerceAtLeast(0.01)
            return "setpts=${decimal((1.0 / speed).toFloat())}*PTS"
        }
        fun inner(segment: com.mymd.app.model.SpeedRetimeSegment): String {
            val t0 = decimal((segment.timelineFromMs / 1000.0).toFloat())
            val src0 = segment.sourceFromMs / 1000.0
            val src1 = segment.sourceToMs / 1000.0
            val v0 = segment.speedFrom
            val v1 = segment.speedTo
            val du = src1 - src0
            if (segment.isFlat || du <= 1e-9 || v0 <= 0.0) {
                return "($t0+(PTS*TB-${decimal(src0.toFloat())})/${decimal(v0.toFloat())})"
            }
            val k = (v1 - v0) / du
            return "($t0+log((${decimal(v0.toFloat())}+${decimal(k.toFloat())}*" +
                "(PTS*TB-${decimal(src0.toFloat())}))/${decimal(v0.toFloat())})/" +
                decimal(k.toFloat()) + ")"
        }
        val nested = StringBuilder()
        var depth = 0
        segments.dropLast(1).forEach { segment ->
            nested.append("if(lt(PTS*TB,${decimal((segment.sourceToMs / 1000.0).toFloat())}),")
            nested.append(inner(segment)).append(',')
            depth++
        }
        nested.append(inner(segments.last()))
        repeat(depth) { nested.append(')') }
        return "setpts=($nested)/TB"
    }

    /**
     * `volume='…':eval=frame` for a clip's volume keyframes (issue #70). The
     * keyframes are source-local, so the expression uses the filter's `t` after
     * `atrim+asetpts`. Returns null when the clip has no volume keys; the
     * envelope then needs no filter and `Clip.volume` is applied as before.
     */
    fun volumeEnvelopeFilter(
        keyframes: List<com.mymd.app.model.Keyframe>,
        fallback: Float,
        sourceSpanMs: Long,
    ): String? {
        val keys = keyframes
            .filter { it.property == com.mymd.app.model.KeyframeEval.VOLUME }
            .sortedBy { it.atMs }
        if (keys.isEmpty()) return null
        val span = sourceSpanMs.coerceAtLeast(0L)
        val points = mutableListOf<Pair<Double, Float>>()
        val first = keys.first()
        if (first.atMs > 0L) points += 0.0 to first.value
        keys.forEach { points += (it.atMs / 1000.0) to it.value.coerceIn(0f, 2f) }
        val last = keys.last()
        if (last.atMs < span) points += (span / 1000.0) to last.value.coerceIn(0f, 2f)
        if (points.size == 1) {
            return "volume=${decimal(points.first().second)}:eval=frame"
        }
        fun segmentValue(a: Pair<Double, Float>, b: Pair<Double, Float>): String {
            val dt = b.first - a.first
            if (dt <= 1e-9) return decimal(b.second)
            return "(${decimal(a.second)}+(${decimal(b.second)}-${decimal(a.second)})*" +
                "(t-${decimal(a.first.toFloat())})/${decimal(dt.toFloat())})"
        }
        val nested = StringBuilder()
        var depth = 0
        for (index in 0 until points.size - 1) {
            val a = points[index]
            val b = points[index + 1]
            if (index == points.size - 2) break
            nested.append("if(lt(t,${decimal(b.first.toFloat())}),")
            nested.append(segmentValue(a, b)).append(',')
            depth++
        }
        nested.append(segmentValue(points[points.size - 2], points.last()))
        repeat(depth) { nested.append(')') }
        val expr = nested.toString().replace(",", "\\,")
        return "volume='$expr':eval=frame"
    }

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
        val rotation = stickerRotation(sticker)
        val stickerChain = "scale=$w:$h,format=rgba,$rotation" +
            "colorchannelmixer=aa=$alpha[st]"
        val position = if (rotation.isEmpty()) {
            "$x:$y"
        } else {
            // A rotated PNG grows around its centre; keep the same centre.
            "($x+(w-overlay_w)/2):($y+(h-overlay_h)/2)"
        }
        val filter = "[1:v]$stickerChain;" +
            "[0:v][st]overlay=$position:enable=between(t\\,${seconds(start)}\\,${seconds(end)})[v]"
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
        val rotation = stickerRotation(sticker)
        val position = if (rotation.isEmpty()) {
            "$sx:$sy"
        } else {
            "($sx+(w-overlay_w)/2):($sy+(h-overlay_h)/2)"
        }
        val filter = "[0:v]split=2[base][c];" +
            "[c]crop=$mw:$mh:$mx:$my,pixelize=w=$block:h=$block[m];" +
            "[base][m]overlay=$mx:$my[v0];" +
            "[1:v]scale=$sw:$sh,format=rgba,$rotation" +
            "colorchannelmixer=aa=$alpha[st];" +
            "[v0][st]overlay=$position:enable=between(t\\,${seconds(start)}\\,${seconds(end)})[v]"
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
     *
     * Animated overlays (issue #17) are split into [TEXT_ANIM_STEPS] chained
     * `drawtext` segments with an interpolated alpha, size and position; the
     * 6-step approximation is documented in [textAnimSteps].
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
        val filter = "${textFilterChain(text, fontFile, start, end)}[v]"
        return filterArgs(input, filter, output)
    }

    /**
     * The chained `drawtext` segments for [text]'s window `[startMs, endMs]`,
     * with intermediate pads between them. One segment when the overlay has no
     * animation; up to [TEXT_ANIM_STEPS] otherwise.
     */
    private fun textFilterChain(
        text: TextSpec,
        fontFile: String,
        startMs: Long,
        endMs: Long,
    ): String {
        val duration = endMs - startMs
        val steps = textAnimSteps(
            windowStartMs = startMs,
            windowEndMs = endMs,
            animMs = text.animMs,
            enter = text.enterAnim != "NONE",
            exit = text.exitAnim != "NONE",
            loop = text.loopAnim != "NONE",
        ) { localMs, _ -> text.animFrameAt(localMs, duration) }
        if (steps.size <= 1) {
            val step = steps.firstOrNull()
            return drawtext(text, fontFile, startMs, endMs, step)
        }
        // `[d1]drawtext=...[d2];[d2]drawtext=...`; the caller supplies the
        // input pad in front of the first segment and the output label after.
        return steps.mapIndexed { index, step ->
            val inputPad = if (index == 0) "" else "[d$index]"
            val segment = drawtext(text, fontFile, step.startMs, step.endMs, step)
            if (index < steps.size - 1) "$inputPad$segment[d${index + 1}]" else "$inputPad$segment"
        }.joinToString(";")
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
    private fun drawtext(
        text: TextSpec,
        fontFile: String,
        startMs: Long,
        endMs: Long,
        step: TextAnimStep? = null,
    ): String {
        require(text.text.isNotBlank()) { "text must not be blank" }
        require(text.textFile.isNotBlank()) { "textFile must not be blank" }
        require(fontFile.isNotBlank()) { "fontFile must not be blank" }
        require(text.sizePx > 0) { "sizePx must be positive" }
        require(text.alpha.isFinite()) { "alpha must be finite" }
        require(text.cx.isFinite() && text.cy.isFinite()) { "centre must be finite" }
        val frameWidth = text.frameWidth.coerceAtLeast(1)
        val scale = frameWidth / 1080f
        val stepScale = step?.sizeScale?.coerceIn(0.1f, 3f) ?: 1f
        val size = (text.sizePx * scale * stepScale).roundToInt().coerceIn(8, 256)
        val cx = text.cx.coerceIn(0f, 1f)
        val cy = text.cy.coerceIn(0f, 1f)
        val color = ffmpegColor(requireColor(text.colorHex))
        val filterPath = filterQuote(text.textFile)
        val font = filterQuote(fontFile)
        val a = alphaText(text.alpha * (step?.alpha ?: 1f))
        // Animation offsets are in design dp at preview scale (issue #17).
        val offsetX = ((step?.offsetX ?: 0f) * scale).roundToInt()
        val offsetY = ((step?.offsetY ?: 0f) * scale).roundToInt()
        val x = if (offsetX == 0) "x=(w*${decimal(cx)})-(text_w/2)"
        else "x=(w*${decimal(cx)})-(text_w/2)+($offsetX)"
        val y = if (offsetY == 0) "y=(h*${decimal(cy)})-(text_h/2)"
        else "y=(h*${decimal(cy)})-(text_h/2)+($offsetY)"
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
            "$x:$y:" +
            "text_align=$align$lineSpacing$border$shadow$box:" +
            "enable='between(t\\,${seconds(startMs)}\\,${seconds(endMs)})'"
    }

    /**
     * The `x`/`y` overlay expressions that place a destination rect from a
     * [com.mymd.app.render.DrawOp] (issue #73). Both the text and sticker
     * chains use this, so the ffmpeg graph and the GL plan agree on where a
     * layer sits; the overlay filter's own `overlay_w/overlay_h` handles a
     * rotated PNG's grown bounding box.
     */
    /**
     * The `x`/`y` overlay expressions that place [op]'s destination rect inside
     * a `frameWidth`×`frameHeight` frame (issue #73). The plan's rect is in
     * frame pixels and the overlay filter works in frame units, so preview and
     * ffmpeg share one centre; `overlay_w/overlay_h` handles a rotated PNG's
     * grown bounding box.
     */
    fun overlayPosition(op: com.mymd.app.render.DrawOp, frameWidth: Int, frameHeight: Int): String {
        val fw = frameWidth.coerceAtLeast(1).toFloat()
        val fh = frameHeight.coerceAtLeast(1).toFloat()
        val cx = op.destRect.centerX / fw
        val cy = op.destRect.centerY / fh
        // Trailing ':' so callers can append the next overlay option
        // (`enable=...`) directly, as the graph has always been assembled.
        return "x=(W*${decimal(cx)})-(overlay_w/2):" +
            "y=(H*${decimal(cy)})-(overlay_h/2):"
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
    /** `rotate=...` filter fragment, or "" for an unrotated sticker. */
    private fun stickerRotation(sticker: StickerSpec): String {
        if (!sticker.rotation.isFinite() || sticker.rotation == 0f) return ""
        val degrees = decimal(((sticker.rotation + 180f) % 360f + 360f) % 360f - 180f)
        val radius = "$degrees*PI/180"
        return "rotate=a=$radius:ow=rotw($radius):oh=roth($radius):fillcolor=none,"
    }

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
