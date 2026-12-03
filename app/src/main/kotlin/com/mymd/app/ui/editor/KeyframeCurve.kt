package com.mymd.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mymd.app.model.Clip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.endMs
import com.mymd.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Curve panel of one animated property (EDITOR-SPEC §8.3): time on x, value on
 * y, a polyline through the keys, 64 dp tall, with draggable control points.
 * Only easing presets exist — no free bezier handles.
 *
 * Coordinates are clip-local: the panel spans `0..(outMs - inMs)` in source
 * time, which is also the keyframe domain, so a 2× clip's keys spread across
 * the full width the same way they do on the strip scaled by speed.
 */
@Composable
fun KeyframeCurve(
    clip: Clip,
    property: String,
    playheadMs: Long,
    selectedMs: Long?,
    onKeyframeDrag: (fromMs: Long, toMs: Long, value: Float) -> Unit,
    onKeyframeTap: (Long) -> Unit = {},
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
    heightDp: Int = 64,
) {
    val density = LocalDensity.current.density
    val span = KeyframeEval.clipSpanMs(clip).coerceAtLeast(1L)
    val (minValue, maxValue) = KeyframeEval.valueRange(property)
    val keys = clip.keyframes
        .filter { it.property == property }
        .sortedBy { it.atMs }
    val selectedState by rememberUpdatedState(selectedMs)
    val latestDrag by rememberUpdatedState(onKeyframeDrag)
    val latestTap by rememberUpdatedState(onKeyframeTap)
    val latestStart by rememberUpdatedState(onEditStart)
    val latestEnd by rememberUpdatedState(onEditEnd)

    fun valueY(value: Float, heightPx: Float): Float {
        val t = ((value - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
        // Inset by the grab radius so end points stay reachable.
        val pad = 8f * density
        return heightPx - pad - t * (heightPx - pad * 2f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.SurfaceHi.copy(alpha = 0.55f))
            .pointerInput(clip.id, property) {
                var dragging: Long? = null
                var started = false
                detectDragGestures(
                    onDragStart = { offset ->
                        val key = nearestKey(
                            keys, offset.x, span, size.width.toFloat(), 24f * density,
                        )
                        dragging = key
                    },
                    onDragEnd = {
                        if (started) latestEnd()
                        dragging = null
                        started = false
                    },
                    onDragCancel = {
                        if (started) latestEnd()
                        dragging = null
                        started = false
                    },
                ) { change, _ ->
                    val from = dragging ?: return@detectDragGestures
                    if (!started) {
                        started = true
                        latestStart()
                    }
                    change.consume()
                    val toMs = KeyframeEval.snapKeyframeMs(
                        ((change.position.x / size.width.toFloat()) * span).roundToLong(),
                    ).coerceIn(0L, span)
                    val t = ((size.height - 8f * density - change.position.y) /
                        (size.height - 16f * density)).coerceIn(0f, 1f)
                    val value = KeyframeEval.clampValue(
                        property,
                        minValue + t * (maxValue - minValue),
                    )
                    // Successive frames move the key from wherever it just
                    // landed, so the project always holds one key.
                    latestDrag(from, toMs, value)
                    dragging = toMs
                }
            }
            .pointerInput(clip.id, property, keys) {
                detectTapGestures { offset ->
                    val key = nearestKey(
                        keys, offset.x, span, size.width.toFloat(), 16f * density,
                    )
                    if (key != null) latestTap(key)
                }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(heightDp.dp)) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val pad = 8f * density
            fun xOf(atMs: Long): Float =
                (atMs.toFloat() / span) * size.width
            // Horizontal guides at the top and bottom of the value range.
            listOf(minValue, maxValue).forEach { value ->
                val y = valueY(value, size.height)
                drawLine(
                    color = Palette.Muted.copy(alpha = 0.18f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
            }

            // The polyline: clamped first/last values extend to the edges, which
            // is exactly what KeyframeEval does at playback.
            val points = mutableListOf<Offset>()
            if (keys.isNotEmpty()) {
                points += Offset(0f, valueY(keys.first().value, size.height))
                keys.forEach { key ->
                    points += Offset(xOf(key.atMs), valueY(key.value, size.height))
                }
                points += Offset(size.width, valueY(keys.last().value, size.height))
            }
            if (points.size >= 2) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(
                    path,
                    color = Palette.Accent2.copy(alpha = 0.9f),
                    style = Stroke(width = 2f * density),
                )
            }

            // Playhead position inside the clip.
            val localPlayhead = KeyframeEval.localMsAt(clip, playheadMs)
            if (playheadMs >= clip.timelineStartMs && playheadMs < clip.endMs()) {
                val x = xOf(localPlayhead)
                drawLine(
                    color = Palette.Accent,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.5f * density,
                )
            }

            // Control points; the selected key gets a ring.
            keys.forEach { key ->
                val center = Offset(xOf(key.atMs), valueY(key.value, size.height))
                val selected = selectedState == key.atMs
                drawCircle(
                    color = if (selected) Palette.Accent else Palette.Ink,
                    radius = (if (selected) 6f else 5f) * density,
                    center = center,
                )
                if (selected) {
                    drawCircle(
                        color = Palette.Accent,
                        radius = 9f * density,
                        center = center,
                        style = Stroke(width = 1.5f * density),
                    )
                }
            }
            // Small tick marks under every key so empty vertical space reads as
            // the value range rather than missing data.
            if (keys.isEmpty()) {
                drawLine(
                    color = Palette.Muted.copy(alpha = 0.25f),
                    start = Offset(0f, size.height - pad),
                    end = Offset(size.width, size.height - pad),
                    strokeWidth = 1f,
                )
            }
        }
    }
}

/** The key whose control point is nearest to [x] within [thresholdPx]. */
private fun nearestKey(
    keys: List<com.mymd.app.model.Keyframe>,
    x: Float,
    spanMs: Long,
    widthPx: Float,
    thresholdPx: Float,
): Long? {
    if (keys.isEmpty() || widthPx <= 0f) return null
    var best: Long? = null
    var bestDistance = Float.MAX_VALUE
    keys.forEach { key ->
        val keyX = (key.atMs.toFloat() / spanMs) * widthPx
        val distance = abs(keyX - x)
        if (distance < bestDistance) {
            bestDistance = distance
            best = key.atMs
        }
    }
    return best.takeIf { bestDistance <= thresholdPx }
}
