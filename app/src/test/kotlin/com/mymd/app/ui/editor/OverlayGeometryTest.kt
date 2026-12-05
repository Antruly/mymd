package com.mymd.app.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.mymd.app.render.GlGeometry
import com.mymd.app.render.GlViewport
import com.mymd.app.render.PictureViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Issue #35: one picture-rect coordinate system for preview, hit-testing and
 * export. These tests pin the letterbox mapping, the 0..1 round trip, the
 * rotation-aware handle positions and the nearest-corner hit rule.
 */
class OverlayGeometryTest {

    private val eps = 1e-3f

    @Test
    fun wideFrameInSquareContainerLetterboxesWithTopAndBottomBars() {
        val rect = pictureRect(Size(1000f, 1000f), 16f / 9f)
        assertEquals(0f, rect.left, eps)
        assertEquals(1000f, rect.width, eps)
        assertEquals(562.5f, rect.height, eps)
        assertEquals((1000f - 562.5f) / 2f, rect.top, eps)
        assertEquals(rect.top + rect.height, rect.bottom, eps)
        // 0..1 of the picture, not of the container.
        assertOffset(Offset(500f, 500f), toScreen(0.5f, 0.5f, rect))
        assertOffset(Offset(0f, rect.top), toScreen(0f, 0f, rect))
        assertOffset(Offset(1000f, rect.bottom), toScreen(1f, 1f, rect))
        assertTrue(rect.contains(Offset(500f, 500f)))
        assertFalse(rect.contains(Offset(500f, 10f)))
    }

    @Test
    fun tallFrameInWideContainerPillarboxesWithSideBars() {
        val rect = pictureRect(Size(2000f, 1000f), 9f / 16f)
        assertEquals(0f, rect.top, eps)
        assertEquals(1000f, rect.height, eps)
        assertEquals(562.5f, rect.width, eps)
        assertEquals((2000f - 562.5f) / 2f, rect.left, eps)
        assertOffset(Offset(rect.left, 0f), toScreen(0f, 0f, rect))
        assertOffset(Offset(rect.right, 1000f), toScreen(1f, 1f, rect))
        assertFalse(rect.contains(Offset(10f, 500f)))
    }

    @Test
    fun matchingAspectUsesTheWholeContainer() {
        val rect = pictureRect(Size(1920f, 1080f), 16f / 9f)
        assertEquals(0f, rect.left, eps)
        assertEquals(0f, rect.top, eps)
        assertEquals(1920f, rect.width, eps)
        assertEquals(1080f, rect.height, eps)
    }

    @Test
    fun screenAndNormalizedRoundTripWithinTolerance() {
        val rects = listOf(
            pictureRect(Size(1000f, 1000f), 16f / 9f),
            pictureRect(Size(2000f, 1000f), 9f / 16f),
            pictureRect(Size(1920f, 1080f), 16f / 9f),
        )
        val points = listOf(
            Offset(0f, 0f),
            Offset(1f, 1f),
            Offset(0.25f, 0.75f),
            Offset(0.9f, 0.1f),
        )
        rects.forEach { rect ->
            points.forEach { point ->
                val screen = toScreen(point.x, point.y, rect)
                assertOffset(point, toNormalized(screen, rect))
            }
        }
    }

    @Test
    fun ninetyDegreeRotationSwapsCornerHandles() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        val plain = handlePositions(rect, box, 0f, densityPx = 1f)
        val rotated = handlePositions(rect, box, 90f, densityPx = 1f)
        fun at(list: List<OverlayHandlePoint>, handle: OverlayHandle) =
            list.first { it.handle == handle }.point

