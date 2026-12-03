package com.mymd.app.model

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure keyframe evaluation and maintenance for clips (EDITOR-SPEC §8).
 *
 * Keyframes store [Keyframe.atMs] in the clip's local time domain: milliseconds
 * from the clip's in-point with the clip speed applied, so a 2x clip reaches a
 * key at local 1000 ms at timeline +500 ms. [localMsAt] performs that mapping;
 * [valueAt] expects the already-mapped value so callers do not pay for it per
 * property.
 *
 * No Android imports: the evaluator is shared by the editor UI, the GLES
 * preview and the exporter, and is covered by JVM unit tests.
 */
object KeyframeEval {

    const val X = "x"
    const val Y = "y"
    const val SCALE = "scale"
    const val ROTATION = "rotation"
    const val ALPHA = "alpha"
    const val VOLUME = "volume"

    /** Property names the evaluator knows how to read from [Clip]. */
    val SUPPORTED_PROPERTIES: Set<String> = setOf(X, Y, SCALE, ROTATION, ALPHA, VOLUME)

    /** True when [property] has at least one keyframe on [clip]. */
    fun has(clip: Clip, property: String): Boolean =
        clip.keyframes.any { it.property == property }

    /** Distinct property names that have keyframes on [clip]. */
    fun properties(clip: Clip): Set<String> =
        clip.keyframes.mapTo(LinkedHashSet()) { it.property }

    /**
     * The non-animated value of [property] used when no keyframe exists.
     * Unknown properties evaluate to 0 so a corrupt project cannot crash the
     * preview; supported names are listed in [SUPPORTED_PROPERTIES].
     */
    fun staticValue(clip: Clip, property: String): Float = when (property) {
        X -> clip.transform.x
        Y -> clip.transform.y
        SCALE -> clip.transform.scale
        ROTATION -> clip.transform.rotation
        ALPHA -> clip.transform.alpha
        VOLUME -> clip.volume
        else -> 0f
    }

    /**
     * Value of [property] at [localMs] (clip-local, speed already applied).
     *
     * With no keyframes the static value is returned; with a single keyframe
     * that value holds for the whole clip. Outside the keyframe range the
     * first/last value is clamped (no extrapolation). Between two keys the
     * value is interpolated with the easing chosen on the left key, with the
     * segment normalised to `t ∈ [0, 1]`.
     *
     * Keys are sorted by [Keyframe.atMs]; for equal times the input order is
     * kept (stable), so the last written key wins for that property.
     */
    fun valueAt(clip: Clip, property: String, localMs: Long): Float {
        val keys = clip.keyframes
            .filter { it.property == property }
            .sortedBy { it.atMs }
        if (keys.isEmpty()) return staticValue(clip, property)

        val at = localMs.coerceIn(0L, spanMs(clip))
        val first = keys.first()
        val last = keys.last()

        if (at <= first.atMs) {
            // Clamp before the range; the last key written at that time wins.
            return keys.last { it.atMs == first.atMs }.value
        }
        if (at >= last.atMs) {
            return last.value
        }

        // `at` is strictly inside the range, so a key at or before it exists
        // and the next key is strictly later (duplicate times all collapse to
        // the same left index).
        val leftIndex = keys.indexOfLast { it.atMs <= at }
        val left = keys[leftIndex]
        val right = keys[leftIndex + 1]
        val width = (right.atMs - left.atMs).toFloat()
        if (width <= 0f) return right.value

        val t = ((at - left.atMs) / width).coerceIn(0f, 1f)
        return lerp(left.value, right.value, ease(left.easing, t))
    }

    /**
     * Maps a timeline position to the clip-local domain used by keyframes:
     * `(timelineMs - timelineStartMs) * speed`, clamped to the source span
     * `0..(outMs - inMs)`.
     */
    fun localMsAt(clip: Clip, timelineMs: Long): Long {
        val speed = clip.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
        return ((timelineMs - clip.timelineStartMs) * speed.toDouble())
            .roundToLong()
            .coerceIn(0L, spanMs(clip))
    }

