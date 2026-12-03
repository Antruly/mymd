package com.mymd.app.edit

import android.media.MediaMetadataRetriever
import com.mymd.app.data.AppDirs
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TrackKind
import com.mymd.app.model.clipsOf
import com.mymd.app.model.durationMs
import com.mymd.app.model.videoClips
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure ffmpeg argument builder for the P1 multitrack export. One pass:
 * video clips are trimmed/scaled into a concat, gaps become black silence,
 * then text and sticker clips are overlaid inside their timeline windows.
 * No Android imports so it can be unit-tested on the JVM.
 */
object TimelineExportPlan {

    /** Paths that need `-loop 1` because they are still images. */
    fun build(
        project: Project,
        output: String,
        textFiles: Map<String, String>,
        fontFile: String,
        silentSources: Set<String> = emptySet(),
        imageSources: Set<String> = emptySet(),
    ): List<String> {
        require(output.isNotBlank()) { "output must not be blank" }
        val video = project.videoClips()
        val totalMs = project.durationMs()
        require(totalMs > 0L) { "project has no clips" }
        require(video.isNotEmpty()) { "project has no video clips" }

        val textClips = project.clipsOf(TrackKind.TEXT)
        val stickerClips = project.clipsOf(TrackKind.STICKER)
        if (textClips.isNotEmpty()) require(fontFile.isNotBlank()) { "fontFile is required for text clips" }

        val inputs = mutableListOf<String>()

        // One input per video clip, in timeline order. Images loop for their range.
        video.forEachIndexed { index, clip ->
            if (clip.sourcePath.isBlank()) error("video clip ${clip.id} has no source")
            if (index == 0) inputs += "-y"
            if (clip.sourcePath in imageSources) {
                inputs += listOf("-loop", "1", "-t", seconds(clip.outMs - clip.inMs))
            }
            inputs += listOf("-i", clip.sourcePath)
        }

        // One input per sticker clip: the same PNG may appear twice, and a
        // filtergraph input pad can only be consumed once without a split.
        val stickerInputs = LinkedHashMap<String, Int>()
        stickerClips.forEach { clip ->
            val path = clip.stickerPath
            require(!path.isNullOrBlank()) { "sticker clip ${clip.id} has no image" }
            stickerInputs[clip.id] = video.size + stickerInputs.size
            inputs += listOf("-i", path)
        }

        val segments = segmentFilters(project, video, silentSources, imageSources)
        val graph = StringBuilder()

        segments.forEach { segment ->
            graph.append(segment.video)
            graph.append("[${segment.videoLabel}];")
            graph.append(segment.audio)
            graph.append("[${segment.audioLabel}];")
        }
        val concatInputs = segments.joinToString("") { "[${it.videoLabel}][${it.audioLabel}]" }
        graph.append("${concatInputs}concat=n=${segments.size}:v=1:a=1[vcat][acat];")

        var current = "vcat"
        val overlays = (textClips + stickerClips).sortedBy { it.timelineStartMs }
        overlays.forEachIndexed { index, clip ->
            val next = "vo$index"
            when {
                clip.text != null -> {
                    val text = clip.text
                    if (text.text.isBlank()) return@forEachIndexed
                    val file = textFiles[clip.id]
                    require(!file.isNullOrBlank()) { "missing text file for clip ${clip.id}" }
                    val end = clip.durationMs()
                    graph.append("[$current]")
                    graph.append(
                        drawtext(
                            textFile = file,
                            fontFile = fontFile,
                            sizePx = text.sizePx,
                            colorHex = text.colorHex,
                            cx = 0.5f + clip.transform.x,
                            cy = 0.5f + clip.transform.y,
                            startMs = clip.timelineStartMs,
                            endMs = clip.timelineStartMs + end,
                            alpha = clip.transform.alpha,
                        ),
                    )
                    graph.append("[$next];")
                }
                clip.stickerPath != null -> {
                    val input = stickerInputs.getValue(clip.id)
                    val side = (minOf(project.width, project.height) * 0.28f *
                        clip.transform.scale.coerceIn(0.15f, 3f)).roundToInt().coerceAtLeast(1)
                    val cx = (0.5f + clip.transform.x) * project.width
                    val cy = (0.5f + clip.transform.y) * project.height
                    val x = (cx - side / 2f).roundToInt()
                    val y = (cy - side / 2f).roundToInt()
                    val start = clip.timelineStartMs
                    val end = start + clip.durationMs()
                    val alpha = String.format(Locale.US, "%.2f", clip.transform.alpha.coerceIn(0f, 1f))
                    graph.append("[$input:v]scale=$side:$side,format=rgba,")
                    graph.append("colorchannelmixer=aa=$alpha[st$index];")
                    graph.append("[$current][st$index]overlay=$x:$y:enable=")
                    graph.append("between(t\\,${seconds(start)}\\,${seconds(end)})[$next];")
                }
                else -> return@forEachIndexed
            }
            current = next
        }

        val filter = graph.toString().trimEnd(';')
        val args = mutableListOf<String>()
        args += inputs
        args += listOf("-filter_complex", filter, "-map", "[$current]", "-map", "[acat]")
        args += listOf(
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-crf", "21",
            "-pix_fmt", "yuv420p",
            "-r", project.fps.toString(),
            "-c:a", "aac",
            "-b:a", "192k",
            "-movflags", "+faststart",
            output,
        )
        return args
    }

