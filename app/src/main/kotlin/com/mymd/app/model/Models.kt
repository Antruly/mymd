package com.mymd.app.model

enum class MediaKind { VIDEO, PHOTO, AUDIO }

data class MediaItem(
    val file: java.io.File, val name: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
    val kind: MediaKind = if (isVideo) MediaKind.VIDEO else MediaKind.PHOTO,
) { val id: String get() = file.name }

data class VaultFolder(val id: String, val name: String)

data class VaultEntry(
    val blobName: String, val alias: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
    /** Encrypted audio plays in the audio player and has no thumbnail. */
    val isAudio: Boolean = false,
    val folderId: String? = null,
    val trashedAt: Long? = null,
    /**
     * Folder the plaintext came from, relative to `AppDirs.mediaRoot`
     * (`""` = media root, `"videos/2024"`, …). Null when unknown: SAF imports
     * and entries written before this field existed.
     */
    val originDir: String? = null,
)

data class EditProgress(val fraction: Float, val label: String)

/** A locally stored master key ("vault"). Each one has its own entries. */
data class VaultKey(
    val id: String,
    val label: String,
    val createdAt: Long,
)
