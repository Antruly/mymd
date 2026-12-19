package com.mymd.app.edit

import android.media.MediaMetadataRetriever
import android.util.Log
import com.mymd.app.data.AppDirs
import com.mymd.app.model.Clip
import com.mymd.app.model.MAX_CLIP_SPEED
import com.mymd.app.model.MAX_FADE_MS
import com.mymd.app.model.MAX_TRACK_VOLUME
import com.mymd.app.model.MIN_CLIP_SPEED
import com.mymd.app.model.Project
import com.mymd.app.model.STICKER_SIZE_FRACTION
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transition
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionOverlap
import com.mymd.app.model.TransitionWindow
import com.mymd.app.model.clipsOf
import com.mymd.app.model.durationMs
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.estimatedTextWidth
import com.mymd.app.model.overlayClipsInDrawOrder
import com.mymd.app.model.pipVideoClipsInDrawOrder
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.textFontPx
import com.mymd.app.model.videoClips
import com.mymd.app.model.videoTrack
import com.mymd.app.model.wrapTextLines
import com.mymd.app.render.RenderPlanBuilder
import com.mymd.app.ui.components.renderBuiltinSticker
import java.io.File
import java.io.FileFilter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** One keyframe-safe slice of the timeline, half-open `[startMs, endMs)`. */
data class SegmentRange(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Splits a timeline into fast-encode segments (issue #72).
 *
 * Boundaries sit on the frame grid, never inside a frame, and every segment
 * begins with an IDR because it is encoded by its own ffmpeg invocation. A
 * 20 s project at 30 fps becomes four 5 s segments, so a killed export loses
 * at most one segment. Short timelines stay single-pass: splitting them would
 * cost decoder start-up and concat overhead for no resume benefit.
 *
 * Pure Kotlin so the plan can be unit-tested without a device.
 */
object ExportSegments {

    /** Target length of one segment; also the point below which not to split. */
    const val TARGET_MS = 5_000L

    /** Upper bound, so a 30-minute stress timeline stays manageable. */
    const val MAX_SEGMENTS = 8

    fun plan(durationMs: Long, fps: Int): List<SegmentRange> {
        if (durationMs <= 0L) return emptyList()
        val safeFps = fps.coerceIn(1, 120)
        val totalFrames = ceil(durationMs * safeFps / 1000.0).toInt().coerceAtLeast(1)
        val targetFrames = (TARGET_MS * safeFps / 1000L).toInt().coerceAtLeast(1)
        val count = ceil(totalFrames.toDouble() / targetFrames)
            .toInt()
            .coerceIn(1, MAX_SEGMENTS)
        if (count <= 1) return listOf(SegmentRange(0L, durationMs))
        // Ceiling division keeps every segment at or under the target frame
        // count; the last one may be shorter, never empty.
        val perSegment = ceil(totalFrames.toDouble() / count).toInt().coerceAtLeast(1)
        return buildList {
            var startFrame = 0
            while (startFrame < totalFrames) {
                val endFrame = (startFrame + perSegment).coerceAtMost(totalFrames)
                add(
                    SegmentRange(
                        startMs = msOf(startFrame, safeFps),
                        endMs = if (endFrame >= totalFrames) {
                            durationMs
                        } else {
                            msOf(endFrame, safeFps)
                        },
                    ),
                )
                startFrame = endFrame
            }
        }
    }

    /** Frame index to milliseconds, rounded to the nearest ms. */
    private fun msOf(frame: Int, fps: Int): Long =
        (frame * 1000.0 / fps).roundToInt().toLong()

    /** Stable file name of segment [index]; the resume path looks for it. */
    fun fileName(index: Int): String = String.format(Locale.US, "seg-%03d.mp4", index)
}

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
        clipFonts: Map<String, String> = emptyMap(),
        /** Rasterised PNGs for built-in stickers, keyed by clip id. */
        stickerImages: Map<String, String> = emptyMap(),
        /** Output preset from the export sheet (SPEC §13.1). */
        settings: ExportSettings = ExportSettings(),
        /**
         * Slice of the timeline to write (issue #72). Null keeps the whole
         * timeline; a range trims the composed picture and mixed audio after
         * the same filters, so every segment looks identical to the preview.
         */
        segment: SegmentRange? = null,
    ): List<String> {
        require(output.isNotBlank()) { "output must not be blank" }
        val video = project.videoClips()
        val totalMs = project.durationMs()
        require(totalMs > 0L) { "project has no clips" }
        require(video.isNotEmpty()) { "project has no video clips" }

        val textClips = project.clipsOf(TrackKind.TEXT)
        val stickerClips = project.clipsOf(TrackKind.STICKER)
        val drawnTextClips = textClips.filter { !it.text?.text.isNullOrBlank() }
        if (drawnTextClips.isNotEmpty()) {
            require(
                drawnTextClips.all { !clipFonts[it.id].isNullOrBlank() } || fontFile.isNotBlank(),
            ) { "fontFile is required for text clips" }
        }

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
        // PIP video inputs sit between the base clips and the stickers, so the
        // three input ranges keep a fixed order (issue #52).
        val pipClips = project.pipVideoClipsInDrawOrder()
        val pipInputs = LinkedHashMap<String, Int>()
        pipClips.forEach { clip ->
            require(clip.sourcePath.isNotBlank()) { "video clip ${clip.id} has no source" }
            pipInputs[clip.id] = video.size + pipInputs.size
            if (clip.sourcePath in imageSources) {
                inputs += listOf("-loop", "1", "-t", seconds(clip.outMs - clip.inMs))
            }
            inputs += listOf("-i", clip.sourcePath)
        }

        val stickerInputs = LinkedHashMap<String, Int>()
        stickerClips.forEach { clip ->
            val path = stickerImages[clip.id] ?: clip.stickerPath
            require(!path.isNullOrBlank()) { "sticker clip ${clip.id} has no image" }
            stickerInputs[clip.id] = video.size + pipClips.size + stickerInputs.size
            inputs += listOf("-i", path)
        }

        // AUDIO tracks come last in input order. Each clip is pre-trimmed at
        // the demuxer with -ss/-t so the filtergraph only has to delay it to
        // its timeline position (spec §10, issue #19).
        val audioClips = project.tracks
            .filter { it.kind == TrackKind.AUDIO && AudioMix.trackGain(it) > 0f }
            .flatMap { track ->
                val trackVolume = AudioMix.trackGain(track)
                track.clips.map { clip -> clip to trackVolume }
            }
            .filter { (clip, _) -> clip.sourcePath.isNotBlank() && !clip.muted }
            .sortedBy { it.first.timelineStartMs }
        val audioInputBase = video.size + pipClips.size + stickerClips.size
        audioClips.forEach { (clip, _) ->
            val span = (clip.outMs - clip.inMs).coerceAtLeast(1L)
            inputs += listOf("-ss", seconds(clip.inMs), "-t", seconds(span))
            inputs += listOf("-i", clip.sourcePath)
        }

        val segments = segmentFilters(project, video, silentSources, imageSources)
        val graph = StringBuilder()

        segments.forEach { segment ->
            graph.append(segment.video)
            graph.append("[${segment.videoLabel}];")
            graph.append(segment.audio)
            graph.append("[${segment.audioLabel}];")
        }

        // Transitions (EDITOR-SPEC §9, issue #16) join adjacent segments with
        // `xfade` / `acrossfade`, which consumes the overlap instead of
        // concatenating both full lengths. Without transitions the original
        // single concat is kept so existing projects export byte-for-byte the
        // same graph.
        val overlaps = TransitionWindow.overlapsOf(video).associateBy { it.next.id }
        if (overlaps.isEmpty()) {
            val concatInputs = segments.joinToString("") { "[${it.videoLabel}][${it.audioLabel}]" }
            graph.append("${concatInputs}concat=n=${segments.size}:v=1:a=1[vcat][acat];")
        } else {
            appendTransitionChain(graph, segments, overlaps)
        }

        // Audio mix (SPEC §10): the video clips' own sound is already aligned
        // in [acat], and every AUDIO clip is delayed to its timeline position.
        // The existing video graph above is left untouched; only the mapped
        // audio stream changes.
        val baseVideoTrack = project.videoTrack()
        val baseVideoVolume = baseVideoTrack?.volume
            ?.takeIf { it.isFinite() }?.coerceIn(0f, MAX_TRACK_VOLUME) ?: 1f
        val videoOwnAudio = project.originalAudio &&
            baseVideoTrack?.muted != true &&
            baseVideoVolume > 0f &&
            video.any {
                !it.muted && it.volume > 0f &&
                    it.sourcePath !in silentSources && it.sourcePath !in imageSources
            }
        val mixInputs = mutableListOf<AudioMix.Input>()
        if (videoOwnAudio) {
            mixInputs += AudioMix.Input(
                label = "acat",
                timed = true,
                trackVolume = baseVideoVolume,
            )
        }
        audioClips.forEachIndexed { index, (clip, trackVolume) ->
            mixInputs += AudioMix.Input(
                label = "${audioInputBase + index}:a",
                startMs = clip.timelineStartMs,
                durationMs = clip.durationMs(),
                volume = clip.volume,
                fadeInMs = clip.fadeInMs,
                fadeOutMs = clip.fadeOutMs,
                speed = clip.speed,
                volumeExpr = EditPlan.volumeEnvelopeFilter(
                    keyframes = clip.keyframes,
                    fallback = clip.volume,
                    sourceSpanMs = (clip.outMs - clip.inMs).coerceAtLeast(0L),
                ),
                voice = clip.voice,
                denoise = clip.denoise,
                trackVolume = trackVolume,
            )
        }
        val hasAudio = mixInputs.isNotEmpty()
        if (hasAudio) {
            graph.append(AudioMix.mixGraph(mixInputs))
            // A segmented export trims the mixed bed to its own range. `apad`
            // guarantees the segment is exactly as long as its picture, so the
            // concat demuxer never drifts A/V at a boundary (issue #72).
            if (segment != null) {
                val span = segment.durationMs
                graph.append(
                    "[${AudioMix.OUTPUT_LABEL}]" +
                        "atrim=start=${seconds(segment.startMs)}:end=${seconds(segment.endMs)}," +
                        "asetpts=PTS-STARTPTS," +
                        "apad=whole_dur=${seconds(span)}[$SEGMENT_AUDIO_LABEL];",
                )
            }
        }
        if (!videoOwnAudio && segments.isNotEmpty()) {
            // The concat chain above always emits an [acat] audio pad. When
            // 原声 is off that pad feeds nothing — neither the mixer (which
            // only has the AUDIO track inputs) nor the output — and ffmpeg
            // aborts with "Filter concat has an unconnected output". Drain it
            // explicitly (issue #19b, found on device).
            graph.append("[acat]anullsink;")
        }

        var current = "vcat"
        // PIP video tracks are composited before text/stickers so overlays sit
        // on top of every picture layer, exactly like the GL preview (#52).
        if (pipClips.isNotEmpty()) {
            current = appendPipVideoLayers(
                graph = graph,
                project = project,
                clips = pipClips,
                clipInputs = pipInputs,
                imageSources = imageSources,
                startLabel = current,
            )
        }
        // Bottom-most track first, exactly the preview's draw order (issue #6).
        val overlays = project.overlayClipsInDrawOrder()
        overlays.forEachIndexed { index, clip ->
            val next = "vo$index"
            when {
                clip.text != null -> {
                    val text = clip.text
                    if (text.text.isBlank()) return@forEachIndexed
                    val file = textFiles[clip.id]
                    require(!file.isNullOrBlank()) { "missing text file for clip ${clip.id}" }
                    val end = clip.durationMs()
                    // Placement, alpha and rotation come from the same render
                    // plan the preview draws (issue #73). Keyframed overlays
                    // are still exported statically, at their start value.
                    val op = RenderPlanBuilder.overlayDrawOp(project, clip, clip.timelineStartMs)
                    val spec = TextSpec(
                        text = text.text,
                        cx = op?.destRect?.let { it.centerX / project.width }
                            ?: (0.5f + clip.transform.x),
                        cy = op?.destRect?.let { it.centerY / project.height }
                            ?: (0.5f + clip.transform.y),
                        sizePx = text.sizePx,
                        colorHex = text.colorHex,
                        alpha = op?.alpha ?: clip.transform.alpha,
                        startMs = clip.timelineStartMs,
                        endMs = clip.timelineStartMs + end,
                        textFile = file,
                        fontFamily = text.fontFamily,
                        bold = text.bold,
                        italic = text.italic,
                        strokePx = text.strokePx,
                        strokeColor = text.strokeColor,
                        shadowPx = text.shadowPx,
                        shadowColor = text.shadowColor,
                        boxColor = text.boxColor,
                        boxPaddingPx = text.boxPaddingPx,
                        align = text.align,
                        lineSpacing = text.lineSpacing,
                        frameWidth = project.width,
                        enterAnim = text.enterAnim,
                        exitAnim = text.exitAnim,
                        loopAnim = text.loopAnim,
                        animMs = text.animMs,
                    )
                    // Animated text becomes a chain of drawtext segments; each
                    // one feeds the next through an intermediate pad (issue #17).
                    val steps = textAnimSteps(
                        windowStartMs = clip.timelineStartMs,
                        windowEndMs = clip.timelineStartMs + end,
                        animMs = text.animMs,
                        enter = text.enterAnim != "NONE",
                        exit = text.exitAnim != "NONE",
                        loop = text.loopAnim != "NONE",
                    ) { localMs, duration -> spec.animFrameAt(localMs, duration) }
                    graph.append("[$current]")
                    graph.append(
                        drawtextChain(
                            spec = spec,
                            fontFile = clipFonts[clip.id] ?: fontFile,
                            steps = steps,
                            label = next,
                        ),
                    )
                }
                clip.stickerPath != null || clip.stickerAsset != null -> {
                    val input = stickerInputs.getValue(clip.id)
                    // Geometry from the shared plan; the preview and export
                    // therefore agree without a second sizing rule (issue #73).
                    val op = RenderPlanBuilder.overlayDrawOp(project, clip, clip.timelineStartMs)
                    val rect = op?.destRect
                    val side = rect
                        ?.let { it.width.coerceAtLeast(0f).roundToInt() }
                        ?.coerceAtLeast(1)
                        ?: stickerSidePx(
                            project.width.toFloat(),
                            clip.transform.scale,
                        ).roundToInt().coerceAtLeast(1)
                    val cx = rect?.centerX?.div(project.width)
                        ?.coerceIn(0f, 1f) ?: (0.5f + clip.transform.x).coerceIn(0f, 1f)
                    val cy = rect?.centerY?.div(project.height)
                        ?.coerceIn(0f, 1f) ?: (0.5f + clip.transform.y).coerceIn(0f, 1f)
                    val start = clip.timelineStartMs
                    val end = start + clip.durationMs()
                    val alphaValue = (op?.alpha ?: clip.transform.alpha).coerceIn(0f, 1f)
                    val alpha = String.format(Locale.US, "%.2f", alphaValue)
                    val rotation = op?.rotation ?: clip.transform.rotation
                    graph.append("[$input:v]scale=$side:$side,format=rgba,")
                    if (rotation != 0f) {
                        val degrees = decimal(rotation)
                        val radius = "$degrees*PI/180"
                        graph.append(
                            "rotate=a=$radius:ow=rotw($radius):oh=roth($radius):fillcolor=none,",
                        )
                    }
                    graph.append("colorchannelmixer=aa=$alpha[st$index];")
                    // Centre with overlay_w/overlay_h so a rotated PNG's grown
                    // bounding box keeps the same centre as the preview. The
                    // plan's rect is in frame pixels; the helper turns it into
                    // the overlay-relative expression.
                    graph.append("[$current][st$index]overlay=")
                    graph.append(
                        op?.let { EditPlan.overlayPosition(it, project.width, project.height) }
                            ?: ("x=(W*${decimal(cx)})-(overlay_w/2):" +
                                "y=(H*${decimal(cy)})-(overlay_h/2):"),
                    )
                    graph.append("enable=")
                    graph.append("between(t\\,${seconds(start)}\\,${seconds(end)})[$next];")
                }
                else -> return@forEachIndexed
            }
            current = next
        }

        // Output stage: fit the composited frame into the preset size and pad
        // any difference black. targetSize keeps the project aspect ratio, so
        // the pad is normally zero; it is there for odd/rounded dimensions.
        // This stays inside the same filter_complex because ffmpeg refuses a
        // -vf on a stream that already comes from a complex filtergraph.
        //
        // A frame-rate change is resampled here rather than left to `-r`: for
        // an output slower than the project (30 -> 24) the output option pads
        // one extra frame past the timeline end, so a 5.033 s project came out
        // 5.083 s. The fps filter drops duplicates on the exact grid instead.
        val (outWidth, outHeight) = settings.targetSize(project.width, project.height)
        val outFps = settings.effectiveFps(project)
        val fpsStage = if (outFps != project.fps.coerceIn(1, 120)) ",fps=$outFps" else ""
        // Trim after fps so the range is cut on the output frame grid, then
        // reset timestamps: each segment starts at 0 for the concat demuxer.
        val segmentStage = segment?.let {
            ",trim=start=${seconds(it.startMs)}:end=${seconds(it.endMs)}" +
                ",setpts=PTS-STARTPTS"
        }.orEmpty()
        graph.append(
            "[$current]scale=$outWidth:$outHeight:force_original_aspect_ratio=decrease," +
                "pad=$outWidth:$outHeight:(ow-iw)/2:(oh-ih)/2:color=black," +
                "setsar=1$fpsStage$segmentStage,format=yuv420p[vout];",
        )

        val filter = graph.toString().trimEnd(';')
        val videoCodec = when (settings.codec) {
            ExportCodec.H264 -> "libx264"
            ExportCodec.HEVC -> "hevc"
        }
        // One resolved value feeds -b:v/-maxrate/-bufsize and the estimate, so
        // 自动 and the presets cannot disagree (issue #21b). kbps is used for
        // both forms so the cap is always 2x the requested average.
        val videoKbps = settings.videoBitrateKbps(project)
        val args = mutableListOf<String>()
        args += inputs
        args += listOf("-filter_complex", filter, "-map", "[vout]")
        if (hasAudio) {
            val audioLabel = if (segment != null) SEGMENT_AUDIO_LABEL else AudioMix.OUTPUT_LABEL
            args += listOf("-map", "[$audioLabel]")
        }
        args += listOf(
            "-c:v", videoCodec,
            "-preset", "veryfast",
            "-b:v", "${videoKbps}k",
            "-maxrate", "${videoKbps}k",
            "-bufsize", "${videoKbps * 2}k",
            "-pix_fmt", "yuv420p",
        )
        if (settings.codec == ExportCodec.H264) {
            // x264's default ABR undershoots badly on simple content; CBR HRD
            // keeps the average at the requested rate (issue #21b).
            args += listOf(
                "-minrate", "${videoKbps}k",
                "-x264-params", "nal-hrd=cbr:force-cfr=1",
            )
        }
        // 0 keeps the project frame rate; be explicit so the output stream (not
        // just the concat chain) is stamped with the effective rate.
        args += listOf("-r", settings.effectiveFps(project).toString())
        if (hasAudio) {
            args += listOf("-c:a", "aac", "-b:a", "${settings.audioKbps}k")
        } else {
            // Nothing to mix: a silent movie rather than an empty audio track.
            args += "-an"
        }
        args += listOf("-movflags", "+faststart", output)
        return args
    }

    private data class Segment(
        val video: String,
        val videoLabel: String,
        val audio: String,
        val audioLabel: String,
        /** The video clip this segment plays, null for gaps. */
        val clipId: String? = null,
        /** Timeline length of the piece, used to place the next transition. */
        val durationMs: Long = 0L,
    )

    /**
     * Chains [segments] pairwise, using `xfade` when the incoming segment
     * starts with a transition and a plain concat otherwise. The xfade offset
     * is the accumulated duration so far minus the transition duration, i.e.
     * the moment the incoming picture starts blending in; the accumulated
     * duration then shrinks by exactly that overlap (matching the preview).
     * Audio crossfades with `acrossfade` over the same span so sound stays in
     * step with the picture.
     *
     * A transition only joins the *first* segment of the incoming clip; a gap
     * or any other segment before it is concatenated hard. Segments that are
     * not the clip a transition applies to are therefore never crossfaded.
     */
    private fun appendTransitionChain(
        graph: StringBuilder,
        segments: List<Segment>,
        overlaps: Map<String, TransitionOverlap>,
    ) {
        if (segments.isEmpty()) {
            graph.append("color=c=black:s=2x2:r=30:d=0.04,format=yuv420p[vcat];")
            graph.append("anullsrc=r=48000:cl=stereo,atrim=duration=0.04,asetpts=PTS-STARTPTS[acat];")
            return
        }
        var currentVideo = segments[0].videoLabel
        var currentAudio = segments[0].audioLabel
        var currentMs = segments[0].durationMs
        var step = 0
        for (index in 1 until segments.size) {
            val segment = segments[index]
            val transition = segment.clipId?.let { overlaps[it] }
            val id = step++
            val usesXfade = transition != null &&
                transition.durationMs > 0L &&
                transition.durationMs <= currentMs
            if (usesXfade && transition != null) {
                val duration = transition.durationMs
                val durationSec = seconds(duration)
                val offsetSec = seconds((currentMs - duration).coerceAtLeast(0L))
                graph.append("[$currentVideo][${segment.videoLabel}]")
                graph.append(
                    "xfade=transition=${TransitionKind.xfadeName(transition.transition.kind)}" +
                        ":duration=$durationSec:offset=$offsetSec[vt$id];",
                )
                graph.append("[$currentAudio][${segment.audioLabel}]")
                graph.append("acrossfade=d=$durationSec:c1=tri:c2=tri[at$id];")
                currentMs = (currentMs + segment.durationMs - duration).coerceAtLeast(0L)
            } else {
                graph.append("[$currentVideo][${segment.videoLabel}]")
                graph.append("concat=n=2:v=1:a=0[vt$id];")
                graph.append("[$currentAudio][${segment.audioLabel}]")
                graph.append("concat=n=2:v=0:a=1[at$id];")
                currentMs += segment.durationMs
            }
            currentVideo = "vt$id"
            currentAudio = "at$id"
        }
        graph.append("[$currentVideo]null[vcat];")
        graph.append("[$currentAudio]anull[acat];")
    }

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
                durationMs = gapMs,
            )
        }

        var cursor = 0L
        video.forEachIndexed { clipIndex, clip ->
            gap(cursor, clip.timelineStartMs)
            val duration = clip.durationMs()
            val speed = clip.speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
            val image = clip.sourcePath in imageSources
            val pre = if (image) {
                "trim=0:${seconds(clip.outMs - clip.inMs)},setpts=PTS-STARTPTS"
            } else {
                "trim=start=${seconds(clip.inMs)}:end=${seconds(clip.outMs)},setpts=PTS-STARTPTS"
            }
            val videoChain = "[$clipIndex:v]$pre" +
                if (clip.speedCurve != null) {
                    "," + EditPlan.speedCurveSetpts(
                        clip.speedCurve,
                        clip.outMs - clip.inMs,
                    )
                } else if (speed != 1f) {
                    // PTS was reset above, so this is `(PTS-STARTPTS) * 1/speed`.
                    ",setpts=${decimal(1f / speed)}*PTS"
                } else {
                    ""
                } +
                ",$tailTrim"
            val silent = image || clip.sourcePath in silentSources ||
                !project.originalAudio || project.videoTrack()?.muted == true ||
                clip.muted || clip.volume <= 0f
            val durationSec = seconds(duration)
            val audioChain = if (silent) {
                "anullsrc=r=48000:cl=stereo,atrim=duration=$durationSec,asetpts=PTS-STARTPTS"
            } else {
                val fadeIn = clip.fadeInMs.coerceIn(0, MAX_FADE_MS)
                val fadeOut = clip.fadeOutMs.coerceIn(0, MAX_FADE_MS)
                val fadeInFilter = if (fadeIn > 0) {
                    ",afade=t=in:st=0:d=${seconds(fadeIn.toLong())}"
                } else {
                    ""
                }
                // The fade-out clock runs on the source span: afade sees the
                // stream before atempo, so a 2x clip's 4 s source is still 4 s
                // there even though it plays 2 s on the timeline.
                val sourceSpan = (clip.outMs - clip.inMs).coerceAtLeast(0L)
                val fadeOutFilter = if (fadeOut > 0) {
                    val st = (sourceSpan - fadeOut).coerceAtLeast(0L)
                    ",afade=t=out:st=${seconds(st)}:d=${seconds(fadeOut.toLong())}"
                } else {
                    ""
                }
                val envelope = EditPlan.volumeEnvelopeFilter(
                    keyframes = clip.keyframes,
                    fallback = clip.volume,
                    sourceSpanMs = sourceSpan,
                )
                val effects = AudioMix.effectChain(clip.voice, clip.denoise)
                "[$clipIndex:a]atrim=start=${seconds(clip.inMs)}:end=${seconds(clip.outMs)}," +
                    "asetpts=PTS-STARTPTS" +
                    (if (envelope != null) {
                        ",$envelope"
                    } else if (clip.volume != 1f) {
                        ",volume=${decimal(clip.volume)}"
                    } else {
                        ""
                    }) +
                    // 变声 / 降噪 are export-only ffmpeg filters (issue #104).
                    // Resample to 48 kHz first so asetrate's 48000 base holds.
                    (if (effects.isNotEmpty()) ",aresample=48000,$effects" else "") +
                    (if (speed != 1f) ",${atempoChain(speed)}" else "") +
                    (if (effects.isNotEmpty()) {
                        ",apad=whole_dur=$durationSec,atrim=start=0:end=$durationSec"
                    } else {
                        ""
                    }) +
                    fadeInFilter + fadeOutFilter +
                    ",aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo"
            }
            val index = out.size
            out += Segment(
                video = videoChain,
                videoLabel = "v$index",
                audio = audioChain,
                audioLabel = "a$index",
                clipId = clip.id,
                durationMs = duration,
            )
            cursor = clip.timelineStartMs + duration
        }
        // The timeline ends after the last transition overlap has been
        // consumed; trailing gaps still become black.
        val tailMs = project.durationMs()
        gap(cursor, tailMs)
        return out
    }

    /**
     * Overlays every visible video track above the base one on the composed
     * `[vcat]` picture, bottom-most layer first (issue #52). Each clip gets
     * the same geometry as the GL preview: fit into the frame, then the clip's
     * keyframe transform (scale about the centre, offsets in half-frame units,
     * rotation, opacity). Audio of PIP clips is not mixed; only the base
     * track's sound and the AUDIO tracks are (see the class comment).
     *
     * Returns the label of the last link in the chain.
     */
    private fun appendPipVideoLayers(
        graph: StringBuilder,
        project: Project,
        clips: List<Clip>,
        clipInputs: Map<String, Int>,
        imageSources: Set<String>,
        startLabel: String,
    ): String {
        var current = startLabel
        clips.forEachIndexed { index, clip ->
            val input = clipInputs[clip.id] ?: return@forEachIndexed
            val speed = clip.speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
            val sourceSpan = (clip.outMs - clip.inMs).coerceAtLeast(1L)
            val startMs = clip.timelineStartMs
            val endMs = startMs + clip.durationMs()
            val transform = clip.transform
            val scale = transform.scale.coerceAtLeast(0.01f)
            val rotation = transform.rotation
            val alpha = transform.alpha.coerceIn(0f, 1f)
            // Centre from the shared render plan (issue #73): `x` is half-frame
            // units, so the frame fraction is 0.5 + x / 2 and 0.5 - y / 2. The
            // scale growth stays a filter expression so it costs no crop.
            val op = RenderPlanBuilder.from(project, startMs)
                .composeAt(startMs)
                .firstOrNull { it.clipId == clip.id }
            val cx = op?.destRect?.centerX?.div(project.width) ?: (0.5f + transform.x / 2f)
            val cy = op?.destRect?.centerY?.div(project.height) ?: (0.5f - transform.y / 2f)
            val layer = "vpx$index"
            graph.append("[$input:v]")
            graph.append(
                if (clip.sourcePath in imageSources) {
                    "trim=0:${seconds(sourceSpan)},setpts=PTS-STARTPTS"
                } else {
                    "trim=start=${seconds(clip.inMs)}:end=${seconds(clip.outMs)}," +
                        "setpts=PTS-STARTPTS"
                },
            )
            if (clip.speedCurve != null) {
                graph.append(",").append(
                    EditPlan.speedCurveSetpts(clip.speedCurve, sourceSpan),
                )
            } else if (speed != 1f) {
                graph.append(",setpts=${decimal(1f / speed)}*PTS")
            }
            // Place the picture at its timeline position; `enable` below keeps
            // it off screen outside that window.
            graph.append(",setpts=PTS+${seconds(startMs)}/TB")
            // Letterbox fit into the project frame, then the clip transform's
            // scale growth, matching RenderTimeline.layerMatrix.
            graph.append(
                ",scale=${project.width}:${project.height}" +
                    ":force_original_aspect_ratio=decrease," +
                    "scale=w=iw*${decimal(scale)}:h=ih*${decimal(scale)}:flags=bicubic",
            )
            if (rotation != 0f) {
                val degrees = decimal(rotation)
                val radius = "$degrees*PI/180"
                graph.append(
                    ",format=rgba,rotate=a=$radius:ow=rotw($radius):oh=roth($radius)" +
                        ":fillcolor=none",
                )
            }
            graph.append(",format=rgba,colorchannelmixer=aa=${decimal(alpha)}[$layer];")
            graph.append("[$current][$layer]overlay=")
            graph.append(
                "x=(W*${decimal(cx)})-(overlay_w/2):" +
                    "y=(H*${decimal(cy)})-(overlay_h/2):",
            )
            graph.append(
                "enable=between(t\\,${seconds(startMs)}\\,${seconds(endMs)}):" +
                    "eof_action=pass",
            )
            graph.append("[vp$index];")
            current = "vp$index"
        }
        return current
    }

    /**
     * One or more `drawtext` segments ending with the `label` pad. A static overlay
     * is a single segment; an animated one chains [TextAnimStep]s through
     * `[dtN]` pads (issue #17). The caller writes the input pad before it.
     */
    private fun drawtextChain(
        spec: TextSpec,
        fontFile: String,
        steps: List<TextAnimStep>,
        label: String,
    ): String {
        if (steps.size <= 1) {
            val step = steps.firstOrNull()
            val start = step?.startMs ?: spec.startMs
            val end = step?.endMs ?: spec.endMs
            return drawtext(spec, fontFile, start, end, step) + "[$label];"
        }
        val chain = StringBuilder()
        steps.forEachIndexed { index, step ->
            if (index > 0) chain.append("[dt$index]")
            chain.append(drawtext(spec, fontFile, step.startMs, step.endMs, step))
            if (index < steps.size - 1) chain.append("[dt${index + 1}]")
            chain.append(if (index < steps.size - 1) ";" else "[$label];")
        }
        return chain.toString()
    }

    private fun drawtext(
        text: TextSpec,
        fontFile: String,
        startMs: Long,
        endMs: Long,
        step: TextAnimStep? = null,
    ): String {
        val width = text.frameWidth.coerceAtLeast(1)
        val scale = width / 1080f
        val stepScale = step?.sizeScale?.coerceIn(0.1f, 3f) ?: 1f
        val size = (text.sizePx * scale * stepScale).roundToInt().coerceIn(8, 256)
        val a = String.format(Locale.US, "%.2f", (text.alpha * (step?.alpha ?: 1f)).coerceIn(0f, 1f))
        val align = when (text.align.lowercase()) {
            "left" -> "left"
            "right" -> "right"
            else -> "center"
        }
        val border = text.strokePx.coerceIn(0, 8).let { stroke ->
            if (stroke == 0) "" else {
                val w = (stroke * scale).roundToInt().coerceAtLeast(1)
                ":borderw=$w:bordercolor=${EditPlan.ffmpegColor(text.strokeColor)}@$a"
            }
        }
        val shadow = text.shadowPx.coerceIn(0, 16).let { shadowPx ->
            if (shadowPx == 0) "" else {
                val offset = (shadowPx * scale).roundToInt().coerceAtLeast(1)
                ":shadowx=$offset:shadowy=$offset:" +
                    "shadowcolor=${EditPlan.ffmpegColor(text.shadowColor)}@$a"
            }
        }
        val box = text.boxColor?.let { hex ->
            val pad = (text.boxPaddingPx.coerceIn(0, 64) * scale).roundToInt()
            ":box=1:boxcolor=${EditPlan.ffmpegColor(hex)}@$a:boxborderw=$pad"
        }.orEmpty()
        val spacing = text.lineSpacing.coerceIn(0.8f, 1.6f).let {
            if (it == 1f) "" else ":line_spacing=${decimal(it)}"
        }
        val offsetX = ((step?.offsetX ?: 0f) * scale).roundToInt()
        val offsetY = ((step?.offsetY ?: 0f) * scale).roundToInt()
        val x = if (offsetX == 0) "x=(w*${decimal(text.cx.coerceIn(0f, 1f))})-(text_w/2)"
        else "x=(w*${decimal(text.cx.coerceIn(0f, 1f))})-(text_w/2)+($offsetX)"
        val y = if (offsetY == 0) "y=(h*${decimal(text.cy.coerceIn(0f, 1f))})-(text_h/2)"
        else "y=(h*${decimal(text.cy.coerceIn(0f, 1f))})-(text_h/2)+($offsetY)"
        return "drawtext=fontfile='${quoteFilter(fontFile)}':" +
            "textfile='${quoteFilter(text.textFile)}':" +
            "fontsize=$size:" +
            "fontcolor=${EditPlan.ffmpegColor(text.colorHex)}@$a:" +
            "$x:$y:" +
            "text_align=$align$spacing$border$shadow$box:" +
            "enable='between(t\\,${seconds(startMs)}\\,${seconds(endMs)})'"
    }

    /** 3500 -> "3.500" */
    fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun decimal(value: Float): String =
        java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()

    /**
     * `atempo` legs preserving pitch for [speed]. One stage covers 0.5–2×;
     * 0.25× and 4× need two (`atempo=0.5,atempo=0.5`, `atempo=2.0,atempo=2.0`).
     * Input is clamped to the model's 0.25–4 range first.
     */
    internal fun atempoChain(speed: Float): String {
        var remaining = speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
        val stages = mutableListOf<Float>()
        while (remaining < 0.5f) {
            stages += 0.5f
            remaining /= 0.5f
        }
        while (remaining > 2f) {
            stages += 2f
            remaining /= 2f
        }
        // The loops leave a value inside [0.5, 2]; append it unless whole
        // stages already reached the target exactly (e.g. 4 → 2, 2).
        if (stages.isEmpty() || remaining != 1f) stages += remaining
        return stages.joinToString(",") {
            "atempo=" + String.format(Locale.US, "%.1f", it)
        }
    }

    /** Escapes a path for use inside an ffmpeg filter argument. */
    private fun quoteFilter(path: String): String =
        path.replace("\\", "\\\\").replace("'", "\\'").replace(":", "\\:")

    /** Label of the per-segment trimmed audio bed (issue #72). */
    private const val SEGMENT_AUDIO_LABEL = "aoutseg"
}

