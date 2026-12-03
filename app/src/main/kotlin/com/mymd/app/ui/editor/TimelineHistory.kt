package com.mymd.app.ui.editor

import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import kotlin.math.roundToLong

/**
 * Bounded undo/redo history of whole-project snapshots (issue #3 §4). The
 * project is small enough to persist as JSON, so every structural edit pushes
 * one string. [record] replaces the current entry instead of adding one, which
 * lets a trim drag coalesce into a single undo step.
 */
class TimelineHistory(private val limit: Int = 50) {

    private val past = ArrayDeque<String>()
    private var present: String? = null
    private val future = ArrayDeque<String>()

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Starts history at [project]; clears everything, used when loading. */
    fun reset(project: Project) {
        past.clear()
        future.clear()
        present = TimelineJson.encode(project)
    }

    /**
     * Records [project] as the current state. [previous] is the state the edit
     * started from and is what [undo] returns; omit it to replace the current
     * entry (continuous drags and typing, where the first call passed it).
     */
    fun record(project: Project, previous: Project? = null, merge: Boolean = false) {
        val json = TimelineJson.encode(project)
        if (json == present) return
        if (previous != null && !merge) {
            past.addLast(TimelineJson.encode(previous))
            while (past.size > limit) past.removeFirst()
        }
        present = json
        future.clear()
    }

    /** Returns the state before the last [record], or null when empty. */
    fun undo(): Project? {
        val previous = past.removeLastOrNull() ?: return null
        present?.let { future.addLast(it) }
        present = previous
        return TimelineJson.decode(previous)
    }

    /** Returns the state undone last, or null when there is nothing to redo. */
    fun redo(): Project? {
        val next = future.removeLastOrNull() ?: return null
        present?.let { past.addLast(it) }
        present = next
        return TimelineJson.decode(next)
    }
}

/**
 * Parses the numeric trim dialog formats — `12.5`, `0:12.5`, `00:12.5` — into
 * milliseconds. Returns null for anything else, including negative times and
 * a whole-seconds part of 60 or more.
 */
fun parseTrimTimeMs(text: String): Long? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    // One optional minutes prefix, then seconds that may carry a fraction.
    val match = Regex("^(?:(\\d+):)?(\\d{1,2})(?:\\.(\\d{1,3}))?$").matchEntire(trimmed)
        ?: return null
    val minutes = match.groupValues[1].takeIf { it.isNotEmpty() }?.toLongOrNull() ?: 0L
    val seconds = match.groupValues[2].toLongOrNull() ?: return null
    if (seconds >= 60L) return null
    val fractionMs = when (val fraction = match.groupValues[3]) {
        "" -> 0L
        else -> (fraction + "000").take(3).toLong()
    }
    return minutes * 60_000L + seconds * 1000L + fractionMs
}

/** Formats [ms] for the trim dialog as `mm:ss.S`. */
fun formatTrimTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1000.0
    val secondsText = String.format(java.util.Locale.US, "%.1f", seconds)
    val padded = if (secondsText.length < 4) "0$secondsText" else secondsText
    return "${minutes.toString().padStart(2, '0')}:$padded"
}
