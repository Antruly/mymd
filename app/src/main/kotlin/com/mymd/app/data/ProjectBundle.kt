package com.mymd.app.data

import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A rejected `.mymdproj` with a message meant for the snackbar. */
class ProjectBundleException(override val message: String) : IOException(message)

/** Result of [ProjectBundle.importZip]; [project] is the saved, remapped one. */
data class BundleImport(val project: Project, val projectId: String)

/**
 * `.mymdproj` migration bundles (EDITOR-SPEC §14): a zip with a root
 * `manifest.json`, `project.json`, `media/` and `assets/`.
 *
 * Pure JVM so the format can be tested without an emulator. The manifest's
 * `version` is the project schema version; `format` is the bundle layout.
 */
object ProjectBundle {

    const val BUNDLE_FORMAT = 1
    const val MANIFEST_FILE = "manifest.json"
    const val PROJECT_FILE = "project.json"
    const val MEDIA_DIR = "media/"
    const val ASSETS_DIR = "assets/"

    const val MESSAGE_MISSING_MANIFEST = "工程包无效：缺少清单"
    const val MESSAGE_BAD_MANIFEST = "工程包无效：清单损坏"
    const val MESSAGE_NOT_MYMD = "工程包无效：不是 MyMD 工程"
    const val MESSAGE_NEWER = "该工程由更新版本创建，请先升级 MyMD"
    const val MESSAGE_BAD_PROJECT = "工程文件损坏，无法导入"

    /** Upper bound for one bundle; also stops zip bombs during extraction. */
    private const val MAX_BUNDLE_BYTES = 2L * 1024 * 1024 * 1024

    /**
     * Writes [project] to [output] with a fresh id (so importing the same
     * project back cannot overwrite it) and a new-id copy inside the zip.
     * Media referenced by clips is copied even when it lives outside the
     * project's own `media/` directory.
     */
    fun export(project: Project, store: ProjectStore, output: File) {
        val projectDir = File(store.rootDir(), project.id)
        val exported = project.copy(id = UUID.randomUUID().toString())
        val media = mediaEntries(project, projectDir)
        val assets = assetEntries(project, projectDir)
        output.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        ZipOutputStream(BufferedOutputStream(FileOutputStream(output))).use { zip ->
            val manifest = JSONObject()
                .put("app", "MyMD")
                .put("format", BUNDLE_FORMAT)
                .put("version", TimelineJson.VERSION)
                .toString()
                .toByteArray(Charsets.UTF_8)
            zip.putNextEntry(ZipEntry(MANIFEST_FILE))
            zip.write(manifest)
            zip.closeEntry()

            val projectBytes = TimelineJson.encode(exported).toByteArray(Charsets.UTF_8)
            zip.putNextEntry(ZipEntry(PROJECT_FILE))
            zip.write(projectBytes)
            zip.closeEntry()

            if (media.isEmpty()) {
                zip.putNextEntry(ZipEntry(MEDIA_DIR))
                zip.closeEntry()
            } else {
                media.forEach { (name, file) -> addFile(zip, name, file) }
            }
            if (assets.isEmpty()) {
                // Keep the folder shape even when no sticker/image is used.
                zip.putNextEntry(ZipEntry(ASSETS_DIR))
                zip.closeEntry()
            } else {
                assets.forEach { (name, file) -> addFile(zip, name, file) }
            }
        }
    }

