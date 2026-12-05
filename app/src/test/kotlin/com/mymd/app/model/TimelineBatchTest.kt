package com.mymd.app.model

import com.mymd.app.ui.editor.TimelineHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure batch operations behind issue #46: multi-select edit actions. */
class TimelineBatchTest {

    private fun clip(
        id: String,
        start: Long,
        duration: Long = 4_000L,
        muted: Boolean = false,
        speed: Float = 1f,
    ) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 20_000L,
        inMs = 0L,
        outMs = duration,
        timelineStartMs = start,
        speed = speed,
        muted = muted,
    )

    private fun project(vararg clips: Clip) = Project(
        id = "p1",
        name = "批量",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = listOf(Track("v1", TrackKind.VIDEO, clips.toList())),
    )

    private fun ids(project: Project): Set<String> =
        project.tracks.flatMap { it.clips }.map { it.id }.toSet()

    private fun track(project: Project): Track = project.tracks.single()

    @Test
    fun batchDeleteRemovesOnlyTheSelection() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L), clip("d", 12_000L))
        val next = start.batchDelete(setOf("a", "c", "missing"))

        assertEquals(setOf("b", "d"), ids(next))
        // Without ripple the survivors keep their original positions.
        assertEquals(listOf(4_000L, 12_000L), track(next).clips.map { it.timelineStartMs })
        assertEquals(start, start.batchDelete(emptySet()))
    }

    @Test
    fun batchDeleteWithRippleClosesEveryGap() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L))
        val next = start.batchDelete(setOf("a", "b"), ripple = true)
        // b slid left after a was removed, then c slid left by b's length.
        assertEquals(listOf("c"), track(next).clips.map { it.id })
        assertEquals(0L, track(next).clips.single().timelineStartMs)
    }

    @Test
    fun batchDuplicateCopiesEverySelectedClipWithoutOverlap() {
        val start = project(clip("a", 0L), clip("b", 4_000L))
        var counter = 0
        val next = start.batchDuplicate(setOf("a", "b")) { "copy${++counter}" }

        assertEquals(4, track(next).clips.size)
        assertTrue(ids(next).containsAll(setOf("a", "b", "copy1", "copy2")))
        val sorted = track(next).clips.sortedBy { it.timelineStartMs }
        sorted.zipWithNext().forEach { (prev, incoming) ->
            assertTrue("clips must not overlap", incoming.timelineStartMs >= prev.endMs())
        }
    }

    @Test
    fun batchMuteOnlyTouchesSelectedClips() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L))
        val muted = start.batchSetMuted(setOf("a", "c"), true)
        assertEquals(listOf(true, false, true), track(muted).clips.map { it.muted })

        val unmuted = muted.batchSetMuted(setOf("a"), false)
        assertEquals(listOf(false, false, true), track(unmuted).clips.map { it.muted })
        // A clip outside the batch keeps its mute state.
        assertEquals(
            listOf(true, false, true),
            track(muted.batchSetMuted(setOf("a"), true)).clips.map { it.muted },
        )
    }

    @Test
    fun batchSpeedUsesOneClampedValueAndKeepsTimelinePacked() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L))
        val next = start.batchSetSpeed(setOf("a", "b"), 2f)
        assertEquals(listOf(2f, 2f, 1f), track(next).clips.map { it.speed })
        // a and b halve to 2 s. reflow only resolves overlaps, so c keeps its
        // original start instead of being pulled left across a gap.
        assertEquals(listOf(0L, 4_000L, 8_000L), track(next).clips
            .sortedBy { it.timelineStartMs }
            .map { it.timelineStartMs })

        val clamped = start.batchSetSpeed(setOf("a"), 10f)
        assertEquals(MAX_CLIP_SPEED, track(clamped).clips.first { it.id == "a" }.speed)
    }

    @Test
    fun batchTransitionsOnlyApplyToSelectedAdjacentPairs() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L), clip("d", 12_000L))
        // a+b touch and are both selected; d is selected but its neighbour c is
        // not, so only one join qualifies.
        val pairs = start.selectedAdjacentPairs(setOf("a", "b", "d"))
        assertEquals(1, pairs.size)
        assertEquals("a" to "b", pairs.single().first.id to pairs.single().second.id)

        val next = start.batchAddTransitions(setOf("a", "b", "d"))
        assertNotNull(next.tracks.single().clips.first { it.id == "b" }.transitionIn)
        assertNull(next.tracks.single().clips.first { it.id == "d" }.transitionIn)
        // A gap breaks adjacency too.
        assertEquals(start, start.batchAddTransitions(setOf("a", "c")))
    }

    @Test
    fun moveClipsByShiftsTheWholeSelectionAndClampsAtZero() {
        val start = project(clip("a", 1_000L), clip("b", 5_000L), clip("c", 9_000L))
        val moved = start.moveClipsBy(setOf("a", "b"), 2_500L)
        assertEquals(listOf(3_500L, 7_500L, 9_000L), track(moved).clips.map { it.timelineStartMs })

        val clamped = start.moveClipsBy(setOf("a", "b"), -9_000L)
        // a stops at 0 and b keeps the same 1 000 ms gap as before.
        assertEquals(listOf(0L, 4_000L, 9_000L), track(clamped).clips.map { it.timelineStartMs })
    }

    @Test
    fun everyBatchIsExactlyOneUndoEntry() {
        val start = project(clip("a", 0L), clip("b", 4_000L), clip("c", 8_000L))
        val ids = setOf("a", "b")
        val copies = java.util.concurrent.atomic.AtomicInteger()
        val operations: List<Pair<String, (Project) -> Project>> = listOf(
            "delete" to { p -> p.batchDelete(ids) },
            "duplicate" to { p -> p.batchDuplicate(ids) { "copy${copies.incrementAndGet()}" } },
            "mute" to { p -> p.batchSetMuted(ids, true) },
            "speed" to { p -> p.batchSetSpeed(ids, 1.5f) },
            "transition" to { p -> p.batchAddTransitions(ids) },
            "move" to { p -> p.moveClipsBy(ids, 1_000L) },
        )
        operations.forEach { (name, operation) ->
            val history = TimelineHistory(limit = 10)
            history.reset(start)
            val after = operation(start)
            assertFalse("$name should change the project", after == start)
            // The editor records the finished batch against its pre-batch
            // baseline exactly once, as `commitEdit` does.
            history.record(after, previous = start)
            assertEquals("$name must undo in one step", TimelineJson.encode(start), TimelineJson.encode(history.undo()!!))
            assertFalse("$name must not leave an older entry behind", history.canUndo)
            assertTrue("$name must be redoable", history.canRedo)
        }
    }
}
