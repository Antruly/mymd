package com.mymd.app.data

import android.content.Context
import java.io.File
import java.nio.file.Files

/** Reclaimable cache areas that cleanup is allowed to touch (issue #74). */
enum class CacheCategory {
    THUMBNAILS,
    WAVEFORMS,
    PROXIES,
    EXPORT_TEMP,
    VAULT_EDIT_TEMP,
}

/** One cache category's footprint. [files] is the number of files on disk. */
data class CacheUsage(val category: CacheCategory, val bytes: Long, val files: Int)

/** Sizes for every category plus their total. */
data class CacheReport(val usage: List<CacheUsage>) {
    val totalBytes: Long get() = usage.sumOf { it.bytes }
    val totalFiles: Int get() = usage.sumOf { it.files }

    fun usageOf(category: CacheCategory): CacheUsage =
        usage.firstOrNull { it.category == category }
            ?: CacheUsage(category, 0L, 0)
}

/**
 * Pure-JVM cache accounting and cleanup (issue #74).
 *
 * Cache lives in five places:
 *  - `projects/<id>/thumbs/`    — filmstrip JPEGs
 *  - `projects/<id>/waveform/`  — waveform JSON
 *  - `projects/<id>/proxy/`     — preview proxies
 *  - `work/`                    — export, text and sticker temp files
 *  - `cacheDir/vault-edit/`     — decrypted scratch for vault edits
 *
 * Everything else is data, not cache. In particular `projects/` (the drafts
 * themselves), `media/` (originals and exports) and `vault/` (encrypted
 * blobs) are never counted or deleted; [CacheSafety] asserts that before every
 * delete. Cleanup is explicit only — nothing here runs automatically.
 */
class CacheStore(
    private val projectsRoot: File,
    private val workRoot: File,
    private val vaultEditRoot: File,
    protectedRoots: Collection<File>,
    /** True while an export owns `work/`; its segments must not be deleted. */
    private val exportRunning: () -> Boolean = { false },
) {

    private val protectedRoots: List<File> = protectedRoots
        .map { CacheSafety.canonical(it) }
        .distinct()

    /** Project cache subdirectory per category, in scan order. */
    private val projectCacheDirs: Map<CacheCategory, String> = mapOf(
        CacheCategory.THUMBNAILS to "thumbs",
        CacheCategory.WAVEFORMS to "waveform",
        CacheCategory.PROXIES to "proxy",
    )

    @Synchronized
    fun scan(): CacheReport {
        val bytes = HashMap<CacheCategory, Long>()
        val files = HashMap<CacheCategory, Int>()

        fun add(category: CacheCategory, usage: Pair<Long, Int>) {
            bytes[category] = (bytes[category] ?: 0L) + usage.first
            files[category] = (files[category] ?: 0) + usage.second
        }

        for (project in projectDirs()) {
            for ((category, name) in projectCacheDirs) {
                val dir = File(project, name)
                if (dir.isDirectory) add(category, treeUsage(dir))
            }
        }
        add(CacheCategory.EXPORT_TEMP, treeUsage(workRoot))
        add(CacheCategory.VAULT_EDIT_TEMP, treeUsage(vaultEditRoot))

        return CacheReport(
            CacheCategory.values().map { category ->
                CacheUsage(category, bytes[category] ?: 0L, files[category] ?: 0)
            },
        )
    }

    /**
     * Removes one category and returns the bytes freed. Project drafts, media
     * and vault blobs are not touched; [CacheSafety] refuses a root path.
     */
    @Synchronized
    fun clear(category: CacheCategory): Long = when (category) {
        CacheCategory.THUMBNAILS,
        CacheCategory.WAVEFORMS,
        CacheCategory.PROXIES,
        -> clearProjectCache(category)

        // An export may be writing `work/` right now; deleting its segment
        // directory would corrupt the run. The UI disables the action too.
        CacheCategory.EXPORT_TEMP ->
            if (exportRunning()) 0L else clearChildren(workRoot)
        CacheCategory.VAULT_EDIT_TEMP -> clearChildren(vaultEditRoot)
    }

    /** All categories at once; returns the total bytes freed. */
    @Synchronized
    fun clearAll(): Long = CacheCategory.values().sumOf { clear(it) }

    private fun clearProjectCache(category: CacheCategory): Long {
        val subdir = projectCacheDirs[category] ?: return 0L
        var removed = 0L
        for (project in projectDirs()) {
            val dir = File(project, subdir)
            if (!dir.isDirectory)
                continue
            // Only `projects/<id>/{thumbs,waveform,proxy}` may be deleted.
            // Anything else (a link pointing out of the project, a renamed
            // dir) is skipped instead of followed.
            if (!CacheSafety.isProjectCacheDir(dir, project, projectsRoot)) continue
            check(!CacheSafety.isProtectedRoot(dir, protectedRoots)) {
                "refusing to delete protected root: $dir"
            }
            val before = treeUsage(dir).first
            if (dir.deleteRecursively()) removed += before
        }
        return removed
    }

    private fun clearChildren(root: File): Long {
        if (!root.isDirectory) return 0L
        check(!CacheSafety.isProtectedRoot(root, protectedRoots)) {
            "refusing to clear protected root: $root"
        }
        val canonicalRoot = CacheSafety.canonical(root)
        var removed = 0L
        for (child in root.listFiles().orEmpty()) {
            // A symlink must not let a work/ cleanup escape its directory.
            if (isSymlink(child)) continue
            val canonicalChild = CacheSafety.canonical(child)
            // Resolving a child whose target is outside the root changes its
            // canonical parent; skip it rather than touch the target.
            if (canonicalChild.parentFile != canonicalRoot) continue
            check(!CacheSafety.isProtectedRoot(canonicalChild, protectedRoots)) {
                "refusing to delete protected root: $child"
            }
            val before = treeUsage(child).first
            if (child.deleteRecursively()) removed += before
        }
        return removed
    }

    /** Direct project directories; legacy `.json` files and `.trash` are skipped. */
    private fun projectDirs(): List<File> =
        projectsRoot.listFiles().orEmpty()
            .filter { it.isDirectory }
            .filter { it.name != TRASH_DIR && it.name != SHARED_ASSETS_DIR }
            .filter { !it.name.startsWith(".") }

    private fun treeUsage(root: File): Pair<Long, Int> {
        var bytes = 0L
        var files = 0
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val file = stack.removeLast()
            when {
                file.isFile -> {
                    bytes += file.length()
                    files += 1
                }
                file.isDirectory -> file.listFiles()?.forEach(stack::add)
            }
        }
        return bytes to files
    }

    private fun isSymlink(file: File): Boolean =
        runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

    companion object {
        private const val TRASH_DIR = ".trash"

        /** Shared sticker assets sit beside project dirs and are not a project. */
        private const val SHARED_ASSETS_DIR = "assets"

        /** Builds the store for the installed app, matching the on-disk layout. */
        fun forApp(
            context: Context,
            exportRunning: () -> Boolean = { false },
        ): CacheStore {
            val projects = File(context.filesDir, "projects")
            return CacheStore(
                projectsRoot = projects,
                workRoot = AppDirs.work,
                vaultEditRoot = File(context.cacheDir, "vault-edit"),
                protectedRoots = listOf(projects, AppDirs.mediaRoot, AppDirs.vault),
                exportRunning = exportRunning,
            )
        }
    }
}

