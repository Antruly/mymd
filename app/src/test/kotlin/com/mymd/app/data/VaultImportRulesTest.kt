package com.mymd.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure rules behind the vault import queue: the running total/speed shown in
 * the progress sheet, the audio size guard and the "keep the original when
 * MediaStore consent is denied" branch.
 */
class VaultImportRulesTest {

    private fun photo(name: String, size: Long = 1_000L) = VaultImportItem(
        name = name,
        sizeBytes = size,
        isVideo = false,
        isAudio = false,
        needsDeleteConsent = true,
    )

    @Test
    fun progressCountsFinishedRowsPlusTheCurrentOne() {
        val items = listOf(
            photo("a.jpg").copy(status = VaultImportStatus.DONE),
            photo("b.jpg").copy(status = VaultImportStatus.ENCRYPTING, progress = 0.5f),
            photo("c.jpg"),
        )
        val progress = VaultImportRules.progress(items, elapsedMs = 0L)
        assertEquals(3, progress.total)
        assertEquals(1, progress.finished)
        assertEquals(0.5f, progress.fraction, 0.0001f)
    }

    @Test
    fun skippedAndFailedRowsCountAsFinished() {
        val items = listOf(
            photo("a.jpg").copy(status = VaultImportStatus.SKIPPED),
            photo("b.jpg").copy(status = VaultImportStatus.FAILED),
            photo("c.jpg").copy(status = VaultImportStatus.ENCRYPTING, progress = 1f),
        )
        val progress = VaultImportRules.progress(items, elapsedMs = 1000L)
        assertEquals(2, progress.finished)
        assertEquals(1f, progress.fraction, 0.0001f)
    }

    @Test
    fun cancelledBatchKeepsFinishedCountAndIgnoresUntouchedRows() {
        // Cancel after row one: the finished entry stays counted, the rest
        // never start (status remains QUEUED).
        val items = listOf(
            photo("a.jpg").copy(status = VaultImportStatus.DONE),
            photo("b.jpg"),
            photo("c.jpg"),
        )
        val progress = VaultImportRules.progress(items, elapsedMs = 500L)
        assertEquals(1, progress.finished)
        assertEquals(1f / 3f, progress.fraction, 0.0001f)
        assertEquals("正在加密 1/3 · 2 KB/s", progress.label)
    }

    @Test
    fun speedUsesBytesOfFinishedAndPartialRows() {
        val items = listOf(
            photo("a.jpg", size = 2_000_000L).copy(status = VaultImportStatus.DONE),
            photo("b.jpg", size = 2_000_000L).copy(
                status = VaultImportStatus.ENCRYPTING,
                progress = 0.5f,
            ),
        )
        // 3 MB processed in 1 s → 2.9 MiB/s.
        val progress = VaultImportRules.progress(items, elapsedMs = 1000L)
        assertEquals("正在加密 1/2 · 2.9 MB/s", progress.label)
    }

    @Test
    fun aFreshQueueShowsNoSpeed() {
        val items = listOf(photo("a.jpg"))
        val progress = VaultImportRules.progress(items, elapsedMs = 0L)
        assertEquals(0, progress.finished)
        assertEquals(0f, progress.fraction, 0.0001f)
        assertEquals("正在加密 0/1", progress.label)
        assertNull(VaultImportRules.formatSpeed(0.0))
        assertEquals("512 KB/s", VaultImportRules.formatSpeed(512.0 * 1024.0))
        assertEquals("3.4 MB/s", VaultImportRules.formatSpeed(3.4 * 1024.0 * 1024.0))
    }

    @Test
    fun audioIsCappedAt64MbButVideoIsNot() {
        val max = VaultImportRules.AUDIO_MAX_BYTES
        assertEquals(64L * 1024L * 1024L, max)
        assertNull(VaultImportRules.rejection("audio/mpeg", "song.mp3", max))
        assertEquals(
            VaultImportRules.REASON_AUDIO_SIZE,
            VaultImportRules.rejection("audio/mpeg", "song.mp3", max + 1),
        )
        // Extension fallback when the provider reports no MIME type.
        assertEquals(
            VaultImportRules.REASON_AUDIO_SIZE,
            VaultImportRules.rejection(null, "recording.m4a", max + 1),
        )
        assertNull(VaultImportRules.rejection("video/mp4", "long.mp4", max * 4))
        // Unknown size (-1) is left to the copy loop.
        assertNull(VaultImportRules.rejection("audio/wav", "take.wav", -1L))
    }

    @Test
    fun sourceKindUsesMimeThenExtension() {
        assertTrue(VaultImportRules.isVideo("video/mp4", "clip"))
        assertTrue(VaultImportRules.isVideo(null, "clip.MOV"))
        assertFalse(VaultImportRules.isVideo("image/jpeg", "photo.jpg"))
        assertTrue(VaultImportRules.isAudio("audio/ogg", "track"))
        assertTrue(VaultImportRules.isAudio("", "track.flac"))
        assertFalse(VaultImportRules.isAudio(null, "photo.png"))
    }

    @Test
    fun deniedConsentKeepsTheOriginals() {
        assertTrue(VaultImportRules.originalsKept(deleteRequested = true, consentGranted = false))
        assertFalse(VaultImportRules.originalsKept(deleteRequested = true, consentGranted = true))
        // Delete switched off: nothing was requested, nothing to report.
        assertFalse(VaultImportRules.originalsKept(deleteRequested = false, consentGranted = false))
        assertEquals(
            VaultImportRules.ORIGINAL_KEPT,
            VaultImportRules.keptNotice(deleteRequested = true, consentGranted = false),
        )
        assertNull(VaultImportRules.keptNotice(deleteRequested = true, consentGranted = true))
    }
}
