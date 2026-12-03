package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.ui.editor.TimelineMap

/**
 * Per-frame mapping from timeline time to source time for the GL preview
 * (issue #9).
 *
 * Unlike the ExoPlayer preview, the compositor can show several VIDEO tracks at
 * once, so every track has its own [TimelineMap]; gaps stay gaps and clips are
 * still resolved with half-open `[start, end)` bounds. At most
 * [MAX_VIDEO_DECODERS] tracks get a hardware decoder; further visible tracks
 * are reported by [overflowTracks] and drawn as a placeholder.
 *
 * Pure Kotlin so the renderer's clock -> clip -> source mapping is tested on
 * the JVM without an emulator.
 */
object RenderTimeline {

    /** Video tracks the compositor may decode simultaneously. */
    const val MAX_VIDEO_DECODERS = 2

    /** The picture a track shows at one timeline position. */
    data class Slice(val trackId: String, val clip: Clip, val sourceMs: Long)

    /** Visible tracks in compositing order (first = topmost), source files only. */
    fun visibleTracks(project: Project): List<Track> =
        project.tracks.filter { track ->
            track.kind == TrackKind.VIDEO &&
                track.visible &&
                track.clips.any { it.sourcePath.isNotBlank() }
        }

    /** The tracks that get a decoder: the first [MAX_VIDEO_DECODERS] visible ones. */
    fun decoderTracks(project: Project): List<Track> =
        visibleTracks(project).take(MAX_VIDEO_DECODERS)

    /** Visible video tracks beyond the decoder cap; drawn as placeholders. */
    fun overflowTracks(project: Project): List<Track> =
        visibleTracks(project).drop(MAX_VIDEO_DECODERS)

    /** Build and cache this once per track; the view keeps the map. */
    fun mapOf(track: Track): TimelineMap = TimelineMap(
        Project(
            id = "track-${track.id}",
            name = "track",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(track),
        ),
    )

    /** Material of [track] at [timelineMs], or null inside a gap. */
    fun sliceAt(track: Track, timelineMs: Long): Slice? =
        sliceAt(track, mapOf(track), timelineMs)

    /** [sliceAt] using a [map] the caller already built for [track]. */
    fun sliceAt(track: Track, map: TimelineMap, timelineMs: Long): Slice? {
        val placed = map.clipAt(timelineMs) ?: return null
        val clip = placed.clip
        if (clip.sourcePath.isBlank()) return null
        return Slice(track.id, clip, map.toSource(placed, timelineMs))
    }
}
