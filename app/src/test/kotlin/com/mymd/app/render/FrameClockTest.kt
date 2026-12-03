package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clock behaviour the GL preview relies on (issue #9): wall-clock-anchored
 * playback, pause/seek semantics, looping and late-frame detection. All times
 * are injected so the test never sleeps.
 */
class FrameClockTest {

    private fun clock(durationMs: Long) = FrameClock(durationMs = { durationMs })

    @Test
    fun playAnchorsToWallClock() {
        val clock = clock(1_000L)
        clock.play(nowNs = 0L)
        assertEquals(500L, clock.advance(nowNs = 500_000_000L))
        // A late frame skips ahead instead of accumulating deltas.
        assertEquals(900L, clock.advance(nowNs = 900_000_000L))
        assertTrue(clock.playing)
    }

    @Test
    fun pauseFreezesPosition() {
        val clock = clock(1_000L)
        clock.play(nowNs = 0L)
        clock.pause(nowNs = 400_000_000L)
        assertEquals(400L, clock.positionMs)
        assertEquals(400L, clock.advance(nowNs = 5_000_000_000L))
        assertFalse(clock.playing)
    }

    @Test
    fun seekClampsAndIsDrawnOnceWhilePaused() {
        val clock = clock(1_000L)
        clock.seekTo(5_000L, nowNs = 0L)
        assertEquals(1_000L, clock.positionMs)
        clock.seekTo(-20L, nowNs = 0L)
        assertEquals(0L, clock.positionMs)

        clock.seekTo(500L, nowNs = 0L)
        val tick = clock.tick(nowNs = 10_000_000L)
        assertEquals(500L, tick!!.positionMs)
        assertEquals(1L, tick.frameIndex)
        // Nothing changed: no redundant draw while paused.
        assertNull(clock.tick(nowNs = 20_000_000L))
    }

    @Test
    fun loopWrapsToStart() {
        val clock = clock(1_000L)
        clock.loop = true
        clock.play(nowNs = 0L)
        assertEquals(200L, clock.advance(nowNs = 1_200_000_000L))
        // Re-anchored at the wrap, so the extra 200 ms is preserved.
        assertEquals(500L, clock.advance(nowNs = 1_500_000_000L))
    }

    @Test
    fun endWithoutLoopStops() {
        var playingSeen: Boolean? = null
        val clock = clock(1_000L)
        clock.loop = false
        clock.onPlayingChanged = { playingSeen = it }
        clock.play(nowNs = 0L)
        assertEquals(1_000L, clock.advance(nowNs = 1_500_000_000L))
        assertFalse(clock.playing)
        assertEquals(false, playingSeen)
    }

    @Test
    fun playAtEndRestartsFromZero() {
        val clock = clock(1_000L)
        clock.loop = false
        clock.seekTo(1_000L)
        clock.play(nowNs = 0L)
        assertEquals(0L, clock.positionMs)
        assertEquals(100L, clock.advance(nowNs = 100_000_000L))
    }

    @Test
    fun lateFramesAreCountedAsDropped() {
        val clock = clock(10_000L)
        clock.play(nowNs = 0L)
        clock.advance(nowNs = 16_000_000L)
        assertEquals(0L, clock.droppedFrames)
        clock.advance(nowNs = 200_000_000L)
        assertTrue(clock.droppedFrames > 0L)
    }

    @Test
    fun frameIndexAdvancesPerTick() {
        val clock = clock(1_000L)
        clock.play(nowNs = 0L)
        repeat(3) { i -> clock.tick(nowNs = i * 16_000_000L) }
        assertEquals(3L, clock.frameIndex)
    }
}
