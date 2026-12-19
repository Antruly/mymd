package com.mymd.app.model

import java.util.UUID
import kotlin.math.max

/**
 * One marker persisted in a project (issue #105). Beat markers are generated
 * by 自动踩点 and are drawn on the timeline ruler; [sourceClipId] records the
 * clip whose analysis produced the marker so timeline edits can remap it.
 * Times are effective timeline milliseconds, matching the playhead and the
 * RenderPlan.
 */
data class Marker(
    val atMs: Long,
    val beat: Boolean = true,
    val label: String = "",
    val sourceClipId: String? = null,
)

/** Length of the zoom pulse after each beat, in milliseconds. */
const val BEAT_PULSE_DURATION_MS = 180L

/** Peak extra scale of the beat zoom pulse (6 %). */
const val BEAT_PULSE_BOOST = 0.06f

/**
 * Options for one-click 按节拍切片 (issue #105). [transitionKind] is null for
 * hard cuts; otherwise the requested transition is clamped per join and
 * skipped when the neighbouring pieces are too short for the 0.2 s minimum.
 */
data class BeatSliceOptions(
    val transitionKind: String? = null,
    val transitionMs: Int = DEFAULT_BEAT_TRANSITION_MS,
    val pulse: Boolean = false,
) {
    companion object {
        const val DEFAULT_BEAT_TRANSITION_MS = 200
    }
}

/**
 * Pure beat-edit helpers shared by the editor UI, the render plan and unit
 * tests. No Android imports.
 */
object BeatPulse {

    /**
     * Scale multiplier of the zoom pulse at [atMs]. Each beat spikes to
     * `1 + BEAT_PULSE_BOOST` at the beat and decays smoothly to 1 over
     * [BEAT_PULSE_DURATION_MS]. RenderPlanBuilder folds this into the layer
     * geometry, so preview and GL export share one implementation.
     */
    fun scaleAt(markers: List<Marker>, atMs: Long): Float {
        var strongest = 0f
        for (marker in markers) {
            if (!marker.beat) continue
            val elapsed = atMs - marker.atMs
            if (elapsed < 0L || elapsed > BEAT_PULSE_DURATION_MS) continue
            val remaining = 1f - elapsed.toFloat() / BEAT_PULSE_DURATION_MS
            strongest = max(strongest, BEAT_PULSE_BOOST * remaining * remaining)
        }
        return 1f + strongest
    }
}

/**
 * Effective start/end placement of [clipId] on its track, or null when the
 * clip is unknown. Transition overlaps move clips left relative to their
 * nominal [Clip.timelineStartMs], and markers use the same effective time.
 */
fun Project.effectiveClipWindow(clipId: String): Pair<Long, Long>? {
    val track = trackOf(clipId) ?: return null
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return null
    val placed = TransitionWindow.layout(track.clips).clipOf(clipId)
    return (placed?.startMs ?: clip.timelineStartMs) to (placed?.endMs ?: clip.endMs())
}

/**
 * Beat marker times (effective timeline ms) inside the effective window of
 * [clipId], ascending and de-duplicated.
 */
fun Project.beatTimesForClip(clipId: String): List<Long> {
    val (start, end) = effectiveClipWindow(clipId) ?: return emptyList()
    return markers
        .filter { it.beat && it.atMs > start && it.atMs < end }
        .map { it.atMs }
        .distinct()
        .sorted()
}

/**
 * Replaces the beat markers inside `[rangeStartMs, rangeEndMs)` with [beatsMs]
 * (effective timeline coordinates), leaving non-beat markers alone. New
 * markers carry [sourceClipId] so later edits can remap them.
 */
fun Project.withBeatMarkers(
    beatsMs: List<Long>,
    rangeStartMs: Long,
    rangeEndMs: Long,
    sourceClipId: String? = null,
): Project {
    val kept = markers.filterNot { marker ->
        marker.beat && marker.atMs >= rangeStartMs && marker.atMs < rangeEndMs
    }
    val fresh = beatsMs
        .filter { it >= rangeStartMs && it < rangeEndMs }
        .distinct()
        .sorted()
        .map { Marker(atMs = it, beat = true, sourceClipId = sourceClipId) }
    val merged = (kept + fresh)
        .sortedWith(compareBy<Marker> { it.atMs }.thenBy { !it.beat })
    return copy(markers = merged, showBeats = showBeats || fresh.isNotEmpty())
}

/**
 * Persists the beat analysis of [clipId]. [nominalBeatsMs] come from
 * [com.mymd.app.audio.AudioAnalyzer] in nominal clip coordinates; they are
 * translated to effective timeline coordinates before being stored.
 */
fun Project.withBeatMarkersForClip(
    clipId: String,
    nominalBeatsMs: List<Long>,
): Project {
    val track = trackOf(clipId) ?: return this
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this
    val (start, end) = effectiveClipWindow(clipId) ?: return this
    val offset = start - clip.timelineStartMs
    val effective = nominalBeatsMs
        .filter { it > clip.timelineStartMs && it < clip.endMs() }
        .map { it + offset }
    return withBeatMarkers(effective, start, end, clipId)
}

