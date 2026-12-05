package com.mymd.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/** Issue #69: the live chips' wording and number formatting. */
class DragReadoutTest {

    @Test
    fun timelineReadoutShowsStartAndSignedDelta() {
        assertEquals("开始 0:03.4  +1.2s", timelineReadout(3_400L, 1_200L))
        assertEquals("开始 0:03.4  -0.4s", timelineReadout(3_400L, -400L))
        assertEquals("开始 1:02.0  0.0s", timelineReadout(62_000L, 0L))
    }

    @Test
    fun deltaFormatsOneDecimalAndIgnoresOverflowBelowZero() {
        assertEquals("+0.0s", formatReadoutDelta(49L))
        assertEquals("+1.5s", formatReadoutDelta(1_500L))
        assertEquals("-2.0s", formatReadoutDelta(-2_000L))
    }

    @Test
    fun overlayReadoutsRoundToWholeUnits() {
        assertEquals("缩放 120%", scaleReadout(1.2f))
        assertEquals("缩放 67%", scaleReadout(0.666f))
        assertEquals("旋转 15°", rotationReadout(14.6f))
        assertEquals("旋转 -15°", rotationReadout(-14.6f))
        assertEquals("不透明度 80%", alphaReadout(0.8f))
        assertEquals("X +12%  Y -4%", moveReadout(0.12f, -0.04f))
    }

    @Test
    fun snapEngineLabelsMatchTheIndicatorCopy() {
        assertEquals("播放头", SnapEngine.label(SnapKind.PLAYHEAD))
        assertEquals("边缘", SnapEngine.label(SnapKind.CLIP_EDGE))
        assertEquals("整秒", SnapEngine.label(SnapKind.WHOLE_SECOND))
        assertEquals("节拍", SnapEngine.label(SnapKind.BEAT))
    }
}
