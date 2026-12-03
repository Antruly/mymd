package com.mymd.app.edit

import com.mymd.app.model.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ExportSettingsTest {

    private fun project(width: Int = 1080, height: Int = 1920, fps: Int = 30) = Project(
        id = "p",
        name = "测试",
        createdAt = 1L,
        updatedAt = 2L,
        width = width,
        height = height,
        fps = fps,
    )

    @Test
    fun p1080OnPortraitProjectKeepsShortSideAndAspect() {
        val (width, height) = ExportSettings(resolution = ExportResolution.P1080)
            .targetSize(1440, 2560)

        assertEquals(1080, width)
        assertEquals(1920, height)
        assertEquals(9.0 / 16.0, width.toDouble() / height, 0.001)
    }

    @Test
    fun p1080OnLandscapeProjectKeepsTheShortSideAt1080() {
        val (width, height) = ExportSettings(resolution = ExportResolution.P1080)
            .targetSize(3840, 2160)

        assertEquals(1920, width)
        assertEquals(1080, height)
    }

    @Test
    fun p720HalvesTheLongSideOfA1440x2560Project() {
        val (width, height) = ExportSettings(resolution = ExportResolution.P720)
            .targetSize(1440, 2560)

        assertEquals(720, width)
        assertEquals(1280, height)
        assertEquals(2560 / 2, height)
    }

    @Test
    fun p480KeepsEvenDimensions() {
        val (width, height) = ExportSettings(resolution = ExportResolution.P480)
            .targetSize(1080, 1920)

        assertEquals(480, width)
        assertEquals(0, height % 2)
        assertEquals(0, width % 2)
    }

    @Test
    fun presetNeverUpscalesBeyondTheProject() {
        assertEquals(540 to 960, ExportSettings(resolution = ExportResolution.P1080)
            .targetSize(540, 960))
        assertEquals(720 to 1280, ExportSettings(resolution = ExportResolution.P1080)
            .targetSize(720, 1280))
    }

    @Test
    fun originalKeepsTheProjectSize() {
        assertEquals(1440 to 2560, ExportSettings(resolution = ExportResolution.ORIGINAL)
            .targetSize(1440, 2560))
    }

    @Test
    fun zeroFpsKeepsTheProjectFrameRate() {
        val project = project(fps = 25)
        assertEquals(25, ExportSettings(fps = 0).effectiveFps(project))
        assertEquals(60, ExportSettings(fps = 60).effectiveFps(project))
    }

    @Test
    fun estimateGrowsLinearlyWithDurationAndBitrate() {
        val settings = ExportSettings(bitrateMbps = 8, audioKbps = 192)
        val tenSeconds = settings.estimateBytes(project(), 10_000L, hasAudio = true)
        val twentySeconds = settings.estimateBytes(project(), 20_000L, hasAudio = true)

        assertEquals(tenSeconds * 2, twentySeconds)
        assertTrue(
            settings.copy(bitrateMbps = 4).estimateBytes(project(), 10_000L, true) < tenSeconds,
        )
        assertTrue(
            settings.estimateBytes(project(), 10_000L, hasAudio = false) < tenSeconds,
        )
    }

    @Test
    fun explicitEstimateMatchesTheBitrateFormula() {
        val settings = ExportSettings(bitrateMbps = 16, audioKbps = 128)
        val estimate = settings.estimateBytes(project(), 5_000L, hasAudio = true)

        // 16 Mbps video + 128 kbps audio for 5 s.
        val expected = (16_000L + 128L) * 5_000L / 8L
        assertTrue(abs(estimate - expected) <= expected * 0.05)
        assertEquals(10_080_000L, estimate)
    }

    @Test
    fun autoEstimateUsesTheResolvedVideoBitrate() {
        val settings = ExportSettings(bitrateMbps = 0, audioKbps = 128)
        val project = project()
        val videoKbps = settings.videoBitrateKbps(project)
        val expected = (videoKbps + 128L) * 5_000L / 8L

        assertEquals(expected, settings.estimateBytes(project, 5_000L, hasAudio = true))
    }

    @Test
    fun autoBitrateUsesPixelsTimesFpsAndIsClamped() {
        // 1920 x 1080 x 30 x 0.12 bits/s ≈ 7.5 Mbps for 1080p30.
        val auto = ExportSettings(bitrateMbps = 0, resolution = ExportResolution.P1080, fps = 30)
            .videoBitrateKbps(project(width = 1920, height = 1080))

        assertTrue(auto in 6_000..10_000)

        val tiny = ExportSettings(bitrateMbps = 0, resolution = ExportResolution.P480, fps = 24)
            .videoBitrateKbps(project(width = 64, height = 64))
        assertEquals(2_000, tiny)
    }

    @Test
    fun explicitBitrateWinsOverAuto() {
        val settings = ExportSettings(bitrateMbps = 16, codec = ExportCodec.HEVC)
        assertEquals(16_000, settings.videoBitrateKbps(project()))
    }

    @Test
    fun hevcAutoBitrateIsAboutSeventyPercentOfH264() {
        val project = project(width = 1920, height = 1080)
        val h264 = ExportSettings(bitrateMbps = 0, codec = ExportCodec.H264)
            .videoBitrateKbps(project)
        val hevc = ExportSettings(bitrateMbps = 0, codec = ExportCodec.HEVC)
            .videoBitrateKbps(project)

        assertTrue(abs(hevc.toDouble() / h264 - 0.70) < 0.02)
    }

    @Test
    fun normalizationDropsUnsupportedPresetValues() {
        val normalized = ExportSettings(fps = 99, bitrateMbps = 7, audioKbps = 200).normalized()
        assertEquals(0, normalized.fps)
        assertEquals(8, normalized.bitrateMbps)
        assertEquals(192, normalized.audioKbps)
    }

    @Test
    fun defaultFrameRateFollowsTheProjectAndSixtyStaysExplicit() {
        val project = project(fps = 30)
        assertEquals(30, ExportSettings().effectiveFps(project))
        assertEquals(60, ExportSettings(fps = 60).effectiveFps(project))
    }
}
