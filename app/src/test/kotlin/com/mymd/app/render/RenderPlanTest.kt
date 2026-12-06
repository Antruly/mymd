package com.mymd.app.render

import com.mymd.app.model.BlendMode
import com.mymd.app.model.Clip
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.MaskShape
import com.mymd.app.model.MaskSpec
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import com.mymd.app.model.textFrameOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one render description (issue #73): `composeAt` is pure, deterministic
 * and the only source of draw order, geometry and opacity for both preview
 * and export.
 */
class RenderPlanTest {

    private fun clip(
        id: String,
        startMs: Long = 0L,
        outMs: Long = 2_000L,
        transform: Transform = Transform(),
        text: TextOverlay? = null,
    ) = Clip(
        id = id,
        sourcePath = "/media/$id.mp4",
        sourceDurationMs = outMs,
        inMs = 0L,
        outMs = outMs,
        timelineStartMs = startMs,
        transform = transform,
        text = text,
    )

    private fun videoTrack(id: String, vararg clips: Clip) =
        Track(id = id, kind = TrackKind.VIDEO, clips = clips.toList())

    private fun textTrack(id: String, vararg clips: Clip) =
        Track(id = id, kind = TrackKind.TEXT, clips = clips.toList())

    private fun project(vararg tracks: Track) = Project(
        id = "p",
        name = "p",
        createdAt = 0L,
        updatedAt = 0L,
        width = 1080,
        height = 1920,
        tracks = tracks.toList(),
    )

    @Test
    fun emptyPlanComposesNothing() {
        val plan = RenderPlanBuilder.from(project(), atMs = 0L)
        assertEquals(0, plan.layers.size)
        assertEquals(emptyList<DrawOp>(), plan.composeAt(0L))
        assertEquals(0L, plan.durationMs)
    }

    @Test
    fun singleClipComposesItsLetterboxedRect() {
        val project = project(videoTrack("v", clip("a")))
        val plan = RenderPlanBuilder.from(
            project,
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        )
        val op = plan.composeAt(500L).single()
        assertEquals(LayerKind.VIDEO, op.kind)
        assertEquals("a", op.clipId)
        assertEquals(1f, op.alpha)
        // 16:9 into 9:16: full width, height = 1080 / (16/9) = 607.5 px.
        assertEquals(0f, op.destRect.left, 1e-4f)
        assertEquals(1080f, op.destRect.width, 1e-4f)
        assertEquals(607.5f, op.destRect.height, 1e-4f)
        assertEquals(960f - 303.75f, op.destRect.top, 1e-4f)
    }

    @Test
    fun threeLayersComposeBottomFirstWithAscendingZ() {
        val project = project(
            videoTrack("top", clip("a")),
            videoTrack("mid", clip("b")),
            videoTrack("base", clip("c")),
        )
        val ops = RenderPlanBuilder.from(project, atMs = 100L).composeAt(100L)
        assertEquals(listOf("c", "b", "a"), ops.map { it.clipId })
        assertEquals(ops.map { it.z }.sorted(), ops.map { it.z })
        assertEquals(3, ops.map { it.z }.distinct().size)
        assertEquals(listOf(LayerKind.VIDEO, LayerKind.PIP, LayerKind.PIP), ops.map { it.kind })
    }

    @Test
    fun textOverClipDrawsLastAtTheSharedLayout() {
        val text = TextOverlay("标题")
        val project = project(
            videoTrack("v", clip("a")),
            textTrack("t", clip("t1", text = text)),
        )
        val ops = RenderPlanBuilder.from(project, atMs = 500L).composeAt(500L)
        assertEquals(2, ops.size)
        assertEquals(LayerKind.VIDEO, ops[0].kind)
        assertEquals(LayerKind.TEXT, ops[1].kind)
        assertTrue(ops[1].z > ops[0].z)
        // The rect is exactly the shared layout at the frame centre.
        val frame = textFrameOf(text, 0.5f, 0.5f, 1080f, 1920f)
        assertEquals(frame.left, ops[1].destRect.left, 1e-4f)
        assertEquals(frame.top, ops[1].destRect.top, 1e-4f)
        assertEquals(frame.width, ops[1].destRect.width, 1e-4f)
        assertEquals(frame.height, ops[1].destRect.height, 1e-4f)
    }

    @Test
    fun pipOverClipUsesTheClipTransform() {
        val project = project(
            videoTrack("pip", clip("b", transform = Transform(scale = 0.5f, x = 0.4f))),
            videoTrack("base", clip("a")),
        )
        val ops = RenderPlanBuilder.from(project, atMs = 100L).composeAt(100L)
        assertEquals(listOf("a", "b"), ops.map { it.clipId })
        val pip = ops[1]
        assertEquals(LayerKind.PIP, pip.kind)
        // Same aspect as the frame: fit is 1, scale 0.5 => half-size box.
        assertEquals(540f, pip.destRect.width, 1e-4f)
        assertEquals(960f, pip.destRect.height, 1e-4f)
        // +x is half-frame units: centre = 0.5 + 0.4 / 2 = 0.7 of the width.
        assertEquals(0.7f * 1080f, pip.destRect.centerX, 1e-4f)
    }

    @Test
    fun timeOutsideTheLayerWindowComposesNothing() {
        val project = project(videoTrack("v", clip("a", startMs = 1_000L, outMs = 1_500L)))
        val plan = RenderPlanBuilder.from(project, atMs = 1_200L)
        assertEquals(1, plan.composeAt(1_200L).size)
        assertTrue(plan.composeAt(0L).isEmpty())
        assertTrue(plan.composeAt(999L).isEmpty())
        assertEquals(1, plan.composeAt(1_000L).size)
        assertEquals(1, plan.composeAt(1_500L).size)
        // Half-open end: the frame at the clip's (start + duration) is black.
        assertTrue(plan.composeAt(2_500L).isEmpty())
        assertTrue(plan.composeAt(5_000L).isEmpty())
    }

    @Test
    fun composeIsDeterministic() {
        val project = project(
            videoTrack("v", clip("a", transform = Transform(rotation = 30f, alpha = 0.7f))),
            textTrack("t", clip("t1", text = TextOverlay("字幕"))),
        )
        val plan = RenderPlanBuilder.from(project, atMs = 250L)
        assertEquals(plan.composeAt(250L), plan.composeAt(250L))
    }

    @Test
    fun clipBlendAndMaskReachTheDrawOp() {
        val masked = clip("a").copy(
            blend = BlendMode.SOFT_LIGHT,
            mask = MaskSpec(MaskShape.HEART, feather = 40f, invert = true),
        )
        val op = RenderPlanBuilder.from(project(videoTrack("v", masked)), atMs = 100L)
            .composeAt(100L)
            .single()
        assertEquals(BlendMode.SOFT_LIGHT, op.blend)
        assertEquals(MaskShape.HEART, op.mask?.shape)
        assertEquals(40f, op.mask?.feather ?: -1f, 0.001f)
        assertTrue(op.mask?.invert == true)
    }

    @Test
    fun projectAdjustIsAppliedToVideoLayersOnly() {
        val graded = Project(
            id = "p",
            name = "p",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = listOf(
                videoTrack("v", clip("a")),
                textTrack("t", clip("t1", text = TextOverlay("标题"))),
            ),
            colorAdjust = ColorAdjust(brightness = 20, warmth = -10),
        )
        val ops = RenderPlanBuilder.from(graded, atMs = 100L).composeAt(100L)
        assertEquals(ColorAdjust(brightness = 20, warmth = -10), ops[0].adjustments)
        // Overlays rasterise themselves, so the project grade stays off them.
        assertEquals(null, ops[1].adjustments)
    }

    @Test
    fun neutralAdjustAndNoMaskStayNull() {
        val op = RenderPlanBuilder.from(project(videoTrack("v", clip("a"))), atMs = 100L)
            .composeAt(100L)
            .single()
        assertEquals(null, op.adjustments)
        assertEquals(null, op.mask)
        assertEquals(BlendMode.NORMAL, op.blend)
    }
}
