package com.mymd.app.render

import com.mymd.app.model.Beauty
import com.mymd.app.model.BeautyPreset
import com.mymd.app.model.BlendMode
import com.mymd.app.model.CanvasBackground
import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.Clip
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.MaskShape
import com.mymd.app.model.Marker
import com.mymd.app.model.MaskSpec
import com.mymd.app.model.Project
import com.mymd.app.model.TextAnim
import com.mymd.app.model.TextAnimation
import com.mymd.app.model.TextEasing
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import com.mymd.app.model.textFrameOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    @Test
    fun textAnimationCatalogHasTwelveEightSixWithNoneFirst() {
        assertEquals(12, TextAnim.ENTER.size)
        assertEquals(8, TextAnim.EXIT.size)
        assertEquals(6, TextAnim.LOOP.size)
        assertEquals(TextAnim.NONE, TextAnim.ENTER.first())
        assertEquals(TextAnim.NONE, TextAnim.EXIT.first())
        assertEquals(TextAnim.NONE, TextAnim.LOOP.first())
        assertEquals("无", TextAnim.label(TextAnim.NONE))
        assertEquals(12, TextAnim.ENTER.distinct().size)
        assertEquals(8, TextAnim.EXIT.distinct().size)
        assertEquals(6, TextAnim.LOOP.distinct().size)
    }

    @Test
    fun textAnimationModelClampsDurationAndEasing() {
        val anim = TextAnimation(
            kind = TextAnim.POP,
            duration = 9_999,
            easing = "bogus",
        ).normalized
        assertEquals(TextAnim.POP, anim.kind)
        assertEquals(2_000, anim.duration)
        assertEquals(TextEasing.LINEAR, anim.easing)
        val overlay = TextOverlay(
            "标题",
            enterAnim = TextAnim.FADE_IN,
            animMs = 500,
            enterEasing = TextEasing.EASE_OUT,
        )
        assertEquals(TextAnimation(TextAnim.FADE_IN, 500, TextEasing.EASE_OUT), overlay.enterAnimation)
    }

    @Test
    fun renderPlanResolvesEnterAnimationAlphaScaleAndEasing() {
        val fade = TextOverlay("标题", enterAnim = TextAnim.FADE_IN, animMs = 400)
        val project = project(textTrack("t", clip("t1", text = fade)))
        val start = RenderPlanBuilder.from(project, atMs = 0L).composeAt(0L).single()
        assertEquals(0f, start.textAnim!!.alpha, 1e-4f)
        val half = RenderPlanBuilder.from(project, atMs = 200L).composeAt(200L).single()
        assertEquals(0.5f, half.textAnim!!.alpha, 1e-4f)
        val done = RenderPlanBuilder.from(project, atMs = 500L).composeAt(500L).single()
        assertEquals(1f, done.textAnim!!.alpha, 1e-4f)

        val eased = TextOverlay(
            "标题",
            enterAnim = TextAnim.FADE_IN,
            animMs = 400,
            enterEasing = TextEasing.EASE_IN,
        )
        val easedOp = RenderPlanBuilder.from(
            project(textTrack("t", clip("t2", text = eased))),
            atMs = 200L,
        ).composeAt(200L).single()
        // ease-in cubic at 0.5 is 0.5^3 = 0.125.
        assertEquals(0.125f, easedOp.textAnim!!.alpha, 1e-4f)
    }

    @Test
    fun renderPlanComputesClipForWipeAndTransformForSlide() {
        val wipe = TextOverlay("标题", enterAnim = TextAnim.WIPE, animMs = 1_000)
        val wipeProject = project(textTrack("t", clip("w", text = wipe)))
        val mid = RenderPlanBuilder.from(wipeProject, atMs = 500L).composeAt(500L).single()
        assertEquals(0.5f, mid.textAnim!!.clipRight, 1e-4f)
        assertTrue(mid.textAnim!!.clipped)
        val clip = mid.clip!!
        val rect = mid.destRect
        assertEquals(rect.left, clip.left, 1e-3f)
        assertEquals(rect.centerX, clip.right, 1e-3f)
        assertEquals(rect.top, clip.top, 1e-3f)
        assertEquals(rect.bottom, clip.bottom, 1e-3f)

        val slide = TextOverlay("标题", enterAnim = TextAnim.SLIDE_LEFT, animMs = 1_000)
        val slideOp = RenderPlanBuilder.from(
            project(textTrack("t", clip("s", text = slide))),
            atMs = 0L,
        ).composeAt(0L).single()
        // Starts one slide offset left of rest, fully transparent.
        assertTrue(slideOp.textAnim!!.shakeDp < 0f)
        assertEquals(0f, slideOp.textAnim!!.alpha, 1e-4f)
    }

    @Test
    fun renderPlanComputesExitRotationAndLoopFrames() {
        val exitSpin = TextOverlay(
            "标题",
            exitAnim = TextAnim.SPIN_OUT,
            animMs = 400,
            exitEasing = TextEasing.LINEAR,
        )
        val exitProject = project(textTrack("t", clip("e", outMs = 2_000, text = exitSpin)))
        val beforeExit = RenderPlanBuilder.from(exitProject, atMs = 1_000L)
            .composeAt(1_000L).single()
        assertEquals(0f, beforeExit.textAnim!!.rotationDeg, 1e-3f)
        assertEquals(1f, beforeExit.textAnim!!.alpha, 1e-4f)
        val midExit = RenderPlanBuilder.from(exitProject, atMs = 1_800L)
            .composeAt(1_800L).single()
        // Exit progress 0.5 over the last 400 ms: 90 deg, half alpha.
        assertEquals(90f, midExit.textAnim!!.rotationDeg, 1e-2f)
        assertEquals(0.5f, midExit.textAnim!!.alpha, 1e-4f)

        val loop = TextOverlay(
            "标题",
            loopAnim = TextAnim.SWING,
            animMs = 1_000,
            loopEasing = TextEasing.LINEAR,
        )
        val loopProject = project(textTrack("t", clip("l", outMs = 4_000, text = loop)))
        val quarter = RenderPlanBuilder.from(loopProject, atMs = 250L)
            .composeAt(250L).single()
        assertEquals(6f, quarter.textAnim!!.rotationDeg, 1e-2f)
    }

    // ---- 画布背景 (issue #102) ---------------------------------------------

    private fun videoProject(background: CanvasBackground) = project(
        videoTrack("v", clip("a")),
    ).copy(canvasBackground = background)

    @Test
    fun canvasBackgroundHiddenWhenSourceMatchesProjectAspect() {
        val bg = CanvasBackground(mode = CanvasBackgroundMode.SOLID, color = 0xFFFFFFFF.toInt())
        val plan = RenderPlanBuilder.from(
            videoProject(bg),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1080, 1920)),
        )
        assertNull(plan.background)
        assertEquals(1, plan.composeAt(500L).size)
    }

    @Test
    fun solidBackgroundDrawsFullFrameBelowLetterboxedPicture() {
        val bg = CanvasBackground(mode = CanvasBackgroundMode.SOLID, color = 0xFFFFFFFF.toInt())
        val plan = RenderPlanBuilder.from(
            videoProject(bg),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        )
        val spec = plan.background!!.spec
        assertEquals(CanvasBackgroundMode.SOLID, spec.mode)
        assertEquals(0xFFFFFFFF.toInt(), spec.color)
        val ops = plan.composeAt(500L)
        assertEquals(2, ops.size)
        assertEquals(LayerKind.BACKGROUND, ops[0].kind)
        val backgroundOp = ops[0]
        assertEquals(LayerRect(0f, 0f, 1080f, 1920f), backgroundOp.destRect)
        assertTrue(backgroundOp.needsTexture)
        assertNull(backgroundOp.sourceKey)
        assertEquals(CropRect.FULL, backgroundOp.sourceRect)
        assertTrue(backgroundOp.z < ops[1].z)
        assertEquals(LayerKind.VIDEO, ops[1].kind)
    }

    @Test
    fun defaultBlackBackgroundStaysImplicit() {
        val plan = RenderPlanBuilder.from(
            videoProject(CanvasBackground()),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        )
        assertNull(plan.background)
        assertEquals(LayerKind.VIDEO, plan.composeAt(500L).single().kind)
    }

    @Test
    fun gradientBackgroundUsesBothRangeEndpoints() {
        val bg = CanvasBackground(
            mode = CanvasBackgroundMode.GRADIENT,
            gradientStart = 0xFF112233.toInt(),
            gradientEnd = 0xFF445566.toInt(),
        )
        val plan = RenderPlanBuilder.from(
            videoProject(bg),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        )
        val spec = plan.background!!.spec
        assertEquals(CanvasBackgroundMode.GRADIENT, spec.mode)
        assertEquals(0xFF112233.toInt(), spec.color)
        assertEquals(0xFF445566.toInt(), spec.colorEnd)
        val op = plan.composeAt(500L).first()
        assertEquals(LayerKind.BACKGROUND, op.kind)
        assertEquals(LayerSource.Background(spec), op.source)
    }

    @Test
    fun blurBackgroundSamplesBaseFrameWithCoverCropAndRadius() {
        val bg = CanvasBackground(mode = CanvasBackgroundMode.BLUR, blurRadius = 50)
        val plan = RenderPlanBuilder.from(
            videoProject(bg),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        )
        val background = plan.background!!
        assertEquals(CanvasBackgroundMode.BLUR, background.spec.mode)
        assertEquals("v", background.sourceKey)
        // 16:9 source into 9:16 frame: cover keeps full height and centre-crops width.
        val visible = (1080f / 1920f) / (1920f / 1080f)
        assertEquals((1f - visible) / 2f, background.sourceRect.left, 1e-4f)
        assertEquals(1f - (1f - visible) / 2f, background.sourceRect.right, 1e-4f)
        assertEquals(0f, background.sourceRect.top, 1e-4f)
        assertEquals(1f, background.sourceRect.bottom, 1e-4f)
        assertTrue(background.spec.blurUvX > 0f)
        assertTrue(background.spec.blurUvY > 0f)
        assertTrue(background.spec.blurUvX > background.spec.blurUvY)

        val zero = RenderPlanBuilder.from(
            videoProject(CanvasBackground(mode = CanvasBackgroundMode.BLUR, blurRadius = 0)),
            atMs = 500L,
            sourceSizes = mapOf("v" to SizePx(1920, 1080)),
        ).background!!
        assertEquals(0f, zero.spec.blurUvX, 0f)
        assertEquals(0f, zero.spec.blurUvY, 0f)
    }

    @Test
    fun canvasBackgroundRoundTripsAndOldProjectsDefault() {
        val bg = CanvasBackground(
            mode = CanvasBackgroundMode.GRADIENT,
            color = 0xFF010203.toInt(),
            gradientStart = 0xFF112233.toInt(),
            gradientEnd = 0xFF445566.toInt(),
            blurRadius = 70,
        )
        val original = videoProject(bg)
        val encoded = TimelineJson.encode(original)
        assertTrue(encoded.contains("\"canvasBackground\""))
        val restored = TimelineJson.decode(encoded)!!
        assertEquals(bg.normalized(), restored.canvasBackground)
        val withoutField = Regex("\"canvasBackground\":\\{[^}]*\\},").replace(encoded, "")
        assertTrue(!withoutField.contains("canvasBackground"))
        val old = TimelineJson.decode(withoutField)!!
        assertEquals(CanvasBackground(), old.canvasBackground)
        assertFalse(old.canvasBackground.isCustomized)
    }

    @Test
    fun everyAnimationKindProducesFiniteClampedFrames() {
        (TextAnim.ENTER + TextAnim.EXIT + TextAnim.LOOP).distinct().forEach { kind ->
            val overlay = TextOverlay(
                "标题",
                enterAnim = if (kind in TextAnim.ENTER) kind else TextAnim.NONE,
                exitAnim = if (kind in TextAnim.EXIT) kind else TextAnim.NONE,
                loopAnim = if (kind in TextAnim.LOOP) kind else TextAnim.NONE,
                animMs = 500,
            )
            listOf(0L, 100L, 250L, 500L, 1_500L, 1_900L, 2_000L).forEach { t ->
                val frame = TextAnimationEval.frameAt(overlay, t, 2_000L)
                assertTrue(frame.alpha.isFinite() && frame.alpha in 0f..1f)
                assertTrue(frame.scale.isFinite() && frame.scale >= 0f)
                assertTrue(frame.riseDp.isFinite() && frame.shakeDp.isFinite())
                assertTrue(frame.rotationDeg.isFinite() && frame.charFraction in 0f..1f)
                assertTrue(frame.clipLeft in 0f..1f && frame.clipTop in 0f..1f)
                assertTrue(frame.clipRight in 0f..1f && frame.clipBottom in 0f..1f)
            }
        }
    }


    // ---- 美颜 (issue #103) --------------------------------------------------

    @Test
    fun beautyClampsAndPresetsMatch() {
        val raw = Beauty(smooth = 140, whiten = -3, rosy = 55)
        assertEquals(Beauty(100, 0, 55), raw.normalized())
        assertTrue(Beauty(0, 0, 0).isNeutral)
        assertEquals(
            listOf("关", "低", "中", "高"),
            BeautyPreset.entries.map { it.label },
        )
        BeautyPreset.entries.forEach { preset ->
            assertEquals(preset, BeautyPreset.match(preset.levels))
        }
        assertNull(BeautyPreset.match(Beauty(12, 34, 56)))
        assertEquals(BeautyPreset.OFF, BeautyPreset.match(null))
    }

    @Test
    fun beautyRoundTripsThroughProjectJson() {
        val beauty = Beauty(smooth = 50, whiten = 40, rosy = 30)
        val original = project(
            videoTrack("v", clip("a").copy(beauty = beauty)),
        )
        val restored = TimelineJson.decode(TimelineJson.encode(original))!!
            .tracks.single().clips.single()
        assertEquals(beauty, restored.beauty)
        val plain = TimelineJson.encode(project(videoTrack("v", clip("b"))))
        assertFalse(plain.contains("\"beauty\""))
        assertNull(TimelineJson.decode(plain)!!.tracks.single().clips.single().beauty)
    }

    @Test
    fun planDeliversBeautyToVisualLayersOnlyAndDropsNeutral() {
        val project = project(
            videoTrack("v", clip("a").copy(beauty = Beauty(80, 80, 65))),
            videoTrack("b", clip("b").copy(beauty = Beauty(0, 0, 0))),
            Track(
                id = "photo",
                kind = TrackKind.VIDEO,
                clips = listOf(
                    clip("photo").copy(
                        sourcePath = "/media/p.png",
                        beauty = Beauty(25, 25, 20),
                    ),
                ),
            ),
            textTrack("t", clip("t1", text = TextOverlay("标题")).copy(
                beauty = Beauty(50, 50, 40),
            )),
        )
        val ops = RenderPlanBuilder.from(project, atMs = 500L).composeAt(500L)
        val byId = ops.associateBy { it.clipId }
        assertEquals(Beauty(80, 80, 65), byId.getValue("a").beauty)
        assertEquals(Beauty(25, 25, 20), byId.getValue("photo").beauty)
        assertNull(byId.getValue("b").beauty)
        // Text/sticker layers never carry 美颜 even if a stale field is set.
        assertNull(byId.getValue("t1").beauty)
    }


    @Test
    fun beatZoomPulseIsComputedInRenderPlanAndDecays() {
        val base = Project(
            id = "p",
            name = "p",
            createdAt = 0L,
            updatedAt = 0L,
            width = 1080,
            height = 1920,
            tracks = listOf(videoTrack("v", clip("a", startMs = 0L, outMs = 2_000L))),
            markers = listOf(Marker(1_000L, beat = true, sourceClipId = "a")),
            beatPulse = true,
        )
        val atBeat = RenderPlanBuilder.from(base, atMs = 1_000L).composeAt(1_000L).single()
        assertEquals(1080f * 1.06f, atBeat.destRect.width, 0.01f)
        assertEquals(1920f * 1.06f, atBeat.destRect.height, 0.01f)
        val mid = RenderPlanBuilder.from(base, atMs = 1_090L).composeAt(1_090L).single()
        assertEquals(1080f * 1.015f, mid.destRect.width, 0.01f)
        val settled = RenderPlanBuilder.from(base, atMs = 1_180L).composeAt(1_180L).single()
        assertEquals(1080f, settled.destRect.width, 0.01f)
        // Turning the flag off leaves geometry untouched even with markers.
        val off = RenderPlanBuilder.from(base.copy(beatPulse = false), atMs = 1_000L)
            .composeAt(1_000L)
            .single()
        assertEquals(1080f, off.destRect.width, 0.01f)
    }
}
