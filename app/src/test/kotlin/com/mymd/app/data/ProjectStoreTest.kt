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
        assertTrue(File(temp.root, "projects/${saved.id}/project.json").isFile)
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
        assertTrue(copy.name.contains("复制"))
        val video = copy.tracks.first { it.kind.name == "VIDEO" }.clips
        assertEquals(listOf("a"), video.map { it.id })
        assertEquals(copy, store.load(copy.id))
        assertNull(store.duplicate("missing"))
    }

    @Test
    fun duplicateCopiesProjectMediaAndRepointsClips() {
        val store = store()
        val created = store.create("带素材", seedClips = listOf(clip("a", 0L, 2_000L)))
        val media = File(temp.root, "projects/${created.id}/media")
        media.mkdirs()
        val file = File(media, "clip.mp4").apply { writeText("video") }
        val withMedia = store.save(
            created.copy(
                tracks = created.tracks.map { track ->
                    if (track.kind.name == "VIDEO") {
                        track.copy(clips = track.clips.map { it.copy(sourcePath = file.absolutePath) })
                    } else {
                        track
                    }
                },
            ),
        )
        val copy = store.duplicate(withMedia.id)!!
        val copiedFile = File(temp.root, "projects/${copy.id}/media/clip.mp4")
        assertTrue(copiedFile.isFile)
        val source = copy.tracks.first { it.kind.name == "VIDEO" }.clips.single().sourcePath
        assertEquals(copiedFile.absolutePath, source)
        assertFalse(source.contains(withMedia.id))
    }

    @Test
    fun renameSanitisesSlashesEmojiAndLength() {
        val store = store()
        val created = store.create("原名")
        val slashed = store.rename(created.id, "a/b\\c")!!
        assertEquals("a b c", slashed.name)
        val emoji = store.rename(created.id, "夏日🎬vlog")!!
        assertEquals("夏日vlog", emoji.name)
        val long = store.rename(created.id, "工".repeat(50))!!
        assertEquals("工".repeat(40), long.name)
        assertEquals(40, long.name.codePointCount(0, long.name.length))
        assertEquals("未命名工程", store.rename(created.id, "   ")!!.name)
        // Stored, not just returned.
        assertEquals(long.name, store.rename(created.id, "工".repeat(50))!!.let { store.load(it.id)!!.name })
    }

    @Test
    fun deleteMovesToTrashAndRestoreBringsItBack() {
        val store = store()
        val created = store.create("待删除", seedClips = listOf(clip("a", 0L, 1_000L)))
        File(temp.root, "projects/${created.id}/media").mkdirs()
        val asset = File(temp.root, "projects/${created.id}/media/a.mp4").apply { writeText("x") }
        assertTrue(store.delete(created.id))
        assertNull(store.load(created.id))
        assertTrue(store.list().isEmpty())
        assertFalse(File(temp.root, "projects/${created.id}").exists())
        assertTrue(File(temp.root, "projects/.trash/${created.id}/project.json").isFile)

        val trash = store.listTrash()
        assertEquals(1, trash.size)
        assertEquals(created.name, trash.single().project.name)
        assertTrue(trash.single().deletedAt > 0L)

        val restored = store.restore(created.id)!!
        assertEquals(created.id, restored.id)
        assertEquals(created.name, restored.name)
        assertEquals(created.tracks, restored.tracks)
        assertTrue(asset.isFile)
        assertTrue(store.listTrash().isEmpty())
        assertEquals(listOf(created.id), store.list().map { it.id })
    }

    @Test
    fun restoreWithACollidingIdUsesAFreshOne() {
        val store = store()
        val first = store.create("一")
        assertTrue(store.delete(first.id))
        // A project with the same id exists again (e.g. imported while trashed).
        store.save(first)
        val restored = store.restore(first.id)!!
        assertNotEquals(first.id, restored.id)
        assertEquals(2, store.list().size)
        assertTrue(store.listTrash().isEmpty())
    }

    @Test
    fun purgeRemovesOneEntryAndExpiredEntriesAreDropped() {
        val store = store()
        val old = store.create("旧的")
        val fresh = store.create("新的")
        assertTrue(store.delete(old.id))
        assertTrue(store.delete(fresh.id))
        File(temp.root, "projects/.trash/${old.id}/deletedAt").writeText("${Long.MIN_VALUE / 2}")
        assertEquals(1, store.purgeExpired())
        assertTrue(store.listTrash().none { it.id == old.id })
        assertFalse(File(temp.root, "projects/.trash/${old.id}").exists())
        assertTrue(store.purge(fresh.id))
        assertTrue(store.listTrash().isEmpty())
    }

    @Test
    fun purgingAProjectAlsoDiscardsItsImportedStickerFiles() {
        val store = store()
        val created = store.create("带贴纸")
        val assets = store.assetsDir(created.id)
        val firstFrame = File(assets, "sticker.png").apply { writeText("png") }
        val animated = File(assets, "sticker.gif").apply { writeText("gif") }
        assertTrue(firstFrame.isFile && animated.isFile)
        assertTrue(store.delete(created.id))
        // Still restorable from the trash, assets included.
        assertTrue(File(temp.root, "projects/.trash/${created.id}/assets/sticker.png").isFile)
        assertTrue(store.purge(created.id))
        assertFalse(File(temp.root, "projects/.trash/${created.id}").exists())
        assertFalse(firstFrame.exists())
        assertFalse(animated.exists())
    }

    @Test
    fun openingTheStorePurgesExpiredTrash() {
        var clock = 1_000L
        val dir = File(temp.root, "projects")
        val first = ProjectStore(dir) { clock++ }
        val created = first.create("过期")
        assertTrue(first.delete(created.id))
        File(dir, ".trash/${created.id}/deletedAt").writeText("${Long.MIN_VALUE / 2}")
        val reopened = ProjectStore(dir) { clock++ }
        assertTrue(reopened.listTrash().isEmpty())
        assertFalse(File(dir, ".trash/${created.id}").exists())
    }

    @Test
    fun crashRecoveryPromotesTheTempFile() {
        val store = store()
        val created = store.create("崩溃恢复", seedClips = listOf(clip("a", 0L, 1_000L)))
        val projectFile = File(temp.root, "projects/${created.id}/project.json")
        val tempFile = File(temp.root, "projects/${created.id}/project.json.tmp")
        assertTrue(projectFile.renameTo(tempFile))

        val recovered = store.loadWithRecovery(created.id)!!
        assertTrue(recovered.recovered)
        assertEquals(created, recovered.project)
        assertTrue(projectFile.isFile)
        assertFalse(tempFile.exists())

        val plain = store.loadWithRecovery(created.id)!!
        assertFalse(plain.recovered)
    }

    @Test
    fun legacyFlatProjectIsMigrated() {
        val store = store()
        val created = store.create("旧布局")
        val dir = File(temp.root, "projects")
        val flat = File(dir, "${created.id}.json")
        assertTrue(File(dir, "${created.id}/project.json").renameTo(flat))
        File(dir, created.id).deleteRecursively()
        assertEquals(listOf(created.id), store.list().map { it.id })
        assertTrue(File(dir, "${created.id}/project.json").isFile)
        assertFalse(flat.exists())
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
    fun exportedAtRoundTripsAndNewProjectsAreDrafts() {
        val store = store()
        val created = store.create("草稿")
        assertNull(created.exportedAt)
        assertNull(store.load(created.id)!!.exportedAt)

        val saved = store.save(created.copy(exportedAt = 42_000L))
        assertEquals(42_000L, store.load(saved.id)!!.exportedAt)
    }

    @Test
    fun draftsFiltersProjectsThatHaveBeenExported() {
        val store = store()
        val draft = store.create("未导出")
        val exported = store.markExported(store.create("已导出").id)!!
        assertEquals(listOf(draft.id), store.drafts().map { it.id })
        assertEquals(listOf(draft.id, exported.id).sorted(), store.list().map { it.id }.sorted())
    }

    @Test
    fun markExportedStampsOnceAndIsIdempotent() {
        val store = store()
        val created = store.create("工程")
        val marked = store.markExported(created.id)!!
        assertTrue((marked.exportedAt ?: 0L) > 0L)
        val again = store.markExported(created.id)!!
        assertEquals(marked.exportedAt, again.exportedAt)
        assertNull(store.markExported("missing"))
    }

    @Test
    fun listOrdersByUpdatedAtDescending() {
        val store = store()
        val first = store.create("一")
        val second = store.create("二")
        val latest = store.save(first)
        assertEquals(listOf(latest.id, second.id), store.list().map { it.id })
    }

    @Test
    fun saveKeepsThreeVersionsAndPlayheadSavesDoNotConsumeSlots() {
        val store = store()
        var project = store.create("v0")
        for (i in 1..5) {
            project = store.save(project.copy(name = "v$i"))
        }
        val versions = store.versions(project.id)
        assertEquals(3, versions.size)
        assertEquals(listOf("v4", "v3", "v2"), versions.map { it.name })
        val versionFiles = File(temp.root, "projects/${project.id}/versions")
            .listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(3, versionFiles.size)

        val before = versions.map { it.name }
        store.savePlayhead(project.id, 4_200L)
        assertEquals(4_200L, store.load(project.id)!!.playheadMs)
        assertEquals(before, store.versions(project.id).map { it.name })
        assertEquals(3, File(temp.root, "projects/${project.id}/versions").listFiles()!!
            .count { it.name.endsWith(".json") })
    }

    @Test
    fun stagedVersionIsDetectedAndCanBeAcceptedOrDiscarded() {
        val store = store()
        val created = store.create("草稿", seedClips = listOf(clip("a", 0L, 1_000L)))
        val dir = File(temp.root, "projects/${created.id}")
        val edited = created.copy(name = "未保存修改", playheadMs = 123L)
        assertTrue(store.stageRecovery(edited))
        assertTrue(File(dir, "dirty").isFile)
        assertTrue(File(dir, "project.json.tmp").isFile)
        assertTrue(store.hasUnsaved(created.id))
        assertEquals(edited, store.pendingRecovery(created.id))
        assertEquals(
            listOf(PendingRecovery(created.id, edited)),
            store.pendingRecoveries(),
        )
        // The saved file is untouched until the user accepts the recovery.
        assertEquals("草稿", store.load(created.id)!!.name)
        val viaLoad = store.loadWithRecovery(created.id)!!
        assertTrue(viaLoad.recovered)
        assertEquals("未保存修改", viaLoad.project.name)

        val accepted = store.acceptRecovery(created.id)!!
        assertEquals("未保存修改", accepted.name)
        assertNull(store.pendingRecovery(created.id))
        assertFalse(File(dir, "project.json.tmp").exists())
        assertFalse(File(dir, "dirty").exists())
        assertEquals(1, store.versions(created.id).size)

        val again = accepted.copy(name = "再次修改")
        assertTrue(store.stageRecovery(again))
        assertEquals("再次修改", store.pendingRecovery(created.id)!!.name)
        store.discardRecovery(created.id)
        assertNull(store.pendingRecovery(created.id))
        assertEquals("未保存修改", store.load(created.id)!!.name)
    }

    @Test
    fun stagingAnUnchangedProjectIsNotOfferedAsRecovery() {
        val store = store()
        val created = store.create("草稿")
        assertTrue(store.stageRecovery(created))
        assertNull(store.pendingRecovery(created.id))
        assertTrue(store.pendingRecoveries().isEmpty())
    }

    @Test
    fun projectSizeCountsProjectDirectoryFiles() {
        val store = store()
        val created = store.create("大小")
        val media = File(temp.root, "projects/${created.id}/media")
        media.mkdirs()
        File(media, "clip.bin").writeBytes(ByteArray(4_096))
        val size = store.projectSizeBytes(created.id)
        assertTrue(size >= 4_096L)
        assertEquals(0L, store.projectSizeBytes("missing"))
    }
}
