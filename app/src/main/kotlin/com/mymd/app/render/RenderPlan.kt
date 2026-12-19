package com.mymd.app.render

import com.mymd.app.model.BlendMode
import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.Beauty
import com.mymd.app.model.ChromaKey
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.EffectSpec
import com.mymd.app.model.Keyframe
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MaskSpec
import com.mymd.app.model.SpeedCurve
import com.mymd.app.model.TEXT_ANIM_DROP_DP
import com.mymd.app.model.TEXT_ANIM_RISE_DP
import com.mymd.app.model.TEXT_ANIM_SLIDE_DP
import com.mymd.app.model.TextAnim
import com.mymd.app.model.TextAnimFrame
import com.mymd.app.model.TextEasing
import com.mymd.app.model.TextOverlay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The single description of what one frame of a project looks like
 * (issue #73).
 *
 * `Timeline` (clips, tracks, keyframes) is the input; [RenderPlan] is the
 * output of [RenderPlanBuilder] and the **only** thing the preview and the
 * exporter are allowed to read. Both consume [RenderPlan.composeAt], the
 * preview turns the returned [DrawOp]s into GL layers and the export turns the
 * same ops into ffmpeg filters (or GL layers for the GL export path). No other
 * code may compute picture rects, letterbox fits, layer order or opacity.
 *
 * Everything here is pure Kotlin: no Android, no GL. Geometry is in project
 * frame pixels with the origin at the top-left, matching the pixel convention
 * of `Canvas` and ffmpeg. Rotations are in degrees, clockwise in that frame.
 */
data class RenderPlan(
    val projectId: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationMs: Long,
    val layers: List<Layer>,
    /**
     * One entry per audible clip (issue #70). The preview uses it for live
     * gain changes and the exporter uses the same keyframe list for its volume
     * expression, so the audio envelope has one implementation.
     */
    val audio: List<AudioLayer> = emptyList(),
    /**
     * Effect / 滤镜 track items visible at plan time (issue #84), in draw
     * order: each one applies to every layer already drawn (its [EffectSpec.z]
     * is lower than the effect's slot). The compositor flushes the layer stack
     * and runs one FBO pass per spec before drawing the next layers.
     */
    val effects: List<EffectSpec> = emptyList(),
    /**
     * 画布背景 (issue #102), resolved at plan time. Non-null only when the
     * base picture's aspect ratio differs from the project frame and a
     * non-default background is configured; all geometry, colours, blur radius
     * and the blur source are baked in here.
     */
    val background: CanvasBackgroundOp? = null,
) {

    /** The audio layer of [clipId], if the clip is audible in this plan. */
    fun audioLayerOf(clipId: String): AudioLayer? =
        audio.firstOrNull { it.clipId == clipId }

    /** Gain (0..4) of [clipId] at [timeMs], 0 outside its window or when muted. */
    fun volumeAt(clipId: String, timeMs: Long): Float =
        audioLayerOf(clipId)?.volumeAt(timeMs) ?: 0f

    /**
     * Ops visible at [timeMs], bottom-most first (the order a renderer draws
     * them in). A layer is visible on the half-open window
     * `[startMs, endMs)`, so a gap renders black.
     *
     * The plan is a snapshot: per-frame values (transition progress, keyframe
     * interpolation, text animation) are already baked into its layers, so
     * compose at the time the plan was built. Querying another time only
     * filters, it does not re-evaluate animation.
     */
    fun composeAt(timeMs: Long): List<DrawOp> {
        val visible = layers
            .asSequence()
            .filter { timeMs >= it.startMs && timeMs < it.endMs }
            .map { it.toDrawOp() }
        val all = if (background != null && width > 0 && height > 0) {
            sequenceOf(background.toDrawOp(width, height)) + visible
        } else {
            visible
        }
        return all.sortedBy { it.z }.toList()
    }
}

/**
 * The audio side of one clip (issue #70). [startMs]/[endMs] are effective
 * timeline positions; [sourceSpanMs] is the source length the curve maps into.
 * [volumeKeyframes] and [staticVolume] are exactly the clip's values, so the
 * direct envelope editor on the timeline and the 音频 panel write one list.
 */
data class AudioLayer(
    val clipId: String,
    val trackIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val sourceSpanMs: Long,
    val speed: Float = 1f,
    val speedCurve: SpeedCurve? = null,
    val staticVolume: Float = 1f,
    val volumeKeyframes: List<Keyframe> = emptyList(),
    val isVideo: Boolean = false,
    val muted: Boolean = false,
    /** Per-track mixer fader 0..2 from Track.volume (issue #106). */
    val trackVolume: Float = 1f,
) {
    /** Source-local time of a timeline position, honouring the speed curve. */
    fun localMsAt(timeMs: Long): Long {
        val offset = (timeMs - startMs).coerceAtLeast(0L)
        return speedCurve?.sourceOffsetMs(sourceSpanMs, offset)
            ?: (offset * speed.toDouble()).toLong().coerceIn(0L, sourceSpanMs)
    }

    /** Playback speed at [timeMs]. */
    fun speedAt(timeMs: Long): Float {
        val curve = speedCurve ?: return speed
        return curve.speedAtTimelineOffset(sourceSpanMs, (timeMs - startMs).coerceAtLeast(0L))
    }

    /** Gain at [timeMs]: muted clips return 0, outside the window 0. */
    fun volumeAt(timeMs: Long): Float {
        if (muted || timeMs < startMs || timeMs >= endMs) return 0f
        val value = KeyframeEval.valueAt(
            keyframes = volumeKeyframes,
            property = KeyframeEval.VOLUME,
            fallback = staticVolume,
            localMs = localMsAt(timeMs),
        )
        val trackGain = trackVolume.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 1f
        return (value.coerceIn(0f, 2f) * trackGain).coerceIn(0f, 4f)
    }
}

/** What a layer draws. */
enum class LayerKind {
    VIDEO,
    IMAGE,
    TEXT,
    STICKER,
    /** V2-3: mosaic must be a track/effect, not a clip property (#71). */
    MOSAIC,
    /** A video picture above the base track. */
    PIP,
    /** 画布背景 (issue #102), always the bottom-most op. */
    BACKGROUND,
}

/** Axis-aligned rectangle in project frame pixels, y down. */
data class LayerRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    companion object {
        val NONE = LayerRect(0f, 0f, 0f, 0f)

        /** A rect centred on ([centerX], [centerY]) with the given size. */
        fun centred(centerX: Float, centerY: Float, width: Float, height: Float): LayerRect =
            LayerRect(
                left = centerX - width / 2f,
                top = centerY - height / 2f,
                right = centerX + width / 2f,
                bottom = centerY + height / 2f,
            )
    }
}