    private data class Segment(
        val video: String,
        val videoLabel: String,
        val audio: String,
        val audioLabel: String,
    )

    /** Video and audio chains for clips plus the black/silent gaps between them. */
    private fun segmentFilters(
        project: Project,
        video: List<Clip>,
        silentSources: Set<String>,
        imageSources: Set<String>,
    ): List<Segment> {
        val out = mutableListOf<Segment>()
        val width = project.width
        val height = project.height
        val fps = project.fps
        val tailTrim = "scale=$width:$height:force_original_aspect_ratio=decrease," +
            "pad=$width:$height:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,fps=$fps,format=yuv420p"

        fun gap(fromMs: Long, toMs: Long) {
            val gapMs = toMs - fromMs
            if (gapMs <= 0L) return
            val index = out.size
            out += Segment(
                video = "color=c=black:s=${width}x$height:r=$fps:d=${seconds(gapMs)}",
                videoLabel = "v$index",
                audio = "anullsrc=r=48000:cl=stereo,atrim=duration=${seconds(gapMs)}," +
                    "asetpts=PTS-STARTPTS",
                audioLabel = "a$index",
            )
        }

        var cursor = 0L
        video.forEachIndexed { clipIndex, clip ->
            gap(cursor, clip.timelineStartMs)
            val duration = clip.durationMs()
            val speed = clip.speed.coerceIn(0.25f, 4f)
            val speedText = decimal(speed)
            val image = clip.sourcePath in imageSources
            val pre = if (image) {
                "trim=0:${seconds(clip.outMs - clip.inMs)},setpts=PTS-STARTPTS"
            } else {
                "trim=start=${seconds(clip.inMs)}:end=${seconds(clip.outMs)},setpts=PTS-STARTPTS"
            }
            val videoChain = "[$clipIndex:v]$pre" +
                (if (speed != 1f) ",setpts=PTS/$speedText" else "") +
                ",$tailTrim"
            val silent = image || clip.sourcePath in silentSources
            val audioChain = if (silent) {
                "anullsrc=r=48000:cl=stereo,atrim=duration=${seconds(duration)},asetpts=PTS-STARTPTS"
            } else {
                "[$clipIndex:a]atrim=start=${seconds(clip.inMs)}:end=${seconds(clip.outMs)}," +
                    "asetpts=PTS-STARTPTS" +
                    (if (clip.volume != 1f) ",volume=${decimal(clip.volume)}" else "") +
                    (if (speed != 1f) ",atempo=${atempo(speed)}" else "") +
                    ",aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo"
            }
            val index = out.size
            out += Segment(
                video = videoChain,
                videoLabel = "v$index",
                audio = audioChain,
                audioLabel = "a$index",
            )
            cursor = clip.timelineStartMs + duration
        }
        gap(cursor, project.durationMs())
        return out
    }

    private fun drawtext(
        textFile: String,
        fontFile: String,
        sizePx: Int,
        colorHex: String,
        cx: Float,
        cy: Float,
        startMs: Long,
        endMs: Long,
        alpha: Float,
    ): String =
        "drawtext=fontfile='${quoteFilter(fontFile)}':" +
            "textfile='${quoteFilter(textFile)}':" +
            "fontsize=${sizePx.coerceIn(8, 256)}:" +
            "fontcolor=${colorHex}@" +
            String.format(Locale.US, "%.2f", alpha.coerceIn(0f, 1f)) + ":" +
            "x=(w*${decimal(cx.coerceIn(0f, 1f))})-(text_w/2):" +
            "y=(h*${decimal(cy.coerceIn(0f, 1f))})-(text_h/2):" +
            "enable='between(t\\,${seconds(startMs)}\\,${seconds(endMs)})':" +
            "shadowcolor=black@0.45:shadowx=2:shadowy=2"

