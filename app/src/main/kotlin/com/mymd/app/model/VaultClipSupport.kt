package com.mymd.app.model

import java.io.File
import java.util.Locale

/**
 * Pure helpers for clips pulled out of the vault (issue #24).
 *
 * A vault clip is normal media once decrypted, so it is stored like any other
 * project source. [Clip.vaultOrigin] is the only marker that ties it back to
 * the vault; these helpers resolve the on-disk extension, build a target path
 * that cannot escape `projects/<id>/media/`, and select the clips/files that
 * `清理保险箱素材` must remove.
 */
object VaultClipSupport {

    private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
    private val SAFE_EXT = Regex("[a-z0-9]{1,8}")

    /** Aliases and MIME names are normalised to a small, media-friendly set. */
    private val EXT_ALIASES = mapOf(
        "jpeg" to "jpg",
        "jpe" to "jpg",
        "qt" to "mov",
        "m4v" to "mp4",
        "3gpp" to "3gp",
    )

    private val MIME_EXT = mapOf(
        "video/mp4" to "mp4",
        "video/x-m4v" to "mp4",
        "video/quicktime" to "mov",
        "video/webm" to "webm",
        "video/x-matroska" to "mkv",
        "video/3gpp" to "3gp",
        "video/mpeg" to "mpg",
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/bmp" to "bmp",
        "image/avif" to "avif",
    )

    /**
     * Extension for a decrypted copy. The alias's suffix wins (it is what the
     * player and exporter expect), then the sealed metadata MIME, then a
     * format-neutral fallback for the entry kind.
     */
    fun extensionFor(alias: String?, mime: String?, isVideo: Boolean): String {
        aliasExtension(alias)?.let { return it }
        val cleanMime = mime
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        MIME_EXT[cleanMime]?.let { return it }
        return if (isVideo) "mp4" else "jpg"
    }

    private fun aliasExtension(alias: String?): String? {
        val raw = alias
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            ?.takeIf { SAFE_EXT.matches(it) }
            ?: return null
        return EXT_ALIASES[raw] ?: raw
    }

    /**
     * `projects/<id>/media/<id>.<ext>` when both parts are safe, else null.
     * The canonical check makes `..`, absolute paths and separator tricks
     * impossible even if a caller bypasses [SAFE_ID]/[SAFE_EXT].
     */
    fun importTarget(projectDir: File, id: String, ext: String): File? {
        if (!SAFE_ID.matches(id)) return null
        val cleanExt = ext.lowercase(Locale.ROOT)
        if (!SAFE_EXT.matches(cleanExt)) return null
        val mediaDir = File(projectDir, "media")
        val root = runCatching { mediaDir.canonicalFile }.getOrNull() ?: return null
        val target = File(root, "$id.$cleanExt")
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.parentFile == root }
    }

    /** Clips that still reference a vault-decrypted copy. */
    fun clips(project: Project): List<Clip> =
        project.tracks.flatMap { it.clips }.filter { it.vaultOrigin != null }

    /**
     * Every plaintext file referenced by a vault clip: the media source and,
     * for a photo used as a sticker, the copied sticker image. Blank paths and
     * duplicates are dropped.
     */
    fun files(project: Project): List<File> = clips(project)
        .flatMap { clip -> listOfNotNull(clip.sourcePath, clip.stickerPath) }
        .filter { it.isNotBlank() }
        .distinct()
        .map(::File)

    /** Removes every vault-origin clip, leaving all other clips untouched. */
    fun withoutVaultClips(project: Project): Project = project.copy(
        tracks = project.tracks.map { track ->
            track.copy(clips = track.clips.filter { it.vaultOrigin == null })
        },
    )
}
