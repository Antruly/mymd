package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapEngineTest {

    private fun clip(id: String, start: Long, outMs: Long = 1_000L) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 10_000L,
        inMs = 0L,
        outMs = outMs,
        timelineStartMs = start,
    )

    private fun project(vararg clips: Clip, text: List<Clip> = emptyList()) = Project(
        id = "p1",
        name = "吸附",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = listOf(
            Track("v", TrackKind.VIDEO, clips.toList()),
            Track("t", TrackKind.TEXT, text),
        ),
    )

    /** 8 dp at 2.625 px/dp and 80 px/s ≈ 262 ms. */
    private val thresholdPx = 21f
    private val pps = 80f

    private fun snap(
        timeMs: Long,
        project: Project,
        playheadMs: Long = 5_000L,
        enabled: Boolean = true,
        exclude: String? = null,
        beats: List<Long> = emptyList(),
    ) = SnapEngine.snap(
        timeMs = timeMs,
        project = project,
        playheadMs = playheadMs,
        thresholdPx = thresholdPx,
        pxPerSec = pps,
        enabled = enabled,
        excludeClipId = exclude,
        beatPoints = beats,
    )

    @Test
    fun snapsToPlayhead() {
        val p = project(clip("a", 0L, 2_000L))
        val result = snap(5_050L, p, playheadMs = 5_000L)
        assertEquals(5_000L, result?.timeMs)
        assertEquals(SnapKind.PLAYHEAD, result?.kind)
    }

    @Test
    fun snapsToClipEdgeOfAnotherClip() {
        // Clip a spans 0..2000; clip b starts at 4040. The dragged clip is c.
        val p = project(clip("a", 0L, 2_000L), clip("b", 4_040L, 1_000L), clip("c", 4_100L, 1_000L))
        val result = snap(4_100L, p, playheadMs = 9_000L, exclude = "c")
        assertEquals(4_040L, result?.timeMs)
        assertEquals(SnapKind.CLIP_EDGE, result?.kind)
    }

    @Test
    fun draggedClipDoesNotSnapToItsOwnEdges() {
        val p = project(clip("a", 4_030L, 1_000L))
        // The clip's own edges are at 4_030/5_030 but it is excluded; the whole
        // second at 4_000 is 50 ms away, so this still lands on 4_000.
        val own = snap(4_050L, p, playheadMs = 9_000L, exclude = "a")
        assertEquals(4_000L, own?.timeMs)
        // Without an exclusion the clip's own start wins.
        val self = snap(4_050L, p, playheadMs = 9_000L)
        assertEquals(4_030L, self?.timeMs)
        assertEquals(SnapKind.CLIP_EDGE, self?.kind)
    }

    @Test
    fun snapsToWholeSeconds() {
        // A clip end at 3_000 would win as an edge; use a project with no edges.
        val p = project()
        val result = snap(2_080L, p, playheadMs = 9_000L)
        assertEquals(2_000L, result?.timeMs)
        assertEquals(SnapKind.WHOLE_SECOND, result?.kind)
    }

    @Test
    fun zeroIsAWholeSecondTarget() {
        val p = project(clip("a", 8_000L, 1_000L))
        val result = snap(60L, p, playheadMs = 5_000L)
        assertEquals(0L, result?.timeMs)
        assertEquals(SnapKind.WHOLE_SECOND, result?.kind)
    }

    @Test
    fun priorityPrefersPlayheadOverClipEdge() {
        // Playhead and a clip edge are both at 5_000; the playhead must win.
        val p = project(clip("a", 4_000L, 1_000L), clip("b", 7_000L, 1_000L))
        val result = snap(5_060L, p, playheadMs = 5_000L, exclude = "a")
        assertEquals(SnapKind.PLAYHEAD, result?.kind)
    }

    @Test
    fun priorityPrefersClipEdgeOverWholeSecond() {
        // Clip edge exactly on a whole second at 6_000, playhead far away.
        val p = project(clip("a", 6_000L, 1_000L))
        val result = snap(6_040L, p, playheadMs = 900L)
        assertEquals(SnapKind.CLIP_EDGE, result?.kind)
    }

    @Test
    fun priorityPrefersWholeSecondOverBeat() {
        val p = project()
        // The beat at 4_010 is nearer, but a whole second outranks a beat.
        val result = snap(4_050L, p, playheadMs = 9_000L, beats = listOf(4_010L))
        assertEquals(4_000L, result?.timeMs)
        assertEquals(SnapKind.WHOLE_SECOND, result?.kind)
    }

    @Test
    fun beatPointsAreUsedWhenNothingHigherIsNear() {
        val p = project()
        val result = snap(2_320L, p, playheadMs = 9_000L, beats = listOf(2_300L))
        assertEquals(2_300L, result?.timeMs)
        assertEquals(SnapKind.BEAT, result?.kind)
    }

    @Test
    fun nearestTargetWinsWithinTheSameKind() {
        // Edges at 1130 and 1200; 1180 is 20 ms from 1200 and 50 ms from 1130.
        val p = project(clip("a", 1_130L, 1_000L), clip("b", 1_200L, 1_000L))
        val result = snap(1_180L, p, playheadMs = 9_000L)
        assertEquals(1_200L, result?.timeMs)
        assertEquals(SnapKind.CLIP_EDGE, result?.kind)
    }

    @Test
    fun disabledSnappingReturnsNull() {
        val p = project(clip("a", 4_000L, 1_000L))
        assertNull(snap(4_020L, p, playheadMs = 4_000L, enabled = false))
    }

    @Test
    fun noSnapBeyondThreshold() {
        val p = project()
        // Whole second at 2_000; 400 ms away is far beyond ~262 ms and 2_400
        // is not a whole second either.
        assertNull(snap(2_400L, p, playheadMs = 9_000L))
    }

    @Test
    fun thresholdScalesWithZoom() {
        // At 640 px/s the 8 dp threshold is ~33 ms: 60 ms away must not snap.
        val p = project()
        val result = SnapEngine.snap(
            timeMs = 2_060L,
            project = p,
            playheadMs = 9_000L,
            thresholdPx = 21f,
            pxPerSec = 640f,
        )
        assertNull(result)
    }
}
