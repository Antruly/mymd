package com.mymd.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.mymd.app.ui.editor.HANDLE_VISUAL_DP
import com.mymd.app.ui.editor.OverlayHandle
import com.mymd.app.ui.editor.PictureRect
import com.mymd.app.ui.editor.handlePositions
import com.mymd.app.ui.editor.rotateAround
import com.mymd.app.ui.editor.toScreen

/**
 * Draws the dashed selection frame and the five handles (four corners plus
 * rotation) for any overlay. The positions come from
 * [com.mymd.app.ui.editor.handlePositions], the same list the hit test uses,
 * so what the user sees is exactly what they can grab (issue #35).
 *
 * [box] is normalised picture coordinates, [rotationDeg] rotates the frame in
 * screen space, and [densityPx] converts the dp handle metrics to pixels.
 */
fun DrawScope.drawOverlaySelection(
    picture: PictureRect,
    box: Rect,
    rotationDeg: Float,
    accent: Color,
    densityPx: Float,
    selectedHandle: OverlayHandle? = null,
    /** False for renderers (the ffmpeg mosaic path) that cannot rotate. */
    showRotation: Boolean = true,
) {
    if (picture.width <= 0f || picture.height <= 0f) return
    val pivot = toScreen(box.center.x, box.center.y, picture)
    val topLeft = toScreen(box.left, box.top, picture)
    val bottomRight = toScreen(box.right, box.bottom, picture)
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
    rotate(rotationDeg, pivot) {
        drawRect(
            color = accent,
            topLeft = topLeft,
            size = Size(
                (bottomRight.x - topLeft.x).coerceAtLeast(0f),
                (bottomRight.y - topLeft.y).coerceAtLeast(0f),
            ),
            style = Stroke(width = 2f, pathEffect = dash),
        )
    }
    val positions = handlePositions(picture, box, rotationDeg, densityPx)
    val rotateHandle = positions[4]
    if (showRotation) {
        val topCenter = rotateAround(
            toScreen(box.center.x, box.top, picture),
            pivot,
            rotationDeg,
        )
        drawLine(accent, topCenter, rotateHandle, strokeWidth = 2f)
    }
    val handleNames = listOf(
        OverlayHandle.TOP_LEFT,
        OverlayHandle.TOP_RIGHT,
        OverlayHandle.BOTTOM_RIGHT,
        OverlayHandle.BOTTOM_LEFT,
    )
    positions.take(4).forEachIndexed { index, point ->
        drawHandle(point, accent, densityPx, selectedHandle == handleNames[index])
    }
    if (showRotation) {
        drawHandle(rotateHandle, accent, densityPx, selectedHandle == OverlayHandle.ROTATION)
    }
}

/** One 24 dp handle: white disc, accent centre, optional selection ring. */
private fun DrawScope.drawHandle(
    center: Offset,
    accent: Color,
    densityPx: Float,
    selected: Boolean,
) {
    val radius = HANDLE_VISUAL_DP * densityPx / 2f
    drawCircle(Color.White, radius, center)
    drawCircle(accent, radius * 0.55f, center)
    if (selected) {
        drawCircle(
            color = accent,
            radius = radius + 2f * densityPx,
            center = center,
            style = Stroke(width = 2f * densityPx),
        )
    }
}
