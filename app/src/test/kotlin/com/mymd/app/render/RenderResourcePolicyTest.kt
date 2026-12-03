package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderResourcePolicyTest {

    @Test
    fun idleReleaseOnlyAppliesWhilePausedAndPastTheThreshold() {
        assertTrue(
            RenderResourcePolicy.shouldReleaseOnIdle(
                paused = true,
                idleMs = RenderResourcePolicy.IDLE_RELEASE_MS,
            ),
        )
        assertFalse(
            RenderResourcePolicy.shouldReleaseOnIdle(
                paused = true,
                idleMs = RenderResourcePolicy.IDLE_RELEASE_MS - 1,
            ),
        )
        assertFalse(
            RenderResourcePolicy.shouldReleaseOnIdle(
                paused = false,
                idleMs = RenderResourcePolicy.IDLE_RELEASE_MS * 10,
            ),
        )
    }

    @Test
    fun trimMemoryReleasesFromRunningLowUpwards() {
        assertFalse(RenderResourcePolicy.shouldReleaseOnTrimMemory(5)) // UI_HIDDEN
        assertTrue(RenderResourcePolicy.shouldReleaseOnTrimMemory(10)) // RUNNING_LOW
        assertTrue(RenderResourcePolicy.shouldReleaseOnTrimMemory(15)) // RUNNING_CRITICAL
        assertTrue(RenderResourcePolicy.shouldReleaseOnTrimMemory(80)) // COMPLETE
    }

    @Test
    fun slotBudgetEvictsOnlyTheExcess() {
        assertEquals(0, RenderResourcePolicy.excessSlots(8))
        assertEquals(0, RenderResourcePolicy.excessSlots(3))
        assertEquals(2, RenderResourcePolicy.excessSlots(10))
        assertEquals(4, RenderResourcePolicy.excessSlots(12, max = 8))
    }

    @Test
    fun cacheBoundsMatchTheSpec() {
        assertEquals(8, RenderResourcePolicy.MAX_TEXTURE_SLOTS)
        assertEquals(24, RenderResourcePolicy.MAX_THUMBNAILS)
    }
}
