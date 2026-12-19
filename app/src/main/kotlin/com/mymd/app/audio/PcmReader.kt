package com.mymd.app.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Mono PCM decoded for one analysis window. */
data class PcmMono(
    val samples: FloatArray,
    val sampleRate: Int,
    /** True when the requested window was longer than [PcmReader.MAX_ANALYSIS_MS]. */
    val truncated: Boolean,
)

/**
 * Decodes the audio track of a media file to mono float PCM with
 * `MediaExtractor` + `MediaCodec` (issue #20). Channels are averaged and the
 * result is linearly interpolated to [BeatDetector.TARGET_SAMPLE_RATE] so the
 * beat detector always sees 44.1 kHz.
 *
 * Analysis is bounded to [MAX_ANALYSIS_MS] of audio; [PcmMono.truncated] tells
 * the UI that only that much was examined. All methods block, so callers run
 * them off the main thread.
 */
object PcmReader {

    /** Analysis ceiling: three minutes per clip. */
    const val MAX_ANALYSIS_MS = 180_000L

    private const val TIMEOUT_US = 10_000L

    /**
     * Decodes the [startMs]..[endMs] window of [path]'s first audio track.
     * Throws [IllegalArgumentException] when the file has no audio track and
     * lets decoder errors propagate to the caller.
     */
    fun readMono(
        path: String,
        startMs: Long = 0L,
        endMs: Long = Long.MAX_VALUE,
    ): PcmMono {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("该文件没有音频轨道")
            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("无法识别音频格式")
            val startUs = (startMs.coerceAtLeast(0L)) * 1000L
            val endUs = when {
                endMs == Long.MAX_VALUE -> Long.MAX_VALUE
                endMs <= startMs -> startUs
                else -> endMs * 1000L
            }
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val mono = FloatSink()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sampleRate = inputFormat.optInt(MediaFormat.KEY_SAMPLE_RATE, 0)
            var channelCount = inputFormat.optInt(MediaFormat.KEY_CHANNEL_COUNT, 0)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var truncated = endMs != Long.MAX_VALUE && endMs - startMs > MAX_ANALYSIS_MS
            var limitSamples = Long.MAX_VALUE

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val buffer = codec.getInputBuffer(inputIndex)
                        val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                        val sampleTimeUs = extractor.sampleTime
                        // AAC/MP4 priming frames legitimately carry a small
                        // negative PTS (encoder delay); only a missing sample
                        // (size < 0) or a sample past the window ends input.
                        if (size < 0 || sampleTimeUs > endUs) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat
                        sampleRate = outputFormat.optInt(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                        channelCount = outputFormat.optInt(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                        pcmEncoding = outputFormat.optInt(
                            MediaFormat.KEY_PCM_ENCODING,
                            AudioFormat.ENCODING_PCM_16BIT,
                        )
                        if (sampleRate > 0) {
                            limitSamples = MAX_ANALYSIS_MS * sampleRate / 1000L
                        }
                    }

                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit

                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit

                    else -> if (outputIndex >= 0) {
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0 && sampleRate > 0 &&
                            channelCount > 0
                        ) {
                            val bytesPerSample =
                                if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val frameBytes = bytesPerSample * channelCount
                            val frames = info.size / frameBytes
                            if (frames > 0) {
                                val frameUs = 1_000_000.0 / sampleRate
                                // Seeking lands near the window start; drop the
                                // decoded frames that precede it.
                                val firstFrame = if (info.presentationTimeUs < startUs) {
                                    ceil((startUs - info.presentationTimeUs) / frameUs)
                                        .toInt()
                                        .coerceIn(0, frames)
                                } else {
                                    0
                                }
                                appendFrames(
                                    sink = mono,
                                    buffer = buffer,
                                    offset = info.offset,
                                    frames = frames,
                                    firstFrame = firstFrame,
                                    channels = channelCount,
                                    bytesPerSample = bytesPerSample,
                                    floatSamples = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT,
                                    limitSamples = limitSamples,
                                )
                                if (mono.size >= limitSamples) {
                                    truncated = true
                                    outputDone = true
                                }
                                val outputEndUs = info.presentationTimeUs +
                                    (frames * 1_000_000.0 / sampleRate).toLong()
                                if (outputEndUs >= endUs) outputDone = true
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            val decoded = mono.toArray()
            if (decoded.isEmpty()) {
                return PcmMono(FloatArray(0), BeatDetector.TARGET_SAMPLE_RATE, truncated)
            }
            val samples = if (sampleRate == BeatDetector.TARGET_SAMPLE_RATE) {
                decoded
            } else {
                resampleLinear(decoded, sampleRate, BeatDetector.TARGET_SAMPLE_RATE)
            }
            return PcmMono(samples, BeatDetector.TARGET_SAMPLE_RATE, truncated)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun appendFrames(
        sink: FloatSink,
        buffer: ByteBuffer,
        offset: Int,
        frames: Int,
        firstFrame: Int,
        channels: Int,
        bytesPerSample: Int,
        floatSamples: Boolean,
        limitSamples: Long,
    ) {
        val data = buffer.duplicate().apply {
            position(offset)
            limit(offset + frames * channels * bytesPerSample)
            order(ByteOrder.LITTLE_ENDIAN)
        }
        for (frame in firstFrame until frames) {
            if (sink.size >= limitSamples) break
            var sum = 0f
            for (channel in 0 until channels) {
                val index = frame * channels + channel
                sum += if (floatSamples) {
                    data.getFloat(index * 4)
                } else {
                    data.getShort(index * 2) / 32768f
                }
            }
            sink.add(sum / channels)
        }
    }

    /**
     * Simple linear interpolation resampling (issue #20 asks for exactly this).
     * [fromRate] must be positive; the output keeps the same duration.
     */
    fun resampleLinear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate <= 0 || toRate <= 0 || input.isEmpty()) return FloatArray(0)
        if (fromRate == toRate) return input
        val outputSize = (input.size.toDouble() * toRate / fromRate).roundToInt()
            .coerceAtLeast(1)
        val output = FloatArray(outputSize)
        val step = fromRate.toDouble() / toRate
        for (i in 0 until outputSize) {
            val position = i * step
            val index = position.toInt()
            val fraction = (position - index).toFloat()
            val a = input[index.coerceIn(0, input.size - 1)]
            val b = input[(index + 1).coerceIn(0, input.size - 1)]
            output[i] = a + (b - a) * fraction
        }
        return output
    }

    /** Growable float array so decoding does not box samples. */
    private class FloatSink(initialCapacity: Int = 1 shl 16) {
        private var data = FloatArray(initialCapacity)
        var size = 0
            private set

        fun add(value: Float) {
            if (size == data.size) data = data.copyOf(max(data.size * 2, 16))
            data[size++] = value
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }

    private fun MediaFormat.optInt(key: String, fallback: Int): Int =
        if (containsKey(key)) getInteger(key) else fallback
}
