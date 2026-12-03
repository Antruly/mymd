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
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.effectiveFps
import com.mymd.app.edit.estimateBytes
import com.mymd.app.edit.expectedBitrateKbps
import com.mymd.app.edit.targetSize
import com.mymd.app.edit.videoBitrateKbps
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
class GlExporter {

    /** Progress sink; [fraction] is 0..1 and [label] is Chinese UI copy. */
    fun interface ProgressCallback {
        fun onProgress(fraction: Float, label: String)
    }

    @Volatile
    private var cancelled = false

    @Volatile
    private var running = false

    /**
     * Runs one export. Returns the same result type as the ffmpeg path so the
     * result page and callers stay unchanged.
     */
    fun export(
        project: Project,
        settings: ExportSettings,
        onProgress: ProgressCallback = ProgressCallback { _, _ -> },
        outputDir: File = AppDirs.exports,
    ): TimelineExportResult {
        if (running) return TimelineExportResult(false, null, "导出正在进行")
        running = true
        cancelled = false
        val durationMs = project.effectiveDurationMs()
        if (durationMs <= 0L) {
            running = false
            return TimelineExportResult(false, null, "先添加至少一个视频片段")
        }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            running = false
            return TimelineExportResult(false, null, "导出失败，请重试")
        }

        val (width, height) = settings.targetSize(project.width, project.height)
        val fps = settings.effectiveFps(project)
        // One value drives KEY_BIT_RATE, the encoder mode and the result check.
        val videoKbps = settings.videoBitrateKbps(project)
        val frameCount = ceil(durationMs / 1000.0 * fps).toInt().coerceAtLeast(1)
        val stamp = System.currentTimeMillis()
        val output = uniqueOutput(outputDir, settings.name, project.name, stamp)
        val tempDir = File(AppDirs.work, "gl-export-$stamp")
        tempDir.mkdirs()

        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var compositor: GlCompositor? = null
        var pipeline: TimelineFramePipeline? = null
        var muxerStarted = false
        var success = false

        val emitter = ProgressEmitter(onProgress)
        try {
            emitter.emit(0f, "正在混合音频")
            val audio = AudioExport.encode(
                project = project,
                durationMs = durationMs,
                audioKbps = settings.audioKbps,
                tempDir = tempDir,
                onProgress = { fraction ->
                    emitter.emit(0.02f + fraction * 0.13f, "正在混合音频")
                },
                cancelled = { cancelled },
            )
            checkCancelled()

            val mime = settings.codec.mime
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, videoKbps)
                // Without an explicit mode many encoders default to a quality
                // mode and ignore KEY_BIT_RATE (issue #21b). Prefer CBR, then
                // VBR, matching what this encoder advertises.
                bitrateModeFor(mime)?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val created = MediaCodec.createEncoderByType(mime)
            encoder = created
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
                AudioExport.writeToMuxer(audio, mediaMuxer, audioTrack)
            }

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
            Log.w(TAG, "export failed: ${t.message}", t)
            if (cancelledNow) {
                return TimelineExportResult(false, null, "已取消")
            }
            return TimelineExportResult(false, null, failureMessage(t))
        } finally {
            pipeline?.release()
            compositor?.stop()
            runCatching { inputSurface?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            tempDir.deleteRecursively()
            if (!success) output.delete()
            running = false
        }
    }

    /** Stops the running export; the partial file is deleted by [export]. */
    fun cancel() {
        cancelled = true
    }

    // ---- internals -----------------------------------------------------------

    /**
     * Bitrate mode the encoder advertises for [mime]. CBR tracks the requested
     * average most closely; VBR is the fallback when the codec lacks CBR.
     * Null leaves the platform default untouched.
     */
    private fun bitrateModeFor(mime: String): Int? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue
            val capabilities = runCatching {
                info.getCapabilitiesForType(mime).encoderCapabilities
            }.getOrNull() ?: continue
            return when {
                capabilities.isBitrateModeSupported(
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
                ) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                capabilities.isBitrateModeSupported(
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
                ) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                else -> null
            }.also { Log.i(TAG, "encoder $mime bitrate mode=${it ?: "default"}") }
        }
        return null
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
    }
}
