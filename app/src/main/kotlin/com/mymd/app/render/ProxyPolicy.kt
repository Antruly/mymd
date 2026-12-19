package com.mymd.app.render

import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure rules for 540p preview proxies (issue #22 / #109, EDITOR-SPEC §1.3).
 *
 * A source clip gets a proxy when it is longer than [LONG_SOURCE_MS] (10 min),
 * larger than [LONG_SOURCE_BYTES] (4 GB), or its picture is above 1080p on
 * either edge. A long project ([LONG_PROJECT_MS], issue #22b) also previews
 * through proxies when a source would shrink. The rules stay free of Android
 * imports so they run in `testDebugUnitTest`.
 */
object ProxyPolicy {

    /** Sources longer than ten minutes are proxied for scrubbing. */
    const val LONG_SOURCE_MS = 10L * 60L * 1000L

    /** Sources larger than 4 GB are proxied so preview never decodes them raw. */
    const val LONG_SOURCE_BYTES = 4L * 1024L * 1024L * 1024L

    /**
     * A project at or above the editor's 20-minute warning threshold previews
     * through proxies even when each individual source is short: 60 back-to-
     * back 30 s 1080p clips are a 30-minute project, and decoding them at full
     * resolution drops preview fps and raises strip jank (issue #22b).
     */
    const val LONG_PROJECT_MS = 20L * 60L * 1000L

    /** 1080p is 1920×1080; anything wider/taller on either axis is "above". */
    const val MAX_LONG_EDGE = 1920
    const val MAX_SHORT_EDGE = 1080

    /** Proxy picture height (short edge for portrait footage). */
    const val PROXY_SHORT_EDGE = 540

    /** ~1.5 Mbps, as specified for the preview proxy. */
    const val PROXY_BITRATE = 1_500_000

    /** True when a long project should preview through proxies (issue #22b). */
    fun needsProxyForProject(projectDurationMs: Long): Boolean =
        projectDurationMs >= LONG_PROJECT_MS

    /**
     * True when a proxy would actually lower the decoded picture: the short
     * edge is above [PROXY_SHORT_EDGE]. Used for the long-project force rule so
     * a 540p source is not transcoded into an identical 540p proxy (#22b).
     */
    fun proxyWouldShrink(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return minOf(width, height) > PROXY_SHORT_EDGE
    }

    /**
     * True when [durationMs] (> 10 min), [sizeBytes] (> 4 GB) or the
     * [width]×[height] picture (> 1080p) needs a proxy.
     */
    fun needsProxy(
        durationMs: Long,
        width: Int,
        height: Int,
        sizeBytes: Long = 0L,
    ): Boolean {
        if (durationMs > LONG_SOURCE_MS) return true
        if (sizeBytes > LONG_SOURCE_BYTES) return true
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
