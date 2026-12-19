package com.mymd.app.render

import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.BeatPulse
import com.mymd.app.model.Beauty
import com.mymd.app.model.ChromaKey
import com.mymd.app.model.Clip
import com.mymd.app.model.EffectiveClip
import com.mymd.app.model.EffectSpec
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.Project
import com.mymd.app.model.SpeedCurve
import com.mymd.app.model.TextAnimFrame
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionWindow
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import com.mymd.app.model.effectSpecOf
import com.mymd.app.model.effectiveClips
import com.mymd.app.model.effectsAt
import com.mymd.app.model.isEffectTrack
import com.mymd.app.model.endMs
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.TEXT_REFERENCE_WIDTH_PX
import com.mymd.app.model.textFrameOf
import com.mymd.app.model.videoTrack
import java.util.Locale

/**
 * Turns a [Project] at one timeline position into its [RenderPlan] (issue
 * #73). This is the **only** place that computes picture rects, letterbox
 * fits, keyframed transforms and layer order; the GL preview, the GL export
 * pipeline and the ffmpeg plan all read the result.
 *
 * The plan is a snapshot: transition progress, keyframe values and text
 * animation are evaluated for [atMs] while building. `composeAt(atMs)` then
 * returns the frame; a layer outside its time window is simply filtered.
 */
object RenderPlanBuilder {

    /** `sourceKey` of the fade-through-black quad. */
    const val BLACK_SOURCE = "black"

    /** z of every overlay layer; above every track and transition slot. */
    const val OVERLAY_Z = 1_000_000

    /** Texture / decoder key of one side of a transition. */
    fun clipSourceKey(clipId: String): String = "clip:$clipId"

    /**
     * Builds the plan for [project] at [atMs].
     *
     * [sourceSizes] supplies decoded picture sizes keyed by the same keys the
     * layers carry ([Track.id] or [clipSourceKey] for a transition side); a
     * missing entry falls back to the project frame, i.e. no letterbox.
     *
     * [availableSources] is null when every source is renderable (ffmpeg,
     * tests). The preview passes the tracks/clips that actually have a texture:
     * a transition whose outgoing or incoming side is unavailable falls back to
     * the track's current picture, exactly like a still-decoding neighbour.
     */
    fun from(
        project: Project,
        atMs: Long,
        sourceSizes: Map<String, SizePx> = emptyMap(),
        availableSources: Set<String>? = null,
        includeOverlays: Boolean = true,
    ): RenderPlan {
        val ms = atMs.coerceAtLeast(0L)
        val width = project.width.coerceAtLeast(1)
        val height = project.height.coerceAtLeast(1)
        val layers = mutableListOf<Layer>()
        // Track order is compositing order: the first track is topmost, so its
        // z is the highest and it is pushed last.
        project.tracks.forEachIndexed { index, track ->
            if (track.kind != TrackKind.VIDEO || !track.visible) return@forEachIndexed
            val trackZ = trackZ(project, index)
            layers += videoLayers(project, track, index, trackZ, ms, sourceSizes, availableSources)
        }
        val background = canvasBackground(project, width, height, layers, sourceSizes)
        if (includeOverlays) layers += overlayLayers(project, ms)
        return RenderPlan(
            projectId = project.id,
            width = width,
            height = height,
            fps = project.fps,
            durationMs = project.effectiveDurationMs(),
            layers = layers,
            audio = audioLayers(project),
            effects = effectsAt(project, ms),
            background = background,
        )
    }