    /** 3500 -> "3.500" */
    fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun decimal(value: Float): String =
        java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()

    private fun atempo(speed: Float): String =
        decimal(speed.coerceIn(0.5f, 2f))

    /** Escapes a path for use inside an ffmpeg filter argument. */
    private fun quoteFilter(path: String): String =
        path.replace("\\", "\\\\").replace("'", "\\'").replace(":", "\\:")
}

/** Outcome of a timeline export; [file] is set only when [ok]. */
data class TimelineExportResult(val ok: Boolean, val file: File?, val error: String?)

/**
 * Runs [TimelineExportPlan] for a project into `media/videos`. Blocking, so
 * call from Dispatchers.IO. Temp text files live in `work/` and are always
 * deleted afterwards; no project file is modified.
 */
class TimelineExporter(private val editor: FfmpegEditor = FfmpegEditor()) {

    fun export(
        project: Project,
        onProgress: (Float) -> Unit = {},
        outputDir: File = AppDirs.videos,
    ): TimelineExportResult {
        if (project.videoClips().isEmpty()) {
            return TimelineExportResult(false, null, "先添加至少一个视频片段")
        }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            return TimelineExportResult(false, null, "导出失败，请重试")
        }
        val textClips = project.clipsOf(TrackKind.TEXT).filter { !it.text?.text.isNullOrBlank() }
        val font = if (textClips.isEmpty()) "" else findFont()
        if (textClips.isNotEmpty() && font == null) {
            return TimelineExportResult(false, null, "这台设备缺少可用字体")
        }

        val stamp = System.currentTimeMillis()
        val textFiles = HashMap<String, String>()
        val tempFiles = mutableListOf<File>()
        val output = uniqueOutput(outputDir, project.name, stamp)
        try {
            textClips.forEach { clip ->
                val file = File(AppDirs.work, "tl-text-${clip.id}-$stamp.txt")
                file.writeText(clip.text?.text.orEmpty(), Charsets.UTF_8)
                textFiles[clip.id] = file.absolutePath
                tempFiles += file
            }
            val silent = HashSet<String>()
            val images = HashSet<String>()
            project.videoClips().map { it.sourcePath }.distinct().forEach { path ->
                val file = File(path)
                if (isImage(file)) images += path else if (!hasAudio(file)) silent += path
            }
            val args = TimelineExportPlan.build(
                project = project,
                output = output.absolutePath,
                textFiles = textFiles,
                fontFile = font.orEmpty(),
                silentSources = silent,
                imageSources = images,
            )
            val expected = project.durationMs()
            val result = editor.run(args, expected, onProgress)
            if (!result.ok) {
                output.delete()
                return TimelineExportResult(false, null, result.error ?: "导出失败，请重试")
            }
            val actual = durationMs(output)
            if (!output.isFile || output.length() <= 0L ||
                (actual > 0L && abs(actual - expected) > MAX_DEVIATION_MS)
            ) {
                output.delete()
                return TimelineExportResult(false, null, "导出失败，请重试")
            }
            return TimelineExportResult(true, output, null)
        } catch (t: Throwable) {
            output.delete()
            return TimelineExportResult(false, null, "导出失败，请重试")
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    fun cancel() = editor.cancel()

    private fun isImage(file: File): Boolean =
        file.extension.lowercase(Locale.US) in IMAGE_EXTENSIONS

    private fun hasAudio(file: File): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } catch (e: RuntimeException) {
            true
        } catch (e: java.io.IOException) {
            true
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } catch (e: java.io.IOException) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun uniqueOutput(dir: File, name: String, stamp: Long): File {
        val stampText = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(stamp))
        val clean = name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "工程" }
        var candidate = File(dir, "$clean-$stampText.mp4")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$clean-$stampText ($counter).mp4")
            counter++
        }
        return candidate
    }

    /** First available system CJK font, or null when drawtext has none. */
    private fun findFont(): String? = FONT_CANDIDATES.firstOrNull { File(it).isFile }

    private companion object {
        const val MAX_DEVIATION_MS = 1000L
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
        val FONT_CANDIDATES = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSansSC-Regular.otf",
            "/system/fonts/DroidSansFallback.ttf",
        )
    }
}
