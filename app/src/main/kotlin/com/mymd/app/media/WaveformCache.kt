package com.mymd.app.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mymd.app.model.Clip
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * RMS waveform envelope for AUDIO track clips (EDITOR-SPEC §10, issue #19).
 *
 * The first read decodes the clip's source window through [MediaCodec] and
 * caches 200 normalised points in `projects/<projectId>/waveform/<clipId>.json`;
 * the strip only ever sees the cached array. Pure decoding, no UI types, so it
 * has no business on the main thread: call [get] from Dispatchers.IO.
 */
class WaveformCache(private val projectDir: File) {

    private val cacheDir: File get() = File(projectDir, WAVEFORM_DIR)

    /** Cached envelope for [clip], extracting it once when the cache misses. */
    fun get(clip: Clip): FloatArray? {
        load(clip)?.let { return it }
        val extracted = extract(clip) ?: return null
        save(clip, extracted)
        return extracted
    }

    /** Cached envelope matching the clip's current source window, or null. */
    fun load(clip: Clip): FloatArray? {
        val file = fileFor(clip.id)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            // A trim invalidates the envelope: re-decode the new window.
            if (root.optString("sourcePath") != clip.sourcePath) return null
            if (root.optLong("inMs", -1L) != clip.inMs) return null
            if (root.optLong("outMs", -1L) != clip.outMs) return null
            val array = root.getJSONArray("points")
            FloatArray(array.length()) { i ->
                array.optDouble(i, 0.0).toFloat().coerceIn(0f, 1f)
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun save(clip: Clip, points: FloatArray) {
        runCatching {
            if (!cacheDir.isDirectory) cacheDir.mkdirs()
            val root = JSONObject().apply {
                put("sourcePath", clip.sourcePath)
                put("inMs", clip.inMs)
                put("outMs", clip.outMs)
                put("points", JSONArray().apply { points.forEach { put(it.toDouble()) } })
            }
            fileFor(clip.id).writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private fun fileFor(clipId: String): File = File(cacheDir, "$clipId.json")

    /** Decodes [clip]'s audio and reduces it to [POINTS] RMS buckets. */
    private fun extract(clip: Clip): FloatArray? {
        val input = File(clip.sourcePath)
        if (!input.isFile) return null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(input.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = candidate
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val startUs = (clip.inMs.coerceAtLeast(0L)) * 1_000L
            val endUs = (clip.outMs.coerceAtLeast(clip.inMs + 1L)) * 1_000L
            val spanUs = (endUs - startUs).coerceAtLeast(1L)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val sums = DoubleArray(POINTS)
            val counts = LongArray(POINTS)
            val info = MediaCodec.BufferInfo()
            var channelCount = 1
            var sampleRate = 48_000
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var inputDone = false
            var outputDone = false

            fun accumulate(buffer: java.nio.ByteBuffer, ptsUs: Long) {
                buffer.order(ByteOrder.LITTLE_ENDIAN)
                val bytesPerSample = when (pcmEncoding) {
                    AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
                    AudioFormat.ENCODING_PCM_8BIT -> 1
                    else -> 2
                }
                val frameBytes = (bytesPerSample * channelCount).coerceAtLeast(1)
                val frames = buffer.remaining() / frameBytes
                if (frames <= 0) return
                for (frame in 0 until frames) {
                    val timeUs = ptsUs + frame.toLong() * 1_000_000L / sampleRate.coerceAtLeast(1)
                    if (timeUs < startUs || timeUs >= endUs) continue
                    val bucket = (((timeUs - startUs) * POINTS) / spanUs).toInt()
                    if (bucket !in 0 until POINTS) continue
                    var frameSum = 0.0
                    for (channel in 0 until channelCount) {
                        val value = when (pcmEncoding) {
                            AudioFormat.ENCODING_PCM_FLOAT ->
                                buffer.getFloat().toDouble()
                            AudioFormat.ENCODING_PCM_8BIT ->
                                ((buffer.get().toInt() and 0xFF) - 128) / 128.0
                            AudioFormat.ENCODING_PCM_32BIT ->
                                buffer.getInt() / 2_147_483_648.0
                            else -> buffer.getShort() / 32_768.0
                        }
                        frameSum += value * value
                    }
                    sums[bucket] += frameSum / channelCount
                    counts[bucket]++
                }
            }

            val timeoutUs = 10_000L
            var guard = 0
            while (!outputDone && guard < MAX_ITERATIONS) {
                guard++
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                        val pts = extractor.sampleTime
                        if (size < 0 || pts > endUs) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, pts, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, timeoutUs)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = codec.outputFormat
                        channelCount = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            .coerceIn(1, 8)
                        sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            .coerceAtLeast(1)
                        pcmEncoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            out.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else {
                            AudioFormat.ENCODING_PCM_16BIT
                        }
                    }
                    else -> if (outIndex >= 0) {
                        if (info.size > 0) {
                            codec.getOutputBuffer(outIndex)?.let { buffer ->
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                accumulate(buffer, info.presentationTimeUs)
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            FloatArray(POINTS) { i ->
                if (counts[i] == 0L) 0f
                else sqrt(sums[i] / counts[i]).toFloat().coerceIn(0f, 1f)
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    companion object {
        const val POINTS = 200
        private const val WAVEFORM_DIR = "waveform"
        private const val MAX_ITERATIONS = 200_000
    }
}
