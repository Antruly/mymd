package com.mymd.app.render

import kotlin.math.floor

/** Largest preview pinch zoom (issue #69): fit = 1, zoomed in = 3. */
const val PREVIEW_MAX_ZOOM = 3f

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
     * The picture rect after the preview's two-finger zoom (issue #69).
     * [zoom] is clamped to 1..3 (`fit` .. `3x`), [panX]/[panY] are fractions of
     * the viewport and are clamped so a zoomed picture can never expose a gap
     * at the frame edge. At zoom 1 the result equals [pictureRect] (pan is
     * ignored), so the overlay mapping is unchanged until the user zooms.
     */
    fun previewPictureRect(
        viewportWidth: Int,
        viewportHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
        zoom: Float,
        panX: Float = 0f,
        panY: Float = 0f,
    ): PictureViewport {
        val out = FloatArray(4)
        writePreviewPictureRect(
            out, viewportWidth, viewportHeight, contentWidth, contentHeight,
            zoom, panX, panY,
        )
        val empty = out[2] <= 0f || out[3] <= 0f
        return if (empty) PictureViewport.EMPTY
        else PictureViewport(out[0], out[1], out[2], out[3])
    }

    /**
     * [previewPictureRect] written into [out] as `left, top, width, height`
     * without allocating (issue #85). The compositor calls this every frame;
     * the allocating overload is implemented through it so both cannot drift.
     * [out] must hold at least four floats.
     */
    fun writePreviewPictureRect(
        out: FloatArray,
        viewportWidth: Int,
        viewportHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
    ) {
        // The base fit is computed inline (PictureViewport.fit allocates, and
        // this runs every frame); the formula matches it exactly.
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 0f
            return
        }
        val cw = if (contentWidth > 0) contentWidth else viewportWidth
        val ch = if (contentHeight > 0) contentHeight else viewportHeight
        val contentAspect = cw.toFloat() / ch
        val viewportAspect = viewportWidth.toFloat() / viewportHeight
        val baseWidth: Float
        val baseHeight: Float
        if (contentAspect >= viewportAspect) {
            baseWidth = viewportWidth.toFloat()
            baseHeight = viewportWidth / contentAspect
        } else {
            baseWidth = viewportHeight * contentAspect
            baseHeight = viewportHeight.toFloat()
        }
        val baseLeft = (viewportWidth - baseWidth) / 2f
        val baseTop = (viewportHeight - baseHeight) / 2f
        // No takeIf here: it would box the Float on a per-frame path.
        val z = if (zoom.isFinite()) zoom.coerceIn(1f, 3f) else 1f
        if (z == 1f) {
            out[0] = baseLeft; out[1] = baseTop
            out[2] = baseWidth; out[3] = baseHeight
            return
        }
        // Same rule as clampPreviewPan, inlined: this path runs every frame and
        // must not allocate (clampPreviewPan returns a Pair).
        val maxX = ((baseWidth * z - viewportWidth) / 2f)
            .coerceAtLeast(0f) / viewportWidth.coerceAtLeast(1)
        val maxY = ((baseHeight * z - viewportHeight) / 2f)
            .coerceAtLeast(0f) / viewportHeight.coerceAtLeast(1)
        val clampedPanX = panX.coerceIn(-maxX, maxX)
        val clampedPanY = panY.coerceIn(-maxY, maxY)
        val width = baseWidth * z
        val height = baseHeight * z
        val centreX = viewportWidth / 2f + clampedPanX * viewportWidth
        val centreY = viewportHeight / 2f + clampedPanY * viewportHeight
        out[0] = centreX - width / 2f
        out[1] = centreY - height / 2f
        out[2] = width
        out[3] = height
    }

    /**
     * The zoomed picture rect the compositor actually draws, with the same
     * half-pixel [nudge] as [drawnPictureRect]. Overlays map through this rect
     * while the preview is pinched in (issue #69), and at zoom 1 it equals
     * [drawnPictureRect].
     */
    fun drawnPreviewRect(
        viewportWidth: Int,
        viewportHeight: Int,
        contentWidth: Int,
        contentHeight: Int,
        zoom: Float,
        panX: Float = 0f,
        panY: Float = 0f,
    ): PictureViewport {
        val picture = previewPictureRect(
            viewportWidth, viewportHeight, contentWidth, contentHeight, zoom, panX, panY,
        )
        if (picture.isEmpty) return picture
        return picture.copy(
            left = picture.left + nudge(viewportWidth),
            top = picture.top + nudge(viewportHeight),
        )
    }

    /**
     * Clamps a viewport-fraction pan so the zoomed picture always covers the
     * viewport on an axis where it is larger than the viewport. An axis whose
     * picture is still narrower than the viewport keeps the picture centred
     * (pan 0), matching the letterbox look at low zoom.
     */
    fun clampPreviewPan(
        panX: Float,
        panY: Float,
        zoom: Float,
        base: PictureViewport,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Pair<Float, Float> {
        val z = zoom.coerceIn(1f, 3f)
        val maxX = ((base.width * z - viewportWidth) / 2f)
            .coerceAtLeast(0f) / viewportWidth.coerceAtLeast(1)
        val maxY = ((base.height * z - viewportHeight) / 2f)
            .coerceAtLeast(0f) / viewportHeight.coerceAtLeast(1)
        return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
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