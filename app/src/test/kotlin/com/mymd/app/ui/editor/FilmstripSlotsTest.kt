package com.mymd.app.ui.editor

import com.mymd.app.model.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmstripSlotsTest {

    private fun clip(inMs: Long, outMs: Long) = Clip(
        id = "clip-1",
        sourcePath = "/tmp/a.mp4",
        sourceDurationMs = outMs,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = 0L,
    )

    @Test
    fun slotCountIsOnePerSixtyFourDpRoundedUp() {
        assertEquals(1, FilmstripSlots.slotCount(0.1f, 64f))
        assertEquals(1, FilmstripSlots.slotCount(64f, 64f))
        assertEquals(2, FilmstripSlots.slotCount(65f, 64f))
        assertEquals(5, FilmstripSlots.slotCount(320f, 64f))
        assertEquals(0, FilmstripSlots.slotCount(0f, 64f))
        assertEquals(0, FilmstripSlots.slotCount(120f, 0f))
    }

    @Test
    fun framesAreSampledEvenlyInsideTheTrimmedRange() {
        val c = clip(inMs = 1_000L, outMs = 5_000L)
        assertEquals(1_500L, FilmstripSlots.frameTimeMs(c, 0, 4))
        assertEquals(2_500L, FilmstripSlots.frameTimeMs(c, 1, 4))
        assertEquals(3_500L, FilmstripSlots.frameTimeMs(c, 2, 4))
        assertEquals(4_500L, FilmstripSlots.frameTimeMs(c, 3, 4))
    }

    @Test
    fun framesNeverLeaveTheTrimmedRange() {
        val c = clip(inMs = 2_500L, outMs = 2_600L)
        for (index in -3..12) {
            val at = FilmstripSlots.frameTimeMs(c, index, 3)
            assertTrue("frame $index out of range: $at", at in 2_500L..2_600L)
        }
    }

    @Test
    fun cacheKeysReuseAFrameInsideTheSameBucket() {
        assertEquals(
            FilmstripSlots.cacheKey("clip-1", 1_001L),
            FilmstripSlots.cacheKey("clip-1", 1_499L),
        )
        assertTrue(
            FilmstripSlots.cacheKey("clip-1", 1_501L) !=
                FilmstripSlots.cacheKey("clip-1", 1_499L),
        )
    }

    @Test
    fun fileNamesAreClipAndBucketOnly() {
        assertEquals("___clip-1-1000.jpg", FilmstripSlots.fileName("../clip-1", 1_250L))
        assertEquals("a_b-0.jpg", FilmstripSlots.fileName("a/b", 0L))
        assertTrue(!FilmstripSlots.fileName("a/b", 0L).contains("/"))
    }
}
