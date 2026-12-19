package com.mymd.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import android.view.Surface
import com.mymd.app.data.AppDirs
import com.mymd.app.edit.BITRATE_WARN_FRACTION
import com.mymd.app.edit.ExportProbe
import com.mymd.app.edit.ExportSegments
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.ExportState
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.edit.SegmentRange
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.edit.effectiveFps
import com.mymd.app.edit.estimateBytes
import com.mymd.app.edit.expectedBitrateKbps
import com.mymd.app.edit.missedBitrate
import com.mymd.app.model.TextPresets
import com.mymd.app.edit.targetSize
import com.mymd.app.edit.videoBitrateBps
import com.mymd.app.edit.withoutMissingSources
import com.mymd.app.model.BlendMode
import com.mymd.app.model.Project
import com.mymd.app.model.isEffectTrack
import com.mymd.app.model.effectiveDurationMs
import java.io.File
import java.io.FileFilter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Export through the preview's own renderer (issue #12b).
 *
 * Frames are drawn by [TimelineFramePipeline] with
 * [GlCompositor.drawFrameSync] into a `MediaCodec` input surface, so the
 * picture at timeline `t` is produced by the same layer math as the preview.
 * Audio is pre-mixed into AAC (see [AudioExport]) before the video pass
 * because `MediaMuxer` needs every track format before `start()`. Encoded
 * samples are muxed in one pass and the file is then rewritten with `moov`
 * before `mdat` (see [Mp4FastStart]).
 *
 * Blocking; run from a background thread (the export service). [cancel] may
 * be called from any thread and deletes the partial output through the
 * export loop's `finally`.
 */
