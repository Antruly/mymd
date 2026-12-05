package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PIP transform rules (issue #11): every field the gestures and inspector
 * write goes through these clamps, and frame-edge/centre snapping.
 */
class PipTransformTest {

    @Test
    fun scaleClampsToTenPercentTo200Percent() {
        assertEquals(PIP_MIN_SCALE, clampPipScale(0.01f), 1e-6f)
        assertEquals(PIP_MAX_SCALE, clampPipScale(9f), 1e-6f)
        assertEquals(0.55f, clampPipScale(0.55f), 1e-6f)
        assertEquals(PIP_DEFAULT_SCALE, clampPipScale(Float.NaN), 1e-6f)
    }

    @Test
    fun offsetClampsToOne() {
        assertEquals(-1f, clampPipOffset(-3f), 1e-6f)
        assertEquals(1f, clampPipOffset(3f), 1e-6f)
        assertEquals(0f, clampPipOffset(Float.POSITIVE_INFINITY), 1e-6f)
    }

    @Test
    fun rotationWrapsIntoMinus180To180() {
        assertEquals(0f, clampPipRotation(360f), 1e-4f)
        assertEquals(30f, clampPipRotation(390f), 1e-4f)
        assertEquals(-30f, clampPipRotation(-390f), 1e-4f)
        assertEquals(-180f, clampPipRotation(-180f), 1e-4f)
        assertEquals(179f, clampPipRotation(539f), 1e-4f)
    }

    @Test
    fun alphaClampsToVisibleRange() {
        assertEquals(0f, clampPipAlpha(-0.2f), 1e-6f)
        assertEquals(1f, clampPipAlpha(1.5f), 1e-6f)
        assertEquals(1f, clampPipAlpha(Float.NaN), 1e-6f)
    }

    @Test
    fun clampPipTransformClampsEveryField() {
        val clamped = clampPipTransform(
            Transform(scale = 4f, x = -8f, y = 8f, rotation = 540f, alpha = 3f),
        )
        assertEquals(PIP_MAX_SCALE, clamped.scale, 1e-6f)
        assertEquals(-1f, clamped.x, 1e-6f)
        assertEquals(1f, clamped.y, 1e-6f)
        assertEquals(-180f, clamped.rotation, 1e-4f)
        assertEquals(1f, clamped.alpha, 1e-6f)
    }

    @Test
    fun offsetAndCentreFractionAreInverse() {
        assertEquals(0.75f, pipCenterFraction(0.5f), 1e-6f)
        assertEquals(0.5f, pipCenterFraction(0f), 1e-6f)
        assertEquals(0.5f, pipOffsetFromFraction(pipCenterFraction(0.5f)), 1e-6f)
        assertEquals(1f, pipOffsetFromFraction(1.4f), 1e-6f)
    }

    @Test
    fun defaultPipSitsTopRightInScreenSpace() {
        // +y is up in the model/GL frame, so the default's +0.5 must map to the
        // upper quarter of the preview, not the lower one.
        val transform = defaultPipTransform()
        // 0.5 -> 0.25 from the top, i.e. the box's 5 % top margin at scale 0.4.
        assertEquals(0.25f, pipScreenYFraction(transform.y), 1e-6f)
        assertEquals(0.75f, pipCenterFraction(transform.x), 1e-6f)
        assertTrue("PIP default must be above the centre line",
            pipScreenYFraction(transform.y) < 0.5f)
    }

    @Test
    fun screenYFractionInvertsAndRoundTrips() {
        assertEquals(0.5f, pipScreenYFraction(0f), 1e-6f)
        assertEquals(0.0f, pipScreenYFraction(1f), 1e-6f)
        assertEquals(1.0f, pipScreenYFraction(-1f), 1e-6f)
        // Out-of-range values clamp to the same edge as +/-1.
        assertEquals(0.0f, pipScreenYFraction(4f), 1e-6f)
        assertEquals(
            0.5f,
            pipOffsetFromScreenYFraction(pipScreenYFraction(0.5f)),
            1e-6f,
        )
        assertEquals(
            -0.4f,
            pipOffsetFromScreenYFraction(pipScreenYFraction(-0.4f)),
            1e-6f,
        )
    }

    @Test
    fun screenRotationNegatesModelRotation() {
        assertEquals(0f, pipScreenRotation(0f), 1e-4f)
        assertEquals(-30f, pipScreenRotation(30f), 1e-4f)
        assertEquals(30f, pipScreenRotation(-30f), 1e-4f)
        // Wrapping still applies to the negated value.
        assertEquals(0f, pipScreenRotation(360f), 1e-4f)
    }

    @Test
    fun snapTargetsCentreLineFirst() {
        // 3 px from both the centre (500) and the left edge (10): 12 is
        // actually closest to neither; use a symmetric case.
        val snap = snapPipCenter(
            centerX = 503f,
            centerY = 500f,
            halfWidth = 10f,
            halfHeight = 10f,
            frameWidth = 1000f,
            frameHeight = 1000f,
            thresholdPx = 8f,
        )
        assertEquals(500f, snap.centerX, 1e-4f)
        assertEquals(0.5f, snap.guideX!!, 1e-4f)
        assertEquals(500f, snap.centerY, 1e-4f)
        assertEquals(0.5f, snap.guideY!!, 1e-4f)
    }

    @Test
    fun snapTargetsLeftEdgeWhenBoxHugsIt() {
        val snap = snapPipCenter(
            centerX = 64f,
            centerY = 400f,
            halfWidth = 60f,
            halfHeight = 60f,
            frameWidth = 1000f,
            frameHeight = 1000f,
            thresholdPx = 8f,
        )
        // Box centre 64 vs edge target 60: snapped, guide on the left edge.
        assertEquals(60f, snap.centerX, 1e-4f)
        assertEquals(0.06f, snap.guideX!!, 1e-4f)
        assertNull(snap.guideY)
        assertEquals(400f, snap.centerY, 1e-4f)
    }

    @Test
    fun noSnapOutsideThreshold() {
        val snap = snapPipCenter(
            centerX = 300f,
            centerY = 700f,
            halfWidth = 50f,
            halfHeight = 50f,
            frameWidth = 1000f,
            frameHeight = 1000f,
            thresholdPx = 8f,
        )
        assertEquals(300f, snap.centerX, 1e-4f)
        assertEquals(700f, snap.centerY, 1e-4f)
        assertNull(snap.guideX)
        assertNull(snap.guideY)
    }

    @Test
    fun clampPipCenterKeepsTheBoxInsideTheFrame() {
        // 400x400 box in a 1000x1000 frame: centre may only span 200..800.
        val (x, y) = clampPipCenterToFrame(
            centerX = 20f,
            centerY = 980f,
            halfWidth = 200f,
            halfHeight = 200f,
            frameWidth = 1000f,
            frameHeight = 1000f,
        )
        assertEquals(200f, x, 1e-4f)
        assertEquals(800f, y, 1e-4f)
    }

    @Test
    fun clampPipCenterCentresABoxLargerThanTheFrame() {
        // Scale 2 is a box twice the frame: it cannot fit, so centre it
        // instead of letting it drift fully off one side.
        val (x, y) = clampPipCenterToFrame(
            centerX = 1200f,
            centerY = -50f,
            halfWidth = 1000f,
            halfHeight = 1000f,
            frameWidth = 1000f,
            frameHeight = 1000f,
        )
        assertEquals(500f, x, 1e-4f)
        assertEquals(500f, y, 1e-4f)
    }

    @Test
    fun snapClampsInsideFrame() {
        val snap = snapPipCenter(
            centerX = -40f,
            centerY = 1200f,
            halfWidth = 40f,
            halfHeight = 40f,
            frameWidth = 1000f,
            frameHeight = 1000f,
            thresholdPx = 0f,
        )
        assertEquals(0f, snap.centerX, 1e-4f)
        assertEquals(1000f, snap.centerY, 1e-4f)
    }

    @Test
    fun snapTargetsAllFourFrameEdges() {
        // Each edge is expressed as the centre position that puts the box's
        // nearest side on it, in screen pixels (top = halfHeight).
        val cases = listOf(
            Triple(62f, 500f, 60f), // left edge
            Triple(938f, 500f, 940f), // right edge
            Triple(500f, 62f, 60f), // top edge
            Triple(500f, 938f, 940f), // bottom edge
        )
        cases.forEach { (x, y, expected) ->
            val snap = snapPipCenter(
                centerX = x,
                centerY = y,
                halfWidth = 60f,
                halfHeight = 60f,
                frameWidth = 1000f,
                frameHeight = 1000f,
                thresholdPx = 8f,
            )
            val landed = if (x == 500f) snap.centerY else snap.centerX
            assertEquals("edge target for ($x,$y)", expected, landed, 1e-4f)
            val guide = if (x == 500f) snap.guideY else snap.guideX
            assertEquals(expected / 1000f, guide!!, 1e-4f)
        }
    }

    @Test
    fun snapPrefersCentreWhenTwoTargetsAreEquidistant() {
        // Box hugging a 1000 px frame at scale 1 spans it exactly, so both
        // edge targets and the centre coincide at 500.
        val snap = snapPipCenter(
            centerX = 505f,
            centerY = 500f,
            halfWidth = 500f,
            halfHeight = 500f,
            frameWidth = 1000f,
            frameHeight = 1000f,
            thresholdPx = 8f,
        )
        assertEquals(500f, snap.centerX, 1e-4f)
        assertEquals(0.5f, snap.guideX!!, 1e-4f)
    }

    @Test
    fun secondVideoClipOpensV2AsA40PercentInset() {
        val base = Project(
            id = "p", name = "p", createdAt = 0L, updatedAt = 0L,
            tracks = listOf(
                Track(
                    id = "v1",
                    kind = TrackKind.VIDEO,
                    clips = listOf(clip("a")),
                    name = "V1",
                ),
            ),
        )
        val next = base.addVideoClip(clip("b"), newTrackId = "v2")
        val videos = next.tracks.filter { it.kind == TrackKind.VIDEO }
        // V2 composites above V1, so it comes first in track order.
        assertEquals(listOf("v2", "v1"), videos.map { it.id })
        assertEquals("b", videos[0].clips.single().id)
        val baseTrack = videos.last()
        assertEquals("V1", baseTrack.name)
        assertEquals(defaultPipTransform(), videos[0].clips.single().transform)
        assertEquals("v1", next.videoTrack()?.id)
        // The automatic placement keeps using the existing PIP track; more
        // tracks are created explicitly with addTrack (issue #52).
        val third = next.addVideoClip(clip("c"), newTrackId = "v3")
        assertEquals(2, third.tracks.count { it.kind == TrackKind.VIDEO })
        assertEquals(2, third.tracks.first { it.id == "v2" }.clips.size)
    }

    @Test
    fun addTrackNamesWithinKindAndCompositesAboveItsSiblings() {
        val base = Project(
            id = "p", name = "p", createdAt = 0L, updatedAt = 0L,
            tracks = listOf(
                Track("v1", TrackKind.VIDEO, emptyList()),
                Track("v2", TrackKind.VIDEO, emptyList()),
                Track("t1", TrackKind.TEXT, emptyList()),
                Track("a1", TrackKind.AUDIO, emptyList()),
            ),
        )
        val next = base
            .addTrack(TrackKind.VIDEO, "v3")
            .addTrack(TrackKind.STICKER, "s1")
            .addTrack(TrackKind.TEXT, "t2")
        assertEquals(
            listOf("v3", "v1", "v2", "t2", "t1", "a1", "s1"),
            next.tracks.map { it.id },
        )
        // New tracks are named within their kind, never globally.
        assertEquals("V3", next.tracks.first { it.id == "v3" }.name)
        assertEquals("文字 2", next.tracks.first { it.id == "t2" }.name)
        assertEquals("贴纸 1", next.tracks.first { it.id == "s1" }.name)
        // Deleting V1 leaves V2; the next video track skips the used number.
        val withoutV1 = next.copy(tracks = next.tracks.filterNot { it.id == "v1" })
        assertEquals("V4", withoutV1.addTrack(TrackKind.VIDEO, "v4").tracks.first { it.id == "v4" }.name)
    }

    @Test
    fun pipClipHiddenOutsideItsWindow() {
        val pip = clip("b").copy(timelineStartMs = 2_000L, inMs = 0L, outMs = 2_000L)
        val project = Project(
            id = "p", name = "p", createdAt = 0L, updatedAt = 0L,
            tracks = listOf(
                Track(id = "v2", kind = TrackKind.VIDEO, clips = listOf(pip), name = "V2"),
                Track(id = "v1", kind = TrackKind.VIDEO, clips = listOf(clip("a")), name = "V1"),
            ),
        )
        assertEquals("b", project.pipClipAt(2_500L)?.clip?.id)
        assertNull(project.pipClipAt(1_500L))
        assertNull(project.pipClipAt(4_000L))
        assertTrue(project.pipVideoTracks().map { it.id } == listOf("v2"))
    }

    private fun clip(id: String): Clip = Clip(
        id = id,
        sourcePath = "/tmp/$id.mp4",
        sourceDurationMs = 4_000L,
        inMs = 0L,
        outMs = 4_000L,
        timelineStartMs = 0L,
    )
}
