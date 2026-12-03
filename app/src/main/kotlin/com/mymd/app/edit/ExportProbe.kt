package com.mymd.app.edit

import android.media.MediaMetadataRetriever
import android.util.Log
import java.io.File

/**
 * Reads a finished export back so the result page can compare what the
 * encoder actually produced with the preset the user picked (issue #21b).
 *
 * The average is `fileBytes * 8 / durationMs`, i.e. the same number `ffprobe`
 * reports as the format-level `bit_rate` after faststart. Encoders do not
 * always honour `KEY_BIT_RATE` (quality modes can ignore it), so this is the
 * only reliable way to tell the user the truth about the file.
 */
object ExportProbe {

    private const val TAG = "ExportProbe"

    /** Overall average bitrate in kbps; 0 when the file cannot be read. */
    fun averageBitrateKbps(file: File): Int {
        if (!file.isFile || file.length() <= 0L) return 0
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L
            if (durationMs > 0L) {
                (file.length() * 8L / durationMs).toInt()
            } else {
                val header = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toLongOrNull()
                    ?: 0L
                (header / 1000L).toInt()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not probe ${file.name}: ${t.message}")
            0
        } finally {
            runCatching { retriever.release() }
        }
    }
}
