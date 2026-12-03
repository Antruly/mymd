package com.mymd.app.ui.editor

import kotlin.math.roundToLong

/**
 * Timeline range currently visible in the strip, in milliseconds. Used to
 * virtualise drawing so a 30-minute project only paints the clips, beats and
 * ruler ticks inside the viewport (issue #22).
 */
data class StripWindow(val startMs: Long, val endMs: Long) {
    /** Half-open overlap test, matching clip placement semantics. */
    fun intersects(itemStartMs: Long, itemEndMs: Long): Boolean =
        itemEndMs > startMs && itemStartMs < endMs

    fun contains(ms: Long): Boolean = ms >= startMs && ms < endMs
}

/** Pure windowing math, testable without Compose or a device. */
object StripWindowMath {

    /** Visible ms range for the strip's current offset, zoom and width. */
    fun visible(
        offsetSec: Float,
        pxPerSec: Float,
        widthPx: Float,
        durationMs: Long,
    ): StripWindow {
        if (pxPerSec <= 0f || widthPx <= 0f) return StripWindow(0L, 0L)
        val start = (offsetSec.coerceAtLeast(0f) * 1000f).roundToLong()
        val end = ((offsetSec.coerceAtLeast(0f) + widthPx / pxPerSec) * 1000f).roundToLong()
        val clampedEnd = end.coerceAtMost(durationMs.coerceAtLeast(start))
        return StripWindow(start, clampedEnd.coerceAtLeast(start))
    }

    /**
     * First list index worth drawing for [window]. [starts] must be ascending;
     * [ends] parallel it. Uses a running maximum of [ends] so a long clip that
     * began before the viewport is still included.
     */
    fun firstVisibleIndex(starts: LongArray, ends: LongArray, window: StripWindow): Int {
        if (starts.isEmpty()) return 0
        val prefixMaxEnd = LongArray(starts.size)
        var maxEnd = Long.MIN_VALUE
        for (i in starts.indices) {
            maxEnd = maxOf(maxEnd, ends.getOrElse(i) { starts[i] })
            prefixMaxEnd[i] = maxEnd
        }
        return lowerBound(prefixMaxEnd, window.startMs + 1L).coerceAtMost(starts.size)
    }

    /** Item indices in [starts] ascending whose range intersects [window]. */
    fun visibleRange(starts: LongArray, ends: LongArray, window: StripWindow): IntRange {
        val first = firstVisibleIndex(starts, ends, window)
        var last = first
        while (last < starts.size && starts[last] < window.endMs) last++
        return if (last <= first) IntRange.EMPTY else first until last
    }

    /** Binary search for the first element >= [value] in ascending [values]. */
    fun lowerBound(values: LongArray, value: Long): Int {
        var low = 0
        var high = values.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (values[mid] < value) low = mid + 1 else high = mid
        }
        return low
    }

    /** Items whose half-open range intersects [window]. */
    fun <T> itemsInWindow(
        items: List<T>,
        startMs: (T) -> Long,
        endMs: (T) -> Long,
        window: StripWindow,
    ): List<T> = items.filter { window.intersects(startMs(it), endMs(it)) }
}
