package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Effect / 滤镜 track model and `.cube` parsing (issue #84). Pure JVM: the
 * parser and the placement rules are what preview and export share, so they
 * are pinned here rather than only on a device.
 */
class EffectTrackTest {

    private fun videoClip(id: String, startMs: Long = 0L, lengthMs: Long = 5_000L) = Clip(
        id = id,
        sourcePath = "/media/$id.mp4",
        sourceDurationMs = lengthMs,
        inMs = 0L,
        outMs = lengthMs,
        timelineStartMs = startMs,
    )

    private fun effectItem(
        id: String = "fx",
        startMs: Long = 1_000L,
        lengthMs: Long = 2_000L,
        effectId: String? = EffectPreset.BLUR.name,
        filterId: String? = null,
        lut: LutRef? = null,
        strength: Float = 1f,
    ) = Clip(
        id = id,
        sourcePath = "",
        sourceDurationMs = 0L,
        inMs = 0L,
        outMs = lengthMs,
        timelineStartMs = startMs,
        effectId = effectId,
        filterId = filterId,
        lut = lut,
        strength = strength,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p",
        name = "p",
        createdAt = 0L,
        updatedAt = 0L,
        width = 1080,
        height = 1920,
        tracks = tracks.toList(),
    )

    // ---- model ---------------------------------------------------------------

    @Test
    fun effectTracksAreNamedWithinTheirKind() {
        assertEquals("特效 1", defaultTrackName(TrackKind.EFFECT, 0))
        assertEquals("滤镜 2", defaultTrackName(TrackKind.FILTER, 1))
        assertTrue(TrackKind.EFFECT.isEffectTrack)
        assertTrue(TrackKind.FILTER.isEffectTrack)
        assertFalse(TrackKind.VIDEO.isEffectTrack)
    }

    @Test
    fun newEffectTrackGoesOnTopAndIsReused() {
        val base = project(
            Track("v1", TrackKind.VIDEO, listOf(videoClip("a"))),
            Track("pip", TrackKind.VIDEO, listOf(videoClip("b"))),
        )
        val withEffect = base.addEffectItem(TrackKind.EFFECT, effectItem("fx1"), "t-fx")
        // Track order is compositing order (first = top): the effect covers
        // both the PIP track and the base track.
        assertEquals("t-fx", withEffect.tracks.first().id)
        assertEquals(TrackKind.EFFECT, withEffect.tracks.first().kind)
        assertEquals(3, withEffect.tracks.size)
        // A second item joins the existing 特效 track instead of adding one.
        val second = withEffect.addEffectItem(TrackKind.EFFECT, effectItem("fx2"), "t-fx-2")
        assertEquals(3, second.tracks.size)
        assertEquals(
            listOf("fx1", "fx2"),
            second.tracks.first { it.kind == TrackKind.EFFECT }.clips.map { it.id },
        )
    }

    @Test
    fun effectItemsCoverTheirHalfOpenWindow() {
        val p = project(
            Track("v", TrackKind.VIDEO, listOf(videoClip("a", startMs = 0L, lengthMs = 5_000L))),
            Track("fx", TrackKind.EFFECT, listOf(effectItem(startMs = 1_000L, lengthMs = 2_000L))),
        )
        assertTrue(p.effectsAt(999L).isEmpty())
        assertEquals(1, p.effectsAt(1_000L).size)
        assertEquals(1, p.effectsAt(2_999L).size)
        assertTrue(p.effectsAt(3_000L).isEmpty())
    }

    @Test
    fun hiddenEffectTrackAppliesNothing() {
        val p = project(
            Track("fx", TrackKind.EFFECT, listOf(effectItem()), visible = false),
        )
        assertTrue(p.effectsAt(1_500L).isEmpty())
    }

    @Test
    fun effectSpecCarriesModeStrengthAndLut() {
        val p = project(
            Track("t-v", TrackKind.VIDEO, listOf(videoClip("a"))),
            Track(
                "t-f",
                TrackKind.FILTER,
                listOf(
                    effectItem(
                        filterId = FilterPreset.LUT_ID,
                        effectId = null,
                        lut = LutRef("teal", "abc123", 33),
                        strength = 0.4f,
                    ),
                ),
            ),
        )
        val spec = p.effectsAt(1_500L).single().let { (track, clip) ->
            p.effectSpecOf(track, clip, z = 0)!!
        }
        assertTrue(spec.isLut)
        assertEquals(FilterPreset.LUT_SHADER_ID, spec.shaderMode)
        assertEquals(0.4f, spec.amount, 0.001f)
        assertEquals("abc123", spec.lutHash)
        assertEquals(33, spec.lutSize)
    }

    @Test
    fun builtInPresetsMapToShaderModes() {
        assertEquals(1, EffectPreset.BLUR.shaderId)
        assertEquals(6, EffectPreset.SHARPEN.shaderId)
        assertEquals(10, FilterPreset.ORIGINAL.shaderId)
        assertEquals(17, FilterPreset.FADE.shaderId)
        assertEquals(13, FilterPreset.BLACK_WHITE.shaderId)
        assertEquals("黑白", FilterPreset.labelOf(FilterPreset.BLACK_WHITE.name))
        assertEquals("LUT · teal", FilterPreset.labelOf(FilterPreset.LUT_ID, "teal"))
    }

    @Test
    fun effectItemsDoNotReflowButMediaDoes() {
        val fx = Track(
            "fx",
            TrackKind.EFFECT,
            listOf(effectItem("late", startMs = 4_000L), effectItem("early", startMs = 1_000L)),
        ).reflow()
        // Effects are independent ranges: only sorted, never pushed apart.
        assertEquals(listOf("early", "late"), fx.clips.map { it.id })
        assertEquals(4_000L, fx.clips.last().timelineStartMs)

        val media = Track(
            "v",
            TrackKind.VIDEO,
            listOf(videoClip("a", 0L, 2_000L), videoClip("b", 500L, 2_000L)),
        ).reflow()
        assertEquals(2_000L, media.clips.last().timelineStartMs)
    }

    @Test
    fun effectItemsRoundTripThroughJsonAndOldFilesLoadUnchanged() {
        val p = project(
            Track("v", TrackKind.VIDEO, listOf(videoClip("a"))),
            Track(
                "fx",
                TrackKind.EFFECT,
                listOf(effectItem(strength = 0.6f)),
            ),
            Track(
                "fl",
                TrackKind.FILTER,
                listOf(
                    effectItem(
                        id = "lut",
                        effectId = null,
                        filterId = FilterPreset.LUT_ID,
                        lut = LutRef("teal", "abc123", 33),
                    ),
                ),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))
        assertEquals(p, decoded)

        // A project saved before #84 has neither track kind nor item fields.
        val old = """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,""" +
            """"tracks":[{"id":"v","kind":"VIDEO","clips":[{"id":"x","sourcePath":"/x.mp4",""" +
            """"sourceDurationMs":1000,"inMs":0,"outMs":1000,"timelineStartMs":0}]}]}"""
        val loaded = TimelineJson.decode(old)
        assertNotNull(loaded)
        val clip = loaded!!.tracks.single().clips.single()
        assertNull(clip.effectId)
        assertNull(clip.filterId)
        assertNull(clip.lut)
        assertEquals(1f, clip.strength, 0.0f)
    }

    // ---- .cube parser --------------------------------------------------------

    private fun cube3d(size: Int): String = buildString {
        appendLine("TITLE \"test\"")
        appendLine("LUT_3D_SIZE $size")
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    appendLine(
                        "${r.toFloat() / (size - 1)} ${g.toFloat() / (size - 1)} " +
                            "${b.toFloat() / (size - 1)}",
                    )
                }
            }
        }
    }

    @Test
    fun parsesA3dCubeInRedFastestOrder() {
        val result = LutCubeParser.parse(cube3d(17), "hash17")
        assertTrue(result.ok)
        val cube = result.cube!!
        assertEquals(17, cube.size)
        assertEquals(17 * 17 * 17 * 3, cube.rgb.size)
        // First sample is black, second is the next red step.
        assertEquals(0, cube.rgb[0].toInt())
        assertEquals(0, cube.rgb[1].toInt())
        assertEquals(0, cube.rgb[2].toInt())
        assertEquals(16, cube.rgb[3].toInt() and 0xFF)
        // Last sample is white.
        val n = cube.rgb.size
        assertEquals(255, cube.rgb[n - 1].toInt() and 0xFF)
    }

    @Test
    fun expandsA1dCubeToACube() {
        val text = buildString {
            appendLine("LUT_1D_SIZE 17")
            for (i in 0 until 17) {
                val v = i.toFloat() / 16f
                appendLine("$v $v $v")
            }
        }
        val cube = LutCubeParser.parse(text, "h1d").cube!!
        assertEquals(17, cube.size)
        assertEquals(17 * 17 * 17 * 3, cube.rgb.size)
        // Neutral ramp: the cube's diagonal is still the identity.
        for (i in 0 until 17) {
            val index = ((i * 17 * 17) + i * 17 + i) * 3
            val expected = (i.toFloat() / 16f * 255f).roundToInt()
            assertEquals(expected, cube.rgb[index].toInt() and 0xFF)
        }
    }

    @Test
    fun rejectsUnsupportedSizesAndMismatchedRowCounts() {
        val wrongSize = LutCubeParser.parse("LUT_3D_SIZE 32\n1 0 0", "h")
        assertFalse(wrongSize.ok)
        assertTrue(wrongSize.error!!.contains("17/33/64"))

        val short = cube3d(17).lines().filter { it.isNotBlank() }.dropLast(1)
            .joinToString("\n")
        val wrongRows = LutCubeParser.parse(short, "h")
        assertFalse(wrongRows.ok)
        assertTrue(wrongRows.error!!.contains("数据条数"))

        val badRow = LutCubeParser.parse("LUT_3D_SIZE 17\n1 0\n", "h")
        assertFalse(badRow.ok)
        assertTrue(badRow.error!!.contains("格式"))
    }

    @Test
    fun commentsAndDomainLinesAreIgnored() {
        val text = "# a comment\nTITLE \"x\"\nLUT_3D_SIZE 17\nDOMAIN_MIN 0 0 0\n" +
            "DOMAIN_MAX 1 1 1\n" +
            (0 until 17 * 17 * 17).joinToString("\n") { "0.5 0.25 0.75 # row $it" }
        val result = LutCubeParser.parse(text, "hc")
        assertTrue(result.ok)
        val cube = result.cube!!
        // 0.5/0.25/0.75 of 255, rounded to the nearest byte.
        assertEquals(128, cube.rgb[0].toInt() and 0xFF)
        assertEquals(64, cube.rgb[1].toInt() and 0xFF)
        assertEquals(191, cube.rgb[2].toInt() and 0xFF)
    }
}