/**
 * Where a layer's pixels sit in the frame: an axis-aligned dest rect plus a
 * rotation about its centre. The rect is the **unrotated** box, exactly what
 * both the GL matrix and the ffmpeg overlay/rotate stages need.
 */
data class LayerTransform(
    val rect: LayerRect,
    val rotation: Float = 0f,
)

/** Normalised crop region of the source, 0..1. [FULL] draws the whole picture. */
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    companion object {
        val FULL = CropRect()
    }
}

/** The pixels a layer shows. */
sealed class LayerSource {
    data class Video(val path: String) : LayerSource()
    data class Image(val path: String) : LayerSource()
    data class Text(val overlay: TextOverlay) : LayerSource()
    data class Sticker(val path: String?, val asset: String?) : LayerSource()

    /** V2-3: mosaic/effect layer (#71). Inert until then. */
    data class Mosaic(val blockPx: Int = 24, val region: CropRect = CropRect.FULL) : LayerSource()

    /** A flat colour, used for the fade-through-black midpoint of a transition. */
    data class Solid(val argb: Int = OPAQUE_BLACK) : LayerSource()

    /** 画布背景 (issue #102): solid, gradient or blurred current frame. */
    data class Background(val spec: BackgroundSpec) : LayerSource()

    companion object {
        const val OPAQUE_BLACK = 0xFF000000.toInt()
    }
}