    /**
     * 画布背景 (issue #102): resolved once here. Visible only when the base
     * picture's source aspect differs from the project frame (otherwise there
     * are no letterbox bars to fill) and a non-default background is set. The
     * blur mode uses the base layer's texture key and a centre cover crop; the
     * shader receives only the plan's values.
     */
    private fun canvasBackground(
        project: Project,
        width: Int,
        height: Int,
        layers: List<Layer>,
        sourceSizes: Map<String, SizePx>,
    ): CanvasBackgroundOp? {
        val background = project.canvasBackground.normalized()
        if (!background.isCustomized) return null
        val base = layers
            .filter {
                it.kind == LayerKind.VIDEO || it.kind == LayerKind.IMAGE ||
                    it.kind == LayerKind.PIP
            }
            .minByOrNull { it.z } ?: return null
        val sourceKey = base.sourceKey ?: return null
        val size = sourceSizes[sourceKey] ?: return null
        if (!aspectDiffers(size, width, height)) return null
        val spec = when (background.mode) {
            CanvasBackgroundMode.SOLID -> BackgroundSpec(
                mode = background.mode,
                color = background.color,
                colorEnd = background.color,
            )
            CanvasBackgroundMode.GRADIENT -> BackgroundSpec(
                mode = background.mode,
                color = background.gradientStart,
                colorEnd = background.gradientEnd,
            )
            CanvasBackgroundMode.BLUR -> {
                val radiusPx = background.blurRadius / 100f *
                    minOf(width, height).toFloat() * MAX_BLUR_PX_FRACTION
                BackgroundSpec(
                    mode = background.mode,
                    color = background.color,
                    colorEnd = background.color,
                    blurUvX = radiusPx / width.coerceAtLeast(1),
                    blurUvY = radiusPx / height.coerceAtLeast(1),
                )
            }
        }
        return CanvasBackgroundOp(
            spec = spec,
            sourceKey = sourceKey.takeIf { background.mode == CanvasBackgroundMode.BLUR },
            sourceRect = if (background.mode == CanvasBackgroundMode.BLUR) {
                coverCrop(size.width, size.height, width, height)
            } else {
                CropRect.FULL
            },
        )
    }

    /** True when the source aspect differs from the frame by more than 0.1 %. */
    private fun aspectDiffers(size: SizePx, frameWidth: Int, frameHeight: Int): Boolean {
        if (size.width <= 0 || size.height <= 0 || frameWidth <= 0 || frameHeight <= 0) {
            return false
        }
        val source = size.width.toDouble() / size.height
        val frame = frameWidth.toDouble() / frameHeight
        return kotlin.math.abs(source - frame) / frame > ASPECT_EPSILON
    }

    /**
     * Normalised centre crop of a source picture that fills [frameWidth] ×
     * [frameHeight] without distortion (CSS `object-fit: cover`). Used as the
     * blur background's sourceRect.
     */
    private fun coverCrop(
        sourceWidth: Int,
        sourceHeight: Int,
        frameWidth: Int,
        frameHeight: Int,
    ): CropRect {
        if (sourceWidth <= 0 || sourceHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) {
            return CropRect.FULL
        }
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val frameAspect = frameWidth.toFloat() / frameHeight
        return if (sourceAspect > frameAspect) {
            val visible = frameAspect / sourceAspect
            val left = (1f - visible) / 2f
            CropRect(left = left, top = 0f, right = 1f - left, bottom = 1f)
        } else {
            val visible = sourceAspect / frameAspect
            val top = (1f - visible) / 2f
            CropRect(left = 0f, top = top, right = 1f, bottom = 1f - top)
        }
    }

    /**
     * Effect / filter descriptions visible at [atMs], in draw order (issue
     * #84). Track order is compositing order, so walking the tracks
     * bottom-up gives each effect every layer drawn below it. A track's z is
     * the same slot the layer builder assigns, so a spec's [EffectSpec.z]
     * always sits just above the layers it covers.
     */
    fun effectsAt(project: Project, atMs: Long): List<EffectSpec> {
        val result = mutableListOf<EffectSpec>()
        project.tracks.forEachIndexed { index, track ->
            if (!track.kind.isEffectTrack || !track.visible) return@forEachIndexed
            val z = trackZ(project, index)
            track.clips
                .filter { atMs >= it.timelineStartMs && atMs < it.endMs() }
                .forEach { clip ->
                    project.effectSpecOf(track, clip, z)?.let { result += it }
                }
        }
        return result
    }

    /** Compositing slot of the track at [index] (first track on top). */
    private fun trackZ(project: Project, index: Int): Int =
        (project.tracks.size - 1 - index) * BASE_Z_STEP

    // ---- audio ---------------------------------------------------------------

