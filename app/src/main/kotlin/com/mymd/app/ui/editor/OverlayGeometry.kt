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
const val HANDLE_VISUAL_DP = 20f
const val HANDLE_HIT_RADIUS_DP = 32f
const val HANDLE_OUTSET_DP = 6f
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

/** The nine selectable handles, in draw/hit order. */
enum class OverlayHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    ROTATION,
    TOP,
    RIGHT,
    BOTTOM,
    LEFT,
    ;

    /** True for the four proportional-scale corners. */
    val isCorner: Boolean
        get() = this == TOP_LEFT || this == TOP_RIGHT ||
            this == BOTTOM_RIGHT || this == BOTTOM_LEFT

    /** True for the four single-axis edge midpoints (issue #69). */
    val isEdge: Boolean
        get() = this == TOP || this == RIGHT || this == BOTTOM || this == LEFT

    companion object {
        /** Corners only: text overlays and the mosaic rect. */
        val CORNERS_AND_ROTATION: Set<OverlayHandle> =
            setOf(TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT, ROTATION)

        /** Corners, edge midpoints and rotation: picture-in-picture. */
        val ALL: Set<OverlayHandle> =
            CORNERS_AND_ROTATION + setOf(TOP, RIGHT, BOTTOM, LEFT)
    }
}

/** Where a pointer-down landed. */
sealed interface OverlayHit {
    data class Handle(val handle: OverlayHandle) : OverlayHit

    data object Body : OverlayHit

    data object None : OverlayHit
}

/** One drawn handle: which handle it is and where its centre sits. */
data class OverlayHandlePoint(
    val handle: OverlayHandle,
    val point: Offset,
)

/**
 * Screen positions of the requested handles.
 *
 * [box] is the overlay's unrotated bounds in normalised picture coordinates;
 * [rotationDeg] rotates the whole box about its centre in screen space. Corner
 * handles sit [HANDLE_OUTSET_DP] outside the corners, edge handles sit the
 * same distance outside each edge midpoint, and the rotation handle sits
 * [ROTATE_OFFSET_DP] above the top edge centre (all scaled by [densityPx] =
 * dp-to-px factor). [handles] selects the visible set: callers draw and
 * hit-test with this list so the two can never disagree.
 */
