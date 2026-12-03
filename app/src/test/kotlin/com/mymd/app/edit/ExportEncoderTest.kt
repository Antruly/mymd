package com.mymd.app.edit

import com.mymd.app.model.Project
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportEncoderTest {

    private fun project() = Project(
        id = "p",
        name = "测试",
        createdAt = 0L,
        updatedAt = 0L,
        width = 1080,
        height = 1920,
    )

    @Test
    fun glIsTheDefaultEncoder() {
        assertEquals(ExportEncoder.GL, ExportSettings().encoder)
        assertEquals(ExportEncoder.GL, ExportSettings().normalized().encoder)
    }

    @Test
    fun encoderSurvivesNormalisationAndTargetSizeIsUnchanged() {
        val settings = ExportSettings(
            encoder = ExportEncoder.FFMPEG,
            resolution = ExportResolution.P720,
        ).normalized()
        assertEquals(ExportEncoder.FFMPEG, settings.encoder)
        assertEquals(720 to 1280, settings.targetSize(project().width, project().height))
    }
}
