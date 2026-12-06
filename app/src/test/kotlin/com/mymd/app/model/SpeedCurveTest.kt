package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

/**
 * 曲线变速 math (issue #70): the curve is the single source of clip duration
 * and source/timeline mapping for both the preview and the exporter.
 */
class SpeedCurveTest {

    private val flatHalf = SpeedCurve.flat(0.5f)
    private val ramp = SpeedCurve.of(
        listOf(
            SpeedPoint(0f, 1f),
            SpeedPoint(1f, 2f),
        ),
    )

    @Test
    fun flatCurveDurationMatchesDivision() {
        assertEquals(6_000L, flatHalf.durationMs(3_000L))
        assertEquals(1_500L, SpeedCurve.flat(2f).durationMs(3_000L))
        assertEquals(3_000L, SpeedCurve.DEFAULT.durationMs(3_000L))
    }

    @Test
    fun rampDurationIsTheIntegralOfInverseSpeed() {
        // ∫ ds / v(s) over 1→2× across 3 s = ln(2) * 3 s.
        val expected = ln(2.0) * 3_000.0
        assertEquals(expected, ramp.durationMs(3_000L).toDouble(), 2.0)
        // Average speed is span / duration, in the 0.1..8 clamp.
        val average = ramp.averageSpeed(3_000L)
        assertEquals(3_000.0 / expected, average.toDouble(), 0.02)
    }

    @Test
    fun sourceToTimelineMappingIsMonotonic() {
        val span = 3_000L
        var previous = -1L
        var monotonic = true
        for (source in 0L..span step 50L) {
            val timeline = ramp.timelineOffsetMs(span, source)
            if (timeline < previous) monotonic = false
            previous = timeline
        }
        assertTrue(monotonic)
        assertEquals(0L, ramp.timelineOffsetMs(span, 0L))
        assertEquals(ramp.durationMs(span), ramp.timelineOffsetMs(span, span))
    }

    @Test
    fun timelineToSourceMappingIsTheInverse() {
        val span = 3_000L
        val duration = ramp.durationMs(span)
        var previous = -1L
        for (timeline in 0L..duration step 40L) {
            val source = ramp.sourceOffsetMs(span, timeline)
            assertTrue(source >= previous)
            previous = source
        }
        // Round-trip a few comfortable points (the ms grid costs 1–2 ms).
        listOf(250L, 750L, 1_500L, 2_400L).forEach { source ->
            val timeline = ramp.timelineOffsetMs(span, source)
            assertEquals(source.toDouble(), ramp.sourceOffsetMs(span, timeline).toDouble(), 4.0)
        }
    }

    @Test
    fun splitAndTrimKeepTheirOwnShape() {
        val left = ramp.subCurve(0f, 0.5f)
        val right = ramp.subCurve(0.5f, 1f)
        assertEquals(1f, left.speedAtRatio(0f), 0.001f)
        assertEquals(1.5f, left.speedAtRatio(1f), 0.001f)
        assertEquals(1.5f, right.speedAtRatio(0f), 0.001f)
        assertEquals(2f, right.speedAtRatio(1f), 0.001f)
        assertEquals(
            ramp.durationMs(3_000L).toDouble(),
            (left.durationMs(1_500L) + right.durationMs(1_500L)).toDouble(),
            3.0,
        )
    }

    @Test
    fun pointsAreClampedAndCapped() {
        val curve = SpeedCurve.of(
            listOf(
                SpeedPoint(-0.5f, 0.01f),
                SpeedPoint(1.5f, 99f),
            ),
        )
        assertEquals(0f, curve.points.first().timeRatio, 0.0001f)
        assertEquals(1f, curve.points.last().timeRatio, 0.0001f)
        assertEquals(MIN_CURVE_SPEED, curve.points.first().speed, 0.0001f)
        assertEquals(MAX_CURVE_SPEED, curve.points.last().speed, 0.0001f)

        var six = SpeedCurve.DEFAULT
        (1..5).forEach { six = six.withPoint(SpeedPoint(it / 10f, 2f)) }
        assertEquals(MAX_SPEED_POINTS, six.points.size)
        // A seventh point is rejected, not silently replacing another.
        val seven = six.withPoint(SpeedPoint(0.75f, 3f))
        assertEquals(MAX_SPEED_POINTS, seven.points.size)
    }

    @Test
    fun clipDurationAndKeyframeMappingFollowTheCurve() {
        val clip = Clip(
            id = "a",
            sourcePath = "/media/a.mp4",
            sourceDurationMs = 3_000L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 1_000L,
            speedCurve = ramp,
        )
        assertEquals(ramp.durationMs(3_000L), clip.durationMs())
        val mid = KeyframeEval.timelineMsAt(clip, 1_500L)
        assertEquals(1_000L + ramp.timelineOffsetMs(3_000L, 1_500L), mid)
        assertEquals(1_500L, KeyframeEval.localMsAt(clip, mid))
    }
}
