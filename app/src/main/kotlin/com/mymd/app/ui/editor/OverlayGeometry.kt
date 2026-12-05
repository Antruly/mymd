package com.mymd.app.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.mymd.app.render.PictureViewport
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * One coordinate system for every overlay (text, sticker, mosaic box and PIP).
 *
 * Overlays are stored in **normalised picture coordinates** (`0..1` across the
 * decoded frame's width and height). On screen the picture is letterboxed or
 * pillarboxed inside the preview container, so normalised coordinates must be
 * mapped through [PictureRect] rather than the container's own size. The
 * exporter consumes the same normalised coordinates against the full frame,
 * which is why preview and export cannot drift as long as both sides convert
 * through these helpers (issue #35).
 *
 * Pure Kotlin plus Compose geometry types so every rule is covered by
 * `testDebugUnitTest`.
 */

/** Handle sizes in dp; multiplied by density at the call site. */
const val HANDLE_VISUAL_DP = 24f
const val HANDLE_HIT_DP = 48f
const val HANDLE_OUTSET_DP = 8f
const val ROTATE_OFFSET_DP = 28f
/** A body drag must travel this far before it starts changing the clip. */
const val BODY_DRAG_SLOP_DP = 10f
/** Smallest mosaic box edge, in dp. */
const val MIN_MOSAIC_BOX_DP = 24f

/** Letterboxed picture area inside a preview container, in container pixels. */
data class PictureRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val center: Offset get() = Offset(left + width / 2f, top + height / 2f)
    val size: Size get() = Size(width, height)

    fun contains(point: Offset): Boolean =
        point.x >= left && point.x <= right && point.y >= top && point.y <= bottom
}

/**
 * Fits a frame of [frameAspect] (`width / height`) inside [container] with
 * centred letterbox/pillarbox bars. A non-positive or non-finite aspect falls
 * back to the container's own aspect, so callers can pass "unknown" safely.
 */
fun pictureRect(container: Size, frameAspect: Float): PictureRect {
    if (container.width <= 0f || container.height <= 0f) {
        return PictureRect(0f, 0f, 0f, 0f)
    }
    val containerAspect = container.width / container.height
    val aspect = frameAspect.takeIf { it.isFinite() && it > 0f } ?: containerAspect
    val width: Float
    val height: Float
    if (aspect >= containerAspect) {
        // Wider than the container: full width, bars above and below.
        width = container.width
        height = width / aspect
    } else {
        // Taller than the container: full height, bars left and right.
        height = container.height
        width = height * aspect
    }
    return PictureRect(
        left = (container.width - width) / 2f,
        top = (container.height - height) / 2f,
        width = width,
        height = height,
    )
}

/**
 * Adapts the compositor's picture rectangle to the overlay coordinate system
 * (issue #49). [PictureViewport] is in GL surface pixels; after
 * [com.mymd.app.render.GlViewport.intoBox] it is in the same pixel space as
 * [toScreen] and this conversion is exact, so drawing and hit-testing use the
 * pixels the compositor actually rendered rather than a guess from the
 * container size.
 */
fun PictureViewport.toPictureRect(): PictureRect =
    PictureRect(left = left, top = top, width = width, height = height)

/** Normalised picture coordinates (`0..1`) to container pixels. */
fun toScreen(nx: Float, ny: Float, rect: PictureRect): Offset =
    Offset(rect.left + nx * rect.width, rect.top + ny * rect.height)

/** Container pixels back to normalised picture coordinates. */
fun toNormalized(offset: Offset, rect: PictureRect): Offset = Offset(
    if (rect.width != 0f) (offset.x - rect.left) / rect.width else 0f,
    if (rect.height != 0f) (offset.y - rect.top) / rect.height else 0f,
)

/** Wraps [degrees] into `-180..180`. */
fun normalizeDegrees(degrees: Float): Float =
    ((degrees + 180f) % 360f + 360f) % 360f - 180f

/** Rotates [point] around [pivot] by [degrees] in screen space (clockwise). */
fun rotateAround(point: Offset, pivot: Offset, degrees: Float): Offset {
    if (degrees == 0f) return point
    val radians = Math.toRadians(degrees.toDouble())
    val c = cos(radians).toFloat()
    val s = sin(radians).toFloat()
    val dx = point.x - pivot.x
    val dy = point.y - pivot.y
    return Offset(pivot.x + dx * c - dy * s, pivot.y + dx * s + dy * c)
}

/** The five selectable handles, in draw/hit order. */
enum class OverlayHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    ROTATION,
}

/** Where a pointer-down landed. */
sealed interface OverlayHit {
    data class Handle(val handle: OverlayHandle) : OverlayHit

    data object Body : OverlayHit

    data object None : OverlayHit
}

/**
 * Screen positions of the four corner handles followed by the rotation handle.
 *
 * [box] is the overlay's unrotated bounds in normalised picture coordinates;
 * [rotationDeg] rotates the whole box about its centre in screen space. Corner
 * handles sit [HANDLE_OUTSET_DP] outside the corners and the rotation handle
 * sits [ROTATE_OFFSET_DP] above the top edge centre (both scaled by
 * [densityPx] = dp-to-px factor). Callers draw and hit-test with this list so
 * the two can never disagree.
 */
fun handlePositions(
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
    densityPx: Float = 1f,
): List<Offset> {
    val outset = HANDLE_OUTSET_DP * densityPx
    val rotateOffset = ROTATE_OFFSET_DP * densityPx
    val topLeft = toScreen(box.left, box.top, rect)
    val topRight = toScreen(box.right, box.top, rect)
    val bottomRight = toScreen(box.right, box.bottom, rect)
    val bottomLeft = toScreen(box.left, box.bottom, rect)
    val pivot = toScreen(box.center.x, box.center.y, rect)
    val corners = listOf(
        topLeft - Offset(outset, outset),
        topRight + Offset(outset, -outset),
        bottomRight + Offset(outset, outset),
        bottomLeft + Offset(-outset, outset),
    ).map { rotateAround(it, pivot, rotationDeg) }
    val rotateHandle = rotateAround(
        Offset(pivot.x, topLeft.y - rotateOffset),
        pivot,
        rotationDeg,
    )
    return corners + rotateHandle
}

