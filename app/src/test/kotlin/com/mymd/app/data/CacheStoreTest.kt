package com.mymd.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * Issue #74: cache accounting counts only cache, cleanup removes only cache,
 * and `projects/`, `media/` and `vault/` survive both scan and clearAll.
 */
class CacheStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val projects: File by lazy { File(temp.root, "projects").apply { mkdirs() } }
    private val media: File by lazy { File(temp.root, "media").apply { mkdirs() } }
    private val vault: File by lazy { File(temp.root, "vault").apply { mkdirs() } }
    private val work: File by lazy { File(temp.root, "work").apply { mkdirs() } }
    private val vaultEdit: File by lazy { File(temp.root, "cache/vault-edit").apply { mkdirs() } }

    private fun file(dir: File, name: String, size: Int): File {
        val target = File(dir, name)
        target.parentFile?.mkdirs()
        target.writeBytes(ByteArray(size) { (it % 251).toByte() })
        return target
    }

    private fun store() = CacheStore(
        projectsRoot = projects,
        workRoot = work,
        vaultEditRoot = vaultEdit,
        protectedRoots = listOf(projects, media, vault),
    )

    /** One draft with cache plus data that must survive every cleanup. */
    private fun seedProject(id: String = "p1") {
        val dir = File(projects, id).apply { mkdirs() }
        file(dir, "project.json", 120)
        file(dir, "media/clip.mp4", 400)
        file(dir, "assets/sticker.png", 80)
        file(dir, "thumbs/a.jpg", 100)
        file(dir, "thumbs/b.jpg", 60)
        file(dir, "waveform/c1.json", 50)
        file(dir, "proxy/proxy.mp4", 200)
    }

    @Test
    fun scanCountsEachCacheCategoryAndIgnoresDraftData() {
        seedProject()
        file(File(projects, ".trash/old"), "project.json", 30)
        file(File(projects, ".trash/old"), "thumbs/a.jpg", 70)
        file(work, "gl-export/a.mp4", 300)
        file(work, "export-cover.jpg", 40)
        file(vaultEdit, "entry.mp4", 90)
        file(media, "videos/kept.mp4", 1_000)
        file(vault, "blob.bin", 2_000)

        val report = store().scan()

        assertEquals(160L, report.usageOf(CacheCategory.THUMBNAILS).bytes)
        assertEquals(2, report.usageOf(CacheCategory.THUMBNAILS).files)
        assertEquals(50L, report.usageOf(CacheCategory.WAVEFORMS).bytes)
        assertEquals(200L, report.usageOf(CacheCategory.PROXIES).bytes)
        assertEquals(340L, report.usageOf(CacheCategory.EXPORT_TEMP).bytes)
        assertEquals(90L, report.usageOf(CacheCategory.VAULT_EDIT_TEMP).bytes)
        assertEquals(840L, report.totalBytes)
        assertEquals(7, report.totalFiles)
        // The recycler is a draft too; its thumbs are not counted.
        assertEquals(160L, report.usageOf(CacheCategory.THUMBNAILS).bytes)
    }

    @Test
    fun clearingOneCategoryLeavesTheDraftAndItsMediaIntact() {
        seedProject()
        val before = store().scan().usageOf(CacheCategory.THUMBNAILS)

        val freed = store().clear(CacheCategory.THUMBNAILS)

        assertEquals(before.bytes, freed)
        val dir = File(projects, "p1")
        assertFalse(File(dir, "thumbs").exists())
        assertTrue(File(dir, "project.json").isFile)
        assertTrue(File(dir, "media/clip.mp4").isFile)
        assertTrue(File(dir, "assets/sticker.png").isFile)
        assertTrue(File(dir, "waveform/c1.json").isFile)
        assertTrue(File(dir, "proxy/proxy.mp4").isFile)
    }

    @Test
    fun clearAllEmptiesEveryCacheButNeverTheProtectedRoots() {
        seedProject()
        file(File(projects, ".trash/old"), "project.json", 30)
        file(File(projects, ".trash/old"), "thumbs/a.jpg", 70)
        file(work, "gl-export/a.mp4", 300)
        file(vaultEdit, "entry.mp4", 90)
        val mediaFile = file(media, "videos/kept.mp4", 1_000)
        val vaultFile = file(vault, "blob.bin", 2_000)
        val draft = File(projects, "p1/project.json")

        val freed = store().clearAll()

        assertEquals(800L, freed)
        assertEquals(0L, store().scan().totalBytes)
        assertEquals(0, store().scan().totalFiles)

        // Drafts, user media and encrypted blobs are untouched.
        assertTrue(draft.isFile)
        assertEquals(120L, draft.length())
        assertTrue(File(projects, "p1/media/clip.mp4").isFile)
        assertTrue(File(projects, "p1/assets/sticker.png").isFile)
        assertTrue(mediaFile.isFile)
        assertTrue(vaultFile.isFile)
        assertTrue(projects.isDirectory)
        assertTrue(media.isDirectory)
        assertTrue(vault.isDirectory)
        // The recycle bin is not cache either.
        assertTrue(File(projects, ".trash/old/project.json").isFile)
        assertTrue(File(projects, ".trash/old/thumbs/a.jpg").isFile)
    }

    @Test
    fun protectedRootsAreRecognisedAndCacheDirsAreNarrowlyMatched() {
        val roots = listOf(projects, media, vault)
        assertTrue(CacheSafety.isProtectedRoot(projects, roots))
        assertTrue(CacheSafety.isProtectedRoot(File(projects, "../projects"), roots))
        assertFalse(CacheSafety.isProtectedRoot(File(projects, "p1/thumbs"), roots))

        val projectDir = File(projects, "p1").apply { mkdirs() }
        assertTrue(CacheSafety.isProjectCacheDir(File(projectDir, "thumbs"), projectDir, projects))
        assertTrue(CacheSafety.isProjectCacheDir(File(projectDir, "waveform"), projectDir, projects))
        assertTrue(CacheSafety.isProjectCacheDir(File(projectDir, "proxy"), projectDir, projects))
        assertFalse(CacheSafety.isProjectCacheDir(File(projectDir, "media"), projectDir, projects))
        assertFalse(CacheSafety.isProjectCacheDir(File(projectDir, "assets"), projectDir, projects))
        assertFalse(
            CacheSafety.isProjectCacheDir(
                File(File(projects, ".trash/old"), "thumbs"),
                File(projects, ".trash/old"),
                projects,
            ),
        )
    }

    @Test
    fun cleanupSkipsSymlinksAndPathsOutsideTheCacheDirs() {
        seedProject()
        file(media, "videos/kept.mp4", 500)
        file(work, "normal.tmp", 10)
        // A link in work/ pointing at a draft must not be followed.
        val escape = File(work, "escape")
        Files.createSymbolicLink(escape.toPath(), File(projects, "p1").toPath())
        // A project cache dir that is actually a link to media/ is skipped.
        val thumbs = File(projects, "p1/thumbs")
        assertTrue(thumbs.deleteRecursively())
        Files.createSymbolicLink(thumbs.toPath(), media.toPath())

        val store = store()
        store.clear(CacheCategory.EXPORT_TEMP)
        store.clear(CacheCategory.THUMBNAILS)

        assertTrue(File(projects, "p1/project.json").isFile)
        assertTrue(File(projects, "p1/media/clip.mp4").isFile)
        assertTrue(File(media, "videos/kept.mp4").isFile)
        assertFalse(File(work, "normal.tmp").exists())
        // The links themselves are left alone; their targets are untouched.
        assertTrue(escape.exists())
        assertTrue(thumbs.exists())
    }

    @Test
    fun runningExportBlocksWorkCleanupOnly() {
        seedProject()
        file(work, "gl-seg/a.mp4", 300)
        val store = CacheStore(
            projectsRoot = projects,
            workRoot = work,
            vaultEditRoot = vaultEdit,
            protectedRoots = listOf(projects, media, vault),
            exportRunning = { true },
        )

        assertEquals(0L, store.clear(CacheCategory.EXPORT_TEMP))
        assertTrue(File(work, "gl-seg/a.mp4").isFile)
        // Thumbnails are independent of the export, so they can still go.
        assertEquals(160L, store.clear(CacheCategory.THUMBNAILS))
    }

    @Test
    fun memoryAndSpaceHintsOnlyAppearWhenActuallyTight() {
        assertFalse(StoragePressure.isLowSpace(StoragePressure.LOW_SPACE_BYTES))
        assertTrue(StoragePressure.isLowSpace(StoragePressure.LOW_SPACE_BYTES - 1))
        assertFalse(StoragePressure.isLowMemory(500, 1_000, lowMemoryFlag = false))
        assertTrue(StoragePressure.isLowMemory(99, 1_000, lowMemoryFlag = false))
        assertTrue(StoragePressure.isLowMemory(500, 1_000, lowMemoryFlag = true))

        assertNull(StoragePressure.hint(false, false, "1.2 GB"))
        assertNotNull(StoragePressure.hint(true, false, "1.2 GB"))
        assertTrue(StoragePressure.hint(true, false, "1.2 GB")!!.contains("1.2 GB"))
        assertTrue(StoragePressure.hint(false, true, "800 MB")!!.contains("内存不足"))
        assertNull(StoragePressure.hint(true, true, ""))
    }
}

