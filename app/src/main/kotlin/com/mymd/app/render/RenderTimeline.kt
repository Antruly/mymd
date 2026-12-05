package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.TransitionOverlap
import com.mymd.app.model.TransitionOverlapView
import com.mymd.app.model.TransitionWindow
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
 * [layersAt] turns the tracks visible at one timeline position into [GlLayer]s:
 * keyframed transform, letterbox fit into the project aspect and a `z` derived
 * from the track order (first track in [Project.tracks] is on top, per
 * EDITOR-SPEC §4.4).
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
     * [GlCompositor.drawFrame] draws them in).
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
        val ordered = mutableListOf<GlLayer>()
        project.tracks.forEachIndexed { index, track ->
            if (track.kind != TrackKind.VIDEO || !track.visible) return@forEachIndexed
            val trackZ = project.tracks.size - 1 - index
            val overlap = transitionAt(track, timelineMs)
            if (overlap != null) {
                // Both neighbours are decoded during the window (issue #16).
                // Draw the incoming picture below the outgoing one so a
                // slide/zoom reveals it as the outgoing layer moves off; for a
                // dissolve both are opaque-bitmap blends and z does not matter.
                val prevTexture = clipTextures[overlap.prev.id]
                val nextTexture = clipTextures[overlap.next.id]
                if (prevTexture == null || nextTexture == null) {
                    // One side is still decoding (an image or a failed codec):
                    // fall back to the current clip so the picture never blanks.
                    val fallback = textures[track.id] ?: return@forEachIndexed
                    val slice = sliceAt(track, timelineMs) ?: return@forEachIndexed
                    val placed = effectiveStartOf(track, slice.clip)
                    val matrix = layerMatrix(
                        project, slice.clip, placed, timelineMs, sourceSizes[track.id],
                    )
                    val localMs = clipLocalMs(slice.clip, timelineMs, placed)
                    ordered += GlLayer(
                        textureId = fallback,
                        matrix = matrix,
                        alpha = KeyframeEval.valueAt(slice.clip, KeyframeEval.ALPHA, localMs)
                            .coerceIn(0f, 1f),
                        z = trackZ * BASE_Z_STEP,
                        external = true,
                        texMatrix = texMatrices[track.id] ?: IDENTITY,
                    )
                    return@forEachIndexed
                }
                val frame = TransitionBlend.frameAt(
                    TransitionOverlap(
                        overlap.prev,
                        overlap.next,
                        overlap.transition,
                        overlap.startMs,
                        overlap.endMs,
                    ),
                    timelineMs,
                )
                val prevMatrix = layerMatrix(
                    project, overlap.prev, overlap.prevEffective.startMs,
                    timelineMs, prevTexture.size,
                )
                val nextMatrix = layerMatrix(
                    project, overlap.next, overlap.nextEffective.startMs,
                    timelineMs, nextTexture.size,
                )
                val baseZ = trackZ * BASE_Z_STEP
                // Outgoing underneath, incoming above: a dissolve fades the
                // incoming picture in over the outgoing one, and a slide
                // pushes the arriving picture over the leaving one.
                ordered += GlLayer(
                    textureId = prevTexture.textureId,
                    matrix = applyTransition(
                        prevMatrix, frame.outgoingOffsetX, frame.outgoingOffsetY,
                        frame.outgoingScale,
                    ),
                    alpha = frame.outgoingAlpha,
                    z = baseZ,
                    external = prevTexture.external,
                    texMatrix = prevTexture.texMatrix,
                )
                ordered += GlLayer(
                    textureId = nextTexture.textureId,
                    matrix = applyTransition(
                        nextMatrix, frame.incomingOffsetX, frame.incomingOffsetY,
                        frame.incomingScale,
                    ),
                    alpha = frame.incomingAlpha,
                    z = baseZ + 1,
                    external = nextTexture.external,
                    texMatrix = nextTexture.texMatrix,
                )
                // Fade-through-black: an opaque black quad over both pictures.
                if (frame.blackAlpha > 0f) {
                    ordered += GlLayer(
                        textureId = BLACK_TEXTURE,
                        matrix = FULL_FRAME,
                        alpha = frame.blackAlpha.coerceIn(0f, 1f),
                        z = baseZ + 2,
                        external = false,
                    )
                }
                return@forEachIndexed
            }
            val textureId = textures[track.id] ?: return@forEachIndexed
            val slice = sliceAt(track, timelineMs) ?: return@forEachIndexed
            // Transitions shift a clip's placement, so keyframes must be read
            // against the effective start, not the nominal timelineStartMs.
            val placed = effectiveStartOf(track, slice.clip)
            val matrix = layerMatrix(project, slice.clip, placed, timelineMs, sourceSizes[track.id])
            val localMs = clipLocalMs(slice.clip, timelineMs, placed)
            val alpha = KeyframeEval.valueAt(slice.clip, KeyframeEval.ALPHA, localMs)
            ordered += GlLayer(
                textureId = textureId,
                matrix = matrix,
                alpha = alpha.coerceIn(0f, 1f),
                // First track is topmost: give it the highest z so it is drawn
                // last, on top of the tracks below it.
                z = trackZ * BASE_Z_STEP,
                external = true,
                texMatrix = texMatrices[track.id] ?: IDENTITY,
            )
        }
        return ordered.sortedBy { it.z }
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

    /** Effective start of [clip] on [track] at [timelineMs]. */
    private fun effectiveStartOf(track: Track, clip: Clip): Long =
        TransitionWindow.layout(track.clips).clipOf(clip.id)?.startMs
            ?: clip.timelineStartMs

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
        val speed = clip.speed.toDouble().takeIf { it > 0.0 } ?: 1.0
        return (clip.inMs + offset * speed).toLong()
            .coerceIn(clip.inMs, clip.outMs)
    }

    /** Keyframes at the clip's local time for its effective start. */
    private fun clipLocalMs(clip: Clip, timelineMs: Long, startMs: Long): Long {
        val offset = (timelineMs - startMs).coerceAtLeast(0L)
        val speed = clip.speed.toDouble().takeIf { it > 0.0 } ?: 1.0
        return (offset * speed).toLong().coerceIn(0L, KeyframeEval.clipSpanMs(clip))
    }

    /**
     * The model matrix of one clip at [timelineMs]: keyframed transform, fit
     * into the project frame and scaled. [clipStartMs] overrides the clip's
     * nominal start so an incoming clip's source time follows its effective
     * placement inside a transition window.
     */
    private fun layerMatrix(
        project: Project,
        clip: Clip,
        clipStartMs: Long?,
        timelineMs: Long,
        source: SourceSize?,
    ): FloatArray {
        val start = clipStartMs ?: clip.timelineStartMs
        val localMs = clipLocalMs(clip, timelineMs, start)
        val scale = KeyframeEval.valueAt(clip, KeyframeEval.SCALE, localMs)
        val x = KeyframeEval.valueAt(clip, KeyframeEval.X, localMs)
        val y = KeyframeEval.valueAt(clip, KeyframeEval.Y, localMs)
        val rotation = KeyframeEval.valueAt(clip, KeyframeEval.ROTATION, localMs)
        val size = source ?: SourceSize(project.width, project.height)
        val fit = GlMatrix.fitMatrix(size.width, size.height, project.width, project.height)
        val fittedWidthPx = fit[0] * project.width
        val fittedHeightPx = fit[5] * project.height
        val scaled = GlMatrix.pixelMatrix(
            frameWidth = project.width,
            frameHeight = project.height,
            widthPx = fittedWidthPx * scale,
            heightPx = fittedHeightPx * scale,
            rotationDeg = rotation,
        )
        val model = GlMatrix.modelMatrix(
            x = x,
            y = y,
            scaleX = 1f,
            scaleY = 1f,
            rotationDeg = 0f,
        )
        return GlMatrix.multiply(model, scaled)
    }

    /** Offsets a layer about the frame centre and scales it (slide / zoom). */
    private fun applyTransition(
        matrix: FloatArray,
        offsetX: Float,
        offsetY: Float,
        scale: Float,
    ): FloatArray {
        if (offsetX == 0f && offsetY == 0f && scale == 1f) return matrix
        val transform = GlMatrix.modelMatrix(
            x = offsetX,
            y = offsetY,
            scaleX = scale,
            scaleY = scale,
            rotationDeg = 0f,
        )
        return GlMatrix.multiply(transform, matrix)
    }

    private val IDENTITY: FloatArray = GlMatrix.identity()

    /**
     * Texture id the compositor substitutes with opaque black, used for the
     * middle of a fade-through-black. Keeps [layersAt] free of a texture map
     * entry while still drawing a real layer.
     */
    const val BLACK_TEXTURE = -1

    /** z slots per track, leaving room for a transition's extra layers. */
    private const val BASE_Z_STEP = 4

    private val FULL_FRAME: FloatArray = GlMatrix.identity()
}
