package com.mymd.app.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditPlanTest {

    private val input = "/storage/emulated/0/mymd/media/videos/in.mp4"
    private val videoOut = "/storage/emulated/0/mymd/work/out.mp4"

    private fun mediaArgs(kind: String, out: String = videoOut) = when (kind) {
        "audio" -> EditPlan.extractAudioArgs(input, out)
        else -> EditPlan.extractSilentVideoArgs(input, out)
    }

    @Test
    fun trimCopyHasExpectedShape() {
        val args = EditPlan.trimCopyArgs(input, videoOut, 2000, 5000)
        val line = EditPlan.toCommandLine(args)

        assertTrue(line.contains("-ss 2.000 -to 5.000"))
        assertTrue(line.contains("-c copy"))
        assertTrue(args.contains(input))
        assertTrue(args.contains(videoOut))
        assertTrue(args.indexOf("-to") < args.indexOf("-i"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun trimCopyRejectsNonPositiveDuration() {
        EditPlan.trimCopyArgs(input, videoOut, 5000, 5000)
    }

    @Test
    fun mosaicFullFrame() {
        val rect = MosaicRect(0f, 0f, 1f, 1f)
        val args = EditPlan.mosaicArgs(input, videoOut, rect, 32, 1280, 720)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("crop=1280:720:0:0"))
        assertTrue(filter.contains("overlay=0:0"))
        assertTrue(filter.contains("pixelize=w=32:h=32"))
    }

    @Test
    fun mosaicRectClampedInsideFrameAndEven() {
        val rect = MosaicRect(0.9f, 0.95f, 0.5f, 0.5f)
        val r = EditPlan.pixelRect(rect, 1280, 720)

        assertEquals(listOf(1152, 684, 128, 36), r.toList())
        assertTrue(r.all { it % 2 == 0 })
        assertTrue(r[0] + r[2] <= 1280)
        assertTrue(r[1] + r[3] <= 720)
    }

    @Test
    fun mosaicOddBlockRoundsDownToEven() {
        val rect = MosaicRect(0f, 0f, 1f, 1f)
        val args = EditPlan.mosaicArgs(input, videoOut, rect, 33, 1280, 720)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("pixelize=w=32:h=32"))
        assertFalse(filter.contains("pixelize=w=33:h=33"))
    }

    @Test
    fun mosaicFallbackUsesScaleChain() {
        val rect = MosaicRect(0f, 0f, 1f, 1f)
        val args = EditPlan.mosaicFallbackArgs(input, videoOut, rect, 32, 1280, 720)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("scale=iw/40:ih/40,scale=1280:720"))
        assertFalse(filter.contains("pixelize"))
    }

    @Test
    fun extractAudioCopyShape() {
        val out = "/storage/emulated/0/mymd/media/audio/in_音频.m4a"
        val args = mediaArgs("audio", out)
        val line = EditPlan.toCommandLine(args)

        assertTrue(line.contains("-map 0:a:0"))
        assertTrue(line.contains("-vn"))
        assertTrue(line.contains("-c:a copy"))
        assertTrue(args.last().endsWith(".m4a"))
    }

    @Test
    fun extractSilentVideoShape() {
        val out = "/storage/emulated/0/mymd/media/videos/in_无声.mp4"
        val args = mediaArgs("silent", out)
        val line = EditPlan.toCommandLine(args)

        assertTrue(line.contains("-map 0:v:0"))
        assertTrue(line.contains("-an"))
        assertTrue(line.contains("-c:v copy"))
        assertTrue(args.last().endsWith(".mp4"))
        assertFalse(line.contains("0:a"))
    }

    @Test
    fun quoteEscapesSingleQuotes() {
        assertEquals("'a b'\\''c'", EditPlan.quote("a b'c"))
        assertEquals("plain-arg_1", EditPlan.quote("plain-arg_1"))
    }

    @Test
    fun commandLineJoinsWithSingleSpaces() {
        val line = EditPlan.toCommandLine(listOf("ffmpeg", "-i", "a b"))
        assertEquals("ffmpeg -i 'a b'", line)
    }

    @Test
    fun secondsFormatsMillis() {
        assertEquals("3.500", EditPlan.seconds(3500))
        assertEquals("0.000", EditPlan.seconds(0))
    }
}
