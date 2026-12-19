package com.mymd.app.debug

import com.mymd.app.model.TrackKind
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.endMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StressProjectFactoryTest {

    @Test
    fun buildProduces105ClipsAcrossFourLayers() {
        val project = StressProjectFactory.build(
            sourcePath = "/tmp/stress_1080p.mp4",
            sourceDurationMs = 30_000L,
            now = 1L,
        )
        val clips = project.tracks.sumOf { it.clips.size }
        assertEquals(105, clips)
        assertEquals(60, project.tracks.first { it.id == "t1" }.clips.size)
        assertEquals(20, project.tracks.first { it.id == "t0" }.clips.size)
        assertEquals(15, project.tracks.first { it.id == "t2" }.clips.size)
        assertEquals(10, project.tracks.first { it.id == "t3" }.clips.size)
        assertEquals(1_800_000L, project.effectiveDurationMs())
    }

    @Test
    fun allFourLayersOverlapAtTheBenchmarkPlayhead() {
        val project = StressProjectFactory.build(
            sourcePath = "/tmp/stress_1080p.mp4",
            sourceDurationMs = 30_000L,
            now = 1L,
        )
        val at = StressProjectFactory.FOUR_LAYER_PLAYHEAD_MS
        val videoLayers = project.tracks.count { track ->
            track.kind == TrackKind.VIDEO &&
                track.clips.any { at >= it.timelineStartMs && at < it.endMs() }
        }
        val text = project.tracks.first { it.kind == TrackKind.TEXT }
            .clips.any { at >= it.timelineStartMs && at < it.endMs() }
        val sticker = project.tracks.first { it.kind == TrackKind.STICKER }
            .clips.any { at >= it.timelineStartMs && at < it.endMs() }
        assertEquals(2, videoLayers)
        assertTrue(text)
        assertTrue(sticker)
        assertEquals(StressProjectFactory.FOUR_LAYER_PLAYHEAD_MS, project.playheadMs)
    }
}
