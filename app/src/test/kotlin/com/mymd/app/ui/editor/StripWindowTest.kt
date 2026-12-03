package com.mymd.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StripWindowTest {

    @Test
    fun visibleRangeFollowsOffsetAndZoom() {
        // 80 px/s, 800 px wide → 10 s visible after the 5 s offset.
        val window = StripWindowMath.visible(
            offsetSec = 5f,
            pxPerSec = 80f,
            widthPx = 800f,
            durationMs = 30_000L,
        )
        assertEquals(5_000L, window.startMs)
        assertEquals(15_000L, window.endMs)
    }

    @Test
    fun visibleRangeIsClampedToTheProjectDuration() {
        val window = StripWindowMath.visible(
            offsetSec = 25f,
            pxPerSec = 80f,
            widthPx = 800f,
            durationMs = 30_000L,
        )
        assertEquals(25_000L, window.startMs)
        assertEquals(30_000L, window.endMs)
    }

    @Test
    fun zeroZoomProducesAnEmptyWindow() {
        val window = StripWindowMath.visible(2f, 0f, 800f, 30_000L)
        assertEquals(0L, window.startMs)
        assertEquals(0L, window.endMs)
    }

    @Test
    fun intersectionIsHalfOpenSoTouchingClipsAreNotDrawn() {
        val window = StripWindow(10_000L, 20_000L)
        assertTrue(window.intersects(9_000L, 11_000L))
        assertTrue(window.intersects(19_000L, 25_000L))
        assertFalse(window.intersects(0L, 10_000L))
        assertFalse(window.intersects(20_000L, 30_000L))
    }

    @Test
    fun firstVisibleIndexIncludesTheClipStartingBeforeTheWindow() {
        val starts = longArrayOf(0L, 10_000L, 20_000L, 30_000L)
        val ends = longArrayOf(9_000L, 15_000L, 25_000L, 35_000L)
        // The clip at 0 still covers a window starting at 5 s.
        assertEquals(0, StripWindowMath.firstVisibleIndex(starts, ends, StripWindow(5_000L, 12_000L)))
        assertEquals(1, StripWindowMath.firstVisibleIndex(starts, ends, StripWindow(10_500L, 16_000L)))
        assertEquals(2, StripWindowMath.firstVisibleIndex(starts, ends, StripWindow(16_000L, 25_000L)))
        assertEquals(4, StripWindowMath.firstVisibleIndex(starts, ends, StripWindow(40_000L, 45_000L)))
    }

    @Test
    fun visibleRangeCoversLongClipsThatBeginLeftOfTheViewport() {
        val starts = longArrayOf(0L, 10_000L, 20_000L)
        val ends = longArrayOf(30_000L, 15_000L, 25_000L)
        // Coarse candidate range; the draw loop still tests each exact overlap.
        assertEquals(0 until 3, StripWindowMath.visibleRange(starts, ends, StripWindow(12_000L, 22_000L)))
        assertTrue(StripWindowMath.visibleRange(starts, ends, StripWindow(40_000L, 45_000L)).isEmpty())
    }

    @Test
    fun lowerBoundFindsTheInsertionPoint() {
        val starts = longArrayOf(0L, 10L, 20L, 20L, 30L)
        assertEquals(0, StripWindowMath.lowerBound(starts, -1L))
        assertEquals(1, StripWindowMath.lowerBound(starts, 10L))
        assertEquals(2, StripWindowMath.lowerBound(starts, 15L))
        assertEquals(2, StripWindowMath.lowerBound(starts, 20L))
        assertEquals(5, StripWindowMath.lowerBound(starts, 31L))
    }

    @Test
    fun itemFilteringKeepsOnlyTheVisibleWindow() {
        val clips = listOf(0L to 5_000L, 9_000L to 12_000L, 19_000L to 30_000L)
        val visible = StripWindowMath.itemsInWindow(
            clips,
            startMs = { it.first },
            endMs = { it.second },
            window = StripWindow(10_000L, 20_000L),
        )
        assertEquals(listOf(9_000L to 12_000L, 19_000L to 30_000L), visible)
    }
}