/** Removes every beat marker and disables the zoom pulse. */
fun Project.clearBeatMarkers(): Project = copy(
    markers = markers.filterNot { it.beat },
    beatPulse = false,
)

/**
 * One-click 自动踩点 2.0 edit (issue #105):
 *
 * 1. replaces beat markers in the clip's effective window with [beatsMs]
 *    (effective timeline coordinates);
 * 2. slices [clipId] at every beat that leaves at least `MIN_CLIP_MS` on both
 *    sides;
 * 3. optionally adds [BeatSliceOptions.transitionKind] transitions at the new
 *    picture cuts (VIDEO tracks only, clamped/skipped per join);
 * 4. optionally enables the RenderPlan zoom pulse;
 * 5. remaps the clip's markers into the post-transition effective timeline.
 */
fun Project.applyBeatEdit(
    clipId: String,
    beatsMs: List<Long>,
    options: BeatSliceOptions = BeatSliceOptions(),
    sliceId: () -> String = { UUID.randomUUID().toString() },
): Project {
    val track = trackOf(clipId) ?: return this
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this
    val clipStart = clip.timelineStartMs
    val clipEnd = clip.endMs()
    val (effectiveStart, effectiveEnd) = effectiveClipWindow(clipId) ?: (clipStart to clipEnd)
    val offset = effectiveStart - clipStart

    val insideEffective = beatsMs
        .filter { it > effectiveStart && it < effectiveEnd }
        .distinct()
        .sorted()
    val nominalBeats = insideEffective.map { it - offset }
    val cuts = nominalBeats.filter {
        it - clipStart >= MIN_CLIP_MS && clipEnd - it >= MIN_CLIP_MS
    }

    var next = withBeatMarkers(insideEffective, effectiveStart, effectiveEnd, clipId)
    val hadCuts = cuts.isNotEmpty()
    if (hadCuts) {
        next = next.sliceClipAtBeats(clipId, cuts, sliceId)
    }

    val after = next.trackOf(clipId) ?: return next.copy(
        beatPulse = options.pulse,
        showBeats = next.showBeats || next.markers.isNotEmpty(),
    )
    val sorted = after.clips.sortedBy { it.timelineStartMs }
    // The pieces produced by slicing tile the original clip's nominal range.
    val pieces = sorted.filter { it.timelineStartMs >= clipStart && it.timelineStartMs < clipEnd }
        .sortedBy { it.timelineStartMs }
    val requested = options.transitionKind
        ?.takeIf { after.kind == TrackKind.VIDEO && TransitionKind.isValid(it) }
        ?.let { Transition(it, options.transitionMs) }

    if (pieces.size > 1) {
        var updated = next
        for (index in 1 until pieces.size) {
            val prev = pieces[index - 1]
            val incoming = pieces[index]
            val clamped = if (requested != null && TransitionWindow.isAdjacent(prev, incoming)) {
                TransitionWindow.clamp(prev, incoming, requested)
            } else {
                null
            }
            updated = updated.updateClip(incoming.id) { it.copy(transitionIn = clamped) }
        }
        next = updated
    }

    // Remap this clip's markers from their pre-edit effective times into the
    // effective layout after slicing and transitions. Unrelated markers stay.
    if (next.markers.any { it.sourceClipId == clipId }) {
        val finalTrack = next.trackOf(clipId) ?: after
        val layout = TransitionWindow.layout(finalTrack.clips)
        val remapped = next.markers.map { marker ->
            if (marker.sourceClipId != clipId) return@map marker
            val nominal = clipStart + (marker.atMs - effectiveStart)
            val piece = finalTrack.clips.firstOrNull {
                nominal >= it.timelineStartMs && nominal < it.endMs()
            }
            val effective = piece?.let { layout.clipOf(it.id) }
            if (piece != null && effective != null) {
                marker.copy(atMs = effective.startMs + (nominal - piece.timelineStartMs))
            } else {
                marker
            }
        }
            .distinctBy { it.atMs to it.beat }
            .sortedBy { it.atMs }
        next = next.copy(markers = remapped)
    }

    return next.copy(
        beatPulse = options.pulse,
        showBeats = next.showBeats || next.markers.isNotEmpty(),
    )
}

/** Median-interval BPM estimate of [beatsMs], or null when fewer than two. */
fun beatBpmOf(beatsMs: List<Long>): Double? {
    val times = beatsMs.distinct().sorted()
    if (times.size < 2) return null
    val intervals = times.zipWithNext { a, b -> b - a }.filter { it > 0L }.sorted()
    val median = intervals.getOrNull(intervals.size / 2) ?: return null
    return if (median > 0L) 60_000.0 / median else null
}