/** Screen-space unrotated corners, used by resize/containment checks. */
fun boxCorners(rect: PictureRect, box: Rect): List<Offset> = listOf(
    toScreen(box.left, box.top, rect),
    toScreen(box.right, box.top, rect),
    toScreen(box.right, box.bottom, rect),
    toScreen(box.left, box.bottom, rect),
)

/**
 * Hit-tests a pointer against a rotated overlay box.
 *
 * Order is rotation handle first, then the **nearest** corner within the 48 dp
 * hit diameter, then the body. Taking the lying-overlap order (as the old
 * `corners.any { ... }` did) made small boxes pick the wrong corner; the
 * nearest-wins rule keeps every handle reachable.
 */
fun hitTest(
    point: Offset,
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
    densityPx: Float = 1f,
): OverlayHit {
    if (rect.width <= 0f || rect.height <= 0f) return OverlayHit.None
    val positions = handlePositions(rect, box, rotationDeg, densityPx)
    val hitRadius = HANDLE_HIT_DP * densityPx / 2f
    val rotateHandle = positions[4]
    if (distance(point, rotateHandle) <= hitRadius) {
        return OverlayHit.Handle(OverlayHandle.ROTATION)
    }
    val cornerHandles = listOf(
        OverlayHandle.TOP_LEFT,
        OverlayHandle.TOP_RIGHT,
        OverlayHandle.BOTTOM_RIGHT,
        OverlayHandle.BOTTOM_LEFT,
    )
    val nearest = positions.take(4).indices.minByOrNull { distance(point, positions[it]) }
    if (nearest != null && distance(point, positions[nearest]) <= hitRadius) {
        return OverlayHit.Handle(cornerHandles[nearest])
    }
    val pivot = toScreen(box.center.x, box.center.y, rect)
    return if (boxContains(point, rect, box, rotationDeg)) OverlayHit.Body else OverlayHit.None
}

/** True when [point] (container pixels) lies inside the rotated [box]. */
fun boxContains(
    point: Offset,
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
): Boolean {
    if (rect.width <= 0f || rect.height <= 0f) return false
    val pivot = toScreen(box.center.x, box.center.y, rect)
    val local = rotateAround(point, pivot, -rotationDeg)
    val corners = boxCorners(rect, box)
    return local.x >= corners[0].x && local.x <= corners[2].x &&
        local.y >= corners[0].y && local.y <= corners[2].y
}

private fun distance(a: Offset, b: Offset): Float =
    hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()

/**
 * Resizes [box] by dragging [corner] to [pointer], keeping the opposite corner
 * fixed on screen. Works for rotated boxes: the drag vector is projected onto
 * the box's own axes and the new centre is rebuilt from the anchor, so a
 * rotated box grows along its rotated edges rather than skewing.
 *
 * Sizes are clamped to [minWidthPx]/[minHeightPx]. The result may extend past
 * the picture; callers clamp it to their own bounds if they need to.
 */
fun resizeBox(
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
    corner: OverlayHandle,
    pointer: Offset,
    minWidthPx: Float = 0f,
    minHeightPx: Float = 0f,
): Rect {
    val (anchorIndex, signX, signY) = when (corner) {
        OverlayHandle.TOP_LEFT -> Triple(2, -1f, -1f)
        OverlayHandle.TOP_RIGHT -> Triple(3, 1f, -1f)
        OverlayHandle.BOTTOM_RIGHT -> Triple(0, 1f, 1f)
        OverlayHandle.BOTTOM_LEFT -> Triple(1, -1f, 1f)
        OverlayHandle.ROTATION -> Triple(0, 1f, 1f)
    }
    val pivot = toScreen(box.center.x, box.center.y, rect)
    val corners = boxCorners(rect, box).map { rotateAround(it, pivot, rotationDeg) }
    val anchor = corners[anchorIndex]
    val radians = Math.toRadians(rotationDeg.toDouble())
    val ux = Offset(cos(radians).toFloat(), sin(radians).toFloat())
    val uy = Offset(-sin(radians).toFloat(), cos(radians).toFloat())
    val dx = pointer.x - anchor.x
    val dy = pointer.y - anchor.y
    val width = abs(dx * ux.x + dy * ux.y)
        .coerceAtLeast(minWidthPx.coerceAtLeast(1f))
    val height = abs(dx * uy.x + dy * uy.y)
        .coerceAtLeast(minHeightPx.coerceAtLeast(1f))
    val center = anchor + ux * (signX * width / 2f) + uy * (signY * height / 2f)
    val left = if (rect.width != 0f) (center.x - width / 2f - rect.left) / rect.width else 0f
    val top = if (rect.height != 0f) (center.y - height / 2f - rect.top) / rect.height else 0f
    val normalizedWidth = if (rect.width != 0f) width / rect.width else 0f
    val normalizedHeight = if (rect.height != 0f) height / rect.height else 0f
    return Rect(left, top, left + normalizedWidth, top + normalizedHeight)
}

/** Smallest box edge in normalised units for a picture [rect]. */
fun minNormalizedEdge(rect: PictureRect, minPx: Float): Pair<Float, Float> = Pair(
    if (rect.width != 0f) minPx / rect.width else 1f,
    if (rect.height != 0f) minPx / rect.height else 1f,
)
