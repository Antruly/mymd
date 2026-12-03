package com.mymd.app.ui.editor

import com.mymd.app.model.DEFAULT_ZOOM_PX_PER_SEC
import com.mymd.app.model.MAX_ZOOM_PX_PER_SEC
import com.mymd.app.model.MIN_ZOOM_PX_PER_SEC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TimelineZoomTest {

    /** Time under [anchorX] must be identical before and after a zoom step. */
    private fun assertAnchored(
        offsetSec: Float,
        oldPps: Float,
        newPps: Float,
        anchorX: Float,
        toleranceMs: Long = 1L,
    ) {
        val before = TimelineZoom.anchorTime(offsetSec, oldPps, anchorX)
        val nextOffset = TimelineZoom.anchoredOffset(offsetSec, oldPps, newPps, anchorX)
        val after = nextOffset + anchorX / newPps
        assertTrue(
            "anchor moved: before=$before after=$after",
            abs(before - after) * 1000f <= toleranceMs,
        )
    }

    @Test
    fun anchorTimeStaysFixedWhenZoomingIn() {
        assertAnchored(offsetSec = 3.5f, oldPps = 80f, newPps = 160f, anchorX = 240f)
    }

    @Test
    fun anchorTimeStaysFixedWhenZoomingOut() {
        assertAnchored(offsetSec = 10f, oldPps = 320f, newPps = 40f, anchorX = 55f)
    }

    @Test
    fun anchorTimeStaysFixedAtTheLeftEdge() {
        assertAnchored(offsetSec = 0f, oldPps = 80f, newPps = 20f, anchorX = 0f)
    }

    @Test
    fun anchorTimeStaysFixedWithAnOddCentroid() {
        assertAnchored(offsetSec = 1.234f, oldPps = 97f, newPps = 613f, anchorX = 333.3f)
    }

    @Test
    fun zoomIsClampedToTheSpecRange() {
        assertEquals(MAX_ZOOM_PX_PER_SEC, TimelineZoom.scaledPxPerSec(600f, 4f))
        assertEquals(MIN_ZOOM_PX_PER_SEC, TimelineZoom.scaledPxPerSec(30f, 0.1f))
        assertEquals(DEFAULT_ZOOM_PX_PER_SEC, TimelineZoom.scaledPxPerSec(80f, 1f))
    }

    @Test
    fun scrollBoundsAreZeroToDurationPlusTwoSeconds() {
        assertEquals(12f, TimelineZoom.maxOffsetSec(10_000L))
        assertEquals(2f, TimelineZoom.maxOffsetSec(0L))
        assertEquals(0f, TimelineZoom.clampOffset(-3f, 10_000L))
        assertEquals(12f, TimelineZoom.clampOffset(20f, 10_000L))
        assertEquals(5f, TimelineZoom.clampOffset(5f, 10_000L))
    }
}
