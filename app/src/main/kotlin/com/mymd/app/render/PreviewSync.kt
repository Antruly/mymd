package com.mymd.app.render

import kotlin.math.abs

/**
 * Pure decisions behind the GL preview's audio sync and decoder fallback
 * (issue #12a). No Android imports so both rules are unit-testable on the JVM.
 */

/**
 * Tracks how often the hidden audio player drifts from the timeline clock.
 *
 * The preview clock (the scrub/playhead state) is authoritative. A single
 * drifted sample is not corrected — a seek would stutter — but two consecutive
 * samples more than [thresholdMs] away ask the caller to re-seek the player to
 * the clock. Any sample inside the threshold resets the run.
 */
class AudioDriftGuard(
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
    private val strikes: Int = DEFAULT_STRIKES,
) {

    private var consecutive = 0

    /** Forgets pending drift, e.g. after a scrub or a corrective seek. */
    fun reset() {
        consecutive = 0
    }

    /**
     * Records one measured drift (audio position minus clock position, in
     * milliseconds). Returns true when the caller should re-seek this frame.
     */
    fun observe(driftMs: Long): Boolean {
        if (abs(driftMs) <= thresholdMs) {
            consecutive = 0
            return false
        }
        consecutive++
        if (consecutive >= strikes) {
            consecutive = 0
            return true
        }
        return false
    }

    companion object {
        /** Preview audio may lag or lead the picture by this much unnoticed. */
        const val DEFAULT_THRESHOLD_MS = 120L

        /** Consecutive drifted samples before a corrective seek. */
        const val DEFAULT_STRIKES = 2
    }
}

/**
 * When to abandon the GL preview for the ExoPlayer one.
 *
 * A project decodes at most [RenderTimeline.MAX_VIDEO_DECODERS] video tracks.
 * If every decoder track's file is unsupported the GL path cannot show a
 * picture at all, so the preview falls back to ExoPlayer. A single failed
 * track in a two-track project is tolerated: the other track still renders.
 */
object DecoderFallback {

    /** Failed decoders that force a fallback when the project has that many tracks. */
    const val FAILURE_LIMIT = 2

    /**
     * True when [failedDecoders] of [decoderTracks] visible video tracks could
     * not open a codec, and no picture can be decoded.
     */
    fun shouldFallBack(failedDecoders: Int, decoderTracks: Int): Boolean {
        if (decoderTracks <= 0) return false
        val needed = minOf(FAILURE_LIMIT, decoderTracks)
        return failedDecoders >= needed
    }
}
