package com.mymd.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Last playback position of one plaintext media file (issue #45). */
data class PlaybackProgress(
    val path: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
) {
    /** 0..1 bar fraction; falls back to the item's own duration hint. */
    fun fraction(itemDurationMs: Long = 0L): Float {
        val total = if (durationMs > 0L) durationMs else itemDurationMs
        if (total <= 0L) return 0f
        return (positionMs.toDouble() / total).toFloat().coerceIn(0f, 1f)
    }

    /** True when tapping the card should seek instead of starting at zero. */
    fun resumable(): Boolean =
        positionMs >= MIN_RESUME_MS &&
            (durationMs <= 0L || durationMs - positionMs > END_GUARD_MS)

    companion object {
        /** Shorter than this is not a meaningful resume point. */
        const val MIN_RESUME_MS = 3_000L
        /** Within this of the end, start over instead of resuming. */
        const val END_GUARD_MS = 5_000L
    }
}
 /**
 * `progress.json` keyed by absolute file path (issue #45): the newest 200
 * entries are kept, older ones fall off the end. Pure JVM (only org.json) so
 * the LRU rules run under `testDebugUnitTest`.
 */
class PlaybackProgressStore(
    private val file: File,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Insertion order = LRU order: the first key is the least recent. */
    private val entries = LinkedHashMap<String, PlaybackProgress>()
    private var loaded = false

    @Synchronized
    fun all(): Map<String, PlaybackProgress> {
        ensureLoaded()
        return entries.entries.reversed().associate { it.key to it.value }
    }

    @Synchronized
    fun progress(path: String): PlaybackProgress? {
        ensureLoaded()
        return entries[path]
    }

    /**
     * Re-reads `progress.json` from disk. The player owns a different store
     * instance and writes on dispose, so the workbench calls this on resume
     * to see the new position (issue #45).
     */
    @Synchronized
    fun reload() {
        entries.clear()
        loaded = false
        ensureLoaded()
    }

    /**
     * Records [positionMs] for [path]. Positions at the very start or within
     * [PlaybackProgress.END_GUARD_MS] of the end clear the entry, so a finished
     * file does not offer 继续播放.
     */
    @Synchronized
    fun save(path: String, positionMs: Long, durationMs: Long) {
        ensureLoaded()
        val position = positionMs.coerceAtLeast(0L)
        val nearEnd = durationMs > 0L && position >= durationMs - PlaybackProgress.END_GUARD_MS
        if (position < PlaybackProgress.MIN_RESUME_MS || nearEnd) {
            if (entries.remove(path) != null) persist()
            return
        }
        entries.remove(path)
        entries[path] = PlaybackProgress(path, position, durationMs, clock())
        while (entries.size > capacity) {
            val eldest = entries.keys.iterator().next()
            entries.remove(eldest)
        }
        persist()
    }

    @Synchronized
    fun clear(path: String) {
        ensureLoaded()
        if (entries.remove(path) != null) persist()
    }

    /** Moves the entry when a file is renamed (issue #36 paths change). */
    @Synchronized
    fun rename(oldPath: String, newPath: String) {
        ensureLoaded()
        val entry = entries.remove(oldPath) ?: return
        entries.remove(newPath)
        entries[newPath] = entry.copy(path = newPath)
        persist()
    }

    /** Position to seek to, or 0 when the entry is missing/not resumable. */
    fun resumePosition(path: String, durationMs: Long): Long {
        val entry = progress(path) ?: return 0L
        val effective = if (entry.durationMs > 0L) entry else entry.copy(durationMs = durationMs)
        return if (effective.resumable()) effective.positionMs else 0L
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return
        val array = runCatching {
            val root = JSONObject(text)
            root.optJSONArray(KEY_ENTRIES) ?: JSONArray()
        }.getOrNull() ?: return
        // The file is newest-first; insert oldest-first so LRU order is kept.
        for (index in array.length() - 1 downTo 0) {
            val item = array.optJSONObject(index) ?: continue
            val path = item.optString("path", "")
            if (path.isEmpty()) continue
            entries[path] = PlaybackProgress(
                path = path,
                positionMs = item.optLong("positionMs", 0L),
                durationMs = item.optLong("durationMs", 0L),
                updatedAt = item.optLong("updatedAt", 0L),
            )
        }
        while (entries.size > capacity) {
            val eldest = entries.keys.iterator().next()
            entries.remove(eldest)
        }
    }

    private fun persist() {
        val array = JSONArray()
        for (entry in entries.values.reversed()) {
            array.put(
                JSONObject()
                    .put("path", entry.path)
                    .put("positionMs", entry.positionMs)
                    .put("durationMs", entry.durationMs)
                    .put("updatedAt", entry.updatedAt),
            )
        }
        val text = JSONObject()
            .put("version", VERSION)
            .put(KEY_ENTRIES, array)
            .toString()
        runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.isDirectory) parent.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }
        }.getOrElse { error ->
            if (error is IOException) error.printStackTrace()
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 200
        private const val VERSION = 1
        private const val KEY_ENTRIES = "entries"
    }
}
