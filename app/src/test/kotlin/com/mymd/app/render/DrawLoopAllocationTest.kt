package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Issue #85: the per-frame preview path must not allocate. The draw loop
 * itself is GL code, but the two pieces of maths it runs for every layer and
 * every frame are pure Kotlin and can be counted here on the JVM.
 *
 * Counting uses the HotSpot thread-allocation counter through
 * `com.sun.management.ThreadMXBean`, looked up reflectively: the Android
 * `android.jar` used for compilation does not ship `java.lang.management`, and
 * on the JVM test classpath it is always present. Where the counter is
 * unavailable the assertions are skipped rather than failed.
 */
class DrawLoopAllocationTest {

    /** `getThreadAllocatedBytes(long)` of the current thread, or null. */
    private val allocatedBytesFn: ((Long) -> Long)? = runCatching {
        val factory = Class.forName("java.lang.management.ManagementFactory")
        val mxBean = factory.getMethod("getThreadMXBean").invoke(null)
        val type = Class.forName("com.sun.management.ThreadMXBean")
        if (!type.isInstance(mxBean)) return@runCatching null
        val supported = type.getMethod("isThreadAllocatedMemorySupported")
            .invoke(mxBean) as Boolean
        if (!supported) return@runCatching null
        val method = type.getMethod(
            "getThreadAllocatedBytes", Long::class.javaPrimitiveType,
        )
        val fn: (Long) -> Long = { threadId -> method.invoke(mxBean, threadId) as Long }
        fn
    }.getOrNull()

    private fun allocatedBytes(): Long = allocatedBytesFn!!.invoke(Thread.currentThread().id)

    /**
     * Runs [block] a while to let the JIT settle, then reports bytes allocated
     * by the next [iterations] calls. The JVM itself occasionally allocates a
     * few dozen bytes while hot code is recompiled, so the assertions allow a
     * small fixed budget: anything above ~0.01 B/call would mean a real
     * per-frame object (a boxed Float is 16 B, a Pair 32 B).
     */
    private fun bytesAllocatedBy(iterations: Int, block: () -> Unit): Long {
        repeat(5_000) { block() }
        val before = allocatedBytes()
        repeat(iterations) { block() }
        return allocatedBytes() - before
    }

    /** Budget for [iterations] calls: well below one allocation per call. */
    private fun budget(iterations: Int): Long = iterations / 100L

    @Test
    fun projectionMathAllocatesNothingPerFrame() {
        assumeTrue("thread allocation counting unavailable", allocatedBytesFn != null)
        val out = FloatArray(4)
        val calls = 100_000
        val bytes = bytesAllocatedBy(calls) {
            GlViewport.writePreviewPictureRect(
                out,
                viewportWidth = 1080,
                viewportHeight = 2340,
                contentWidth = 1080,
                contentHeight = 1920,
                zoom = 1.7f,
                panX = 0.2f,
                panY = -0.1f,
            )
        }
        assertTrue(
            "writePreviewPictureRect allocated $bytes bytes / $calls calls " +
                "(budget ${budget(calls)})",
            bytes <= budget(calls),
        )
    }

    @Test
    fun matrixMultiplyIntoAllocatesNothingPerLayer() {
        assumeTrue("thread allocation counting unavailable", allocatedBytesFn != null)
        val out = FloatArray(16)
        val projection = GlMatrix.identity()
        val model = GlMatrix.pixelMatrix(1080, 1920, 720f, 405f, 12f)
        val calls = 100_000
        val bytes = bytesAllocatedBy(calls) {
            GlMatrix.multiplyInto(out, projection, model)
        }
        assertTrue(
            "multiplyInto allocated $bytes bytes / $calls calls " +
                "(budget ${budget(calls)})",
            bytes <= budget(calls),
        )
    }

    private data class Case(
        val viewportWidth: Int,
        val viewportHeight: Int,
        val contentWidth: Int,
        val contentHeight: Int,
        val zoom: Float,
        val panX: Float,
        val panY: Float,
    )

    @Test
    fun writePreviewPictureRectMatchesAllocatingOverload() {
        // Whatever the allocation story, the buffer version must produce the
        // exact pixels the allocating version describes.
        val cases = listOf(
            Case(1080, 2340, 1080, 1920, 1f, 0f, 0f),
            Case(1080, 2340, 1920, 1080, 1f, 0f, 0f),
            Case(1080, 2340, 1080, 1920, 2.5f, 0.3f, -0.4f),
            Case(1080, 2340, 0, 0, 3f, 9f, 9f),
            Case(0, 0, 1080, 1920, 1f, 0f, 0f),
        )
        val out = FloatArray(4)
        for (case in cases) {
            GlViewport.writePreviewPictureRect(
                out,
                case.viewportWidth,
                case.viewportHeight,
                case.contentWidth,
                case.contentHeight,
                case.zoom,
                case.panX,
                case.panY,
            )
            val expected = GlViewport.previewPictureRect(
                case.viewportWidth,
                case.viewportHeight,
                case.contentWidth,
                case.contentHeight,
                case.zoom,
                case.panX,
                case.panY,
            )
            assertEquals("left $case", expected.left, out[0], 0f)
            assertEquals("top $case", expected.top, out[1], 0f)
            assertEquals("width $case", expected.width, out[2], 0f)
            assertEquals("height $case", expected.height, out[3], 0f)
        }
    }
}