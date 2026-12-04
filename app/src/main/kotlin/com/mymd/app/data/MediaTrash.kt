package com.mymd.app.data

import com.mymd.app.model.MediaKind
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID

/** One deleted media file waiting in `media/.trash/` (issue #33). */
data class MediaTrashEntry(
    /** Directory name inside `media/.trash/`; never a path. */
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val deletedAt: Long,
    val expiresAt: Long,
    val kind: MediaKind,
)

/**
 * Plaintext recycle bin for the media library. Deleting moves the file out of
 * `media/videos|photos|audio` into `media/.trash/<uuid>/<original name>` and
 * records when it was deleted plus the folder it came from. Restoring moves it
 * back; entries older than [RETENTION_MS] are purged whenever the store is
 * opened. Every path is canonicalised and re-checked against [mediaRoot], so a
 * tampered metadata file can never restore (or delete) outside `media/`.
 *
 * Pure JVM on purpose: the JVM tests cover move, restore, batch restore and
 * age-based purge without an emulator.
 */
class MediaTrash(
    private val mediaRoot: File,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** `media/.trash`; hidden from the three type lists by living at the root. */
    val trashDir: File get() = File(mediaRoot, TRASH_DIR_NAME)

    init {
        // Matches ProjectStore: a stale bin must not survive an app restart.
        runCatching { purgeExpired() }
    }

    /**
     * Moves [file] into the bin, returning the entry id, or null when the file
     * is missing or outside [mediaRoot].
     */
    fun moveToTrash(file: File): String? {
        if (!file.isFile) return null
        val root = canonical(mediaRoot) ?: return null
        val source = canonical(file) ?: return null
        val sourcePath = source.toPath()
        if (!sourcePath.startsWith(root.toPath())) return null
        // Never re-bin something that is already in the bin.
        if (sourcePath.startsWith(File(root, TRASH_DIR_NAME).toPath())) return null
        val parent = source.parentFile ?: root
        val origin = relativeOrigin(root, parent) ?: return null

        val id = UUID.randomUUID().toString()
        val entryDir = File(trashDir, id)
        if (!entryDir.isDirectory && !entryDir.mkdirs() && !entryDir.isDirectory) return null
        val target = File(entryDir, source.name)
        if (!move(source, target)) {
            entryDir.deleteRecursively()
            return null
        }
        writeMeta(entryDir, now(), origin)
        return id
    }

    /** Every non-expired entry, most recently deleted first. */
    fun list(): List<MediaTrashEntry> {
        purgeExpired()
        if (!trashDir.isDirectory) return emptyList()
        return trashDir.listFiles().orEmpty()
            .filter { it.isDirectory && isSafeId(it.name) }
            .mapNotNull { entryDir ->
                val payload = payload(entryDir) ?: return@mapNotNull null
                val deletedAt = readDeletedAt(entryDir)
                MediaTrashEntry(
                    id = entryDir.name,
                    fileName = payload.name,
                    sizeBytes = payload.length(),
                    deletedAt = deletedAt,
                    expiresAt = deletedAt + RETENTION_MS,
                    kind = kindOf(payload.name),
                )
            }
            .sortedByDescending { it.deletedAt }
    }

    /** Per-kind totals for the settings row (issue #33). */
    fun counts(): Map<MediaKind, Int> = list().groupingBy { it.kind }.eachCount()

    /** Restores one entry to its original folder; null when it cannot. */
    fun restore(id: String): File? = restoreAll(listOf(id)).firstOrNull()

    /** Restores a batch in one pass; entries that fail are skipped. */
    fun restoreAll(ids: List<String>): List<File> {
        val root = canonical(mediaRoot) ?: return emptyList()
        val restored = ArrayList<File>(ids.size)
        for (id in ids) {
            if (!isSafeId(id)) continue
            val entryDir = File(trashDir, id)
            if (!entryDir.isDirectory) continue
            val payload = payload(entryDir) ?: continue
            val origin = originDir(root, readOrigin(entryDir)) ?: continue
            if (!origin.isDirectory && !origin.mkdirs() && !origin.isDirectory) continue
            val target = uniqueTarget(origin, payload.name)
            if (!move(payload, target)) continue
            entryDir.deleteRecursively()
            restored += target
        }
        return restored
    }

    /** Permanently removes one entry (and its payload). */
    fun purge(id: String): Boolean {
        if (!isSafeId(id)) return false
        val entryDir = File(trashDir, id)
        if (!entryDir.isDirectory) return false
        return entryDir.deleteRecursively()
    }

    /** Removes entries deleted before `now - retentionMs`; returns how many. */
    fun purgeExpired(retentionMs: Long = RETENTION_MS): Int {
        if (!trashDir.isDirectory) return 0
        val cutoff = now() - retentionMs
        return trashDir.listFiles().orEmpty()
            .filter { it.isDirectory && isSafeId(it.name) && readDeletedAt(it) < cutoff }
            .count { it.deleteRecursively() }
    }

    // ---- internals -------------------------------------------------------

    /** The single payload file in an entry, ignoring the metadata file. */
    private fun payload(entryDir: File): File? = entryDir.listFiles().orEmpty()
        .firstOrNull { it.isFile && it.name != META_FILE && it.name != LEGACY_DELETED_FILE }

    private fun writeMeta(entryDir: File, deletedAt: Long, origin: String) {
        File(entryDir, META_FILE).writeText("$deletedAt\n$origin", Charsets.UTF_8)
    }

    private fun readDeletedAt(entryDir: File): Long {
        val meta = File(entryDir, META_FILE)
        if (meta.isFile) {
            val value = meta.readText(Charsets.UTF_8).lineSequence().firstOrNull()
                ?.trim()?.toLongOrNull()
            if (value != null) return value
        }
        return entryDir.lastModified()
    }

    /** Origin folder relative to [mediaRoot] (`""` = the root itself). */
    private fun readOrigin(entryDir: File): String {
        val meta = File(entryDir, META_FILE)
        if (!meta.isFile) return ""
        return meta.readText(Charsets.UTF_8).lineSequence().drop(1).firstOrNull().orEmpty()
    }

    /**
     * Resolves a stored relative origin, rejecting anything that escapes the
     * media root (`..`, absolute paths, sibling prefixes).
     */
    private fun originDir(root: File, relative: String): File? {
        if (relative.isEmpty()) return root
        val candidate = canonical(File(root, relative)) ?: return null
        val candidatePath = candidate.toPath()
        if (!candidatePath.startsWith(root.toPath())) return null
        return candidate
    }

    private fun relativeOrigin(root: File, parent: File): String? {
        val parentPath = parent.toPath()
        if (!parentPath.startsWith(root.toPath())) return null
        return root.toPath().relativize(parentPath).toString()
            .replace(File.separatorChar, '/')
    }

    private fun kindOf(name: String): MediaKind {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            ext in VIDEO_EXTENSIONS -> MediaKind.VIDEO
            ext in PHOTO_EXTENSIONS -> MediaKind.PHOTO
            else -> MediaKind.AUDIO
        }
    }

    private fun canonical(file: File): File? =
        runCatching { file.canonicalFile }.getOrNull()

    private fun move(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        return runCatching {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        }.recoverCatching {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        }.getOrDefault(false)
    }

    /** First free name, deduping as `base (1).ext`, ... Never overwrites. */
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

    companion object {
        /** Deleted media survives seven days (issue #33). */
        const val RETENTION_MS: Long = 7L * 24 * 60 * 60 * 1000
        const val TRASH_DIR_NAME = ".trash"
        const val META_FILE = "trash.meta"
        private const val LEGACY_DELETED_FILE = "deletedAt"

        private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")

        fun isSafeId(id: String): Boolean =
            id.length <= 80 && SAFE_ID.matches(id) && id != "." && id != ".."

        private val VIDEO_EXTENSIONS =
            setOf("mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "ts")
        private val PHOTO_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
    }
}
