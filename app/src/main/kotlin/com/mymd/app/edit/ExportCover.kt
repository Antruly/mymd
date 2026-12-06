package com.mymd.app.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.mymd.app.data.AppDirs
import java.io.File
import kotlin.math.roundToInt

/**
 * Cover frame of one export (issue #72).
 *
 * [timeMs] is a project timeline position (the playhead when the sheet opens);
 * [imagePath] is a local image the user picked from the gallery. At most one
 * is active: a picked image wins when both are set, so switching from 播放头
 * to 图库 cannot silently fall back to the frame.
 */
data class CoverSelection(
    val timeMs: Long = -1L,
    val imagePath: String = "",
) {
    val active: Boolean get() = timeMs >= 0L || imagePath.isNotBlank()

    companion object {
        val NONE = CoverSelection()
    }
}

/** Where the cover comes from; drives the sheet's three chips. */
enum class CoverSource(val label: String) {
    NONE("无"),
    PLAYHEAD("播放头"),
    GALLERY("图库"),
}

/** What [ExportCover.attach] produced. [embedded] is false when the muxer refused the poster. */
data class CoverResult(
    val sidecar: File? = null,
    val embedded: Boolean = false,
)

/**
 * Writes the cover JPEG beside the finished MP4 and, when the bundled ffmpeg
 * supports it, embeds the same JPEG as the MP4's `attached_pic` poster
 * (issue #72). The sidecar is always attempted first: even a container that
 * rejects poster tracks leaves the user with `cover.jpg`.
 *
 * All work is local; nothing is sent anywhere. The gallery source is copied
 * into the app's own `work/` directory by [copyFromUri] and deleted once the
 * cover has been written.
 */
object ExportCover {

    private const val TAG = "ExportCover"

    /** Sidecar name the issue asks for, written next to the MP4. */
    const val FILE_NAME = "cover.jpg"

    /** Longest side of the stored JPEG; a poster never needs full 4K. */
    private const val MAX_SIDE = 1080

    private const val JPEG_QUALITY = 90

    /**
     * Extracts [selection] into `cover.jpg` beside [video] and tries to embed
     * it as the poster frame. Safe to call after a successful export only.
     */
    fun attach(video: File, selection: CoverSelection): CoverResult {
        if (!selection.active || !video.isFile) return CoverResult()
        val sidecar = File(video.parentFile ?: return CoverResult(), FILE_NAME)
        val written = if (selection.imagePath.isNotBlank()) {
            writeGallery(File(selection.imagePath), sidecar)
        } else {
            extractFrame(video, selection.timeMs, sidecar)
        }
        deleteGallerySource(selection)
        if (!written) {
            sidecar.delete()
            Log.w(TAG, "cover frame could not be written for ${video.name}")
            return CoverResult()
        }
        val embedded = embedPoster(video, sidecar)
        Log.i(TAG, "cover written ${sidecar.absolutePath} embedded=$embedded")
        return CoverResult(sidecar = sidecar, embedded = embedded)
    }

    /**
     * Copies an image picked through SAF into `work/` as a JPEG. Returns null
     * when the URI cannot be decoded (corrupt/unsupported image); the caller
     * keeps the previous selection then.
     */
    fun copyFromUri(context: Context, uri: Uri): CoverSelection? {
        // A sheet reopened after a cancelled export would otherwise leave the
        // previous gallery copy behind.
        runCatching {
            AppDirs.work.listFiles { file ->
                file.isFile && file.name.startsWith("export-cover-")
            }?.forEach { it.delete() }
        }
        val target = File(AppDirs.work, "export-cover-${System.currentTimeMillis()}.jpg")
        if (!target.parentFile.isDirectory && !target.parentFile.mkdirs()) return null
        val bitmap = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull() ?: return null
        val scaled = scaleDown(bitmap)
        val written = runCatching {
            target.outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
        }.getOrDefault(false)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        if (!written || target.length() <= 0L) {
            target.delete()
            return null
        }
        return CoverSelection(imagePath = target.absolutePath)
    }

    /** Grabs frame [timeMs] of [video] from the platform decoder. */
    fun extractFrame(video: File, timeMs: Long, target: File): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L
            val at = timeMs.coerceAtLeast(0L).let {
                if (durationMs > 0L) it.coerceAtMost((durationMs - 1L).coerceAtLeast(0L)) else it
            }
            val frame = retriever.getFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(
                    at * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
                ?: return false
            writeJpeg(frame, target)
        } catch (t: Throwable) {
            Log.w(TAG, "cover extraction failed: ${t.message}")
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun writeGallery(source: File, target: File): Boolean {
        if (!source.isFile) return false
        val bitmap = runCatching { BitmapFactory.decodeFile(source.absolutePath) }.getOrNull()
            ?: return false
        return writeJpeg(bitmap, target)
    }

    private fun writeJpeg(bitmap: Bitmap, target: File): Boolean {
        val scaled = scaleDown(bitmap)
        val temp = File(target.parentFile, "${target.name}.tmp")
        val written = try {
            temp.outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
        } catch (t: Throwable) {
            false
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
        if (!written || temp.length() <= 0L) {
            temp.delete()
            return false
        }
        target.delete()
        if (temp.renameTo(target)) return true
        return temp.copyTo(target, overwrite = true).also { temp.delete() }.length() > 0L
    }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_SIDE) return bitmap
        val scale = MAX_SIDE.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * Remuxes [video] with [cover] as a still poster track. Returns false when
     * the ffmpeg build has no MP4 `attached_pic` support or the remux fails;
     * in that case the original MP4 is left byte-for-byte untouched.
     */
    private fun embedPoster(video: File, cover: File): Boolean {
        val parent = video.parentFile ?: return false
        val temp = File(parent, ".${video.name}.poster.mp4")
        val backup = File(parent, ".${video.name}.bak")
        temp.delete()
        backup.delete()
        val args = listOf(
            "-y",
            "-i", video.absolutePath,
            "-i", cover.absolutePath,
            // Picture and sound only: data/subtitle tracks would not survive a
            // `-c copy` remux anyway.
            "-map", "0:v:0",
            "-map", "0:a?",
            "-map", "1:v:0",
            "-c", "copy",
            "-disposition:v:1", "attached_pic",
            "-movflags", "+faststart",
            temp.absolutePath,
        )
        val result = runCatching { FfmpegEditor().run(args, 0L) {} }.getOrNull()
        if (result?.ok != true || temp.length() <= 0L) {
            temp.delete()
            Log.i(TAG, "poster embed unsupported or failed: ${result?.error ?: "no result"}")
            return false
        }
        if (!video.renameTo(backup)) {
            temp.delete()
            return false
        }
        if (!temp.renameTo(video)) {
            // Restore the finished export; nothing is lost.
            backup.renameTo(video)
            temp.delete()
            return false
        }
        backup.delete()
        return true
    }

    /** True when [path] is a work/ copy made by [copyFromUri]. */
    fun isTemporary(path: String): Boolean {
        if (path.isBlank()) return false
        return runCatching {
            val work = AppDirs.work.canonicalFile
            val file = File(path).canonicalFile
            file.parentFile == work && file.name.startsWith("export-cover-")
        }.getOrDefault(false)
    }

    /** Deletes the work/ copy of [selection] (cancel, non-resumable failure). */
    fun discard(selection: CoverSelection) {
        if (isTemporary(selection.imagePath)) {
            runCatching { File(selection.imagePath).delete() }
        }
    }

    /** Deletes only the work/ copy [copyFromUri] made, never a user file. */
    private fun deleteGallerySource(selection: CoverSelection) {
        discard(selection)
    }
}
