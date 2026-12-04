package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #23b: missing sources are dropped, everything else still exports. */
class MissingSourcesTest {

    private fun clip(id: String, path: String? = "/media/$id.mp4") = Clip(
        id = id,
        sourcePath = path.orEmpty(),
        sourceDurationMs = 5_000L,
        inMs = 0L,
        outMs = 5_000L,
        timelineStartMs = 0L,
        text = if (path == null) TextOverlay("文字") else null,
    )

    private fun project(vararg clips: Clip) = Project(
        id = "p",
        name = "工程",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = listOf(
            Track(id = "v", kind = TrackKind.VIDEO, clips = clips.toList()),
        ),
    )

    @Test
    fun missingVideoClipIsDropped() {
        val project = project(clip("a"), clip("b"))
        val filtered = project.withoutMissingSources { it.endsWith("a.mp4") }
        assertEquals(listOf("a"), filtered.tracks.first().clips.map { it.id })
    }

    @Test
    fun everythingPresentIsUnchanged() {
        val project = project(clip("a"), clip("b"))
        val filtered = project.withoutMissingSources { true }
        assertEquals(project, filtered)
    }

    @Test
    fun textAndStickerClipsSurviveWithoutFiles() {
        val text = clip("t", path = null)
        val sticker = Clip(
            id = "s",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 0L,
            stickerAsset = "builtin-arrow",
        )
        val project = Project(
            id = "p",
            name = "工程",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(
                Track(id = "t", kind = TrackKind.TEXT, clips = listOf(text)),
                Track(id = "s", kind = TrackKind.STICKER, clips = listOf(sticker)),
            ),
        )
        val filtered = project.withoutMissingSources { false }
        assertTrue(filtered.tracks.all { it.clips.isNotEmpty() })
    }

    @Test
    fun allMissingLeavesEmptyTracks() {
        val filtered = project(clip("a")).withoutMissingSources { false }
        assertTrue(filtered.tracks.all { it.clips.isEmpty() })
    }
}
