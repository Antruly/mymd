package com.mymd.app.data

import com.mymd.app.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Plaintext recycle bin (issue #33): move, restore, batch restore and age
 * purge, plus the path checks that keep every operation inside `media/`.
 */
class MediaTrashTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var clock = 1_000_000L
    private val mediaRoot: File by lazy {
        File(temp.root, "media").apply {
            File(this, "videos").mkdirs()
            File(this, "photos").mkdirs()
            File(this, "audio").mkdirs()
        }
    }

    private fun trash() = MediaTrash(mediaRoot) { clock }

    private fun mediaFile(dir: String, name: String, content: String = "payload"): File {
        val file = File(File(mediaRoot, dir), name)
        file.writeText(content)
        return file
    }

    @Test
    fun moveToTrashRemovesTheFileAndKeepsItsName() {
        val source = mediaFile("videos", "clip.mp4", "video-bytes")
        val store = trash()

        val id = store.moveToTrash(source)

        assertNotNull(id)
        assertFalse(source.exists())
        val entry = store.list().single()
        assertEquals("clip.mp4", entry.fileName)
        assertEquals("video-bytes".length.toLong(), entry.sizeBytes)
        assertEquals(MediaKind.VIDEO, entry.kind)
        assertEquals(clock, entry.deletedAt)
        assertEquals(clock + MediaTrash.RETENTION_MS, entry.expiresAt)
        // The original folder is recorded, not the bin.
        assertTrue(File(File(mediaRoot, ".trash"), id!!).isDirectory)
    }

    @Test
    fun restorePutsTheFileBackInItsOriginalFolder() {
        val source = mediaFile("photos", "cat.jpg")
        val store = trash()
        val id = store.moveToTrash(source)!!

        val restored = store.restore(id)

        assertEquals(source.absoluteFile, restored!!.absoluteFile)
        assertTrue(source.isFile)
        assertEquals("payload", source.readText())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun batchRestoreKeepsEveryFileName() {
        val video = mediaFile("videos", "a.mp4")
        val photo = mediaFile("photos", "b.png")
        val audio = mediaFile("audio", "c.mp3")
        val store = trash()
        val ids = listOf(video, photo, audio).mapNotNull { store.moveToTrash(it) }
        assertTrue(store.list().isEmpty().not())
        assertEquals(3, store.list().size)

        val restored = store.restoreAll(ids)

        assertEquals(3, restored.size)
        assertTrue(video.isFile)
        assertTrue(photo.isFile)
        assertTrue(audio.isFile)
        assertEquals(listOf("a.mp4", "b.png", "c.mp3"), restored.map { it.name }.sorted())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun restoreDoesNotOverwriteAnExistingFile() {
        val source = mediaFile("photos", "cat.jpg", "old")
        val store = trash()
        val id = store.moveToTrash(source)!!
        mediaFile("photos", "cat.jpg", "new")

        val restored = store.restore(id)!!

        assertEquals("cat (1).jpg", restored.name)
        assertEquals("old", restored.readText())
        assertEquals("new", File(File(mediaRoot, "photos"), "cat.jpg").readText())
    }

    @Test
    fun purgeExpiredRewritesTheBinByAge() {
        val oldFile = mediaFile("videos", "old.mp4")
        val freshFile = mediaFile("photos", "fresh.jpg")
        val store = trash()
        val oldId = store.moveToTrash(oldFile)!!
        clock += MediaTrash.RETENTION_MS - 1
        val freshId = store.moveToTrash(freshFile)!!

        assertEquals(0, store.purgeExpired())
        clock += 2
        assertEquals(1, store.purgeExpired())

        assertEquals(listOf(freshId), store.list().map { it.id })
        assertFalse(oldFile.exists())
        assertFalse(File(File(mediaRoot, ".trash"), oldId).exists())
    }

    @Test
    fun purgeExpiredRunsWhenTheStoreIsOpened() {
        val source = mediaFile("audio", "gone.mp3")
        trash().moveToTrash(source)
        clock += MediaTrash.RETENTION_MS + 1

        val reopened = trash()

        assertTrue(reopened.list().isEmpty())
        assertTrue(File(mediaRoot, ".trash").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun permanentPurgeRemovesThePayload() {
        val source = mediaFile("videos", "clip.mp4")
        val store = trash()
        val id = store.moveToTrash(source)!!

        assertTrue(store.purge(id))
        assertFalse(File(File(mediaRoot, ".trash"), id).exists())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun refusesFilesOutsideTheMediaRoot() {
        val outside = File(temp.root, "outside.mp4").apply { writeText("x") }

        assertNull(trash().moveToTrash(outside))
        assertTrue(outside.isFile)
        assertTrue(trash().list().isEmpty())
    }

    @Test
    fun refusesToRebinSomethingAlreadyInTheBin() {
        val source = mediaFile("videos", "clip.mp4")
        val store = trash()
        val id = store.moveToTrash(source)!!
        val binned = File(File(File(mediaRoot, ".trash"), id), "clip.mp4")

        assertNull(store.moveToTrash(binned))
        assertEquals(1, store.list().size)
    }

    @Test
    fun tamperedOriginCannotEscapeTheMediaRoot() {
        val source = mediaFile("videos", "clip.mp4")
        val store = trash()
        val id = store.moveToTrash(source)!!
        // Point the recorded origin at a sibling of media/, as a corrupted or
        // tampered metadata file might.
        File(File(File(mediaRoot, ".trash"), id), MediaTrash.META_FILE)
            .writeText("${clock}\n../escape")

        assertNull(store.restore(id))
        assertEquals(1, store.list().size)
        assertFalse(File(temp.root, "escape").exists())
    }

    @Test
    fun unsafeTrashIdsAreIgnored() {
        val store = trash()
        assertNull(store.restore("../../etc/passwd"))
        assertFalse(store.purge(".."))
        assertNull(store.moveToTrash(File(mediaRoot, "videos/missing.mp4")))
    }

    @Test
    fun countsAreGroupedPerKind() {
        val store = trash()
        store.moveToTrash(mediaFile("videos", "a.mp4"))
        store.moveToTrash(mediaFile("videos", "b.mkv"))
        store.moveToTrash(mediaFile("photos", "c.png"))

        assertEquals(
            mapOf(MediaKind.VIDEO to 2, MediaKind.PHOTO to 1),
            store.counts(),
        )
    }
}
