package com.mymd.app.render

/**
 * Pure release rules for preview resources (issue #22).
 *
 * The Android side feeds it trim-memory levels and idle time; keeping the
 * decisions here makes the policy testable without a device.
 */
object RenderResourcePolicy {

    /** A paused preview releases its codecs after this much inactivity. */
    const val IDLE_RELEASE_MS = 30_000L

    /** At most this many external video textures may be alive at once. */
    const val MAX_TEXTURE_SLOTS = 8

    /** Trim-frame bitmap cache bound (thumbnails). */
    const val MAX_THUMBNAILS = 24

    // ComponentCallbacks2 levels, copied as ints to keep this file JVM-pure.
    const val TRIM_MEMORY_RUNNING_LOW = 10
    const val TRIM_MEMORY_RUNNING_CRITICAL = 15
    const val TRIM_MEMORY_COMPLETE = 80

    /** Release decoders/textures under any pressure at or above RUNNING_LOW. */
    fun shouldReleaseOnTrimMemory(level: Int): Boolean = level >= TRIM_MEMORY_RUNNING_LOW

    /** A paused preview that has been idle long enough can drop its codecs. */
    fun shouldReleaseOnIdle(paused: Boolean, idleMs: Long): Boolean =
        paused && idleMs >= IDLE_RELEASE_MS

    /** How many slots must be evicted to get back inside [max]. */
    fun excessSlots(openSlots: Int, max: Int = MAX_TEXTURE_SLOTS): Int =
        (openSlots - max).coerceAtLeast(0)
}