    /**
     * Audio entries of every clip that can make sound (issue #70): VIDEO and
     * AUDIO clips with a real source. Images are skipped. Muting is folded in
     * here, so `audioLayer.volumeAt` is the one gain query for both preview
     * and export; the keyframe list itself stays exactly the clip's.
     */
    private fun audioLayers(project: Project): List<AudioLayer> {
        val result = mutableListOf<AudioLayer>()
        project.tracks.forEachIndexed { index, track ->
            if (track.kind != TrackKind.VIDEO && track.kind != TrackKind.AUDIO) {
                return@forEachIndexed
            }
            track.effectiveClips().forEach { placed ->
                val clip = placed.clip
                if (clip.sourcePath.isBlank() || isImagePath(clip.sourcePath)) {
                    return@forEach
                }
                val muted = track.muted || clip.muted ||
                    (!project.originalAudio && track.kind == TrackKind.VIDEO)
                result += AudioLayer(
                    clipId = clip.id,
                    trackIndex = index,
                    startMs = placed.startMs,
                    endMs = placed.endMs,
                    sourceSpanMs = (clip.outMs - clip.inMs).coerceAtLeast(0L),
                    speed = clip.speed,
                    speedCurve = clip.speedCurve,
                    staticVolume = clip.volume,
                    volumeKeyframes = clip.keyframes.filter {
                        it.property == KeyframeEval.VOLUME
                    },
                    isVideo = track.kind == TrackKind.VIDEO,
                    muted = muted,
                    trackVolume = track.volume,
                )
            }
        }
        return result
    }

    /**
     * The single overlay layer of [clip] at [atMs], or null when it draws
     * nothing (blank text). The ffmpeg exporter builds `drawtext`/`overlay`
     * arguments from this instead of recomputing centre, size and opacity.
     */
    fun overlayLayer(project: Project, clip: Clip, atMs: Long): Layer? {
        val trackIndex = project.tracks.indexOfFirst { track ->
            track.clips.any { it.id == clip.id }
        }.coerceAtLeast(0)
        return overlayLayer(project, clip, atMs, trackIndex, 0)
    }

    /**
     * [overlayLayer] as the draw op the renderers consume: the same geometry,
     * alpha and rotation without the layer wrapper. Null for blank text.
     */
    fun overlayDrawOp(project: Project, clip: Clip, atMs: Long): DrawOp? =
        overlayLayer(project, clip, atMs)?.toDrawOp()

    // ---- video / PIP ---------------------------------------------------------

    private fun videoLayers(
        project: Project,
        track: Track,
        trackIndex: Int,
        trackZ: Int,
        atMs: Long,
        sourceSizes: Map<String, SizePx>,
        availableSources: Set<String>?,
    ): List<Layer> {
        val layout = TransitionWindow.layout(track.clips)
        val overlap = layout.overlapAt(atMs)
        if (overlap != null) {
            val prevKey = clipSourceKey(overlap.prev.id)
            val nextKey = clipSourceKey(overlap.next.id)
            val both = availableSources == null ||
                (prevKey in availableSources && nextKey in availableSources)
            if (both) {
                return transitionLayers(project, track, trackIndex, trackZ, atMs, overlap, sourceSizes)
            }
            // One side is still decoding: show the current picture, like the
            // previous implementation's fallback.
            if (availableSources != null && track.id !in availableSources) return emptyList()
            val placed = layout.currentAt(atMs) ?: layout.clipAt(atMs) ?: return emptyList()
            return listOfNotNull(
                videoLayer(
                    project, track, trackIndex, trackZ, atMs, placed,
                    sourceKey = track.id, sourceSizes = sourceSizes,
                ),
            )
        }
        // The current clip: the incoming one inside an overlap, else the clip
        // under the half-open playhead.
        val placed = layout.clipAt(atMs) ?: return emptyList()
        if (availableSources != null && track.id !in availableSources) return emptyList()
        return listOfNotNull(
            videoLayer(
                project, track, trackIndex, trackZ, atMs, placed,
                sourceKey = track.id, sourceSizes = sourceSizes,
            ),
        )
    }

