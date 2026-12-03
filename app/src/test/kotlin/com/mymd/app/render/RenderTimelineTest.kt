package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Renderer-side timeline mapping (issue #9): the per-frame clock -> clip ->
 * source position used for each GL video layer, including gaps, clip
 * boundaries and the decoder cap.
 */
class RenderTimelineTest {

    private fun clip(
        id: String,
        startMs: Long,
        inMs: Long = 0L,
        outMs: Long = 2_000L,
        speed: Float = 1f,
    ) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = outMs,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = startMs,
        speed = speed,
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
        val tracks = (1..3).map { i -> videoTrack("v$i", clip("c$i", 0L)) }
        val project = project(*tracks.toTypedArray())
        assertEquals(
            listOf("v1", "v2"),
            RenderTimeline.decoderTracks(project).map { it.id },
        )
        assertEquals(
            listOf("v3"),
            RenderTimeline.overflowTracks(project).map { it.id },
        )
        assertEquals(2, RenderTimeline.MAX_VIDEO_DECODERS)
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
}
