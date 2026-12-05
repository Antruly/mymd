package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Pure rules behind the long-press clip drag (issue #51). */
class TimelineDragTest {

    private fun clip(id: String, start: Long, duration: Long = 2_000L) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 20_000L,
        inMs = 0L,
        outMs = duration,
        timelineStartMs = start,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p1",
        name = "拖动",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = tracks.toList(),
    )

    private fun videoTrack(id: String, vararg clips: Clip) =
        Track(id = id, kind = TrackKind.VIDEO, clips = clips.toList())

    @Test
    fun nearestFreeStartKeepsAFreeRequest() {
        val track = videoTrack("v1", clip("a", 0L), clip("b", 5_000L))
        assertEquals(3_000L, track.nearestFreeStart(3_000L, 1_000L))
    }

    @Test
    fun nearestFreeStartMovesToTheClosestGapEdge() {
        // Blocker 4..6 s; a 2 s clip requested at 4.5 s is nearest to the
        // gap after the blocker (6 s), not the gap before it (2 s).
        val track = videoTrack("v1", clip("a", 4_000L))
        assertEquals(6_000L, track.nearestFreeStart(4_500L, 2_000L))
        // Requested at 3.5 s the gap before the blocker (4 - 2 = 2 s) wins.
        assertEquals(2_000L, track.nearestFreeStart(3_500L, 2_000L))
    }

    @Test
    fun nearestFreeStartIgnoresTheDraggedClip() {
        val track = videoTrack("v1", clip("a", 0L), clip("moving", 4_000L))
        // `moving` may cover its own old slot again.
        assertEquals(4_000L, track.nearestFreeStart(4_000L, 2_000L, "moving"))
    }

    @Test
    fun moveClipToTrackKeepsDurationAndLeavesOtherClipsAlone() {
        val start = project(
            videoTrack("v1", clip("a", 0L), clip("moving", 3_000L)),
            videoTrack("v2", clip("b", 0L)),
        )
        val next = start.moveClipToTrack("moving", "v2", 7_000L)

        val v1 = next.tracks.first { it.id == "v1" }
        val v2 = next.tracks.first { it.id == "v2" }
        assertEquals(listOf("a"), v1.clips.map { it.id })
        assertEquals(setOf("b", "moving"), v2.clips.map { it.id }.toSet())
        val moved = v2.clips.first { it.id == "moving" }
        assertEquals(7_000L, moved.timelineStartMs)
        assertEquals(2_000L, moved.durationMs())
        assertEquals(0L, v2.clips.first { it.id == "b" }.timelineStartMs)
    }

    @Test
    fun moveClipToTrackRejectsAnotherKindAndLockedRows() {
        val start = project(
            videoTrack("v1", clip("moving", 0L)),
            Track("t1", TrackKind.TEXT, emptyList()),
            Track("v2", TrackKind.VIDEO, emptyList(), locked = true),
        )
        assertSame(start, start.moveClipToTrack("moving", "t1", 1_000L))
        assertSame(start, start.moveClipToTrack("moving", "v2", 1_000L))
        assertSame(start, start.moveClipToTrack("moving", "missing", 1_000L))
    }

    @Test
    fun moveClipToTrackClearsTheOldJoinTransition() {
        val withTransition = clip("moving", 0L).copy(
            transitionIn = Transition(TransitionKind.DISSOLVE, 500),
        )
        val start = project(
            Track("v1", TrackKind.VIDEO, listOf(withTransition)),
            Track("v2", TrackKind.VIDEO, emptyList()),
        )
        val next = start.moveClipToTrack("moving", "v1", 1_000L)
        val sameTrack = next.tracks.first { it.id == "v1" }.clips.single()
        // Same-track moves keep the transition; cross-track moves drop it.
        assertEquals(Transition(TransitionKind.DISSOLVE, 500), sameTrack.transitionIn)
        val crossed = start.moveClipToTrack("moving", "v2", 1_000L)
        assertEquals(
            null,
            crossed.tracks.first { it.id == "v2" }.clips.single().transitionIn,
        )
    }
}
