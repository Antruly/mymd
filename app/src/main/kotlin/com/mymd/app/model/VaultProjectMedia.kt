package com.mymd.app.model

import java.io.File
import java.util.Locale

/**
 * Helpers for pulling vault media into a multitrack project (issue #24).
 *
 * A vault entry is decrypted once into `projects/<id>/media/<uuid>.<ext>`; the
 * clip then points at that private copy and keeps [Clip.vaultOrigin] so the UI
 * can mark it and `清理保险箱素材` can find it again. Everything here is pure
 * JVM so the resolution and cleanup rules run in `testDebugUnitTest`.
 */
object VaultProjectMedia {

    /** Project-relative directory that holds decrypted vault copies. */
    const val MEDIA_DIR = "media"

    const val DEFAULT_VIDEO_EXT = "mp4"
    const val DEFAULT_PHOTO_EXT = "jpg"

    private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    private val SAFE_EXT = Regex("[a-z0-9]{1,8}")

    private val MIME_EXT = mapOf(
        "video/mp4" to "mp4",
        "video/quicktime" to "mov",
        "video/x-matroska" to "mkv",
        "video/webm" to "webm",
        "video/3gpp" to "3gp",
        "video/x-msvideo" to "avi",
        "video/mpeg" to "mpg",
        "video/mp2t" to "ts",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/avif" to "avif",
    )

    /**
     * Extension for the private copy: the alias' own extension when it is a
     * plain 1–8 character token, otherwise the blob mime, otherwise the
     * kind's default. The result is always lowercase and path-free, so an
     * alias like `../../x.mp4` can only contribute `mp4`.
     */
    fun extensionFor(alias: String?, mime: String?, isVideo: Boolean): String {
        extractionFromName(alias)?.let { return it }
        mime?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.let { MIME_EXT[it] }
            ?.let { return it }
        return if (isVideo) DEFAULT_VIDEO_EXT else DEFAULT_PHOTO_EXT
    }

    private fun extractionFromName(alias: String?): String? {
        val name = alias
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return null
        return sanitizeExtension(name.substring(dot + 1))
    }

    /** Lowercase alphanumeric extension, or null when it could carry a path. */
    fun sanitizeExtension(raw: String): String? {
        val clean = raw.trim().removePrefix(".").lowercase(Locale.ROOT)
        return clean.takeIf { SAFE_EXT.matches(it) }
    }

    /**
     * `projects/<project>/media/<id>.<ext>`, guaranteed to stay inside
     * [projectDir] even if [id] or [extension] is hostile.
     */
    fun targetFile(projectDir: File, id: String, extension: String): File {
        require(SAFE_ID.matches(id)) { "unsafe media id" }
        val ext = sanitizeExtension(extension) ?: throw IllegalArgumentException("unsafe extension")
        val root = projectDir.canonicalFile
        val target = File(File(root, MEDIA_DIR), "$id.$ext").canonicalFile
        val prefix = root.path + File.separator
        require(target.path.startsWith(prefix)) { "target escapes the project" }
        return target
    }

    /** Every clip that carries a vault origin, regardless of track kind. */
    fun vaultOriginClips(project: Project): List<Clip> = project.vaultOriginClips()

    /**
     * Paths of the plaintext copies a vault import points at: each vault clip's
     * `sourcePath` plus any sticker image. Cleanup uses this to drop derived
     * artifacts (preview proxies) that a deleted copy would otherwise leave
     * behind. Paths stay inside the project; callers must not delete anything
     * outside `projects/<id>/`.
     */
    fun vaultSourcePaths(project: Project): Set<String> = vaultOriginClips(project)
        .flatMap { clip ->
            listOfNotNull(
                clip.sourcePath.takeIf { it.isNotBlank() },
                clip.stickerPath?.takeIf { it.isNotBlank() },
            )
        }
        .toSet()

    /**
     * Removes one project's vault-imported clips and their private plaintext
     * copies. A file under `media/` is deleted when no remaining non-vault
     * clip references it, which also sweeps copies orphaned by an earlier
     * clip deletion. Files outside `media/` are never touched.
     */
    fun cleanupVaultMedia(project: Project, projectDir: File): VaultCleanup {
        val vaultClips = vaultOriginClips(project)
        val keptClips = project.tracks.flatMap { track ->
            track.clips.filter { it.vaultOrigin == null }
        }
        val keptPaths = keptClips.flatMap { clip ->
            listOfNotNull(
                clip.sourcePath.takeIf { it.isNotBlank() },
                clip.stickerPath,
            )
        }.map { path ->
            runCatching { File(path).canonicalPath }.getOrDefault(File(path).absolutePath)
        }.toHashSet()

        val mediaDir = File(projectDir, MEDIA_DIR)
        val files = mediaDir.listFiles().orEmpty()
            .filter { it.isFile }
            .filter { file ->
                val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                canonical !in keptPaths
            }
            .sortedBy { it.name }

        val cleaned = project.copy(
            tracks = project.tracks.map { track ->
                track.copy(clips = track.clips.filter { it.vaultOrigin == null })
            },
        )
        return VaultCleanup(cleaned, files, vaultClips.size)
    }
}

/** Outcome of [VaultProjectMedia.cleanupVaultMedia]. */
data class VaultCleanup(
    val project: Project,
    val files: List<File>,
    val clipCount: Int,
)

/** Clips imported from the vault, on any track kind. */
fun Project.vaultOriginClips(): List<Clip> =
    tracks.flatMap { track -> track.clips }.filter { it.vaultOrigin != null }