/** Source and destination sizes for the layers of one plan. */
data class SizePx(val width: Int, val height: Int)

/**
 * Rendering parameters of the canvas background (issue #102). Colours are
 * packed ARGB; [blurUvX]/[blurUvY] are the blur radius expressed as fractions
 * of the project frame width/height so preview and export blur identically.
 */
data class BackgroundSpec(
    val mode: CanvasBackgroundMode,
    val color: Int,
    val colorEnd: Int = color,
    val blurUvX: Float = 0f,
    val blurUvY: Float = 0f,
)

/**
 * One frame's canvas background (issue #102). [sourceKey] and [sourceRect]
 * exist only for [CanvasBackgroundMode.BLUR]: the key is the base picture's
 * texture and the rect is the centre-crop that fills the canvas without
 * distortion. The op is placed below every track layer.
 */
data class CanvasBackgroundOp(
    val spec: BackgroundSpec,
    val sourceKey: String? = null,
    val sourceRect: CropRect = CropRect.FULL,
    val z: Int = Z,
) {
    fun toDrawOp(width: Int, height: Int): DrawOp = DrawOp(
        kind = LayerKind.BACKGROUND,
        z = z,
        trackIndex = -1,
        startMs = Long.MIN_VALUE,
        endMs = Long.MAX_VALUE,
        sourceRect = sourceRect,
        destRect = LayerRect(0f, 0f, width.toFloat(), height.toFloat()),
        rotation = 0f,
        alpha = 1f,
        blend = BlendMode.NORMAL,
        mask = null,
        adjustments = null,
        source = LayerSource.Background(spec),
        sourceKey = sourceKey,
        clipId = null,
    )

    companion object {
        const val Z = -1_000_000
    }
}

/**
 * One side of a transition shader pass (issue #100). The outgoing and incoming
 * [DrawOp]s of an overlap carry the same descriptor in adjacent z slots; the
 * GL compositor renders each side into a colour buffer and runs the one
 * transition shader selected by [shaderId] at [progress] 0..1. Geometry,
 * timing and the shader choice are resolved here in the plan, so the preview
 * and GL export never compute a second transition implementation.
 */
data class TransitionOp(
    val kind: String,
    val shaderId: Int,
    val progress: Float,
    val role: Int,
) {
    companion object {
        const val OUTGOING = 1
        const val INCOMING = 2
    }
}

/**
 * One layer of a plan. [trackIndex] is its position in `Project.tracks` and
 * [z] the compositing slot (higher draws later). [sourceKey] names the texture
 * the renderer must bind for this layer; text and sticker layers have none.
 */
