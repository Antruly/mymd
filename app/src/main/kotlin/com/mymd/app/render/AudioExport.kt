package com.mymd.app.render

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.mymd.app.edit.AudioMix
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Thrown by [AudioExport] and [GlExporter] when the user cancels. */
class ExportCancelledException : Exception("已取消")

/** AAC samples ready to be written into a muxer's audio track. */
internal interface MuxAudio {
    val format: MediaFormat
    val sampleCount: Int

    /** Writes every sample, timestamps unchanged (single-pass export). */
    fun writeToMuxer(muxer: MediaMuxer, track: Int)

    /**
     * Writes the samples whose timestamps fall in `[fromUs, toUs)`, rebased so
     * the slice starts at 0 (issue #72 segmented export). A segment's audio
     * must start at its own 0 for the concat demuxer to line it up.
     */
    fun writeSliceToMuxer(muxer: MediaMuxer, track: Int, fromUs: Long, toUs: Long)
}

/** AAC samples produced ahead of the video pass so one muxer can hold both. */
internal class EncodedAudio(
    override val format: MediaFormat,
    val samplesFile: File,
    override val sampleCount: Int,
) : MuxAudio {
    override fun writeToMuxer(muxer: MediaMuxer, track: Int) {
        writeSliceToMuxer(muxer, track, 0L, Long.MAX_VALUE, rebase = false)
    }

    override fun writeSliceToMuxer(muxer: MediaMuxer, track: Int, fromUs: Long, toUs: Long) {
        writeSliceToMuxer(muxer, track, fromUs, toUs, rebase = true)
    }

    /** Shared reader; [rebase] subtracts [fromUs] from every written timestamp. */
    fun writeSliceToMuxer(
        muxer: MediaMuxer,
        track: Int,
        fromUs: Long,
        toUs: Long,
        rebase: Boolean,
    ) {
        DataInputStream(BufferedInputStream(FileInputStream(samplesFile))).use { input ->
            val info = MediaCodec.BufferInfo()
            repeat(sampleCount) {
                val size = input.readInt()
                val ptsUs = input.readLong()
                info.flags = input.readInt()
                info.offset = 0
                info.size = size
                val bytes = ByteArray(size)
                input.readFully(bytes)
                if (ptsUs < fromUs || ptsUs >= toUs) return@repeat
                info.presentationTimeUs = if (rebase) ptsUs - fromUs else ptsUs
                muxer.writeSampleData(track, ByteBuffer.wrap(bytes), info)
            }
        }
    }
}

/**
 * Audio half of the GL exporter (issue #12b): decode every audible source with
 * `MediaExtractor`/`MediaCodec`, apply the [AudioMix] gain envelope, sum into
 * one 48 kHz stereo 16-bit PCM stream and encode AAC-LC.
 *
 * The mix is staged on disk (`work/`) so a long project never has to hold the
 * whole waveform in memory. PCM is kept as float until the encoder conversion,
 * then limited to [AudioMix.LIMITER_LIMIT] like the ffmpeg graph.
 */
internal object AudioExport {

    private const val TAG = "AudioExport"
    private const val SAMPLE_RATE = 48_000
    private const val CHANNELS = 2
    private const val AAC_MIME = MediaFormat.MIMETYPE_AUDIO_AAC

    /** Safety bound for the decoder feed/drain loop. */
    private const val MAX_LOOPS = 200_000

    /** Try-again outputs tolerated after the decoder got its EOS. */
    private const val MAX_IDLE_LOOPS = 400

    /** Smallest raw AAC-LC frame worth muxing; smaller buffers are priming. */
    private const val MIN_AAC_FRAME_BYTES = 7

    private data class Source(
        val clip: Clip,
        val originalAudio: Boolean,
        val trackVolume: Float = 1f,
    )

    private data class DecodedPcm(
        val file: File,
        val sampleRate: Int,
        val channels: Int,
        /** Source time of the first decoded frame, microseconds. */
        val startUs: Long,
    )

    private data class Segment(
        val clip: Clip,
        val originalAudio: Boolean,
        val trackVolume: Float,
        val pcm: File,
        val frames: Int,
    )

