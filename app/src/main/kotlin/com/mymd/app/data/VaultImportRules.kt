package com.mymd.app.data

import java.util.Locale
import kotlin.math.roundToLong

/** State of one file in the 加密导入 queue. */
internal enum class VaultImportStatus { QUEUED, ENCRYPTING, DONE, SKIPPED, FAILED }

/**
 * One row of the import queue. Only used in memory: [name] is the source
 * display name and never reaches the index or a log.
 */
internal data class VaultImportItem(
    val name: String,
    val sizeBytes: Long,
    val isVideo: Boolean,
    val isAudio: Boolean,
    /** True for photo-picker URIs, which need MediaStore consent to delete. */
    val needsDeleteConsent: Boolean,
    val status: VaultImportStatus = VaultImportStatus.QUEUED,
    val progress: Float = 0f,
    val reason: String? = null,
)

/** Overall batch accounting shown above the queue. */
internal data class VaultImportProgress(
    val total: Int,
    val finished: Int,
    val fraction: Float,
    val bytesPerSecond: Double,
) {
    /** `正在加密 2/5 · 3.4 MB/s` (speed omitted until something moved). */
    val label: String
        get() {
            val base = "正在加密 $finished/$total"
            val speed = VaultImportRules.formatSpeed(bytesPerSecond) ?: return base
            return "$base · $speed"
        }
}

/**
 * Import rules shared by both sources (photo picker and SAF files). Pure
 * Kotlin so the queue accounting and the delete/consent policy stay in
 * `testDebugUnitTest`.
 */
internal object VaultImportRules {

    /** Audio is capped like the pickers; images/videos are streamed as-is. */
    const val AUDIO_MAX_BYTES: Long = 64L * 1024L * 1024L

    const val REASON_AUDIO_SIZE = "音频超过 64 MB，未加密"
    const val REASON_UNREADABLE = "无法读取文件"
    const val REASON_ENCRYPT = "加密失败，请重试"
    const val ORIGINAL_KEPT = "原文件已保留"

    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "ts")

    fun isAudio(mime: String?, name: String?): Boolean {
        if (mime?.startsWith("audio/") == true) return true
        return mime.isNullOrEmpty() && extensionOf(name) in AUDIO_EXTENSIONS
    }

    fun isVideo(mime: String?, name: String?): Boolean {
        if (mime?.startsWith("video/") == true) return true
        return mime.isNullOrEmpty() && extensionOf(name) in VIDEO_EXTENSIONS
    }

    /**
     * Why [uri with this name/size] must not be imported, or null. Only audio
     * has a size guard; a negative size means the provider did not report one,
     * so the copy loop enforces the limit instead.
     */
    fun rejection(mime: String?, name: String?, sizeBytes: Long): String? =
        if (isAudio(mime, name) && sizeBytes > AUDIO_MAX_BYTES) REASON_AUDIO_SIZE else null

    /**
     * Photo-picker documents cannot be removed with DocumentsContract; the
     * system asks for consent. A denied request means the original stays.
     */
    fun originalsKept(deleteRequested: Boolean, consentGranted: Boolean): Boolean =
        deleteRequested && !consentGranted

    /** The toast to show when a denied delete request left originals behind. */
    fun keptNotice(deleteRequested: Boolean, consentGranted: Boolean): String? =
        if (originalsKept(deleteRequested, consentGranted)) ORIGINAL_KEPT else null

    /** Queue accounting: finished rows plus the fraction of the current one. */
    fun progress(items: List<VaultImportItem>, elapsedMs: Long): VaultImportProgress {
        val total = items.size
        if (total == 0) return VaultImportProgress(0, 0, 0f, 0.0)
        val finished = items.count {
            it.status == VaultImportStatus.DONE ||
                it.status == VaultImportStatus.SKIPPED ||
                it.status == VaultImportStatus.FAILED
        }
        val current = items.firstOrNull { it.status == VaultImportStatus.ENCRYPTING }
            ?.progress?.coerceIn(0f, 1f) ?: 0f
        val fraction = ((finished + current) / total.toFloat()).coerceIn(0f, 1f)
        var processed = 0L
        for (item in items) {
            when (item.status) {
                VaultImportStatus.DONE -> processed += item.sizeBytes.coerceAtLeast(0L)
                VaultImportStatus.ENCRYPTING ->
                    processed += (item.sizeBytes.coerceAtLeast(0L) * item.progress.coerceIn(0f, 1f)).toLong()
                else -> Unit
            }
        }
        val bytesPerSecond = if (elapsedMs > 0L && processed > 0L) {
            processed * 1000.0 / elapsedMs
        } else {
            0.0
        }
        return VaultImportProgress(total, finished, fraction, bytesPerSecond)
    }

    private fun extensionOf(name: String?): String =
        name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()

    /** `3.4 MB/s`, or `512 KB/s` below 1 MB/s; null for a still queue. */
    internal fun formatSpeed(bytesPerSecond: Double): String? {
        if (!bytesPerSecond.isFinite() || bytesPerSecond <= 0.0) return null
        val kb = bytesPerSecond / 1024.0
        return if (kb < 1024.0) {
            "${kb.roundToLong()} KB/s"
        } else {
            String.format(Locale.ROOT, "%.1f MB/s", kb / 1024.0)
        }
    }
}
