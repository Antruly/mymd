package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #23b: the export space rule, the undo filter and the re-link ranking
 * all live in pure code so they are covered without an emulator.
 */
class EditorChecksTest {

    private fun project(
        playheadMs: Long = 0L,
        zoom: Float = 120f,
        ratio: Float = 0.45f,
    ) = Project(
        id = "p",
        name = "工程",
        createdAt = 0L,
        updatedAt = 0L,
        playheadMs = playheadMs,
        zoomPxPerSec = zoom,
        previewRatio = ratio,
        tracks = listOf(
            Track(
                id = "t",
                kind = TrackKind.VIDEO,
                clips = listOf(
                    Clip(
                        id = "c",
                        sourcePath = "/tmp/a.mp4",
                        sourceDurationMs = 5_000L,
                        inMs = 0L,
                        outMs = 5_000L,
                        timelineStartMs = 0L,
                    ),
                ),
            ),
        ),
    )

    @Test
    fun spaceRequirementIsEstimatePlusHalf() {
        assertEquals(0L, EditorChecks.requiredBytes(0L))
        assertEquals(1_500L, EditorChecks.requiredBytes(1_000L))
        assertEquals(3_000_000L, EditorChecks.requiredBytes(2_000_000L))
    }

    @Test
    fun spaceBlocksOnlyBelowOneAndAHalfTimes() {
        val estimate = 100_000_000L // 100 MB
        // Exactly 1.5× still fits; one byte less does not.
        assertFalse(EditorChecks.isSpaceBlocked(150_000_000L, estimate))
        assertTrue(EditorChecks.isSpaceBlocked(149_999_999L, estimate))
        // An unknown estimate never blocks, even with no free space.
        assertFalse(EditorChecks.isSpaceBlocked(0L, 0L))
    }

    @Test
    fun spaceMessageRoundsUpToWholeMb() {
        // 3 MB estimate -> 4.5 MB required -> 5 MB shown.
        assertEquals(
            "存储空间不足，需要约 5 MB",
            EditorChecks.spaceMessage(3L * 1024L * 1024L),
        )
    }

    @Test
    fun playheadScrubZoomAndRatioAreNotUndoable() {
        val base = project()
        assertFalse(EditorChecks.isUndoableChange(base, base.copy(playheadMs = 4_000L)))
        assertFalse(EditorChecks.isUndoableChange(base, base.copy(zoomPxPerSec = 640f)))
        assertFalse(EditorChecks.isUndoableChange(base, base.copy(previewRatio = 0.6f)))
        // A real document edit still counts.
        assertTrue(
            EditorChecks.isUndoableChange(
                base,
                base.copy(
                    tracks = listOf(
                        base.tracks.first().copy(
                            muted = true,
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun relinkRankingPrefersSimilarNamesAndMatchingExtension() {
        val missing = "/old/假期-视频.mp4"
        val ranked = EditorChecks.rankRelinkCandidates(
            missing,
            listOf(
                "/media/unrelated.mkv",
                "/media/假期-视频.mkv",
                "/media/假期-视频.mp4",
            ),
        )
        // Same name + same extension wins; the matching name beats the stranger.
        assertEquals("/media/假期-视频.mp4", ranked[0])
        assertEquals("/media/假期-视频.mkv", ranked[1])
        assertEquals("/media/unrelated.mkv", ranked[2])
    }

    @Test
    fun similarityIsBoundedAndSymmetricEnough() {
        val same = EditorChecks.nameSimilarity("/a/clip.mp4", "/b/clip.mp4")
        val different = EditorChecks.nameSimilarity("/a/clip.mp4", "/b/zzzzzzz.mp4")
        assertTrue(same in 0f..1.15f)
        assertTrue(different in 0f..1.15f)
        assertTrue(same > different)
    }
}