    /**
     * Validates and imports [zipFile] into [store]. A colliding id gets a fresh
     * UUID and a colliding name becomes `名称 (2)`. Throws
     * [ProjectBundleException] with a Chinese reason on rejection.
     */
    fun importZip(zipFile: File, store: ProjectStore): BundleImport {
        val root = File(store.rootDir(), ".import-${UUID.randomUUID()}")
        if (!root.mkdirs() && !root.isDirectory) {
            throw ProjectBundleException("无法写入工程目录")
        }
        try {
            extract(zipFile, root)

            val manifestFile = File(root, MANIFEST_FILE)
            if (!manifestFile.isFile) throw ProjectBundleException(MESSAGE_MISSING_MANIFEST)
            val manifest = runCatching {
                JSONObject(manifestFile.readText(Charsets.UTF_8))
            }.getOrNull() ?: throw ProjectBundleException(MESSAGE_BAD_MANIFEST)
            if (manifest.optString("app") != "MyMD") {
                throw ProjectBundleException(MESSAGE_NOT_MYMD)
            }
            val format = manifest.optInt("format", -1)
            if (format <= 0) throw ProjectBundleException(MESSAGE_BAD_MANIFEST)
            if (format > BUNDLE_FORMAT) throw ProjectBundleException(MESSAGE_NEWER)
            val version = manifest.optInt("version", -1)
            if (version <= 0) throw ProjectBundleException(MESSAGE_BAD_MANIFEST)
            if (version > TimelineJson.VERSION) throw ProjectBundleException(MESSAGE_NEWER)

            val projectFile = File(root, PROJECT_FILE)
            if (!projectFile.isFile) throw ProjectBundleException(MESSAGE_BAD_PROJECT)
            val text = projectFile.readText(Charsets.UTF_8)
            val jsonVersion = runCatching { JSONObject(text).optInt("version", 0) }.getOrDefault(0)
            if (jsonVersion > TimelineJson.VERSION) throw ProjectBundleException(MESSAGE_NEWER)
            val source = TimelineJson.decode(text) ?: throw ProjectBundleException(MESSAGE_BAD_PROJECT)

            val id = pickId(source.id, store)
            val imported = source.copy(
                id = id,
                name = uniqueName(source.name, store.list().map { it.name }.toSet()),
            )
            val remapped = relink(imported, id, root)
            projectFile.writeText(TimelineJson.encode(remapped), Charsets.UTF_8)
            manifestFile.delete()

            val target = File(store.rootDir(), id)
            if (!root.renameTo(target)) {
                root.copyRecursively(target, overwrite = true)
                root.deleteRecursively()
            }
            return BundleImport(remapped, id)
        } catch (t: Throwable) {
            root.deleteRecursively()
            throw t
        }
    }

