package com.mymd.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthetic checks for the beat detector (EDITOR-SPEC §11, issue #20):
 * click tracks at known tempos and silence.
 */
class BeatDetectorTest {

    private val sampleRate = 44_100

    /** [bpm] click track made of 50 ms decaying 1 kHz clicks. */
    private fun clickTrack(bpm: Double, seconds: Double): FloatArray {
        val count = (seconds * sampleRate).toInt()
        val output = FloatArray(count)
        val clickSamples = (sampleRate * 0.050).toInt()
        val interval = 60.0 / bpm
        var startSec = 0.0
        while (startSec < seconds) {
            val start = (startSec * sampleRate).toInt()
            for (i in 0 until clickSamples) {
                val index = start + i
                if (index >= count) break
                val t = i.toDouble() / sampleRate
                output[index] = (0.9 * exp(-t * 70.0) * sin(2.0 * PI * 1_000.0 * t)).toFloat()
            }
            startSec += interval
        }
        return output
    }

    @Test
    fun detects120BpmClickTrack() {
        val result = BeatDetector.detect(clickTrack(120.0, 4.0), sampleRate)

        assertEquals(120.0, result.bpm, 1.0)
        assertTrue("confidence ${result.confidence}", result.confidence > 0.8f)
        assertTrue(result.beatsMs.size >= 7)
        // Every detected beat must sit within 20 ms of a 500 ms grid point.
        result.beatsMs.forEach { beat ->
            val nearest = (beat / 500.0).let { Math.round(it) * 500L }
            assertTrue("beat $beat vs $nearest", abs(beat - nearest) <= 20L)
        }
    }

    @Test
    fun detects90BpmClickTrack() {
        val result = BeatDetector.detect(clickTrack(90.0, 6.0), sampleRate)

        assertEquals(90.0, result.bpm, 2.0)
        assertTrue(result.beatsMs.size >= 7)
    }

    @Test
    fun silenceHasNoBeatsAndLowConfidence() {
        val result = BeatDetector.detect(FloatArray(sampleRate * 3), sampleRate)

        assertTrue("confidence ${result.confidence}", result.confidence < 0.3f)
        assertTrue(result.beatsMs.isEmpty())
    }
}
