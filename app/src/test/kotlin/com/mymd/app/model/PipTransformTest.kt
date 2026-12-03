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
        // A third add joins V2; the two-track cap holds (SPEC §1.3).
        val third = next.addVideoClip(clip("c"), newTrackId = "v3")
        assertEquals(2, third.tracks.count { it.kind == TrackKind.VIDEO })
        assertEquals(2, third.tracks.first { it.id == "v2" }.clips.size)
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