class GlExporter(
    /**
     * Compatibility pipeline used when MediaCodec cannot hit an explicit
     * preset (VBR-only encoders). Kept injectable so the fallback decision can
     * be tested without an encoder.
     */
    private val compatibilityExporter: TimelineExporter = TimelineExporter(),
    /**
     * Decodes an imported LUT by content hash for the effect passes (issue
     * #84). Null makes a LUT pass read the identity cube; the compatibility
     * ffmpeg exporter cannot render effect tracks at all.
     */
    private val lutLoader: ((String) -> com.mymd.app.model.LutCube?)? = null,
) {

    /** Progress sink; [fraction] is 0..1 and [label] is Chinese UI copy. */
    fun interface ProgressCallback {
        fun onProgress(fraction: Float, label: String)
    }

    /**
     * Stage sink (issue #47). Called when a pipeline stage starts; [audioDir]
     * is the `work/` directory holding the prepared AAC stream, [resumed] tells
     * whether the run reused it. The service persists this to
     * `<project>.export.state` so a failure sheet can name the stage.
     */
    fun interface StageListener {
        fun onStage(stage: ExportStage, output: File, audioDir: File, resumed: Boolean)
    }

    @Volatile
    private var cancelled = false

    @Volatile
    private var running = false

    /**
     * Runs one export. Returns the same result type as the ffmpeg path so the
     * result page and callers stay unchanged.
     *
     * [resume] is the persisted state of a failed run (issue #47). When it can
     * resume, the same output path is reused and the prepared AAC stream in
     * [ExportState.audioPath] is muxed instead of being decoded again. The
     * video encode still restarts at frame 0: `MediaMuxer` cannot append, so
     * this is a restart that skips preparation, not a frame-exact resume.
     */
    fun export(
        project: Project,
        settings: ExportSettings,
        onProgress: ProgressCallback = ProgressCallback { _, _ -> },
        outputDir: File = AppDirs.exports,
        resume: ExportState? = null,
        onStage: StageListener = StageListener { _, _, _, _ -> },
        /**
         * Called after each finished segment of a segmented run (issue #72),
         * so the service can persist the resume point.
         */
        onSegment: ((output: File, dir: File, done: Int, total: Int) -> Unit)? = null,
    ): TimelineExportResult {
        if (running) {
            return TimelineExportResult(
                false,
                null,
                "导出正在进行",
                failedStage = ExportStage.PREPARING,
            )
        }
        // Missing sources are dropped so the remaining clips still render
        // (EDITOR-SPEC §15, issue #23b).
        @Suppress("NAME_SHADOWING")
        val project = project.withoutMissingSources { File(it).isFile }
        running = true
        cancelled = false
        // The preview must close its decoders before this pass opens its own:
        // two preview + two export decoders exceed the device's four-instance
        // cap (issue #12c). Claim first so the preview sees it on its next
        // frame, then wait for it to finish releasing.
        if (!RenderArbiter.beginExport()) {
            running = false
            return TimelineExportResult(
                false,
                null,
                "导出正在进行",
                failedStage = ExportStage.PREPARING,
            )
        }
        val durationMs = project.effectiveDurationMs()
        if (durationMs <= 0L) {
            RenderArbiter.endExport()
            running = false
            return TimelineExportResult(
                false,
                null,
                "先添加至少一个视频片段",
                failedStage = ExportStage.PREPARING,
            )
        }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            RenderArbiter.endExport()
            running = false
            return TimelineExportResult(
                false,
                null,
                "导出失败，请重试",
                failedStage = ExportStage.PREPARING,
            )
        }
        // A process killed mid-export (OOM, codec crash) cannot run the
        // `finally` that deletes the partial file, so a zero-byte .mp4 can
        // survive an older session. No export can be producing one right now
        // (the `running` guard is per process and this is the entry point), so
        // they are all stale (issue #12c).
        runCatching {
            RenderArbiter.stalePartialExports(outputDir).forEach { stale -> stale.delete() }
        }
        if (!RenderArbiter.awaitPreviewRelease(PREVIEW_RELEASE_WAIT_MS)) {
            Log.w(TAG, "preview still holds ${RenderArbiter.previewOpenSlots()} decoders")
        }

        val (width, height) = settings.targetSize(project.width, project.height)
        val fps = settings.effectiveFps(project)
        // One value drives KEY_BIT_RATE, the encoder mode and the result check.
        // MediaFormat takes bits per second; the preset is in kbps (issue #12c).
        val videoBps = settings.videoBitrateBps(project)
        val videoKbps = videoBps / 1000
        val frameCount = ceil(durationMs / 1000.0 * fps).toInt().coerceAtLeast(1)
        val stamp = System.currentTimeMillis()
        // A resumable state keeps the same output name, so the retry replaces
        // the partial file instead of leaving two half exports behind (#47).
        val resumed = resume != null && resume.canResume()
        val output = if (resumed) {
            File(resume!!.outputPath)
        } else {
            uniqueOutput(outputDir, settings.name, project.name, stamp)
        }
        val tempDir = File(AppDirs.work, "gl-export-$stamp")
        val audioDir = if (resumed && !resume!!.audioPath.isNullOrBlank()) {
            File(resume.audioPath!!)
        } else {
            File(AppDirs.work, "gl-audio-$stamp")
        }
        tempDir.mkdirs()
        audioDir.mkdirs()

        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var compositor: GlCompositor? = null
        var pipeline: TimelineFramePipeline? = null
        var muxerStarted = false
        var success = false
        // A failure in ENCODING/MUXING leaves the partial file and the prepared
        // audio for `从断点重试`; every other exit deletes both (issue #47).
        var keepPartial = false
        var stage = ExportStage.PREPARING

        fun report(next: ExportStage) {
            stage = next
            runCatching { onStage.onStage(next, output, audioDir, resumed) }
                .onFailure { Log.w(TAG, "stage listener failed", it) }
        }

        val emitter = ProgressEmitter(onProgress)
        // Issue #72: long timelines are encoded as keyframe-safe segments so a
        // killed process resumes at the last finished one. Declared before the
        // try so the failure and cleanup paths can see them.
        val segments = ExportSegments.plan(durationMs, fps)
        val segmented = segments.size > 1
        var completed = 0
        var segmentDir: File? = null
        try {
            report(ExportStage.PREPARING)
            emitter.emit(0f, if (resumed) "正在恢复导出" else "正在混合音频")
            Log.i(TAG, "export pipeline=GL ${output.name}${if (resumed) " (resume)" else ""}")
            Log.i(
                TAG,
                "export start ${output.name} ${width}x$height@$fps " +
                    "bps=$videoBps (${videoKbps}kbps) codec=${settings.codec.mime}",
            )
            // On a resume the AAC stream staged in `work/` is muxed again
            // instead of decoding and mixing every source (issue #47).
            var audio: MuxAudio? = null
            if (resumed) {
                audio = PreparedAudio.open(audioDir)
                if (audio != null) {
                    Log.i(TAG, "resume: reusing prepared audio (${audio.sampleCount} samples)")
                } else {
                    Log.w(TAG, "resume: prepared audio missing, decoding again")
                }
            }
            if (audio == null) {
                report(ExportStage.DECODING)
                val encoded = AudioExport.encode(
                    project = project,
                    durationMs = durationMs,
                    audioKbps = settings.audioKbps,
                    tempDir = tempDir,
                    onProgress = { fraction ->
                        emitter.emit(0.02f + fraction * 0.13f, "正在混合音频")
                    },
                    cancelled = { cancelled },
                )
                if (encoded != null) {
                    // Staged outside tempDir so a later retry can reuse it.
                    audio = PreparedAudio.stage(encoded, audioDir) ?: encoded
                }
            }
            checkCancelled()

            val mime = settings.codec.mime

            // Issue #72: long timelines are encoded as keyframe-safe segments
            // so a killed process resumes at the last finished one. Each
            // segment is its own encoder+muxer pair starting on an IDR; the
            // finished parts are joined with the concat demuxer (no re-encode).
            val restored = resume?.takeIf {
                resumed && it.segmentsTotal == segments.size &&
                    it.segmentsDone in 0..segments.size
            }
            segmentDir = if (segmented) {
                restored?.segmentDir?.let { path -> File(path) }?.takeIf { it.isDirectory }
                    ?: File(AppDirs.work, "gl-seg-${project.id}-$stamp")
            } else {
                null
            }
            completed = restored?.segmentsDone ?: 0
            // Leftovers from a killed run that is not being resumed would sit
            // in work/ forever; the current run's directory is kept.
            runCatching {
                AppDirs.work.listFiles(FileFilter { file ->
                    file.isDirectory &&
                        file.name.startsWith("gl-seg-${project.id}-") &&
                        file.name != segmentDir?.name
                })?.forEach { it.deleteRecursively() }
            }

            fun segmentNumber(range: SegmentRange): Int =
                (segments.indexOf(range) + 1).coerceAtLeast(1)

            /**
             * Encodes [range] of the timeline into [target]. `null` keeps the
             * whole timeline in one file. Resource fields are released before
             * returning so the next segment never doubles the decoder budget.
             */
            fun encodeRange(target: File, range: SegmentRange?, base: Float, span: Float) {
                checkCancelled()
                // Create the encoder first so the bitrate mode is probed from
                // the codec that will actually encode. Querying the list by
                // MIME can return a different encoder than createEncoderByType
                // picks; its unsupported mode is then dropped or fails configure.
                val created = MediaCodec.createEncoderByType(mime)
                encoder = created
                try {
                    val mode = bitrateModeFor(created.name, mime)
                    val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                        setInteger(
                            MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                        )
                        setInteger(MediaFormat.KEY_BIT_RATE, videoBps)
                        // Without an explicit mode many encoders default to a
                        // quality mode and ignore KEY_BIT_RATE (issue #21b).
                        // Prefer CBR, then VBR, as this encoder advertises.
                        mode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val surface = created.createInputSurface()
                    inputSurface = surface
                    created.start()

                    val renderer = GlCompositor(surface)
                    compositor = renderer
                    renderer.start(width, height)
                    renderer.setContentSize(project.width, project.height)
                    val frames = TimelineFramePipeline(renderer, project)
                    frames.lutLoader = lutLoader
                    pipeline = frames

                    val startFrame = range?.let { frameOf(it.startMs, fps) } ?: 0
                    val endFrame = range?.let { frameOf(it.endMs, fps) } ?: frameCount
                    val localCount = (endFrame - startFrame).coerceAtLeast(1)
                    // The encoder announces its real output format (with
                    // SPS/PPS) only after the first frame is drawn, so it is
                    // rendered before the muxer is created.
                    if (!frames.renderAt(startFrame * 1000L / fps, 0L)) {
                        throw IllegalStateException("render failed at ${startFrame}ms")
                    }
                    target.delete()
                    val mediaMuxer = MediaMuxer(
                        target.absolutePath,
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                    )
                    muxer = mediaMuxer
                    val bufferInfo = MediaCodec.BufferInfo()
                    val videoFormat = awaitVideoFormat(created, bufferInfo)
                    val videoTrack = mediaMuxer.addTrack(videoFormat)
                    val audioTrack = audio?.let { mediaMuxer.addTrack(it.format) } ?: -1
                    mediaMuxer.start()
                    muxerStarted = true
                    if (audio != null) {
                        if (range == null) {
                            audio.writeToMuxer(mediaMuxer, audioTrack)
                        } else {
                            audio.writeSliceToMuxer(
                                mediaMuxer,
                                audioTrack,
                                startFrame * 1_000_000L / fps,
                                endFrame * 1_000_000L / fps,
                            )
                        }
                    }
                    report(ExportStage.ENCODING)

                    for (local in 0 until localCount) {
                        checkCancelled()
                        if (local > 0) {
                            val index = startFrame + local
                            val timeMs = index * 1000L / fps
                            // Segment-local timestamps: the concat demuxer
                            // offsets each finished part by its duration.
                            val presentationNs = local * 1_000_000_000L / fps
                            if (!frames.renderAt(timeMs, presentationNs)) {
                                throw IllegalStateException("render failed at ${timeMs}ms")
                            }
                        }
                        drainEncoder(
                            created,
                            mediaMuxer,
                            videoTrack,
                            bufferInfo,
                            endOfStream = false,
                        )
                        val fraction = base + span * (local + 1) / localCount
                        val label = if (range == null) {
                            "正在渲染 ${local + 1}/$localCount"
                        } else {
                            "正在渲染第 ${segmentNumber(range)} 段 ${local + 1}/$localCount"
                        }
                        emitter.emit(fraction, label)
                    }
                    created.signalEndOfInputStream()
                    drainEncoder(
                        created,
                        mediaMuxer,
                        videoTrack,
                        bufferInfo,
                        endOfStream = true,
                    )
                    report(ExportStage.MUXING)
                    mediaMuxer.stop()
                    muxerStarted = false
                } finally {
                    runCatching { pipeline?.release() }
                    pipeline = null
                    runCatching { compositor?.stop() }
                    compositor = null
                    runCatching { inputSurface?.release() }
                    inputSurface = null
                    runCatching { encoder?.stop() }
                    runCatching { encoder?.release() }
                    encoder = null
                    runCatching { muxer?.release() }
                    muxer = null
                }
            }

            if (!segmented) {
                // Resuming reuses the partial file's name, but the muxer
                // cannot append: remove the stale attempt first (issue #47).
                if (resumed) output.delete()
                encodeRange(output, null, 0.15f, 0.83f)
            } else {
                val dir = segmentDir!!
                dir.mkdirs()
                segments.forEachIndexed { index, range ->
                    checkCancelled()
                    val part = File(dir, ExportSegments.fileName(index))
                    val restoredPart = index < completed && part.isFile && part.length() > 0L
                    if (restoredPart) {
                        Log.i(TAG, "resume: GL segment ${index + 1}/${segments.size} reused")
                    } else {
                        part.delete()
                        val base = 0.15f + 0.83f * index / segments.size
                        val span = 0.83f / segments.size
                        encodeRange(part, range, base, span)
                        if (!part.isFile || part.length() <= 0L) {
                            throw IllegalStateException("segment ${index + 1} produced no file")
                        }
                    }
                    completed = maxOf(completed, index + 1)
                    runCatching { onSegment?.invoke(output, dir, completed, segments.size) }
                        .onFailure { Log.w(TAG, "segment listener failed", it) }
                }
                report(ExportStage.MUXING)
                emitter.emit(0.98f, "正在拼接 ${segments.size} 段")
                if (!concatSegments(dir, segments.size, output)) {
                    throw IllegalStateException("segment concat failed")
                }
            }
            success = true
            emitter.emit(0.99f, "正在整理文件")
            if (!Mp4FastStart.relocate(output)) {
                // Not fatal: the file is still a valid MP4, just with the
                // index at the end. Recorded for diagnosis.
                Log.w(TAG, "faststart relocation skipped for ${output.name}")
            }
            // Read the average bitrate back from the container: the encoder's
            // requested format is not a promise (issue #21b). A deviation over
            // 30% is logged here and surfaced on the result page.
            val actualKbps = ExportProbe.averageBitrateKbps(output)
            val expectedKbps = settings.expectedBitrateKbps(project, hasAudio = audio != null)
            val estimate = settings.estimateBytes(project, durationMs, hasAudio = audio != null)
            if (expectedKbps > 0 && actualKbps > 0 &&
                abs(actualKbps - expectedKbps) > expectedKbps * BITRATE_WARN_FRACTION
            ) {
                Log.w(
                    TAG,
                    "bitrate off target: requested ${expectedKbps}k " +
                        "actual ${actualKbps}k (${output.name})",
                )
            }
            // A MediaCodec encoder that only offers VBR can undershoot an
            // explicit preset badly on static content, even though
            // KEY_BIT_RATE was correct. Run the compatibility pipeline instead
            // of handing the user a file at half the requested rate (#12c).
            if (canUseCompatibilityExporter(project) &&
                settings.missedBitrate(expectedKbps, actualKbps)
            ) {
                Log.w(
                    TAG,
                    "falling back to ffmpeg: ${actualKbps}k of ${expectedKbps}k requested",
                )
                Log.i(TAG, "export pipeline=ffmpeg (fallback bitrate)")
                // Give the codecs and GL context back before the compatibility
                // pass starts; the finally block then sees them already gone.
                pipeline?.release()
                pipeline = null
                compositor?.stop()
                compositor = null
                runCatching { inputSurface?.release() }
                inputSurface = null
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                encoder = null
                runCatching { muxer?.release() }
                muxer = null
                emitter.emit(0.99f, "正在按目标码率重新编码")
                val fallback = compatibilityExporter.export(
                    project = project,
                    settings = settings,
                    onProgress = { fraction ->
                        emitter.emit(0.99f + fraction * 0.01f, "正在按目标码率重新编码")
                    },
                    outputDir = outputDir,
                    // GL segment files cannot be trusted to match ffmpeg's
                    // encoder parameters, so the compatibility pass starts
                    // fresh (issue #72).
                    resume = resume?.copy(segmentDir = null, segmentsDone = 0, segmentsTotal = 0),
                )
                if (fallback.ok) {
                    // The GL attempt is a throwaway; only the fallback file
                    // should be left behind (and reported). When both passes
                    // started in the same second the names collide, so never
                    // delete the file the fallback just returned.
                    deleteUnlessSame(output, fallback.file)
                    success = true
                    emitter.emit(1f, "导出完成")
                    return fallback
                }
                Log.w(TAG, "ffmpeg fallback failed: ${fallback.error}")
            }
            emitter.emit(1f, "导出完成")
            return TimelineExportResult(
                ok = true,
                file = output,
                error = null,
                width = width,
                height = height,
                expectedKbps = expectedKbps,
                actualKbps = actualKbps,
                estimatedBytes = estimate,
                segmented = segmented,
            )
        } catch (t: Throwable) {
            val cancelledNow = cancelled || t is ExportCancelledException
            Log.w(TAG, "export failed in stage $stage: ${t.message}", t)
            if (cancelledNow) {
                return TimelineExportResult(false, null, "已取消")
            }
            // A partial muxer file plus the prepared audio is what a retry can
            // reuse (issue #47). Only an ENCODING/MUXING failure leaves one;
            // everything earlier has nothing worth keeping.
            val failedStage = stage
            // A segmented run resumes from its finished segments (issue #72);
            // otherwise the partial MP4 is what a retry can reuse (issue #47).
            val segmentsUsable = segmented && completed > 0 &&
                segmentDir?.isDirectory == true
            val partialUsable = (failedStage == ExportStage.ENCODING ||
                failedStage == ExportStage.MUXING) &&
                output.isFile && output.length() > 0L
            // A codec that cannot be created/configured (HEVC on some software
            // encoders, a >512 px HEVC frame, a missing surface mode) is a
            // capability gap, not a broken project: the compatibility pipeline
            // exists exactly for it. Only try it when the failed attempt did
            // not get far enough to leave its own file behind, and only for
            // projects the single-chain ffmpeg graph can composite.
            if (canUseCompatibilityExporter(project)) {
                Log.w(TAG, "GL export failed before encoding; retrying with ffmpeg", t)
                Log.i(TAG, "export pipeline=ffmpeg (fallback error)")
                // Hand the decoders and GL context back before ffmpeg opens its
                // own; otherwise the four-instance decoder cap can refuse the
                // compatibility pass its input.
                runCatching { pipeline?.release() }
                pipeline = null
                runCatching { compositor?.stop() }
                compositor = null
                runCatching { inputSurface?.release() }
                inputSurface = null
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                encoder = null
                runCatching { muxer?.release() }
                muxer = null
                emitter.emit(0.99f, "正在改用兼容编码")
                val fallback = compatibilityExporter.export(
                    project = project,
                    settings = settings,
                    onProgress = { fraction ->
                        emitter.emit(0.99f + fraction * 0.01f, "正在改用兼容编码")
                    },
                    outputDir = outputDir,
                    resume = resume?.copy(segmentDir = null, segmentsDone = 0, segmentsTotal = 0),
                )
                deleteUnlessSame(output, fallback.file)
                if (fallback.ok) {
                    success = true
                    emitter.emit(1f, "导出完成")
                    return fallback
                }
                Log.w(TAG, "ffmpeg fallback failed: ${fallback.error}")
                // The compatibility pass owns the output location now: nothing
                // of the GL attempt is kept for a resume. A GL-only effect
                // (转场/调节/混合/蒙版) cannot be reproduced by ffmpeg, so name
                // the real reason instead of a generic failure (issues #71/#100).
                val message = if (project.usesGlOnlyEffects()) {
                    "该设备的 GL 导出失败；转场、调节、混合、蒙版、抠图、美颜与花字只支持 GL 导出"
                } else {
                    fallback.error ?: failureMessage(t)
                }
                return TimelineExportResult(
                    false,
                    null,
                    message,
                    failedStage = failedStage,
                )
            }
            keepPartial = partialUsable || segmentsUsable
            return TimelineExportResult(
                false,
                null,
                failureMessage(t),
                failedStage = failedStage,
                resumable = partialUsable || segmentsUsable,
                segmented = segmented,
            )
        } finally {
            // `success` is only set after MediaMuxer.stop(); anything else
            // (throw, cancel, OutOfMemoryError) deletes the partial file so a
            // 0-byte export can never be mistaken for a result. Every step is
            // guarded individually: one wedged codec must not stop the rest of
            // the teardown or leak the decoder budget (issue #12c).
            runCatching { pipeline?.release() }
                .onFailure { Log.w(TAG, "pipeline release failed", it) }
            runCatching { compositor?.stop() }
                .onFailure { Log.w(TAG, "compositor stop failed", it) }
            runCatching { inputSurface?.release() }
                .onFailure { Log.w(TAG, "input surface release failed", it) }
            runCatching { encoder?.stop() }
                .onFailure { Log.w(TAG, "encoder stop failed", it) }
            runCatching { encoder?.release() }
                .onFailure { Log.w(TAG, "encoder release failed", it) }
            runCatching {
                if (muxerStarted) {
                    muxer?.stop()
                    muxerStarted = false
                }
            }.onFailure { Log.w(TAG, "muxer stop failed", it) }
            runCatching { muxer?.release() }
                .onFailure { Log.w(TAG, "muxer release failed", it) }
            tempDir.deleteRecursively()
            if (segmented) {
                // Finished GL segments are the resume point; success, cancel
                // and a non-resumable failure clean them up (issue #72).
                if (success || !keepPartial) segmentDir?.deleteRecursively()
            }
            if (!keepPartial) {
                if (!success) output.delete()
                // Prepared audio is only worth keeping for a resume; after a
                // success, cancel or unrecoverable failure it is dead weight.
                audioDir.deleteRecursively()
            }
            RenderArbiter.endExport()
            running = false
        }
    }

    /** Stops the running export; the partial file is deleted by [export]. */
    fun cancel() {
        cancelled = true
    }

    // ---- internals -----------------------------------------------------------

    /**
     * Bitrate mode the encoder named [codecName] advertises for [mime]. CBR
     * tracks the requested average most closely; VBR is the fallback when the
     * codec lacks CBR. Null leaves the platform default untouched.
     *
     * Using the created encoder's name (not the first list entry that supports
     * the MIME) matters: on the emulator the software encoder supports VBR
     * only, and a list probe could report CBR from a codec that was never
     * opened, so the average quietly drifted to whatever VBR chose (#12c).
     */
    private fun bitrateModeFor(codecName: String, mime: String): Int? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val info = list.codecInfos.firstOrNull {
            it.isEncoder && it.name == codecName &&
                it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        } ?: return null
        val capabilities = runCatching {
            info.getCapabilitiesForType(mime).encoderCapabilities
        }.getOrNull() ?: return null
        val mode = when {
            capabilities.isBitrateModeSupported(
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            ) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            capabilities.isBitrateModeSupported(
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            ) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            else -> null
        }
        Log.i(TAG, "encoder $codecName bitrate mode=${mode ?: "default"}")
        return mode
    }

    private fun checkCancelled() {
        if (cancelled) throw ExportCancelledException()
    }

    /** Timeline milliseconds to the nearest output frame index. */
    private fun frameOf(timeMs: Long, fps: Int): Int =
        (timeMs * fps / 1000.0).roundToInt().coerceAtLeast(0)

    /**
     * Joins the finished segment files with the concat demuxer. Streams are
     * copied: every segment was encoded with the same settings and starts on
     * an IDR, so no re-encode is needed (issue #72).
     */
    private fun concatSegments(dir: File, count: Int, output: File): Boolean {
        val list = File(dir, "concat.txt")
        val body = (0 until count).joinToString("\n") { index ->
            val path = File(dir, ExportSegments.fileName(index)).absolutePath
                .replace("\\", "\\\\")
                .replace("'", "'\\''")
            "file '$path'"
        } + "\n"
        return try {
            list.writeText(body, Charsets.UTF_8)
            output.delete()
            val result = FfmpegEditor().run(
                listOf(
                    "-y",
                    "-f", "concat",
                    "-safe", "0",
                    "-i", list.absolutePath,
                    "-c", "copy",
                    "-movflags", "+faststart",
                    output.absolutePath,
                ),
                0L,
            ) {}
            val ok = result.ok && output.isFile && output.length() > 0L
            if (!ok) Log.w(TAG, "concat failed: ${result.error}")
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "concat failed: ${t.message}")
            false
        } finally {
            list.delete()
        }
    }

    /**
     * Waits for the encoder's output format after the first frame and drains
     * any samples that arrive before it. `INFO_OUTPUT_FORMAT_CHANGED` is the
     * only place the codec-specific data is announced; `outputFormat` before
     * that point has no `csd-0` and the muxer would reject every sample.
     */
    private fun awaitVideoFormat(
        encoder: MediaCodec,
        info: MediaCodec.BufferInfo,
    ): MediaFormat {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < deadline) {
            val index = encoder.dequeueOutputBuffer(info, 10_000L)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> return encoder.outputFormat
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                index >= 0 -> encoder.releaseOutputBuffer(index, false)
            }
        }
        throw IllegalStateException("encoder never announced its output format")
    }

    /**
     * Drains every encoded buffer currently available. With [endOfStream] it
     * keeps waiting for `BUFFER_FLAG_END_OF_STREAM` instead of returning on the
     * first try-again, which is required before `MediaMuxer.stop()`.
     */
    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        track: Int,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean,
    ) {
        while (true) {
            val index = encoder.dequeueOutputBuffer(
                info,
                if (endOfStream) 10_000L else 0L,
            )
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                index >= 0 -> {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0) {
                        val buffer = encoder.getOutputBuffer(index)
                        if (buffer != null) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (eos) return
                }
                else -> if (!endOfStream) return
            }
        }
    }

    private fun failureMessage(t: Throwable): String {
        val text = (t.message ?: "").lowercase(Locale.US)
        return when {
            "no codec" in text || "cannot create" in text || "not found" in text ->
                "这台设备不支持该编码器，请改用兼容（ffmpeg）"
            "surface" in text -> "无法创建编码器画布，请改用兼容（ffmpeg）"
            else -> "导出失败，请重试"
        }
    }

    /** Deletes the failed GL attempt, unless the fallback reused its path. */
    private fun deleteUnlessSame(failed: File, fallback: File?) {
        if (fallback == null || failed.absolutePath != fallback.absolutePath) {
            failed.delete()
        }
    }

    /**
     * Whether the compatibility pipeline can stand in for the GL pass.
     *
     * The ffmpeg graph has no 调节, 混合, 蒙版, 色度抠图, 美颜 or 画布背景
     * stages (issues #71, #101, #102 and #103), so a project that uses any of
     * them must not
     * silently export without the effect: those exports fail with a clear
     * message instead of producing a file that disagrees with the preview.
     * Everything else may fall back.
     */
    private fun canUseCompatibilityExporter(project: Project): Boolean =
        !project.usesGlOnlyEffects()

    private fun Project.usesGlOnlyEffects(): Boolean =
        !colorAdjust.isNeutral ||
            canvasBackground.isCustomized ||
            tracks.any { track ->
                track.kind.isEffectTrack ||
                    track.clips.any { clip ->
                        clip.transitionIn != null ||
                            clip.blend != BlendMode.NORMAL || clip.mask != null ||
                            clip.chromaKey?.normalized()?.isActive == true ||
                            clip.beauty?.normalized()?.isNeutral == false ||
                            TextPresets.normalize(clip.text?.presetId ?: "") != TextPresets.NONE
                    }
            }

    private fun uniqueOutput(
        dir: File,
        requestedName: String,
        projectName: String,
        stamp: Long,
    ): File {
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

    /**
     * Coalesces progress to the spec's rate: a callback at most every 2 % or
     * every 500 ms, whichever comes first, plus the final 100 %.
     */
    private class ProgressEmitter(private val callback: ProgressCallback) {
        private var lastFraction = -1f
        private var lastNs = 0L

        fun emit(fraction: Float, label: String) {
            val value = fraction.coerceIn(0f, 1f)
            val now = System.nanoTime()
            val final = value >= 1f
            if (!final && value - lastFraction < 0.02f &&
                now - lastNs < 500_000_000L
            ) {
                return
            }
            lastFraction = value
            lastNs = now
            callback.onProgress(value, label)
        }
    }

    private companion object {
        const val TAG = "GlExporter"

        /** How long an export waits for the preview's decoders to close. */
        const val PREVIEW_RELEASE_WAIT_MS = 1_500L
    }
}
