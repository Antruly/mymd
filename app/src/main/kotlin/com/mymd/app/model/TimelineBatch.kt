package com.mymd.app.model

import java.util.UUID

/**
 * Pure batch operations behind multi-select on the timeline (issue #46).
 *
 * Every function returns a whole new [Project] value and never touches
 * selection or history, so the caller can record exactly one undo entry per
 * batch even when several clips change.
 */

/** Clips in [clipIds], ordered by track then by timeline start. */
fun Project.clipsInTimelineOrder(clipIds: Set<String>): List<Clip> =
    tracks.flatMap { track -> track.clips.sortedBy { it.timelineStartMs } }
        .filter { it.id in clipIds }

/**
 * Deletes every clip in [clipIds]. With [ripple] each deletion closes its gap
 * on its own track, matching single-clip delete with `闭合空隙`.
 */
fun Project.batchDelete(clipIds: Set<String>, ripple: Boolean = false): Project {
    if (clipIds.isEmpty()) return this
    return clipsInTimelineOrder(clipIds).fold(this) { project, clip ->
        project.deleteClip(clip.id, ripple = ripple)
    }
}

/**
 * Duplicates every selected clip right after itself, then reflows each track so
 * the copies pack against their neighbours instead of overlapping them.
 */
fun Project.batchDuplicate(
    clipIds: Set<String>,
    newId: () -> String = { UUID.randomUUID().toString() },
): Project {
    if (clipIds.isEmpty()) return this
    val duplicated = clipsInTimelineOrder(clipIds).fold(this) { project, clip ->
        project.duplicateClip(clip.id, newId()).first
    }
    // reflowTracks sorts a track by start, so copies follow their originals.
    return if (duplicated == this) this else duplicated.reflowTracks()
}

/** Mutes or unmutes every selected clip without touching track-level mute. */
fun Project.batchSetMuted(clipIds: Set<String>, muted: Boolean): Project {
    if (clipIds.isEmpty()) return this
    var changed = false
    val next = copy(
        tracks = tracks.map { track ->
            if (track.clips.none { it.id in clipIds && it.muted != muted }) {
                track
            } else {
                track.copy(
                    clips = track.clips.map { clip ->
                        if (clip.id in clipIds && clip.muted != muted) {
                            changed = true
                            clip.copy(muted = muted)
                        } else {
                            clip
                        }
                    },
                )
            }
        },
    )
    return if (changed) next else this
}

/**
 * Sets one speed on every selected clip, then reflows the tracks because a new
 * speed changes their lengths. Clips already at [speed] stay untouched.
 */
fun Project.batchSetSpeed(clipIds: Set<String>, speed: Float): Project {
    if (clipIds.isEmpty()) return this
    var changed = false
    val retimed = copy(
        tracks = tracks.map { track ->
            track.copy(
                clips = track.clips.map { clip ->
                    if (clip.id in clipIds) {
                        val updated = clip.withSpeed(speed)
                        if (updated != clip) changed = true
                        updated
                    } else {
                        clip
                    }
                },
            )
        },
    )
    return if (changed) retimed.reflowTracks() else this
}

/**
 * Selected pairs that touch on the same track and are long enough for a
 * transition. Non-selected neighbours between two selected clips break the
 * pair, so only genuinely adjacent selected clips are returned.
 */
fun Project.selectedAdjacentPairs(clipIds: Set<String>): List<Pair<Clip, Clip>> =
    tracks.flatMap { track ->
        val sorted = track.clips.sortedBy { it.timelineStartMs }
        sorted.zipWithNext().filter { (prev, next) ->
            prev.id in clipIds &&
                next.id in clipIds &&
                TransitionWindow.isAdjacent(prev, next) &&
                TransitionWindow.maxDurationMs(prev, next) >= MIN_TRANSITION_MS
        }
    }

/**
 * Adds the same transition at every selected adjacent join. Durations are
 * clamped per pair; joins that are too short are skipped. Returns [this] when
 * no pair could take one.
 */
fun Project.batchAddTransitions(
    clipIds: Set<String>,
    kind: String = TransitionKind.DISSOLVE,
    durationMs: Int = DEFAULT_TRANSITION_MS,
): Project {
    val pairs = selectedAdjacentPairs(clipIds)
    if (pairs.isEmpty()) return this
    val requested = Transition(kind, durationMs)
    var next = this
    var changed = false
    pairs.forEach { (prev, incoming) ->
        val clamped = TransitionWindow.clamp(prev, incoming, requested) ?: return@forEach
        next = next.updateClip(incoming.id) { it.copy(transitionIn = clamped) }
        changed = true
    }
    return if (changed) next else this
}

/**
 * Moves every selected clip on an unlocked track by [deltaMs]. The delta is
 * clamped so the earliest selected clip never passes 0; clips on locked tracks
 * stay put. Returns [this] when nothing can move.
 */
fun Project.moveClipsBy(clipIds: Set<String>, deltaMs: Long): Project {
    if (clipIds.isEmpty() || deltaMs == 0L) return this
    val movable = tracks
        .filter { !it.locked }
        .flatMap { track -> track.clips.filter { it.id in clipIds } }
    if (movable.isEmpty()) return this
    val earliest = movable.minOf { it.timelineStartMs }
    val applied = deltaMs.coerceAtLeast(-earliest)
    if (applied == 0L) return this
    return copy(
        tracks = tracks.map { track ->
            if (track.locked) {
                track
            } else {
                track.copy(
                    clips = track.clips.map { clip ->
                        if (clip.id in clipIds) {
                            clip.copy(timelineStartMs = clip.timelineStartMs + applied)
                        } else {
                            clip
                        }
                    },
                )
            }
        },
    )
}
