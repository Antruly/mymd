package com.mymd.app.data

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import java.io.File
import java.util.UUID

/**
 * Persists editor projects as `projects/<id>.json` plus sticker assets under
 * `projects/assets/`. Writes are atomic (temp file + rename), corrupt files
 * load as null and are never treated as a crash.
 */
class ProjectStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val projectsDir: File get() = dir
    private val assetsDir: File get() = File(dir, "assets")

    /** All readable projects, newest edit first. Corrupt files are skipped. */
    fun list(): List<Project> = projectsDir.listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension == "json" }
        .mapNotNull { load(it.nameWithoutExtension) }
        .sortedByDescending { it.updatedAt }

    /** Loads one project; null when the file is missing or the JSON is corrupt. */
    fun load(id: String): Project? {
        val file = fileFor(id)
        if (!file.isFile) return null
        return runCatching { TimelineJson.decode(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    /** Atomic save: writes a temp file in the same directory, then renames. */
    fun save(project: Project): Project {
        val saved = project.copy(updatedAt = now())
        if (!projectsDir.isDirectory && !projectsDir.mkdirs() && !projectsDir.isDirectory) {
            throw java.io.IOException("could not create ${projectsDir.absolutePath}")
        }
        val target = fileFor(saved.id)
        val temp = File(projectsDir, "${saved.id}.json.tmp")
        temp.writeText(TimelineJson.encode(saved), Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            val moved = runCatching {
                java.nio.file.Files.move(
                    temp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
                true
            }.getOrDefault(false)
            if (!moved) {
                temp.delete()
                throw java.io.IOException("could not save project ${saved.id}")
            }
        }
        return saved
    }

    fun delete(id: String): Boolean = fileFor(id).delete()

    /** Copies [id] under a new id and the ` 副本` name; null when unreadable. */
    fun duplicate(id: String): Project? {
        val source = load(id) ?: return null
        val stamp = now()
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name} 副本",
            createdAt = stamp,
            updatedAt = stamp,
        )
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
                fps = fps,
                tracks = empty,
            ),
        )
    }

    /** Where sticker PNGs live; kept out of `work/` so cache cleanup can't delete them. */
    fun assetsDir(): File {
        if (!assetsDir.isDirectory) assetsDir.mkdirs()
        return assetsDir
    }

    /** Per-project asset directory: `projects/<id>/assets/` (SPEC §17, issue #6). */
    fun assetsDir(projectId: String): File {
        val dir = File(projectDir(projectId), "assets")
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /** Root of one project's auxiliary files (`waveform/`, `assets/`). */
    fun projectDir(projectId: String): File {
        val dir = File(projectsDir, projectId)
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /** Writes one sticker PNG, returning its absolute path or null on failure. */
    fun saveStickerAsset(name: String, bytes: (File) -> Boolean): String? {
        val file = File(assetsDir(), name)
        return if (bytes(file)) file.absolutePath else null
    }

    private fun fileFor(id: String): File = File(projectsDir, "$id.json")
}