/**
 * Path guards shared by [CacheStore] and its tests. Nothing here can widen the
 * cleanup surface: only direct cache children of a project, or direct children
 * of `work/` and `vault-edit/`, pass.
 */
internal object CacheSafety {

    private val PROJECT_CACHE_DIRS = setOf("thumbs", "waveform", "proxy")

    fun canonical(file: File): File =
        runCatching { file.canonicalFile }.getOrDefault(file.absoluteFile)

    /**
     * True for the roots cleanup must never delete: `projects/`, `media/`,
     * `vault/` (as passed by the caller).
     */
    fun isProtectedRoot(target: File, protectedRoots: Collection<File>): Boolean {
        val path = canonical(target).toPath().normalize()
        return protectedRoots.any { path == canonical(it).toPath().normalize() }
    }

    /** True only for `<projects>/<id>/{thumbs,waveform,proxy}`. */
    fun isProjectCacheDir(dir: File, projectDir: File, projectsRoot: File): Boolean {
        if (dir.name !in PROJECT_CACHE_DIRS) return false
        val parent = canonical(dir).parentFile ?: return false
        if (parent != canonical(projectDir)) return false
        val root = canonical(projectsRoot)
        if (canonical(projectDir).parentFile != root) return false
        val name = projectDir.name
        return name != ".trash" && name != "assets" && !name.startsWith(".")
    }
}

/**
 * Pure thresholds for the low-resource hint. The UI only shows a one-line
 * notice; cleanup stays a manual action (issue #74).
 */
object StoragePressure {

    /** Below 512 MB free the storage panel offers the reclaim hint. */
    const val LOW_SPACE_BYTES = 512L * 1024 * 1024

    /** Also treat memory as low when under 10 % of the device's RAM. */
    const val LOW_MEMORY_FRACTION = 0.10

    fun isLowSpace(freeBytes: Long, threshold: Long = LOW_SPACE_BYTES): Boolean =
        freeBytes >= 0L && freeBytes < threshold

    fun isLowMemory(
        availableBytes: Long,
        totalBytes: Long,
        lowMemoryFlag: Boolean,
    ): Boolean {
        if (lowMemoryFlag) return true
        if (totalBytes <= 0L) return false
        return availableBytes >= 0L && availableBytes < totalBytes * LOW_MEMORY_FRACTION
    }

    /** One-line hint, or null when neither resource is tight. */
    fun hint(lowSpace: Boolean, lowMemory: Boolean, reclaimable: String): String? = when {
        !lowSpace && !lowMemory -> null
        reclaimable.isBlank() -> null
        lowSpace && lowMemory -> "空间与内存不足 · 可清理缓存 $reclaimable"
        lowSpace -> "空间不足 · 可清理缓存 $reclaimable"
        else -> "内存不足 · 可清理缓存 $reclaimable"
    }
}

/** Device readings for [StoragePressure]; kept out of the pure object above. */
object StorageProbe {

    /** Bytes free on the volume holding [target]; MAX_VALUE when unknown. */
    fun freeBytes(target: File): Long = runCatching {
        if (!target.isDirectory) target.mkdirs()
        android.os.StatFs(target.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    /** True when the system reports low memory or RAM is nearly exhausted. */
    fun lowMemory(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return false
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        StoragePressure.isLowMemory(info.availMem, info.totalMem, info.lowMemory)
    }.getOrDefault(false)
}
