package com.mymd.app.model

import org.junit.Assert.assertEquals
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
}
