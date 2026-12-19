package com.mymd.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.media.MediaMetadataRetriever
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TrackKind
import java.io.File

/**
 * Generates and caches a 240 px-wide cover frame for each draft project
 * (issue #107). The cover is the frame at the first visible video clip's
 * `inMs`; projects without decodable media get a dark placeholder at the
 * project aspect ratio. Files live beside `project.json` as `cover.jpg` and
 * `cover.sig`; the signature avoids re-decoding unless the first clip changed.
 */
object DraftCover {
    const val WIDTH_PX = 240
    const val FILE_NAME = "cover.jpg"
    private const val SIG_FILE = "cover.sig"
    private const val JPEG_QUALITY = 88
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")

    @Synchronized
    fun ensureCover(project: Project, projectDir: File): File? {
        return try {
            if (!projectDir.isDirectory && !projectDir.mkdirs() && !projectDir.isDirectory) {
                return null
            }
            val cover = File(projectDir, FILE_NAME)
            val sigFile = File(projectDir, SIG_FILE)
            val clip = firstVisualClip(project)
            val signature = buildString {
                append(clip?.id.orEmpty())
                append('|').append(clip?.sourcePath.orEmpty())
                append('|').append(clip?.inMs ?: 0L)
                append('|').append(project.width).append('x').append(project.height)
            }
            if (cover.isFile && cover.length() > 0L && sigFile.isFile &&
                runCatching { sigFile.readText(Charsets.UTF_8) }.getOrNull() == signature
            ) {
                return cover
            }
            val decoded = clip?.let { decodeFrame(File(it.sourcePath), it.inMs) }
            val source = decoded ?: placeholder(project.width, project.height)
            val scaled = scaleToWidth(source)
            if (scaled !== source) source.recycle()
            val temp = File(projectDir, "$FILE_NAME.part")
            val written = runCatching {
                temp.outputStream().use { out ->
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                        error("compress failed")
                    }
                }
                if (!temp.renameTo(cover)) {
                    temp.copyTo(cover, overwrite = true)
                    temp.delete()
                }
                val sigTemp = File(projectDir, "$SIG_FILE.part")
                sigTemp.writeText(signature, Charsets.UTF_8)
                if (!sigTemp.renameTo(sigFile)) {
                    sigTemp.copyTo(sigFile, overwrite = true)
                    sigTemp.delete()
                }
                true
            }.getOrDefault(false)
            scaled.recycle()
            if (written && cover.isFile) cover else {
                temp.delete()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** First visible video clip whose source file still exists. */
    private fun firstVisualClip(project: Project): Clip? =
        project.tracks
            .filter { it.kind == TrackKind.VIDEO && it.visible }
            .flatMap { it.clips }
            .sortedBy { it.timelineStartMs }
            .firstOrNull { it.sourcePath.isNotBlank() && File(it.sourcePath).isFile }

    private fun decodeFrame(file: File, inMs: Long): Bitmap? {
        if (!file.isFile) return null
        val ext = file.extension.lowercase()
        return if (ext in IMAGE_EXTENSIONS) {
            decodeImage(file) ?: decodeVideo(file, inMs)
        } else {
            decodeVideo(file, inMs) ?: decodeImage(file)
        }
    }

    private fun decodeVideo(file: File, inMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(
                inMs.coerceAtLeast(0L) * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeImage(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= WIDTH_PX) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun scaleToWidth(source: Bitmap): Bitmap {
        val width = source.width.coerceAtLeast(1)
        val height = (source.height.toLong() * WIDTH_PX / width).toInt().coerceAtLeast(1)
        if (width == WIDTH_PX && source.height == height) return source
        return Bitmap.createScaledBitmap(source, WIDTH_PX, height, true)
    }

    private fun placeholder(projectWidth: Int, projectHeight: Int): Bitmap {
        val ratio = if (projectWidth > 0 && projectHeight > 0) {
            projectHeight.toFloat() / projectWidth
        } else {
            16f / 9f
        }
        val height = (WIDTH_PX * ratio).toInt().coerceIn(WIDTH_PX / 2, WIDTH_PX * 2)
        val bitmap = Bitmap.createBitmap(WIDTH_PX, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF191C22.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF2AE0C8.toInt()
            style = Paint.Style.FILL
        }
        val cx = WIDTH_PX / 2f
        val cy = height / 2f
        val radius = 28f
        val path = Path().apply {
            moveTo(cx - radius * 0.45f, cy - radius * 0.7f)
            lineTo(cx + radius * 0.75f, cy)
            lineTo(cx - radius * 0.45f, cy + radius * 0.7f)
            close()
        }
        canvas.drawPath(path, paint)
        return bitmap
    }
}
