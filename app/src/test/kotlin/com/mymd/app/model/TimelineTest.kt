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
}
