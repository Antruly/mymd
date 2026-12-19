package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun beatMarkersAndPulseRoundTripThroughProjectJson() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.m4a",
            sourceDurationMs = 4_000L,
            inMs = 0L,
            outMs = 4_000L,
            timelineStartMs = 0L,
        )
        val project = projectWith(clip).copy(
            showBeats = true,
            markers = listOf(
                Marker(500L, beat = true, sourceClipId = "c1"),
                Marker(1_000L, beat = true, sourceClipId = "c1"),
                Marker(1_500L, beat = false, label = "备注"),
            ),
            beatPulse = true,
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(project))
        assertEquals(project, decoded)
        assertEquals(3, decoded!!.markers.size)
        assertTrue(decoded.beatPulse)
    }

    @Test
    fun beatEditPersistsMarkersAddsTransitionsAndEnablesPulse() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.mp4",
            sourceDurationMs = 4_000L,
            inMs = 0L,
            outMs = 4_000L,
            timelineStartMs = 0L,
        )
        val project = Project(
            id = "p1",
            name = "踩点",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(Track(id = "v1", kind = TrackKind.VIDEO, clips = listOf(clip))),
        )
        var next = 0
        val edited = project.applyBeatEdit(
            clipId = "c1",
            beatsMs = listOf(1_000L, 2_000L, 3_000L),
            options = BeatSliceOptions(
                transitionKind = TransitionKind.DISSOLVE,
                transitionMs = BeatSliceOptions.DEFAULT_BEAT_TRANSITION_MS,
                pulse = true,
            ),
            sliceId = { "s${next++}" },
        )
        val pieces = edited.tracks.single().clips.sortedBy { it.timelineStartMs }
        assertEquals(4, pieces.size)
        assertEquals(listOf(200, 200, 200), pieces.drop(1).map { it.transitionIn?.durationMs })
        assertTrue(pieces.drop(1).all { it.transitionIn?.kind == TransitionKind.DISSOLVE })
        // Markers are stored in the post-transition effective timeline:
        // 1000 -> 800, 2000 -> 1600, 3000 -> 2400.
        assertEquals(listOf(800L, 1_600L, 2_400L), edited.markers.map { it.atMs })
        assertTrue(edited.markers.all { it.beat && it.sourceClipId == "c1" })
        assertTrue(edited.showBeats)
        assertTrue(edited.beatPulse)
    }

    @Test
    fun beatEditCanKeepHardCutsAndClearsInheritedTransitions() {
        val clip = Clip(
            id = "c1",
            sourcePath = "/tmp/song.mp4",
            sourceDurationMs = 3_000L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 0L,
            transitionIn = Transition(TransitionKind.FADE, 200),
        )
        val project = Project(
            id = "p1",
            name = "踩点",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(Track(id = "v1", kind = TrackKind.VIDEO, clips = listOf(clip))),
        )
        var next = 0
        val edited = project.applyBeatEdit(
            clipId = "c1",
            beatsMs = listOf(1_500L),
            options = BeatSliceOptions(),
            sliceId = { "s${next++}" },
        )
        val pieces = edited.tracks.single().clips.sortedBy { it.timelineStartMs }
        assertEquals(2, pieces.size)
        assertEquals(listOf(1_500L), edited.markers.map { it.atMs })
        assertNull(pieces[1].transitionIn)
        assertFalse(edited.beatPulse)
    }

    @Test
    fun pulseScalesUpOnTheBeatAndDecaysToIdentity() {
        val markers = listOf(Marker(1_000L), Marker(2_000L))
        assertEquals(1.06f, BeatPulse.scaleAt(markers, 1_000L), 1e-4f)
        assertEquals(1.015f, BeatPulse.scaleAt(markers, 1_090L), 1e-4f)
        assertEquals(1f, BeatPulse.scaleAt(markers, 1_180L), 1e-4f)
        assertEquals(1f, BeatPulse.scaleAt(markers, 400L), 1e-4f)
    }
}
