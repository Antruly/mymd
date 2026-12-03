package com.mymd.app.model

enum class MediaKind { VIDEO, PHOTO, AUDIO }

data class MediaItem(
    val file: java.io.File, val name: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
    val kind: MediaKind = if (isVideo) MediaKind.VIDEO else MediaKind.PHOTO,
) { val id: String get() = file.name }

data class VaultEntry(
    val blobName: String, val alias: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
)

data class EditProgress(val fraction: Float, val label: String)
