package com.mymd.app.model

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

/** Slowest speed a curve point accepts (issue #70). */
const val MIN_CURVE_SPEED = 0.1f

/** Fastest speed a curve point accepts (issue #70). */
const val MAX_CURVE_SPEED = 8f

/** Most points the 曲线变速 editor allows. */
const val MAX_SPEED_POINTS = 6

/**
 * One point of a speed curve. [timeRatio] is 0..1 across the clip's **source**
 * span (0 = in-point, 1 = out-point), [speed] is 0.1..8×.
 */
data class SpeedPoint(val timeRatio: Float, val speed: Float)

/** A source-time window of a curve with its timeline mapping, in ms. */
data class SpeedRetimeSegment(
    val sourceFromMs: Double,
    val sourceToMs: Double,
    val timelineFromMs: Double,
    val timelineToMs: Double,
    val speedFrom: Double,
    val speedTo: Double,
) {
    /** True when the speed does not change inside this window. */
    val isFlat: Boolean get() = abs(speedTo - speedFrom) < 1e-4
}

/**
 * A piecewise-linear speed curve (issue #70).
 *
 * Points are positions in the clip's *source* domain (`timeRatio` 0..1 between
 * [com.mymd.app.model.Clip.inMs] and `outMs`) carrying a playback speed. The
 * curve is the single source of truth for:
 *
 * - clip duration, `∫ ds / v(s)` over the source span;
 * - source ↔ timeline position mapping (both directions);
 * - `setpts` retiming in the exporter and the preview's playback rate.
 *
 * Speeds are clamped to [MIN_CURVE_SPEED]..[MAX_CURVE_SPEED]; ratios are
 * clamped to 0..1, sorted and de-duplicated. The curve is flat outside its
 * first/last point, so a single point means "uniform speed".
 */
class SpeedCurve private constructor(points: List<SpeedPoint>) {

    /** Normalised points: sorted, one per ratio, endpoints covered. */
    val points: List<SpeedPoint> = normalize(points)

    /** Pre-computed windows with cumulative timeline fractions (time / span). */
    private val windows: List<Window> = buildWindows(this.points)

    /** Total playback time per unit of source span (`∫ ds / v(s)`). */
    val timelineFraction: Double = windows.lastOrNull()?.timeTo ?: 1.0

    /** Speed at [ratio] of the source span, linearly interpolated. */
    fun speedAtRatio(ratio: Float): Float {
        val u = ratio.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val window = windows.firstOrNull { u <= it.u1 + 1e-6f } ?: return points.last().speed
        val span = window.u1 - window.u0
        if (span <= 1e-6f) return window.v1
        val p = ((u - window.u0) / span).coerceIn(0f, 1f)
        return (window.v0 + (window.v1 - window.v0) * p).toFloat()
    }

    /** Fraction (0..1) of the clip's timeline length at source [ratio]. */
    fun timelineFractionAtSourceRatio(ratio: Float): Double {
        val u = ratio.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val window = windows.firstOrNull { u <= it.u1 + 1e-6f } ?: return 1.0
        val span = window.u1 - window.u0
        val raw = if (span <= 1e-6f) {
            window.timeTo
        } else {
            val p = ((u - window.u0) / span).coerceIn(0f, 1f).toDouble()
            window.timeFrom + window.timeAtProgress(p)
        }
        return (raw / timelineFraction).coerceIn(0.0, 1.0)
    }

    /** Source ratio (0..1) at [timelineFraction] (0..1) of the clip. */
    fun sourceRatioAtTimelineFraction(timelineFraction: Float): Float {
        val t = timelineFraction.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        // Windows count time in source-span units; the caller speaks in
        // fractions of the clip's playing time.
        val local = t.toDouble() * this.timelineFraction
        val window = windows.firstOrNull { local <= it.timeTo + 1e-9 }
            ?: return points.last().timeRatio
        return window.sourceAtTime(local).toFloat()
    }

    /** Timeline length of a clip whose source span is [sourceSpanMs]. */
    fun durationMs(sourceSpanMs: Long): Long {
        if (sourceSpanMs <= 0L) return 0L
        return (sourceSpanMs * timelineFraction).roundToLong().coerceAtLeast(0L)
    }

    /** Average speed over [sourceSpanMs]; the value stored in `Clip.speed`. */
    fun averageSpeed(sourceSpanMs: Long): Float {
        val duration = durationMs(sourceSpanMs)
        if (duration <= 0L || sourceSpanMs <= 0L) return points.first().speed
        return (sourceSpanMs.toDouble() / duration.toDouble()).toFloat()
            .coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
    }

