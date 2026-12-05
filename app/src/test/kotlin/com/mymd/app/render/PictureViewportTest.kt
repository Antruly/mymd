package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Issue #49: the picture rect the compositor renders must be computed by the
 * same fit the overlay layer consumes. These tests pin the letterbox maths and
 * the box scaling used when the Compose overlay and the GL surface disagree
 * about their pixel size (for example during a rotation).
 */
class PictureViewportTest {

    private val eps = 1e-3f

    @Test
    fun wide16by9InSquareViewportLetterboxesAboveAndBelow() {
        val picture = PictureViewport.fit(
            viewportWidth = 1000,
            viewportHeight = 1000,
            contentWidth = 1920,
            contentHeight = 1080,
        )
        assertEquals(0f, picture.left, eps)
        assertEquals(1000f, picture.width, eps)
        assertEquals(562.5f, picture.height, eps)
        assertEquals((1000f - 562.5f) / 2f, picture.top, eps)
        assertEquals(picture.top + picture.height, picture.bottom, eps)
        assertEquals(picture.right, picture.left + picture.width, eps)
    }

    @Test
    fun tall9by16InWideViewportPillarboxesOnTheSides() {
        val picture = PictureViewport.fit(
            viewportWidth = 2000,
            viewportHeight = 1000,
            contentWidth = 1080,
            contentHeight = 1920,
        )
        assertEquals(0f, picture.top, eps)
        assertEquals(1000f, picture.height, eps)
        assertEquals(562.5f, picture.width, eps)
        assertEquals((2000f - 562.5f) / 2f, picture.left, eps)
        assertEquals(picture.right, picture.left + picture.width, eps)
    }

    @Test
    fun matchingAspectFillsTheWholeViewport() {
        val picture = PictureViewport.fit(
            viewportWidth = 1920,
            viewportHeight = 1080,
            contentWidth = 1920,
            contentHeight = 1080,
        )
        assertEquals(0f, picture.left, eps)
        assertEquals(0f, picture.top, eps)
        assertEquals(1920f, picture.width, eps)
        assertEquals(1080f, picture.height, eps)
        assertEquals(picture, GlViewport.pictureRect(1920, 1080, 1920, 1080))
    }

    @Test
    fun nonPositiveViewportIsEmpty() {
        assertEquals(
            PictureViewport.EMPTY,
            PictureViewport.fit(0, 1000, 1080, 1920),
        )
        assertEquals(
            PictureViewport.EMPTY,
            PictureViewport.fit(1000, 0, 1080, 1920),
        )
        assertTrue(PictureViewport.fit(0, 0, 1080, 1920).isEmpty)
    }

    @Test
    fun unknownContentSizeFillsTheViewport() {
        val viewportAspectFill = PictureViewport.fit(1000, 1000, 0, 0)
        assertEquals(0f, viewportAspectFill.left, eps)
        assertEquals(0f, viewportAspectFill.top, eps)
        assertEquals(1000f, viewportAspectFill.width, eps)
        assertEquals(1000f, viewportAspectFill.height, eps)
        // A single bad axis falls back to that viewport axis only, exactly as
        // the compositor's projection does.
        val partial = PictureViewport.fit(1000, 1000, 1920, 0)
        assertEquals(0f, partial.left, eps)
        assertEquals(1000f, partial.width, eps)
        assertEquals(1000f / (1920f / 1000f), partial.height, eps)
    }

    @Test
    fun intoBoxScalesThePictureIntoTheOverlayBox() {
        val viewport = PictureViewport.fit(1000, 2000, 1080, 1920)
        val geometry = GlGeometry(1000, 2000, viewport)
        val inBox = GlViewport.intoBox(geometry, 500f, 1000f)
        assertEquals(0f, inBox.left, eps)
        assertEquals(500f, inBox.width, eps)
        assertEquals(viewport.height / 2f, inBox.height, eps)
        assertEquals(viewport.top / 2f, inBox.top, eps)
        // 1:1 when the surface and the overlay share a pixel space.
        assertEquals(viewport, GlViewport.intoBox(geometry, 1000f, 2000f))
    }

    @Test
    fun intoBoxGuardsZeroSizes() {
        val geometry = GlGeometry(1000, 2000, PictureViewport.fit(1000, 2000, 1080, 1920))
        assertEquals(PictureViewport.EMPTY, GlViewport.intoBox(geometry, 0f, 1000f))
        assertEquals(PictureViewport.EMPTY, GlViewport.intoBox(geometry, 1000f, 0f))
        assertEquals(
            PictureViewport.EMPTY,
            GlViewport.intoBox(GlGeometry.EMPTY, 1000f, 1000f),
        )
    }
}