fun handlePositions(
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
    densityPx: Float = 1f,
    handles: Set<OverlayHandle> = OverlayHandle.CORNERS_AND_ROTATION,
): List<OverlayHandlePoint> {
    if (handles.isEmpty()) return emptyList()
    val outset = HANDLE_OUTSET_DP * densityPx
    val rotateOffset = ROTATE_OFFSET_DP * densityPx
    val topLeft = toScreen(box.left, box.top, rect)
    val topRight = toScreen(box.right, box.top, rect)
    val bottomRight = toScreen(box.right, box.bottom, rect)
    val bottomLeft = toScreen(box.left, box.bottom, rect)
    val topCentre = toScreen(box.center.x, box.top, rect)
    val rightCentre = toScreen(box.right, box.center.y, rect)
    val bottomCentre = toScreen(box.center.x, box.bottom, rect)
    val leftCentre = toScreen(box.left, box.center.y, rect)
    val pivot = toScreen(box.center.x, box.center.y, rect)
    val placed = listOf(
        OverlayHandle.TOP_LEFT to topLeft - Offset(outset, outset),
        OverlayHandle.TOP_RIGHT to topRight + Offset(outset, -outset),
        OverlayHandle.BOTTOM_RIGHT to bottomRight + Offset(outset, outset),
        OverlayHandle.BOTTOM_LEFT to bottomLeft + Offset(-outset, outset),
        OverlayHandle.ROTATION to Offset(topCentre.x, topCentre.y - rotateOffset),
        OverlayHandle.TOP to topCentre - Offset(0f, outset),
        OverlayHandle.RIGHT to rightCentre + Offset(outset, 0f),
        OverlayHandle.BOTTOM to bottomCentre + Offset(0f, outset),
        OverlayHandle.LEFT to leftCentre - Offset(outset, 0f),
    )
    return placed
        .filter { it.first in handles }
        .map { (handle, point) ->
            OverlayHandlePoint(handle, rotateAround(point, pivot, rotationDeg))
        }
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
 * Order is rotation first, then the **nearest corner**, then the nearest edge
 * midpoint, then the body. A corner always wins over an edge when both are
 * within the [HANDLE_HIT_RADIUS_DP] radius: on a small box the nine hit
 * circles overlap heavily, and the user tapping a corner means the corner.
 * Nearest-wins inside a class keeps every handle reachable. A tap inside a
 * handle never reports [OverlayHit.Body], so it can never start a body drag.
 */
fun hitTest(
    point: Offset,
    rect: PictureRect,
    box: Rect,
    rotationDeg: Float,
    densityPx: Float = 1f,
    handles: Set<OverlayHandle> = OverlayHandle.CORNERS_AND_ROTATION,
): OverlayHit {
    if (rect.width <= 0f || rect.height <= 0f) return OverlayHit.None
    val positions = handlePositions(rect, box, rotationDeg, densityPx, handles)
    val hitRadius = HANDLE_HIT_RADIUS_DP * densityPx
    fun nearest(targets: List<OverlayHandlePoint>): OverlayHandle? =
        targets
            .filter { distance(point, it.point) <= hitRadius }
            .minByOrNull { distance(point, it.point) }
            ?.handle
    nearest(positions.filter { it.handle == OverlayHandle.ROTATION })?.let {
        return OverlayHit.Handle(it)
    }
    nearest(positions.filter { it.handle.isCorner })?.let { return OverlayHit.Handle(it) }
    nearest(positions.filter { it.handle.isEdge })?.let { return OverlayHit.Handle(it) }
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
 * Resizes [box] by dragging [corner] to [pointer], keeping the opposite
 * corner (or edge) fixed on screen. Works for rotated boxes: the drag vector is
 * projected onto the box's own axes and the new centre is rebuilt from the
 * anchor, so a rotated box grows along its rotated edges rather than skewing.
 *
 * A corner scales both axes proportionally; an edge midpoint ([TOP], [RIGHT],
 * [BOTTOM], [LEFT]) changes only its own axis and keeps the other one fixed
 * (issue #69). Sizes are clamped to [minWidthPx]/[minHeightPx]. The result may
 * extend past the picture; callers clamp it to their own bounds if they need
 * to.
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
    val pivot = toScreen(box.center.x, box.center.y, rect)
    val corners = boxCorners(rect, box).map { rotateAround(it, pivot, rotationDeg) }
    val radians = Math.toRadians(rotationDeg.toDouble())
    val ux = Offset(cos(radians).toFloat(), sin(radians).toFloat())
    val uy = Offset(-sin(radians).toFloat(), cos(radians).toFloat())
    val originalWidth = (box.width * rect.width).coerceAtLeast(1f)
    val originalHeight = (box.height * rect.height).coerceAtLeast(1f)
    val widthFloor = minWidthPx.coerceAtLeast(1f)
    val heightFloor = minHeightPx.coerceAtLeast(1f)

    // Screen-space anchor, drag axis and which way the box grows from it.
    val anchor: Offset
    val axis: Offset
    val sign: Offset
    val keepsWidth: Boolean
    val keepsHeight: Boolean
    when (corner) {
        OverlayHandle.TOP_LEFT -> {
            anchor = corners[2]; axis = ux; sign = Offset(-1f, -1f)
            keepsWidth = false; keepsHeight = false
        }
        OverlayHandle.TOP_RIGHT -> {
            anchor = corners[3]; axis = ux; sign = Offset(1f, -1f)
            keepsWidth = false; keepsHeight = false
        }
        OverlayHandle.BOTTOM_RIGHT -> {
            anchor = corners[0]; axis = ux; sign = Offset(1f, 1f)
            keepsWidth = false; keepsHeight = false
        }
        OverlayHandle.BOTTOM_LEFT -> {
            anchor = corners[1]; axis = ux; sign = Offset(-1f, 1f)
            keepsWidth = false; keepsHeight = false
        }
        OverlayHandle.TOP -> {
            anchor = bottomCentre(corners); axis = uy; sign = Offset(0f, -1f)
            keepsWidth = true; keepsHeight = false
        }
        OverlayHandle.RIGHT -> {
            anchor = leftCentre(corners); axis = ux; sign = Offset(1f, 0f)
            keepsWidth = false; keepsHeight = true
        }
        OverlayHandle.BOTTOM -> {
            anchor = topCentre(corners); axis = uy; sign = Offset(0f, 1f)
            keepsWidth = true; keepsHeight = false
        }
        OverlayHandle.LEFT -> {
            anchor = rightCentre(corners); axis = ux; sign = Offset(-1f, 0f)
            keepsWidth = false; keepsHeight = true
        }
        OverlayHandle.ROTATION -> {
            anchor = corners[0]; axis = ux; sign = Offset(1f, 1f)
            keepsWidth = false; keepsHeight = false
        }
    }
    val dx = pointer.x - anchor.x
    val dy = pointer.y - anchor.y
    val width = if (keepsWidth) {
        originalWidth
    } else {
        abs(dx * axis.x + dy * axis.y).coerceAtLeast(widthFloor)
    }
    val height = if (keepsHeight) {
        originalHeight
    } else {
        abs(dx * uy.x + dy * uy.y).coerceAtLeast(heightFloor)
    }
    val center = anchor + ux * (sign.x * width / 2f) + uy * (sign.y * height / 2f)
    val left = if (rect.width != 0f) (center.x - width / 2f - rect.left) / rect.width else 0f
    val top = if (rect.height != 0f) (center.y - height / 2f - rect.top) / rect.height else 0f
    val normalizedWidth = if (rect.width != 0f) width / rect.width else 0f
    val normalizedHeight = if (rect.height != 0f) height / rect.height else 0f
    return Rect(left, top, left + normalizedWidth, top + normalizedHeight)
}

private fun topCentre(corners: List<Offset>): Offset = (corners[0] + corners[1]) / 2f

private fun rightCentre(corners: List<Offset>): Offset = (corners[1] + corners[2]) / 2f

private fun bottomCentre(corners: List<Offset>): Offset = (corners[2] + corners[3]) / 2f

private fun leftCentre(corners: List<Offset>): Offset = (corners[3] + corners[0]) / 2f

/**
 * One axis of a snap result: the snapped value and where the guide line sits
 * as a fraction of the frame (0 = start edge, 0.5 = centre, 1 = end edge).
 */
data class AxisSnap(val value: Float, val guide: Float)

/** Which frame reference a snap hit, for the guide's label. */
enum class SnapAxisLabel(val text: String) {
    EDGE("边缘"),
    CENTER("中心"),
}

/** [AxisSnap] plus what it landed on. */
data class FrameSnap(val axis: AxisSnap, val label: SnapAxisLabel)

/**
 * Snaps [value] (a box centre along one axis, in pixels) to the frame's centre
 * line or to the margins that align the box edges with the frame edges, each
 * within [thresholdPx]. The centre wins a tie against an edge, matching the
 * PIP rule. Returns null when nothing is close enough.
 */
fun snapAxisToFrame(
    value: Float,
    halfExtent: Float,
    extent: Float,
    thresholdPx: Float,
): FrameSnap? {
    if (extent <= 0f) return null
    val targets = listOf(
        FrameSnap(AxisSnap(extent / 2f, 0.5f), SnapAxisLabel.CENTER),
        FrameSnap(AxisSnap(halfExtent, 0f), SnapAxisLabel.EDGE),
        FrameSnap(AxisSnap(extent - halfExtent, 1f), SnapAxisLabel.EDGE),
    )
    val nearest = targets.minByOrNull { abs(it.axis.value - value) } ?: return null
    return if (abs(nearest.axis.value - value) <= thresholdPx) nearest else null
}

/** Smallest box edge in normalised units for a picture [rect]. */
fun minNormalizedEdge(rect: PictureRect, minPx: Float): Pair<Float, Float> = Pair(
    if (rect.width != 0f) minPx / rect.width else 1f,
    if (rect.height != 0f) minPx / rect.height else 1f,
)
