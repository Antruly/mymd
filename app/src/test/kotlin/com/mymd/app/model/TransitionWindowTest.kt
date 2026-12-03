package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transition timing rules (EDITOR-SPEC §9, issue #16). */
class TransitionWindowTest {

    private fun clip(
        id: String,
        startMs: Long,
        durationMs: Long = 4_000L,
        transitionIn: Transition? = null,
    ) = Clip(
        id = id,
        sourcePath = "/videos/$id.mp4",
        sourceDurationMs = 20_000L,
        inMs = 0L,
        outMs = durationMs,
        timelineStartMs = startMs,
        transitionIn = transitionIn,
    )

    @Test
    fun overlapSitsBeforeTheJoinAndValidatesHalfOfShorter() {
        val prev = clip("a", 0L, 4_000L)
        val next = clip("b", 4_000L, 2_000L, Transition("DISSOLVE", 500))
        val overlap = TransitionWindow.overlapFor(prev, next, next.transitionIn)
        assertNotNull(overlap)
        assertEquals(3_500L, overlap!!.startMs)
        assertEquals(4_000L, overlap.endMs)
        assertEquals(500L, overlap.durationMs)

        // Half of the shorter (2 s) is 1 s; 1.5 s is invalid.
        assertNull(
            TransitionWindow.overlapFor(
                prev,
                next.copy(transitionIn = Transition("DISSOLVE", 1_500)),
                Transition("DISSOLVE", 1_500),
            ),
        )
        // Exactly half of the shorter clip is still legal.
        assertNotNull(
            TransitionWindow.overlapFor(
                prev,
                next.copy(transitionIn = Transition("DISSOLVE", 1_000)),
                Transition("DISSOLVE", 1_000),
            ),
        )
    }

    @Test
    fun overlapRequiresAdjacencyAndTheDurationRange() {
        val prev = clip("a", 0L, 4_000L)
        val gapped = clip("b", 5_000L, 4_000L, Transition("DISSOLVE", 500))
        assertNull(TransitionWindow.overlapFor(prev, gapped, gapped.transitionIn))

        val touching = clip("b", 4_000L, 4_000L, Transition("DISSOLVE", 500))
        // Below 0.2 s and above 2 s are rejected even when half-shorter allows.
        assertNull(
            TransitionWindow.overlapFor(
                prev,
                touching,
                Transition("DISSOLVE", 100),
            ),
        )
        assertNull(
            TransitionWindow.overlapFor(
                prev,
                touching,
                Transition("DISSOLVE", 2_500),
            ),
        )
        assertNull(
            TransitionWindow.overlapFor(
                prev,
                touching,
                Transition("WIPE", 500),
            ),
        )
    }

    @Test
    fun progressMapsZeroHalfAndOne() {
        val prev = clip("a", 0L, 4_000L)
        val next = clip("b", 4_000L, 4_000L, Transition("DISSOLVE", 1_000))
        val overlap = TransitionWindow.overlapFor(prev, next, next.transitionIn)!!
        assertEquals(0f, overlap.progressAt(3_000L), 0.0001f)
        assertEquals(0.5f, overlap.progressAt(3_500L), 0.0001f)
        assertEquals(1f, overlap.progressAt(4_000L), 0.0001f)
        // Clamped outside the window.
        assertEquals(0f, overlap.progressAt(2_000L), 0.0001f)
        assertEquals(1f, overlap.progressAt(9_000L), 0.0001f)
    }

    @Test
    fun chainedTransitionsSubtractEveryOverlap() {
        val a = clip("a", 0L, 4_000L)
        val b = clip("b", 4_000L, 4_000L, Transition("DISSOLVE", 500))
        val c = clip("c", 8_000L, 4_000L, Transition("FADE", 1_000))
        val clips = listOf(a, b, c)

        val overlaps = TransitionWindow.overlapsOf(clips)
        assertEquals(2, overlaps.size)
        assertEquals(12_000L - 500L - 1_000L, TransitionWindow.totalDurationMs(clips))

        val layout = TransitionWindow.layout(clips)
        assertEquals(0L, layout.clips[0].startMs)
        assertEquals(4_000L, layout.clips[0].endMs)
        // b starts 500 ms early and c another 1000 ms earlier on top of that.
        assertEquals(3_500L, layout.clips[1].startMs)
        assertEquals(7_500L, layout.clips[1].endMs)
        assertEquals(6_500L, layout.clips[2].startMs)
        assertEquals(10_500L, layout.clips[2].endMs)
        assertEquals(10_500L, layout.endMs)
        // The windows are laid out in effective time.
        assertEquals(3_500L, layout.overlaps[0].startMs)
        assertEquals(4_000L, layout.overlaps[0].endMs)
        assertEquals(6_500L, layout.overlaps[1].startMs)
        assertEquals(7_500L, layout.overlaps[1].endMs)
    }
    @Test
    fun layoutReportsTheIncomingClipDuringAnOverlap() {
        val a = clip("a", 0L, 4_000L)
        val b = clip("b", 4_000L, 4_000L, Transition("DISSOLVE", 500))
        val layout = TransitionWindow.layout(listOf(a, b))
        assertEquals("a", layout.clipAt(3_400L)?.clip?.id)
        assertEquals("b", layout.clipAt(3_600L)?.clip?.id)
        assertEquals("b", layout.currentAt(3_600L)?.clip?.id)
        val overlap = layout.overlapAt(3_800L)
        assertNotNull(overlap)
        assertEquals("a", overlap!!.prev.id)
        assertEquals("b", overlap.next.id)
        assertEquals(0.6f, overlap.progressAt(3_800L), 0.0001f)
        assertNull(layout.overlapAt(2_000L))
    }

    @Test
    fun clampAdjustsInvalidDurationsAndReportsUnfitJoins() {
        val prev = clip("a", 0L, 4_000L)
        val next = clip("b", 4_000L, 2_000L)
        assertEquals(200, TransitionWindow.clamp(prev, next, Transition("DISSOLVE", 10))?.durationMs)
        assertEquals(1_000, TransitionWindow.clamp(prev, next, Transition("DISSOLVE", 1_500))?.durationMs)
        assertEquals(
            "ZOOM",
            TransitionWindow.clamp(prev, next, Transition("ZOOM", 500))?.kind,
        )
        // An unknown kind falls back to dissolve instead of being stored.
        assertEquals(
            "DISSOLVE",
            TransitionWindow.clamp(prev, next, Transition("BOGUS", 500))?.kind,
        )
        // Two 300 ms clips can only support 150 ms, below the floor.
        val tiny = clip("c", 0L, 300L)
        val tinyNext = clip("d", 300L, 300L)
        assertNull(TransitionWindow.clamp(tiny, tinyNext, Transition("DISSOLVE", 500)))
    }

    @Test
    fun projectDurationUsesTheLongestTrackInEffectiveTime() {
        val video = Track(
            "v", TrackKind.VIDEO,
            listOf(
                clip("a", 0L, 4_000L),
                clip("b", 4_000L, 4_000L, Transition("DISSOLVE", 500)),
            ),
        )
        val text = Track("t", TrackKind.TEXT, listOf(clip("t1", 0L, 3_000L)))
        val project = Project(
            id = "p",
            name = "p",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(video, text),
        )
        assertEquals(7_500L, project.effectiveDurationMs())
        assertEquals(7_500L, project.videoTransitionLayout().endMs)
        assertTrue(project.videoTransitionAt(3_700L) != null)
        assertNull(project.videoTransitionAt(1_000L))    }
}