/** Outcome of a timeline export; [file] is set only when [ok]. */
data class TimelineExportResult(
    val ok: Boolean,
    val file: File?,
    val error: String?,
    /** Actual picture size written, 0 when nothing was produced. */
    val width: Int = 0,
    val height: Int = 0,
    /** Video + audio bitrate the preset asked for, kbps (0 = unknown). */
    val expectedKbps: Int = 0,
    /** Average bitrate measured from the finished file, kbps (0 = unknown). */
    val actualKbps: Int = 0,
    /** Predicted size from the same bitrate formula the sheet shows, bytes. */
    val estimatedBytes: Long = 0L,
    /** Stage that failed; null when the export succeeded or was cancelled. */
    val failedStage: ExportStage? = null,
    /**
     * Whether the partial output, finished segments and prepared audio are
     * still on disk, so the failure sheet can offer `从断点重试` (issue #47).
     * Segmented runs resume at the last finished segment (issue #72).
     */
    val resumable: Boolean = false,
    /** True when the run was split into segments and can resume per segment. */
    val segmented: Boolean = false,
    /** `cover.jpg` written beside the export (issue #72); null when not asked for. */
    val coverPath: String? = null,
    /** True when the cover was embedded as the MP4 poster track. */
    val coverEmbedded: Boolean = false,
) {
    /** Relative difference between the measured and requested bitrate. */
    val bitrateDeviation: Double
        get() = if (expectedKbps > 0 && actualKbps > 0) {
            (actualKbps - expectedKbps).toDouble() / expectedKbps
        } else {
            0.0
        }

    /** Encoder ignored the requested rate by more than [BITRATE_WARN_FRACTION]. */
    val bitrateWarning: Boolean
        get() = expectedKbps > 0 && actualKbps > 0 &&
            abs(bitrateDeviation) > BITRATE_WARN_FRACTION
}

