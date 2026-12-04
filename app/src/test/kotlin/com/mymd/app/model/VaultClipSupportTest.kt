package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Vault-sourced clips in a project (issue #24). */
class VaultClipSupportTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun clip(id: String, origin: String?, stickerPath: String? = null) = Clip(
        id = id,
        sourcePath = if (stickerPath == null) "/p/media/$id.mp4" else "",
        sourceDurationMs = 4_000L,
        inMs = 0L,
        outMs = 4_000L,
        timelineStartMs = 0L,
        stickerPath = stickerPath,
        vaultOrigin = origin,
    )

    private fun project(vararg clips: Clip): Track = Track(
        id = "t1",
        kind = TrackKind.VIDEO,
        clips = clips.toList(),
    )

    @Test
    fun extensionComesFromAliasThenMimeThenKind() {
        assertEquals("mp4", VaultClipSupport.extensionFor("保险箱视频 01.mp4", null, true))
        assertEquals("mov", VaultClipSupport.extensionFor("clip.QT", null, true))
        assertEquals("jpg", VaultClipSupport.extensionFor("照片.JPEG", "image/png", false))
        assertEquals("webm", VaultClipSupport.extensionFor("收藏", "video/webm; codecs=vp9", true))
        assertEquals("mp4", VaultClipSupport.extensionFor(null, null, true))
        assertEquals("jpg", VaultClipSupport.extensionFor(null, "application/octet-stream", false))
        assertEquals("jpg", VaultClipSupport.extensionFor("../../passwd", null, false))
    }

    @Test
    fun vaultOriginSurvivesJsonRoundTrip() {
        val original = Project(
            id = "p1",
            name = "工程",
            createdAt = 1L,
            updatedAt = 2L,
            tracks = listOf(
                project(clip("c1", "0123456789abcdef"), clip("c2", null)),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(original))!!
        val clips = decoded.tracks.single().clips
        assertEquals("0123456789abcdef", clips[0].vaultOrigin)
        assertNull(clips[1].vaultOrigin)
    }

    @Test
    fun cleanupSelectorPicksOnlyVaultOriginClips() {
        val vault = clip("v1", "blob-v")
        val vaultSticker = clip("s1", "blob-s", stickerPath = "/p/media/s1.png")
        val local = clip("l1", null)
        val project = Project(
            id = "p1",
            name = "工程",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(project(vault, local, vaultSticker)),
        )
        assertEquals(listOf("v1", "s1"), VaultClipSupport.clips(project).map { it.id })
        assertEquals(
            listOf("/p/media/v1.mp4", "/p/media/s1.png"),
            VaultClipSupport.files(project).map { it.path },
        )
        val cleaned = VaultClipSupport.withoutVaultClips(project)
        assertEquals(listOf("l1"), cleaned.tracks.single().clips.map { it.id })
    }

    @Test
    fun importTargetStaysInsideProjectMediaDir() {
        val root = temp.newFolder("project")
        val target = VaultClipSupport.importTarget(root, "abc-123", "mp4")
        assertTrue(target!!.path.startsWith(root.canonicalPath + "/media/"))
        assertEquals("abc-123.mp4", target.name)

        assertNull(VaultClipSupport.importTarget(root, "..", "mp4"))
        assertNull(VaultClipSupport.importTarget(root, "../evil", "mp4"))
        assertNull(VaultClipSupport.importTarget(root, "abc", "../../etc/passwd"))
        assertNull(VaultClipSupport.importTarget(root, "abc", "mp4/../../x"))
        assertFalse(VaultClipSupport.importTarget(root, "abc", "mp4")!!.path.contains(".."))
    }
}
