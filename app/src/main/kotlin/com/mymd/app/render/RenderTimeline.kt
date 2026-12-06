package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.TransitionOverlap
import com.mymd.app.model.TransitionOverlapView
import com.mymd.app.ui.editor.TimelineMap

/**
 * Per-frame mapping from timeline time to source time for the GL preview
 * (issues #9 and #10).
 *
 * Unlike the ExoPlayer preview, the compositor can show several VIDEO tracks at
 * once, so every track has its own [TimelineMap]; gaps stay gaps and clips are
 * still resolved with half-open `[start, end)` bounds. At most
 * [MAX_VIDEO_DECODERS] tracks get a hardware decoder; further visible tracks
 * are reported by [overflowTracks]/[overflowTracksAt] and skipped while the
 * preview shows the `超出解码预算` badge. The exporter is not capped: it
 * decodes every visible video track (issue #52).
 *
 * [layersAt] is a thin texture-binding adapter over [RenderPlanBuilder]
 * (issue #73): the plan owns keyframed transforms, the letterbox fit, layer
 * order and transitions, and this object only maps the ops to textures whose
 * ids the caller already holds. The preview and the exporter call the plan
 * directly.
 *
 * Pure Kotlin so the renderer's clock -> clip -> source mapping is tested on
 * the JVM without an emulator.
 */
object RenderTimeline {

    /** Video tracks the compositor may decode simultaneously. */
    const val MAX_VIDEO_DECODERS = 2

    /** The picture a track shows at one timeline position. */
    data class Slice(val trackId: String, val clip: Clip, val sourceMs: Long)

    /** Decoded source dimensions of one texture; drives the letterbox fit. */
    data class SourceSize(val width: Int, val height: Int)

    /** Visible tracks in compositing order (first = topmost), source files only. */
    fun visibleTracks(project: Project): List<Track> =
        project.tracks.filter { track ->
            track.kind == TrackKind.VIDEO &&
                track.visible &&
                track.clips.any { it.sourcePath.isNotBlank() }
        }

    /**
     * The tracks that get a decoder: [MAX_VIDEO_DECODERS] of them, preferring
     * the base track and then the topmost overlays. The base is decoded first
     * so the background is never the skipped layer; among PIP layers the
     * topmost (first in track order) is the one worth showing, since the
     * layers between it and the base are the least visible (issue #52).
     */
    fun decoderTracks(project: Project): List<Track> {
        val visible = visibleTracks(project)
        val base = visible.lastOrNull() ?: return emptyList()
        return (listOf(base) + visible.filter { it.id != base.id })
            .take(MAX_VIDEO_DECODERS)
    }

    /** Visible video tracks without a decoder; skipped by the preview. */
    fun overflowTracks(project: Project): List<Track> {
        val decoded = decoderTracks(project).mapTo(HashSet()) { it.id }
        return visibleTracks(project).filter { it.id !in decoded }
    }

    /**
     * Overflow tracks with a clip under [timelineMs], i.e. the tracks the
     * preview has to skip on this frame. The editor shows the
     * `超出解码预算` badge while this list is non-empty (issue #52).
     *
     * The rule preview/export share: the preview opens at most
     * [MAX_VIDEO_DECODERS] hardware decoders because the device advertises
     * four in total and the export needs its own; a third visible video track
     * therefore gets no decoder and is skipped rather than drawn stale. The
     * exporter ([com.mymd.app.render.TimelineFramePipeline]) runs alone and
     * decodes every visible track, so the output shows all of them.
     */
    fun overflowTracksAt(project: Project, timelineMs: Long): List<Track> =
        overflowTracks(project).filter { track ->
            sliceAt(track, mapOf(track), timelineMs) != null
        }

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

