package com.mymd.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.StickerImportRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** Outcome of one sticker import; [reason] is user-facing when [path] is null. */
data class StickerImportResult(
    val path: String?,
    val reason: String? = null,
    /** The source was animated; [path] is its first-frame PNG. */
    val animated: Boolean = false,
    /**
     * The original animated GIF/WebP kept in `assets/` next to the first-frame
     * PNG, so a later version can play it without re-importing (issue #18).
     */
    val originalPath: String? = null,
) {
    val ok: Boolean get() = path != null
}

/** Outcome of [MediaRepository.rename] (issue #36). */
sealed interface RenameResult {
    data class Success(val item: MediaItem) : RenameResult
    /** The editable stem failed validation; [message] is user-facing. */
    data class Invalid(val message: String) : RenameResult
    /** The source file vanished (deleted/moved) between listing and rename. */
    data object Missing : RenameResult
    /** `renameTo` failed (permissions, read-only volume). */
    data object Failed : RenameResult
}

/** Outcome of [MediaRepository.move] (issue #50). */
sealed interface MoveResult {
    data class Success(val item: MediaItem) : MoveResult
    /** The destination is invalid (outside the media root, hidden, …). */
    data class Invalid(val message: String) : MoveResult
    /** The source file vanished between listing and move. */
    data object Missing : MoveResult
    /** `renameTo` failed (permissions, read-only volume). */
    data object Failed : MoveResult
}

/** Outcome of [MediaRepository.createFolder] (issue #50). */
sealed interface FolderResult {
    data class Success(val dir: File) : FolderResult
    /** The typed name is unusable; [message] is user-facing. */
    data class Invalid(val message: String) : FolderResult
    data object Failed : FolderResult
}

/**
 * Plaintext media library: imports from SAF URIs into the app-private media
 * dirs and lists what is there. All disk work runs on [Dispatchers.IO].
 */
class MediaRepository(private val context: Context) {

    /** Plaintext recycle bin shared by every delete path (issue #33). */
    val trashStore: MediaTrash by lazy { MediaTrash(AppDirs.mediaRoot) }


    private val videoExtensions = setOf("mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "ts")
    private val photoExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
    private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus")

    /**
     * Every video under `media/`, including timeline exports (`media/导出/`)
     * and files the user moved into their own folders (issue #50). Scanning
     * the root keeps a moved file in the workbench, the 视频 folder and
     * 最近素材; hidden dirs such as `.trash` are skipped.
     */
    suspend fun listVideos(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.mediaRoot, videoExtensions, MediaKind.VIDEO, recursive = true)
    }