    /** Source offset (ms) for a timeline offset [timelineOffsetMs]. */
    fun sourceOffsetMs(
        sourceSpanMs: Long,
        timelineOffsetMs: Long,
    ): Long {
        if (sourceSpanMs <= 0L) return 0L
        val duration = durationMs(sourceSpanMs)
        if (duration <= 0L) return 0L
        val fraction = timelineOffsetMs.coerceIn(0L, duration).toFloat() / duration.toFloat()
        return (sourceRatioAtTimelineFraction(fraction) * sourceSpanMs).roundToLong()
            .coerceIn(0L, sourceSpanMs)
    }

    /** Timeline offset (ms) for a source offset [sourceOffsetMs]. */
    fun timelineOffsetMs(
        sourceSpanMs: Long,
        sourceOffsetMs: Long,
    ): Long {
        if (sourceSpanMs <= 0L) return 0L
        val ratio = (sourceOffsetMs.coerceIn(0L, sourceSpanMs).toFloat() / sourceSpanMs)
        return (timelineFractionAtSourceRatio(ratio) * durationMs(sourceSpanMs)).roundToLong()
            .coerceIn(0L, durationMs(sourceSpanMs))
    }

    /** Playback speed at a timeline offset into the clip. */
    fun speedAtTimelineOffset(sourceSpanMs: Long, timelineOffsetMs: Long): Float {
        if (sourceSpanMs <= 0L) return points.first().speed
        val ratio = sourceOffsetMs(sourceSpanMs, timelineOffsetMs).toFloat() / sourceSpanMs
        return speedAtRatio(ratio)
    }

    /**
     * The part of this curve covering source ratios [fromRatio]..[toRatio],
     * rescaled to its own 0..1 domain. Used when a clip is split or trimmed.
     */
    fun subCurve(fromRatio: Float, toRatio: Float): SpeedCurve {
        val from = fromRatio.coerceIn(0f, 1f)
        val to = toRatio.coerceIn(0f, 1f)
        if (to <= from) return flat(speedAtRatio(from))
        val result = mutableListOf(
            SpeedPoint(0f, speedAtRatio(from)),
        )
        points.filter { it.timeRatio > from && it.timeRatio < to }.forEach { point ->
            result += SpeedPoint(
                timeRatio = ((point.timeRatio - from) / (to - from)).coerceIn(0f, 1f),
                speed = point.speed,
            )
        }
        result += SpeedPoint(1f, speedAtRatio(to))
        return of(result)
    }

    /** Replaces or adds a point, keeping at most [MAX_SPEED_POINTS] points. */
    fun withPoint(point: SpeedPoint): SpeedCurve {
        val ratio = point.timeRatio.coerceIn(0f, 1f)
        val speed = point.speed.coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
        // Moving an existing point is unlimited; adding is capped.
        val existing = points.firstOrNull { abs(it.timeRatio - ratio) < 0.02f }
        if (existing == null && points.size >= MAX_SPEED_POINTS) return this
        val kept = points.filterNot { abs(it.timeRatio - ratio) < 0.02f }
        return of(kept + SpeedPoint(ratio, speed))
    }

    /** Removes the point nearest [ratio]; one point always remains. */
    fun withoutPointNear(ratio: Float): SpeedCurve {
        if (points.size <= 1) return this
        val nearest = points.minByOrNull { abs(it.timeRatio - ratio) } ?: return this
        return of(points - nearest)
    }

    /**
     * Replaces the point at [index] with a new ratio/speed. Editing by index
     * keeps a drag attached to the same point even when two points cross; the
     * normaliser then keeps one point per time.
     */
    fun replacingPoint(index: Int, ratio: Float, speed: Float): SpeedCurve {
        if (index !in points.indices) return this
        val kept = points.filterIndexed { i, _ -> i != index }
        return of(kept + SpeedPoint(ratio.coerceIn(0f, 1f), speed))
    }

    /** Every retime window for a clip whose source span is [sourceSpanMs]. */
    fun retimeSegments(sourceSpanMs: Long): List<SpeedRetimeSegment> {
        val span = sourceSpanMs.coerceAtLeast(1L).toDouble()
        return windows.map { window ->
            SpeedRetimeSegment(
                sourceFromMs = window.u0 * span,
                sourceToMs = window.u1 * span,
                timelineFromMs = window.timeFrom * span,
                timelineToMs = window.timeTo * span,
                speedFrom = window.v0.toDouble(),
                speedTo = window.v1.toDouble(),
            )
        }
    }

    /** Short Chinese summary such as `0.5x→2.0x` for the timeline and panels. */
    fun summary(): String {
        val speeds = points.map { it.speed }
        val min = speeds.minOrNull() ?: 1f
        val max = speeds.maxOrNull() ?: 1f
        return if (abs(max - min) < 0.01f) formatSpeed(min) else
            "${formatSpeed(min)}→${formatSpeed(max)}"
    }

