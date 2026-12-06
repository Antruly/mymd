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
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.ExportState
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.edit.effectiveFps
import com.mymd.app.edit.estimateBytes
import com.mymd.app.edit.expectedBitrateKbps
import com.mymd.app.edit.missedBitrate
import com.mymd.app.edit.targetSize
import com.mymd.app.edit.videoBitrateBps
import com.mymd.app.edit.withoutMissingSources
import com.mymd.app.model.BlendMode
import com.mymd.app.model.Project
import com.mymd.app.model.effectiveDurationMs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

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
            // Create the encoder first so the bitrate mode is probed from the
            // codec that will actually encode. Querying the list by MIME can
            // return a different encoder than createEncoderByType picks; its
            // unsupported mode is then silently dropped or fails configure.
            val created = MediaCodec.createEncoderByType(mime)
            encoder = created
            val mode = bitrateModeFor(created.name, mime)
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, videoBps)
                // Without an explicit mode many encoders default to a quality
                // mode and ignore KEY_BIT_RATE (issue #21b). Prefer CBR, then
                // VBR, matching what this encoder advertises.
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
            pipeline = frames

            // The encoder announces its real output format (with SPS/PPS)
            // only after the first frame is drawn, so frame 0 is rendered
            // before the muxer is created. Draining it here both waits for the
            // format and keeps the encoder's output queue moving.
            if (!frames.renderAt(0L, 0L)) {
                throw IllegalStateException("render failed at 0ms")
            }
            // Resuming reuses the partial file's name, but the muxer cannot
            // append to it: remove the stale attempt right before writing so
            // the new container never starts on top of old boxes (issue #47).
            if (resumed) output.delete()
            val mediaMuxer = MediaMuxer(
                output.absolutePath,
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
                audio.writeToMuxer(mediaMuxer, audioTrack)
            }
            report(ExportStage.ENCODING)

            for (index in 0 until frameCount) {
                checkCancelled()
                if (index > 0) {
                    val timeMs = index * 1000L / fps
                    val presentationNs = index * 1_000_000_000L / fps
                    if (!frames.renderAt(timeMs, presentationNs)) {
                        throw IllegalStateException("render failed at ${timeMs}ms")
                    }
                }
                drainEncoder(created, mediaMuxer, videoTrack, bufferInfo, endOfStream = false)
                val fraction = 0.15f + 0.83f * (index + 1) / frameCount
                emitter.emit(fraction, "正在渲染 ${index + 1}/$frameCount")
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
                // (调节/混合/蒙版) cannot be reproduced by ffmpeg, so name the
                // real reason instead of a generic failure (issue #71).
                val message = if (project.usesGlOnlyEffects()) {
                    "该设备的 GL 导出失败；调节、混合与蒙版只支持 GL 导出"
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
            keepPartial = partialUsable
            return TimelineExportResult(
                false,
                null,
                failureMessage(t),
                failedStage = failedStage,
                resumable = partialUsable,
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
     * The ffmpeg graph has no 调节, 混合 or 蒙版 stages (issue #71), so a
     * project that uses any of them must not silently export without the
     * effect: those exports fail with a clear message instead of producing a
     * file that disagrees with the preview. Everything else may fall back.
     */
    private fun canUseCompatibilityExporter(project: Project): Boolean =
        !project.usesGlOnlyEffects()

    private fun Project.usesGlOnlyEffects(): Boolean =
        !colorAdjust.isNeutral ||
            tracks.any { track ->
                track.clips.any { clip -> clip.blend != BlendMode.NORMAL || clip.mask != null }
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
