package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPresetTest {

    @Test
    fun twelveLocalPresetsWithTheRequiredNames() {
        assertEquals(12, TextPresets.all.size)
        assertEquals(12, TextPresets.all.map { it.id }.distinct().size)
        val labels = TextPresets.all.map { it.label }.toSet()
        assertEquals(
            setOf(
                "渐变", "描边", "底色", "双色", "印章", "霓虹",
                "描金", "胶片", "漫画", "打字机", "歌词", "标签",
            ),
            labels,
        )
        TextPresets.all.forEach { preset ->
            assertNotNull(TextPresets.find(preset.id))
            assertEquals(preset.id, TextPresets.normalize(preset.id))
        }
        assertEquals(TextPresets.NONE, TextPresets.normalize("no-such-preset"))
        assertNull(TextPresets.find("no-such-preset"))
    }

    @Test
    fun applyingAPresetStoresIdAndStageValuesAsOverrides() {
        val source = TextOverlay(
            text = "标题",
            sizePx = 64,
            enterAnim = TextAnim.POP,
            animMs = 700,
            align = "left",
        )
        val gradient = TextPresets.find("gradient")!!
        val applied = TextPresets.apply(gradient, source)
        assertEquals("gradient", applied.presetId)
        assertEquals(source.text, applied.text)
        assertEquals(64, applied.sizePx)
        assertEquals(TextAnim.POP, applied.enterAnim)
        assertEquals(700, applied.animMs)
        assertEquals("#4FE3FF", applied.colorHex)
        assertEquals("#8C5CFF", applied.colorHex2)
        assertEquals(3, applied.strokePx)
        assertTrue(TextPresets.overrideLabels(applied).isEmpty())

        // Editing any applied field becomes a stored override.
        val edited = applied.copy(colorHex = "#FF0000", strokePx = 6)
        assertEquals("gradient", edited.presetId)
        assertEquals(setOf("主色", "描边"), TextPresets.overrideLabels(edited).toSet())
    }

    @Test
    fun resolveLookCoversEveryPresetMode() {
        fun look(id: String): TextLook {
            val preset = TextPresets.find(id)!!
            return TextPresets.apply(preset, TextOverlay("预览")).resolveLook()
        }
        assertEquals(TextFillStyle.GRADIENT_VERTICAL, look("gradient").fillStyle)
        assertEquals(TextDecor.OUTLINE, look("outline").decor)
        assertTrue(look("outline").outerStrokePx > look("outline").strokePx)
        assertEquals(TextBoxStyle.ROUNDED, look("highlight").boxStyle)
        assertEquals(TextFillStyle.DUAL_SPLIT, look("duo").fillStyle)
        assertEquals(TextBoxStyle.STAMP, look("stamp").boxStyle)
        assertEquals(TextDecor.NEON, look("neon").decor)
        assertTrue(look("neon").glowPx > 0)
        assertEquals(TextDecor.GOLD, look("gold").decor)
        assertEquals(TextBoxStyle.FILM, look("film").boxStyle)
        assertEquals(TextDecor.COMIC, look("comic").decor)
        assertTrue(look("comic").hardShadowPx > 0)
        assertEquals(TextBoxStyle.PAPER, look("typewriter").boxStyle)
        assertEquals(TextBoxStyle.PILL, look("lyrics").boxStyle)
        assertTrue(look("lyrics").boxAlpha < 1f)
        assertEquals(TextBoxStyle.TAG, look("label").boxStyle)
    }

    @Test
    fun classicStyleWithoutPresetStaysSolidAndUsesExistingBox() {
        val classic = TextOverlay("旧文字", colorHex = "#FFD400", strokePx = 2, boxColor = "#000000")
        val look = classic.resolveLook()
        assertEquals(TextPresets.NONE, look.presetId)
        assertEquals(TextFillStyle.SOLID, look.fillStyle)
        assertEquals(TextBoxStyle.ROUNDED, look.boxStyle)
        assertEquals(0, look.outerStrokePx)
        assertEquals(0, look.glowPx)
        assertEquals(0, look.hardShadowPx)

        val plain = TextOverlay("旧文字", colorHex = "#FFD400")
        assertEquals(TextBoxStyle.NONE, plain.resolveLook().boxStyle)
    }

    @Test
    fun thumbnailSampleScalesMetricsWithoutChangingStyle() {
        val film = TextPresets.find("film")!!
        val sample = TextPresets.sampleOverlay(film, text = "花字", metricScale = 3f)
        assertEquals("film", sample.presetId)
        assertEquals("花字", sample.text)
        assertEquals(126, sample.sizePx)
        assertEquals(72, sample.boxPaddingPx)
        assertEquals(sample.boxColor, film.style.boxColor)
        assertEquals(film.style.fontFamily, sample.fontFamily)
    }

    @Test
    fun presetIdAndOverridesRoundTripThroughProjectJson() {
        val preset = TextPresets.find("neon")!!
        val text = TextPresets.apply(preset, TextOverlay("霓虹", sizePx = 58))
            .copy(colorHex2 = "#00E5FF", strokePx = 4)
        val clip = Clip(
            id = "t1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 2_000L,
            timelineStartMs = 0L,
            text = text,
        )
        val project = Project(
            id = "p",
            name = "p",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(Track("t", TrackKind.TEXT, listOf(clip))),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(project))!!
        val restored = decoded.tracks.single().clips.single().text!!
        assertEquals("neon", restored.presetId)
        assertEquals("#00E5FF", restored.colorHex2)
        assertEquals(4, restored.strokePx)
        assertEquals("#F2F7FF", restored.colorHex)
        assertEquals("霓虹", restored.text)
        assertFalse(restored.presetId == TextPresets.NONE)
        assertEquals(setOf("副色", "描边"), TextPresets.overrideLabels(restored).toSet())
    }
}
