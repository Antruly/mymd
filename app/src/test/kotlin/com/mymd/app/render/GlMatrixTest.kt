package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class GlMatrixTest {

    private fun assertPoint(
        expectedX: Float,
        expectedY: Float,
        matrix: FloatArray,
        x: Float,
        y: Float,
        epsilon: Float = 1e-5f,
    ) {
        val p = GlMatrix.mapPoint(matrix, x, y)
        assertEquals("x", expectedX, p[0], epsilon)
        assertEquals("y", expectedY, p[1], epsilon)
        assertEquals("w", 1f, p[3], epsilon)
    }

    @Test
    fun identityKeepsPoints() {
        val m = GlMatrix.identity()
        assertPoint(0.25f, -0.75f, m, 0.25f, -0.75f)
        assertArrayEquals(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            m,
            0f,
        )
    }

    @Test
    fun modelTranslateMovesByHalfFrame() {
        // x = 0.5 is half of the [-1, 1] frame on the x axis.
        val m = GlMatrix.modelMatrix(x = 0.5f, y = 0f, scaleX = 1f, scaleY = 1f, rotationDeg = 0f)
        assertPoint(0.5f, 0f, m, 0f, 0f)
        assertPoint(1.5f, 0f, m, 1f, 0f)
    }

    @Test
    fun modelScaleMultipliesAroundTheCentre() {
        val m = GlMatrix.modelMatrix(0f, 0f, 2f, 0.5f, 0f)
        assertPoint(2f, 0.5f, m, 1f, 1f)
        assertPoint(-2f, -0.5f, m, -1f, -1f)
    }

    @Test
    fun rotateNinetySwapsAxes() {
        val m = GlMatrix.modelMatrix(0f, 0f, 1f, 1f, 90f)
        assertPoint(0f, 1f, m, 1f, 0f)
        assertPoint(-1f, 0f, m, 0f, 1f)
        assertPoint(0f, -1f, m, -1f, 0f)
        assertPoint(1f, 0f, m, 0f, -1f)
    }

    @Test
    fun rotateMinusNinetySwapsAxesTheOtherWay() {
        val m = GlMatrix.modelMatrix(0f, 0f, 1f, 1f, -90f)
        assertPoint(0f, -1f, m, 1f, 0f)
        assertPoint(1f, 0f, m, 0f, 1f)
    }

    @Test
    fun fitPillarboxesWideSourceIntoTallFrame() {
        // 1920x1080 into 1080x1920: limited by width; the image is 1080 px
        // wide and 1080 * 1080/1920 = 607.5 px tall, i.e. 0.3164 of the frame.
        val m = GlMatrix.fitMatrix(1920, 1080, 1080, 1920)
        assertPoint(1f, 0.31640625f, m, 1f, 1f)
        assertPoint(0f, 0f, m, 0f, 0f) // centred: no translation
        // Pixel aspect ratio equals the source's 16:9.
        val widthPx = m[0] * 1080f
        val heightPx = m[5] * 1920f
        assertEquals(1920f / 1080f, widthPx / heightPx, 1e-4f)
    }

    @Test
    fun fitLetterboxesTallSourceIntoWideFrame() {
        // 1080x1920 into 1920x1080: limited by height. The image is 1080 px
        // tall and 1080 * 1080/1920 = 607.5 px wide, i.e. 0.3164 of the frame.
        val m = GlMatrix.fitMatrix(1080, 1920, 1920, 1080)
        assertPoint(0.31640625f, 1f, m, 1f, 1f)
        assertPoint(0f, 0f, m, 0f, 0f)
        val widthPx = m[0] * 1920f
        val heightPx = m[5] * 1080f
        assertEquals(1080f / 1920f, widthPx / heightPx, 1e-4f)
    }

    @Test
    fun fitSameAspectFillsTheFrame() {
        val m = GlMatrix.fitMatrix(1920, 1080, 3840, 2160)
        assertPoint(1f, 1f, m, 1f, 1f)
        assertPoint(-1f, -1f, m, -1f, -1f)
    }

    @Test
    fun fitRejectsDegenerateSizesWithIdentity() {
        assertArrayEquals(GlMatrix.identity(), GlMatrix.fitMatrix(0, 1080, 1080, 1920), 0f)
        assertArrayEquals(GlMatrix.identity(), GlMatrix.fitMatrix(1920, 1080, 0, 1920), 0f)
    }

    @Test
    fun pixelMatrixRotatesIsotropicallyInAPortraitFrame() {
        // 360x640 frame, a 200x400 board rotated 90°: its pixel x-extent
        // becomes the 400px y-extent. Corner (1, 1) is at (+100, +200) px
        // before rotation; +90° maps it to (-200, +100) px.
        val m = GlMatrix.pixelMatrix(360, 640, 200f, 400f, 90f)
        assertPoint(-200f / 180f, 100f / 320f, m, 1f, 1f)
    }

    @Test
    fun pixelMatrixWithoutRotationMatchesScaledNdc() {
        val m = GlMatrix.pixelMatrix(1080, 1920, 540f, 960f, 0f)
        assertPoint(0.5f, 0.5f, m, 1f, 1f)
        assertPoint(-0.5f, -0.5f, m, -1f, -1f)
    }

    @Test
    fun pixelMatrixKeepsRightAnglesUnderRotation() {
        // In pixel space, adjacent quad edges stay perpendicular after rotation
        // even though the frame is 16:9. Edge vectors are measured in pixels.
        val m = GlMatrix.pixelMatrix(1920, 1080, 400f, 400f, 45f)
        val centre = GlMatrix.mapPoint(m, 0f, 0f)
        val a = GlMatrix.mapPoint(m, 1f, 1f)
        val b = GlMatrix.mapPoint(m, 1f, -1f)
        val c = GlMatrix.mapPoint(m, -1f, 1f)
        // (x_ndc * frameWidth / 2) converts back to pixels.
        val edgeX = (a[0] - b[0]) * 1920f / 2f
        val edgeY = (a[1] - b[1]) * 1080f / 2f
        val otherX = (a[0] - c[0]) * 1920f / 2f
        val otherY = (a[1] - c[1]) * 1080f / 2f
        assertEquals(0f, edgeX * otherX + edgeY * otherY, 1f)
        // The quad stays centred on the frame centre.
        assertEquals(0f, centre[0], 1e-6f)
        assertEquals(0f, centre[1], 1e-6f)
    }

    @Test
    fun multiplyAppliesRightHandFirst() {
        val translate = GlMatrix.modelMatrix(0.5f, 0f, 1f, 1f, 0f)
        val scale = GlMatrix.modelMatrix(0f, 0f, 2f, 2f, 0f)
        // T · S: scale first, then translate.
        val ts = GlMatrix.multiply(translate, scale)
        assertPoint(2.5f, 0f, ts, 1f, 0f)
        // S · T: translate first, then scale.
        val st = GlMatrix.multiply(scale, translate)
        assertPoint(3f, 0f, st, 1f, 0f)
    }

    @Test
    fun multiplyIntoMatchesAllocatingMultiply() {
        val translate = GlMatrix.modelMatrix(0.5f, -0.25f, 1f, 1f, 12f)
        val scale = GlMatrix.pixelMatrix(1920, 1080, 640f, 360f, -15f)
        // Reused buffers keep their identity across calls (#85).
        val out = FloatArray(16)
        GlMatrix.multiplyInto(out, translate, scale)
        assertArrayEquals(GlMatrix.multiply(translate, scale), out, 0f)
        GlMatrix.multiplyInto(out, scale, translate)
        assertArrayEquals(GlMatrix.multiply(scale, translate), out, 0f)
    }
}
