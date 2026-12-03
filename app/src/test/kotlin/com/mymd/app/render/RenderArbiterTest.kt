package com.mymd.app.render

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Decoder-budget ownership between the editor preview and the GL exporter
 * (issue #12c).
 *
 * A device advertises four concurrent H.264 decoders. The preview holds up to
 * two, the ExoPlayer preview can hold one more and the exporter opens two plus
 * an encoder. Letting the preview keep decoding during an export is what made
 * `PIP 验收` fail to configure its second decoder and take the session down
 * with it, so the rule tested here is: while an export owns the budget the
 * preview must open no decoders, and the exporter must see the preview's
 * slots drop to zero before it starts.
 */
class RenderArbiterTest {

    @After
    fun releaseBudget() {
        RenderArbiter.endExport()
        RenderArbiter.setPreviewOpenSlots(0)
    }

    @Test
    fun previewMayOpenDecodersWhileNoExportRuns() {
        assertTrue(RenderArbiter.previewMayOpenDecoders())
    }

    @Test
    fun exportClaimsTheBudgetAndBlocksThePreview() {
        assertTrue(RenderArbiter.beginExport())

        assertTrue(RenderArbiter.exportActive)
        assertFalse(RenderArbiter.previewMayOpenDecoders())
    }

    @Test
    fun aSecondExportCannotClaimTheSameBudget() {
        assertTrue(RenderArbiter.beginExport())

        assertFalse(RenderArbiter.beginExport())
    }

    @Test
    fun endingTheExportReturnsTheBudgetToThePreview() {
        RenderArbiter.beginExport()

        RenderArbiter.endExport()

        assertFalse(RenderArbiter.exportActive)
        assertTrue(RenderArbiter.previewMayOpenDecoders())
    }

    @Test
    fun awaitPreviewReleaseReturnsAtOnceWhenNoSlotsAreOpen() {
        RenderArbiter.beginExport()
        RenderArbiter.setPreviewOpenSlots(0)

        assertTrue(RenderArbiter.awaitPreviewRelease(1_000L))
    }

    @Test
    fun awaitPreviewReleaseTimesOutWhileThePreviewStillHoldsDecoders() {
        RenderArbiter.beginExport()
        RenderArbiter.setPreviewOpenSlots(2)

        val start = System.nanoTime()
        val released = RenderArbiter.awaitPreviewRelease(120L)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L

        assertFalse(released)
        assertTrue("waited only ${elapsedMs}ms", elapsedMs >= 100L)
        assertEquals(2, RenderArbiter.previewOpenSlots())
    }

    @Test
    fun awaitPreviewReleaseSeesThePreviewCloseItsSlots() {
        RenderArbiter.beginExport()
        RenderArbiter.setPreviewOpenSlots(2)
        val closer = Thread {
            Thread.sleep(40L)
            RenderArbiter.setPreviewOpenSlots(0)
        }
        closer.start()

        assertTrue(RenderArbiter.awaitPreviewRelease(2_000L))
        closer.join()
    }

    @Test
    fun negativeSlotCountsAreClampedToZero() {
        RenderArbiter.setPreviewOpenSlots(-3)

        assertEquals(0, RenderArbiter.previewOpenSlots())
    }

    @Test
    fun staleZeroByteExportsAreFoundAndFullOnesAreKept() {
        val dir = kotlin.io.path.createTempDirectory("exports").toFile()
        try {
            val crashed = File(dir, "PIP 验收-20261204-062047.mp4").apply {
                createNewFile()
            }
            val good = File(dir, "PIP 验收-20261204-070039.mp4").apply {
                writeBytes(ByteArray(1024))
            }
            val unrelated = File(dir, "notes.txt").apply { createNewFile() }

            val stale = RenderArbiter.stalePartialExports(dir)

            assertEquals(listOf(crashed), stale)
            assertTrue(stale.single().delete())
            assertTrue(good.exists())
            assertTrue(unrelated.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}