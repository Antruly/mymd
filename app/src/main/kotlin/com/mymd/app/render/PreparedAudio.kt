package com.mymd.app.render

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * The AAC stream [AudioExport] produced, staged on disk so a later pass can
 * mux it without decoding and mixing the sources again (issue #47 resume).
 *
 * Format details (`format.txt`) cannot be serialised by the platform, so they
 * are written as the handful of values a muxer needs: MIME, sample rate,
 * channel count and the codec-specific data bytes (`csd-0`).
 */
internal class PreparedAudio private constructor(
    override val format: MediaFormat,
    private val records: File,
    override val sampleCount: Int,
) : MuxAudio {

    override fun writeToMuxer(muxer: MediaMuxer, track: Int) {
        writeSliceToMuxer(muxer, track, 0L, Long.MAX_VALUE, rebase = false)
    }

    override fun writeSliceToMuxer(muxer: MediaMuxer, track: Int, fromUs: Long, toUs: Long) {
        writeSliceToMuxer(muxer, track, fromUs, toUs, rebase = true)
    }

    /** Shared reader; [rebase] subtracts [fromUs] from every written timestamp. */
    private fun writeSliceToMuxer(
        muxer: MediaMuxer,
        track: Int,
        fromUs: Long,
        toUs: Long,
        rebase: Boolean,
    ) {
        DataInputStream(BufferedInputStream(FileInputStream(records))).use { input ->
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
                muxer.writeSampleData(track, java.nio.ByteBuffer.wrap(bytes), info)
            }
        }
    }

    companion object {
        private const val TAG = "PreparedAudio"
        private const val FORMAT_FILE = "format.txt"
        private const val RECORDS_FILE = "samples.bin"

        /** Copies [encoded]'s records and format into [dir] for a retry. */
        fun stage(encoded: EncodedAudio, dir: File): PreparedAudio? = runCatching {
            if (!dir.isDirectory && !dir.mkdirs()) return null
            val records = File(dir, RECORDS_FILE)
            encoded.samplesFile.copyTo(records, overwrite = true)
            File(dir, FORMAT_FILE).writeText(
                formatEncode(encoded.format),
                Charsets.UTF_8,
            )
            PreparedAudio(encoded.format, records, encoded.sampleCount)
        }.onFailure { Log.w(TAG, "staging prepared audio failed: ${it.message}") }.getOrNull()

        /** Reopens audio staged by [stage]; null when the files are gone/corrupt. */
        fun open(dir: File): PreparedAudio? = runCatching {
            val records = File(dir, RECORDS_FILE)
            if (!records.isFile || records.length() <= 0L) return null
            val format = formatDecode(File(dir, FORMAT_FILE).readText(Charsets.UTF_8))
                ?: return null
            PreparedAudio(format, records, countRecords(records))
        }.onFailure { Log.w(TAG, "opening prepared audio failed: ${it.message}") }.getOrNull()

        private fun formatEncode(format: MediaFormat): String {
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val csd = format.getByteBuffer("csd-0")?.let { buffer ->
                val copy = buffer.duplicate()
                val bytes = ByteArray(copy.remaining())
                copy.get(bytes)
                bytes.joinToString("") { "%02x".format(it) }
            }.orEmpty()
            return "$mime\n$sampleRate\n$channels\n$csd\n"
        }

        private fun formatDecode(text: String): MediaFormat? {
            val lines = text.lines()
            if (lines.size < 3) return null
            val mime = lines[0].trim().ifBlank { MediaFormat.MIMETYPE_AUDIO_AAC }
            val sampleRate = lines[1].trim().toIntOrNull() ?: return null
            val channels = lines[2].trim().toIntOrNull() ?: return null
            val format = MediaFormat.createAudioFormat(mime, sampleRate, channels)
            val csd = lines.getOrNull(3).orEmpty().trim()
            if (csd.isNotEmpty()) {
                val bytes = ByteArray(csd.length / 2) { index ->
                    csd.substring(index * 2, index * 2 + 2).toInt(16).toByte()
                }
                format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(bytes))
            }
            return format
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
    }
}
