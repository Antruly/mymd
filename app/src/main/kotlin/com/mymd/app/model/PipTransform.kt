package com.mymd.app.model

import kotlin.math.abs

/**
 * Geometry of the picture-in-picture overlay (issue #11).
 *
 * A VIDEO clip on the second video track is placed on the frame by its
 * [Transform]: `scale` is the fraction of the frame the clip box spans
 * (0.1..2.0), `x`/`y` are offsets of the box centre from the frame centre in
 * `-1..1` (one unit = half the frame), `rotation` is degrees in `-180..180`
 * and `alpha` is `0..1`. This matches the GL compositor's
 * [com.mymd.app.render.GlMatrix.modelMatrix] convention, so the interim
 * ExoPlayer path and the #12 compositor agree on where the overlay sits.
 *
 * Pure Kotlin so the clamping and snapping are covered by JVM tests.
 */
const val PIP_MIN_SCALE = 0.1f
const val PIP_MAX_SCALE = 2.0f
const val PIP_DEFAULT_SCALE = 0.4f

/** Offset that puts a [PIP_DEFAULT_SCALE] box in the top-right corner. */
const val PIP_DEFAULT_OFFSET = 0.5f

/** Highest video track count before an import is refused (EDITOR-SPEC §1.3). */
const val MAX_VIDEO_TRACKS = 2

/** The default PIP placement: 40 % of the frame, top-right with a 5 % margin. */
fun defaultPipTransform(): Transform = Transform(
    scale = PIP_DEFAULT_SCALE,
    x = PIP_DEFAULT_OFFSET,
    y = PIP_DEFAULT_OFFSET,
)

private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

/**
 * Clamps a box centre so the box stays fully inside the frame. [halfWidth] and
 * [halfHeight] are the box's (rotated) half extents. A box wider or taller
 * than the frame is centred on that axis instead of being pushed outside.
 */
fun clampPipCenterToFrame(
    centerX: Float,
    centerY: Float,
    halfWidth: Float,
    halfHeight: Float,
    frameWidth: Float,
    frameHeight: Float,
): Pair<Float, Float> {
    fun axis(value: Float, half: Float, extent: Float): Float =
        if (half * 2f >= extent) {
            extent / 2f
        } else {
            value.coerceIn(half, extent - half)
        }
    return axis(centerX, halfWidth, frameWidth) to axis(centerY, halfHeight, frameHeight)
}

/** Clamps a normalised offset to `-1..1`. */
fun clampPipOffset(value: Float): Float = value.finiteOr(0f).coerceIn(-1f, 1f)

/** Clamps the box scale to `0.1..2.0`. */
fun clampPipScale(scale: Float): Float = scale.finiteOr(PIP_DEFAULT_SCALE)
    .coerceIn(PIP_MIN_SCALE, PIP_MAX_SCALE)

/** Wraps a rotation into `-180..180`. */
fun clampPipRotation(degrees: Float): Float {
    val value = degrees.finiteOr(0f)
    return ((value + 180f) % 360f + 360f) % 360f - 180f
}

/** Clamps opacity to `0..1`. */
fun clampPipAlpha(alpha: Float): Float = alpha.finiteOr(1f).coerceIn(0f, 1f)

/** Clamps every PIP field; the inspector and gestures both go through here. */
fun clampPipTransform(transform: Transform): Transform = Transform(
    scale = clampPipScale(transform.scale),
    x = clampPipOffset(transform.x),
    y = clampPipOffset(transform.y),
    rotation = clampPipRotation(transform.rotation),
    alpha = clampPipAlpha(transform.alpha),
)

/**
 * Transform `x` (`-1..1`) -> fraction of the frame width measured from the
 * **left** edge. Screen space and the GL frame share this axis.
 */
fun pipCenterFraction(offset: Float): Float = 0.5f + clampPipOffset(offset) / 2f

/** Inverse of [pipCenterFraction], clamped to `-1..1`. */
fun pipOffsetFromFraction(fraction: Float): Float =
    ((fraction - 0.5f) * 2f).coerceIn(-1f, 1f)

/**
 * Transform `y` (`-1..1`) -> fraction of the frame height measured from the
 * **top** edge. The model (and [com.mymd.app.render.GlMatrix]) has `+y` up,
 * while preview pixels grow downward, hence the inversion.
 */
fun pipScreenYFraction(offset: Float): Float = 0.5f - clampPipOffset(offset) / 2f

/** Inverse of [pipScreenYFraction], clamped to `-1..1`. */
fun pipOffsetFromScreenYFraction(fraction: Float): Float =
    ((0.5f - fraction) * 2f).coerceIn(-1f, 1f)

/**
 * Rotation sign between the model (counter-clockwise positive, `+y` up) and
 * Compose's `graphicsLayer.rotationZ` (clockwise positive, `+y` down).
 */
fun pipScreenRotation(rotation: Float): Float = clampPipRotation(-rotation)

/**
 * Result of snapping a dragged PIP box: the snapped centre plus, for each
 * axis, the fraction of the frame the guide line sits on (null = no snap).
 */
data class PipSnap(
    val centerX: Float,
    val centerY: Float,
    val guideX: Float?,
    val guideY: Float?,
)

/**
 * Snaps [centerX]/[centerY] (frame pixels) to the frame centre lines and to
 * the margins that align the box's edges with the frame edges, each within
 * [thresholdPx]. Ties resolve to the centre line first, then the near edge.
 * Coordinates are screen pixels, so `+y` points down; the guide fractions are
 * measured from the same edges the pixels come from.
 */
fun snapPipCenter(
    centerX: Float,
    centerY: Float,
    halfWidth: Float,
    halfHeight: Float,
    frameWidth: Float,
    frameHeight: Float,
    thresholdPx: Float,
): PipSnap {
    fun snap(value: Float, targets: List<Float>): Pair<Float, Float?> {
        val nearest = targets.minByOrNull { abs(value - it) } ?: return value to null
        return if (abs(value - nearest) <= thresholdPx) nearest to nearest else value to null
    }
    val (x, guideX) = snap(
        centerX,
        listOf(frameWidth / 2f, halfWidth, frameWidth - halfWidth),
    )
    val (y, guideY) = snap(
        centerY,
        listOf(frameHeight / 2f, halfHeight, frameHeight - halfHeight),
    )
    return PipSnap(
        centerX = x.coerceIn(0f, frameWidth),
        centerY = y.coerceIn(0f, frameHeight),
        guideX = guideX?.let { fractionOf(it, frameWidth) },
        guideY = guideY?.let { fractionOf(it, frameHeight) },
    )
}

private fun fractionOf(pixels: Float, extent: Float): Float =
    if (extent <= 0f) 0f else (pixels / extent).coerceIn(0f, 1f)
