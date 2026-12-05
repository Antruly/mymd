package com.mymd.app.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.mymd.app.R
import com.mymd.app.model.Clip
import com.mymd.app.model.PipSnap
import com.mymd.app.model.Transform
import com.mymd.app.model.clampPipAlpha
import com.mymd.app.model.clampPipOffset
import com.mymd.app.model.clampPipRotation
import com.mymd.app.model.clampPipScale
import com.mymd.app.model.clampPipCenterToFrame
import com.mymd.app.model.pipCenterFraction
import com.mymd.app.model.pipOffsetFromFraction
import com.mymd.app.model.pipOffsetFromScreenYFraction
import com.mymd.app.model.pipScreenRotation
import com.mymd.app.model.pipScreenYFraction
import com.mymd.app.model.snapPipCenter
import com.mymd.app.ui.components.rotatePoint
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where the overlay box sits inside the picture frame, in frame pixels. */
data class PipLayout(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val rotation: Float,
) {
    val centerPx: Offset get() = Offset(leftPx + widthPx / 2f, topPx + heightPx / 2f)

    companion object {
        /**
         * `clip.transform` applied to a [frame] of [frameSize] pixels. The box
         * itself is frame-shaped and the player letterboxes the source inside
         * it, so `scale` multiplies the frame; `x`/`y` move its centre.
         *
         * `y` is inverted and the rotation negated because [Transform] uses
         * the GL frame's `+y` up / counter-clockwise convention, while this
         * layout lives in screen pixels with `+y` down.
         */
        fun of(transform: Transform, frameSize: IntSize): PipLayout {
            val frameWidth = frameSize.width.toFloat()
            val frameHeight = frameSize.height.toFloat()
            val width = frameWidth * clampPipScale(transform.scale)
            val height = frameHeight * clampPipScale(transform.scale)
            val centerX = pipCenterFraction(transform.x) * frameWidth
            val centerY = pipScreenYFraction(transform.y) * frameHeight
            return PipLayout(
                leftPx = centerX - width / 2f,
                topPx = centerY - height / 2f,
                widthPx = width,
                heightPx = height,
                rotation = pipScreenRotation(transform.rotation),
            )
        }
    }
}

/**
 * The at-most-once-per-frame check that [sourcePath] is a still image.
 * The PIP path shows those through `Image` instead of a player surface.
 */
