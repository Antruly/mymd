package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.clipsOf
import com.mymd.app.model.durationMs
import com.mymd.app.model.endMs
import com.mymd.app.model.videoClips
import kotlin.math.abs

/** What a snapped position landed on, used to pick the guide's look. */
enum class SnapKind { PLAYHEAD, CLIP_EDGE, WHOLE_SECOND, BEAT }

/** Result of one snap attempt: the chosen time and the kind of target. */
data class SnapResult(val timeMs: Long, val kind: SnapKind)

/**
 * Pure snapping rules from SPEC §4.2. Targets are the playhead, every clip
 * edge except the dragged clip, zero, whole seconds and (from M5) beat points.
 * Priority when several targets are within the threshold, in order:
 * playhead > clip edge > whole second > beat.
 */
object SnapEngine {

    /** Short Chinese label for the snap indicator (issue #69). */
    fun label(kind: SnapKind): String = when (kind) {
        SnapKind.PLAYHEAD -> "播放头"
        SnapKind.CLIP_EDGE -> "边缘"
        SnapKind.WHOLE_SECOND -> "整秒"
        SnapKind.BEAT -> "节拍"
    }


    /** [thresholdPx] at [pxPerSec] converted to milliseconds. */
    fun thresholdMs(thresholdPx: Float, pxPerSec: Float): Long =
        (thresholdPx / pxPerSec.coerceAtLeast(1f) * 1000f).toLong().coerceAtLeast(1L)

    /**
     * Snaps [timeMs] when a target lies within [thresholdPx] pixels of it.
     * With [enabled] false, the time is returned unchanged and [kind] null.
     * [excludeClipId] keeps a dragged clip from snapping to its own edges.
     */
    fun snap(
        timeMs: Long,
        project: Project,
        playheadMs: Long,
        thresholdPx: Float,
        pxPerSec: Float,
        enabled: Boolean = true,
        excludeClipId: String? = null,
        beatPoints: List<Long> = emptyList(),
    ): SnapResult? {
        if (!enabled) return null
        val limit = thresholdMs(thresholdPx, pxPerSec)
        // Built lazily instead of enumerating every whole second: a 30-minute
        // project would otherwise allocate ~1800 targets on every drag frame.
        val candidates = buildList {
            add(SnapResult(playheadMs, SnapKind.PLAYHEAD))
            project.tracks.forEach { track ->
                track.clips.forEach { clip ->
                    if (clip.id == excludeClipId) return@forEach
                    add(SnapResult(clip.timelineStartMs, SnapKind.CLIP_EDGE))
                    add(SnapResult(clip.endMs(), SnapKind.CLIP_EDGE))
                }
            }
            val firstSec = ((timeMs - limit).coerceAtLeast(0L)) / 1000L
            val lastSec = (timeMs + limit) / 1000L
            for (second in firstSec..lastSec) add(SnapResult(second * 1000L, SnapKind.WHOLE_SECOND))
            beatPoints.forEach { add(SnapResult(it, SnapKind.BEAT)) }
        }
        return candidates
            .filter { abs(it.timeMs - timeMs) <= limit }
            .minWithOrNull(
                // Kind priority first (spec §4.2), nearest target within a kind.
                compareBy<SnapResult> { it.kind.ordinal }.thenBy { abs(it.timeMs - timeMs) },
            )
    }

    /** All snap targets of a project, in priority order; used by tests and guides. */
    fun candidates(
        project: Project,
        playheadMs: Long,
        excludeClipId: String? = null,
        beatPoints: List<Long> = emptyList(),
        durationMs: Long = project.durationMs(),
    ): List<SnapResult> = buildList {
        add(SnapResult(playheadMs, SnapKind.PLAYHEAD))
        project.tracks.forEach { track ->
            track.clips.forEach { clip ->
                if (clip.id == excludeClipId) return@forEach
                add(SnapResult(clip.timelineStartMs, SnapKind.CLIP_EDGE))
                add(SnapResult(clip.endMs(), SnapKind.CLIP_EDGE))
            }
        }
        // Whole seconds across the scrollable range, 0 through duration + 2 s.
        val lastSec = (durationMs.coerceAtLeast(0L) / 1000L) + 2L
        for (second in 0..lastSec) add(SnapResult(second * 1000L, SnapKind.WHOLE_SECOND))
        beatPoints.forEach { add(SnapResult(it, SnapKind.BEAT)) }
    }
}

/** All clips whose kind matches [kind], used by both the strip and tests. */
internal fun Project.clipsIn(kind: com.mymd.app.model.TrackKind): List<Clip> = clipsOf(kind)