    // --- maintenance -------------------------------------------------------

    /**
     * Splits the keyframes of [clip] at [atLocalMs] for a clip split: the left
     * half keeps keys at or before the cut, the right half keeps keys at or
     * after it shifted by `-atLocalMs`. A key exactly on the cut appears in
     * both halves (at the end of the left, at time 0 of the right). Keys
     * outside the clip window `0..(outMs - inMs)` are dropped.
     *
     * Both lists are ordered by [Keyframe.atMs], stable for equal times.
     */
    fun splitKeyframes(
        clip: Clip,
        atLocalMs: Long,
    ): Pair<List<Keyframe>, List<Keyframe>> {
        val cut = atLocalMs.coerceIn(0L, spanMs(clip))
        val usable = clip.keyframes.filter { it.atMs in 0L..spanMs(clip) }
        val left = usable.filter { it.atMs <= cut }.sortedBy { it.atMs }
        val right = usable
            .filter { it.atMs >= cut }
            .map { it.copy(atMs = it.atMs - cut) }
            .sortedBy { it.atMs }
        return left to right
    }

    /**
     * Keyframes after trimming a clip to the source window
     * `newInMs..newOutMs`: keys outside the window are dropped, the rest shift
     * back by the new in-point, and the count of dropped keys is reported so
     * the editor can toast it (spec §8.2).
     */
    fun trimKeyframesDetailed(
        clip: Clip,
        newInMs: Long,
        newOutMs: Long,
    ): KeyframeTrimResult {
        val shift = newInMs - clip.inMs
        val newSpan = (newOutMs - newInMs).coerceAtLeast(0L)
        val kept = clip.keyframes
            .filter { it.atMs in shift..(shift + newSpan) }
            .map { it.copy(atMs = it.atMs - shift) }
            .sortedBy { it.atMs }
        return KeyframeTrimResult(kept, clip.keyframes.size - kept.size)
    }

    /** [trimKeyframesDetailed] without the dropped count. */
    fun trimKeyframes(clip: Clip, newInMs: Long, newOutMs: Long): List<Keyframe> =
        trimKeyframesDetailed(clip, newInMs, newOutMs).keyframes

    /**
     * Rescales keyframe times when the clip speed changes, so each key keeps
     * its position on the timeline (EDITOR-SPEC §5.3). A key sits at timeline
     * `atMs / speed`, so `atMs` is scaled by `newSpeed / oldSpeed` (1x → 2x
     * doubles the times). The result is ordered by time, stable for equal
     * times.
     */
    fun retimeKeyframes(clip: Clip, oldSpeed: Float, newSpeed: Float): List<Keyframe> {
        val oldRate = oldSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val newRate = newSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val ratio = newRate / oldRate
        return clip.keyframes
            .map { it.copy(atMs = (it.atMs * ratio).roundToLong()) }
            .sortedBy { it.atMs }
    }

    // --- internals ---------------------------------------------------------

    /** Source span of a clip in local milliseconds. */
    private fun spanMs(clip: Clip): Long = (clip.outMs - clip.inMs).coerceAtLeast(0L)

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /**
     * Cubic easing applied to a normalised segment time. Unknown easing names
     * fall back to linear so projects written by newer versions still render.
     */
    private fun ease(name: String, t: Float): Float {
        val key = name.trim().uppercase(Locale.ROOT).replace('-', '_')
        return when (key) {
            "EASE_IN" -> t * t * t
            "EASE_OUT" -> {
                val u = 1f - t
                1f - u * u * u
            }
            "EASE_IN_OUT" -> if (t < 0.5f) {
                4f * t * t * t
            } else {
                val u = -2f * t + 2f
                1f - u * u * u / 2f
            }
            else -> t
        }
    }
}

/**
 * Result of [KeyframeEval.trimKeyframesDetailed]: the surviving keyframes and
 * how many were dropped because they fell outside the new window.
 */
data class KeyframeTrimResult(
    val keyframes: List<Keyframe>,
    val dropped: Int,
)