    private fun videoLayer(
        project: Project,
        track: Track,
        trackIndex: Int,
        z: Int,
        atMs: Long,
        placed: EffectiveClip,
        sourceKey: String,
        sourceSizes: Map<String, SizePx>,
    ): Layer? {
        val clip = placed.clip
        if (clip.sourcePath.isBlank()) return null
        val size = sourceSizes[sourceKey] ?: SizePx(project.width, project.height)
        val localMs = localMs(clip, atMs, placed.startMs)
        val alpha = KeyframeEval.valueAt(clip, KeyframeEval.ALPHA, localMs)
        val kind = kindOf(project, track, clip)
        // 抠图 is a video / PIP layer feature (issue #101): images and other
        // kinds never receive a key even if a stale clip field carried one.
        val chroma = if (kind == LayerKind.VIDEO || kind == LayerKind.PIP) {
            clip.chromaKey?.normalized()?.takeIf { it.isActive }
        } else {
            null
        }
        // 美颜 (issue #103) is a visual-clip feature; the shader applies it
        // globally (no face-detection model), and the plan only passes the
        // clamped 0–100 values when at least one slider is non-zero.
        val beauty = if (kind == LayerKind.VIDEO || kind == LayerKind.IMAGE ||
            kind == LayerKind.PIP
        ) {
            clip.beauty?.normalized()?.takeIf { !it.isNeutral }
        } else {
            null
        }
        return Layer(
            kind = kind,
            trackIndex = trackIndex,
            z = z,
            startMs = placed.startMs,
            endMs = placed.endMs,
            transform = LayerTransform(
                rect = pictureRect(project, clip, localMs, size, atMs),
                rotation = KeyframeEval.valueAt(clip, KeyframeEval.ROTATION, localMs),
            ),
            opacity = alpha,
            crop = null, // TODO(#71): 裁剪 on the 调节/蒙版 panel
            // 调节 is a project-level grade (issue #68/#71); the GL shader applies
            // it in the same pass as the mask, for preview and export alike.
            adjustments = project.colorAdjust.takeUnless { it.isNeutral },
            mask = clip.mask?.takeIf { it.isActive },
            blend = clip.blend,
            source = sourceOf(clip),
            clipId = clip.id,
            sourceKey = sourceKey,
            sourceSpanMs = (clip.outMs - clip.inMs).coerceAtLeast(0L),
            speed = clip.speed,
            speedCurve = clip.speedCurve,
            chromaKey = chroma,
            beauty = beauty,
        )
    }

    private fun transitionLayers(
        project: Project,
        track: Track,
        trackIndex: Int,
        baseZ: Int,
        atMs: Long,
        overlap: com.mymd.app.model.TransitionOverlapView,
        sourceSizes: Map<String, SizePx>,
    ): List<Layer> {
        // Issue #100: the transition is a shader pass over both pictures. The
        // plan supplies the shader id and progress 0..1; the compositor runs
        // the same pass for preview and GL export.
        val rawKind = overlap.transition.kind
        val kind = if (TransitionKind.isValid(rawKind)) {
            rawKind
        } else {
            TransitionKind.DISSOLVE
        }
        val progress = overlap.progressAt(atMs).let {
            if (it.isFinite()) it.coerceIn(0f, 1f) else 0f
        }
        val shaderId = TransitionKind.shaderId(kind)
        val outgoing = videoLayer(
            project, track, trackIndex, baseZ + 1, atMs, overlap.prevEffective,
            clipSourceKey(overlap.prev.id), sourceSizes,
        )
        val incoming = videoLayer(
            project, track, trackIndex, baseZ, atMs, overlap.nextEffective,
            clipSourceKey(overlap.next.id), sourceSizes,
        )
        // The outgoing side is drawn first (lower z); the incoming one follows.
        val first = outgoing?.copy(
            z = baseZ,
            transition = TransitionOp(
                kind = kind,
                shaderId = shaderId,
                progress = progress,
                role = TransitionOp.OUTGOING,
            ),
        )
        val second = incoming?.copy(
            z = baseZ + 1,
            transition = TransitionOp(
                kind = kind,
                shaderId = shaderId,
                progress = progress,
                role = TransitionOp.INCOMING,
            ),
        )
        if (first == null || second == null) {
            return listOfNotNull(first, second).map { it.copy(transition = null) }
        }
        return listOf(first, second)
    }

    // ---- overlays ------------------------------------------------------------

    private fun overlayLayers(project: Project, atMs: Long): List<Layer> {
        val result = mutableListOf<Layer>()
        // Tracks are top-first, so walk them bottom-up: list order is draw
        // order and z ascends in the same direction.
        project.tracks.forEachIndexed { index, track ->
            if (track.kind != TrackKind.TEXT && track.kind != TrackKind.STICKER) return@forEachIndexed
            if (!track.visible) return@forEachIndexed
            track.clips
                .filter { atMs >= it.timelineStartMs && atMs < it.endMs() }
                .forEach { clip ->
                    overlayLayer(project, clip, atMs, index, result.size)
                        ?.let { result += it }
                }
        }
        // Iteration was top-down; reverse so the bottom-most track draws first.
        return result.asReversed().mapIndexed { drawIndex, layer ->
            layer.copy(z = OVERLAY_Z + drawIndex)
        }
    }