data class Layer(
    val kind: LayerKind,
    val trackIndex: Int,
    val z: Int,
    val startMs: Long,
    val endMs: Long,
    val transform: LayerTransform,
    val opacity: Float,
    val crop: CropRect?,
    val adjustments: ColorAdjust?,
    val mask: MaskSpec?,
    val blend: BlendMode,
    val source: LayerSource,
    val clipId: String? = null,
    val sourceKey: String? = null,
    /**
     * Evaluated enter/exit/loop animation for a TEXT layer at plan time
     * (issue #98). Progress, easing, transform, opacity and clip are resolved
     * here by [TextAnimationEval]; preview and export only apply it.
     */
    val textAnim: TextAnimFrame? = null,
    /** Visible clip rectangle for a TEXT layer, in frame pixels (issue #98). */
    val clip: LayerRect? = null,
    /** Clip-local time the animation was evaluated at. */
    val localMs: Long = 0L,
    /** Timeline length of the text clip, for exit timing. */
    val clipDurationMs: Long = 0L,
    /** Source span and speed mapping of video clips (issue #70). */
    val sourceSpanMs: Long = 0L,
    val speed: Float = 1f,
    val speedCurve: SpeedCurve? = null,
    /** Transition shader side (issue #100), null outside an overlap. */
    val transition: TransitionOp? = null,
    /** 色度抠图 of a video / PIP layer (issue #101); null draws unchanged. */
    val chromaKey: ChromaKey? = null,
    /** 美颜 of a visual layer (issue #103); null draws unchanged. */
    val beauty: Beauty? = null,
) {
    /**
     * Playback rate at [timeMs] (issue #70). Preview and export both call
     * this, so a curve's tempo is never re-derived from `speed`.
     */
    fun speedAt(timeMs: Long): Float {
        val curve = speedCurve ?: return speed
        return curve.speedAtTimelineOffset(
            sourceSpanMs,
            (timeMs - startMs).coerceAtLeast(0L),
        )
    }

    /** Source-local time at [timeMs] for a curve clip, else 0. */
    fun localMsAt(timeMs: Long): Long {
        val offset = (timeMs - startMs).coerceAtLeast(0L)
        return speedCurve?.sourceOffsetMs(sourceSpanMs, offset)
            ?: (offset * speed.toDouble()).toLong().coerceIn(0L, sourceSpanMs)
    }

    fun toDrawOp(): DrawOp = DrawOp(
        kind = kind,
        z = z,
        trackIndex = trackIndex,
        startMs = startMs,
        endMs = endMs,
        sourceRect = crop ?: CropRect.FULL,
        destRect = transform.rect,
        rotation = transform.rotation,
        alpha = opacity.coerceIn(0f, 1f),
        blend = blend,
        mask = mask,
        adjustments = adjustments,
        source = source,
        sourceKey = sourceKey,
        clipId = clipId,
        textAnim = textAnim,
        clip = clip,
        localMs = localMs,
        clipDurationMs = clipDurationMs,
        transition = transition,
        chromaKey = chromaKey,
        beauty = beauty,
    )
}

/**
 * One draw instruction. Renderers map [destRect] to their own coordinate
 * system; [sourceRect] is the normalised crop of the bound texture
 * ([CropRect.FULL] for all of it). [matrix] builds the GL model matrix for a
 * frame of the given size, so no renderer recomputes the fit or transform.
 */
