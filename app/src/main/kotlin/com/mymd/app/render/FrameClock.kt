package com.mymd.app.render

/**
 * Monotonic playback clock for the GL preview (issue #9).
 *
 * The clock is anchored to `System.nanoTime` instead of accumulating frame
 * deltas: [play] records `(anchorTime, anchorPosition)` and every [tick]
 * derives the position from the wall clock. A slow or late frame therefore
 * skips ahead instead of making playback drift; [droppedFrames] counts how
 * often that happened. Driving the clock from a non-monotonic source (or
 * adding per-frame deltas) is what the anchor exists to avoid.
 *
 * Pure Kotlin (no Android imports) so [tick] boundaries, looping and seek
 * clamping are unit-testable on the JVM. The display-refresh driver lives in
 * the UI and calls [tick] once per `Choreographer` frame.
 */
class FrameClock(
    private val durationMs: () -> Long,
    private val nanoTime: () -> Long = { System.nanoTime() },
    /** Nominal display frame interval; a longer gap counts as a skip. */
    private val frameIntervalMs: Long = 16L,
) {

    /** One frame to draw at [positionMs]; [frameIndex] counts drawn frames. */
    data class Tick(val positionMs: Long, val frameIndex: Long)

    var positionMs: Long = 0L
        private set

    var playing: Boolean = false
        private set

    /** Number of frames emitted since construction. */
    var frameIndex: Long = 0L
        private set

    /** Frames the wall clock ran past while the renderer was late. */
    var droppedFrames: Long = 0L
        private set

    /** Loop at the end instead of stopping (the preview loops by default). */
    var loop: Boolean = true

    var onPlayingChanged: ((Boolean) -> Unit)? = null

    private var anchorNs = 0L
    private var anchorPositionMs = 0L
    private var lastTickNs = 0L
    private var dirty = true

    fun play(nowNs: Long = nanoTime()) {
        if (playing) return
        val total = durationMs()
        if (total > 0L && positionMs >= total) positionMs = 0L
        anchorPositionMs = positionMs
        anchorNs = nowNs
        lastTickNs = 0L
        playing = true
        dirty = true
        onPlayingChanged?.invoke(true)
    }

    fun pause(nowNs: Long = nanoTime()) {
        if (!playing) return
        advance(nowNs)
        playing = false
        dirty = true
        onPlayingChanged?.invoke(false)
    }

    /** Absolute seek; pauses nothing. The next [tick] redraws even when paused. */
    fun seekTo(targetMs: Long, nowNs: Long = nanoTime()) {
        val total = durationMs()
        positionMs = if (total > 0L) targetMs.coerceIn(0L, total) else targetMs.coerceAtLeast(0L)
        anchorPositionMs = positionMs
        anchorNs = nowNs
        lastTickNs = 0L
        dirty = true
    }

    /**
     * Advances the wall-clock-anchored position. Returns the new position; a
     * frame that arrives late jumps so playback stays in real time.
     */
    fun advance(nowNs: Long = nanoTime()): Long {
        if (!playing) return positionMs
        if (lastTickNs != 0L) {
            val deltaMs = (nowNs - lastTickNs) / 1_000_000L
            if (deltaMs > frameIntervalMs * 2L) {
                droppedFrames += deltaMs / frameIntervalMs - 1L
            }
        }
        lastTickNs = nowNs

        val total = durationMs()
        if (total <= 0L) {
            positionMs = 0L
            return positionMs
        }
        val elapsed = (nowNs - anchorNs).coerceAtLeast(0L) / 1_000_000L
        var next = anchorPositionMs + elapsed
        if (next >= total) {
            if (loop) {
                next %= total
                // Re-anchor so the next window starts from the wrapped time.
                anchorNs = nowNs
                anchorPositionMs = next
            } else {
                next = total
                playing = false
                onPlayingChanged?.invoke(false)
            }
        }
        positionMs = next
        return positionMs
    }

    /** Requests a redraw even while paused (after a seek or pipeline change). */
    fun requestFrame() {
        dirty = true
    }

    /**
     * Called once per display frame. Returns the frame to draw, or null when
     * paused with nothing pending. Emitted frames advance [frameIndex].
     */
    fun tick(nowNs: Long = nanoTime()): Tick? {
        val shouldDraw = playing || dirty
        dirty = false
        if (!shouldDraw) return null
        if (playing) advance(nowNs)
        frameIndex++
        return Tick(positionMs, frameIndex)
    }
}
