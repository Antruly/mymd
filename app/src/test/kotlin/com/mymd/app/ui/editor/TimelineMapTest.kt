package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure mapping tests for [TimelineMap] (issue #4). */
class TimelineMapTest {

    private fun clip(
        id: String,
        startMs: Long,
        inMs: Long = 0L,
        outMs: Long = 4_000L,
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

    private fun project(vararg clips: Clip): Project {
        val video = Track(id = "video", kind = TrackKind.VIDEO, clips = clips.toList())
        return Project(id = "p", name = "p", createdAt = 0L, updatedAt = 0L, tracks = listOf(video))
    }

    @Test
    fun emptyProjectHasZeroEnd() {
        val map = TimelineMap(project())
        assertEquals(0L, map.endMs)
        assertEquals(emptyList<PlacedClip>(), map.clips)
        assertEquals(emptyList<LongRange>(), map.gaps())
        assertNull(map.clipAt(0L))
    }

    @Test
    fun speedOneIsIdentity() {
        val map = TimelineMap(project(clip("a", startMs = 0L)))
        val placed = map.clips.single()
        assertEquals(0L, placed.startMs)
        assertEquals(4_000L, placed.endMs)
        assertEquals(4_000L, map.endMs)
        assertEquals(1_500L, map.toSource(placed, 1_500L))
        assertEquals(1_500L, map.toTimeline(placed, 1_500L))
    }

    @Test
    fun inPointOffsetsSource() {
        val map = TimelineMap(project(clip("a", startMs = 0L, inMs = 1_000L, outMs = 5_000L)))
        val placed = map.clips.single()
        // inMs=1000, timeline 0 -> source 1000.
        assertEquals(1_000L, map.toSource(placed, 0L))
        assertEquals(3_000L, map.toSource(placed, 2_000L))
        assertEquals(2_000L, map.toTimeline(placed, 3_000L))
    }

    @Test
    fun doubleSpeedRoundTrips() {
        val map = TimelineMap(project(clip("a", startMs = 0L, speed = 2f)))
        val placed = map.clips.single()
        // 4 s of source at 2x lasts 2 s on the timeline.
        assertEquals(2_000L, placed.endMs)
        assertEquals(1_000L, map.toSource(placed, 500L))
        assertEquals(500L, map.toTimeline(placed, 1_000L))
        assertEquals(2_000L, map.toSource(placed, 1_000L))
        assertEquals(1_000L, map.toTimeline(placed, 2_000L))
    }

    @Test
    fun halfSpeedRoundTrips() {
        val map = TimelineMap(project(clip("a", startMs = 0L, speed = 0.5f)))
        val placed = map.clips.single()
        // 4 s of source at 0.5x lasts 8 s on the timeline.
        assertEquals(8_000L, placed.endMs)
        assertEquals(500L, map.toSource(placed, 1_000L))
        assertEquals(1_000L, map.toTimeline(placed, 500L))
        assertEquals(2_000L, map.toSource(placed, 4_000L))
        assertEquals(4_000L, map.toTimeline(placed, 2_000L))
    }

    @Test
    fun speedChangeWithInPointMapsBothWays() {
        val map = TimelineMap(
            project(clip("a", startMs = 2_000L, inMs = 1_000L, outMs = 5_000L, speed = 2f)),
        )
        val placed = map.clips.single()
        assertEquals(2_000L, placed.startMs)
        assertEquals(4_000L, placed.endMs)
        assertEquals(1_000L, map.toSource(placed, 2_000L))
        assertEquals(5_000L, map.toSource(placed, 4_000L))
        assertEquals(2_000L, map.toTimeline(placed, 1_000L))
        assertEquals(4_000L, map.toTimeline(placed, 5_000L))
        for (timelineMs in listOf(2_000L, 2_500L, 3_000L, 3_500L, 4_000L)) {
            val source = map.toSource(placed, timelineMs)
            val back = map.toTimeline(placed, source)
            assertEquals("round trip at $timelineMs", timelineMs, back)
        }
    }

    @Test
    fun clipStartIsInsideAndEndIsExclusive() {
        val map = TimelineMap(project(clip("a", startMs = 1_000L, outMs = 3_000L)))
        assertEquals("a", map.clipAt(1_000L)?.clip?.id)
        assertEquals("a", map.clipAt(3_999L)?.clip?.id)
        assertNull(map.clipAt(4_000L))
        assertNull(map.clipAt(999L))
    }

    @Test
    fun gapReturnsNullAndIsReported() {
        val map = TimelineMap(
            project(
                clip("a", startMs = 0L, outMs = 2_000L),
                clip("b", startMs = 3_000L, outMs = 2_000L),
            ),
        )
        assertEquals(5_000L, map.endMs)
        assertNull(map.clipAt(2_000L))
        assertNull(map.clipAt(2_999L))
        assertEquals("b", map.clipAt(3_000L)?.clip?.id)
        assertEquals(listOf(2_000L..2_999L), map.gaps())
        assertEquals(2_000L..2_999L, map.gapAt(2_500L))
    }

    @Test
    fun leadingGapIsReported() {
        val map = TimelineMap(project(clip("a", startMs = 1_000L)))
        assertEquals(0L..999L, map.gapAt(500L))
        assertEquals(5_000L, map.endMs)
    }

    @Test
    fun gapsPreserveOrderAndOverlap() {
        val map = TimelineMap(
            project(
                clip("b", startMs = 4_000L, outMs = 2_000L),
                clip("a", startMs = 0L, outMs = 2_000L),
            ),
        )
        // Sorted by start, gap between 2 s and 4 s.
        assertEquals(listOf("a", "b"), map.clips.map { it.clip.id })
        assertEquals(listOf(2_000L..3_999L), map.gaps())
        assertEquals(6_000L, map.endMs)
    }
}
