package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import com.mymd.app.model.Keyframe
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.deleteClip
import com.mymd.app.model.durationMs
import com.mymd.app.model.duplicateClip
import com.mymd.app.model.endMs
import com.mymd.app.model.splitClipDetailed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure clip operations behind issue #3: split, ripple delete and duplicate. */
class TimelineEditTest {

    private fun videoClip(
        id: String,
        start: Long,
        inMs: Long = 0L,
        outMs: Long = 5_000L,
        speed: Float = 1f,
        keyframes: List<Keyframe> = emptyList(),
    ) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 10_000L,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        speed = speed,
        keyframes = keyframes,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p1",
        name = "剪辑",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = tracks.toList(),
    )

    @Test
    fun splitKeepsTotalDurationAndDistributesKeyframes() {
        val clip = videoClip(
            "a",
            start = 2_000L,
            inMs = 1_000L,
            outMs = 5_000L,
            keyframes = listOf(
                Keyframe(0L, "scale", 1f),
                Keyframe(1_500L, "scale", 1.2f),
                Keyframe(2_000L, "scale", 1.5f),
                Keyframe(3_500L, "scale", 0.8f),
            ),
        )
        val p = project(Track("v", TrackKind.VIDEO, listOf(clip)))
        val before = p.durationMs()

        val (next, rightId, dropped) = p.splitClipDetailed("a", atMs = 4_000L, newId = "b")

        assertEquals("b", rightId)
        assertEquals(0, dropped)
        // Total duration is unchanged: the halves tile the original span.
        assertEquals(before, next.durationMs())
        val (left, right) = next.tracks.single().clips
        assertEquals(3_000L, left.outMs)
        assertEquals(4_000L, right.timelineStartMs)
        // Keys at or before the split stay on the left; later ones shift by the
        // split offset (2_000 ms) on the right.
        assertEquals(listOf(0L, 1_500L), left.keyframes.map { it.atMs })
        assertEquals(listOf(0L, 1_500L), right.keyframes.map { it.atMs })
        assertEquals(listOf(1.5f, 0.8f), right.keyframes.map { it.value })
        // Everything else is inherited.
        assertEquals(clip.transform, right.transform)
        assertEquals(clip.volume, right.volume)
    }

    @Test
    fun splitRejectsWhenEitherSideIsUnder100Ms() {
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", start = 0L))))
        // Exactly at the start and 50 ms in are both too close.
        assertNull(p.splitClipDetailed("a", atMs = 0L, newId = "x").second)
        assertNull(p.splitClipDetailed("a", atMs = 50L, newId = "x").second)
        // 99 ms from the end is rejected too.
        assertNull(p.splitClipDetailed("a", atMs = 4_901L, newId = "x").second)
        // 100 ms on both sides is the shortest allowed split.
        assertNotNull(p.splitClipDetailed("a", atMs = 100L, newId = "x").second)
        assertNotNull(p.splitClipDetailed("a", atMs = 4_900L, newId = "x").second)
    }

    @Test
    fun splitKeepsTextAndStickerProperties() {
        val text = Clip(
            id = "t",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 6_000L,
            timelineStartMs = 0L,
            text = TextOverlay("标题"),
        )
        val p = project(Track("t", TrackKind.TEXT, listOf(text)))
        val (next, rightId) = p.splitClipDetailed("t", atMs = 3_000L, newId = "t2").let {
            it.first to it.second
        }
        assertEquals("t2", rightId)
        val (left, right) = next.tracks.single().clips
        assertEquals("标题", left.text?.text)
        assertEquals("标题", right.text?.text)
        // Source-less clips carry their window on in/out: both halves are
        // 3 s long on the timeline (left keeps the original in-point).
        assertEquals(3_000L, left.outMs)
        assertEquals(6_000L, right.outMs)
        assertEquals(3_000L, right.timelineStartMs)
        assertEquals(3_000L, left.durationMs())
        assertEquals(3_000L, right.durationMs())
    }

    @Test
    fun rippleDeleteShiftsOnlyFollowingClipsOnThatTrack() {
        val p = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    videoClip("a", start = 0L, outMs = 2_000L),
                    videoClip("b", start = 2_000L, outMs = 3_000L),
                    videoClip("c", start = 5_000L, outMs = 1_000L),
                ),
            ),
            Track(
                "t",
                TrackKind.TEXT,
                listOf(
                    Clip(
                        id = "txt",
                        sourcePath = "",
                        sourceDurationMs = 0L,
                        inMs = 0L,
                        outMs = 4_000L,
                        timelineStartMs = 2_000L,
                        text = TextOverlay("字幕"),
                    ),
                ),
            ),
        )

        val next = p.deleteClip("b", ripple = true)

        val clips = next.tracks.first().clips
        assertEquals(listOf("a", "c"), clips.map { it.id })
        assertEquals(0L, clips[0].timelineStartMs)
        // c followed b and slides left by b's 3 s duration.
        assertEquals(2_000L, clips[1].timelineStartMs)
        // Other tracks are untouched.
        val textClip = next.tracks[1].clips.single()
        assertEquals(2_000L, textClip.timelineStartMs)
    }

    @Test
    fun rippleOffLeavesGapAndNeverRemovesSourceFile() {
        val p = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    videoClip("a", start = 0L, outMs = 2_000L),
                    videoClip("b", start = 2_000L, outMs = 3_000L),
                    videoClip("c", start = 5_000L, outMs = 1_000L),
                ),
            ),
        )
        val next = p.deleteClip("b", ripple = false)
        val clips = next.tracks.single().clips
        assertEquals(listOf("a", "c"), clips.map { it.id })
        assertEquals(5_000L, clips[1].timelineStartMs)
        // Only the clip goes: the media path still exists in the project.
        assertEquals("/tmp/c.mp4", clips[1].sourcePath)
        assertTrue(next.tracks.single().clips.none { it.id == "b" })
    }

    @Test
    fun duplicateStartsRightAfterTheSourceClip() {
        val p = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    videoClip("a", start = 1_000L, outMs = 2_500L),
                    videoClip("b", start = 3_500L, outMs = 1_000L),
                ),
            ),
        )
        val (next, newId) = p.duplicateClip("a", newId = "a2")
        assertEquals("a2", newId)
        val clips = next.tracks.single().clips
        assertEquals(listOf("a", "a2", "b"), clips.map { it.id })
        val copy = clips[1]
        assertEquals(3_500L, copy.timelineStartMs)
        assertEquals(2_500L, copy.outMs)
        assertEquals(0L, copy.inMs)
        assertFalse(copy.id == clips[0].id)
        // Source clip untouched.
        assertEquals(1_000L, clips[0].timelineStartMs)
        assertEquals(2_500L, clips[0].outMs.coerceAtLeast(0L))
        assertEquals(clips[0].endMs(), copy.timelineStartMs)
    }

    @Test
    fun numericTrimParserAcceptsTheThreeFormats() {
        assertEquals(12_500L, parseTrimTimeMs("12.5"))
        assertEquals(12_500L, parseTrimTimeMs("0:12.5"))
        assertEquals(12_500L, parseTrimTimeMs("00:12.5"))
        assertEquals(72_500L, parseTrimTimeMs("1:12.5"))
        assertEquals(5_000L, parseTrimTimeMs("5"))
        assertEquals(123L, parseTrimTimeMs("0.123"))
    }

    @Test
    fun numericTrimParserRejectsGarbage() {
        listOf(
            "",
            " ",
            "abc",
            "12.",
            ".5",
            "-3",
            "1:2:3",
            "1:72",
            "1:60",
            "0:12.5x",
            "1,5",
            "１２",
        ).forEach { input ->
            assertNull("should reject '$input'", parseTrimTimeMs(input))
        }
    }

    @Test
    fun historyUndoRedoRoundTripsAndIsBounded() {
        val start = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", start = 0L))))
        val history = TimelineHistory(limit = 3)
        history.reset(start)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        var current = start
        repeat(5) { i ->
            val before = current
            current = current.updateTimeline(it1 = i + 1L)
            history.record(current, previous = before)
        }
        assertTrue(history.canUndo)
        // Undo three times hits the bounded horizon, then stops.
        repeat(3) { assertNotNull(history.undo()) }
        assertNull(history.undo())
        assertTrue(history.canRedo)
        assertNotNull(history.redo())
    }

    @Test
    fun trimClipToMovesTheEdgeAndRejectsTooShort() {
        val clip = videoClip("a", start = 1_000L, inMs = 1_000L, outMs = 5_000L)
        val left = trimClipTo(clip, TrimHandle.LEFT, 2_000L)
        assertEquals(2_000L, left.timelineStartMs)
        assertEquals(2_000L, left.inMs)
        // Under 100 ms on either side is refused, leaving the clip untouched.
        assertEquals(clip, trimClipTo(clip, TrimHandle.LEFT, clip.endMs() - 50L))
        assertEquals(clip, trimClipTo(clip, TrimHandle.LEFT, 4_999L))
        val right = trimClipTo(clip, TrimHandle.RIGHT, 3_500L)
        assertEquals(3_500L, right.outMs)
        // Cannot extend past the source duration.
        assertEquals(clip, trimClipTo(clip, TrimHandle.RIGHT, 30_000L))
    }

    /** Small helper: bumps a text clip's out point, a stand-in for any edit. */
    private fun Project.updateTimeline(it1: Long): Project = copy(
        tracks = tracks.map { track ->
            track.copy(clips = track.clips.map { clip -> clip.copy(outMs = it1 * 1_000L) })
        },
    )
}
