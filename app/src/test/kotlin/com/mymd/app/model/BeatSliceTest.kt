package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Cut-to-beat slicing (EDITOR-SPEC §11, issue #20). */
class BeatSliceTest {

    private fun projectWith(clip: Clip): Project = Project(
        id = "p1",
        name = "节拍测试",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = listOf(Track(id = "a1", kind = TrackKind.AUDIO, clips = listOf(clip))),
    )

    @Test
    fun slicingAtBeatsKeepsTotalDurationAndProperties() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.m4a",
            sourceDurationMs = 10_000L,
            inMs = 0L,
            outMs = 10_000L,
            timelineStartMs = 1_000L,
            volume = 0.6f,
            fadeInMs = 200,
            transform = Transform(scale = 0.8f, x = 0.1f, rotation = 15f, alpha = 0.7f),
        )
        val beats = listOf(1_500L, 2_000L, 3_000L, 5_000L)
        var next = 0
        val sliced = projectWith(clip).sliceClipAtBeats("c1", beats) { "s${next++}" }

        val pieces = sliced.trackOf("c1")!!.clips
        assertEquals(5, pieces.size)
        val total = pieces.sumOf { it.durationMs() }
        assertTrue("total $total", abs(total - clip.durationMs()) <= 2L)
        // The pieces tile the clip without gaps.
        assertEquals(listOf(1_000L, 1_500L, 2_000L, 3_000L, 5_000L), pieces.map { it.timelineStartMs })
        pieces.forEach { piece ->
            assertEquals(clip.transform, piece.transform)
            assertEquals(clip.volume, piece.volume, 0f)
            assertEquals(clip.fadeInMs, piece.fadeInMs)
            assertEquals(clip.sourcePath, piece.sourcePath)
        }
    }

    @Test
    fun cutsThatWouldLeaveUnder100msAreSkipped() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.m4a",
            sourceDurationMs = 3_000L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 0L,
        )
        val sliced = projectWith(clip).sliceClipAtBeats(
            "c1",
            listOf(50L, 1_000L, 2_950L),
        ) { "s" }
        assertEquals(2, sliced.trackOf("c1")!!.clips.size)
    }

    @Test
    fun noBeatsLeavesProjectUnchanged() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.m4a",
            sourceDurationMs = 3_000L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 0L,
        )
        val project = projectWith(clip)
        assertEquals(project, project.sliceClipAtBeats("c1", emptyList()))
    }
}
