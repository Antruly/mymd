package com.mymd.app.render

import java.util.concurrent.atomic.AtomicInteger

/**
 * Process-wide ownership rule for video decoder slots (issue #12c).
 *
 * The device's H.264 decoder advertises four concurrent instances. The editor
 * preview opens up to `RenderTimeline.MAX_VIDEO_DECODERS` (two) and keeps them
 * alive for as long as the screen is visible, even after the activity goes
 * behind the export progress dialog. The GL exporter opens two more plus a
 * software encoder at 1080p, which exhausts the budget: `MediaCodec` fails to
 * configure mid-export, the guest's codec process dies, and on the emulator
 * that takes the whole session down. That is also why a 0-byte output was left
 * behind: the process never reached the exporter's cleanup path.
 *
 * So the preview and the exporter never hold decoders at the same time. The
 * exporter claims ownership first; the preview notices on its next frame,
 * releases its decoders and stays idle until the export finishes. The counter
 * makes the handover observable so the exporter can wait for it instead of
 * racing.
 *
 * Pure Kotlin (no Android imports) so the rule runs in `testDebugUnitTest`.
 */
object RenderArbiter {

    private val previewSlots = AtomicInteger(0)

    /** True while a GL export owns the decoder budget. */
    @Volatile
    var exportActive: Boolean = false
        private set

    /**
     * Claims the decoder budget for the exporter. Returns false when another
     * export already owns it (the caller reports 导出正在进行 rather than
     * opening a second set of decoders).
     */
    @Synchronized
    fun beginExport(): Boolean {
        if (exportActive) return false
        exportActive = true
        return true
    }

    /** Releases ownership; the preview may open decoders again. */
    @Synchronized
    fun endExport() {
        exportActive = false
    }

    /** Preview rule: no decoder may be created while an export is active. */
    fun previewMayOpenDecoders(): Boolean = !exportActive

    /**
     * Number of decoders the preview currently holds, across track slots and
     * transition clip slots. Set as a whole (not incremented per slot) so an
     * idempotent resync cannot leak the count.
     */
    fun setPreviewOpenSlots(count: Int) {
        previewSlots.set(count.coerceAtLeast(0))
    }

    /** Decoders the preview still holds; 0 means the handover is complete. */
    fun previewOpenSlots(): Int = previewSlots.get()

    /**
     * Waits up to [timeoutMs] for the preview to close its decoders after
     * [beginExport]. Returns true once the budget is free; false when the
     * preview did not react in time, in which case the exporter still runs
     * (the preview is display-driven and may be paused off-screen).
     */
    fun awaitPreviewRelease(timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + timeoutMs.coerceAtLeast(0L) * 1_000_000L
        while (previewSlots.get() > 0) {
            if (System.nanoTime() >= deadline) return false
            try {
                Thread.sleep(20L)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return previewSlots.get() == 0
            }
        }
        return true
    }

    /**
     * Zero-byte MP4s in [dir] that a killed process left behind. A crash
     * cannot run the exporter's `finally`, so the partial file is orphaned;
     * the next export deletes these before writing its own output (issue
     * #12c). Pure so the rule is testable without a device.
     */
    fun stalePartialExports(dir: java.io.File): List<java.io.File> =
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.length() == 0L && it.name.endsWith(".mp4", true) }
}