    /** Timeline exports only, for the workbench's 导出 filter (issue #48). */
    suspend fun listExports(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.exports, videoExtensions, MediaKind.VIDEO, recursive = true)
    }

    /**
     * Tells the system scanner about a finished export (issue #48). Only files
     * inside external storage need a MediaStore row; app-private internal files
     * are reached through the repository directly.
     */
    fun registerExport(file: File) {
        if (!file.isFile) return
        val externalRoot = runCatching { context.getExternalFilesDir(null) }
            .getOrNull()?.absolutePath ?: return
        if (!file.absolutePath.startsWith(externalRoot + File.separator)) return
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf(videoMime(file)),
                null,
            )
        }
    }

    suspend fun listPhotos(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.mediaRoot, photoExtensions, MediaKind.PHOTO, recursive = true)
    }

    suspend fun listAudio(): List<MediaItem> = withContext(Dispatchers.IO) {
        list(AppDirs.mediaRoot, audioExtensions, MediaKind.AUDIO, recursive = true)
    }

    /**
     * Every plaintext media file anywhere under `media/` (issue #50). This is
     * the 全部 tab of the file manager: imports, exports and anything moved
     * into a user folder. `media/.trash` and other hidden dirs are skipped.
     */
    suspend fun listAll(): List<MediaItem> = withContext(Dispatchers.IO) {
        val files = ArrayList<File>()
        collectFiles(AppDirs.mediaRoot, files)
        files.mapNotNull { file ->
            kindOf(file)?.let { mediaItem(file, it) }
        }.sortedByDescending { it.addedAt }
    }

    /** Every visible folder under `media/`, root first, for the move picker. */
    suspend fun listFolders(): List<File> = withContext(Dispatchers.IO) {
        val dirs = ArrayList<File>()
        collectFolders(AppDirs.mediaRoot, dirs)
        dirs.sortedBy { relativeFolder(it) }
    }

    /** Every plaintext item, for the folder-overview counters. */
    suspend fun counts(): Map<MediaKind, Pair<Int, Long>> = withContext(Dispatchers.IO) {
        val files = ArrayList<File>()
        collectFiles(AppDirs.mediaRoot, files)
        val counts = HashMap<MediaKind, LongArray>()
        for (file in files) {
            val kind = kindOf(file) ?: continue
            val row = counts.getOrPut(kind) { LongArray(2) }
            row[0] = row[0] + 1
            row[1] = row[1] + file.length()
        }
        MediaKind.entries.associateWith { kind ->
            val row = counts[kind]
            if (row == null) 0 to 0L else row[0].toInt() to row[1]
        }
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

    /**
     * Renames [item] to [newName] inside its current folder (issue #36). The
     * extension of the original file is always preserved, collisions get a
     * ` (2)`, ` (3)`, … suffix and the move is a single [File.renameTo] on the
     * same volume, so the bytes never leave the app-private media dir.
     *
     * [newName] is the stem the user typed (the dialog keeps the extension
     * outside the field); passing the full name is accepted too.
     */
    suspend fun rename(item: MediaItem, newName: String): RenameResult = withContext(Dispatchers.IO) {
        val source = item.file
        val extension = MediaNaming.extensionOf(source.name)
        val typedExtension = MediaNaming.extensionOf(newName)
        val stem = MediaNaming.stemOf(newName.trim())
        // Typing the extension again in the field must not double it.
        val effectiveStem = if (
            typedExtension.isNotEmpty() &&
            typedExtension.equals(extension, ignoreCase = true)
        ) {
            stem
        } else {
            newName.trim()
        }
        MediaNaming.validationError(effectiveStem, extension)?.let {
            return@withContext RenameResult.Invalid(it)
        }
        if (!source.isFile) return@withContext RenameResult.Missing
        val cleaned = MediaNaming.sanitiseStem(
            effectiveStem,
            MediaNaming.maxStemLength(extension),
        ).trim()
        if (cleaned.isEmpty()) return@withContext RenameResult.Invalid("名称不能为空")
        val folder = source.parentFile ?: return@withContext RenameResult.Failed
        val target = MediaNaming.uniqueName(folder, cleaned, extension)
        if (target.absolutePath == source.absolutePath) {
            return@withContext RenameResult.Success(item)
        }
        if (!source.renameTo(target) || !target.isFile) {
            return@withContext RenameResult.Failed
        }
        RenameResult.Success(
            item.copy(
                file = target,
                name = target.name,
                sizeBytes = target.length(),
                addedAt = target.lastModified(),
            ),
        )
    }

    // ---- folders and moves (issue #50) -----------------------------------

    /**
     * Moves [item] into [targetDir], which must live inside `media/`. A
     * same-folder move is a no-op; name collisions get the usual ` (2)` suffix
     * so nothing is overwritten. The returned item carries the new path, and
     * projects that referenced the old one will show 素材已移动 and can be
     * re-linked through the regular relink sheet.
     */
    suspend fun move(item: MediaItem, targetDir: File): MoveResult = withContext(Dispatchers.IO) {
        val source = item.file
        if (!source.isFile) return@withContext MoveResult.Missing
        val root = AppDirs.mediaRoot.canonicalFile
        val destinationDir = targetDir.canonicalFile
        if (!isInside(root, destinationDir) || isHiddenFolder(root, destinationDir)) {
            return@withContext MoveResult.Invalid("只能移动到媒体目录里的文件夹")
        }
        if (!destinationDir.isDirectory && !destinationDir.mkdirs() && !destinationDir.isDirectory) {
            return@withContext MoveResult.Failed
        }
        val extension = MediaNaming.extensionOf(source.name)
        val stem = MediaNaming.stemOf(source.name)
        val destination = MediaNaming.uniqueName(destinationDir, stem, extension)
        if (destination.absolutePath == source.absolutePath) {
            return@withContext MoveResult.Success(item)
        }
        if (!source.renameTo(destination) || !destination.isFile) {
            return@withContext MoveResult.Failed
        }
        MoveResult.Success(
            item.copy(
                file = destination,
                name = destination.name,
                sizeBytes = destination.length(),
                addedAt = destination.lastModified(),
            ),
        )
    }

    /** Moves a batch, returning one result per item in the same order. */
    suspend fun moveAll(items: List<MediaItem>, targetDir: File): List<MoveResult> =
        items.map { move(it, targetDir) }

    /**
     * Creates a visible folder under [parent] (always inside `media/`). The
     * name follows [MediaNaming] rules; an existing folder is reported as
     * invalid rather than silently reused.
     */
    suspend fun createFolder(parent: File, name: String): FolderResult = withContext(Dispatchers.IO) {
        val root = AppDirs.mediaRoot.canonicalFile
        val base = parent.canonicalFile
        if (!isInside(root, base)) return@withContext FolderResult.Invalid("文件夹必须位于媒体目录内")
        val illegal = MediaNaming.illegalCharacters(name.trim())
        if (name.isBlank()) return@withContext FolderResult.Invalid("名称不能为空")
        if (illegal.isNotEmpty()) {
            return@withContext FolderResult.Invalid("名称不能包含 \\ / : * ? \" < > |")
        }
        val cleaned = MediaNaming.sanitiseStem(name.trim())
            .trim()
            .trimStart('.')
        if (cleaned.isEmpty()) return@withContext FolderResult.Invalid("名称不能为空")
        if (cleaned == "." || cleaned == "..") return@withContext FolderResult.Invalid("名称无效")
        if (!base.isDirectory && !base.mkdirs() && !base.isDirectory) {
            return@withContext FolderResult.Failed
        }
        val dir = File(base, cleaned)
        if (dir.exists()) return@withContext FolderResult.Invalid("同名文件夹已存在")
        if (!dir.mkdirs()) return@withContext FolderResult.Failed
        FolderResult.Success(dir)
    }

    /** Folder of [dir] relative to `media/`, for display (`""` for the root). */
    fun relativeFolder(dir: File): String {
        val root = AppDirs.mediaRoot.absoluteFile.toPath().normalize()
        val target = dir.absoluteFile.toPath().normalize()
        if (!target.startsWith(root)) return ""
        return root.relativize(target).toString().replace(File.separatorChar, '/')
    }

    // ---- recycle bin (issue #33) ----------------------------------------

    /** Moves [item] to `media/.trash/`; the returned id feeds [restoreTrash]. */
    suspend fun trash(item: MediaItem): String? = withContext(Dispatchers.IO) {
        trashStore.moveToTrash(item.file)
    }

    /** Moves a batch into the bin; returns the entry ids that were moved. */
    suspend fun trashAll(items: List<MediaItem>): List<String> = withContext(Dispatchers.IO) {
        items.mapNotNull { trashStore.moveToTrash(it.file) }
    }

    /** Deleted media waiting in the recycle bin, newest first. */
    suspend fun listTrash(): List<MediaTrashEntry> = withContext(Dispatchers.IO) {
        trashStore.list()
    }

    suspend fun trashCounts(): Map<MediaKind, Int> = withContext(Dispatchers.IO) {
        trashStore.counts()
    }

    /** Restores [ids] (one undo action may cover a batch); returns how many. */
    suspend fun restoreTrash(ids: List<String>): Int = withContext(Dispatchers.IO) {
        trashStore.restoreAll(ids).size
    }

    suspend fun purgeTrash(id: String): Boolean = withContext(Dispatchers.IO) {
        trashStore.purge(id)
    }

    suspend fun purgeExpiredTrash(): Int = withContext(Dispatchers.IO) {
        trashStore.purgeExpired()
    }

    /**
     * Imports one sticker image from SAF (SPEC §7, issue #6): png/jpg/webp/gif,
     * at most 8 MB, copied to [targetDir] as `<uuid>.<ext>`. Animated sources
     * are reduced to their first frame and written as PNG. Rejections carry the
     * exact Chinese reason the UI shows.
     */
    suspend fun importSticker(uri: Uri, targetDir: File): StickerImportResult =
        withContext(Dispatchers.IO) {
            val (name, reportedSize) = displayInfo(uri)
            val extension = StickerImportRules.extensionOf(name)
                ?: StickerImportRules.extensionForMime(context.contentResolver.getType(uri))
            StickerImportRules.rejection(extension, reportedSize)?.let {
                return@withContext StickerImportResult(null, it)
            }
            val ext = extension ?: return@withContext StickerImportResult(
                null,
                StickerImportRules.REASON_FORMAT,
            )
            if (!targetDir.isDirectory && !targetDir.mkdirs() && !targetDir.isDirectory) {
                return@withContext StickerImportResult(null, StickerImportRules.REASON_READ)
            }
            val id = UUID.randomUUID().toString()
            val target = File(targetDir, "$id.$ext")
            val copyFailure = copyLimited(uri, target)
            if (copyFailure != null) {
                target.delete()
                return@withContext StickerImportResult(null, copyFailure)
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                target.delete()
                return@withContext StickerImportResult(null, StickerImportRules.REASON_READ)
            }
            val animated = StickerImportRules.canAnimate(ext) && isAnimatedImage(target, ext)
            if (!animated) {
                return@withContext StickerImportResult(target.absolutePath)
            }
            // Animated: rasterise the first frame but keep the original file,
            // so the clip can play its frames in a later version (issue #18).
            val bitmap = decodeFirstFrame(target, targetWidth = 512)
            if (bitmap == null) {
                target.delete()
                return@withContext StickerImportResult(null, StickerImportRules.REASON_READ)
            }
            val png = File(targetDir, "$id.png")
            val written = runCatching {
                png.outputStream().use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            }.getOrDefault(false)
            bitmap.recycle()
            if (!written || !png.isFile) {
                png.delete()
                target.delete()
                StickerImportResult(null, StickerImportRules.REASON_READ)
            } else {
                StickerImportResult(
                    png.absolutePath,
                    animated = true,
                    originalPath = target.absolutePath,
                )
            }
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

    private fun videoMime(file: File): String = when (file.extension.lowercase(Locale.ROOT)) {
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "ts" -> "video/mp2t"
        else -> "video/mp4"
    }

    private fun list(
        dir: File,
        extensions: Set<String>,
        kind: MediaKind,
        recursive: Boolean = false,
    ): List<MediaItem> {
        val files = ArrayList<File>()
        if (recursive) collectFiles(dir, files) else dir.listFiles()?.let(files::addAll)
        return files.asSequence()
            .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in extensions }
            .map { mediaItem(it, kind) }
            .sortedByDescending { it.addedAt }
            .toList()
    }

    /** Recursively lists media files, skipping hidden dirs such as `.trash`. */
    private fun collectFiles(dir: File, out: MutableList<File>) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            when {
                child.isDirectory -> if (!child.name.startsWith(".")) collectFiles(child, out)
                child.isFile -> out += child
            }
        }
    }

    private fun collectFolders(dir: File, out: MutableList<File>) {
        out += dir
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory && !child.name.startsWith(".")) collectFolders(child, out)
        }
    }

    private fun kindOf(file: File): MediaKind? = when (file.extension.lowercase(Locale.ROOT)) {
        in videoExtensions -> MediaKind.VIDEO
        in photoExtensions -> MediaKind.PHOTO
        in audioExtensions -> MediaKind.AUDIO
        else -> null
    }

    private fun mediaItem(file: File, kind: MediaKind): MediaItem = MediaItem(
        file = file,
        name = file.name,
        sizeBytes = file.length(),
        durationMs = if (kind == MediaKind.VIDEO || kind == MediaKind.AUDIO) durationMs(file) else 0L,
        isVideo = kind == MediaKind.VIDEO,
        addedAt = file.lastModified(),
        kind = kind,
    )

    private fun isInside(root: File, candidate: File): Boolean =
        candidate.toPath().startsWith(root.toPath())

    /** True when [candidate] or one of its parents under [root] is hidden. */
    private fun isHiddenFolder(root: File, candidate: File): Boolean =
        root.toPath().relativize(candidate.toPath()).any { it.toString().startsWith(".") }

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

    /** Copies [uri] to [target] while enforcing the 8 MB sticker limit. */
    private fun copyLimited(uri: Uri, target: File): String? {
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return StickerImportRules.REASON_READ
        return try {
            stream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > StickerImportRules.MAX_BYTES) {
                            return StickerImportRules.REASON_SIZE
                        }
                        output.write(buffer, 0, read)
                    }
                    if (total == 0L) StickerImportRules.REASON_READ else null
                }
            }
        } catch (e: SecurityException) {
            StickerImportRules.REASON_READ
        } catch (e: IOException) {
            StickerImportRules.REASON_READ
        } catch (e: RuntimeException) {
            StickerImportRules.REASON_READ
        }
    }

    /** Display name and reported byte size; size is -1 when unknown. */
    private fun displayInfo(uri: Uri): Pair<String?, Long> {
        val info = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    cursor.getString(nameIndex)
                } else {
                    null
                }
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex)
                } else {
                    -1L
                }
                name to size
            }
        }.getOrNull()
        return info ?: (displayName(uri) to -1L)
    }

    /**
     * True when an animated GIF/WebP would otherwise lose its extra frames.
     * API 28+ asks [ImageDecoder] directly; older devices have no frame API,
     * so the container is walked (GIF image descriptors, WebP `ANMF` chunks)
     * after [BitmapFactory] has already confirmed the first frame decodes.
     */
    private fun isAnimatedImage(file: File, extension: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeDrawable(source) { decoder, _, _ ->
                    decoder.setTargetSize(64, 64)
                } is AnimatedImageDrawable
            }.getOrDefault(false)
        }
        // Pre-P fallback: count frames from the container (pure helper).
        return runCatching {
            StickerImportRules.frameCount(file.readBytes(), extension) > 1
        }.getOrDefault(false)
    }

    /** Decodes an image file scaled to at most [targetWidth] px wide. */
    private fun decodeScaledFile(file: File, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        if (decoded.width <= targetWidth) return decoded
        val height = (decoded.height.toLong() * targetWidth / decoded.width)
            .toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, targetWidth, height, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /**
     * First frame of an animated GIF/WebP. Animated WebP has no reliable
     * BitmapFactory frame, so ImageDecoder is used on P+; both paths scale
     * while decoding so a large source cannot exhaust the heap.
     */
    private fun decodeFirstFrame(file: File, targetWidth: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val target = targetWidth.coerceAtMost(width).coerceAtLeast(1)
                    val targetHeight = (height.toLong() * target / width)
                        .toInt().coerceAtLeast(1)
                    decoder.setTargetSize(target, targetHeight)
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return decodeScaledFile(file, targetWidth)
    }
}