    /**
     * Builds the AAC stream for [project], or null when the timeline has no
     * audible source. [onProgress] reports 0..1 across decode/mix/encode.
     * Blocking; run on a worker thread.
     */
    fun encode(
        project: Project,
        durationMs: Long,
        audioKbps: Int,
        tempDir: File,
        onProgress: (Float) -> Unit,
        cancelled: () -> Boolean,
    ): EncodedAudio? {
        val sources = collectSources(project)
        if (sources.isEmpty() || durationMs <= 0L) return null
        val totalFrames = (durationMs * SAMPLE_RATE / 1000L).toInt()
        if (totalFrames <= 0) return null

        val decoded = ArrayList<Pair<Source, DecodedPcm>>(sources.size)
        sources.forEachIndexed { index, source ->
            checkCancelled(cancelled)
            val rawRate = File(tempDir, "src-$index.raw")
            val pcm = runCatching { decodeNative(source.clip, rawRate) }
                .onFailure { Log.w(TAG, "decode failed for ${File(source.clip.sourcePath).name}: ${it.message}") }
                .getOrNull()
            if (pcm != null) decoded += source to pcm
            onProgress(0.35f * (index + 1) / sources.size)
        }
        if (decoded.isEmpty()) return null

        val segments = ArrayList<Segment>(decoded.size)
        decoded.forEachIndexed { index, (source, pcm) ->
            checkCancelled(cancelled)
            val timeline = File(tempDir, "seg-$index.f32")
            resampleToTimeline(pcm, source.clip, timeline, cancelled)
            val frames = (source.clip.durationMs() * SAMPLE_RATE / 1000L).toInt()
                .coerceAtLeast(0)
            if (frames > 0) {
                // 变声 / 降噪 (issue #104) run only on export through the
                // same ffmpeg filter chain as the compatibility exporter.
                val audible = if (AudioMix.hasEffect(source.clip.voice, source.clip.denoise)) {
                    applyExportEffects(source.clip, timeline, frames, tempDir, index, cancelled)
                } else {
                    timeline
                }
                segments += Segment(
                    source.clip,
                    source.originalAudio,
                    source.trackVolume,
                    audible,
                    frames,
                )
            }
            onProgress(0.35f + 0.35f * (index + 1) / decoded.size)
        }
        if (segments.isEmpty()) return null

        val mix = File(tempDir, "mix.f32")
        mixSegments(segments, totalFrames, mix, cancelled)
        checkCancelled(cancelled)
        onProgress(0.75f)

        val peak = peakOf(mix, totalFrames)
        val gain = if (peak > AudioMix.LIMITER_LIMIT && peak > 0f) {
            AudioMix.LIMITER_LIMIT / peak
        } else {
            1f
        }

        val encodedFile = File(tempDir, "audio.aac")
        val format = encodeAac(mix, totalFrames, encodedFile, audioKbps, gain, onProgress, cancelled)
            ?: return null
        val count = countRecords(encodedFile)
        return EncodedAudio(format, encodedFile, count)    }

    // ---- source selection ----------------------------------------------------

    private fun collectSources(project: Project): List<Source> {
        val sources = ArrayList<Source>()
        project.tracks.forEach { track ->
            val trackVolume = AudioMix.trackGain(track)
            if (trackVolume <= 0f) return@forEach
            when (track.kind) {
                TrackKind.VIDEO -> {
                    if (!project.originalAudio) return@forEach
                    track.clips.forEach { clip ->
                        if (isAudible(clip, trackVolume)) {
                            sources += Source(clip, originalAudio = true, trackVolume = trackVolume)
                        }
                    }
                }
                TrackKind.AUDIO -> track.clips.forEach { clip ->
                    if (isAudible(clip, trackVolume)) {
                        sources += Source(clip, originalAudio = true, trackVolume = trackVolume)
                    }
                }
                else -> Unit
            }
        }
        return sources
    }

    /** Blank, image, muted and silent clips contribute nothing. */
    private fun isAudible(clip: Clip, trackVolume: Float = 1f): Boolean =
        trackVolume > 0f && clip.sourcePath.isNotBlank() && !clip.muted &&
            clip.volume > 0f && sourceSpanMs(clip) > 0L

    private fun sourceSpanMs(clip: Clip): Long = (clip.outMs - clip.inMs).coerceAtLeast(0L)

    // ---- decode --------------------------------------------------------------

