package com.mymd.app.render

import kotlin.math.floor

/**
 * The letterboxed **picture** rectangle inside the GL output surface, in
 * surface pixels (issue #49).
 *
 * [GlCompositor] fits the project frame into its viewport with black bars, so
 * the picture is smaller than the surface whenever the two aspects differ.
 * Overlay drawing, hit-testing and the Compose selection layer must use
 * exactly this rectangle — not the `SurfaceView` bounds — or a text/sticker
 * handle drifts away from the pixels it is supposed to wrap.
 *
 * Pure Kotlin (no Android imports) so the fit is unit-tested on the JVM from
 * the same function the compositor uses.
 */
data class PictureViewport(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    companion object {
        val EMPTY = PictureViewport(0f, 0f, 0f, 0f)

        /**
         * Fits a `contentWidth`×`contentHeight` picture into a
         * `viewportWidth`×`viewportHeight` output with centred bars: the same
         * rule `GlCompositor.contentProjection` applies to its layers.
         *
         * Non-positive viewport sizes return [EMPTY]. A non-positive content
         * size means "content fills the viewport", exactly like the
         * compositor's fallback when [GlCompositor.setContentSize] was never
         * given a project size.
         */
        fun fit(
            viewportWidth: Int,
            viewportHeight: Int,
            contentWidth: Int,
            contentHeight: Int,
        ): PictureViewport {
            if (viewportWidth <= 0 || viewportHeight <= 0) return EMPTY
            val cw = if (contentWidth > 0) contentWidth else viewportWidth
            val ch = if (contentHeight > 0) contentHeight else viewportHeight
            val contentAspect = cw.toFloat() / ch
            val viewportAspect = viewportWidth.toFloat() / viewportHeight
            val fitWidthPx: Float
            val fitHeightPx: Float
            if (contentAspect >= viewportAspect) {
                // Wider than the viewport: full width, bars above and below.
                fitWidthPx = viewportWidth.toFloat()
                fitHeightPx = viewportWidth / contentAspect
            } else {
                // Taller than the viewport: full height, bars left and right.
                fitWidthPx = viewportHeight * contentAspect
                fitHeightPx = viewportHeight.toFloat()
            }
            return PictureViewport(
                left = (viewportWidth - fitWidthPx) / 2f,
                top = (viewportHeight - fitHeightPx) / 2f,
                width = fitWidthPx,
                height = fitHeightPx,
            )
        }
    }
}

/**
 * The compositor's output size together with the picture inside it (issue
 * #49). [picture] is in the same pixel space as [viewportWidth]×
 * [viewportHeight].
 */
data class GlGeometry(
    val viewportWidth: Int,
    val viewportHeight: Int,
    val picture: PictureViewport,
) {
    companion object {
        val EMPTY = GlGeometry(0, 0, PictureViewport.EMPTY)
    }
}

/** Fits the project frame into a viewport, the one rule GL and Compose share. */
object GlViewport {

    /**
     * The picture rectangle after `glViewport(0, 0, viewportWidth,
     * viewportHeight)` and the content projection. Non-positive sizes fall
     * back exactly like `GlCompositor.contentProjection`: an unknown content
     * size means "content fills the viewport".
     */
    fun pictureRect(
        viewportWidth: Int,
        viewportHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
    ): PictureViewport =
        PictureViewport.fit(viewportWidth, viewportHeight, contentWidth, contentHeight)

    /**
     * The sub-pixel translation, in output pixels, that moves content centred
     * on NDC 0 from a pixel boundary onto a pixel centre. The compositor
     * applies it to every layer (a layer centred at NDC 0 straddles four
     * pixels and shimmers without it); the published picture rect must carry
     * the same shift or the overlay is half a pixel out. 0..0.5 px.
     */
    fun nudge(viewportExtent: Int): Float {
        if (viewportExtent <= 0) return 0f
        val centre = viewportExtent / 2f
        return 0.5f - (centre - floor(centre))
    }

    /**
     * The picture rectangle the compositor actually draws, including
     * [nudge]. [pictureRect] is the unshifted fit, used for the projection's
     * scale; this is what the overlay layer must map through.
     */
    fun drawnPictureRect(
        viewportWidth: Int,
        viewportHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
    ): PictureViewport {
        val picture = pictureRect(viewportWidth, viewportHeight, contentWidth, contentHeight)
        if (picture.isEmpty) return picture
        return picture.copy(
            left = picture.left + nudge(viewportWidth),
            top = picture.top + nudge(viewportHeight),
        )
    }

    /**
     * Converts [geometry]'s pixel picture rect into a box of
     * [boxWidth]×[boxHeight] pixels. The GL surface and the Compose overlay
     * usually share a 1:1 pixel scale, but a transient surface size during a
     * rotation must not shift the overlays, so the ratio is applied.
     */
    fun intoBox(
        geometry: GlGeometry,
        boxWidth: Float,
        boxHeight: Float,
    ): PictureViewport {
        if (geometry.viewportWidth <= 0 || geometry.viewportHeight <= 0 ||
            boxWidth <= 0f || boxHeight <= 0f
        ) {
            return PictureViewport.EMPTY
        }
        val scaleX = boxWidth / geometry.viewportWidth
        val scaleY = boxHeight / geometry.viewportHeight
        val picture = geometry.picture
        return PictureViewport(
            left = picture.left * scaleX,
            top = picture.top * scaleY,
            width = picture.width * scaleX,
            height = picture.height * scaleY,
        )
    }
}