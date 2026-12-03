package com.mymd.app.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Preview audio-drift and decoder-fallback rules (issue #12a).
 */
class PreviewSyncTest {

    // ---- audio drift ---------------------------------------------------------

    @Test
    fun driftInsideThresholdNeverSeeks() {
        val guard = AudioDriftGuard()
        repeat(5) { assertFalse(guard.observe(120L)) }
        repeat(5) { assertFalse(guard.observe(-120L)) }
        repeat(5) { assertFalse(guard.observe(0L)) }
    }

    @Test
    fun twoConsecutiveDriftsAskForReseek() {
        val guard = AudioDriftGuard()
        assertFalse(guard.observe(121L))
        assertTrue(guard.observe(200L))
        // The request clears the run, so one more drift does not seek again.
        assertFalse(guard.observe(400L))
        assertTrue(guard.observe(400L))
    }

    @Test
    fun anInThresholdSampleResetsTheRun() {
        val guard = AudioDriftGuard()
        assertFalse(guard.observe(300L))
        assertFalse(guard.observe(10L))
        assertFalse(guard.observe(300L))
        assertTrue(guard.observe(-300L))
    }

    @Test
    fun driftInBothDirectionsCounts() {
        val guard = AudioDriftGuard()
        assertFalse(guard.observe(150L))
        assertTrue(guard.observe(-150L))
    }

    @Test
    fun resetDropsPendingDrift() {
        val guard = AudioDriftGuard()
        assertFalse(guard.observe(500L))
        guard.reset()
        assertFalse(guard.observe(500L))
        assertTrue(guard.observe(500L))
    }

    // ---- decoder fallback ----------------------------------------------------

    @Test
    fun noTracksMeansNoDecodersAndNoFallback() {
        assertFalse(DecoderFallback.shouldFallBack(failedDecoders = 0, decoderTracks = 0))
        assertFalse(DecoderFallback.shouldFallBack(failedDecoders = 2, decoderTracks = 0))
    }

    @Test
    fun oneFailedTrackOfTwoStillLeavesAPicture() {
        assertFalse(DecoderFallback.shouldFallBack(failedDecoders = 1, decoderTracks = 2))
        assertTrue(DecoderFallback.shouldFallBack(failedDecoders = 2, decoderTracks = 2))
    }

    @Test
    fun aSingleDecoderTrackFallsBackWhenItFails() {
        assertFalse(DecoderFallback.shouldFallBack(failedDecoders = 0, decoderTracks = 1))
        assertTrue(DecoderFallback.shouldFallBack(failedDecoders = 1, decoderTracks = 1))
    }

    @Test
    fun failureLimitIsTwo() {
        assertTrue(DecoderFallback.FAILURE_LIMIT == RenderTimeline.MAX_VIDEO_DECODERS)
    }
}