internal fun isImageSource(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")

/**
 * Renders the second video track over the main preview (issue #11).
 *
 * Interim path until the GL compositor of #12: a second [ExoPlayer] draws into
 * a `TextureView` (via [R.layout.view_pip_player]) and Compose applies the
 * clip's [Transform] with `graphicsLayer`. The whole function is the seam for
 * #12 — swapping its body for a compositor layer leaves the rest untouched.
 *
 * @param clip the PIP clip at the playhead, or null to show nothing.
 * @param player the player prepared by [PipPlayback], or null before creation.
 * @param image decoded still for a photo PIP clip.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PipOverlayLayer(
    clip: Clip?,
    player: ExoPlayer?,
    image: ImageBitmap?,
    frameSize: IntSize,
    modifier: Modifier = Modifier,
) {
    if (clip == null || frameSize.width <= 0 || frameSize.height <= 0) return
    val density = LocalDensity.current
    val layout = remember(clip.transform, frameSize) {
        PipLayout.of(clip.transform, frameSize)
    }
    val width = with(density) { layout.widthPx.toDp() }
    val height = with(density) { layout.heightPx.toDp() }
    Box(
        modifier = modifier
            .offset {
                IntOffset(layout.leftPx.roundToInt(), layout.topPx.roundToInt())
            }
            .size(width, height)
            .graphicsLayer {
                rotationZ = layout.rotation
                alpha = clampPipAlpha(clip.transform.alpha)
                transformOrigin = TransformOrigin.Center
            }
            .clipToBounds()
            .background(Color.Black),
    ) {
        if (isImageSource(clip.sourcePath)) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.matchParentSize(),
                )
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    val view = android.view.LayoutInflater
                        .from(ctx)
                        .inflate(R.layout.view_pip_player, null) as PlayerView
                    view.setKeepContentOnPlayerReset(true)
                    view.setShutterBackgroundColor(android.graphics.Color.BLACK)
                    view.player = player
                    view
                },
                update = { view -> view.player = player },
                onRelease = { view -> view.player = null },
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

private enum class PipDragMode { MOVE, SCALE, SCALE_X, SCALE_Y, ROTATE }

/**
 * Direct manipulation layer over the selected PIP clip (issue #11).
 *
 * One finger drags `x`/`y`, a corner handle scales, the handle above the box
 * rotates, and two fingers pinch/rotate together. Snapping targets the frame
 * edges and centre lines; [onGuides] reports the active guide so the preview
 * can draw it. A gesture only starts after 10 dp of movement, and a complete
 * gesture is one undo step through [onEditStart]/[onEditEnd].
 */
@Composable
fun PipGestureLayer(
    clip: Clip?,
    frameSize: IntSize,
    selected: Boolean,
    snapThresholdPx: Float,
    onSelect: (String) -> Unit,
    onLiveChange: (Clip) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onGuides: (PipSnap?) -> Unit,
    /** Live-value chip while a gesture runs; null clears it (issue #69). */
    onReadout: (String?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (clip == null || frameSize.width <= 0 || frameSize.height <= 0) return
    val density = LocalDensity.current
    val slopPx = with(density) { BODY_DRAG_SLOP_DP.dp.toPx() }
    val handleRadiusPx = HANDLE_HIT_RADIUS_DP * density.density
    val rotateOffsetPx = with(density) { ROTATE_OFFSET_DP.dp.toPx() }
    val marginPx = rotateOffsetPx + handleRadiusPx
    val clipState by rememberUpdatedState(clip)
    val selectedState by rememberUpdatedState(selected)
    val frame = frameSize
    val layout = PipLayout.of(clip.transform, frame)
    // Pointer coordinates are node-relative. The box moves with every live
    // edit, so its origin is pinned for the duration of a drag: a moving node
    // would feed its own motion back into pointer math and make the clip drift.
    // Hit-testing at gesture-down reads the *current* origin, not a captured one.
    var dragOrigin by remember { mutableStateOf<Offset?>(null) }
    val origin = dragOrigin ?: Offset(layout.leftPx - marginPx, layout.topPx - marginPx)
    val latestOrigin by rememberUpdatedState(origin)

    Box(
        modifier = modifier
            .offset {
                IntOffset(origin.x.roundToInt(), origin.y.roundToInt())
            }
            .requiredSize(
                with(density) { (layout.widthPx + marginPx * 2f).toDp() },
                with(density) { (layout.heightPx + marginPx * 2f).toDp() },
            )
            .pointerInput(clip.id, selected, frameSize) {
                val frameWidth = frame.width.toFloat()
                val frameHeight = frame.height.toFloat()

                fun centerAt(start: Transform): Offset = Offset(
                    pipCenterFraction(start.x) * frameWidth,
                    pipScreenYFraction(start.y) * frameHeight,
                )

                /**
                 * The box in normalised picture coordinates. PIP shares the
                 * text/sticker/mosaic mapping, so its handles and hit test use
                 * the same [hitTest] (issue #35).
                 */
                fun normalizedBox(start: Transform): androidx.compose.ui.geometry.Rect {
                    val center = centerAt(start)
                    val rotation = pipScreenRotation(start.rotation)
                    val halfWidth = frameWidth * clampPipScale(start.scale) / 2f
                    val halfHeight = frameHeight * clampPipScale(start.scale) / 2f
                    return androidx.compose.ui.geometry.Rect(
                        (center.x - halfWidth) / frameWidth,
                        (center.y - halfHeight) / frameHeight,
                        (center.x + halfWidth) / frameWidth,
                        (center.y + halfHeight) / frameHeight,
                    )
                }

                fun picture(): PictureRect = PictureRect(0f, 0f, frameWidth, frameHeight)

                fun inside(point: Offset, start: Transform): Boolean = boxContains(
                    point,
                    picture(),
                    normalizedBox(start),
                    pipScreenRotation(start.rotation),
                )

                fun modeAt(point: Offset, start: Transform): PipDragMode? {
                    val hit = hitTest(
                        point = point,
                        rect = picture(),
                        box = normalizedBox(start),
                        rotationDeg = pipScreenRotation(start.rotation),
                        densityPx = density.density,
                        handles = OverlayHandle.ALL,
                    )
                    return when (hit) {
                        is OverlayHit.Handle -> when (hit.handle) {
                            OverlayHandle.ROTATION -> PipDragMode.ROTATE
                            OverlayHandle.TOP, OverlayHandle.BOTTOM -> PipDragMode.SCALE_Y
                            OverlayHandle.LEFT, OverlayHandle.RIGHT -> PipDragMode.SCALE_X
                            else -> PipDragMode.SCALE
                        }
                        OverlayHit.Body -> PipDragMode.MOVE
                        OverlayHit.None -> null
                    }
                }

                /** Rotated box extents, for snapping the visible edges. */
                fun halfExtents(start: Transform): Pair<Float, Float> {
                    val radians = Math.toRadians(start.rotation.toDouble())
                    val width = frameWidth * clampPipScale(start.scale)
                    val height = frameHeight * clampPipScale(start.scale)
                    val c = abs(cos(radians)).toFloat()
                    val s = abs(sin(radians)).toFloat()
                    return (width * c + height * s) / 2f to (width * s + height * c) / 2f
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPoint = down.position + latestOrigin
                    val startClip = clipState
                    val startTransform = startClip.transform
                    val mode = modeAt(downPoint, startTransform)

                    if (!selectedState) {
                        // A tap on the overlay selects it; dragging only edits
                        // once the selection frame and handles are showing.
                        val insidePip = inside(downPoint, startTransform)
                        if (!insidePip) return@awaitEachGesture
                        down.consume()
                        var released: Offset? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) {
                                released = change.position
                                break
                            }
                        }
                        if (released != null) onSelect(startClip.id)
                        return@awaitEachGesture
                    }
                    val startMode = mode ?: return@awaitEachGesture
                    down.consume()

                    val startCenter = centerAt(startTransform)
                    val startDistance = hypot(
                        (downPoint.x - startCenter.x).toDouble(),
                        (downPoint.y - startCenter.y).toDouble(),
                    ).toFloat().coerceAtLeast(1f)
                    val startAngle = atan2(
                        (downPoint.y - startCenter.y).toDouble(),
                        (downPoint.x - startCenter.x).toDouble(),
                    ).toFloat()

                    var local = startTransform
                    var started = false
                    var activeMode = startMode
                    var prevCentroid = downPoint
                    var prevSpan = 0f
                    var prevAngle = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val points = pressed.map { it.position + latestOrigin }
                        val centroid = points.reduce { a, b -> a + b } / points.size.toFloat()
                        val span = if (points.size >= 2) {
                            hypot(
                                (points[0].x - points[1].x).toDouble(),
                                (points[0].y - points[1].y).toDouble(),
                            ).toFloat()
                        } else {
                            0f
                        }
                        val angle = if (points.size >= 2) {
                            atan2(
                                (points[1].y - points[0].y).toDouble(),
                                (points[1].x - points[0].x).toDouble(),
                            ).toFloat()
                        } else {
                            0f
                        }

                        if (!started) {
                            val travelled = hypot(
                                (centroid.x - downPoint.x).toDouble(),
                                (centroid.y - downPoint.y).toDouble(),
                            ).toFloat()
                            if (travelled <= slopPx && points.size < 2) continue
                            started = true
                            dragOrigin = latestOrigin
                            onEditStart()
                            prevCentroid = centroid
                            prevSpan = span
                            prevAngle = angle
                        }

                        if (points.size >= 2 && prevSpan > 0f) {
                            val zoom = (span / prevSpan).takeIf { it.isFinite() } ?: 1f
                            // Screen angles grow clockwise; Transform rotation
                            // is counter-clockwise (GL convention).
                            val deltaDegrees = -Math.toDegrees(
                                normalizeAngle(angle - prevAngle).toDouble(),
                            ).toFloat()
                            val pan = centroid - prevCentroid
                            local = local.copy(
                                scale = clampPipScale(local.scale * zoom),
                                rotation = clampPipRotation(local.rotation + deltaDegrees),
                                x = clampPipOffset(local.x + pan.x * 2f / frameWidth),
                                // Screen `+y` is down, Transform `+y` is up.
                                y = clampPipOffset(local.y - pan.y * 2f / frameHeight),
                            )
                            activeMode = PipDragMode.MOVE
                        } else {
                            val point = points.first()
                            local = when (activeMode) {
                                PipDragMode.MOVE -> {
                                    var centerX = startCenter.x + (point.x - downPoint.x)
                                    var centerY = startCenter.y + (point.y - downPoint.y)
                                    val (halfWidth, halfHeight) = halfExtents(local)
                                    val bounds = clampPipCenterToFrame(
                                        centerX = centerX,
                                        centerY = centerY,
                                        halfWidth = halfWidth,
                                        halfHeight = halfHeight,
                                        frameWidth = frameWidth,
                                        frameHeight = frameHeight,
                                    )
                                    centerX = bounds.first
                                    centerY = bounds.second
                                    val snap = snapPipCenter(
                                        centerX = centerX,
                                        centerY = centerY,
                                        halfWidth = halfWidth,
                                        halfHeight = halfHeight,
                                        frameWidth = frameWidth,
                                        frameHeight = frameHeight,
                                        thresholdPx = snapThresholdPx,
                                    )
                                    onGuides(snap.takeIf { it.guideX != null || it.guideY != null })
                                    local.copy(
                                        x = pipOffsetFromFraction(snap.centerX / frameWidth),
                                        y = pipOffsetFromScreenYFraction(
                                            snap.centerY / frameHeight,
                                        ),
                                    )
                                }
                                PipDragMode.SCALE -> {
                                    val distance = hypot(
                                        (point.x - startCenter.x).toDouble(),
                                        (point.y - startCenter.y).toDouble(),
                                    ).toFloat()
                                    local.copy(
                                        scale = clampPipScale(
                                            startTransform.scale * (distance / startDistance),
                                        ),
                                    )
                                }
                                PipDragMode.SCALE_X -> {
                                    // Edge midpoints (issue #69). A PIP box is
                                    // frame-shaped, so the horizontal ratio
                                    // drives the uniform scale; the box stays
                                    // proportional instead of stretching.
                                    val distance = abs(point.x - startCenter.x)
                                    val start = abs(downPoint.x - startCenter.x)
                                        .coerceAtLeast(1f)
                                    local.copy(
                                        scale = clampPipScale(
                                            startTransform.scale * (distance / start),
                                        ),
                                    )
                                }
                                PipDragMode.SCALE_Y -> {
                                    val distance = abs(point.y - startCenter.y)
                                    val start = abs(downPoint.y - startCenter.y)
                                        .coerceAtLeast(1f)
                                    local.copy(
                                        scale = clampPipScale(
                                            startTransform.scale * (distance / start),
                                        ),
                                    )
                                }
                                PipDragMode.ROTATE -> {
                                    val current = atan2(
                                        (point.y - startCenter.y).toDouble(),
                                        (point.x - startCenter.x).toDouble(),
                                    ).toFloat()
                                    // Screen angle grows clockwise, the model's
                                    // rotation counter-clockwise; negate.
                                    local.copy(
                                        rotation = clampPipRotation(
                                            startTransform.rotation - Math.toDegrees(
                                                normalizeAngle(current - startAngle).toDouble(),
                                            ).toFloat(),
                                        ),
                                    )
                                }
                            }
                        }
                        onLiveChange(startClip.copy(transform = local))
                        val ratio = if (startTransform.scale != 0f) {
                            local.scale / startTransform.scale
                        } else {
                            1f
                        }
                        onReadout(
                            when (activeMode) {
                                PipDragMode.MOVE -> moveReadout(
                                    (local.x - startTransform.x) / 2f,
                                    -(local.y - startTransform.y) / 2f,
                                )
                                PipDragMode.SCALE,
                                PipDragMode.SCALE_X,
                                PipDragMode.SCALE_Y,
                                -> scaleReadout(ratio)
                                PipDragMode.ROTATE -> rotationReadout(
                                    pipScreenRotation(local.rotation),
                                )
                            },
                        )
                        prevCentroid = centroid
                        prevSpan = span
                        prevAngle = angle
                        event.changes.forEach { it.consume() }
                    }
                    if (started) {
                        onGuides(null)
                        onReadout(null)
                        onEditEnd()
                    }
                    dragOrigin = null
                }
            },
        contentAlignment = androidx.compose.ui.Alignment.TopStart,
    ) {}
}

/** Wraps an angle difference into `-PI..PI`. */
private fun normalizeAngle(angle: Float): Float {
    var value = angle
    while (value > Math.PI) value -= (2.0 * Math.PI).toFloat()
    while (value < -Math.PI) value += (2.0 * Math.PI).toFloat()
    return value
}
