package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import com.mymd.app.model.Transition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineExportPlanTest {

    private fun video(id: String, start: Long, inMs: Long, outMs: Long, speed: Float = 1f) =
        Clip(
            id = id,
            sourcePath = "/videos/$id.mp4",
            sourceDurationMs = 20_000L,
            inMs = inMs,
            outMs = outMs,
            timelineStartMs = start,
            speed = speed,
        )

    private fun textClip(id: String, start: Long, duration: Long) = Clip(
        id = id,
        sourcePath = "",
        sourceDurationMs = 0L,
        inMs = 0L,
        outMs = duration,
        timelineStartMs = start,
        text = TextOverlay("标题", sizePx = 48, colorHex = "#FFD400"),
    )

    private fun stickerClip(id: String, start: Long, duration: Long, path: String = "/work/sticker.png") =
        Clip(
            id = id,
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = duration,
            timelineStartMs = start,
            stickerPath = path,
        )

    private fun audioClip(
        id: String,
        start: Long,
        inMs: Long,
        outMs: Long,
        volume: Float = 1f,
        fadeInMs: Int = 0,
        fadeOutMs: Int = 0,
    ) = Clip(
        id = id,
        sourcePath = "/audio/$id.m4a",
        sourceDurationMs = 20_000L,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        volume = volume,
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
    )

    private fun project(tracks: List<Track>) = Project(
        id = "p",
        name = "测试",
        createdAt = 1L,
        updatedAt = 2L,
        width = 720,
        height = 1280,
        fps = 30,
        tracks = tracks,
    )

    private fun filterOf(args: List<String>): String = args[args.indexOf("-filter_complex") + 1]

    @Test
    fun clipsAreConcatenatedInTimelineOrderWithTrimValues() {
        val project = project(
            listOf(
                Track(
                    "v", TrackKind.VIDEO, listOf(
                        video("b", 2_000, 1_000, 4_000),
                        video("a", 0, 500, 2_500),
                    ),
                ),
            ),
        )
        val args = TimelineExportPlan.build(project, "/out.mp4", emptyMap(), "")
        val filter = filterOf(args)

        val inputA = args.indexOf("/videos/a.mp4")
        val inputB = args.indexOf("/videos/b.mp4")
        assertTrue(inputA in 0 until inputB)

        assertTrue(filter.contains("trim=start=0.500:end=2.500,setpts=PTS-STARTPTS"))
        assertTrue(filter.contains("trim=start=1.000:end=4.000,setpts=PTS-STARTPTS"))
        assertTrue(filter.contains("concat=n=2:v=1:a=1"))
        assertTrue(filter.contains("scale=720:1280:force_original_aspect_ratio=decrease"))
        assertTrue(filter.contains("[0:a]atrim=start=0.500:end=2.500"))
        assertTrue(args.containsAll(listOf("-c:v", "libx264", "-c:a", "aac", "-movflags", "+faststart")))
        assertEquals("/out.mp4", args.last())
    }

    @Test
    fun transitionEmitsXfadeWithTheOverlapOffset() {
        val project = project(
            listOf(
                Track(
                    "v", TrackKind.VIDEO, listOf(
                        video("a", 0, 0, 3_000),
                        video("b", 3_000, 0, 3_000).copy(
                            transitionIn = Transition("DISSOLVE", 500),
                        ),
                    ),
                ),
            ),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        // The second clip starts blending 0.5 s before its own join, i.e. at
        // 2.5 s on the first input, and the pair loses exactly 0.5 s.
        assertTrue(
            filter.contains("xfade=transition=dissolve:duration=0.500:offset=2.500"),
        )
        assertTrue(filter.contains("acrossfade=d=0.500"))
        assertFalse(filter.contains("concat=n=2:v=1:a=1"))
        assertTrue(filter.contains("null[vcat]"))
    }

    @Test
    fun chainedTransitionsRecomputeTheNextOffset() {
        val project = project(
            listOf(
                Track(
                    "v", TrackKind.VIDEO, listOf(
                        video("a", 0, 0, 3_000),
                        video("b", 3_000, 0, 3_000).copy(
                            transitionIn = Transition("DISSOLVE", 500),
                        ),
                        video("c", 6_000, 0, 3_000).copy(
                            transitionIn = Transition("FADE", 500),
                        ),
                    ),
                ),
            ),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        // After the first dissolve the chain is 5.5 s long, so the second
        // blend starts at 5.0 s, not at the nominal 5.5 s.
        assertTrue(
            filter.contains("xfade=transition=dissolve:duration=0.500:offset=2.500"),
        )
        assertTrue(
            filter.contains("xfade=transition=fade:duration=0.500:offset=5.000"),
        )
    }

    @Test
    fun gapBeatsAHardCutWithoutTransitions() {
        val project = project(
            listOf(
                Track(
                    "v", TrackKind.VIDEO, listOf(
                        video("a", 0, 0, 3_000),
                        video("b", 3_000, 0, 3_000).copy(
                            transitionIn = Transition("SLIDE_LEFT", 400),
                        ),
                    ),
                ),
            ),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))
        assertTrue(filter.contains("xfade=transition=slideleft:duration=0.400:offset=2.600"))
    }

    @Test
    fun speedHalvesTheVideoAndUsesAtempo() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 2f)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        assertTrue(filter.contains("setpts=0.5*PTS"))
        assertTrue(filter.contains("atempo=2.0"))
        assertFalse(filter.contains("atempo=2.0,atempo=2.0"))
        assertTrue(filter.contains("trim=start=0.000:end=4.000"))
    }

    @Test
    fun halfSpeedUsesASingleAtempoStage() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 0.5f)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        // 0.5× is the floor of one atempo stage; chaining two would reach
        // 0.25× and desync the audio from the video.
        assertTrue(filter.contains("atempo=0.5"))
        assertFalse(filter.contains("atempo=0.5,atempo=0.5"))
        assertTrue(filter.contains("setpts=2*PTS"))
    }

    @Test
    fun fourTimesSpeedChainsTwoAtempoStages() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 4f)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        assertTrue(filter.contains("atempo=2.0,atempo=2.0"))
        assertTrue(filter.contains("setpts=0.25*PTS"))
    }

    @Test
    fun quarterSpeedChainsTwoAtempoStages() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 0.25f)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        assertTrue(filter.contains("atempo=0.5,atempo=0.5"))
        assertTrue(filter.contains("setpts=4*PTS"))
    }

    @Test
    fun oneAndAHalfSpeedUsesASingleStage() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 1.5f)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        assertTrue(filter.contains("atempo=1.5"))
        assertEquals(1, Regex("atempo=").findAll(filter).count())
    }

    @Test
    fun clipWithoutAudioSkipsAtempo() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000, speed = 2f)))),
        )
        val filter = filterOf(
            TimelineExportPlan.build(
                project,
                "/out.mp4",
                emptyMap(),
                "",
                silentSources = setOf("/videos/a.mp4"),
            ),
        )

        assertTrue(filter.contains("setpts=0.5*PTS"))
        assertFalse(filter.contains("atempo"))
    }

    @Test
    fun gapsBecomeBlackSilentSegments() {
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 1_000, 0, 1_000))),
            ),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))

        assertTrue(filter.contains("color=c=black:s=720x1280:r=30:d=1.000"))
        assertTrue(filter.contains("anullsrc=r=48000:cl=stereo,atrim=duration=1.000"))
        assertTrue(filter.contains("concat=n=2:v=1:a=1"))
    }

    @Test
    fun textWindowAndStickerWindowUseTimelineSeconds() {
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 6_000))),
                Track("t", TrackKind.TEXT, listOf(textClip("t1", 2_000, 2_000))),
                Track("s", TrackKind.STICKER, listOf(stickerClip("s1", 4_000, 1_500))),
            ),
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            mapOf("t1" to "/work/t.txt"),
            "/system/fonts/font.ttf",
        )
        val filter = filterOf(args)

        assertTrue(filter.contains("textfile='/work/t.txt'"))
        assertTrue(filter.contains("fontfile='/system/fonts/font.ttf'"))
        assertTrue(filter.contains("enable='between(t\\,2.000\\,4.000)'"))
        assertTrue(filter.contains("overlay="))
        assertTrue(filter.contains("between(t\\,4.000\\,5.500)"))
        assertTrue(args.contains("/work/sticker.png"))
        assertTrue(filter.contains("scale=180:180"))
        // The sticker track is below the text track, so it is composited
        // first and the text wins (issue #6 layer order).
        assertTrue(filter.contains("[vcat][st0]overlay="))
        assertTrue(filter.contains("x=(W*0.5)"))
        assertTrue(filter.contains("y=(H*0.5)"))
    }

    @Test
    fun everyPipVideoTrackIsOverlaidOnTheBaseChainInZOrder() {
        val base = video("a", 0, 0, 2_000)
        val mid = video("b", 0, 0, 2_000).copy(
            transform = Transform(scale = 0.5f, x = -0.5f, y = 0f, rotation = 45f, alpha = 0.8f),
        )
        val top = video("c", 0, 0, 2_000).copy(
            transform = Transform(scale = 0.25f, x = 0.4f, y = 0.4f),
        )
        val project = project(
            listOf(
                Track("v3", TrackKind.VIDEO, listOf(top)),
                Track("v2", TrackKind.VIDEO, listOf(mid)),
                Track("v1", TrackKind.VIDEO, listOf(base)),
            ),
        )
        val args = TimelineExportPlan.build(project, "/out.mp4", emptyMap(), "")
        val filter = filterOf(args)

        // All three sources are inputs, and every PIP picture reaches the
        // graph (issue #52). Input order is base then bottom-up PIP layers.
        val inputA = args.indexOf("/videos/a.mp4")
        val inputB = args.indexOf("/videos/b.mp4")
        val inputC = args.indexOf("/videos/c.mp4")
        assertTrue(inputA in 0 until inputB)
        assertTrue(inputB in 0 until inputC)
        // Bottom-most PIP layer (b) is composited first, then c on top.
        val overlayB = filter.indexOf("[vcat][vpx0]overlay=")
        val overlayC = filter.indexOf("[vp0][vpx1]overlay=")
        assertTrue(overlayB >= 0)
        assertTrue(overlayC > overlayB)
        // Geometry follows the preview: x/y are half-frame offsets (-1..1, +y
        // up) and RenderPlan centres at 0.5 + x/2 (issue #73), so x=-0.5 puts
        // the box at 0.25 of the frame and x=0.4 at 0.7. Scale multiplies the
        // fitted box and opacity becomes the alpha channel.
        assertTrue(filter.contains("x=(W*0.25)-(overlay_w/2)"))
        assertTrue(filter.contains("x=(W*0.7)-(overlay_w/2)"))
        assertTrue(filter.contains("scale=w=iw*0.5"))
        assertTrue(filter.contains("scale=w=iw*0.25"))
        assertTrue(filter.contains("rotate=a=45*PI/180"))
        assertTrue(filter.contains("colorchannelmixer=aa=0.8"))
    }

    @Test
    fun builtinStickerUsesTheRasterisedPngInput() {
        val sticker = Clip(
            id = "s1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 2_000L,
            timelineStartMs = 0L,
            stickerAsset = "builtin:arrow",
        )
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("s", TrackKind.STICKER, listOf(sticker)),
            ),
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            stickerImages = mapOf("s1" to "/work/tl-sticker-s1.png"),
        )
        assertTrue(args.contains("/work/tl-sticker-s1.png"))
        assertTrue(filterOf(args).contains("[1:v]scale=180:180"))
    }

    @Test
    fun stickerTrackBelowTextIsCompositedFirst() {
        val text = textClip("t1", 0, 2_000)
        val sticker = stickerClip("s1", 0, 2_000)
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("t", TrackKind.TEXT, listOf(text)),
                Track("s", TrackKind.STICKER, listOf(sticker)),
            ),
        )
        val filter = filterOf(
            TimelineExportPlan.build(
                project,
                "/out.mp4",
                mapOf("t1" to "/work/t.txt"),
                "/system/fonts/font.ttf",
            ),
        )
        // The lower sticker track is drawn before drawtext, so text wins.
        val stickerAt = filter.indexOf("[vcat][st0]overlay=")
        val textAt = filter.indexOf("drawtext=")
        assertTrue(stickerAt in 0 until textAt)
        assertTrue(filter.contains("[vo0]drawtext="))
    }

    @Test
    fun rotatedStickerKeepsItsCentre() {
        val sticker = stickerClip("s1", 1_000, 2_000).let { clip ->
            clip.copy(transform = clip.transform.copy(rotation = 30f, x = 0.1f, y = -0.2f))
        }
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 3_000))),
                Track("s", TrackKind.STICKER, listOf(sticker)),
            ),
        )
        val filter = filterOf(
            TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""),
        )
        assertTrue(filter.contains("rotate=a=30*PI/180:ow=rotw(30*PI/180)"))
        assertTrue(filter.contains("x=(W*0.6)-(overlay_w/2)"))
        assertTrue(filter.contains("y=(H*0.3)-(overlay_h/2)"))
        // The position expression must end with the ':' that separates it
        // from `enable=`, or ffmpeg reads one malformed expression (the bug a
        // plan-based helper introduced once; keep this assertion).
        assertTrue(filter.contains("y=(H*0.3)-(overlay_h/2):enable=between"))
        assertTrue(filter.contains("enable=between(t\\,1.000\\,3.000)"))
    }

    @Test
    fun textStyleReachesDrawtext() {
        val styled = textClip("t1", 0, 3_000).let { clip ->
            clip.copy(
                text = clip.text!!.copy(
                    strokePx = 2,
                    strokeColor = "#FF4D4F",
                    shadowPx = 4,
                    boxColor = "#000000",
                    boxPaddingPx = 8,
                    lineSpacing = 1.2f,
                    align = "center",
                ),
            )
        }
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 3_000))),
                Track("t", TrackKind.TEXT, listOf(styled)),
            ),
        ).copy(width = 1080, height = 1920)
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            mapOf("t1" to "/work/t.txt"),
            "/system/fonts/NotoSansCJK-Regular.ttc",
        )
        val filter = filterOf(args)

        assertTrue(filter.contains("fontfile='/system/fonts/NotoSansCJK-Regular.ttc'"))
        assertTrue(filter.contains("borderw=2"))
        assertTrue(filter.contains("bordercolor=0xFF4D4F@1.00"))
        assertTrue(filter.contains("shadowx=4"))
        assertTrue(filter.contains("box=1"))
        assertTrue(filter.contains("boxborderw=8"))
        assertTrue(filter.contains("line_spacing=1.2"))
        assertTrue(filter.contains("text_align=center"))
        assertTrue(filter.contains("fontcolor=0xFFD400@1.00"))
    }

    @Test
    fun perClipFontFamilyOverridesTheFallbackFont() {
        val serif = textClip("t1", 0, 2_000).let { clip ->
            clip.copy(text = clip.text!!.copy(fontFamily = "serif"))
        }
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("t", TrackKind.TEXT, listOf(serif)),
            ),
        )
        val filter = filterOf(
            TimelineExportPlan.build(
                project,
                "/out.mp4",
                mapOf("t1" to "/work/t.txt"),
                "",
                clipFonts = mapOf("t1" to "/system/fonts/NotoSerifCJK-Regular.ttc"),
            ),
        )
        assertTrue(filter.contains("fontfile='/system/fonts/NotoSerifCJK-Regular.ttc'"))
    }

    @Test
    fun audioTrackClipIsTrimmedDelayedAndMixed() {
        val music = audioClip(
            id = "m",
            start = 1_000,
            inMs = 500,
            outMs = 3_500,
            volume = 0.8f,
            fadeInMs = 500,
            fadeOutMs = 800,
        )
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 4_000))),
                Track("a", TrackKind.AUDIO, listOf(music)),
            ),
        )
        val args = TimelineExportPlan.build(project, "/out.mp4", emptyMap(), "")
        val filter = filterOf(args)

        // The audio file is the second input (after the video clip) and is
        // pre-trimmed with -ss/-t at the demuxer.
        assertTrue(args.containsAll(listOf("-ss", "0.500", "-t", "3.000", "-i", "/audio/m.m4a")))
        assertTrue(filter.contains("[1:a]asetpts=PTS-STARTPTS,volume=0.8"))
        assertTrue(filter.contains("afade=t=in:st=0:d=0.500"))
        assertTrue(filter.contains("afade=t=out:st=2.200:d=0.800"))
        assertTrue(filter.contains("adelay=1000|1000"))
        assertTrue(filter.contains("amix=inputs=2:normalize=0"))
        assertTrue(filter.contains("alimiter=limit=0.89"))
        assertTrue(args.contains("[aout]"))
    }

    @Test
    fun originalAudioOffFallsBackToAnWhenNothingElsePlays() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        ).copy(originalAudio = false)
        val args = TimelineExportPlan.build(project, "/out.mp4", emptyMap(), "")
        val filter = filterOf(args)

        assertTrue(args.contains("-an"))
        assertTrue(!args.contains("-c:a"))
        assertTrue(!filter.contains("amix"))
        // The video segment still provides a silent pad for the concat, and
        // that concat's now-unmapped [acat] must be drained: ffmpeg aborts on
        // an unconnected pad (regression found on device, issue #19b).
        assertTrue(filter.contains("anullsrc=r=48000:cl=stereo"))
        assertTrue(filter.contains("concat=n=1:v=1:a=1[vcat][acat]"))
        assertTrue(filter.contains("[acat]anullsink"))
    }

    @Test
    fun originalAudioOffKeepsAudioTracksPlaying() {
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("a", TrackKind.AUDIO, listOf(audioClip("m", 0, 0, 2_000))),
            ),
        ).copy(originalAudio = false)
        val args = TimelineExportPlan.build(project, "/out.mp4", emptyMap(), "")
        val filter = filterOf(args)

        assertTrue(!args.contains("-an"))
        assertTrue(filter.contains("amix=inputs=1:normalize=0"))
        assertTrue(filter.contains("adelay=0|0"))
        assertTrue(args.contains("[aout]"))
        // The video-sound concat bed is not in the mix when 原声 is off; its
        // pad must still be drained or ffmpeg refuses the graph (issue #19b).
        assertTrue(filter.contains("[acat]anullsink"))
    }

    @Test
    fun animatedTextSplitsAnimatedSpansIntoDrawtextSteps() {
        fun clipWith(enter: String, exit: String, loop: String = "NONE") =
            textClip("t1", 0, 2_000).let { clip ->
                clip.copy(
                    text = clip.text!!.copy(
                        enterAnim = enter,
                        exitAnim = exit,
                        loopAnim = loop,
                        animMs = 400,
                    ),
                )
            }
        fun drawtextCount(enter: String, exit: String, loop: String = "NONE"): Int {
            val project = project(
                listOf(
                    Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                    Track("t", TrackKind.TEXT, listOf(clipWith(enter, exit, loop))),
                ),
            )
            val filter = filterOf(
                TimelineExportPlan.build(
                    project,
                    "/out.mp4",
                    mapOf("t1" to "/work/t.txt"),
                    "/system/fonts/font.ttf",
                ),
            )
            return Regex("drawtext=").findAll(filter).count()
        }

        // No animation stays a single segment so old projects export the same.
        assertEquals(1, drawtextCount("NONE", "NONE"))
        // One ramp is six animMs/6 steps plus a rest step (#17); a loop-only
        // overlay samples the whole window in six.
        assertEquals(7, drawtextCount("FADE_TYPEWRITER", "NONE"))
        assertEquals(7, drawtextCount("RISE", "NONE"))
        assertEquals(7, drawtextCount("NONE", "FADE"))
        assertEquals(6, drawtextCount("NONE", "NONE", "BREATH"))
        // Segments chain through named pads and end at the mapped label.
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("t", TrackKind.TEXT, listOf(clipWith("RISE", "FADE"))),
            ),
        )
        val filter = filterOf(
            TimelineExportPlan.build(
                project,
                "/out.mp4",
                mapOf("t1" to "/work/t.txt"),
                "/system/fonts/font.ttf",
            ),
        )
        assertTrue(filter.contains("[dt1]drawtext="))
        assertTrue(filter.contains("[dt12]drawtext="))
        assertTrue(!filter.contains("[dt13]"))
        assertTrue(filter.contains("[vo0];"))
    }

    @Test
    fun animatedTextStepsCoverTheWindowWithoutGaps() {
        val steps = textAnimSteps(
            1_000, 2_200, 400,
            enter = true, exit = false, loop = false,
        ) { _, _ ->
            com.mymd.app.model.TextAnimFrame()
        }
        // animMs 400 over a 1.2 s window: 6 enter steps + 1 rest = 7 segments.
        assertEquals(7, steps.size)
        assertEquals(1_000L, steps.first().startMs)
        assertEquals(2_200L, steps.last().endMs)
        steps.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }

        val both = textAnimSteps(
            1_000, 4_000, 400,
            enter = true, exit = true, loop = false,
        ) { _, _ -> com.mymd.app.model.TextAnimFrame() }
        // 1.2 s enter + 1.2 s exit + rest = 13 segments over 3 s.
        assertEquals(13, both.size)
        assertEquals(4_000L, both.last().endMs)
        // A static window is one step over the whole range.
        val single = textAnimSteps(
            1_000, 2_200, 400,
            enter = false, exit = false, loop = false,
        ) { _, _ ->
            com.mymd.app.model.TextAnimFrame()
        }
        assertEquals(1, single.size)
        assertEquals(1_000L to 2_200L, single.first().startMs to single.first().endMs)
    }

    @Test
    fun emptyTextIsNotDrawn() {
        val empty = textClip("t1", 0, 2_000).let { clip ->
            clip.copy(text = clip.text!!.copy(text = ""))
        }
        val project = project(
            listOf(
                Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000))),
                Track("t", TrackKind.TEXT, listOf(empty)),
            ),
        )
        val filter = filterOf(
            TimelineExportPlan.build(project, "/out.mp4", mapOf("t1" to "/work/t.txt"), ""),
        )
        assertTrue(!filter.contains("drawtext"))
    }

    @Test
    fun silentAndImageSourcesGetSyntheticAudio() {
        val project = project(
            listOf(
                Track(
                    "v", TrackKind.VIDEO, listOf(
                        video("a", 0, 0, 2_000),
                        video("b", 2_000, 0, 1_000),
                    ),
                ),
            ),
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            silentSources = setOf("/videos/b.mp4"),
            imageSources = setOf("/videos/b.mp4"),
        )
        val filter = filterOf(args)

        assertTrue(args.containsAll(listOf("-loop", "1", "-t", "1.000")))
        assertTrue(filter.contains("anullsrc=r=48000:cl=stereo,atrim=duration=1.000"))
        assertTrue(filter.contains("[0:a]atrim"))
    }

    @Test
    fun singleClipStillProducesAConcat() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 1_000, 3_000)))),
        )
        val filter = filterOf(TimelineExportPlan.build(project, "/out.mp4", emptyMap(), ""))
        assertTrue(filter.contains("concat=n=1:v=1:a=1[vcat][acat]"))
        // The overlay/output chain follows the concat inside the same graph.
        assertTrue(filter.endsWith("[vout]"))
    }

    @Test
    fun exportStageMapsResolutionFpsAndBitrateToFfmpeg() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        ).copy(width = 1080, height = 1920)
        val settings = ExportSettings(
            resolution = ExportResolution.P1080,
            fps = 30,
            codec = ExportCodec.H264,
            bitrateMbps = 8,
            audioKbps = 192,
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            settings = settings,
        )
        val filter = filterOf(args)

        assertTrue(filter.contains("scale=1080:1920:force_original_aspect_ratio=decrease"))
        assertTrue(filter.contains("pad=1080:1920:(ow-iw)/2:(oh-ih)/2:color=black"))
        assertTrue(args.contains("-map"))
        assertTrue(args.contains("[vout]"))
        assertTrue(args.containsAll(listOf("-c:v", "libx264")))
        assertTrue(args.containsAll(listOf("-b:v", "8000k")))
        assertTrue(args.containsAll(listOf("-maxrate", "8000k")))
        assertTrue(args.containsAll(listOf("-bufsize", "16000k")))
        assertTrue(args.containsAll(listOf("-minrate", "8000k")))
        assertTrue(args.containsAll(listOf("-x264-params", "nal-hrd=cbr:force-cfr=1")))
        assertTrue(args.containsAll(listOf("-r", "30")))
        assertTrue(args.containsAll(listOf("-b:a", "192k")))
        assertTrue(args.containsAll(listOf("-movflags", "+faststart")))
    }

    @Test
    fun hevcPresetPicksTheHevcEncoder() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        ).copy(width = 1080, height = 1920)
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            settings = ExportSettings(codec = ExportCodec.HEVC, bitrateMbps = 8),
        )

        assertTrue(args.containsAll(listOf("-c:v", "hevc")))
        assertTrue(args.containsAll(listOf("-b:v", "8000k")))    }

    @Test
    fun p720PresetScalesTheOutputDownWithoutUpscaling() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        ).copy(width = 1080, height = 1920)
        val filter = filterOf(
            TimelineExportPlan.build(
                project,
                "/out.mp4",
                emptyMap(),
                "",
                settings = ExportSettings(resolution = ExportResolution.P720),
            ),
        )

        assertTrue(filter.contains("scale=720:1280:force_original_aspect_ratio=decrease"))
    }

    @Test
    fun autoBitrateWritesAComputedKiloBitrate() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        ).copy(width = 1080, height = 1920)
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            settings = ExportSettings(bitrateMbps = 0),
        )
        val bitrate = args[args.indexOf("-b:v") + 1]

        assertTrue(bitrate.endsWith("k"))
        assertTrue(bitrate.removeSuffix("k").toInt() in 2_000..20_000)
    }

    @Test
    fun originalFpsWritesTheProjectFrameRate() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            settings = ExportSettings(fps = 0),
        )

        assertTrue(args.containsAll(listOf("-r", project.fps.toString())))
        // The concat chain still runs at the project frame rate.
        assertTrue(filterOf(args).contains("fps=30"))
        // The output stage has no extra resample: -r already matches it.
        assertTrue(filterOf(args).contains("setsar=1,format=yuv420p[vout]"))
    }

    /**
     * A slower output must be resampled inside the graph, not left to `-r`:
     * x264/h264 pads one frame past the timeline when the output rate is
     * lower than the source, turning a 5 s project at 30 fps into 5.083 s at
     * 24 fps (issue #7).
     */
    @Test
    fun explicitFpsIsResampledInTheOutputStage() {
        val project = project(
            listOf(Track("v", TrackKind.VIDEO, listOf(video("a", 0, 0, 2_000)))),
        )
        val args = TimelineExportPlan.build(
            project,
            "/out.mp4",
            emptyMap(),
            "",
            settings = ExportSettings(fps = 24),
        )

        assertTrue(filterOf(args).contains("setsar=1,fps=24,format=yuv420p[vout]"))
        assertTrue(args.containsAll(listOf("-r", "24")))
    }
}
