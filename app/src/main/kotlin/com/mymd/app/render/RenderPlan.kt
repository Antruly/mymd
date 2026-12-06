package com.mymd.app.render

import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.Keyframe
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.SpeedCurve
import com.mymd.app.model.TextAnimFrame
import com.mymd.app.model.TextOverlay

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
) {

    /** The audio layer of [clipId], if the clip is audible in this plan. */
    fun audioLayerOf(clipId: String): AudioLayer? =
        audio.firstOrNull { it.clipId == clipId }

    /** Gain (0..2) of [clipId] at [timeMs], 0 outside its window or when muted. */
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
    fun composeAt(timeMs: Long): List<DrawOp> = layers
        .asSequence()
        .filter { timeMs >= it.startMs && timeMs < it.endMs }
        .map { it.toDrawOp() }
        .sortedBy { it.z }
        .toList()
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
        return value.coerceIn(0f, 2f)
    }
}

/** What a layer draws. Only the first six kinds are implemented in V2-2. */
enum class LayerKind {
    VIDEO,
    IMAGE,
    TEXT,
    STICKER,
    /** V2-3: mosaic must be a track/effect, not a clip property (#71). */
    MOSAIC,
    /** A video picture above the base track. */
    PIP,
}

/**
 * Layer blend mode. Only [NORMAL] is implemented today; the twelve CapCut
 * modes land with the 混合 panel (V2-3, #71) and are inert until then.
 */
enum class BlendMode {
    NORMAL,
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

/**
 * Mask placeholder for the 蒙版 panel (V2-3, #71: 4 shapes + feather +
 * keyframes). Carried through the model so a saved plan round-trips, but no
 * renderer reads it yet.
 */
data class MaskSpec(
    val shape: String = "NONE",
    val feather: Float = 0f,
)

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

    companion object {
        const val OPAQUE_BLACK = 0xFF000000.toInt()
    }
}

/** Source and destination sizes for the layers of one plan. */
data class SizePx(val width: Int, val height: Int)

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
    /** Evaluated enter/exit/loop animation for a TEXT layer at plan time. */
    val textAnim: TextAnimFrame? = null,
    /** Clip-local time the animation was evaluated at. */
    val localMs: Long = 0L,
    /** Timeline length of the text clip, for exit timing. */
    val clipDurationMs: Long = 0L,
    /** Source span and speed mapping of video clips (issue #70). */
    val sourceSpanMs: Long = 0L,
    val speed: Float = 1f,
    val speedCurve: SpeedCurve? = null,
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
        localMs = localMs,
        clipDurationMs = clipDurationMs,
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
    val localMs: Long = 0L,
    val clipDurationMs: Long = 0L,
) {

    /** True for ops whose texture must be supplied as a real image. */
    val needsTexture: Boolean
        get() = kind == LayerKind.VIDEO || kind == LayerKind.IMAGE || kind == LayerKind.PIP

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
