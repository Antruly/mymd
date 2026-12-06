package com.mymd.app.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #72: segments must sit on the output frame grid and cover the timeline. */
class ExportSegmentsTest {

    @Test
    fun twentySecondProjectSplitsIntoFourFiveSecondSegments() {
        val plan = ExportSegments.plan(durationMs = 20_000L, fps = 30)

        assertEquals(4, plan.size)
        assertEquals(listOf(0L, 5_000L, 10_000L, 15_000L), plan.map { it.startMs })
        assertEquals(listOf(5_000L, 5_000L, 5_000L, 5_000L), plan.map { it.durationMs })
        assertTrue(plan.all { it.durationMs == 5_000L })
    }

    @Test
    fun segmentsAreContiguousAndEndOnTheTimelineEnd() {
        val plan = ExportSegments.plan(durationMs = 23_456L, fps = 30)

        assertEquals(0L, plan.first().startMs)
        assertEquals(23_456L, plan.last().endMs)
        plan.zipWithNext().forEach { (left, right) ->
            assertEquals(left.endMs, right.startMs)
            assertTrue(left.durationMs > 0L)
        }
    }

    @Test
    fun boundariesLandOnTheFrameGrid() {
        val fps = 25
        val plan = ExportSegments.plan(durationMs = 26_000L, fps = fps)

        // Every boundary is a whole number of 40 ms frames: no frame is cut.
        plan.dropLast(1).forEach { segment ->
            assertTrue(segment.startMs % 40L == 0L)
            assertTrue(segment.endMs % 40L == 0L)
        }
    }

    @Test
    fun shortTimelineStaysSinglePass() {
        assertEquals(
            listOf(SegmentRange(0L, 3_000L)),
            ExportSegments.plan(durationMs = 3_000L, fps = 30),
        )
        assertEquals(emptyList<SegmentRange>(), ExportSegments.plan(durationMs = 0L, fps = 30))
    }

    @Test
    fun longTimelineIsCappedAtEightSegments() {
        val plan = ExportSegments.plan(durationMs = 30 * 60_000L, fps = 30)

        assertEquals(ExportSegments.MAX_SEGMENTS, plan.size)
        assertEquals(30 * 60_000L, plan.last().endMs)
        assertTrue(plan.all { it.durationMs > 0L })
    }

    @Test
    fun segmentFileNamesSortInEncodeOrder() {
        assertEquals(
            listOf("seg-000.mp4", "seg-001.mp4", "seg-010.mp4"),
            listOf(0, 1, 10).map(ExportSegments::fileName),
        )
    }
}
