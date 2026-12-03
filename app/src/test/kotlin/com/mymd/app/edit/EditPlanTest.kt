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

    private fun sticker(path: String = "/tmp/sticker.png") = StickerSpec(
        path = path,
        x = 100,
        y = 50,
        w = 160,
        h = 160,
        startMs = 1000L,
        endMs = 4000L,
        alpha = 0.5f,
    )

    @Test
    fun stickerArgsOverlayWindowAndAlpha() {
        val sticker = sticker()
        val args = EditPlan.stickerArgs(input, sticker, videoOut, 6000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(args.contains("-i"))
        assertTrue(args.contains(sticker.path))
        assertTrue(filter.contains("[1:v]scale=160:160,format=rgba,colorchannelmixer=aa=0.50[st]"))
        assertTrue(filter.contains("overlay=100:50:enable=between(t\\,1.000\\,4.000)"))
        assertTrue(args.contains("-map"))
        assertTrue(args.contains("[v]"))
        assertTrue(args.contains("-crf"))
    }

    @Test
    fun stickerNegativePositionClampedAndWindowClamped() {
        val sticker = sticker().copy(x = -30, y = -5, startMs = -500L, endMs = 90_000L)
        val args = EditPlan.stickerArgs(input, sticker, videoOut, 5000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("overlay=0:0:enable=between(t\\,0.000\\,5.000)"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun stickerEmptyWindowThrows() {
        EditPlan.stickerArgs(input, sticker().copy(startMs = 0L, endMs = 0L), videoOut, 6000L)
    }

    @Test
    fun mosaicAndStickerChainsBothEffects() {
        val args = EditPlan.mosaicAndStickerArgs(
            input = input,
            rect = MosaicRect(0.25f, 0.25f, 0.5f, 0.5f),
            blockPx = 32,
            videoWidth = 1280,
            videoHeight = 720,
            sticker = sticker(),
            durationMs = 6000L,
            output = videoOut,
        )
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("pixelize=w=32:h=32"))
        assertTrue(filter.contains("[base][m]overlay=320:180[v0]"))
        assertTrue(filter.contains("[1:v]scale=160:160"))
        assertTrue(filter.contains("[v0][st]overlay=100:50:enable=between(t\\,1.000\\,4.000)[v]"))
        assertTrue(args.contains(sticker().path))
        assertTrue(args.indexOf(sticker().path) > args.indexOf(input))
    }

    private fun textSpec(
        text: String = "测试文字 MyMD",
        startMs: Long = 2000L,
        endMs: Long = 5000L,
        textFile: String = "/data/user/0/com.mymd.app/files/work/text-abc.txt",
    ) = TextSpec(
        text = text,
        cx = 0.5f,
        cy = 0.5f,
        sizePx = 40,
        colorHex = "#FFFFFF",
        alpha = 0.8f,
        startMs = startMs,
        endMs = endMs,
        textFile = textFile,
    )

    private val fontFile = "/system/fonts/NotoSansCJK-Regular.ttc"

    @Test
    fun textArgsDrawTextAtCentreWithWindow() {
        val spec = textSpec()
        val args = EditPlan.textArgs(input, spec, videoOut, fontFile, 6000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("drawtext"))
        assertTrue(filter.contains("textfile='${spec.textFile}'"))
        assertTrue(filter.contains("fontfile='$fontFile'"))
        assertTrue(filter.contains("fontsize=40"))
        assertTrue(filter.contains("fontcolor=0xFFFFFF@0.80"))
        assertTrue(filter.contains("x=(w*0.5)-(text_w/2)"))
        assertTrue(filter.contains("y=(h*0.5)-(text_h/2)"))
        assertTrue(filter.contains("enable='between(t\\,2.000\\,5.000)'"))
        assertTrue(filter.contains("text_align=center"))
        // No stroke, shadow or box without explicit style values.
        assertFalse(filter.contains("borderw="))
        assertFalse(filter.contains("shadowx="))
        assertFalse(filter.contains("box=1"))
        assertTrue(filter.endsWith("[v]"))
        assertTrue(args.contains("-map"))
        assertTrue(args.contains("[v]"))
    }

    @Test
    fun textArgsCarryStrokeShadowBoxAndSpacing() {
        val spec = textSpec().copy(
            strokePx = 2,
            strokeColor = "#FF4D4F",
            shadowPx = 4,
            shadowColor = "#000000",
            boxColor = "#101010",
            boxPaddingPx = 12,
            align = "left",
            lineSpacing = 1.2f,
            bold = true,
        )
        val args = EditPlan.textArgs(input, spec, videoOut, fontFile, 6000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("borderw=2"))
        assertTrue(filter.contains("bordercolor=0xFF4D4F@0.80"))
        assertTrue(filter.contains("shadowx=4"))
        assertTrue(filter.contains("shadowy=4"))
        assertTrue(filter.contains("shadowcolor=0x000000@0.80"))
        assertTrue(filter.contains("box=1"))
        assertTrue(filter.contains("boxcolor=0x101010@0.80"))
        assertTrue(filter.contains("boxborderw=12"))
        assertTrue(filter.contains("line_spacing=1.2"))
        assertTrue(filter.contains("text_align=left"))
    }

    @Test
    fun textArgsFontSizeScalesWithFrameWidth() {
        val spec = textSpec().copy(frameWidth = 720, sizePx = 60, strokePx = 3)
        val filter = EditPlan.textArgs(input, spec, videoOut, fontFile, 6000L)
            .let { it[it.indexOf("-filter_complex") + 1] }

        // Design size 60 at 1080-wide reference becomes 40 at 720.
        assertTrue(filter.contains("fontsize=40"))
        assertTrue(filter.contains("borderw=2"))
    }

    @Test
    fun fontFamiliesMapToTheirSystemFiles() {
        val fontExists: (String) -> Boolean = { it.startsWith("/system/fonts/Noto") }
        val sans = TextFonts.resolve("sans", bold = false, exists = fontExists)
        val serif = TextFonts.resolve("serif", bold = false, exists = fontExists)
        val mono = TextFonts.resolve("mono", bold = false, exists = fontExists)
        assertEquals("/system/fonts/NotoSansCJK-Regular.ttc", sans)
        assertEquals("/system/fonts/NotoSerifCJK-Regular.ttc", serif)
        assertTrue(TextFonts.resolve("mono", bold = false) { it.contains("Mono") }!!.contains("Mono"))
    }

    @Test
    fun ffmpegColorConvertsHexConsistently() {
        assertEquals("0xFFD400", EditPlan.ffmpegColor("#FFD400"))
        assertEquals("0x00E5FF", EditPlan.ffmpegColor("#00e5ff"))
    }

    @Test
    fun textArgsCentreIsNormalisedAndWindowClamped() {
        val spec = textSpec(startMs = -100L, endMs = 99_000L).copy(cx = 0.25f, cy = 0.75f)
        val args = EditPlan.textArgs(input, spec, videoOut, fontFile, 4000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("x=(w*0.25)-(text_w/2)"))
        assertTrue(filter.contains("y=(h*0.75)-(text_h/2)"))
        assertTrue(filter.contains("enable='between(t\\,0.000\\,4.000)'"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun textArgsEmptyTextThrows() {
        EditPlan.textArgs(input, textSpec(text = "  "), videoOut, fontFile, 6000L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun textArgsRejectsBadColour() {
        EditPlan.textArgs(input, textSpec().copy(colorHex = "white"), videoOut, fontFile, 6000L)
    }

    @Test
    fun mosaicStickerTextChainsInOrder() {
        val args = EditPlan.mosaicStickerTextArgs(
            input = input,
            rect = MosaicRect(0.25f, 0.25f, 0.5f, 0.5f),
            blockPx = 32,
            videoWidth = 1280,
            videoHeight = 720,
            sticker = sticker(),
            text = textSpec(),
            fontFile = fontFile,
            durationMs = 6000L,
            output = videoOut,
        )
        val filter = args[args.indexOf("-filter_complex") + 1]

        val pixelizeAt = filter.indexOf("pixelize=w=32:h=32")
        val stickerAt = filter.indexOf("[1:v]scale=160:160,format=rgba,colorchannelmixer=aa=0.50[st]")
        val overlayAt = filter.indexOf("[v0][st]overlay=100:50:enable=between(t\\,1.000\\,4.000)[v1]")
        val textAt = filter.indexOf("drawtext")

        assertTrue(pixelizeAt >= 0)
        assertTrue(stickerAt >= 0)
        assertTrue(overlayAt >= 0)
        assertTrue(textAt >= 0)
        assertTrue(pixelizeAt < overlayAt)
        assertTrue(stickerAt < overlayAt)
        assertTrue(overlayAt < textAt)
        assertTrue(filter.endsWith("[v]"))
        assertTrue(args.contains(sticker().path))
        assertTrue(args.indexOf(sticker().path) > args.indexOf(input))
    }

    @Test
    fun mosaicStickerTextTextOnlySkipsStickerInput() {
        val args = EditPlan.mosaicStickerTextArgs(
            input = input,
            rect = MosaicRect(0.25f, 0.25f, 0.5f, 0.5f),
            blockPx = 32,
            videoWidth = 1280,
            videoHeight = 720,
            sticker = null,
            text = textSpec(),
            fontFile = fontFile,
            durationMs = 6000L,
            output = videoOut,
        )
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("[base][m]overlay=320:180[v1];[v1]drawtext="))
        assertFalse(filter.contains("[1:v]"))
        assertEquals(1, args.count { it == "-i" })
        assertTrue(filter.endsWith("[v]"))
    }

    @Test
    fun mosaicStickerTextWithoutTextSkipsDrawText() {
        val args = EditPlan.mosaicStickerTextArgs(
            input = input,
            rect = MosaicRect(0.25f, 0.25f, 0.5f, 0.5f),
            blockPx = 32,
            videoWidth = 1280,
            videoHeight = 720,
            sticker = sticker(),
            text = null,
            fontFile = fontFile,
            durationMs = 6000L,
            output = videoOut,
        )
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertFalse(filter.contains("drawtext"))
        assertTrue(filter.contains("[v0][st]overlay=100:50:enable=between(t\\,1.000\\,4.000)[v]"))
    }

    @Test
    fun textFilterPathEscapesColonsAndQuotes() {
        val spec = textSpec(textFile = "/tmp/a:b'c.txt")
        val args = EditPlan.textArgs(input, spec, videoOut, fontFile, 6000L)
        val filter = args[args.indexOf("-filter_complex") + 1]

        assertTrue(filter.contains("textfile='/tmp/a\\:b\\'c.txt'"))
    }
}
