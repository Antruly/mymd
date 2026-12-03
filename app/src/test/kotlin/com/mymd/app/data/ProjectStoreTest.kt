package com.mymd.app.data

import com.mymd.app.model.Clip
import com.mymd.app.model.TextOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store(): ProjectStore {
        var clock = 1_000L
        return ProjectStore(File(temp.root, "projects")) { clock++ }
    }

    private fun clip(id: String, start: Long, outMs: Long) = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 10_000L,
        inMs = 0L,
        outMs = outMs,
        timelineStartMs = start,
    )

    @Test
    fun roundTripWithThreeClipsReloadsEqual() {
        val store = store()
        val project = store.create(
            name = "三片段",
            seedClips = listOf(clip("a", 0L, 1_000L), clip("b", 1_000L, 2_000L)),
        ).let { created ->
            created.copy(
                tracks = created.tracks.map { track ->
                    if (track.clips.isNotEmpty()) {
                        track.copy(
                            clips = track.clips + Clip(
                                id = "c",
                                sourcePath = "/tmp/c.mp4",
                                sourceDurationMs = 9_000L,
                                inMs = 1_000L,
                                outMs = 4_000L,
                                timelineStartMs = 3_000L,
                            ),
                        )
                    } else if (track.kind.name == "TEXT") {
                        track.copy(
                            clips = listOf(
                                clip("t", 0L, 500L).copy(text = TextOverlay("字幕", sizePx = 48)),
                            ),
                        )
                    } else {
                        track
                    }
                },
            )
        }
        val saved = store.save(project)
        val reloaded = store.load(saved.id)!!
        assertEquals(saved, reloaded)
        assertEquals(3, reloaded.tracks.first { it.kind.name == "VIDEO" }.clips.size)
        assertEquals("字幕", reloaded.tracks.first { it.kind.name == "TEXT" }.clips.single().text?.text)
        assertTrue(File(temp.root, "projects/${saved.id}.json").isFile)
    }

    @Test
    fun saveBumpsUpdatedAtAndLeavesNoTempFile() {
        val store = store()
        val created = store.create("工程")
        val saved = store.save(created)
        assertTrue(saved.updatedAt > created.updatedAt)
        val leftovers = File(temp.root, "projects").listFiles()!!.filter { it.name.endsWith(".tmp") }
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun corruptedFileLoadsAsNullAndIsSkippedByList() {
        val store = store()
        val good = store.create("好的工程")
        val dir = File(temp.root, "projects")
        File(dir, "bad.json").writeText("{ definitely not json")
        assertNull(store.load("bad"))
        assertEquals(listOf(good.id), store.list().map { it.id })
    }

    @Test
    fun duplicateCopiesClipsUnderANewId() {
        val store = store()
        val created = store.create("原工程", seedClips = listOf(clip("a", 0L, 2_000L)))
        val copy = store.duplicate(created.id)!!
        assertNotEquals(created.id, copy.id)
        assertTrue(copy.name.contains("副本"))
        val video = copy.tracks.first { it.kind.name == "VIDEO" }.clips
        assertEquals(listOf("a"), video.map { it.id })
        assertEquals(copy, store.load(copy.id))
        assertNull(store.duplicate("missing"))
    }

    @Test
    fun deleteRemovesTheProject() {
        val store = store()
        val created = store.create("待删除")
        assertTrue(store.delete(created.id))
        assertNull(store.load(created.id))
        assertFalse(store.delete(created.id))
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun listOrdersByUpdatedAtDescending() {
        val store = store()
        val first = store.create("一")
        val second = store.create("二")
        val latest = store.save(first)
        assertEquals(listOf(latest.id, second.id), store.list().map { it.id })
    }
}
