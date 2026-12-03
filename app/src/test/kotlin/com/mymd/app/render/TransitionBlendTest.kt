package com.mymd.app.render

import com.mymd.app.model.Clip
import com.mymd.app.model.Transition
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Preview blend curves (issue #16); pure math, no GL. */
class TransitionBlendTest {

    private fun overlap(kind: String, durationMs: Int = 1_000): com.mymd.app.model.TransitionOverlap {
        val prev = Clip(
            id = "a", sourcePath = "/a.mp4", sourceDurationMs = 10_000L,
            inMs = 0L, outMs = 5_000L, timelineStartMs = 0L,
        )
        val next = Clip(
            id = "b", sourcePath = "/b.mp4", sourceDurationMs = 10_000L,
            inMs = 0L, outMs = 5_000L, timelineStartMs = 5_000L,
            transitionIn = Transition(kind, durationMs),
        )
        return TransitionWindow.overlapFor(prev, next, next.transitionIn)!!
    }

    @Test
    fun dissolveCrossFadesAlpha() {
        val window = overlap(TransitionKind.DISSOLVE)
        val start = TransitionBlend.frameAt(window, window.startMs)
        val mid = TransitionBlend.frameAt(window, (window.startMs + window.endMs) / 2)
        val end = TransitionBlend.frameAt(window, window.endMs)
        assertEquals(0f, start.incomingAlpha, 0.0001f)
        assertEquals(1f, start.outgoingAlpha, 0.0001f)
        assertEquals(0.5f, mid.incomingAlpha, 0.0001f)
        assertEquals(1f, mid.outgoingAlpha, 0.0001f)
        assertEquals(1f, end.incomingAlpha, 0.0001f)
    }

    @Test
    fun fadeHitsBlackAtTheMidpoint() {
        val window = overlap(TransitionKind.FADE)
        val mid = TransitionBlend.frameAt(window, (window.startMs + window.endMs) / 2)
        // Both pictures stay opaque; an opaque black overlay reaches full
        // strength at the midpoint.
        assertEquals(1f, mid.outgoingAlpha, 0.0001f)
        assertEquals(1f, mid.incomingAlpha, 0.0001f)
        assertEquals(1f, mid.blackAlpha, 0.0001f)
        assertTrue(mid.isFade)
        val quarter = TransitionBlend.frameAt(
            window,
            window.startMs + window.durationMs / 4,
        )
        assertEquals(0.5f, quarter.blackAlpha, 0.0001f)
        assertEquals(0f, startBlack(window), 0.0001f)
    }

    private fun startBlack(window: com.mymd.app.model.TransitionOverlap): Float =
        TransitionBlend.frameAt(window, window.startMs).blackAlpha

    @Test
    fun slideMovesBothPicturesInTheSameDirection() {
        val window = overlap(TransitionKind.SLIDE_LEFT)
        val start = TransitionBlend.frameAt(window, window.startMs)
        // SLIDE_LEFT: content moves left, so the incoming picture enters from
        // the right (+1) and the outgoing one leaves to the left (-1).
        assertEquals(1f, start.incomingOffsetX, 0.0001f)
        assertEquals(0f, start.outgoingOffsetX, 0.0001f)
        assertEquals(1f, start.incomingAlpha, 0.0001f)
        assertEquals(1f, start.outgoingAlpha, 0.0001f)
        val end = TransitionBlend.frameAt(window, window.endMs)
        assertEquals(0f, end.incomingOffsetX, 0.0001f)
        assertEquals(-1f, end.outgoingOffsetX, 0.0001f)

        val down = TransitionBlend.frameAt(
            overlap(TransitionKind.SLIDE_DOWN),
            window.startMs,
        )
        assertEquals(1f, down.incomingOffsetY, 0.0001f)
        assertEquals(0f, down.incomingOffsetX, 0.0001f)
    }

    @Test
    fun zoomRampsScaleAndAlpha() {
        val window = overlap(TransitionKind.ZOOM)
        val start = TransitionBlend.frameAt(window, window.startMs)
        val end = TransitionBlend.frameAt(window, window.endMs)
        assertEquals(1f, start.outgoingScale, 0.0001f)
        assertEquals(1.15f, start.incomingScale, 0.0001f)
        assertEquals(1.35f, end.outgoingScale, 0.0001f)
        assertEquals(1f, end.incomingScale, 0.0001f)
        assertEquals(0f, end.outgoingAlpha, 0.0001f)
    }

    @Test
    fun fallbackOpacityIsTheDissolveCurve() {
        val window = overlap(TransitionKind.SLIDE_UP)
        assertEquals(0f, TransitionBlend.fallbackOpacity(window, window.startMs), 0.0001f)
        assertEquals(
            0.5f,
            TransitionBlend.fallbackOpacity(window, (window.startMs + window.endMs) / 2),
            0.0001f,
        )
    }
}
