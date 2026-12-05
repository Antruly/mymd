package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.Keyframe
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Renderer-side timeline mapping (issues #9 and #10): the per-frame
 * clock -> clip -> source position used for each GL video layer, plus the
 * keyframed transform, z order and letterbox fit that become [GlLayer]s.
 */
class RenderTimelineTest {

    private fun clip(
        id: String,
        startMs: Long,
        inMs: Long = 0L,
        outMs: Long = 2_000L,
        speed: Float = 1f,
        transform: Transform = Transform(),
        keyframes: List<Keyframe> = emptyList(),
    ) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = outMs,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = startMs,
        speed = speed,
        transform = transform,
        keyframes = keyframes,
    )

    private fun videoTrack(id: String, vararg clips: Clip, visible: Boolean = true) = Track(
        id = id,
        kind = TrackKind.VIDEO,
        clips = clips.toList(),
        visible = visible,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p", name = "p", createdAt = 0L, updatedAt = 0L, tracks = tracks.toList(),
    )

    @Test
    fun sliceAtClipStartMapsToInPoint() {
        val track = videoTrack("v", clip("a", startMs = 0L, inMs = 1_000L, outMs = 3_000L))
        val slice = RenderTimeline.sliceAt(track, 0L)!!
        assertEquals("a", slice.clip.id)
        assertEquals(1_000L, slice.sourceMs)
        assertEquals("v", slice.trackId)
    }

    @Test
    fun sliceHonoursSpeedAndInPoint() {
        val track = videoTrack(
            "v",
            clip("a", startMs = 2_000L, inMs = 1_000L, outMs = 5_000L, speed = 2f),
        )
        // 2x clip: 1 s of timeline is 2 s of source, starting at inMs.
        assertEquals(3_000L, RenderTimeline.sliceAt(track, 3_000L)!!.sourceMs)
        // Last millisecond inside the clip, not the exclusive end.
        assertEquals(4_998L, RenderTimeline.sliceAt(track, 3_999L)!!.sourceMs)
    }

    @Test
    fun gapReturnsNoSlice() {
        val track = videoTrack(
            "v",
            clip("a", startMs = 0L, outMs = 2_000L),
            clip("b", startMs = 3_000L, outMs = 2_000L),
        )
        assertEquals("a", RenderTimeline.sliceAt(track, 1_999L)!!.clip.id)
        // Half-open bounds: 2000 is the first millisecond of the gap.
        assertNull(RenderTimeline.sliceAt(track, 2_000L))
        assertNull(RenderTimeline.sliceAt(track, 2_999L))
        assertEquals("b", RenderTimeline.sliceAt(track, 3_000L)!!.clip.id)
        // Past the last clip end the preview is black too.
        assertNull(RenderTimeline.sliceAt(track, 5_000L))
    }

    @Test
    fun leadingGapIsEmpty() {
        val track = videoTrack("v", clip("a", startMs = 1_000L))
        assertNull(RenderTimeline.sliceAt(track, 0L))
        assertNull(RenderTimeline.sliceAt(track, 999L))
        assertEquals("a", RenderTimeline.sliceAt(track, 1_000L)!!.clip.id)
    }

    @Test
    fun clipWithoutSourceIsNotDrawn() {
        val title = Clip(
            id = "title",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 1_000L,
            timelineStartMs = 0L,
        )
        val track = videoTrack("v", title)
        assertNull(RenderTimeline.sliceAt(track, 500L))
        // A track made only of source-less clips never gets a decoder.
        assertTrue(RenderTimeline.visibleTracks(project(track)).isEmpty())
    }

    @Test
    fun hiddenTracksAreNotDecoded() {
        val visible = videoTrack("v1", clip("a", 0L))
        val hidden = videoTrack("v2", clip("b", 0L), visible = false)
        val tracks = RenderTimeline.visibleTracks(project(visible, hidden))
        assertEquals(listOf("v1"), tracks.map { it.id })
    }

    @Test
    fun decoderCapIsTwoAndThirdTrackOverflows() {
        // Tracks are listed top first; V1 is the base and is decoded so the
        // background never disappears, then the topmost overlay (#52).
        val tracks = (1..3).map { i -> videoTrack("v$i", clip("c$i", 0L)) }
        val project = project(*tracks.toTypedArray())
        assertEquals(
            listOf("v3", "v1"),
            RenderTimeline.decoderTracks(project).map { it.id },
        )
        assertEquals(
            listOf("v2"),
            RenderTimeline.overflowTracks(project).map { it.id },
        )
        assertEquals(2, RenderTimeline.MAX_VIDEO_DECODERS)
        // The badge only appears while the skipped track has a picture.
        assertEquals(
            listOf("v2"),
            RenderTimeline.overflowTracksAt(project, 500L).map { it.id },
        )
        assertTrue(RenderTimeline.overflowTracksAt(project, 2_500L).isEmpty())
    }

    @Test
    fun layersAtCompositesEveryVisibleVideoTrack() {
        val project = project(
            videoTrack("v3", clip("c", 0L, transform = Transform(scale = 0.3f))),
            videoTrack("v2", clip("b", 0L, transform = Transform(scale = 0.6f, x = -0.5f))),
            videoTrack("v1", clip("a", 0L)),
        )
        val textures = mapOf("v1" to 1, "v2" to 2, "v3" to 3)
        val layers = RenderTimeline.layersAt(project, 500L, textures)
        // Bottom track first; the compositor draws in list order.
        assertEquals(listOf(1, 2, 3), layers.map { it.textureId })
        assertTrue(layers[0].z < layers[1].z && layers[1].z < layers[2].z)
    }

    @Test
    fun cacheableMapMatchesSliceAt() {
        val track = videoTrack("v", clip("a", startMs = 1_000L, inMs = 500L, outMs = 2_500L))
        val map = TimelineMapForTest.of(track)
        assertEquals(
            RenderTimeline.sliceAt(track, 1_750L)!!.sourceMs,
            RenderTimeline.sliceAt(track, map, 1_750L)!!.sourceMs,
        )
    }

    /** Local alias so the test reads like the renderer's call sites. */
    private object TimelineMapForTest {
        fun of(track: Track) = RenderTimeline.mapOf(track)
    }

    // ---- layersAt (issue #10) -----------------------------------------------

    private fun layersProject(vararg tracks: Track) = Project(
        id = "p", name = "p", createdAt = 0L, updatedAt = 0L,
        width = 1080, height = 1920, tracks = tracks.toList(),
    )

    @Test
    fun layerOrderFollowsTrackOrderWithTopTrackLast() {
        // First track is topmost; layers come back bottom-first so the
        // compositor can draw them in list order (issue #10).
        val top = videoTrack("top", clip("a", 0L))
        val middle = videoTrack("mid", clip("b", 0L))
        val bottom = videoTrack("bot", clip("c", 0L))
        val layers = RenderTimeline.layersAt(
            layersProject(top, middle, bottom),
            0L,
            textures = mapOf("top" to 11, "mid" to 22, "bot" to 33),
        )
        assertEquals(listOf(33, 22, 11), layers.map { it.textureId })
        // z only has to be strictly ascending in draw order; transition layers
        // reserve extra slots between tracks (issue #16).
        assertEquals(layers.map { it.z }.sorted(), layers.map { it.z })
        assertEquals(3, layers.map { it.z }.distinct().size)
        // drawFrame sorts ascending itself, so the top track is painted last.
        assertTrue(layers.all { it.alpha == 1f })
    }

    @Test
    fun hiddenTrackProducesNoLayer() {
        val shown = videoTrack("v1", clip("a", 0L))
        val hidden = videoTrack("v2", clip("b", 0L), visible = false)
        val layers = RenderTimeline.layersAt(
            layersProject(shown, hidden),
            0L,
            textures = mapOf("v1" to 1, "v2" to 2),
        )
        assertEquals(listOf(1), layers.map { it.textureId })
    }

    @Test
    fun trackWithoutTextureIsSkipped() {
        val a = videoTrack("v1", clip("a", 0L))
        val b = videoTrack("v2", clip("b", 0L))
        val layers = RenderTimeline.layersAt(
            layersProject(a, b),
            0L,
            textures = mapOf("v1" to 7),
        )
        assertEquals(listOf(7), layers.map { it.textureId })
    }

    @Test
    fun alphaComesFromKeyframesAtTwoTimes() {
        val animated = clip(
            "a", 0L, outMs = 2_000L,
            keyframes = listOf(
                Keyframe(atMs = 0L, property = KeyframeEval.ALPHA, value = 0.2f),
                Keyframe(atMs = 1_000L, property = KeyframeEval.ALPHA, value = 0.8f),
            ),
        )
        val project = layersProject(videoTrack("v", animated))
        // Clip-local time equals timeline time: linear interpolation of alpha.
        assertEquals(
            0.2f,
            RenderTimeline.layersAt(project, 0L, mapOf("v" to 1)).single().alpha,
            1e-5f,
        )
        assertEquals(
            0.5f,
            RenderTimeline.layersAt(project, 500L, mapOf("v" to 1)).single().alpha,
            1e-5f,
        )
        assertEquals(
            0.8f,
            RenderTimeline.layersAt(project, 1_000L, mapOf("v" to 1)).single().alpha,
            1e-5f,
        )
    }

    @Test
    fun transformUsesKeyframesAtClipLocalTime() {
        // 2x clip starting at timeline 1000: local time is speed-scaled.
        val animated = clip(
            "a", startMs = 1_000L, outMs = 4_000L, speed = 2f,
            keyframes = listOf(
                Keyframe(atMs = 0L, property = KeyframeEval.X, value = 0f),
                Keyframe(atMs = 2_000L, property = KeyframeEval.X, value = 0.4f),
            ),
        )
        val project = layersProject(videoTrack("v", animated))
        // Timeline 1500 -> local 1000 -> half way to x = 0.4.
        val layer = RenderTimeline.layersAt(project, 1_500L, mapOf("v" to 1)).single()
        val centre = GlMatrix.mapPoint(layer.matrix, 0f, 0f)
        assertEquals(0.2f, centre[0], 1e-5f)
    }

    @Test
    fun letterboxKeepsAspectForWideSourceInPortraitProject() {
        // 1920x1080 source in a 1080x1920 project: the layer is pillarboxed,
        // so its width fills the frame and its height is 1080/1920 of it.
        val project = layersProject(videoTrack("v", clip("a", 0L)))
        val layer = RenderTimeline.layersAt(
            project,
            timelineMs = 0L,
            textures = mapOf("v" to 1),
            sourceSizes = mapOf("v" to RenderTimeline.SourceSize(1920, 1080)),
        ).single()
        val topRight = GlMatrix.mapPoint(layer.matrix, 1f, 1f)
        assertEquals(1f, topRight[0], 1e-5f)
        // 1080 px of source scaled by 1080/1920 into a 1920 px-tall frame:
        // the NDC half-height is (1080 * 0.5625) / 1920 = 0.3164.
        assertEquals(0.31640625f, topRight[1], 1e-5f)
        // The pixel aspect ratio is still the source's 16:9.
        val widthPx = layer.matrix[0] * 1080f
        val heightPx = layer.matrix[5] * 1920f
        assertEquals(1920f / 1080f, widthPx / heightPx, 1e-4f)
    }

    @Test
    fun scaledAndTranslatedLayerStaysInsideTheFrame() {
        // Golden: scale 0.5 around the centre, then translate (0.25, -0.25).
        // All four source corners must stay in [-1, 1] NDC (visible frame).
        val project = layersProject(
            videoTrack(
                "v",
                clip(
                    "a", 0L,
                    transform = Transform(scale = 0.5f, x = 0.25f, y = -0.25f),
                ),
            ),
        )
        val layer = RenderTimeline.layersAt(
            project,
            timelineMs = 0L,
            textures = mapOf("v" to 1),
            // Same aspect as the project: fit is the identity.
            sourceSizes = mapOf("v" to RenderTimeline.SourceSize(1080, 1920)),
        ).single()
        val corners = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
        corners.forEach { (x, y) ->
            val p = GlMatrix.mapPoint(layer.matrix, x, y)
            assertTrue("x=$x,y=$y moved outside the frame", p[0] in -1f..1f && p[1] in -1f..1f)
        }
        // Centre sits exactly at the translation; the quad spans half the frame.
        val centre = GlMatrix.mapPoint(layer.matrix, 0f, 0f)
        assertEquals(0.25f, centre[0], 1e-5f)
        assertEquals(-0.25f, centre[1], 1e-5f)
        val topRight = GlMatrix.mapPoint(layer.matrix, 1f, 1f)
        assertEquals(0.75f, topRight[0], 1e-5f)
        assertEquals(0.25f, topRight[1], 1e-5f)
    }
}
