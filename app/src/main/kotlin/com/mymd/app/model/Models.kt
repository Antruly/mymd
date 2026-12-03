package com.mymd.app.model

data class MediaItem(
    val file: java.io.File, val name: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
) { val id: String get() = file.name }

data class VaultEntry(
    val blobName: String, val alias: String, val sizeBytes: Long,
    val durationMs: Long, val isVideo: Boolean, val addedAt: Long,
)

data class EditProgress(val fraction: Float, val label: String)
