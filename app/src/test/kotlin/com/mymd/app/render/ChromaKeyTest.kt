package com.mymd.app.render

import com.mymd.app.model.ChromaKey
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 色度抠图 model + RenderPlan hand-off (issue #101). The GL shader consumes
 * only the values the plan carries, so the plan must deliver the key to
 * video / PIP layers and nowhere else.
 */
class ChromaKeyTest {

    private fun clip(
        id: String,
        sourcePath: String = "/media/$id.mp4",
        chroma: ChromaKey? = ChromaKey(0x18E038, 73, 60, 67),
    ) = Clip(
        id = id,
        sourcePath = sourcePath,
        sourceDurationMs = 2_000L,
        inMs = 0L,
        outMs = 2_000L,
        timelineStartMs = 0L,
        chromaKey = chroma,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p",
        name = "p",
        createdAt = 0L,
        updatedAt = 0L,
        tracks = tracks.toList(),
    )

    @Test
    fun chromaKeyClampsAndNormalises() {
        val raw = ChromaKey(0xFF123456.toInt(), strength = 180, shadow = -4, spill = 99)
        val normalized = raw.normalized()
        assertEquals(0x123456, normalized.keyColor)
        assertEquals(100, normalized.strength)
        assertEquals(0, normalized.shadow)
        assertEquals(99, normalized.spill)
        assertEquals(ChromaKey.DEFAULT_KEY_COLOR, ChromaKey().keyColor)
    }

    @Test
    fun chromaKeyRoundTripsThroughProjectJson() {
        val chroma = ChromaKey(0x19E03A, 50, 30, 50)
        val original = project(
            Track(id = "v", kind = TrackKind.VIDEO, clips = listOf(clip("c", chroma = chroma))),
        )
        val restored = TimelineJson.decode(TimelineJson.encode(original))!!
            .tracks.single().clips.single()
        assertEquals(chroma, restored.chromaKey)
    }

    @Test
    fun oldProjectWithoutChromaKeyLoadsAsNull() {
        val text = TimelineJson.encode(
            project(Track(id = "v", kind = TrackKind.VIDEO, clips = listOf(clip("c", chroma = null)))),
        )
        assertEquals(false, text.contains("\"chromaKey\""))
        assertNull(TimelineJson.decode(text)!!.tracks.single().clips.single().chromaKey)
    }

    @Test
    fun planDeliversChromaKeyToVideoAndPipOnly() {
        val project = project(
            Track(id = "pip", kind = TrackKind.VIDEO, clips = listOf(clip("pip-clip"))),
            Track(id = "base", kind = TrackKind.VIDEO, clips = listOf(clip("base-clip"))),
            Track(
                id = "photo",
                kind = TrackKind.VIDEO,
                clips = listOf(
                    clip(
                        "photo-clip",
                        sourcePath = "/media/photo.png",
                        chroma = ChromaKey(0x00FF00, 50, 30, 50),
                    ),
                ),
            ),
        )
        val ops = RenderPlanBuilder.from(project, atMs = 500L).composeAt(500L)
        val byId = ops.associateBy { it.clipId }
        assertEquals(0x18E038, byId.getValue("base-clip").chromaKey?.keyColor)
        assertEquals(0x18E038, byId.getValue("pip-clip").chromaKey?.keyColor)
        assertNull(byId.getValue("photo-clip").chromaKey)
    }

    @Test
    fun zeroStrengthDropsTheKeyFromThePlan() {
        val project = project(
            Track(
                id = "v",
                kind = TrackKind.VIDEO,
                clips = listOf(clip("c", chroma = ChromaKey(0x00FF00, strength = 0))),
            ),
        )
        val op = RenderPlanBuilder.from(project, atMs = 500L).composeAt(500L).single()
        assertNull(op.chromaKey)
    }
}