/**
 * Runs [TimelineExportPlan] for a project into `media/videos`. Blocking, so
 * call from Dispatchers.IO. Temp text files live in `work/` and are always
 * deleted afterwards; no project file is modified.
 */
class TimelineExporter(private val editor: FfmpegEditor = FfmpegEditor()) {

    @Volatile
    private var cancelled = false

    /**
     * Runs one export. A timeline longer than [ExportSegments.TARGET_MS] is
     * encoded as keyframe-safe segments, concatenated with the `concat`
     * demuxer; [onSegment] fires after each finished segment so the caller can
     * persist resume progress (issue #72).
     *
     * [resume] is the persisted state of a failed or killed run. Segmented
     * runs reuse the segment directory and skip every finished file; a single
     * pass is restarted like before, since ffmpeg cannot append.
     */
    fun export(
        project: Project,
        settings: ExportSettings = ExportSettings(),
        onProgress: (Float) -> Unit = {},
        outputDir: File = AppDirs.videos,
        resume: ExportState? = null,
        onSegment: ((output: File, dir: File, done: Int, total: Int) -> Unit)? = null,
    ): TimelineExportResult {
        cancelled = false
        // A missing source is dropped before planning so the other clips still
        // export (EDITOR-SPEC §15, issue #23b).
        val exportable = project.withoutMissingSources { File(it).isFile }
        if (exportable.videoClips().isEmpty()) {
            return TimelineExportResult(false, null, "先添加至少一个视频片段")
        }
        @Suppress("NAME_SHADOWING")
        val project = exportable
        // Issue #100: transitions are GL shader passes. The compatibility
        // ffmpeg path refuses such projects instead of approximating them with
        // `xfade` (the old plan builder is kept only for legacy callers/tests).
        if (project.tracks.any { track -> track.clips.any { it.transitionIn != null } }) {
            return TimelineExportResult(
                false,
                null,
                "转场仅支持 GL 导出，兼容（ffmpeg）不做近似",
                failedStage = ExportStage.PREPARING,
            )
        }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            return TimelineExportResult(false, null, "导出失败，请重试")
        }
        val textClips = project.clipsOf(TrackKind.TEXT).filter { !it.text?.text.isNullOrBlank() }
        // Each clip picks the system font matching its family and weight; the
        // same candidates the preview's Typeface mapping stands in for.
        val clipFonts = HashMap<String, String>()
        textClips.forEach { clip ->
            val style = clip.text ?: return@forEach
            val font = TextFonts.resolve(style.fontFamily, style.bold, style.italic) { path ->
                File(path).isFile
            }
            if (font != null) clipFonts[clip.id] = font
        }
        if (textClips.any { !clipFonts.containsKey(it.id) }) {
            return TimelineExportResult(false, null, "这台设备缺少可用字体")
        }