data class DrawOp(
    val kind: LayerKind,
    val z: Int,
    val trackIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val sourceRect: CropRect,
    val destRect: LayerRect,
    val rotation: Float,
    val alpha: Float,
    val blend: BlendMode,
    val mask: MaskSpec?,
    val adjustments: ColorAdjust?,
    val source: LayerSource,
    val sourceKey: String?,
    val clipId: String?,
    val textAnim: TextAnimFrame? = null,
    /** Visible clip rectangle in frame pixels, or null for the full layer. */
    val clip: LayerRect? = null,
    val localMs: Long = 0L,
    val clipDurationMs: Long = 0L,
    /** Transition shader side (issue #100), null outside an overlap. */
    val transition: TransitionOp? = null,
    /** 色度抠图 of a video / PIP layer (issue #101); null draws unchanged. */
    val chromaKey: ChromaKey? = null,
    /** 美颜 of a visual layer (issue #103); null draws unchanged. */
    val beauty: Beauty? = null,
) {

    /**
     * True for ops the renderer must not drop. Video/image/PIP ops bind a
     * texture; BACKGROUND ops draw from their [BackgroundSpec] (and bind the
     * base picture only in blur mode).
     */
    val needsTexture: Boolean
        get() = kind == LayerKind.VIDEO || kind == LayerKind.IMAGE ||
            kind == LayerKind.PIP || kind == LayerKind.BACKGROUND

    /**
     * GL model matrix: the unit quad scaled to [destRect], rotated about its
     * centre, then translated. Column-major, ready for
     * `glUniformMatrix4fv(..., false, ...)`.
     */
    fun matrix(frameWidth: Int, frameHeight: Int): FloatArray {
        val fw = frameWidth.coerceAtLeast(1).toFloat()
        val fh = frameHeight.coerceAtLeast(1).toFloat()
        val scaled = GlMatrix.pixelMatrix(
            frameWidth = frameWidth.coerceAtLeast(1),
            frameHeight = frameHeight.coerceAtLeast(1),
            widthPx = destRect.width.coerceAtLeast(0f),
            heightPx = destRect.height.coerceAtLeast(0f),
            rotationDeg = rotation,
        )
        val modelX = (destRect.centerX - fw / 2f) * 2f / fw
        // Project space is y-down; GlMatrix is y-up, hence the negation.
        val modelY = -(destRect.centerY - fh / 2f) * 2f / fh
        val model = GlMatrix.modelMatrix(modelX, modelY, 1f, 1f, 0f)
        return GlMatrix.multiply(model, scaled)
    }

    companion object {
        /** A full-frame texture op, used for the exporter's overlay canvas. */
        fun fullFrame(
            sourceKey: String,
            width: Int,
            height: Int,
            z: Int,
            alpha: Float = 1f,
            kind: LayerKind = LayerKind.IMAGE,
        ): DrawOp = DrawOp(
            kind = kind,
            z = z,
            trackIndex = -1,
            startMs = Long.MIN_VALUE,
            endMs = Long.MAX_VALUE,
            sourceRect = CropRect.FULL,
            destRect = LayerRect(0f, 0f, width.toFloat(), height.toFloat()),
            rotation = 0f,
            alpha = alpha.coerceIn(0f, 1f),
            blend = BlendMode.NORMAL,
            mask = null,
            adjustments = null,
            source = LayerSource.Solid(0),
            sourceKey = sourceKey,
            clipId = null,
        )
    }
}

/** A texture to bind for one [DrawOp.sourceKey] (device-side, not in the plan). */
data class DrawTexture(
    val textureId: Int,
    val external: Boolean = false,
    val texMatrix: FloatArray? = null,
)


/**
 * Single implementation of text animation evaluation (issue #98).
 *
 * RenderPlanBuilder calls [frameAt] while building a plan and stores the
 * result on the layer ([Layer.textAnim] and [Layer.clip]). The preview and
 * both exporters consume those plan fields and never recompute progress,
 * easing, transforms, opacity or clipping.
 */
object TextAnimationEval {

