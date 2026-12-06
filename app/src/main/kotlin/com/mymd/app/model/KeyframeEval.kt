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
    fun valueAt(clip: Clip, property: String, localMs: Long): Float = valueAt(
        keyframes = clip.keyframes,
        property = property,
        fallback = staticValue(clip, property),
        localMs = localMs,
    )

    /**
     * [valueAt] for a bare keyframe list and a caller-supplied static value
     * (issue #70). Audio envelope evaluation reads a clip's `volume` keys from
     * the render plan without needing the whole clip.
     */
    fun valueAt(
        keyframes: List<Keyframe>,
        property: String,
        fallback: Float,
        localMs: Long,
    ): Float {
        val keys = keyframes
            .filter { it.property == property }
            .sortedBy { it.atMs }
        if (keys.isEmpty()) return fallback

        val at = localMs.coerceAtLeast(0L)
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
        val span = spanMs(clip)
        val offset = (timelineMs - clip.timelineStartMs).coerceAtLeast(0L)
        val curve = clip.speedCurve
        if (curve != null) return curve.sourceOffsetMs(span, offset)
        val speed = clip.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
        return (offset * speed.toDouble()).roundToLong().coerceIn(0L, span)
    }

    /**
     * Inverse of [localMsAt]: the timeline position of a clip-local time.
     * A key at local 1000 ms on a 2× clip starting at 3000 ms sits at 3500 ms.
     */
    fun timelineMsAt(clip: Clip, localMs: Long): Long {
        val span = spanMs(clip)
        val curve = clip.speedCurve
        if (curve != null) {
            return clip.timelineStartMs + curve.timelineOffsetMs(span, localMs)
        }
        val speed = clip.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
        return clip.timelineStartMs +
            (localMs.toDouble() / speed).roundToLong()
    }

    /** Keyframe edits land on a 10 ms grid (EDITOR-SPEC §8.2). */
    const val SNAP_MS = 10L

    /** Rounds [atMs] to the nearest 10 ms keyframe grid point. */
    fun snapKeyframeMs(atMs: Long): Long =
        ((atMs + SNAP_MS / 2) / SNAP_MS) * SNAP_MS

    /** The playhead mapped to a snapped, in-clip keyframe time. */
    fun keyframeMsAt(clip: Clip, timelineMs: Long): Long =
        snapKeyframeMs(localMsAt(clip, timelineMs)).coerceIn(0L, spanMs(clip))

    /** Source span of [clip] in local milliseconds; the last valid key time. */
    fun clipSpanMs(clip: Clip): Long = spanMs(clip)

    /** Distinct keyframe times on [clip], ascending. */
    fun times(clip: Clip): List<Long> =
        clip.keyframes.map { it.atMs }.distinct().sorted()

    /** Keys at exactly [atMs], ordered by input order. */
    fun keyframesAt(clip: Clip, atMs: Long): List<Keyframe> =
        clip.keyframes.filter { it.atMs == atMs }

    /** True when [property] has a key exactly at [atMs]. */
    fun hasKeyAt(clip: Clip, property: String, atMs: Long): Boolean =
        clip.keyframes.any { it.property == property && it.atMs == atMs }

    /** Result of [toggleKeyframe]: the new list and whether a key was added. */
    data class ToggleResult(val keyframes: List<Keyframe>, val added: Boolean)

    /**
     * Adds [property]'s current value at [localMs] when there is no key there,
     * otherwise removes that property's key. The time is snapped to 10 ms and
     * clamped inside the clip, so tapping twice at the same playhead position
     * reliably adds then removes the same key (issue #14).
     */
    fun toggleKeyframe(
        clip: Clip,
        property: String,
        localMs: Long,
    ): ToggleResult {
        val at = snapKeyframeMs(localMs).coerceIn(0L, spanMs(clip))
        return if (hasKeyAt(clip, property, at)) {
            ToggleResult(removeKeyframesAt(clip, at, property), added = false)
        } else {
            ToggleResult(
                setKeyframe(clip, property, at, valueAt(clip, property, at)),
                added = true,
            )
        }
    }

    /** Adds or replaces [property]'s key at [atMs] with [value]. */
    fun setKeyframe(
        clip: Clip,
        property: String,
        atMs: Long,
        value: Float,
        easing: String = "LINEAR",
    ): List<Keyframe> {
        val at = atMs.coerceIn(0L, spanMs(clip))
        val kept = clip.keyframes.filterNot { it.property == property && it.atMs == at }
        return (kept + Keyframe(atMs = at, property = property, value = value, easing = easing))
            .sortedBy { it.atMs }
    }

    /** Removes keys at [atMs] (all properties when [property] is null). */
    fun removeKeyframesAt(
        clip: Clip,
        atMs: Long,
        property: String? = null,
    ): List<Keyframe> = clip.keyframes.filterNot { key ->
        key.atMs == atMs && (property == null || key.property == property)
    }

    /**
     * Moves every key at [fromMs] (all properties sharing the diamond) to
     * [toMs], clamped inside the clip. A destination key of the same property
     * is overwritten so a property never has two keys at one time.
     */
    fun moveKeyframesAt(clip: Clip, fromMs: Long, toMs: Long): List<Keyframe> {
        val from = fromMs.coerceIn(0L, spanMs(clip))
        val to = toMs.coerceIn(0L, spanMs(clip))
        if (from == to) return clip.keyframes
        val moving = clip.keyframes.filter { it.atMs == from }
        if (moving.isEmpty()) return clip.keyframes
        val movedProperties = moving.mapTo(HashSet()) { it.property }
        val kept = clip.keyframes.filterNot { key ->
            key.atMs == from || (key.atMs == to && key.property in movedProperties)
        }
        return (kept + moving.map { it.copy(atMs = to) }).sortedBy { it.atMs }
    }

    /** Moves one property's key from [fromMs] to [toMs]. */
    fun moveKeyframe(
        clip: Clip,
        property: String,
        fromMs: Long,
        toMs: Long,
    ): List<Keyframe> {
        val from = fromMs.coerceIn(0L, spanMs(clip))
        val to = toMs.coerceIn(0L, spanMs(clip))
        if (from == to) return clip.keyframes
        val moving = clip.keyframes.firstOrNull { it.property == property && it.atMs == from }
            ?: return clip.keyframes
        val kept = clip.keyframes.filterNot {
            (it.property == property && it.atMs == from) || (it.property == property && it.atMs == to)
        }
        return (kept + moving.copy(atMs = to)).sortedBy { it.atMs }
    }

    /** Replaces the value of [property]'s key at [atMs]; other keys unchanged. */
    fun setKeyframeValue(
        clip: Clip,
        property: String,
        atMs: Long,
        value: Float,
    ): List<Keyframe> = clip.keyframes.map { key ->
        if (key.property == property && key.atMs == atMs) key.copy(value = value) else key
    }

    /** Applies [easing] to the keys at [atMs] (one property when given). */
    fun setEasingAt(
        clip: Clip,
        atMs: Long,
        easing: String,
        property: String? = null,
    ): List<Keyframe> = clip.keyframes.map { key ->
        if (key.atMs == atMs && (property == null || key.property == property)) {
            key.copy(easing = easing)
        } else {
            key
        }
    }

    /** The closest key of [property] strictly before [atMs], or null. */
    fun previousKey(clip: Clip, property: String, atMs: Long): Keyframe? =
        clip.keyframes
            .filter { it.property == property && it.atMs < atMs }
            .maxByOrNull { it.atMs }

    /**
     * `复制上一帧值`: gives each key at [atMs] the value of its property's
     * previous key. Properties without an earlier key keep their value.
     */
    fun copyPreviousValues(clip: Clip, atMs: Long): List<Keyframe> =
        clip.keyframes.map { key ->
            if (key.atMs != atMs) return@map key
            val previous = previousKey(clip, key.property, atMs)
            if (previous != null) key.copy(value = previous.value) else key
        }

    /**
     * The clip's transform evaluated at [timelineMs]. Used by the ExoPlayer
     * fallback, which does not run the GL keyframe path (issue #14).
     */
    fun evaluatedTransformAt(clip: Clip, timelineMs: Long): Transform {
        val local = localMsAt(clip, timelineMs)
        return Transform(
            scale = valueAt(clip, SCALE, local),
            x = valueAt(clip, X, local),
            y = valueAt(clip, Y, local),
            rotation = valueAt(clip, ROTATION, local),
            alpha = valueAt(clip, ALPHA, local),
        )
    }

    /** The clip's volume evaluated at [timelineMs] (ExoPlayer fallback). */
    fun evaluatedVolumeAt(clip: Clip, timelineMs: Long): Float =
        valueAt(clip, VOLUME, localMsAt(clip, timelineMs))

    /**
     * Returns [clip] with [property]'s static value replaced by [value],
     * clamped to the property's valid range. Keyframes are left untouched;
     * this is what an inspector edit writes when the playhead is not on a key.
     */
    fun withStaticValue(clip: Clip, property: String, value: Float): Clip = when (property) {
        X -> clip.copy(transform = clip.transform.copy(x = clampPipOffset(value)))
        Y -> clip.copy(transform = clip.transform.copy(y = clampPipOffset(value)))
        SCALE -> clip.copy(transform = clip.transform.copy(scale = clampPipScale(value)))
        ROTATION -> clip.copy(transform = clip.transform.copy(rotation = clampPipRotation(value)))
        ALPHA -> clip.copy(transform = clip.transform.copy(alpha = clampPipAlpha(value)))
        VOLUME -> clip.copy(volume = if (value.isFinite()) value.coerceIn(0f, 2f) else clip.volume)
        else -> clip
    }

    /** Valid value range of [property], used by the curve panel's y axis. */
    fun valueRange(property: String): Pair<Float, Float> = when (property) {
        X, Y -> -1f to 1f
        SCALE -> com.mymd.app.model.PIP_MIN_SCALE to com.mymd.app.model.PIP_MAX_SCALE
        ROTATION -> -180f to 180f
        ALPHA -> 0f to 1f
        VOLUME -> 0f to 2f
        else -> 0f to 1f
    }

    /** Clamps [value] to the property's valid range (identity for unknowns). */
    fun clampValue(property: String, value: Float): Float = when (property) {
        X, Y -> clampPipOffset(value)
        SCALE -> clampPipScale(value)
        ROTATION -> clampPipRotation(value)
        ALPHA -> clampPipAlpha(value)
        VOLUME -> if (value.isFinite()) value.coerceIn(0f, 2f) else 1f
        else -> value
    }

    /**
     * Moves one key to [toMs] and sets its value in one step. The destination
     * is clamped inside the clip and shares the 10 ms grid.
     */
    fun updateKey(
        clip: Clip,
        property: String,
        fromMs: Long,
        toMs: Long,
        value: Float,
    ): List<Keyframe> {
        val from = fromMs.coerceIn(0L, spanMs(clip))
        val to = snapKeyframeMs(toMs).coerceIn(0L, spanMs(clip))
        val key = clip.keyframes.firstOrNull { it.property == property && it.atMs == from }
            ?: return clip.keyframes
        val kept = clip.keyframes.filterNot {
            it.property == property && (it.atMs == from || it.atMs == to)
        }
        return (kept + key.copy(atMs = to, value = clampValue(property, value)))
            .sortedBy { it.atMs }
    }

    /**
     * Inspector edits honour keyframes (issue #14): when the playhead sits on a
     * key of a property whose value the inspector changed, the key is updated
     * and the clip's static value is left alone. Properties without a key at
     * the playhead keep the ordinary static-value behaviour.
     */
    fun mergeEdit(clip: Clip, edited: Clip, timelineMs: Long): Clip {
        val at = snapKeyframeMs(localMsAt(clip, timelineMs)).coerceIn(0L, spanMs(clip))
        var result = edited
        val animated = listOf(X, Y, SCALE, ROTATION, ALPHA, VOLUME)
        animated.forEach { property ->
            val oldValue = staticValue(clip, property)
            val newValue = staticValue(edited, property)
            if (oldValue == newValue) return@forEach
            if (!hasKeyAt(clip, property, at)) return@forEach
            // Keep the static value as it was; the key carries the change.
            result = withStaticValue(result, property, oldValue)
            val existing = result.keyframes.firstOrNull {
                it.property == property && it.atMs == at
            }
            result = result.copy(
                keyframes = setKeyframeValue(result, property, at, newValue).map { key ->
                    // A brand-new key starts linear; an existing one keeps its easing.
                    if (key.property == property && key.atMs == at) {
                        key.copy(easing = existing?.easing ?: "LINEAR")
                    } else {
                        key
                    }
                },
            )
        }
        return result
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