    private fun decodeNative(clip: Clip, outFile: File): DecodedPcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var output: DataOutputStream? = null
        try {
            extractor.setDataSource(clip.sourcePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = index
                    format = candidate
                    break
                }
            }
            val inputFormat = format ?: return null
            extractor.selectTrack(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null

            var sampleRate = inputFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var channels = inputFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 2)
                .coerceAtLeast(1)
            runCatching {
                inputFormat.setInteger(
                    MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            }
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            extractor.seekTo(clip.inMs * 1_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val inUs = clip.inMs * 1_000L
            val outUs = clip.outMs * 1_000L
            val stream = DataOutputStream(
                BufferedOutputStream(FileOutputStream(outFile), 1 shl 16),
            )
            output = stream
            val info = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false
            var startUs = Long.MIN_VALUE
            var written = 0L
            var guard = 0
            var idle = 0
            while (!outputEos && guard++ < MAX_LOOPS) {
                if (!inputEos) {
                    val sampleUs = extractor.sampleTime
                    if (sampleUs < 0 || sampleUs > outUs) {
                        val index = decoder.dequeueInputBuffer(10_000L)
                        if (index >= 0) {
                            decoder.queueInputBuffer(
                                index, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEos = true
                        }
                    } else {
                        val index = decoder.dequeueInputBuffer(10_000L)
                        if (index >= 0) {
                            val buffer = decoder.getInputBuffer(index)
                            val size = if (buffer == null) -1 else
                                extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(
                                    index, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputEos = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, sampleUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                when (val index = decoder.dequeueOutputBuffer(info, 10_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        // A codec that keeps saying "try again" after EOS is
                        // wedged; give up rather than spin for a minute.
                        idle++
                        if (inputEos && idle > MAX_IDLE_LOOPS) break
                    }
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        idle = 0
                        val outputFormat = decoder.outputFormat
                        sampleRate = outputFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            .coerceAtLeast(1)
                        channels = outputFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            .coerceAtLeast(1)
                    }
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> if (index >= 0) {
                        idle = 0
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0) {
                            val buffer = decoder.getOutputBuffer(index)
                            if (buffer != null) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val frames = info.size / 2 / channels
                                val usPerFrame = 1_000_000.0 / sampleRate
                                val first = ceil((inUs - info.presentationTimeUs) / usPerFrame)
                                    .toInt().coerceIn(0, frames)
                                val last = ceil((outUs - info.presentationTimeUs) / usPerFrame)
                                    .toInt().coerceIn(first, frames)
                                if (last > first) {
                                    val shorts = ShortArray(info.size / 2)
                                    buffer.asShortBuffer().get(shorts)
                                    if (startUs == Long.MIN_VALUE) {
                                        startUs = (info.presentationTimeUs +
                                            first * usPerFrame).toLong()
                                    }
                                    for (frame in first until last) {
                                        for (channel in 0 until channels) {
                                            stream.writeShort(
                                                shorts[frame * channels + channel].toInt(),
                                            )
                                        }
                                    }
                                    written += last - first
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(index, false)
                        if (eos) outputEos = true
                    }
                }
            }
            stream.flush()
            if (written <= 0L || startUs == Long.MIN_VALUE) {
                outFile.delete()
                return null
            }
            return DecodedPcm(outFile, sampleRate, channels, startUs)
        } finally {
            runCatching { output?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Resamples [decoded]'s native-rate PCM onto the timeline clock: output
     * frame j plays the source at `inMs + j * speed`, so clip speed and the
     * timeline offset are honoured. Produces interleaved float32 stereo.
     */
    private fun resampleToTimeline(
        decoded: DecodedPcm,
        clip: Clip,
        outFile: File,
        cancelled: () -> Boolean,
    ) {
        val frames = (clip.durationMs() * SAMPLE_RATE / 1000L).toInt().coerceAtLeast(0)
        if (frames == 0) {
            outFile.delete()
            return
        }
        val totalRaw = decoded.file.length() / 2L / decoded.channels
        RandomAccessFile(decoded.file, "r").use { raw ->
            val reader = RawPcmReader(raw, decoded.channels, totalRaw)
            val speed = clip.speed.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
            val span = (clip.outMs - clip.inMs).coerceAtLeast(0L)
            val curve = clip.speedCurve
            BufferedOutputStream(FileOutputStream(outFile), 1 shl 16).use { output ->
                val chunkFrames = 8192
                val bytes = ByteBuffer.allocate(chunkFrames * CHANNELS * 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                var j = 0
                while (j < frames) {
                    checkCancelled(cancelled)
                    bytes.clear()
                    val end = min(frames, j + chunkFrames)
                    while (j < end) {
                        val timelineUs = j * 1_000_000.0 / SAMPLE_RATE
                        val sourceUs = if (curve != null) {
                            clip.inMs * 1_000.0 + curve.sourceOffsetMs(
                                span,
                                (timelineUs / 1_000.0).toLong(),
                            ) * 1_000.0
                        } else {
                            clip.inMs * 1_000.0 + timelineUs * speed
                        }
                        val position = (sourceUs - decoded.startUs) *
                            decoded.sampleRate / 1_000_000.0
                        val left = reader.sample(position, 0)
                        val right = if (decoded.channels > 1) reader.sample(position, 1) else left
                        bytes.putFloat(left)
                        bytes.putFloat(right)
                        j++
                    }
                    output.write(bytes.array(), 0, bytes.position())
                }
            }
        }
    }

    /**
     * Runs the shared [AudioMix.effectChainTrimmed] over the timeline-aligned
     * segment with the bundled ffmpeg-kit, then pads/truncates the raw f32le
     * result to exactly [frames] stereo frames so the mixer never drifts.
     * Export-only: the preview player keeps playing the dry source.
     */
    private fun applyExportEffects(
        clip: Clip,
        input: File,
        frames: Int,
        tempDir: File,
        index: Int,
        cancelled: () -> Boolean,
    ): File {
        val filter = AudioMix.effectChainTrimmed(clip.voice, clip.denoise, clip.durationMs())
        val output = File(tempDir, "seg-$index.fx.f32")
        val args = listOf(
            "-y",
            "-f", "f32le",
            "-ar", SAMPLE_RATE.toString(),
            "-ac", CHANNELS.toString(),
            "-i", input.absolutePath,
            "-af", filter,
            "-f", "f32le",
            "-ar", SAMPLE_RATE.toString(),
            "-ac", CHANNELS.toString(),
            output.absolutePath,
        )
        val result = FfmpegEditor().run(args, clip.durationMs(), onProgress = {})
        checkCancelled(cancelled)
        if (!result.ok) {
            Log.w(TAG, "audio filter failed for ${clip.id}: ${result.error}")
            throw IllegalStateException("音频滤镜处理失败：${result.error ?: "未知错误"}")
        }
        normalizeF32(output, frames.toLong() * CHANNELS * 4L)
        return output
    }

    /** Pads with silence or trims [file] to exactly [expectedBytes]. */
    private fun normalizeF32(file: File, expectedBytes: Long) {
        check(file.isFile) { "音频滤镜没有生成输出" }
        RandomAccessFile(file, "rw").use { raf ->
            val length = raf.length()
            if (length > expectedBytes) {
                raf.setLength(expectedBytes)
            } else if (length < expectedBytes) {
                raf.seek(length)
                val zeros = ByteArray(8192)
                var remaining = expectedBytes - length
                while (remaining > 0) {
                    val count = min(remaining, zeros.size.toLong()).toInt()
                    raf.write(zeros, 0, count)
                    remaining -= count
                }
            }
        }
    }

    /** Random-access sampler over big-endian 16-bit PCM produced above. */
    private class RawPcmReader(
        private val file: RandomAccessFile,
        private val channels: Int,
        private val frames: Long,
    ) {
        private val cacheFrames = 16_384
        private var cacheStart = -1L
        private var cacheCount = 0
        private var cache = ShortArray(0)

        fun sample(position: Double, channel: Int): Float {
            if (position < 0.0 || position >= frames) return 0f
            val base = floor(position).toLong()
            val fraction = (position - base).toFloat()
            val a = valueAt(base, channel)
            val b = valueAt(base + 1, channel)
            return a + (b - a) * fraction
        }

        private fun valueAt(frame: Long, channel: Int): Float {
            if (frame < 0L || frame >= frames) return 0f
            ensure(frame)
            val offset = ((frame - cacheStart) * channels + channel).toInt()
            if (offset < 0 || offset >= cache.size) return 0f
            return cache[offset] / 32_768f
        }

        private fun ensure(frame: Long) {
            if (frame >= cacheStart && frame < cacheStart + cacheCount) return
            cacheStart = frame / cacheFrames * cacheFrames
            cacheCount = min(cacheFrames.toLong(), frames - cacheStart).toInt()
                .coerceAtLeast(0)
            cache = ShortArray(cacheCount * channels)
            if (cacheCount == 0) return
            file.seek(cacheStart * channels * 2L)
            val bytes = ByteArray(cacheCount * channels * 2)
            var read = 0
            while (read < bytes.size) {
                val n = file.read(bytes, read, bytes.size - read)
                if (n <= 0) break
                read += n
            }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            var index = 0
            while (buffer.remaining() >= 2 && index < cache.size) {
                cache[index++] = buffer.short
            }
        }
    }

    // ---- mix / limit / encode ------------------------------------------------

    private fun mixSegments(
        segments: List<Segment>,
        totalFrames: Int,
        mixFile: File,
        cancelled: () -> Boolean,
    ) {
        RandomAccessFile(mixFile, "rw").use { mix ->
            mix.setLength(totalFrames.toLong() * CHANNELS * 4L)
            val chunkFrames = 8192
            val chunkBytes = chunkFrames * CHANNELS * 4
            segments.forEach { segment ->
                val startFrame = (segment.clip.timelineStartMs * SAMPLE_RATE / 1000L)
                    .toInt()
                // Only the part of the clip that starts after 0 is mixed; a
                // clip ending past the project end is truncated.
                val firstFrame = max(0, startFrame)
                val lastFrame = min(totalFrames, startFrame + segment.frames)
                if (lastFrame <= firstFrame) return@forEach
                DataInputStream(
                    BufferedInputStream(FileInputStream(segment.pcm), 1 shl 16),
                ).use { input ->
                    // Seek to the part of the segment that lands on the timeline.
                    val skipBytes = (firstFrame - startFrame).toLong() * CHANNELS * 4L
                    var skipped = 0L
                    while (skipped < skipBytes) {
                        val n = input.skip(skipBytes - skipped)
                        if (n <= 0) break
                        skipped += n
                    }
                    var frame = firstFrame
                    val inBuf = ByteArray(chunkFrames * CHANNELS * 4)
                    val inView = ByteBuffer.wrap(inBuf).order(ByteOrder.LITTLE_ENDIAN)
                    val outBuf = ByteArray(chunkFrames * CHANNELS * 4)
                    val outView = ByteBuffer.wrap(outBuf).order(ByteOrder.LITTLE_ENDIAN)
                    while (frame < lastFrame) {
                        checkCancelled(cancelled)
                        val count = min(chunkFrames, lastFrame - frame)
                        input.readFully(inBuf, 0, count * CHANNELS * 4)
                        inView.clear()
                        mix.seek(frame.toLong() * CHANNELS * 4L)
                        mix.readFully(outBuf, 0, count * CHANNELS * 4)
                        outView.clear()
                        for (i in 0 until count) {
                            val timelineMs = (frame + i) * 1000L / SAMPLE_RATE
                            val gain = AudioMix.clipGainAt(
                                segment.clip,
                                timelineMs,
                                segment.originalAudio,
                                segment.trackVolume,
                            )
                            val left = inView.float * gain
                            val right = inView.float * gain
                            val position = outView.position()
                            outView.putFloat(position, outView.getFloat(position) + left)
                            outView.putFloat(position + 4, outView.getFloat(position + 4) + right)
                            outView.position(position + 8)
                        }
                        mix.seek(frame.toLong() * CHANNELS * 4L)
                        mix.write(outBuf, 0, count * CHANNELS * 4)
                        frame += count
                    }
                }
            }
        }
        // Trim the file back if the last segment did not reach the end? No:
        // silence is meaningful and the AAC stream must span the timeline.
    }

    private fun peakOf(mixFile: File, totalFrames: Int): Float {
        var peak = 0f
        RandomAccessFile(mixFile, "r").use { mix ->
            val bytes = ByteArray(8192 * CHANNELS * 4)
            var remaining = totalFrames.toLong() * CHANNELS * 4L
            while (remaining > 0) {
                val want = min(remaining, bytes.size.toLong()).toInt()
                var read = 0
                while (read < want) {
                    val n = mix.read(bytes, read, want - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) break
                val view = ByteBuffer.wrap(bytes, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                while (view.remaining() >= 4) {
                    peak = max(peak, kotlin.math.abs(view.float))
                }
                remaining -= read
            }
        }
        return peak
    }

    private fun encodeAac(
        mixFile: File,
        totalFrames: Int,
        outFile: File,
        bitrateKbps: Int,
        gain: Float,
        onProgress: (Float) -> Unit,
        cancelled: () -> Boolean,
    ): MediaFormat? {
        val format = MediaFormat.createAudioFormat(AAC_MIME, SAMPLE_RATE, CHANNELS).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        var codec: MediaCodec? = null
        var output: DataOutputStream? = null
        try {
            val encoder = MediaCodec.createEncoderByType(AAC_MIME)
            codec = encoder
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val stream = DataOutputStream(
                BufferedOutputStream(FileOutputStream(outFile), 1 shl 16),
            )
            output = stream
            val info = MediaCodec.BufferInfo()
            var outputFormat: MediaFormat? = null
            val chunkFrames = 1024
            val pcm = ByteArray(chunkFrames * CHANNELS * 2)
            var frame = 0
            var eosQueued = false
            RandomAccessFile(mixFile, "r").use { mix ->
                val floats = ByteArray(chunkFrames * CHANNELS * 4)
                while (!eosQueued || outputFormat != null) {
                    checkCancelled(cancelled)
                    val inputIndex = encoder.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0 && !eosQueued) {
                        val input = encoder.getInputBuffer(inputIndex)
                        val count = min(chunkFrames, totalFrames - frame)
                        if (count <= 0) {
                            encoder.queueInputBuffer(
                                inputIndex, 0, 0,
                                frame * 1_000_000L / SAMPLE_RATE,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            eosQueued = true
                        } else {
                            mix.seek(frame.toLong() * CHANNELS * 4L)
                            mix.readFully(floats, 0, count * CHANNELS * 4)
                            val view = ByteBuffer.wrap(floats).order(ByteOrder.LITTLE_ENDIAN)
                            val out = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until count * CHANNELS) {
                                val sample = (view.float * gain).coerceIn(-1f, 1f)
                                out.putShort((sample * 32_767f).roundToInt().toShort())
                            }
                            input?.clear()
                            input?.put(pcm, 0, count * CHANNELS * 2)
                            encoder.queueInputBuffer(
                                inputIndex, 0, count * CHANNELS * 2,
                                frame * 1_000_000L / SAMPLE_RATE, 0,
                            )
                            frame += count
                            onProgress(0.75f + 0.25f * frame / totalFrames)
                        }
                    }
                    // Drain every output that is ready.
                    while (true) {
                        val index = encoder.dequeueOutputBuffer(info, 0L)
                        when {
                            index == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                            index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                outputFormat = encoder.outputFormat
                            }
                            index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                            index >= 0 -> {
                                val eos = info.flags and
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                // The AAC encoder emits a 1–2 byte priming
                                // buffer at the start; it carries no frame and
                                // makes strict decoders (ffmpeg) fail.
                                if (info.size >= MIN_AAC_FRAME_BYTES) {
                                    val buffer = encoder.getOutputBuffer(index)
                                    if (buffer != null) {
                                        buffer.position(info.offset)
                                        buffer.limit(info.offset + info.size)
                                        val bytes = ByteArray(info.size)
                                        buffer.get(bytes)
                                        stream.writeInt(bytes.size)
                                        stream.writeLong(info.presentationTimeUs)
                                        stream.writeInt(info.flags)
                                        stream.write(bytes)
                                    }
                                }
                                encoder.releaseOutputBuffer(index, false)
                                if (eos) {
                                    eosQueued = true
                                    return outputFormat
                                }
                            }
                            else -> break
                        }
                    }
                }
            }
            stream.flush()
            return outputFormat
        } finally {
            runCatching { output?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun countRecords(file: File): Int {
        var count = 0
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            try {
                while (true) {
                    val size = input.readInt()
                    input.skipBytes(8 + 4)
                    input.skipBytes(size)
                    count++
                }
            } catch (_: Exception) {
                // EOF
            }
        }
        return count
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw ExportCancelledException()
    }

    private fun MediaFormat.intOr(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default
}