    /**
     * The layers to composite at [timelineMs], bottom-most first (the order
     * [GlCompositor.drawFrame] draws them in). Kept for tests and the debug
     * harness; the editor paths use [RenderPlan.composeAt] and
     * [GlCompositor.drawOps] directly.
     *
     * [textures] maps a track id to the compositor texture holding its current
     * frame; a track without an entry is skipped (still decoding, or beyond
     * [MAX_VIDEO_DECODERS]). [sourceSizes] is the decoded picture size per
     * track and drives the letterbox fit; an unknown size falls back to the
     * project aspect, i.e. the source fills the frame.
     *
     * Only visible video tracks produce layers. `muted` and `locked` concern
     * audio and editing respectively, not whether the picture is shown.
     *
     * Each layer takes [GlLayer.texMatrix] from [texMatrices], the current
     * `SurfaceTexture` transform per track; a missing entry is safe to draw but
     * samples the texture with its own (unflipped) orientation, so callers
     * should pass one for every decoded track.
     */
    fun layersAt(
        project: Project,
        timelineMs: Long,
        textures: Map<String, Int>,
        sourceSizes: Map<String, SourceSize> = emptyMap(),
        texMatrices: Map<String, FloatArray> = emptyMap(),
        /** Extra textures keyed by clip id, for the outgoing side of a transition. */
        clipTextures: Map<String, ClipTexture> = emptyMap(),
    ): List<GlLayer> {
        // Geometry, z order and transitions come from the shared RenderPlan
        // (issue #73); this function only resolves textures. The preview and
        // the exporter call the plan directly.
        val sizes = HashMap<String, SizePx>(sourceSizes.size)
        sourceSizes.forEach { (key, size) -> sizes[key] = SizePx(size.width, size.height) }
        clipTextures.forEach { (clipId, texture) ->
            texture.size?.let {
                sizes[RenderPlanBuilder.clipSourceKey(clipId)] = SizePx(it.width, it.height)
            }
        }
        val available = textures.keys + clipTextures.keys
        return RenderPlanBuilder.from(
            project = project,
            atMs = timelineMs,
            sourceSizes = sizes,
            availableSources = available,
            includeOverlays = false,
        ).composeAt(timelineMs)
            .filter { it.needsTexture }
            .mapNotNull { op ->
                val key = op.sourceKey ?: return@mapNotNull null
                val texture = when {
                    key == RenderPlanBuilder.BLACK_SOURCE -> DrawTexture(BLACK_TEXTURE)
                    textures.containsKey(key) -> DrawTexture(
                        textureId = textures.getValue(key),
                        external = true,
                        texMatrix = texMatrices[key],
                    )
                    clipTextures.containsKey(key) -> clipTextures.getValue(key).let {
                        DrawTexture(
                            textureId = it.textureId,
                            external = it.external,
                            texMatrix = it.texMatrix,
                        )
                    }
                    else -> return@mapNotNull null
                }
                GlLayer.from(op, project.width, project.height, texture)
            }
            .sortedBy { it.z }
    }

    /** A texture for one clip: its GL handle, whether it is OES, and its size. */
    data class ClipTexture(
        val textureId: Int,
        val external: Boolean,
        val size: SourceSize?,
        val texMatrix: FloatArray?,
    )

    /** The transition overlap of [track] at [timelineMs], if any (issue #16). */
    fun transitionAt(track: Track, timelineMs: Long): TransitionOverlapView? {
        if (track.clips.size < 2) return null
        return mapOf(track).overlapAt(timelineMs)
    }

    /**
     * The clips of [project] both sides of whose transition are on screen at
     * [timelineMs], each with the effective start it is played against.
     */
    fun transitionClipsAt(
        project: Project,
        timelineMs: Long,
    ): List<Pair<Clip, Long>> {
        val result = mutableListOf<Pair<Clip, Long>>()
        project.tracks.forEach { track ->
            if (track.kind != TrackKind.VIDEO || !track.visible) return@forEach
            val overlap = transitionAt(track, timelineMs) ?: return@forEach
            result += overlap.prev to overlap.prevEffective.startMs
            result += overlap.next to overlap.nextEffective.startMs
        }
        return result
    }

    /**
     * Source position of [clip] at [timelineMs]; [startMs] overrides the
     * clip's nominal start so an overlapping clip follows effective time.
     */
    fun sourceForClipAt(clip: Clip, timelineMs: Long, startMs: Long? = null): Long {
        val start = startMs ?: clip.timelineStartMs
        val offset = (timelineMs - start).coerceAtLeast(0L)
        val span = (clip.outMs - clip.inMs).coerceAtLeast(0L)
        clip.speedCurve?.let { return clip.inMs + it.sourceOffsetMs(span, offset) }
        val speed = clip.speed.toDouble().takeIf { it > 0.0 } ?: 1.0
        return (clip.inMs + offset * speed).toLong()
            .coerceIn(clip.inMs, clip.outMs)
    }

    /**
     * Texture id the compositor substitutes with opaque black, used for the
     * middle of a fade-through-black. Keeps [layersAt] free of a texture map
     * entry while still drawing a real layer.
     */
    const val BLACK_TEXTURE = -1
}