        // Top-left rotates onto top-right, top-right onto bottom-right, etc.
        assertOffset(at(plain, OverlayHandle.TOP_RIGHT), at(rotated, OverlayHandle.TOP_LEFT))
        assertOffset(at(plain, OverlayHandle.BOTTOM_RIGHT), at(rotated, OverlayHandle.TOP_RIGHT))
        assertOffset(at(plain, OverlayHandle.BOTTOM_LEFT), at(rotated, OverlayHandle.BOTTOM_RIGHT))
        assertOffset(at(plain, OverlayHandle.TOP_LEFT), at(rotated, OverlayHandle.BOTTOM_LEFT))
        // Rotation handle moves from above the box to its right side.
        assertOffset(Offset(778f, 500f), at(rotated, OverlayHandle.ROTATION))
        // The four corners stay 6 dp outside the box (20 dp visual diameter).
        val corner = at(rotated, OverlayHandle.TOP_LEFT)
        assertEquals(756f, corner.x, eps)
        assertEquals(244f, corner.y, eps)
    }

    @Test
    fun eightHandlesSitOnCornersAndEdgeMidpoints() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        val all = handlePositions(rect, box, 0f, 1f, OverlayHandle.ALL)
        assertEquals(9, all.size)
        fun at(handle: OverlayHandle) = all.first { it.handle == handle }.point
        assertOffset(Offset(244f, 244f), at(OverlayHandle.TOP_LEFT))
        assertOffset(Offset(756f, 244f), at(OverlayHandle.TOP_RIGHT))
        assertOffset(Offset(756f, 756f), at(OverlayHandle.BOTTOM_RIGHT))
        assertOffset(Offset(244f, 756f), at(OverlayHandle.BOTTOM_LEFT))
        assertOffset(Offset(500f, 244f), at(OverlayHandle.TOP))
        assertOffset(Offset(756f, 500f), at(OverlayHandle.RIGHT))
        assertOffset(Offset(500f, 756f), at(OverlayHandle.BOTTOM))
        assertOffset(Offset(244f, 500f), at(OverlayHandle.LEFT))
        assertOffset(Offset(500f, 222f), at(OverlayHandle.ROTATION))
    }

    @Test
    fun cornersOnlySetHasNoEdgeHandles() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        val positions = handlePositions(rect, box, 0f, 1f, OverlayHandle.CORNERS_AND_ROTATION)
        assertEquals(5, positions.size)
        assertTrue(positions.none { it.handle.isEdge })
    }

    @Test
    fun nearestCornerWinsWhenHandlesOverlap() {
        // A 24 dp box: the nine 32 dp hit circles overlap heavily. A tap on
        // the bottom-right corner must resolve to bottom-right, not the first
        // corner in the list or a nearby edge midpoint.
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.4f, 0.4f, 0.5f, 0.5f)
        val positions = handlePositions(rect, box, 0f, 1f, OverlayHandle.ALL)
        listOf(
            OverlayHandle.TOP_LEFT,
            OverlayHandle.TOP_RIGHT,
            OverlayHandle.BOTTOM_RIGHT,
            OverlayHandle.BOTTOM_LEFT,
        ).forEach { handle ->
            val point = positions.first { it.handle == handle }.point
            repeat(10) {
                val hit = hitTest(point, rect, box, 0f, 1f, OverlayHandle.ALL)
                assertEquals(OverlayHit.Handle(handle), hit)
            }
        }
    }

    @Test
    fun edgeHandleWinsOverBodyAndIsNeverAHandleInCornersOnlyMode() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.3f, 0.3f, 0.7f, 0.7f)
        val right = handlePositions(rect, box, 0f, 1f, OverlayHandle.ALL)
            .first { it.handle == OverlayHandle.RIGHT }.point
        assertEquals(
            OverlayHit.Handle(OverlayHandle.RIGHT),
            hitTest(right, rect, box, 0f, 1f, OverlayHandle.ALL),
        )
        // Text gets corners only, so on the body's right edge the same area
        // falls back to the body instead of starting an edge resize.
        assertEquals(
            OverlayHit.Body,
            hitTest(Offset(700f, 500f), rect, box, 0f, 1f, OverlayHandle.CORNERS_AND_ROTATION),
        )
    }

    @Test
    fun cornerTakesPriorityOverAnEdgeWithinItsRadius() {
        // 40x200 box: the mid-right and bottom-right hit circles overlap.
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.45f, 0.3f, 0.5f, 0.5f)
        val corner = handlePositions(rect, box, 0f, 1f, OverlayHandle.ALL)
            .first { it.handle == OverlayHandle.BOTTOM_RIGHT }.point
        val hit = hitTest(corner, rect, box, 0f, 1f, OverlayHandle.ALL)
        assertEquals(OverlayHit.Handle(OverlayHandle.BOTTOM_RIGHT), hit)
    }

    @Test
    fun rotationHandleWinsOverCornersAndTapsInsideTheBoxSelectTheBody() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        val handles = handlePositions(rect, box, 0f, 1f)
        val rotatePoint = handles.first { it.handle == OverlayHandle.ROTATION }.point
        assertEquals(
            OverlayHit.Handle(OverlayHandle.ROTATION),
            hitTest(rotatePoint, rect, box, 0f, 1f),
        )
        // Inside the body but far from every handle.
        assertEquals(OverlayHit.Body, hitTest(Offset(500f, 500f), rect, box, 0f, 1f))
        assertEquals(OverlayHit.None, hitTest(Offset(10f, 10f), rect, box, 0f, 1f))
    }

    @Test
    fun rotatedBoxHitTestFollowsTheRotation() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.4f, 0.75f, 0.6f) // 500 x 200 centred
        // 45 degrees: the old axis-aligned body test would say outside at
        // (500, 370) because it sits above the unrotated top edge; the
        // rotated rectangle still covers it.
        assertEquals(
            OverlayHit.Body,
            hitTest(Offset(500f, 370f), rect, box, 45f, 1f),
        )
    }

    @Test
    fun cornerResizeKeepsTheOppositeCornerFixed() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.2f, 0.2f, 0.6f, 0.6f)
        val before = boxCorners(rect, box)
        val after = resizeBox(
            rect = rect,
            box = box,
            rotationDeg = 0f,
            corner = OverlayHandle.BOTTOM_RIGHT,
            pointer = Offset(800f, 900f),
            minWidthPx = 24f,
            minHeightPx = 24f,
        )
        val corners = boxCorners(rect, after)
        assertOffset(before[0], corners[0])
        assertOffset(Offset(800f, 900f), corners[2])
    }

    @Test
    fun rotatedCornerResizeKeepsTheAnchorFixed() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.25f, 0.25f, 0.75f, 0.75f)
        val rotation = 45f
        val pivot = toScreen(box.center.x, box.center.y, rect)
        val anchor = rotateAround(boxCorners(rect, box)[0], pivot, rotation)
        val after = resizeBox(
            rect = rect,
            box = box,
            rotationDeg = rotation,
            corner = OverlayHandle.BOTTOM_RIGHT,
            pointer = Offset(780f, 760f),
        )
        val newPivot = toScreen(after.center.x, after.center.y, rect)
        val newAnchor = rotateAround(boxCorners(rect, after)[0], newPivot, rotation)
        assertOffset(anchor, newAnchor)
        // The dragged corner lands on the pointer.
        val dragged = rotateAround(boxCorners(rect, after)[2], newPivot, rotation)
        assertOffset(Offset(780f, 760f), dragged)
    }

    @Test
    fun minimumSizeIsHonoured() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.4f, 0.4f, 0.6f, 0.6f)
        val after = resizeBox(
            rect = rect,
            box = box,
            rotationDeg = 0f,
            corner = OverlayHandle.BOTTOM_RIGHT,
            pointer = Offset(400f, 400f),
            minWidthPx = 24f,
            minHeightPx = 24f,
        )
        assertEquals(24f, after.width * rect.width, eps)
        assertEquals(24f, after.height * rect.height, eps)
    }

    @Test
    fun edgeResizeChangesOneAxisAndKeepsTheOppositeEdgeFixed() {
        val rect = PictureRect(0f, 0f, 1000f, 1000f)
        val box = Rect(0.2f, 0.2f, 0.6f, 0.6f)
        // Drag the right midpoint out to x = 900: width becomes 700, the
        // left edge stays at 200 and the height is untouched.
        val after = resizeBox(
            rect = rect,
            box = box,
            rotationDeg = 0f,
            corner = OverlayHandle.RIGHT,
            pointer = Offset(900f, 400f),
        )
        assertEquals(200f, after.left * rect.width, eps)
        assertEquals(900f, after.right * rect.width, eps)
        assertEquals(200f, after.top * rect.height, eps)
        assertEquals(600f, after.bottom * rect.height, eps)

        // The top midpoint drags the top edge only.
        val top = resizeBox(
            rect = rect,
            box = box,
            rotationDeg = 0f,
            corner = OverlayHandle.TOP,
            pointer = Offset(400f, 100f),
        )
        assertEquals(200f, top.left * rect.width, eps)
        assertEquals(600f, top.right * rect.width, eps)
        assertEquals(100f, top.top * rect.height, eps)
        assertEquals(600f, top.bottom * rect.height, eps)
    }

    @Test
    fun snapAxisChoosesCentreThenEdgeAndLabelsIt() {
        val centre = snapAxisToFrame(value = 502f, halfExtent = 100f, extent = 1000f, thresholdPx = 8f)
        assertEquals(SnapAxisLabel.CENTER, centre?.label)
        assertEquals(500f, centre?.axis?.value ?: 0f, eps)
        assertEquals(0.5f, centre?.axis?.guide ?: 0f, eps)

        val edge = snapAxisToFrame(value = 105f, halfExtent = 100f, extent = 1000f, thresholdPx = 8f)
        assertEquals(SnapAxisLabel.EDGE, edge?.label)
        assertEquals(100f, edge?.axis?.value ?: 0f, eps)
        assertEquals(0f, edge?.axis?.guide ?: -1f, eps)

        // Beyond the threshold nothing snaps.
        assertTrue(snapAxisToFrame(140f, 100f, 1000f, 8f) == null)
    }

    @Test
    fun glPictureViewportRoundTripsThroughOverlayCoordinates() {
        // A 9:16 project rendered into a 1080x2400 preview surface: the
        // compositor letterboxes it, and the overlay must use that exact rect
        // (issue #49), not the container's aspect fit of the frame.
        val viewport = PictureViewport.fit(
            viewportWidth = 1080,
            viewportHeight = 2400,
            contentWidth = 1080,
            contentHeight = 1920,
        )
        val rect = viewport.toPictureRect()
        assertEquals(0f, rect.left, eps)
        assertEquals((2400f - 1920f) / 2f, rect.top, eps)
        assertEquals(1080f, rect.width, eps)
        assertEquals(1920f, rect.height, eps)

        val points = listOf(
            Offset(0f, 0f),
            Offset(1f, 1f),
            Offset(0.25f, 0.75f),
            Offset(0.9f, 0.1f),
        )
        points.forEach { point ->
            assertOffset(point, toNormalized(toScreen(point.x, point.y, rect), rect))
        }
        // Normalised corners land on the picture edges the compositor drew.
        assertOffset(Offset(0f, 240f), toScreen(0f, 0f, rect))
        assertOffset(Offset(1080f, 2160f), toScreen(1f, 1f, rect))

        // The same rect survives a surface/overlay pixel mismatch (a rotation
        // in flight): scaling into the overlay box keeps the mapping closed.
        val scaled = GlViewport.intoBox(
            GlGeometry(1080, 2400, viewport),
            boxWidth = 540f,
            boxHeight = 1200f,
        ).toPictureRect()
        assertEquals(0f, scaled.left, eps)
        assertEquals(120f, scaled.top, eps)
        assertEquals(540f, scaled.width, eps)
        assertEquals(960f, scaled.height, eps)
        points.forEach { point ->
            assertOffset(point, toNormalized(toScreen(point.x, point.y, scaled), scaled))
        }
    }

    private fun assertOffset(expected: Offset, actual: Offset) {
        assertTrue(
            "expected $expected but was $actual",
            abs(expected.x - actual.x) <= eps && abs(expected.y - actual.y) <= eps,
        )
    }
}