    /**
     * One text/sticker layer. [z] is [OVERLAY_Z] + [overlayIndex], so overlays
     * composite above every picture layer and keep track order among
     * themselves (bottom-most track first).
     */
    private fun overlayLayer(
        project: Project,
        clip: Clip,
        atMs: Long,
        trackIndex: Int,
        overlayIndex: Int,
    ): Layer? {
        val text = clip.text
        if (text != null && text.text.isBlank()) return null
        val shown = if (clip.keyframes.isEmpty()) {
            clip.transform
        } else {
            KeyframeEval.evaluatedTransformAt(clip, atMs)
        }
        val fw = project.width.toFloat()
        val fh = project.height.toFloat()
        val centerX = (0.5f + shown.x).coerceIn(0f, 1f) * fw
        val centerY = (0.5f + shown.y).coerceIn(0f, 1f) * fh
        val duration = clip.durationMs()
        val local = (atMs - clip.timelineStartMs).coerceAtLeast(0L)
        // Stickers share the text animation evaluator and catalogue (#99).
        // The result is resolved here, inside the plan, and baked into the
        // layer geometry/opacity so preview and export only apply the op.
        val anim: TextAnimFrame = if (text != null) {
            TextAnimationEval.frameAt(text, local, duration)
        } else {
            TextAnimationEval.frameAt(
                TextOverlay(
                    text = "",
                    enterAnim = clip.enterAnim,
                    exitAnim = clip.exitAnim,
                    loopAnim = clip.loopAnim,
                    animMs = clip.animMs,
                    enterEasing = clip.enterEasing,
                    exitEasing = clip.exitEasing,
                    loopEasing = clip.loopEasing,
                ),
                local,
                duration,
            )
        }
        val baseRect = if (text != null) {
            textRect(text, centerX, centerY, fw, fh) ?: return null
        } else {
            val side = stickerSidePx(fw, shown.scale)
            if (side <= 0f) return null
            LayerRect.centred(centerX, centerY, side, side)
        }
        val isSticker = text == null
        val rect = if (isSticker) {
            val scale = anim.scale.coerceAtLeast(0f)
            val unit = fw / TEXT_REFERENCE_WIDTH_PX
            LayerRect.centred(
                centerX = baseRect.centerX + anim.shakeDp * unit,
                centerY = baseRect.centerY + anim.riseDp * unit,
                width = baseRect.width * scale,
                height = baseRect.height * scale,
            )
        } else {
            baseRect
        }
        val animClip = textClipRect(baseRect, anim, fw)
        return Layer(
            kind = if (text != null) LayerKind.TEXT else LayerKind.STICKER,
            trackIndex = trackIndex,
            z = OVERLAY_Z + overlayIndex,
            startMs = clip.timelineStartMs,
            endMs = clip.timelineStartMs + duration,
            transform = LayerTransform(
                rect = rect,
                rotation = shown.rotation + if (isSticker) anim.rotationDeg else 0f,
            ),
            opacity = if (isSticker) {
                (shown.alpha * anim.alpha).coerceIn(0f, 1f)
            } else {
                shown.alpha
            },
            crop = null,
            // Text and stickers are rasterised by the Compose overlay and the
            // exporter's canvas, so the GL grade is not applied to them.
            adjustments = null,
            mask = clip.mask?.takeIf { it.isActive },
            blend = clip.blend,
            source = if (text != null) {
                LayerSource.Text(text)
            } else {
                LayerSource.Sticker(clip.stickerPath, clip.stickerAsset)
            },
            clipId = clip.id,
            sourceKey = null,
            textAnim = anim,
            clip = animClip,
            localMs = local,
            clipDurationMs = duration,
        )
    }

