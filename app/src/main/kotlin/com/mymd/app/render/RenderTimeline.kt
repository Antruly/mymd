package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.ui.editor.TimelineMap

/**
 * Per-frame mapping from timeline time to source time for the GL preview
 * (issues #9 and #10).
 *
 * Unlike the ExoPlayer preview, the compositor can show several VIDEO tracks at
 * once, so every track has its own [TimelineMap]; gaps stay gaps and clips are
 * still resolved with half-open `[start, end)` bounds. At most
 * [MAX_VIDEO_DECODERS] tracks get a hardware decoder; further visible tracks
 * are reported by [overflowTracks] and drawn as a placeholder.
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
    ): List<GlLayer> {
        val ordered = mutableListOf<GlLayer>()
        project.tracks.forEachIndexed { index, track ->
            if (track.kind != TrackKind.VIDEO || !track.visible) return@forEachIndexed
            val textureId = textures[track.id] ?: return@forEachIndexed
            val slice = sliceAt(track, timelineMs) ?: return@forEachIndexed
            val clip = slice.clip
            val localMs = KeyframeEval.localMsAt(clip, timelineMs)
            val scale = KeyframeEval.valueAt(clip, KeyframeEval.SCALE, localMs)
            val x = KeyframeEval.valueAt(clip, KeyframeEval.X, localMs)
            val y = KeyframeEval.valueAt(clip, KeyframeEval.Y, localMs)
            val rotation = KeyframeEval.valueAt(clip, KeyframeEval.ROTATION, localMs)
            val alpha = KeyframeEval.valueAt(clip, KeyframeEval.ALPHA, localMs)
            val source = sourceSizes[track.id]
                ?: SourceSize(project.width, project.height)
            val fit = GlMatrix.fitMatrix(
                source.width, source.height, project.width, project.height,
            )
            // Rotate in pixel space, not NDC: the project frame is usually not
            // square, so an NDC rotation would shear the picture. [fit] already
            // keeps the source aspect; its pixel size times [scale] is the
            // layer's on-frame extent.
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
            ordered += GlLayer(
                textureId = textureId,
                matrix = GlMatrix.multiply(model, scaled),
                alpha = alpha.coerceIn(0f, 1f),
                // First track is topmost: give it the highest z so it is drawn
                // last, on top of the tracks below it.
                z = project.tracks.size - 1 - index,
                external = true,
                texMatrix = texMatrices[track.id] ?: IDENTITY,
            )
        }
        return ordered.sortedBy { it.z }
    }

    private val IDENTITY: FloatArray = GlMatrix.identity()
}
