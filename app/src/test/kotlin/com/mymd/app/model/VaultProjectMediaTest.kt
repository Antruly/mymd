package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultProjectMediaTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun clip(
        id: String,
        source: String,
        start: Long = 0L,
        vaultOrigin: String? = null,
        alias: String? = null,
    ) = Clip(
        id = id,
        sourcePath = source,
        sourceDurationMs = 10_000L,
        inMs = 0L,
        outMs = 5_000L,
        timelineStartMs = start,
        vaultOrigin = vaultOrigin,
        vaultAlias = alias,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p1",
        name = "保险箱测试",
        createdAt = 1L,
        updatedAt = 2L,
        tracks = tracks.toList(),
    )

    @Test
    fun extensionComesFromAliasWhenItIsPlain() {
        assertEquals("mp4", VaultProjectMedia.extensionFor("旅行.MP4", "video/mp4", true))
        assertEquals("jpeg", VaultProjectMedia.extensionFor("a/b/照片.jpeg", null, false))
        assertEquals("webp", VaultProjectMedia.extensionFor("动图.webp", "image/webp", false))
    }

    @Test
    fun extensionFallsBackToMimeThenKind() {
        assertEquals("mov", VaultProjectMedia.extensionFor("clip", "video/quicktime", true))
        assertEquals("png", VaultProjectMedia.extensionFor("无扩展名", "image/png", false))
        assertEquals("mp4", VaultProjectMedia.extensionFor(null, null, true))
        assertEquals("jpg", VaultProjectMedia.extensionFor("", "unknown/thing", false))
    }

    @Test
    fun hostileAliasCannotInjectTraversalOrKeepSeparators() {
        assertEquals("mp4", VaultProjectMedia.extensionFor("../../evil.mp4", null, true))
        assertNull(VaultProjectMedia.sanitizeExtension("../etc"))
        assertNull(VaultProjectMedia.sanitizeExtension(""))
    }

    @Test
    fun targetFileStaysInsideProjectMediaDir() {
        val dir = temp.newFolder("proj")
        val target = VaultProjectMedia.targetFile(dir, "abc123", "mp4")
        assertTrue(target.path.startsWith(File(dir, "media").canonicalPath + File.separator))
        assertEquals("abc123.mp4", target.name)

        // Unsafe ids and extensions are rejected rather than sanitised.
        assertThrows<IllegalArgumentException> {
            VaultProjectMedia.targetFile(dir, "../escape", "mp4")
        }
        assertThrows<IllegalArgumentException> {
            VaultProjectMedia.targetFile(dir, "abc", "../mp4")
        }
    }

    @Test
    fun vaultOriginRoundTripsThroughJson() {
        val p = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(clip("c1", "/p/media/a.mp4", vaultOrigin = "blob_ff", alias = "海边")),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        val restored = decoded.tracks.single().clips.single()
        assertEquals("blob_ff", restored.vaultOrigin)
        assertEquals("海边", restored.vaultAlias)

        // Clips without the fields load as ordinary footage.
        val plain = """{"version":1,"id":"p","name":"旧","createdAt":0,"updatedAt":0,""" +
            """"tracks":[{"id":"v","kind":"VIDEO","clips":[{"id":"x","sourcePath":"/x.mp4",""" +
            """"sourceDurationMs":1000,"inMs":0,"outMs":1000,"timelineStartMs":0}]}]}"""
        assertNull(
            TimelineJson.decode(plain)!!.tracks.single().clips.single().vaultOrigin,
        )
    }

    @Test
    fun cleanupPicksOnlyVaultOriginClipsAndTheirFiles() {
        val projectDir = temp.newFolder("project")
        val media = File(projectDir, "media").apply { mkdirs() }
        val vaultCopy = File(media, "vault.mp4").apply { writeText("v") }
        val normalCopy = File(media, "normal.mp4").apply { writeText("n") }
        val stray = File(media, "orphan.mp4").apply { writeText("o") }
        val outside = File(temp.root, "outside.mp4").apply { writeText("x") }

        val project = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    clip("normal", normalCopy.absolutePath),
                    clip("vault", vaultCopy.absolutePath, 5_000L, "blob_1", "海边"),
                ),
            ),
            Track(
                "s",
                TrackKind.STICKER,
                listOf(
                    clip(
                        "photo",
                        vaultCopy.absolutePath,
                        1_000L,
                        "blob_2",
                        "合影",
                    ).copy(stickerPath = vaultCopy.absolutePath),
                ),
            ),
        )

        val plan = VaultProjectMedia.cleanupVaultMedia(project, projectDir)
        assertEquals(2, plan.clipCount)
        assertEquals(2, plan.files.size)
        assertEquals(setOf(vaultCopy.name, stray.name), plan.files.map { it.name }.toSet())
        assertFalse(outside in plan.files)

        val remaining = plan.project.tracks.flatMap { it.clips }.map { it.id }
        assertEquals(listOf("normal"), remaining)
        assertTrue(normalCopy.exists())
        assertTrue(outside.exists())
    }

    @Test
    fun vaultSourcePathsCoverVideoAndStickerButNotNormalClips() {
        val project = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    clip("normal", "/p/media/normal.mp4"),
                    clip("vault", "/p/media/v.mp4", vaultOrigin = "blob_1"),
                ),
            ),
            Track(
                "s",
                TrackKind.STICKER,
                listOf(
                    clip("photo", "", vaultOrigin = "blob_2")
                        .copy(stickerPath = "/p/media/p.jpg"),
                ),
            ),
        )
        assertEquals(
            setOf("/p/media/v.mp4", "/p/media/p.jpg"),
            VaultProjectMedia.vaultSourcePaths(project),
        )
    }

    @Test
    fun cleanupLeavesFilesSharedWithNormalClips() {
        val projectDir = temp.newFolder("shared")
        val media = File(projectDir, "media").apply { mkdirs() }
        val shared = File(media, "shared.mp4").apply { writeText("s") }
        val project = project(
            Track(
                "v",
                TrackKind.VIDEO,
                listOf(
                    clip("normal", shared.absolutePath),
                    clip("vault", shared.absolutePath, 5_000L, "blob_1"),
                ),
            ),
        )
        val plan = VaultProjectMedia.cleanupVaultMedia(project, projectDir)
        assertTrue(plan.files.isEmpty())
        assertEquals(listOf("normal"), plan.project.tracks.single().clips.map { it.id })
    }

    private inline fun <reified T : Throwable> assertThrows(noinline block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return
            throw AssertionError("expected ${T::class.simpleName}, got ${t::class.simpleName}", t)
        }
        throw AssertionError("expected ${T::class.simpleName}, nothing thrown")
    }
}
