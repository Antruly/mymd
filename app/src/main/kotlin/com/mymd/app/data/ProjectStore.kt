package com.mymd.app.data

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.VaultClipSupport
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Result of [ProjectStore.loadWithRecovery]: [recovered] marks a tmp restore. */
data class ProjectLoad(val project: Project, val recovered: Boolean)

/** What `清理保险箱素材` removed (issue #24). */
data class VaultCleanupResult(
    val project: Project,
    val removedClips: Int,
    val removedFiles: Int,
)

/** One recyclable project. [id] is the directory name inside `.trash/`. */
data class TrashEntry(
    val project: Project,
    val id: String,
    val deletedAt: Long,
    val expiresAt: Long,
)

/**
 * Persists editor projects as `projects/<id>/project.json` plus per-project
 * `media/` and `assets/` directories. Writes are atomic (temp file + rename),
 * corrupt files load as null and are never treated as a crash.
 *
 * Deleted projects are moved to `projects/.trash/<id>/` and purged after
 * [TRASH_RETENTION_MS]. Older installs stored `<id>.json` directly under
 * `projects/`; those are migrated lazily to the directory layout.
 */
class ProjectStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val projectsDir: File get() = dir
    private val trashDir: File get() = File(dir, TRASH_DIR_NAME)
    private val stickerDir: File get() = File(dir, "assets")

    init {
        // Auto-purge on open without touching the clock when nothing is trashed.
        if (trashDir.isDirectory) runCatching { purgeExpired() }
    }

    /** Root of the project store; bundle import/export uses it for temp dirs. */
    fun rootDir(): File = projectsDir

    /** All readable projects, newest edit first. Corrupt files are skipped. */
    fun list(): List<Project> {
        purgeExpired()
        projectsDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "json" }
            .forEach { migrateLegacy(it.nameWithoutExtension) }
        return projectsDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name != TRASH_DIR_NAME && !it.name.startsWith(".") }
            .mapNotNull { load(it.name) }
            .sortedByDescending { it.updatedAt }
    }

    /** Loads one project; null when the file is missing or the JSON is corrupt. */
    fun load(id: String): Project? = loadChecked(id)?.project

    /** Projects that have never had a successful export (issue #32). */
    fun drafts(): List<Project> = list().filter { it.exportedAt == null }

    /**
     * Stamps a successful export (issue #32), which moves the project out of
     * the workbench's 草稿 section. Idempotent: an already-exported project is
     * returned untouched. Null when [id] cannot be loaded.
     */
    fun markExported(id: String): Project? {
        val project = load(id) ?: return null
        if (project.exportedAt != null) return project
        return save(project.copy(exportedAt = now()))
    }

    /**
     * Loads one project and reports whether a stale `project.json.tmp` had to
     * be promoted because the real file was missing (crash recovery, §14).
     */
    fun loadWithRecovery(id: String): ProjectLoad? = loadChecked(id)

    /** Atomic save: writes a temp file in the same directory, then renames. */
    fun save(project: Project): Project {
        val saved = project.copy(updatedAt = now())
        val projectDir = ensureDir(File(projectsDir, saved.id))
        val target = File(projectDir, PROJECT_FILE)
        val temp = File(projectDir, TEMP_FILE)
        atomicWrite(target, temp, TimelineJson.encode(saved))
        return saved
    }

    /** Moves [id] to the recycle bin; false when it cannot be read or moved. */
    fun delete(id: String): Boolean {
        load(id) ?: return false
        val source = File(projectsDir, id)
        if (!source.isDirectory) return false
        val target = File(ensureDir(trashDir), id)
        if (target.exists()) target.deleteRecursively()
        if (!source.renameTo(target)) {
            copyTree(source, target)
            source.deleteRecursively()
        }
        if (!File(target, PROJECT_FILE).isFile) {
            // The move lost the payload; put it back rather than report success.
            source.deleteRecursively()
            target.renameTo(source)
            return false
        }
        File(target, DELETED_AT_FILE).writeText(now().toString(), Charsets.UTF_8)
        return true
    }

    /** Deleted projects, most recently deleted first. */
    fun listTrash(): List<TrashEntry> {
        purgeExpired()
        if (!trashDir.isDirectory) return emptyList()
        return trashDir.listFiles().orEmpty()
            .filter { it.isDirectory && isSafeId(it.name) }
            .mapNotNull { entryDir ->
                val project = decode(File(entryDir, PROJECT_FILE)) ?: return@mapNotNull null
                val deletedAt = readDeletedAt(entryDir)
                TrashEntry(
                    project = project,
                    id = entryDir.name,
                    deletedAt = deletedAt,
                    expiresAt = deletedAt + TRASH_RETENTION_MS,
                )
            }
            .sortedByDescending { it.deletedAt }
    }

    /** Removes trash entries older than [retentionMs] and returns how many. */
    fun purgeExpired(retentionMs: Long = TRASH_RETENTION_MS): Int {
        if (!trashDir.isDirectory) return 0
        val cutoff = now() - retentionMs
        return trashDir.listFiles().orEmpty()
            .filter { it.isDirectory && readDeletedAt(it) < cutoff }
            .count { it.deleteRecursively() }
    }

    /** Restores a trashed project, giving it a fresh id if one is still taken. */
    fun restore(id: String): Project? {
        if (!isSafeId(id)) return null
        val source = File(trashDir, id)
        if (!source.isDirectory) return null
        val project = decode(File(source, PROJECT_FILE)) ?: return null
        var targetId = if (isSafeId(project.id)) project.id else UUID.randomUUID().toString()
        if (File(projectsDir, targetId).exists() || File(projectsDir, "$targetId.json").exists()) {
            targetId = UUID.randomUUID().toString()
        }
        val restored = if (targetId == project.id) project else project.copy(id = targetId)
        File(source, PROJECT_FILE).writeText(TimelineJson.encode(restored), Charsets.UTF_8)
        File(source, DELETED_AT_FILE).delete()
        val target = File(projectsDir, targetId)
        if (!source.renameTo(target)) {
            copyTree(source, target)
            source.deleteRecursively()
        }
        return load(targetId)
    }

    /** Permanently removes one trash entry and every file it held — `assets/`
     * (imported stickers and animated originals), `media/`, `proxy/`,
     * `waveform/` — so deleting a project leaves no imported sticker behind
     * once it leaves the recycle bin (issue #18). */
    fun purge(id: String): Boolean {
        if (!isSafeId(id)) return false
        val entry = File(trashDir, id)
        if (!entry.isDirectory) return false
        return entry.deleteRecursively()
    }

    /** Renames [id] to a sanitised version of [name] (max 40 code points). */
    fun rename(id: String, name: String): Project? {
        val project = load(id) ?: return null
        val cleaned = sanitiseName(name)
        if (cleaned == project.name) return project
        return save(project.copy(name = cleaned))
    }

    /** Copies [id] under a new id with a `复制` suffix, media included. */
    fun duplicate(id: String): Project? {
        val source = load(id) ?: return null
        val stamp = now()
        val newId = UUID.randomUUID().toString()
        val existing = list().map { it.name }.toSet()
        val sourceRoot = File(projectsDir, id).absolutePath
        val targetRoot = File(projectsDir, newId).absolutePath
        fun remap(path: String): String {
            if (path.isBlank()) return path
            val absolute = runCatching { File(path).canonicalPath }
                .getOrDefault(File(path).absolutePath)
            val prefix = sourceRoot + File.separator
            return if (absolute.startsWith(prefix)) {
                File(targetRoot, absolute.removePrefix(prefix)).absolutePath
            } else {
                path
            }
        }
        val copy = source.copy(
            id = newId,
            name = uniqueCopyName(source.name, existing),
            createdAt = stamp,
            updatedAt = stamp,
            tracks = source.tracks.map { track ->
                track.copy(
                    clips = track.clips.map { clip ->
                        clip.copy(
                            sourcePath = remap(clip.sourcePath),
                            stickerPath = clip.stickerPath?.let(::remap),
                        )
                    },
                )
            },
        )
        copyTree(File(projectsDir, id), File(projectsDir, newId), skipJson = true)
        return save(copy)
    }

    /** A brand-new empty project with video, text and sticker tracks. */
    fun create(
        name: String,
        width: Int = 1080,
        height: Int = 1920,
        fps: Int = 30,
        seedClips: List<Clip> = emptyList(),
    ): Project {
        val stamp = now()
        val empty = listOf(TrackKind.VIDEO, TrackKind.TEXT, TrackKind.STICKER).map { kind ->
            Track(
                id = "track-${kind.name.lowercase()}",
                kind = kind,
                clips = if (kind == TrackKind.VIDEO) seedClips else emptyList(),
            )
        }
        return save(
            Project(
                id = UUID.randomUUID().toString(),
                name = name,
                createdAt = stamp,
                updatedAt = stamp,
                width = width,
                height = height,
                originalWidth = width,
                originalHeight = height,
                fps = fps,
                tracks = empty,
            ),
        )
    }

    /** Where sticker PNGs live; kept out of `work/` so cache cleanup can't delete them. */
    fun assetsDir(): File {
        if (!stickerDir.isDirectory) stickerDir.mkdirs()
        return stickerDir
    }

    /** Per-project asset directory: `projects/<id>/assets/` (SPEC §17, issue #6). */
    fun assetsDir(projectId: String): File {
        val dir = File(projectDir(projectId), "assets")
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /** Root of one project's auxiliary files (`waveform/`, `assets/`, `media/`). */
    fun projectDir(projectId: String): File {
        val dir = File(projectsDir, projectId)
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /** Per-project media directory; vault plaintext copies land here. */
    fun mediaDir(projectId: String): File {
        val dir = File(projectDir(projectId), "media")
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /**
     * Removes every clip whose [Clip.vaultOrigin] is set and deletes the
     * plaintext files those clips reference. Only files inside this project's
     * `media/` are touched, so a tampered `sourcePath` cannot delete anything
     * else. The project is saved before files are removed.
     */
    fun cleanupVaultMedia(project: Project): VaultCleanupResult {
        val clips = VaultClipSupport.clips(project)
        val files = VaultClipSupport.files(project)
        val cleaned = VaultClipSupport.withoutVaultClips(project)
        val saved = save(cleaned)
        val root = runCatching { mediaDir(project.id).canonicalFile }.getOrNull()
        val deleted = if (root == null) {
            0
        } else {
            files.count { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@count false
                canonical.parentFile == root && canonical.isFile && canonical.delete()
            }
        }
        return VaultCleanupResult(saved, clips.size, deleted)
    }

    /** Writes one sticker PNG, returning its absolute path or null on failure. */
    fun saveStickerAsset(name: String, bytes: (File) -> Boolean): String? {
        val file = File(assetsDir(), name)
        return if (bytes(file)) file.absolutePath else null
    }

    /** One project's `project.json`. */
    fun projectFile(id: String): File = File(File(projectsDir, id), PROJECT_FILE)

    /** Loads, lazily migrating an old flat `<id>.json` and recovering a tmp. */
    private fun loadChecked(id: String): ProjectLoad? {
        if (!isSafeId(id)) return null
        migrateLegacy(id)
        val file = projectFile(id)
        if (file.isFile) {
            val project = decode(file) ?: return null
            return ProjectLoad(project, false)
        }
        val temp = File(File(projectsDir, id), TEMP_FILE)
        if (temp.isFile) {
            // Only promote a tmp that actually parses, so a corrupt half-write
            // is not silently turned into the project.
            val recovered = decode(temp) ?: return null
            if (!moveFile(temp, file)) return null
            return ProjectLoad(recovered, true)
        }
        return null
    }

    private fun migrateLegacy(id: String) {
        if (!isSafeId(id)) return
        val legacy = File(projectsDir, "$id.json")
        if (!legacy.isFile) return
        // Leave unreadable files alone; a corrupt flat file must not turn into
        // a project directory that shadow-loads as null.
        if (decode(legacy) == null) return
        val projectDir = ensureDir(File(projectsDir, id))
        val target = File(projectDir, PROJECT_FILE)
        if (!target.exists()) moveFile(legacy, target) else legacy.delete()
    }

    private fun decode(file: File): Project? =
        runCatching { TimelineJson.decode(file.readText(Charsets.UTF_8)) }.getOrNull()

    private fun atomicWrite(target: File, temp: File, text: String) {
        temp.writeText(text, Charsets.UTF_8)
        if (temp.renameTo(target)) return
        val moved = runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        }.recoverCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        }.getOrDefault(false)
        if (!moved) {
            temp.delete()
            throw IOException("could not save ${target.absolutePath}")
        }
    }

    private fun moveFile(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        return runCatching {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        }.getOrDefault(false)
    }

    private fun ensureDir(dir: File): File {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("could not create ${dir.absolutePath}")
        }
        return dir
    }

    private fun readDeletedAt(dir: File): Long {
        val file = File(dir, DELETED_AT_FILE)
        if (file.isFile) {
            val value = runCatching { file.readText(Charsets.UTF_8).trim().toLong() }.getOrNull()
            if (value != null) return value
        }
        return dir.lastModified()
    }

    private fun copyTree(source: File, target: File, skipJson: Boolean = false) {
        if (!source.isDirectory) return
        ensureDir(target)
        source.listFiles().orEmpty().forEach { child ->
            if (skipJson && child.isFile && child.name == PROJECT_FILE) return@forEach
            val dest = File(target, child.name)
            if (child.isDirectory) {
                copyTree(child, dest, skipJson)
            } else if (!child.copyTo(dest, overwrite = true).isFile) {
                throw IOException("could not copy ${child.absolutePath}")
            }
        }
    }

    companion object {
        /** Recycle-bin lifetime (spec §14: deleted projects survive 30 days). */
        const val TRASH_RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000
        const val TRASH_DIR_NAME = ".trash"
        const val PROJECT_FILE = "project.json"
        const val TEMP_FILE = "project.json.tmp"
        const val DELETED_AT_FILE = "deletedAt"
        const val MAX_NAME_CODE_POINTS = 40
        const val FALLBACK_NAME = "未命名工程"

        private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")

        /** Ids are directory names, so never let `..` or separators through. */
        fun isSafeId(id: String): Boolean =
            id.length <= 80 && SAFE_ID.matches(id) && id != "." && id != ".."

        /**
         * Strips path separators and emoji, collapses whitespace and limits the
         * result to [MAX_NAME_CODE_POINTS] code points so a name can never be
         * used as a path or blow up the header. Blank input becomes “未命名工程”.
         */
        fun sanitiseName(raw: String): String {
            val cleaned = buildString {
                raw.codePoints().forEach { cp ->
                    when {
                        Character.isISOControl(cp) -> Unit
                        cp == '/'.code || cp == '\\'.code -> append(' ')
                        isEmoji(cp) -> Unit
                        else -> appendCodePoint(cp)
                    }
                }
            }
            val collapsed = cleaned.replace(Regex("\\s+"), " ").trim()
            val limited = limitCodePoints(collapsed, MAX_NAME_CODE_POINTS).trim()
            return limited.ifBlank { FALLBACK_NAME }
        }

        private fun limitCodePoints(text: String, max: Int): String {
            val points = text.codePoints().toArray()
            if (points.size <= max) return text
            return String(points, 0, max)
        }

        /**
         * Coarse emoji ranges. Covers pictographs, dingbats, symbols, regional
         * indicators and the joiner/selector code points that glue them.
         */
        private fun isEmoji(cp: Int): Boolean = when (cp) {
            0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139,
            0x3030, 0x303D, 0x3297, 0x3299,
            0x200D, 0xFE0E, 0xFE0F, 0x20E3,
            -> true
            in 0x2190..0x21FF,
            in 0x2300..0x23FF,
            0x24C2,
            in 0x25AA..0x25FE,
            in 0x2600..0x27BF,
            in 0x2934..0x2935,
            in 0x2B05..0x2B07,
            in 0x2B1B..0x2B1C,
            in 0x2B50..0x2B55,
            in 0x1F000..0x1FAFF,
            -> true
            else -> false
        }

        private fun uniqueCopyName(name: String, existing: Set<String>): String {
            val base = name.removeSuffix(" 复制").trim().ifBlank { "工程" }
            var candidate = "$base 复制"
            var index = 2
            while (candidate in existing) {
                candidate = "$base 复制 ($index)"
                index++
            }
            return candidate
        }
    }
}
