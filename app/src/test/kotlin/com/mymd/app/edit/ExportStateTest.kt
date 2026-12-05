package com.mymd.app.edit

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #47: the export state file must survive a process death accurately. */
class ExportStateTest {

    @Test
    fun roundTripKeepsStageSettingsAndPaths() {
        val state = ExportState(
            projectId = "p1",
            stage = ExportStage.ENCODING,
            outputPath = "/tmp/out.mp4",
            audioPath = "/tmp/audio",
            settings = ExportSettings(
                resolution = ExportResolution.P720,
                fps = 30,
                codec = ExportCodec.HEVC,
                bitrateMbps = 16,
                audioKbps = 256,
                name = "我的导出",
                encoder = ExportEncoder.GL,
            ),
            durationMs = 60_000L,
            muxingStarted = true,
            lastCompletedAt = 1234L,
            error = "导出失败，请重试",
            failedStage = ExportStage.MUXING,
        )

        val decoded = ExportState.decode(state.encode(), fallbackProjectId = "fallback")

        assertNotNull(decoded)
        assertEquals(state, decoded)
    }

    @Test
    fun corruptStateDecodesToNull() {
        assertEquals(null, ExportState.decode("{not json", "p1"))
    }

    @Test
    fun resumeNeedsPartialFileAndEncodingFailure() {
        val dir = Files.createTempDirectory("export-state").toFile()
        try {
            val output = File(dir, "partial.mp4").apply { writeBytes(ByteArray(1024)) }
            val encoding = ExportState(
                projectId = "p1",
                stage = ExportStage.ENCODING,
                outputPath = output.absolutePath,
                audioPath = null,
                settings = ExportSettings(),
                error = "导出失败，请重试",
                failedStage = ExportStage.ENCODING,
            )
            assertTrue(encoding.canResume())

            assertFalse(encoding.copy(failedStage = ExportStage.DECODING).canResume())
            assertFalse(encoding.copy(error = null).canResume())
            output.delete()
            assertFalse(encoding.canResume())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resumeRejectsMissingPreparedAudio() {
        val dir = Files.createTempDirectory("export-state").toFile()
        try {
            val output = File(dir, "partial.mp4").apply { writeBytes(ByteArray(1024)) }
            val state = ExportState(
                projectId = "p1",
                stage = ExportStage.MUXING,
                outputPath = output.absolutePath,
                audioPath = File(dir, "gone").absolutePath,
                settings = ExportSettings(),
                error = "导出失败，请重试",
                failedStage = ExportStage.MUXING,
            )
            assertFalse(state.canResume())
        } finally {
            dir.deleteRecursively()
        }
    }
}
