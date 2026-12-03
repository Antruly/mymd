package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class KeyframeEvalTest {

    private fun clip(
        inMs: Long = 0L,
        outMs: Long = 1_000L,
        start: Long = 0L,
        speed: Float = 1f,
        volume: Float = 1f,
        transform: Transform = Transform(),
        keyframes: List<Keyframe> = emptyList(),
    ) = Clip(
        id = "c1",
        sourcePath = "/tmp/c1.mp4",
        sourceDurationMs = outMs,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        speed = speed,
        volume = volume,
        transform = transform,
        keyframes = keyframes,
    )

    private fun key(atMs: Long, property: String, value: Float, easing: String = "LINEAR") =
        Keyframe(atMs = atMs, property = property, value = value, easing = easing)

    private fun assertClose(expected: Float, actual: Float, delta: Float = 1e-4f) {
        assertTrue(
            "expected $expected but was $actual",
            abs(expected - actual) <= delta,
        )
    }

    // --- static values and small clips ------------------------------------

    @Test
    fun staticTransformValuesAreUsedWhenThereAreNoKeyframes() {
        val c = clip(transform = Transform(scale = 1.5f, x = 20f, y = -10f, rotation = 45f, alpha = 0.8f), volume = 0.3f)
        assertClose(20f, KeyframeEval.valueAt(c, "x", 0))
        assertClose(-10f, KeyframeEval.valueAt(c, "y", 500))
        assertClose(1.5f, KeyframeEval.valueAt(c, "scale", 900))
        assertClose(45f, KeyframeEval.valueAt(c, "rotation", 250))
        assertClose(0.8f, KeyframeEval.valueAt(c, "alpha", 1_000))
        assertClose(0.3f, KeyframeEval.valueAt(c, "volume", 0))
    }

    @Test
    fun hasAndPropertiesReportAnimatedProperties() {
        val c = clip(keyframes = listOf(key(0, "x", 0f), key(500, "x", 10f), key(0, "alpha", 1f)))
        assertTrue(KeyframeEval.has(c, "x"))
        assertTrue(KeyframeEval.has(c, "alpha"))
        assertFalse(KeyframeEval.has(c, "volume"))
        assertEquals(setOf("x", "alpha"), KeyframeEval.properties(c))
        assertTrue(KeyframeEval.properties(clip()).isEmpty())
    }

    @Test
    fun singleKeyframeHoldsForTheWholeClip() {
        val c = clip(keyframes = listOf(key(400, "scale", 2.5f)))
        assertClose(2.5f, KeyframeEval.valueAt(c, "scale", 0))
        assertClose(2.5f, KeyframeEval.valueAt(c, "scale", 400))
        assertClose(2.5f, KeyframeEval.valueAt(c, "scale", 1_000))
    }

    @Test
    fun valuesAreClampedOutsideTheKeyframeRange() {
        val c = clip(keyframes = listOf(key(200, "x", 5f), key(800, "x", 15f)))
        assertClose(5f, KeyframeEval.valueAt(c, "x", 0))
        assertClose(5f, KeyframeEval.valueAt(c, "x", 199))
        assertClose(15f, KeyframeEval.valueAt(c, "x", 801))
        assertClose(15f, KeyframeEval.valueAt(c, "x", 5_000))
    }

    @Test
    fun localMsIsClampedToTheSourceSpan() {
        val c = clip(inMs = 1_000, outMs = 3_000, start = 10_000, speed = 1f)
        assertEquals(0L, KeyframeEval.localMsAt(c, 5_000))
        assertEquals(500L, KeyframeEval.localMsAt(c, 10_500))
        assertEquals(2_000L, KeyframeEval.localMsAt(c, 12_000))
        assertEquals(2_000L, KeyframeEval.localMsAt(c, 99_000))
    }

    // --- interpolation -----------------------------------------------------

    @Test
    fun linearHalfwayBetweenTwoKeys() {
        val c = clip(keyframes = listOf(key(0, "x", 0f), key(1_000, "x", 1f)))
        assertClose(0.5f, KeyframeEval.valueAt(c, "x", 500))
        assertClose(0.25f, KeyframeEval.valueAt(c, "x", 250))
        assertClose(0.75f, KeyframeEval.valueAt(c, "x", 750))
    }

    @Test
    fun twoTimesClipCompressesKeyframeTimes() {
        // Keyframe at local 1000 ms is reached at timeline +500 ms for a 2x clip.
        val c = clip(inMs = 0, outMs = 2_000, start = 3_000, speed = 2f,
            keyframes = listOf(key(0, "x", 0f), key(1_000, "x", 1f)))
        assertEquals(1_000L, KeyframeEval.localMsAt(c, 3_500))
        assertClose(1f, KeyframeEval.valueAt(c, "x", KeyframeEval.localMsAt(c, 3_500)))
        assertEquals(500L, KeyframeEval.localMsAt(c, 3_250))
        assertClose(0.5f, KeyframeEval.valueAt(c, "x", KeyframeEval.localMsAt(c, 3_250)))
        assertEquals(2_000L, KeyframeEval.localMsAt(c, 4_000))
        assertClose(1f, KeyframeEval.valueAt(c, "x", KeyframeEval.localMsAt(c, 4_000)))
    }

    @Test
    fun interpolationUsesEachSegmentEasing() {
        val c = clip(keyframes = listOf(
            key(0, "x", 0f, "EASE_IN"),
            key(1_000, "x", 1f, "LINEAR"),
        ))
        assertClose(0.25f * 0.25f * 0.25f, KeyframeEval.valueAt(c, "x", 250))
        assertClose(0.125f, KeyframeEval.valueAt(c, "x", 500))
    }

    @Test
    fun lastWrittenKeyWinsForEqualTimes() {
        val c = clip(keyframes = listOf(
            key(500, "x", 1f),
            key(500, "x", 9f),
        ))
        assertClose(9f, KeyframeEval.valueAt(c, "x", 0))
        assertClose(9f, KeyframeEval.valueAt(c, "x", 500))
    }

    // --- easing curves -----------------------------------------------------

    private fun ease(easing: String, t: Float): Float {
        // Evaluate through a two-key clip so the public path is exercised.
        val c = clip(keyframes = listOf(key(0, "x", 0f, easing), key(1_000, "x", 1f)))
        return KeyframeEval.valueAt(c, "x", (t * 1_000f).toLong())
    }

    @Test
    fun linearEasingIsTheIdentity() {
        assertClose(0f, ease("LINEAR", 0f))
        assertClose(0.25f, ease("LINEAR", 0.25f))
        assertClose(0.5f, ease("LINEAR", 0.5f))
        assertClose(0.75f, ease("LINEAR", 0.75f))
        assertClose(1f, ease("LINEAR", 1f))
    }

    @Test
    fun easeInIsCubicAndMonotonic() {
        assertClose(0f, ease("EASE_IN", 0f))
        assertClose(0.015625f, ease("EASE_IN", 0.25f)) // 0.25^3
        assertClose(0.125f, ease("EASE_IN", 0.5f))
        assertClose(0.421875f, ease("EASE_IN", 0.75f))
        assertClose(1f, ease("EASE_IN", 1f))

        val samples = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { ease("EASE_IN", it) }
        assertMonotonic(samples)
    }

    @Test
    fun easeOutIsTheSymmetricCubicAndMonotonic() {
        assertClose(0f, ease("EASE_OUT", 0f))
        assertClose(0.578125f, ease("EASE_OUT", 0.25f)) // 1 - 0.75^3
        assertClose(0.875f, ease("EASE_OUT", 0.5f))
        assertClose(0.984375f, ease("EASE_OUT", 0.75f))
        assertClose(1f, ease("EASE_OUT", 1f))

        val samples = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { ease("EASE_OUT", it) }
        assertMonotonic(samples)
    }

    @Test
    fun easeInOutIsSymmetricAndMonotonic() {
        assertClose(0f, ease("EASE_IN_OUT", 0f))
        assertClose(0.0625f, ease("EASE_IN_OUT", 0.25f)) // 4 * 0.25^3
        assertClose(0.5f, ease("EASE_IN_OUT", 0.5f))
        assertClose(0.9375f, ease("EASE_IN_OUT", 0.75f))
        assertClose(1f, ease("EASE_IN_OUT", 1f))

        val samples = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { ease("EASE_IN_OUT", it) }
        assertMonotonic(samples)
    }

    @Test
    fun unknownEasingFallsBackToLinear() {
        assertClose(0.5f, ease("BEZIER_FANCY", 0.5f))
    }

    private fun assertMonotonic(values: List<Float>) {
        for (i in 1 until values.size) {
            assertTrue(
                "not monotonic at $i: $values",
                values[i] >= values[i - 1] - 1e-5f,
            )
        }
    }

    // --- maintenance -------------------------------------------------------

    // --- interactive keyframe editing (issue #14) --------------------------

    @Test
    fun timelinePositionOfAKeyIsTheInverseOfLocalMsAtAtOneAndTwoTimes() {
        val one = clip(inMs = 0, outMs = 4_000, start = 2_000, speed = 1f)
        assertEquals(2_000L, KeyframeEval.timelineMsAt(one, 0))
        assertEquals(3_000L, KeyframeEval.timelineMsAt(one, 1_000))
        assertEquals(3_500L, KeyframeEval.timelineMsAt(one, 1_500))
        assertEquals(500L, KeyframeEval.localMsAt(one, 2_500))

        val two = clip(inMs = 0, outMs = 4_000, start = 2_000, speed = 2f)
        // Local 1000 ms plays at timeline 2500 ms, and back again.
        assertEquals(2_500L, KeyframeEval.timelineMsAt(two, 1_000))
        assertEquals(1_000L, KeyframeEval.localMsAt(two, 2_500))
        assertEquals(3_000L, KeyframeEval.timelineMsAt(two, 2_000))
        assertEquals(2_000L, KeyframeEval.localMsAt(two, 3_000))
    }

    @Test
    fun keyframeConversionRoundTripsAcrossSpeeds() {
        listOf(1f, 2f).forEach { speed ->
            val c = clip(inMs = 500, outMs = 4_500, start = 7_000, speed = speed)
            listOf(0L, 250L, 1_000L, 3_500L).forEach { localMs ->
                val timeline = KeyframeEval.timelineMsAt(c, localMs)
                assertEquals(
                    "speed $speed local $localMs",
                    localMs,
                    KeyframeEval.localMsAt(c, timeline),
                )
            }
        }
    }

    @Test
    fun toggleAddsAtThePlayheadThenRemovesTheSameTimestamp() {
        val c = clip(outMs = 2_000, start = 1_000, keyframes = emptyList())
        val added = KeyframeEval.toggleKeyframe(c, KeyframeEval.ALPHA, 500L)
        assertTrue(added.added)
        assertEquals(1, added.keyframes.size)
        assertEquals(500L, added.keyframes.single().atMs)
        assertClose(1f, added.keyframes.single().value)

        val withKey = c.copy(keyframes = added.keyframes)
        val removed = KeyframeEval.toggleKeyframe(withKey, KeyframeEval.ALPHA, 500L)
        assertFalse(removed.added)
        assertTrue(removed.keyframes.isEmpty())
    }

    @Test
    fun toggleSnapsToThe10msGridSoRepeatedTapsHitTheSameKey() {
        val c = clip(outMs = 2_000, start = 0L)
        val first = KeyframeEval.toggleKeyframe(c, KeyframeEval.X, 1_004L)
        assertEquals(1_000L, first.keyframes.single().atMs)
        val second = KeyframeEval.toggleKeyframe(
            c.copy(keyframes = first.keyframes),
            KeyframeEval.X,
            1_002L,
        )
        assertFalse(second.added)
        assertTrue(second.keyframes.isEmpty())
    }

    @Test
    fun toggleOnlyTouchesTheGivenPropertyAtThatTime() {
        val c = clip(
            outMs = 2_000,
            keyframes = listOf(key(500, KeyframeEval.ALPHA, 0.5f)),
        )
        val added = KeyframeEval.toggleKeyframe(c, KeyframeEval.SCALE, 500L)
        assertTrue(added.added)
        assertEquals(setOf(KeyframeEval.ALPHA, KeyframeEval.SCALE), added.keyframes.map { it.property }.toSet())
        val removed = KeyframeEval.toggleKeyframe(
            c.copy(keyframes = added.keyframes),
            KeyframeEval.SCALE,
            500L,
        )
        assertFalse(removed.added)
        assertEquals(listOf(KeyframeEval.ALPHA), removed.keyframes.map { it.property })
    }

    @Test
    fun movingADiamondMovesEveryPropertyAtThatTimeAndClampsInsideTheClip() {
        val c = clip(
            outMs = 2_000,
            keyframes = listOf(
                key(500, KeyframeEval.X, 0.1f),
                key(500, KeyframeEval.Y, 0.2f),
                key(1_000, KeyframeEval.X, 0.3f),
            ),
        )
        val moved = KeyframeEval.moveKeyframesAt(c, 500L, 800L)
        assertEquals(listOf(800L, 800L, 1_000L), moved.map { it.atMs })
        val clamped = KeyframeEval.moveKeyframesAt(c, 500L, 9_000L)
        // The key already at 2000 (local 1000 is untouched) plus both moved
        // properties at the clamp boundary.
        assertEquals(listOf(1_000L, 2_000L, 2_000L), clamped.map { it.atMs })
    }

    @Test
    fun mergeEditUpdatesTheKeyOnThePlayheadAndKeepsTheStaticValue() {
        val c = clip(
            outMs = 2_000,
            start = 1_000,
            keyframes = listOf(key(500, KeyframeEval.SCALE, 1f)),
        )
        val edited = c.copy(transform = c.transform.copy(scale = 1.8f))
        val merged = KeyframeEval.mergeEdit(c, edited, timelineMs = 1_500)
        // Static value untouched, the key at local 500 ms carries the change.
        assertClose(1f, merged.transform.scale)
        assertClose(1.8f, merged.keyframes.single().value)

        // Away from the key the ordinary static edit wins.
        val elsewhere = KeyframeEval.mergeEdit(c, edited, timelineMs = 1_100)
        assertClose(1.8f, elsewhere.transform.scale)
        assertClose(1f, elsewhere.keyframes.single().value)
    }

    @Test
    fun copyPreviousValuesUsesTheEarlierKeyOfEachProperty() {
        val c = clip(
            outMs = 2_000,
            keyframes = listOf(
                key(0, KeyframeEval.X, 0.25f),
                key(1_000, KeyframeEval.X, 0.75f),
                key(1_000, KeyframeEval.ALPHA, 0.4f),
            ),
        )
        val copied = KeyframeEval.copyPreviousValues(c, 1_000L)
        assertClose(0.25f, copied.first { it.property == KeyframeEval.X && it.atMs == 1_000L }.value)
        // No earlier alpha key: unchanged.
        assertClose(0.4f, copied.first { it.property == KeyframeEval.ALPHA }.value)
    }

    @Test
    fun splitAtTheMiddleSharesTheBoundaryKey() {
        val c = clip(outMs = 1_000, keyframes = listOf(
            key(0, "x", 0f),
            key(500, "x", 1f),
            key(1_000, "x", 2f),
        ))
        val (left, right) = KeyframeEval.splitKeyframes(c, 500)
        assertEquals(listOf(0L, 500L), left.map { it.atMs })
        assertEquals(listOf(0L, 500L), right.map { it.atMs })
        assertEquals(listOf(1f, 2f), right.map { it.value })
    }

    @Test
    fun splitDropsKeysOutsideTheClipWindow() {
        val c = clip(outMs = 1_000, keyframes = listOf(
            key(-100, "x", 0f),
            key(500, "x", 1f),
            key(1_500, "x", 2f),
        ))
        val (left, right) = KeyframeEval.splitKeyframes(c, 500)
        assertEquals(listOf(500L), left.map { it.atMs }) // -100 and 1500 dropped
        assertEquals(listOf(0L), right.map { it.atMs }) // only the boundary key
    }

    @Test
    fun trimClipsAndShiftsKeysAndReportsDroppedCount() {
        val c = clip(inMs = 0, outMs = 2_000, keyframes = listOf(
            key(0, "x", 0f),
            key(500, "x", 1f),
            key(1_000, "x", 2f),
            key(1_500, "x", 3f),
            key(2_000, "x", 4f),
        ))
        val result = KeyframeEval.trimKeyframesDetailed(c, newInMs = 400, newOutMs = 1_600)
        assertEquals(listOf(100L, 600L, 1_100L), result.keyframes.map { it.atMs })
        assertEquals(listOf(1f, 2f, 3f), result.keyframes.map { it.value })
        assertEquals(2, result.dropped)
        assertEquals(result.keyframes, KeyframeEval.trimKeyframes(c, 400, 1_600))
    }

    @Test
    fun trimKeepsKeysExactlyOnTheWindowEdges() {
        val c = clip(inMs = 0, outMs = 2_000, keyframes = listOf(
            key(500, "x", 1f),
            key(1_000, "x", 2f),
        ))
        val result = KeyframeEval.trimKeyframesDetailed(c, newInMs = 500, newOutMs = 1_000)
        assertEquals(listOf(0L, 500L), result.keyframes.map { it.atMs })
        assertEquals(0, result.dropped)
    }

    @Test
    fun retimeFromOneToTwoTimesScalesKeyTimesToHoldTimelinePositions() {
        // Local times are source offsets: timeline = local / speed. Doubling
        // the speed therefore doubles local times, keeping each key on the
        // same timeline millisecond (EDITOR-SPEC §5.3, issue #15).
        val c = clip(outMs = 2_000, keyframes = listOf(
            key(500, "x", 2f),
            key(0, "x", 0f),
            key(250, "x", 1f),
        ))
        val retimed = KeyframeEval.retimeKeyframes(c, oldSpeed = 1f, newSpeed = 2f)
        assertEquals(listOf(0L, 500L, 1_000L), retimed.map { it.atMs })
        assertEquals(listOf(0f, 1f, 2f), retimed.map { it.value })
    }

    @Test
    fun retimeFromTwoToOneHalvesKeyframeTimes() {
        val c = clip(speed = 2f, keyframes = listOf(key(0, "x", 0f), key(500, "x", 1f)))
        val retimed = KeyframeEval.retimeKeyframes(c, oldSpeed = 2f, newSpeed = 1f)
        assertEquals(listOf(0L, 250L), retimed.map { it.atMs })
    }

    @Test
    fun maintenanceHelpersReturnListsSortedByTime() {
        val c = clip(outMs = 1_000, keyframes = listOf(
            key(800, "x", 3f),
            key(100, "x", 1f),
            key(400, "x", 2f),
        ))
        val (left, _) = KeyframeEval.splitKeyframes(c, 500)
        assertEquals(listOf(100L, 400L), left.map { it.atMs })
        assertEquals(listOf(100L, 400L, 800L), KeyframeEval.retimeKeyframes(c, 1f, 1f).map { it.atMs })
    }
}
