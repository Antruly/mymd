package com.mymd.app.ui.editor

import com.mymd.app.model.Project
import kotlin.math.ceil

/**
 * Pure rules behind the editor's error states and undo policy (issue #23b).
 * No Android imports so `testDebugUnitTest` covers them.
 */
object EditorChecks {

    /** Export needs the estimate plus a 50 % working margin (EDITOR-SPEC §15). */
    const val SPACE_MARGIN_NUMERATOR = 3L
    const val SPACE_MARGIN_DENOMINATOR = 2L

    private const val MB = 1024L * 1024L

    /** Bytes that must be free for an export estimated at [estimateBytes]. */
    fun requiredBytes(estimateBytes: Long): Long {
        if (estimateBytes <= 0L) return 0L
        return estimateBytes + estimateBytes / 2L
    }

    /**
     * True when the export must be blocked. The check is strict `<`: exactly
     * 1.5× the estimate still fits. An unknown estimate (0) never blocks.
     */
    fun isSpaceBlocked(freeBytes: Long, estimateBytes: Long): Boolean {
        val required = requiredBytes(estimateBytes)
        return required > 0L && freeBytes < required
    }

    /** `存储空间不足，需要约 X MB` with X rounded up. */
    fun spaceMessage(estimateBytes: Long): String {
        val required = requiredBytes(estimateBytes)
        val mb = ceil(required.toDouble() / MB).toLong()
        return "存储空间不足，需要约 $mb MB"
    }

    /**
     * Whether changing [previous] into [next] deserves an undo entry. Playhead
     * scrubbing, zoom, pan and the preview split are UI state, not document
     * edits, so they are normalised away before comparing (issue #23b §3).
     * Selection lives outside [Project] and therefore never reaches this.
     */
    fun isUndoableChange(previous: Project, next: Project): Boolean =
        previous.normalisedForHistory() != next.normalisedForHistory()

    private fun Project.normalisedForHistory(): Project = copy(
        playheadMs = 0L,
        zoomPxPerSec = 0f,
        previewRatio = 0f,
    )

    /**
     * 0..1 filename similarity used to rank re-link candidates (issue #23b §1).
     * Base names are compared case-insensitively with Levenshtein distance; a
     * shared extension adds a small bonus so `clip.mp4` beats `clip.mkv`.
     */
    fun nameSimilarity(missingPath: String, candidatePath: String): Float {
        val missing = baseName(missingPath)
        val candidate = baseName(candidatePath)
        if (missing.isEmpty() || candidate.isEmpty()) return 0f
        val distance = levenshtein(missing, candidate)
        val longest = maxOf(missing.length, candidate.length)
        val similarity = 1f - distance.toFloat() / longest
        val sameExtension = extensionOf(missingPath) == extensionOf(candidatePath)
        // The 0.15 extension bonus must survive normalisation, or two
        // same-name files with different containers would tie at 1.0.
        return (similarity + if (sameExtension) 0.15f else 0f).coerceIn(0f, 1.15f)
    }

    /**
     * [candidates] sorted by descending similarity to [missingPath]. Stable for
     * equal scores so the list does not jump between recompositions.
     */
    fun rankRelinkCandidates(missingPath: String, candidates: List<String>): List<String> =
        candidates
            .mapIndexed { index, path -> index to path }
            .sortedWith(
                compareByDescending<Pair<Int, String>> {
                    nameSimilarity(missingPath, it.second)
                }.thenBy { it.first },
            )
            .map { it.second }

    private fun baseName(path: String): String =
        path.substringAfterLast('/').substringBeforeLast('.').lowercase()

    private fun extensionOf(path: String): String =
        path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost,
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
