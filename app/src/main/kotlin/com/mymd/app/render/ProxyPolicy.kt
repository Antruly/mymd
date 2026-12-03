package com.mymd.app.render

import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure rules for 540p preview proxies (issue #22, EDITOR-SPEC §1.3).
 *
 * A source gets a proxy when it is longer than [LONG_SOURCE_MS] or its picture
 * is above 1080p on either edge. The rules stay free of Android imports so they
 * run in `testDebugUnitTest`.
 */
object ProxyPolicy {

    /** Sources longer than one minute are proxied for scrubbing. */
    const val LONG_SOURCE_MS = 60_000L

    /** 1080p is 1920×1080; anything wider/taller on either axis is "above". */
    const val MAX_LONG_EDGE = 1920
    const val MAX_SHORT_EDGE = 1080

    /** Proxy picture height (short edge for portrait footage). */
    const val PROXY_SHORT_EDGE = 540

    /** ~1.5 Mbps, as specified for the preview proxy. */
    const val PROXY_BITRATE = 1_500_000

    /** True when [durationMs] or the [width]×[height] picture needs a proxy. */
    fun needsProxy(durationMs: Long, width: Int, height: Int): Boolean {
        if (durationMs > LONG_SOURCE_MS) return true
        if (width <= 0 || height <= 0) return false
        val longEdge = maxOf(width, height)
        val shortEdge = minOf(width, height)
        return longEdge > MAX_LONG_EDGE || shortEdge > MAX_SHORT_EDGE
    }

    /**
     * Proxy size that preserves the source aspect and puts its **short** edge at
     * [PROXY_SHORT_EDGE] (never upscaling). Both edges are even, which H.264
     * encoders require.
     */
    fun proxySize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        val shortEdge = min(PROXY_SHORT_EDGE, minOf(width, height))
        val scale = shortEdge.toFloat() / minOf(width, height)
        return even((width * scale).roundToInt()) to even((height * scale).roundToInt())
    }

    /**
     * Stable cache file name for a source fingerprint. [contentHash] is a hex
     * SHA-256 sample; [sizeBytes] is mixed in so a truncated/regrown file can
     * never collide with its old proxy.
     */
    fun cacheKey(contentHash: String, sizeBytes: Long): String {
        val cleaned = contentHash.lowercase(Locale.US)
            .filter { it in '0'..'9' || it in 'a'..'f' }
            .take(32)
            .ifBlank { "source" }
        val size = sizeBytes.coerceAtLeast(0L).toString(16)
        return "$cleaned-$size.mp4"
    }

    private fun even(value: Int): Int {
        val clamped = value.coerceAtLeast(2)
        return if (clamped % 2 == 0) clamped else clamped - 1
    }
}
