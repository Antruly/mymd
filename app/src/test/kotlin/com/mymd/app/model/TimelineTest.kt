package com.mymd.app.model

import com.mymd.app.edit.ExportCodec
import com.mymd.app.edit.ExportResolution
import com.mymd.app.edit.ExportSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineTest {

    private fun videoClip(
        id: String,
        start: Long,
        inMs: Long = 0L,
        outMs: Long = 5_000L,
        speed: Float = 1f,
        source: String = "/tmp/$id.mp4",
    ) = Clip(
        id = id,
        sourcePath = source,
        sourceDurationMs = 10_000L,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        speed = speed,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p1",
        name = "测试工程",
        createdAt = 1L,
        updatedAt = 2L,
        tracks = tracks.toList(),
    )

    @Test
    fun emptyProjectHasZeroDuration() {
        assertEquals(0L, project().durationMs())
        assertEquals(0L, project(Track("t", TrackKind.VIDEO, emptyList())).durationMs())
    }

    @Test
    fun clipDurationFollowsSpeed() {
        val clip = videoClip("a", 0, inMs = 1_000, outMs = 5_000, speed = 2f)
        assertEquals(2_000L, clip.durationMs())
        assertEquals(2_000L, clip.endMs())
    }

    @Test
    fun projectDurationIsTheFurthestClipEndAcrossTracks() {
        val p = project(
            Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0, outMs = 2_000))),
            Track("t", TrackKind.TEXT, listOf(
                Clip(
                    id = "txt",
                    sourcePath = "",
                    sourceDurationMs = 0L,
                    inMs = 0L,
                    outMs = 6_000L,
                    timelineStartMs = 3_000L,
                    text = TextOverlay("你好"),
                ),
            )),
            Track("s", TrackKind.STICKER, listOf(
                Clip(
                    id = "st",
                    sourcePath = "",
                    sourceDurationMs = 0L,
                    inMs = 0L,
                    outMs = 1_000L,
                    timelineStartMs = 4_000L,
                    stickerPath = "/tmp/x.png",
                ),
            )),
        )
        assertEquals(9_000L, p.durationMs())
        assertEquals(6_000L, p.clipsOf(TrackKind.TEXT).single().durationMs())
    }

    @Test
    fun videoClipAtMapsTimelinePositionsAndGaps() {
        val p = project(
            Track("v", TrackKind.VIDEO, listOf(
                videoClip("a", 0, outMs = 1_000),
                videoClip("b", 2_000, outMs = 1_000),
            )),
        )
        assertEquals("a", p.videoClipAt(500)?.id)
        assertNull(p.videoClipAt(1_500))
        assertEquals("b", p.videoClipAt(2_500)?.id)
        assertNull(p.videoClipAt(3_000))
    }

    @Test
    fun overlaysAtReturnsOnlyClipsInsideTheirWindow() {
        val p = project(
            Track("t", TrackKind.TEXT, listOf(
                Clip(
                    id = "txt", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 1_000L, timelineStartMs = 0L,
                    text = TextOverlay("标题"),
                ),
            )),
            Track("s", TrackKind.STICKER, listOf(
                Clip(
                    id = "st", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 500L, timelineStartMs = 500L,
                    stickerPath = "/tmp/x.png",
                ),
            )),
        )
        assertEquals(listOf("txt"), p.overlaysAt(400).map { it.id })
        // Both windows overlap; overlaysAt follows TEXT then STICKER order.
        assertEquals(listOf("txt", "st"), p.overlaysAt(600).map { it.id })
        assertEquals(listOf("txt", "st"), p.overlaysAt(999).map { it.id })
        assertEquals(emptyList<String>(), p.overlaysAt(1_000).map { it.id })
    }

    @Test
    fun trackReflowPushesOverlapsWithoutMovingTheFirstClip() {
        val track = Track("v", TrackKind.VIDEO, listOf(
            videoClip("a", 0, outMs = 1_000),
            videoClip("b", 500, outMs = 1_000),
            videoClip("c", 500, outMs = 1_000),
        ))
        val reflowed = track.reflow().clips
        assertEquals(listOf(0L, 1_000L, 2_000L), reflowed.map { it.timelineStartMs })
    }

    @Test
    fun jsonRoundTripKeepsEveryField() {
        val p = Project(
            id = "abc",
            name = "旅行 剪辑",
            createdAt = 11L,
            updatedAt = 22L,
            width = 1280,
            height = 720,
            fps = 24,
            tracks = listOf(
                Track("v", TrackKind.VIDEO, listOf(
                    videoClip("a", 0, inMs = 500, outMs = 4_000, speed = 0.5f).copy(
                        volume = 0.8f,
                        transform = Transform(scale = 1.2f, x = 0.1f, y = -0.2f, rotation = 5f, alpha = 0.9f),
                    ),
                    videoClip("b", 7_000, inMs = 1_000, outMs = 3_000, speed = 2f),
                )),
                Track("t", TrackKind.TEXT, listOf(
                    Clip(
                        id = "txt", sourcePath = "", sourceDurationMs = 0L,
                        inMs = 0L, outMs = 2_500L, timelineStartMs = 1_000L,
                        text = TextOverlay("你好，世界", sizePx = 56, colorHex = "#FFD400", bold = true),
                    ),
                ), muted = true),
                Track("s", TrackKind.STICKER, listOf(
                    Clip(
                        id = "st", sourcePath = "", sourceDurationMs = 0L,
                        inMs = 0L, outMs = 1_200L, timelineStartMs = 3_000L,
                        stickerPath = "/tmp/sticker.png",
                        transform = Transform(scale = 0.8f, alpha = 0.7f),
                    ),
                )),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))
        assertEquals(p, decoded)
    }

    @Test
    fun transitionInRoundTripsThroughJson() {
        val withTransition = videoClip("a", 0).copy(
            transitionIn = Transition(kind = TransitionKind.SLIDE_LEFT, durationMs = 750),
        )
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("z", 0), withTransition)))
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        assertEquals(
            Transition("SLIDE_LEFT", 750),
            decoded.tracks.flatMap { it.clips }.first { it.id == "a" }.transitionIn,
        )
        // Old files have no key at all and must load unchanged.
        val old = """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,""" +
            """"tracks":[{"id":"v","kind":"VIDEO","clips":[{"id":"x","sourcePath":"/x.mp4",""" +
            """"sourceDurationMs":1000,"inMs":0,"outMs":1000,"timelineStartMs":0}]}]}"""
        assertNull(
            TimelineJson.decode(old)!!.tracks.single().clips.single().transitionIn,
        )
    }

    @Test
    fun corruptJsonDecodesToNull() {
        assertNull(TimelineJson.decode(""))
        assertNull(TimelineJson.decode("{ not json"))
        assertNull(TimelineJson.decode("""{"version":99,"id":"x"}"""))
        assertNull(TimelineJson.decode("""{"version":1}"""))
    }

    @Test
    fun jsonRoundTripKeepsEditorViewState() {
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0)))).copy(
            playheadMs = 1_234L,
            zoomPxPerSec = 213.5f,
            snapEnabled = false,
            previewRatio = 0.62f,
            pauseOnScrub = false,
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        assertEquals(1_234L, decoded.playheadMs)
        assertEquals(213.5f, decoded.zoomPxPerSec, 0.001f)
        assertEquals(false, decoded.snapEnabled)
        assertEquals(0.62f, decoded.previewRatio, 0.001f)
        assertEquals(false, decoded.pauseOnScrub)
    }

    @Test
    fun olderJsonGetsViewStateDefaults() {
        val json = """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,"tracks":[]}"""
        val decoded = TimelineJson.decode(json)!!
        assertEquals(0L, decoded.playheadMs)
        assertEquals(80f, decoded.zoomPxPerSec, 0.001f)
        assertEquals(true, decoded.snapEnabled)
        assertEquals(0.45f, decoded.previewRatio, 0.001f)
        assertEquals(true, decoded.pauseOnScrub)
        // Projects written before issue #21 get the preset defaults.
        assertEquals(ExportSettings(), decoded.exportSettings)
    }

    @Test
    fun exportedAtRoundTripsAndIsNullForLegacyProjects() {
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0))))
            .copy(exportedAt = 1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, TimelineJson.decode(TimelineJson.encode(p))!!.exportedAt)

        // Projects written before issue #32 have no field and stay drafts.
        val legacy =
            """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,"tracks":[]}"""
        assertNull(TimelineJson.decode(legacy)!!.exportedAt)
    }

    @Test
    fun exportSettingsRoundTripThroughJson() {
        val settings = ExportSettings(
            resolution = ExportResolution.P720,
            fps = 60,
            codec = ExportCodec.HEVC,
            bitrateMbps = 16,
            audioKbps = 256,
            name = "成片",
        )
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0))))
            .copy(exportSettings = settings)
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!

        assertEquals(settings, decoded.exportSettings)
    }

    @Test
    fun unsupportedStoredExportValuesAreNormalized() {
        val json = """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,""" +
            """"tracks":[],"exportSettings":{"resolution":"P480","fps":45,"codec":"HEVC",""" +
            """"bitrateMbps":7,"audioKbps":999,"name":""}}"""
        val settings = TimelineJson.decode(json)!!.exportSettings

        assertEquals(ExportResolution.P480, settings.resolution)
        assertEquals(0, settings.fps)
        assertEquals(ExportCodec.HEVC, settings.codec)
        assertEquals(8, settings.bitrateMbps)
        assertEquals(192, settings.audioKbps)
    }

    @Test
    fun storedZoomIsClampedOnRead() {
        val json = """{"version":1,"id":"p","name":"x","createdAt":0,"updatedAt":0,
            "zoomPxPerSec":9999.0,"tracks":[]}""".trimIndent()
        assertEquals(640f, TimelineJson.decode(json)!!.zoomPxPerSec, 0.001f)
    }

    @Test
    fun trackFlagsRoundTrip() {
        val p = project(
            Track("v", TrackKind.VIDEO, emptyList(), muted = true, visible = false, locked = true, name = "主视频"),
            Track("t", TrackKind.TEXT, emptyList()),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        assertEquals(p, decoded)
        assertEquals("主视频", decoded.tracks[0].name)
        assertEquals(true, decoded.tracks[0].locked)
        assertEquals(false, decoded.tracks[0].visible)
    }

    @Test
    fun moveTrackChangesCompositingOrder() {
        val p = project(
            Track("v1", TrackKind.VIDEO, emptyList()),
            Track("v2", TrackKind.VIDEO, emptyList()),
            Track("t", TrackKind.TEXT, emptyList()),
        )
        assertEquals(listOf("t", "v1", "v2"), p.moveTrack("t", 0).tracks.map { it.id })
        assertEquals(listOf("v2", "v1", "t"), p.moveTrack("v2", 0).tracks.map { it.id })
        // Out-of-range moves are ignored.
        assertEquals(p.tracks.map { it.id }, p.moveTrack("v2", 9).tracks.map { it.id })
    }

    @Test
    fun splitClipAtKeepsBothHalves() {
        val p = project(Track("v", TrackKind.VIDEO, listOf(videoClip("a", 2_000, inMs = 1_000, outMs = 5_000))))
        val (next, rightId) = p.splitClipAt("a", atMs = 4_000, newId = "b")
        assertEquals("b", rightId)
        val clips = next.tracks.single().clips
        assertEquals(listOf("a", "b"), clips.map { it.id })
        assertEquals(3_000L, clips[0].outMs)
        assertEquals(2_000L, clips[0].timelineStartMs)
        assertEquals(3_000L, clips[1].inMs)
        assertEquals(4_000L, clips[1].timelineStartMs)
        // Outside the clip nothing happens.
        assertEquals(p, p.splitClipAt("a", atMs = 2_000, newId = "c").first)
        assertNull(p.splitClipAt("a", atMs = 1_000, newId = "c").second)
    }

    @Test
    fun insertClipAfterPlacesCopyNextToOrigin() {
        val track = Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0), videoClip("b", 5_000)))
        val p = project(track)
        val copy = videoClip("a-copy", 0)
        val next = p.insertClipAfter("a", copy)
        assertEquals(listOf("a", "a-copy", "b"), next.tracks.single().clips.map { it.id })
    }

    @Test
    fun hiddenTrackClipsAreNotOverlaid() {
        val p = project(
            Track("t", TrackKind.TEXT, listOf(
                Clip(
                    id = "txt", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 5_000L, timelineStartMs = 0L,
                    text = TextOverlay("标题"),
                ),
            ), visible = false),
        )
        assertEquals(emptyList<String>(), p.overlaysAt(1_000).map { it.id })
    }

    @Test
    fun legacyTextJsonLoadsStyleDefaults() {
        // A project saved before issue #5 only carries text/sizePx/colorHex/bold.
        val json = """
            {"version":1,"id":"p","name":"旧工程","createdAt":0,"updatedAt":0,
             "tracks":[{"id":"t","kind":"TEXT","clips":[{
               "id":"txt","sourcePath":"","sourceDurationMs":0,"inMs":0,"outMs":3000,
               "timelineStartMs":0,
               "text":{"text":"旧字幕","sizePx":48,"colorHex":"#FFD400","bold":false}
             }]}]}
        """.trimIndent()
        val decoded = TimelineJson.decode(json)!!
        val text = decoded.tracks.single().clips.single().text!!
        assertEquals("旧字幕", text.text)
        assertEquals(48, text.sizePx)
        assertEquals("#FFD400", text.colorHex)
        assertEquals(false, text.bold)
        assertEquals("sans", text.fontFamily)
        assertEquals(false, text.italic)
        assertEquals(0, text.strokePx)
        assertEquals("#000000", text.strokeColor)
        assertEquals(0, text.shadowPx)
        assertEquals("#000000", text.shadowColor)
        assertEquals(null, text.boxColor)
        assertEquals(12, text.boxPaddingPx)
        assertEquals("center", text.align)
        assertEquals(1.0f, text.lineSpacing, 0.0001f)
        assertEquals(0.9f, text.maxWidthFrac, 0.0001f)
    }

    @Test
    fun textStylesRoundTrip() {
        val style = TextOverlay(
            text = "样式",
            sizePx = 64,
            colorHex = "#00E5FF",
            fontFamily = "serif",
            bold = false,
            italic = true,
            strokePx = 3,
            strokeColor = "#FF4D4F",
            shadowPx = 6,
            shadowColor = "#4CAF50",
            boxColor = "#000000",
            boxPaddingPx = 20,
            align = "right",
            lineSpacing = 1.3f,
            maxWidthFrac = 0.6f,
        )
        val p = project(
            Track("t", TrackKind.TEXT, listOf(
                Clip(
                    id = "txt", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 3_000L, timelineStartMs = 0L,
                    text = style,
                ),
            )),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        assertEquals(style, decoded.tracks.single().clips.single().text)
    }

    @Test
    fun builtinStickerIdRoundTripsThroughJson() {
        val p = project(
            Track("s", TrackKind.STICKER, listOf(
                Clip(
                    id = "st", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 2_000L, timelineStartMs = 500L,
                    stickerAsset = "builtin:star",
                    transform = Transform(scale = 0.8f, x = 0.1f, y = -0.2f, rotation = 12f, alpha = 0.9f),
                ),
            )),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        val clip = decoded.tracks.single().clips.single()
        assertEquals("builtin:star", clip.stickerAsset)
        assertNull(clip.stickerPath)
        assertEquals(p, decoded)
    }

    @Test
    fun importedStickerKeepsItsFilePathAndNoBundledId() {
        val p = project(
            Track("s", TrackKind.STICKER, listOf(
                Clip(
                    id = "st", sourcePath = "", sourceDurationMs = 0L,
                    inMs = 0L, outMs = 2_000L, timelineStartMs = 0L,
                    stickerPath = "/projects/p/assets/uuid.png",
                ),
            )),
        )
        val clip = TimelineJson.decode(TimelineJson.encode(p))!!.tracks.single().clips.single()
        assertEquals("/projects/p/assets/uuid.png", clip.stickerPath)
        assertNull(clip.stickerAsset)
    }

    @Test
    fun overlayDrawOrderIsTheReverseOfTrackOrder() {
        val text = Clip(
            id = "txt", sourcePath = "", sourceDurationMs = 0L,
            inMs = 0L, outMs = 5_000L, timelineStartMs = 0L,
            text = TextOverlay("标题"),
        )
        val sticker = Clip(
            id = "st", sourcePath = "", sourceDurationMs = 0L,
            inMs = 0L, outMs = 5_000L, timelineStartMs = 0L,
            stickerAsset = "builtin:check",
        )
        val p = project(
            Track("t", TrackKind.TEXT, listOf(text)),
            Track("s", TrackKind.STICKER, listOf(sticker)),
        )
        // The text track is first, so it is drawn last and wins.
        assertEquals(listOf("st", "txt"), p.overlayClipsInDrawOrder().map { it.id })
        assertEquals(listOf("st", "txt"), p.overlayClipsInDrawOrderAt(1_000).map { it.id })
        // The selection/top-first helper keeps track order.
        assertEquals(listOf("txt", "st"), p.overlaysAt(1_000).map { it.id })
    }

    @Test
    fun audioFieldsRoundTripThroughJson() {
        val p = project(
            Track(
                "v", TrackKind.VIDEO,
                listOf(
                    videoClip("a", 0).copy(
                        volume = 1.5f,
                        muted = true,
                        fadeInMs = 800,
                        fadeOutMs = 2_500,
                    ),
                ),
            ),
            Track("a", TrackKind.AUDIO, listOf(videoClip("music", 0, source = "/tmp/m.m4a"))),
        ).copy(originalAudio = false)

        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        assertEquals(p, decoded)
        val clip = decoded.tracks.first().clips.single()
        assertEquals(1.5f, clip.volume, 0.0001f)
        assertEquals(true, clip.muted)
        assertEquals(800, clip.fadeInMs)
        assertEquals(2_500, clip.fadeOutMs)
        assertEquals(false, decoded.originalAudio)
    }

    @Test
    fun legacyJsonWithoutAudioFieldsLoadsSpecDefaults() {
        // A project written before issue #19: no originalAudio and no audio
        // fields on the clip. Decoding must keep the old behaviour (sound on).
        val legacy = """
            {"version":1,"id":"old","name":"旧工程","createdAt":1,"updatedAt":2,
             "tracks":[{"id":"v","kind":"VIDEO","clips":[
               {"id":"c","sourcePath":"/tmp/c.mp4","sourceDurationMs":5000,
                "inMs":0,"outMs":5000,"timelineStartMs":0,"speed":1.0,"volume":0.8}]}]}
        """.trimIndent()

        val p = TimelineJson.decode(legacy)!!
        assertEquals(true, p.originalAudio)
        val clip = p.tracks.single().clips.single()
        assertEquals(0.8f, clip.volume, 0.0001f)
        assertFalse(clip.muted)
        assertEquals(0, clip.fadeInMs)
        assertEquals(0, clip.fadeOutMs)
    }

    @Test
    fun wrapTextHonoursExplicitBreaksAndMaxWidth() {
        val measure = { s: String -> s.length.toFloat() * 10f }
        assertEquals(listOf("ab", "cdef"), wrapTextLines("ab\ncdef", 100f, measure))
        // 15 chars would exceed 120: wrap at the last space before the limit.
        assertEquals(
            listOf("hello world", "again"),
            wrapTextLines("hello world again", 120f, measure),
        )
        // A long word breaks at the limit instead of overflowing.
        assertEquals(listOf("abcdefghij", "k"), wrapTextLines("abcdefghijk", 100f, measure))
    }

    // --- speed (EDITOR-SPEC §5.3, issue #15) ------------------------------

    @Test
    fun withSpeedClampsToTheSupportedRange() {
        val clip = videoClip("a", 0)
        assertEquals(0.25f, clip.withSpeed(0.1f).speed, 0.0001f)
        assertEquals(4f, clip.withSpeed(10f).speed, 0.0001f)
        assertEquals(1.5f, clip.withSpeed(1.5f).speed, 0.0001f)
        // Non-finite input keeps the current rate instead of producing NaNs.
        assertEquals(1f, clip.withSpeed(Float.NaN).speed, 0.0001f)
    }

    @Test
    fun withSpeedRetimesKeyframesOntoTheSameTimelinePositions() {
        val clip = videoClip("a", 0, outMs = 4_000).copy(
            keyframes = listOf(Keyframe(atMs = 200, property = "alpha", value = 1f)),
        )
        // The key sits 200 ms in at 1x; at 2x it must sit at local 400 so it
        // still shows 200 ms into the clip on the timeline (issue #15).
        assertEquals(400L, clip.withSpeed(2f).keyframes.single().atMs)
        assertEquals(2_000L, clip.withSpeed(2f).durationMs())
    }

    @Test
    fun respeedKeepsTheStartAndLeavesFollowingClipsAlone() {
        val track = Track(
            "v",
            TrackKind.VIDEO,
            listOf(videoClip("a", 0), videoClip("b", 5_000)),
        )
        val next = project(track).copy(snapEnabled = false).respeedClip("a", 2f)
        val clips = next.tracks.single().clips
        assertEquals(0L, clips[0].timelineStartMs)
        assertEquals(2_500L, clips[0].endMs())
        // 磁吸 off: the follower does not move with the shortened right edge.
        assertEquals(5_000L, clips[1].timelineStartMs)
    }

    @Test
    fun respeedWithSnapMovesFollowingClipsByTheSameDelta() {
        val track = Track(
            "v",
            TrackKind.VIDEO,
            listOf(videoClip("a", 0), videoClip("b", 5_000)),
        )
        val slower = project(track).copy(snapEnabled = true).respeedClip("a", 0.5f)
        val clips = slower.tracks.single().clips
        assertEquals(10_000L, clips[0].endMs())
        assertEquals(10_000L, clips[1].timelineStartMs)
        val faster = project(track).copy(snapEnabled = true).respeedClip("a", 2f)
        assertEquals(2_500L, faster.tracks.single().clips[1].timelineStartMs)
    }

    @Test
    fun splitAtSpeedUsesSourceTimeForTheCut() {
        // 2x clip: 1 s of timeline is 2 s of source; input starts at 0.
        val clip = videoClip("a", start = 2_000, inMs = 0, outMs = 8_000, speed = 2f)
        val p = project(Track("v", TrackKind.VIDEO, listOf(clip)))
        val (next, rightId) = p.splitClipAt("a", atMs = 3_000, newId = "b")
        assertEquals("b", rightId)
        val clips = next.tracks.single().clips
        // 1 s into the timeline is 2 s into the source.
        assertEquals(2_000L, clips[0].outMs)
        assertEquals(1_000L, clips[0].durationMs())
        assertEquals(2_000L, clips[1].inMs)
        assertEquals(3_000L, clips[1].durationMs())
    }

    @Test
    fun speedRoundTripsThroughJsonWithinTheRange() {
        val p = project(
            Track("v", TrackKind.VIDEO, listOf(videoClip("a", 0).copy(speed = 3f))),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))
        assertEquals(3f, decoded!!.tracks.single().clips.single().speed, 0.0001f)
    }

    @Test
    fun textAnimationPresetsRoundTripThroughJson() {
        val clip = videoClip("a", 0).copy(
            text = TextOverlay(
                text = "标题",
                enterAnim = TextAnim.RISE,
                exitAnim = TextAnim.SHRINK,
                loopAnim = TextAnim.BREATH,
                animMs = 750,
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(project(Track("t", TrackKind.TEXT, listOf(clip)))))
        val text = decoded!!.tracks.single().clips.single().text!!
        assertEquals(TextAnim.RISE, text.enterAnim)
        assertEquals(TextAnim.SHRINK, text.exitAnim)
        assertEquals(TextAnim.BREATH, text.loopAnim)
        assertEquals(750, text.animMs)
    }

    @Test
    fun textAnimationFieldsDefaultAndClamp() {
        // Old projects have no animation fields at all.
        val old = TextOverlay("标题")
        assertEquals(TextAnim.NONE, old.enterAnim)
        assertEquals(TextAnim.NONE, old.exitAnim)
        assertEquals(TextAnim.NONE, old.loopAnim)
        assertEquals(DEFAULT_TEXT_ANIM_MS, old.animMs)

        val clip = videoClip("a", 0).copy(text = old.copy(animMs = 9_999, enterAnim = "BOGUS"))
        val decoded = TimelineJson.decode(TimelineJson.encode(project(Track("t", TrackKind.TEXT, listOf(clip)))))
        val text = decoded!!.tracks.single().clips.single().text!!
        assertEquals(MAX_TEXT_ANIM_MS, text.animMs)
        assertEquals(TextAnim.NONE, text.enterAnim)
    }

    @Test
    fun enterAnimationRunsOverTheFirstAnimWindow() {
        val text = TextOverlay("标题", enterAnim = TextAnim.FADE_TYPEWRITER, animMs = 400)
        val start = textAnimAt(text, 0L, 3_000L)
        assertEquals(0f, start.alpha, 0.001f)
        assertEquals(0f, start.charFraction, 0.001f)
        val middle = textAnimAt(text, 200L, 3_000L)
        assertEquals(0.5f, middle.alpha, 0.001f)
        assertEquals(0.5f, middle.charFraction, 0.01f)
        val done = textAnimAt(text, 500L, 3_000L)
        assertEquals(1f, done.alpha, 0.001f)
        assertEquals(1f, done.charFraction, 0.001f)
    }

    @Test
    fun riseStartsBelowAndExitEndsAbove() {
        val enter = TextOverlay("标题", enterAnim = TextAnim.RISE)
        assertEquals(TEXT_ANIM_RISE_DP, textAnimAt(enter, 0L, 3_000L).riseDp, 0.001f)
        assertEquals(0f, textAnimAt(enter, 400L, 3_000L).riseDp, 0.001f)

        val exit = TextOverlay("标题", exitAnim = TextAnim.RISE)
        assertEquals(0f, textAnimAt(exit, 1_000L, 3_000L).riseDp, 0.001f)
        assertEquals(-TEXT_ANIM_RISE_DP, textAnimAt(exit, 3_000L, 3_000L).riseDp, 0.001f)
    }

    @Test
    fun loopAnimationStaysWithinItsBounds() {
        val breath = TextOverlay("标题", loopAnim = TextAnim.BREATH)
        // A full 2 s period returns to rest; the quarter period is the peak.
        assertEquals(1f, textAnimAt(breath, 0L, 5_000L).scale, 0.001f)
        assertEquals(1.02f, textAnimAt(breath, 500L, 5_000L).scale, 0.001f)
        assertEquals(1f, textAnimAt(breath, 2_000L, 5_000L).scale, 0.001f)

        val shake = TextOverlay("标题", loopAnim = TextAnim.SHAKE)
        val values = (0..2000 step 10).map { textAnimAt(shake, it.toLong(), 5_000L).shakeDp }
        assertEquals(2f, values.maxOrNull()!!, 0.05f)
        assertEquals(-2f, values.minOrNull()!!, 0.05f)
    }
}