    /** Resolves [text]'s animation into concrete transform/alpha/clip values. */
    fun frameAt(text: TextOverlay, localMs: Long, clipDurationMs: Long): TextAnimFrame {
        if (clipDurationMs <= 0L) return TextAnimFrame()
        val t = localMs.coerceIn(0L, clipDurationMs)
        var alpha = 1f
        var scale = 1f
        var rise = 0f
        var shake = 0f
        var chars = 1f
        var rotation = 0f
        var clipLeft = 0f
        var clipTop = 0f
        var clipRight = 1f
        var clipBottom = 1f

        val enter = text.enterAnimation.normalized
        if (enter.kind != TextAnim.NONE) {
            val raw = (t.toFloat() / enter.duration).coerceIn(0f, 1f)
            val progress = TextEasing.apply(enter.easing, raw)
            when (enter.kind) {
                TextAnim.FADE_IN -> alpha *= progress
                TextAnim.FADE_TYPEWRITER -> {
                    alpha *= progress
                    chars *= progress
                }
                TextAnim.RISE -> {
                    alpha *= progress
                    rise += TEXT_ANIM_RISE_DP * (1f - progress)
                }
                TextAnim.DROP -> {
                    alpha *= progress
                    rise -= TEXT_ANIM_DROP_DP * (1f - progress)
                }
                TextAnim.POP -> {
                    val p = easeOutBack(progress)
                    scale *= 0.85f + 0.15f * p
                    alpha *= (progress * 3f).coerceAtMost(1f)
                }
                TextAnim.ZOOM -> {
                    scale *= 1.2f - 0.2f * progress
                    alpha *= progress
                }
                TextAnim.SLIDE_LEFT -> {
                    alpha *= progress
                    shake -= TEXT_ANIM_SLIDE_DP * (1f - progress)
                }
                TextAnim.SLIDE_RIGHT -> {
                    alpha *= progress
                    shake += TEXT_ANIM_SLIDE_DP * (1f - progress)
                }
                TextAnim.WIPE -> {
                    clipRight = minOf(clipRight, progress)
                }
                TextAnim.SPIN_IN -> {
                    alpha *= progress
                    rotation -= 180f * (1f - progress)
                    scale *= 0.6f + 0.4f * progress
                }
                TextAnim.BOUNCE -> {
                    alpha *= (progress * 4f).coerceAtMost(1f)
                    rise -= TEXT_ANIM_DROP_DP * abs(cos(PI.toFloat() * progress)) * (1f - progress)
                    scale *= 0.8f + 0.2f * progress
                }
            }
        }

        val exit = text.exitAnimation.normalized
        if (exit.kind != TextAnim.NONE) {
            val raw = 1f - (clipDurationMs - t).toFloat() / exit.duration
            val progress = TextEasing.apply(exit.easing, raw.coerceIn(0f, 1f))
            when (exit.kind) {
                TextAnim.FADE -> alpha *= 1f - progress
                TextAnim.SHRINK -> scale *= 1f - 0.1f * progress
                TextAnim.RISE -> {
                    rise -= TEXT_ANIM_RISE_DP * progress
                    alpha *= 1f - progress
                }
                TextAnim.DROP_OUT -> {
                    rise += TEXT_ANIM_DROP_DP * progress
                    alpha *= 1f - progress
                }
                TextAnim.SLIDE_LEFT_OUT -> {
                    shake -= TEXT_ANIM_SLIDE_DP * progress
                    alpha *= 1f - progress
                }
                TextAnim.SLIDE_RIGHT_OUT -> {
                    shake += TEXT_ANIM_SLIDE_DP * progress
                    alpha *= 1f - progress
                }
                TextAnim.SPIN_OUT -> {
                    rotation += 180f * progress
                    scale *= 1f - 0.4f * progress
                    alpha *= 1f - progress
                }
            }
        }

        val loop = text.loopAnimation.normalized
        if (loop.kind != TextAnim.NONE) {
            val period = loop.duration.toFloat()
            val phase = (t % loop.duration).toFloat() / period
            val eased = TextEasing.apply(loop.easing, phase)
            val angle = (2.0 * PI * eased).toFloat()
            when (loop.kind) {
                TextAnim.BREATH -> scale *= 1f + 0.02f * sin(angle)
                TextAnim.SHAKE -> shake += 2f * sin(angle * 3f)
                TextAnim.SWING -> rotation += 6f * sin(angle)
                TextAnim.BLINK -> alpha *= 0.55f + 0.45f * (0.5f + 0.5f * cos(angle))
                TextAnim.FLOAT -> rise += 4f * sin(angle)
            }
        }

        return TextAnimFrame(
            alpha = alpha.coerceIn(0f, 1f),
            scale = scale.coerceAtLeast(0f),
            riseDp = rise,
            shakeDp = shake,
            charFraction = chars.coerceIn(0f, 1f),
            rotationDeg = rotation,
            clipLeft = clipLeft.coerceIn(0f, 1f),
            clipTop = clipTop.coerceIn(0f, 1f),
            clipRight = clipRight.coerceIn(0f, 1f),
            clipBottom = clipBottom.coerceIn(0f, 1f),
        )
    }

    /** Standard ease-out-back; overshoots 1 by ~10 % before it settles. */
    private fun easeOutBack(t: Float): Float {
        val c1 = 1.70158f
        val p = t - 1f
        return 1f + (c1 + 1f) * p * p * p + c1 * p * p
    }
}