    override fun equals(other: Any?): Boolean =
        other is SpeedCurve && other.points == points

    override fun hashCode(): Int = points.hashCode()

    override fun toString(): String =
        points.joinToString(prefix = "SpeedCurve(", postfix = ")") {
            "${it.timeRatio}:${it.speed}"
        }

    private data class Window(
        val u0: Float,
        val u1: Float,
        val v0: Float,
        val v1: Float,
        val timeFrom: Double,
        val timeTo: Double,
    ) {
        /** Time elapsed from [u0] to the given progress [p] (0..1). */
        fun timeAtProgress(p: Double): Double {
            val du = (u1 - u0).toDouble()
            val dv = (v1 - v0).toDouble()
            val clamped = p.coerceIn(0.0, 1.0)
            if (du <= 1e-9) return 0.0
            if (abs(dv) < 1e-6) return clamped * du / v0
            val v = v0 + dv * clamped
            return ln(v / v0) / (dv / du)
        }

        /** Inverse of the time integral inside this window. */
        fun sourceAtTime(time: Double): Double {
            val du = (u1 - u0).toDouble()
            val dv = (v1 - v0).toDouble()
            if (du <= 1e-9) return u1.toDouble()
            val dt = (timeTo - timeFrom).coerceAtLeast(0.0)
            if (dt <= 1e-12) return u0.toDouble()
            val local = (time - timeFrom).coerceIn(0.0, dt)
            val p = if (abs(dv) < 1e-6) {
                (local * v0 / du).coerceIn(0.0, 1.0)
            } else {
                val v = v0 * exp(local * dv / du)
                ((v - v0) / dv).coerceIn(0.0, 1.0)
            }
            return u0 + du * p
        }
    }

    companion object {
        /** One point at 1×: the default a clip starts with. */
        val DEFAULT: SpeedCurve = of(listOf(SpeedPoint(0f, 1f)))

        /** A uniform speed curve, e.g. the regular 变速 value. */
        fun flat(speed: Float): SpeedCurve {
            val v = speed.takeIf { it.isFinite() }?.coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
                ?: 1f
            return of(listOf(SpeedPoint(0f, v)))
        }

        /** Normalised curve from user/project points; always at least one. */
        fun of(points: List<SpeedPoint>): SpeedCurve =
            SpeedCurve(points.ifEmpty { listOf(SpeedPoint(0f, 1f)) })

        private fun normalize(input: List<SpeedPoint>): List<SpeedPoint> {
            val cleaned = input
                .filter { it.timeRatio.isFinite() && it.speed.isFinite() }
                .map {
                    SpeedPoint(
                        timeRatio = it.timeRatio.coerceIn(0f, 1f),
                        speed = it.speed.coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED),
                    )
                }
                .sortedBy { it.timeRatio }
            if (cleaned.isEmpty()) return listOf(SpeedPoint(0f, 1f))
            // One point per ratio; the last one written wins.
            val unique = mutableListOf<SpeedPoint>()
            cleaned.forEach { point ->
                if (unique.isNotEmpty() && abs(unique.last().timeRatio - point.timeRatio) < 1e-4f) {
                    unique[unique.lastIndex] = point
                } else {
                    unique += point
                }
            }
            val result = unique.toMutableList()
            // Flat outside the first/last point: cover both ends.
            if (result.first().timeRatio > 0f) {
                result.add(0, SpeedPoint(0f, result.first().speed))
            }
            if (result.last().timeRatio < 1f) {
                result += SpeedPoint(1f, result.last().speed)
            }
            return result
        }

        private fun buildWindows(points: List<SpeedPoint>): List<Window> {
            val result = mutableListOf<Window>()
            var time = 0.0
            for (index in 0 until points.size - 1) {
                val a = points[index]
                val b = points[index + 1]
                val du = (b.timeRatio - a.timeRatio).toDouble()
                if (du <= 1e-9) continue
                val dv = (b.speed - a.speed).toDouble()
                val dt = if (abs(dv) < 1e-6) {
                    du / a.speed.toDouble()
                } else {
                    du / dv * ln(b.speed.toDouble() / a.speed.toDouble())
                }
                result += Window(
                    u0 = a.timeRatio,
                    u1 = b.timeRatio,
                    v0 = a.speed,
                    v1 = b.speed,
                    timeFrom = time,
                    timeTo = time + dt,
                )
                time += dt
            }
            if (result.isEmpty()) {
                val v = points.first().speed.toDouble()
                result += Window(0f, 1f, points.first().speed, points.first().speed, 0.0, 1.0 / v)
            }
            return result
        }

        private fun formatSpeed(speed: Float): String =
            java.math.BigDecimal(speed.toString()).setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString() + "x"
    }
}