    /**
     * The visible region of an animated text box, in frame pixels, or null
     * when the animation keeps the whole box (issue #98). The same transform
     * the overlay renderer applies (scale + dp offsets) positions it.
     */
    private fun textClipRect(
        rect: LayerRect,
        anim: TextAnimFrame,
        frameWidth: Float,
    ): LayerRect? {
        if (!anim.clipped) return null
        val scale = anim.scale.coerceAtLeast(0f)
        val unit = frameWidth / TEXT_REFERENCE_WIDTH_PX
        val cx = rect.centerX + anim.shakeDp * unit
        val cy = rect.centerY + anim.riseDp * unit
        val w = rect.width * scale
        val h = rect.height * scale
        val left = cx - w / 2f
        val top = cy - h / 2f
        return LayerRect(
            left + w * anim.clipLeft,
            top + h * anim.clipTop,
            left + w * anim.clipRight,
            top + h * anim.clipBottom,
        )
    }

    /**
     * The unrotated text block in frame pixels. The rules (font scaling,
     * wrapping, line height) are the model's, which the Compose overlay and
     * the exporter's `textfile=` also use; only the placement is computed here.
     */
    private fun textRect(
        text: TextOverlay,
        centerX: Float,
        centerY: Float,
        frameWidth: Float,
        frameHeight: Float,
    ): LayerRect? {
        if (text.text.isBlank() || frameWidth <= 0f || frameHeight <= 0f) return null
        // One layout implementation, shared with the Compose overlay and the
        // exporter: only the placement is derived here (issue #73).
        val frame = textFrameOf(
            text = text,
            centerX = centerX / frameWidth,
            centerY = centerY / frameHeight,
            frameWidthPx = frameWidth,
            frameHeightPx = frameHeight,
        )
        if (frame.isEmpty) return null
        return LayerRect(frame.left, frame.top, frame.right, frame.bottom)
    }

    // ---- shared --------------------------------------------------------------

    /**
     * Fit [size] into the project frame (letterbox, no stretch), then apply the
     * clip's keyframed transform. `+y` in the keyframe domain points up, while
     * layer rects are y-down, hence the negation.
     */
    private fun pictureRect(
        project: Project,
        clip: Clip,
        localMs: Long,
        size: SizePx,
        timelineMs: Long,
    ): LayerRect {
        val fw = project.width.toFloat()
        val fh = project.height.toFloat()
        val srcW = if (size.width > 0) size.width.toFloat() else fw
        val srcH = if (size.height > 0) size.height.toFloat() else fh
        val fit = minOf(fw / srcW, fh / srcH)
        // 节拍缩放脉冲 (issue #105): evaluated here in the one plan builder so
        // preview and GL export share the same geometry.
        val pulse = if (project.beatPulse) {
            BeatPulse.scaleAt(project.markers, timelineMs)
        } else {
            1f
        }
        val scale = KeyframeEval.valueAt(clip, KeyframeEval.SCALE, localMs) * pulse
        val x = KeyframeEval.valueAt(clip, KeyframeEval.X, localMs)
        val y = KeyframeEval.valueAt(clip, KeyframeEval.Y, localMs)
        return LayerRect.centred(
            centerX = fw / 2f + x * fw / 2f,
            centerY = fh / 2f - y * fh / 2f,
            width = srcW * fit * scale,
            height = srcH * fit * scale,
        )
    }

    private fun localMs(clip: Clip, timelineMs: Long, startMs: Long): Long {
        val offset = (timelineMs - startMs).coerceAtLeast(0L)
        val span = KeyframeEval.clipSpanMs(clip)
        clip.speedCurve?.let { return it.sourceOffsetMs(span, offset) }
        val speed = clip.speed.toDouble().takeIf { it > 0.0 } ?: 1.0
        return (offset * speed).toLong().coerceIn(0L, span)
    }

    private fun kindOf(project: Project, track: Track, clip: Clip): LayerKind {
        if (isImagePath(clip.sourcePath)) return LayerKind.IMAGE
        return if (project.videoTrack()?.id == track.id) LayerKind.VIDEO else LayerKind.PIP
    }

    private fun sourceOf(clip: Clip): LayerSource =
        if (isImagePath(clip.sourcePath)) {
            LayerSource.Image(clip.sourcePath)
        } else {
            LayerSource.Video(clip.sourcePath)
        }

    private fun isImagePath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private const val BASE_Z_STEP = 4

    /** Blur radius 100 maps to this fraction of the frame's shorter side. */
    private const val MAX_BLUR_PX_FRACTION = 0.08f

    private const val ASPECT_EPSILON = 0.001

    private val IMAGE_EXTENSIONS =
        setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
}
