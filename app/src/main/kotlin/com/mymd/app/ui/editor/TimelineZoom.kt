package com.mymd.app.ui.editor

import com.mymd.app.model.MAX_ZOOM_PX_PER_SEC
import com.mymd.app.model.MIN_ZOOM_PX_PER_SEC

/**
 * Zoom/pan math for the timeline strip, in seconds and pixels per second, so
 * it can be unit-tested without a device. The viewport offset is the time at
 * the left edge, which the strip stores in seconds (`offsetSec`).
 */
object TimelineZoom {

    /** Keeps `target.x` at the same timeline time while the scale changes. */
    fun anchoredOffset(
        oldOffsetSec: Float,
        oldPxPerSec: Float,
        newPxPerSec: Float,
        anchorX: Float,
    ): Float = anchorTime(oldOffsetSec, oldPxPerSec, anchorX) - anchorX / newPxPerSec

    /** Timeline time (seconds) under [anchorX] before a zoom step. */
    fun anchorTime(oldOffsetSec: Float, oldPxPerSec: Float, anchorX: Float): Float =
        oldOffsetSec + anchorX / oldPxPerSec

    /** Applies a pinch [zoom] factor and clamps it to the 20–640 px/s range. */
    fun scaledPxPerSec(current: Float, zoom: Float): Float =
        (current * zoom).coerceIn(MIN_ZOOM_PX_PER_SEC, MAX_ZOOM_PX_PER_SEC)

    /** Pan bound: 0 .. duration + 2 s, per the strip spec. */
    fun maxOffsetSec(durationMs: Long): Float = (durationMs.coerceAtLeast(0L) / 1000f) + 2f

    /** Clamps a pan offset to the strip's scroll bounds. */
    fun clampOffset(offsetSec: Float, durationMs: Long): Float =
        offsetSec.coerceIn(0f, maxOffsetSec(durationMs))
}
