package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioMixTest {

    private fun clip(
        id: String = "a",
        start: Long = 1_000L,
        inMs: Long = 0L,
        outMs: Long = 4_000L,
        volume: Float = 1f,
        muted: Boolean = false,
        fadeInMs: Int = 0,
        fadeOutMs: Int = 0,
    ) = Clip(
        id = id,
        sourcePath = "/audio/$id.m4a",
        sourceDurationMs = 10_000L,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        volume = volume,
        muted = muted,
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p",
        name = "音频测试",
        createdAt = 1L,
        updatedAt = 2L,
        tracks = tracks.toList(),
    )

    @Test
    fun fadeInRampsFromZeroAndFadeOutRampsBackToZero() {
        val c = clip(volume = 0.8f, fadeInMs = 1_000, fadeOutMs = 1_000)

        assertEquals(0f, AudioMix.clipGainAt(c, 1_000L, true), 0.0001f)
        assertEquals(0.4f, AudioMix.clipGainAt(c, 1_500L, true), 0.0001f)
        assertEquals(0.8f, AudioMix.clipGainAt(c, 2_500L, true), 0.0001f)
        assertEquals(0.4f, AudioMix.clipGainAt(c, 4_500L, true), 0.0001f)
        assertEquals(0f, AudioMix.clipGainAt(c, 4_999L, true), 0.001f)
        // Half-open range: the end position belongs to nothing.
        assertEquals(0f, AudioMix.clipGainAt(c, 5_000L, true), 0f)
        assertEquals(0f, AudioMix.clipGainAt(c, 999L, true), 0f)
    }

    @Test
    fun volumeAboveFullScaleIsKept() {
        val c = clip(volume = 1.5f)
        assertEquals(1.5f, AudioMix.clipGainAt(c, 2_000L, true), 0.0001f)
    }

    @Test
    fun mutedOriginalAudioSilencesVideoClips() {
        val c = clip(volume = 1f)
        assertEquals(0f, AudioMix.clipGainAt(c, 2_000L, originalAudio = false), 0f)
    }

    @Test
    fun clipMuteWinsOverItsVolume() {
        val c = clip(volume = 1.4f, muted = true)
        assertEquals(0f, AudioMix.clipGainAt(c, 2_000L, true), 0f)
    }

    @Test
    fun peakWarningFiresOnlyAboveFullScale() {
        assertTrue(AudioMix.peakWarning(listOf(1f, 1f, 1f)))
        assertTrue(AudioMix.peakWarning(listOf(0.8f, 0.4f)))
        assertFalse(AudioMix.peakWarning(listOf(0.8f, 0.2f)))
        assertFalse(AudioMix.peakWarning(listOf(0f, 0f)))
    }

    @Test
    fun mixChainOrdersVolumeFadeDelayMixAndLimiter() {
        val graph = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "0:a",
                    startMs = 500L,
                    durationMs = 2_000L,
                    volume = 1.2f,
                    fadeInMs = 500,
                    fadeOutMs = 500,
                ),
                AudioMix.Input(label = "1:a", startMs = 0L, durationMs = 1_000L),
                AudioMix.Input(label = "acat", timed = true),
            ),
        )

        val volumeAt = graph.indexOf("volume=")
        val fadeAt = graph.indexOf("afade=t=in")
        val fadeOutAt = graph.indexOf("afade=t=out")
        val delayAt = graph.indexOf("adelay=500|500")
        val mixAt = graph.indexOf("amix=inputs=3:normalize=0")
        val limitAt = graph.indexOf("alimiter=limit=0.89:level=false")
        assertTrue(volumeAt in 0 until fadeAt)
        assertTrue(fadeAt in 0 until fadeOutAt)
        assertTrue(fadeOutAt in 0 until delayAt)
        assertTrue(delayAt in 0 until mixAt)
        assertTrue(mixAt in 0 until limitAt)
        assertTrue(graph.trimEnd(';').endsWith("[aout]"))
        // The already-timed concat bed must not be delayed a second time.
        assertTrue(graph.contains("[acat]volume=1[am2]"))
    }

    @Test
    fun deviceChainUsesMillisecondDelaySecondsAndTransparentLimiter() {
        // Values verified against a real export (issue #19b): adelay takes
        // milliseconds, afade takes seconds, and alimiter must not auto-level
        // a quiet mix upward.
        val graph = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "1:a",
                    startMs = 1_000L,
                    durationMs = 4_000L,
                    volume = 0.8f,
                    fadeInMs = 500,
                ),
            ),
        )
        assertTrue(graph.contains("volume=0.8,afade=t=in:st=0:d=0.500"))
        assertTrue(graph.contains("adelay=1000|1000"))
        assertTrue(graph.contains("alimiter=limit=0.89:level=false"))
        // Only one gain stage per source: the clip volume appears once.
        assertEquals(1, Regex("volume=").findAll(graph).count())
    }

    @Test
    fun threeTrackSumWarningMatchesTrackVolumes() {
        val p = project(
            Track(
                "a1", TrackKind.AUDIO,
                listOf(clip("a", start = 0L, volume = 0.7f)),
            ),
            Track(
                "a2", TrackKind.AUDIO,
                listOf(clip("b", start = 0L, volume = 0.6f)),
            ),
            Track(
                "a3", TrackKind.AUDIO,
                listOf(clip("c", start = 0L, volume = 0.4f)),
            ),
        )
        val gains = p.tracks.flatMap { it.clips }
            .map { AudioMix.clipGainAt(it, 1_000L, originalAudio = true) }
        assertTrue(AudioMix.peakWarning(gains))
    }
}