        val stamp = System.currentTimeMillis()
        val textFiles = HashMap<String, String>()
        val tempFiles = mutableListOf<File>()
        val expected = project.effectiveDurationMs()
        val segments = ExportSegments.plan(expected, settings.effectiveFps(project))
        val segmentMode = segments.size > 1
        val resumed = resume != null && resume.canResume()
        val restored = resume?.takeIf {
            resumed && it.segmentsTotal == segments.size &&
                it.segmentsDone in 0..segments.size
        }
        val segmentDir = if (segmentMode) {
            restored?.segmentDir?.let { path -> File(path) }?.takeIf { it.isDirectory }
                ?: File(AppDirs.work, "seg-${project.id}-$stamp")
        } else {
            null
        }
        val output = if (resumed && !resume!!.outputPath.isBlank()) {
            File(resume.outputPath)
        } else {
            uniqueOutput(outputDir, settings.name, project.name, stamp)
        }
        // Leftovers from a killed run that is not the one being resumed (or
        // from an abandoned retry) would otherwise sit in work/ forever.
        runCatching {
            val work = AppDirs.work
            work.listFiles(FileFilter { file ->
                file.isDirectory &&
                    file.name.startsWith("seg-${project.id}-") &&
                    file.name != segmentDir?.name
            })?.forEach { it.deleteRecursively() }
            work.listFiles(FileFilter { file ->
                file.isFile && file.name.startsWith("seg-${project.id}-") && file.extension == "txt"
            })?.forEach { it.delete() }
        }
        var completed = if (restored != null) restored.segmentsDone else 0
        var success = false
        var cancelledOut = false
        // Written by the loop below so the failure result can say whether a
        // retry will skip finished segments.
        fun waitMessage(message: String, stage: ExportStage): TimelineExportResult {
            output.delete()
            return TimelineExportResult(
                false,
                null,
                message,
                failedStage = stage,
                resumable = segmentMode && completed > 0,
                segmented = segmentMode,
            )
        }
        try {
            textClips.forEach { clip ->
                val file = File(AppDirs.work, "tl-text-${clip.id}-$stamp.txt")
                // Wrap exactly like the preview so the exported line breaks
                // and alignment match the picture the user approved.
                val style = clip.text
                val content = if (style == null) "" else {
                    val fontSize = textFontPx(style.sizePx, project.width.toFloat())
                    val maxWidth = project.width * style.maxWidthFrac.coerceIn(0.1f, 1f)
                    wrapTextLines(style.text, maxWidth) { estimatedTextWidth(it, fontSize) }
                        .joinToString("\n")
                }
                file.writeText(content, Charsets.UTF_8)
                textFiles[clip.id] = file.absolutePath
                tempFiles += file
            }
            val silent = HashSet<String>()
            val images = HashSet<String>()
            project.videoClips().map { it.sourcePath }.distinct().forEach { path ->
                val file = File(path)
                if (isImage(file)) images += path else if (!hasAudio(file)) silent += path
            }
            // Bundled stickers are vectors; rasterise each clip once into work/
            // so ffmpeg gets a PNG while the preview keeps drawing vectors.
            val stickerImages = HashMap<String, String>()
            project.clipsOf(TrackKind.STICKER).forEach { clip ->
                val asset = clip.stickerAsset ?: return@forEach
                val bitmap = renderBuiltinSticker(asset, 512)
                    ?: return TimelineExportResult(false, null, "贴纸素材缺失")
                val file = File(AppDirs.work, "tl-sticker-${clip.id}-$stamp.png")
                file.parentFile?.mkdirs()
                val written = runCatching {
                    file.outputStream().use { stream ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
                    }
                }.getOrDefault(false)
                bitmap.recycle()
                if (!written) {
                    file.delete()
                    return TimelineExportResult(false, null, "贴纸素材缺失")
                }
                stickerImages[clip.id] = file.absolutePath
                tempFiles += file
            }

            fun buildTo(target: File, range: SegmentRange?): List<String> =
                TimelineExportPlan.build(
                    project = project,
                    output = target.absolutePath,
                    textFiles = textFiles,
                    fontFile = "",
                    silentSources = silent,
                    imageSources = images,
                    clipFonts = clipFonts,
                    stickerImages = stickerImages,
                    settings = settings,
                    segment = range,
                )

            if (!segmentMode) {
                val result = editor.run(buildTo(output, null), expected, onProgress)
                if (!result.ok) {
                    val stopped = result.error == "已取消" || cancelled
                    if (stopped) {
                        cancelledOut = true
                        output.delete()
                        return TimelineExportResult(false, null, "已取消")
                    }
                    return waitMessage(result.error ?: "导出失败，请重试", ExportStage.ENCODING)
                }
            } else {
                val dir = segmentDir!!
                dir.mkdirs()
                segments.forEachIndexed { index, range ->
                    if (cancelled) {
                        cancelledOut = true
                        return TimelineExportResult(false, null, "已取消")
                    }
                    val part = File(dir, ExportSegments.fileName(index))
                    // A resume restores every complete segment in order and
                    // re-encodes the one that was interrupted.
                    val restore = index < completed && part.isFile && part.length() > 0L
                    if (restore) {
                        Log.i(
                            TAG,
                            "resume: segment ${index + 1}/${segments.size} reused " +
                                "(${part.length()} bytes)",
                        )
                    }
                    if (!restore) {
                        part.delete()
                        val base = 0.05f + 0.90f * index / segments.size
                        val span = 0.90f / segments.size
                        val result = editor.run(
                            buildTo(part, range),
                            range.durationMs,
                        ) { fraction ->
                            onProgress((base + span * fraction).coerceIn(0f, 0.95f))
                        }
                        if (!result.ok) {
                            part.delete()
                            val stopped = result.error == "已取消" || cancelled
                            if (stopped) {
                                cancelledOut = true
                                return TimelineExportResult(false, null, "已取消")
                            }
                            return waitMessage(
                                result.error ?: "导出失败，请重试",
                                ExportStage.ENCODING,
                            )
                        }
                        if (!part.isFile || part.length() <= 0L) {
                            return waitMessage("分段编码失败", ExportStage.ENCODING)
                        }
                    }
                    // Never move the resume marker backwards: the reused
                    // segments from the persisted state stay counted.
                    completed = maxOf(completed, index + 1)
                    runCatching { onSegment?.invoke(output, dir, completed, segments.size) }
                    onProgress((0.05f + 0.90f * completed / segments.size).coerceAtMost(0.95f))
                }
                // `concat` copies the streams; each segment already starts on
                // an IDR, so the join needs no re-encode (issue #72).
                val listFile = File(AppDirs.work, "seg-${project.id}-$stamp.txt")
                val list = segments.indices.joinToString("\n") { index ->
                    val path = File(dir, ExportSegments.fileName(index)).absolutePath
                        .replace("'", "'\\''")
                    "file '$path'"
                } + "\n"
                listFile.writeText(list, Charsets.UTF_8)
                output.delete()
                val concat = editor.run(
                    listOf(
                        "-y",
                        "-f", "concat",
                        "-safe", "0",
                        "-i", listFile.absolutePath,
                        "-c", "copy",
                        "-movflags", "+faststart",
                        output.absolutePath,
                    ),
                    0L,
                ) { fraction -> onProgress((0.95f + fraction * 0.04f).coerceAtMost(0.99f)) }
                listFile.delete()
                if (!concat.ok) {
                    val stopped = concat.error == "已取消" || cancelled
                    if (stopped) {
                        cancelledOut = true
                        output.delete()
                        return TimelineExportResult(false, null, "已取消")
                    }
                    return waitMessage(concat.error ?: "分段拼接失败", ExportStage.MUXING)
                }
                onProgress(0.99f)
            }

            val actual = durationMs(output)
            if (!output.isFile || output.length() <= 0L ||
                (actual > 0L && abs(actual - expected) > MAX_DEVIATION_MS)
            ) {
                output.delete()
                return TimelineExportResult(
                    false,
                    null,
                    "导出失败，请重试",
                    failedStage = if (segmentMode) ExportStage.MUXING else ExportStage.ENCODING,
                    resumable = segmentMode && completed > 0,
                    segmented = segmentMode,
                )
            }
            // Report what was actually written; a preset above the project
            // size is honoured now, so this is the upscaled size (issue #72).
            val (actualWidth, actualHeight) = videoSize(output)
                ?: settings.targetSize(project.width, project.height)
            // Read the file back instead of trusting the encoder: x264's ABR
            // can land well below -b:v on easy content (issue #21b).
            val hasAudio = projectHasAudio(project, silent, images)
            val expectedKbps = settings.expectedBitrateKbps(project, hasAudio)
            val actualKbps = ExportProbe.averageBitrateKbps(output)
            val estimate = settings.estimateBytes(project, expected, hasAudio)
            if (expectedKbps > 0 && actualKbps > 0 &&
                abs(actualKbps - expectedKbps) > expectedKbps * BITRATE_WARN_FRACTION
            ) {
                Log.w(
                    TAG,
                    "bitrate off target: requested ${expectedKbps}k " +
                        "actual ${actualKbps}k (${output.name})",
                )
            }
            success = true
            return TimelineExportResult(
                ok = true,
                file = output,
                error = null,
                width = actualWidth,
                height = actualHeight,
                expectedKbps = expectedKbps,
                actualKbps = actualKbps,
                estimatedBytes = estimate,
                segmented = segmentMode,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "export crashed: ${t.message}", t)
            if (cancelled) {
                cancelledOut = true
                output.delete()
                return TimelineExportResult(false, null, "已取消")
            }
            output.delete()
            return TimelineExportResult(
                false,
                null,
                "导出失败，请重试",
                failedStage = ExportStage.ENCODING,
                resumable = segmentMode && completed > 0,
                segmented = segmentMode,
            )
        } finally {
            tempFiles.forEach { it.delete() }
            if (segmentMode) {
                // Finished segments are the resume point until the concat has
                // produced a valid file; cancel and success both clean up.
                if (success || cancelledOut || completed == 0) {
                    segmentDir?.deleteRecursively()
                }
            }
        }
    }

    fun cancel() {
        cancelled = true
        editor.cancel()
    }

    /**
     * Whether the plan will mux an audio stream. Mirrors the `mixInputs`
     * construction inside [TimelineExportPlan.build]: the video's own sound
     * needs [Project.originalAudio], an audible clip and a source that was not
     * detected as silent; AUDIO clips count when unmuted and non-blank.
     */
    private fun projectHasAudio(
        project: Project,
        silentSources: Set<String>,
        imageSources: Set<String>,
    ): Boolean {
        val track = project.videoTrack()
        val videoOwn = project.originalAudio && track != null &&
            AudioMix.trackGain(track) > 0f &&
            project.videoClips().any {
                !it.muted && it.volume > 0f &&
                    it.sourcePath !in silentSources && it.sourcePath !in imageSources
            }
        val clips = project.tracks
            .filter { it.kind == TrackKind.AUDIO && AudioMix.trackGain(it) > 0f }
            .flatMap { it.clips }
            .any { it.sourcePath.isNotBlank() && !it.muted }
        return videoOwn || clips
    }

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

    /** Decoded picture size of [file], or null when the container has none. */
    private fun videoSize(file: File): Pair<Int, Int>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
            if (width != null && height != null && width > 0 && height > 0) {
                width to height
            } else {
                null
            }
        } catch (e: RuntimeException) {
            null
        } catch (e: java.io.IOException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun uniqueOutput(dir: File, requestedName: String, projectName: String, stamp: Long): File {
        val stampText = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(stamp))
        val requested = requestedName.trim().ifBlank { projectName }
        val clean = requested
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .removeSuffix(".mp4")
            .removeSuffix(".MP4")
            .trim()
            .ifBlank { "工程" }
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
        const val TAG = "TimelineExporter"
        const val MAX_DEVIATION_MS = 1000L
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
        val FONT_CANDIDATES = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSansSC-Regular.otf",
            "/system/fonts/DroidSansFallback.ttf",
        )
    }
}
