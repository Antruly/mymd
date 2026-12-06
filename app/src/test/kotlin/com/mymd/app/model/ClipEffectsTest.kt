package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 混合 mode and 蒙版 round-trip on the clip (issue #71), plus the default that
 * keeps old project files reading as 正常 / no mask.
 */
class ClipEffectsTest {

    private fun clip(
        blend: BlendMode = BlendMode.NORMAL,
        mask: MaskSpec? = null,
    ) = Clip(
        id = "c1",
        sourcePath = "/v.mp4",
        sourceDurationMs = 5_000L,
        inMs = 0L,
        outMs = 5_000L,
        timelineStartMs = 0L,
        blend = blend,
        mask = mask,
    )

    private fun project(clip: Clip) = Project(
        id = "p",
        name = "p",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = listOf(Track(id = "t", kind = TrackKind.VIDEO, clips = listOf(clip))),
    )

    @Test
    fun blendAndMaskRoundTrip() {
        val mask = MaskSpec(MaskShape.HEART, feather = 42f, invert = true)
        val original = project(clip(BlendMode.SOFT_LIGHT, mask))
        val decoded = TimelineJson.decode(TimelineJson.encode(original))!!
        val restored = decoded.tracks.single().clips.single()
        assertEquals(BlendMode.SOFT_LIGHT, restored.blend)
        assertEquals(MaskShape.HEART, restored.mask?.shape)
        assertEquals(42f, restored.mask?.feather ?: -1f, 0.001f)
        assertTrue(restored.mask?.invert == true)
    }

    @Test
    fun oldFileWithoutEffectsReadsAsNormal() {
        val text = TimelineJson.encode(project(clip()))
        // Simulate a file written before #71: no blend/mask keys at all.
        assertTrue(!text.contains("\"blend\""))
        assertTrue(!text.contains("\"mask\""))
        val restored = TimelineJson.decode(text)!!.tracks.single().clips.single()
        assertEquals(BlendMode.NORMAL, restored.blend)
        assertNull(restored.mask)
    }

    @Test
    fun featherIsClampedToThePanelRange() {
        assertEquals(100f, MaskSpec(MaskShape.CIRCLE, feather = 500f).normalized().feather, 0.001f)
        assertEquals(0f, MaskSpec(MaskShape.CIRCLE, feather = -20f).normalized().feather, 0.001f)
        assertEquals(MaskShape.NONE, MaskShape.from(null))
    }

    @Test
    fun blendModesMapToTheShaderIds() {
        assertEquals(12, BlendMode.entries.size)
        assertEquals(BlendMode.entries.size, BlendMode.entries.map { it.shaderId }.distinct().size)
        assertEquals(BlendMode.NORMAL, BlendMode.from("not-a-mode"))
        assertEquals(BlendMode.COLOR, BlendMode.from("COLOR"))
        assertEquals(MaskShape.HEART, MaskShape.from("HEART"))
        assertEquals(MaskShape.NONE, MaskShape.from(null))
    }

    @Test
    fun blendLabelsAreThePanelCopy() {
        assertEquals(
            listOf(
                "正常", "正片叠底", "滤色", "叠加", "柔光", "强光",
                "变亮", "变暗", "差值", "排除", "色相", "颜色",
            ),
            BlendMode.entries.map { it.label },
        )
        assertEquals(
            listOf("线性", "矩形", "圆形", "爱心"),
            MaskShape.entries.filter { it != MaskShape.NONE }.map { it.label },
        )
    }

    @Test
    fun maskWithoutShapeIsNotActive() {
        assertNull(MaskSpec(MaskShape.NONE, feather = 30f).takeIf { it.isActive })
        assertTrue(MaskSpec(MaskShape.LINEAR).isActive)
    }
}
