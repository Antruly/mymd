package com.mymd.app.ui.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "0 B", "845 KB", "1.2 GB". */
fun formatSize(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    if (b < 1024L) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024.0) return "${Math.round(kb)} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb)
    val gb = mb / 1024.0
    if (gb < 1024.0) return String.format(Locale.ROOT, "%.1f GB", gb)
    return String.format(Locale.ROOT, "%.1f TB", gb / 1024.0)
}

/** "mm:ss", or "h:mm:ss" once the media is an hour or longer. */
fun formatDuration(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}

/** "2026-12-03 14:05". */
fun formatDate(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(epochMs))
