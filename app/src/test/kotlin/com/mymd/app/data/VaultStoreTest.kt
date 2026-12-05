package com.mymd.app.data

import com.mymd.app.crypto.VaultCrypto
import com.mymd.app.model.VaultEntry
import com.mymd.app.model.VaultFolder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Index JSON compatibility: `originDir` must survive a round trip and older
 * indexes (field absent) must still load with a null origin.
 */
class VaultStoreTest {

    private fun entry(
        blob: String,
        origin: String? = null,
        folderId: String? = null,
        addedAt: Long = 1L,
        trashedAt: Long? = null,
    ) = VaultEntry(
        blobName = blob,
        alias = "保险箱视频 01",
        sizeBytes = 10L,
        durationMs = 0L,
        isVideo = true,
        addedAt = addedAt,
        folderId = folderId,
        trashedAt = trashedAt,
        originDir = origin,
    )

    @Test
    fun originDirRoundTripsThroughTheIndexJson() {
        val data = VaultStore.IndexData(
            folders = listOf(VaultFolder("f_1", "旅行")),
            entries = listOf(entry("a", "videos/2024"), entry("b", ""), entry("c", null)),
        )
        val decoded = VaultStore.decodeIndex(VaultStore.encodeIndex(data))
        assertEquals(listOf("videos/2024", "", null), decoded.entries.map { it.originDir })
        assertEquals(data.folders, decoded.folders)
        assertEquals(data.entries.map { it.copy(originDir = null) }, decoded.entries.map { it.copy(originDir = null) })
    }

    @Test
    fun indexWrittenByAnOlderVersionLoadsWithNullOrigin() {
        // Shaped exactly like pre-originDir indexes.
        val legacy = """
            {"version":1,"folders":[],"entries":[
              {"blob":"0123456789abcdef0123456789abcdef","alias":"保险箱照片 01",
               "folder":null,"size":42,"durationMs":0,"isVideo":false,
               "addedAt":1700000000000,"trashedAt":null}
            ]}
        """.trimIndent()
        val decoded = VaultStore.decodeIndex(legacy)
        assertEquals(1, decoded.entries.size)
        assertNull(decoded.entries.single().originDir)
        assertEquals("保险箱照片 01", decoded.entries.single().alias)
    }

    @Test
    fun encodeOmitsAnUnknownOriginSoOldAndNewIndexesMatch() {
        val json = VaultStore.encodeIndex(VaultStore.IndexData(entries = listOf(entry("a"))))
        val objectValue = JSONObject(json).getJSONArray("entries").getJSONObject(0)
        assertTrue(!objectValue.has("originDir") || objectValue.isNull("originDir"))
    }

    @Test
    fun sealedIndexRoundTripsWithOriginDir() {
        val dir = Files.createTempDirectory("mymd-index").toFile()
        try {
            val file = File(dir, "index")
            val kek = VaultCrypto.deriveKek(VaultCrypto.newMasterKey(), "mymd1234".toCharArray())
            val data = VaultStore.IndexData(entries = listOf(entry("a", "photos/相册")))
            VaultStore.sealIndexTo(file, kek, data)
            val opened = VaultStore.openIndex(file, kek)
            assertEquals("photos/相册", opened.entries.single().originDir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gridAndCountsHideTrashedEntriesWhileTrashKeepsThem() {
        val entries = listOf(
            entry("root-new", addedAt = 300L),
            entry("root-old", addedAt = 100L),
            entry("root-trashed", addedAt = 400L, trashedAt = 500L),
            entry("folder-live", folderId = "f_1", addedAt = 200L),
            entry("folder-other", folderId = "f_2", addedAt = 150L),
            entry("folder-trashed", folderId = "f_1", addedAt = 350L, trashedAt = 600L),
        )

        // Root: only live entries, newest first.
        assertEquals(
            listOf("root-new", "root-old"),
            VaultStore.visibleVaultEntries(entries, null).map { it.blobName },
        )
        // One folder: only its live children.
        assertEquals(
            listOf("folder-live"),
            VaultStore.visibleVaultEntries(entries, "f_1").map { it.blobName },
        )
        // Folder badge count ignores trashed children.
        assertEquals(1, VaultStore.liveFolderEntryCount(entries, "f_1"))
        assertEquals(1, VaultStore.liveFolderEntryCount(entries, "f_2"))
        // Recycle bin keeps trashed entries from every folder, newest first.
        assertEquals(
            listOf("folder-trashed", "root-trashed"),
            VaultStore.trashedVaultEntries(entries).map { it.blobName },
        )
    }

    @Test
    fun restoreDirStaysInsideTheMediaRoot() {
        val root = Files.createTempDirectory("mymd-media").toFile()
        try {
            assertEquals(root, VaultStore.restoreDir(root, null))
            assertEquals(root, VaultStore.restoreDir(root, ""))
            assertEquals(File(root, "videos/2024"), VaultStore.restoreDir(root, "videos/2024"))
            // Traversal segments are dropped and absolute paths are treated
            // as relative, so nothing can escape the media root.
            assertEquals(File(root, "etc"), VaultStore.restoreDir(root, "../../etc"))
            assertEquals(File(root, "sdcard"), VaultStore.restoreDir(root, "/sdcard"))
            assertEquals(File(root, "photos"), VaultStore.restoreDir(root, "/photos"))
        } finally {
            root.deleteRecursively()
        }
    }
}