    /** Reads just the manifest so the picker can preview a bundle's version. */
    fun readManifest(zipFile: File): JSONObject? = runCatching {
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == MANIFEST_FILE) {
                    return@use JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                }
                entry = zip.nextEntry
            }
            null
        }
    }.getOrNull()

    private fun extract(zipFile: File, root: File) {
        val rootPath = root.canonicalFile.toPath()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/')
                val relative = name.trimStart('/')
                if (relative.isNotEmpty() && !relative.contains("..")) {
                    val target = File(root, relative).canonicalFile
                    if (target.toPath().startsWith(rootPath)) {
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            BufferedOutputStream(FileOutputStream(target)).use { out ->
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read < 0) break
                                    total += read
                                    if (total > MAX_BUNDLE_BYTES) {
                                        throw ProjectBundleException("工程包过大，无法导入")
                                    }
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun pickId(preferred: String, store: ProjectStore): String {
        val root = store.rootDir()
        if (ProjectStore.isSafeId(preferred)) {
            val free = !File(root, preferred).exists() && !File(root, "$preferred.json").exists()
            if (free) return preferred
        }
        var id = UUID.randomUUID().toString()
        while (File(root, id).exists()) id = UUID.randomUUID().toString()
        return id
    }

    private fun uniqueName(name: String, existing: Set<String>): String {
        if (name !in existing) return name
        var index = 2
        while ("$name ($index)" in existing) index++
        return "$name ($index)"
    }

    /**
     * Round-trip import keeps the absolute paths when they still resolve, so
     * `tracks` stay equal (the migration contract). On another device, or after
     * the source is gone, clips point at the bundled `media/` and `assets/`.
     * Unmatched paths are left untouched.
     */
    private fun relink(project: Project, id: String, root: File): Project {
        val mediaIndex = indexByName(File(root, MEDIA_DIR.trimEnd('/')))
        val assetIndex = indexByName(File(root, ASSETS_DIR.trimEnd('/')))
        val projectRoot = File(root.parentFile ?: root, id)
        fun remap(path: String, index: Map<String, File>, folder: String): String {
            if (path.isBlank() || File(path).isFile) return path
            val file = index[File(path).name] ?: return path
            val rel = file.relativeTo(File(root, folder)).path.replace(File.separatorChar, '/')
            return File(File(projectRoot, folder), rel).absolutePath
        }
        return project.copy(
            tracks = project.tracks.map { track ->
                track.copy(
                    clips = track.clips.map { clip ->
                        val source = remap(clip.sourcePath, mediaIndex, MEDIA_DIR.trimEnd('/'))
                        val sticker = clip.stickerPath?.let {
                            remap(it, assetIndex, ASSETS_DIR.trimEnd('/'))
                        }
                        if (source == clip.sourcePath && sticker == clip.stickerPath) {
                            clip
                        } else {
                            clip.copy(sourcePath = source, stickerPath = sticker)
                        }
                    },
                )
            },
        )
    }

    /** All files under [dir] keyed by their file name; first one wins. */
    private fun indexByName(dir: File): Map<String, File> {
        if (!dir.isDirectory) return emptyMap()
        return dir.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.path }
            .groupBy { it.name }
            .mapValues { (_, files) -> files.first() }
    }

    private fun mediaEntries(project: Project, projectDir: File): List<Pair<String, File>> {
        val entries = LinkedHashMap<String, File>()
        val seen = HashSet<String>()
        val folder = MEDIA_DIR.trimEnd('/')

        fun put(entryName: String, file: File) {
            if (!file.isFile) return
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (!seen.add(canonical)) return
            var candidate = entryName
            var index = 1
            while (entries.containsKey(candidate)) {
                candidate = "$folder/$index-${file.name}"
                index++
            }
            entries[candidate] = file
        }

        // Project-owned media keeps its nested layout.
        val mediaDir = File(projectDir, folder)
        if (mediaDir.isDirectory) {
            mediaDir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.path }
                .forEach { file ->
                    val rel = file.relativeTo(mediaDir).path.replace(File.separatorChar, '/')
                    put("$folder/$rel", file)
                }
        }
        // Clips added straight from the library live outside the project dir.
        project.tracks.flatMap { it.clips }
            .map { it.sourcePath }
            .filter { it.isNotBlank() }
            .distinct()
            .map { File(it) }
            .sortedBy { it.absolutePath }
            .forEach { put("$folder/${it.name}", it) }
        return entries.entries.map { it.key to it.value }
    }

    private fun assetEntries(project: Project, projectDir: File): List<Pair<String, File>> {
        val entries = LinkedHashMap<String, File>()
        val seen = HashSet<String>()

        fun put(file: File) {
            if (!file.isFile) return
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (!seen.add(canonical)) return
            var name = "$ASSETS_DIR${file.name}"
            var index = 1
            while (entries.containsKey(name)) {
                name = "$ASSETS_DIR$index-${file.name}"
                index++
            }
            entries[name] = file
        }

        val assetsDir = File(projectDir, ASSETS_DIR.trimEnd('/'))
        if (assetsDir.isDirectory) {
            assetsDir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.path }
                .forEach { put(it) }
        }
        project.tracks.flatMap { it.clips }
            .mapNotNull { it.stickerPath }
            .filter { it.isNotBlank() }
            .distinct()
            .map { File(it) }
            .sortedBy { it.absolutePath }
            .forEach { put(it) }
        return entries.entries.map { it.key to it.value }
    }

    private fun addFile(zip: ZipOutputStream, name: String, file: File) {
        zip.putNextEntry(ZipEntry(name))
        FileInputStream(file).use { input -> input.copyTo(zip) }
        zip.closeEntry()
    }
}
