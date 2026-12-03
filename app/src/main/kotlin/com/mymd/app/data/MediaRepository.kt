package com.mymd.app.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Plaintext media library: imports from SAF URIs into the app-private media
 * dirs and lists what is there. All disk work runs on [Dispatchers.IO].
 */
class MediaRepository(private val context: Context) {

    private val videoExtensions = setOf("mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "ts")
    private val photoExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
    private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus")

    suspend fun listVideos(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.videos, videoExtensions, MediaKind.VIDEO)
    }

    suspend fun listPhotos(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.photos, photoExtensions, MediaKind.PHOTO)
    }

    suspend fun listAudio(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.audio, audioExtensions, MediaKind.AUDIO)
    }

    /** Every plaintext item, for the folder-overview counters. */
    suspend fun counts(): Map<MediaKind, Pair<Int, Long>> = withContext(Dispatchers.IO) {
        mapOf(
            MediaKind.VIDEO to tally(AppDirs.videos, videoExtensions),
            MediaKind.PHOTO to tally(AppDirs.photos, photoExtensions),
            MediaKind.AUDIO to tally(AppDirs.audio, audioExtensions),
        )
    }

    suspend fun import(
        uris: List<Uri>,
        video: Boolean,
        onProgress: (Int, Int) -> Unit,
    ): List<MediaItem> = import(uris, if (video) MediaKind.VIDEO else MediaKind.PHOTO, onProgress)

    suspend fun import(
        uris: List<Uri>,
        kind: MediaKind,
        onProgress: (Int, Int) -> Unit,
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        AppDirs.ensure()
        val targetDir = when (kind) {
            MediaKind.VIDEO -> AppDirs.videos
            MediaKind.PHOTO -> AppDirs.photos
            MediaKind.AUDIO -> AppDirs.audio
        }
        val extensions = when (kind) {
            MediaKind.VIDEO -> videoExtensions
            MediaKind.PHOTO -> photoExtensions
            MediaKind.AUDIO -> audioExtensions
        }
        val video = kind == MediaKind.VIDEO
        val imported = ArrayList<MediaItem>(uris.size)
        onProgress(0, uris.size)
        uris.forEachIndexed { index, uri ->
            try {
                val item = importOne(uri, targetDir, extensions, video)
                if (item != null) imported += item
            } catch (e: IOException) {
                // Skip an unreadable URI rather than aborting the whole batch;
                // the caller can compare counts to show what failed.
            } catch (e: SecurityException) {
                // Permission revoked mid-import; same handling as above.
            }
            onProgress(index + 1, uris.size)
        }
        imported.sortedByDescending { it.addedAt }
    }

    suspend fun delete(item: MediaItem) = withContext(Dispatchers.IO) {
        if (!item.file.delete() && item.file.exists()) {
            throw IOException("could not delete ${item.file.name}")
        }
        Unit
    }

    fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            raw?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (e: RuntimeException) {
            0L
        } catch (e: IOException) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Pixel size of the first video stream, or null when unreadable. */
    fun videoSize(file: File): Pair<Int, Int>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w == null || h == null || w <= 0 || h <= 0) null
            else if (rotation == 90 || rotation == 270) h to w else w to h
        } catch (e: RuntimeException) {
            null
        } catch (e: java.io.IOException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** [File] can be handed straight to Coil (the video decoder is registered by the app). */
    fun thumbnailSource(file: File): Any = file

    // ---- internals -------------------------------------------------------

    private fun list(dir: File, extensions: Set<String>, kind: MediaKind): List<MediaItem> {
        val files = dir.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in extensions }
            .map { file ->
                MediaItem(
                    file = file,
                    name = file.name,
                    sizeBytes = file.length(),
                    durationMs = if (kind == MediaKind.VIDEO || kind == MediaKind.AUDIO) durationMs(file) else 0L,
                    isVideo = kind == MediaKind.VIDEO,
                    addedAt = file.lastModified(),
                    kind = kind,
                )
            }
            .sortedByDescending { it.addedAt }
            .toList()
    }

    private fun tally(dir: File, extensions: Set<String>): Pair<Int, Long> {
        val files = dir.listFiles() ?: return 0 to 0L
        var count = 0
        var bytes = 0L
        for (f in files) {
            if (f.isFile && f.extension.lowercase(Locale.ROOT) in extensions) {
                count++
                bytes += f.length()
            }
        }
        return count to bytes
    }

    private fun importOne(
        uri: Uri,
        targetDir: File,
        extensions: Set<String>,
        video: Boolean,
    ): MediaItem? {
        val rawName = displayName(uri) ?: return null
        val fallbackExt = if (video) "mp4" else "jpg"
        val baseName = sanitize(rawName, fallbackExt)
        val extension = baseName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in extensions) return null

        val target = uniqueTarget(targetDir, baseName)
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        try {
            stream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        return MediaItem(
            file = target,
            name = target.name,
            sizeBytes = target.length(),
            durationMs = if (video) durationMs(target) else 0L,
            isVideo = video,
            addedAt = target.lastModified(),
            kind = if (video) MediaKind.VIDEO else MediaKind.PHOTO,
        )
    }

    private fun displayName(uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0 && !cursor.isNull(column)) cursor.getString(column) else null
                    } else {
                        null
                    }
                }
        }.getOrNull()?.let { if (it.isNotBlank()) return it }
        // Some providers omit DISPLAY_NAME; fall back to the URI's last segment.
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun sanitize(rawName: String, fallbackExt: String): String {
        val cleaned = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""[\u0000-\u001F<>:"/\\|?*]"""), "_")
            .trim()
            .trimStart('.')
        val name = cleaned.ifEmpty { "media.$fallbackExt" }
        return if (name.contains('.')) name else "$name.$fallbackExt"
    }

    /** First free name, deduping as `base (1).ext`, `base (2).ext`, ... Never overwrites. */
    private fun uniqueTarget(dir: File, name: String): File {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var candidate = File(dir, name)
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($counter)$ext")
            counter++
        }
        return candidate
    }
}
