package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 比例 and 调节 project state added for issue #68. */
class EditorProjectStateTest {

    private fun project(width: Int = 1080, height: Int = 1920): Project = Project(
        id = "p",
        name = "测试",
        createdAt = 0L,
        updatedAt = 0L,
        width = width,
        height = height,
    )

    @Test
    fun originalAspectRestoresCreationSize() {
        val base = project(width = 1080, height = 1920)
        val wide = base.withAspect(ProjectAspect.LANDSCAPE_16_9)
        assertEquals(1920, wide.width)
        assertEquals(1080, wide.height)
        val restored = wide.withAspect(ProjectAspect.ORIGINAL)
        assertEquals(1080, restored.width)
        assertEquals(1920, restored.height)
        assertEquals(1080, restored.originalWidth)
        assertEquals(1920, restored.originalHeight)
    }

    @Test
    fun currentAspectMatchesKnownPreset() {
        assertEquals(
            ProjectAspect.PORTRAIT_9_16,
            project().currentAspect(),
        )
        assertEquals(
            ProjectAspect.SQUARE_1_1,
            project(width = 1080, height = 1080).currentAspect(),
        )
        assertEquals(
            ProjectAspect.ORIGINAL,
            project(width = 1000, height = 1000).currentAspect(),
        )
    }

    @Test
    fun colorAdjustRoundTripsThroughJson() {
        val adjust = ColorAdjust(brightness = 12, contrast = -8, saturation = 30)
        val encoded = TimelineJson.encode(project().copy(colorAdjust = adjust))
        val decoded = TimelineJson.decode(encoded)
        assertEquals(adjust, decoded?.colorAdjust)
    }

    @Test
    fun oldJsonWithoutAdjustDefaultsToNeutral() {
        val decoded = TimelineJson.decode(TimelineJson.encode(project()))
        assertTrue(decoded?.colorAdjust?.isNeutral == true)
        assertEquals(1080, decoded?.originalWidth)
        assertEquals(1920, decoded?.originalHeight)
    }
}
