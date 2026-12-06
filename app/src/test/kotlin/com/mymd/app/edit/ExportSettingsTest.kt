package com.mymd.app.edit

import com.mymd.app.model.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun presetAboveTheProjectUpscalesAndWarns() {
        // Issue #72: a 720p project can be exported as 4K, but the sheet must
        // say that the picture is enlarged rather than silently capping.
        assertEquals(2160 to 3840, ExportSettings(resolution = ExportResolution.P2160)
            .targetSize(720, 1280))
        assertEquals(1440 to 2560, ExportSettings(resolution = ExportResolution.P1440)
            .targetSize(720, 1280))
        val settings = ExportSettings(resolution = ExportResolution.P2160)
        assertTrue(settings.wouldUpscale(720, 1280))
        assertEquals(3f, settings.upscaleFactor(720, 1280), 0.001f)
        assertTrue(settings.upscaleWarning(720, 1280)?.contains("2160×3840") == true)
    }

    @Test
    fun presetAtOrBelowTheProjectDoesNotWarn() {
        val settings = ExportSettings(resolution = ExportResolution.P1080)
        assertFalse(settings.wouldUpscale(1080, 1920))
        assertEquals(null, settings.upscaleWarning(1080, 1920))
        assertEquals(1f, settings.upscaleFactor(1080, 1920), 0.001f)
    }

    @Test
    fun fourKAutoBitrateHasRoomAboveTheOldCeiling() {
        // 3840x2160x30x0.12 ≈ 30 Mbps for 4K30, clamped at 50 for 4K60.
        val project = project(width = 3840, height = 2160)
        val at30 = ExportSettings(bitrateMbps = 0, resolution = ExportResolution.P2160, fps = 30)
            .videoBitrateKbps(project)
        val at60 = ExportSettings(bitrateMbps = 0, resolution = ExportResolution.P2160, fps = 60)
            .videoBitrateKbps(project)

        assertTrue(at30 in 28_000..32_000)
        assertEquals(50_000, at60)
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

    /**
     * `MediaFormat.KEY_BIT_RATE` is in bits per second. Handing it kbps made a
     * requested 8 Mbps look like 8 kbps, and the encoder clamped that up to its
     * own floor: the 验证720p export came out at 1.5 Mbps (issue #12c).
     */
    @Test
    fun encoderBitrateIsInBitsPerSecondNotKbps() {
        val explicit = ExportSettings(bitrateMbps = 8, codec = ExportCodec.H264)
        assertEquals(8_000_000, explicit.videoBitrateBps(project()))

        val kbps = explicit.videoBitrateKbps(project())
        assertEquals(kbps * 1000, explicit.videoBitrateBps(project()))
    }

    @Test
    fun autoBitrateIsAlsoConvertedToBitsPerSecond() {
        val auto = ExportSettings(bitrateMbps = 0, resolution = ExportResolution.P720, fps = 30)
        val project = project(width = 1080, height = 1920)

        assertEquals(auto.videoBitrateKbps(project) * 1000, auto.videoBitrateBps(project))
    }

    @Test
    fun explicitPresetWithinToleranceIsNotRerun() {
        val settings = ExportSettings(bitrateMbps = 8)

        // 8 Mbps target, 7.6 Mbps measured: 5 % low, inside ±15 %.
        assertFalse(settings.missedBitrate(expectedKbps = 8_128, actualKbps = 7_600))
        assertFalse(settings.missedBitrate(expectedKbps = 8_128, actualKbps = 8_128))
    }

    @Test
    fun explicitPresetFarBelowTargetAsksForTheCompatibilityPipeline() {
        val settings = ExportSettings(bitrateMbps = 8)

        // The 720p GL run measured 2.65 Mbps against an 8.1 Mbps ask.
        assertTrue(settings.missedBitrate(expectedKbps = 8_128, actualKbps = 2_651))
        assertTrue(settings.missedBitrate(expectedKbps = 8_000, actualKbps = 12_000))
    }

    @Test
    fun autoBitrateIsHeldToTheSameToleranceAsAPreset() {
        val settings = ExportSettings(bitrateMbps = 0)

        // The sheet promises the resolved auto rate, so a file at half of it
        // is just as wrong as one missing an explicit 8 Mbps.
        assertTrue(settings.missedBitrate(expectedKbps = 4_200, actualKbps = 1_500))
        assertFalse(settings.missedBitrate(expectedKbps = 4_200, actualKbps = 4_000))
    }

    @Test
    fun unknownMeasurementsNeverTriggerTheFallback() {
        val settings = ExportSettings(bitrateMbps = 8)

        assertFalse(settings.missedBitrate(expectedKbps = 0, actualKbps = 1_500))
        assertFalse(settings.missedBitrate(expectedKbps = 8_000, actualKbps = 0))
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
