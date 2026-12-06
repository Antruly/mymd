package com.mymd.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MAX_CURVE_SPEED
import com.mymd.app.model.MIN_CURVE_SPEED
import com.mymd.app.model.SpeedCurve
import com.mymd.app.model.SpeedPoint
import com.mymd.app.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Draggable 曲线变速 editor (issue #70): a polyline over a 0–100 % time axis
 * with up to six points. The y axis is logarithmic so 0.1×–8× fills the box
 * evenly with 1× at its centre. Dragging a point changes its speed and, on
 * the middle points, its time; tapping empty space adds a point; long-pressing
 * a point removes it (the first/last point only move vertically).
 */
@Composable
internal fun SpeedCurveEditor(
    curve: SpeedCurve,
    onCurveChange: (SpeedCurve) -> Unit,
    onLiveSpeed: (Float) -> Unit,
) {
    val density = LocalDensity.current
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    // pointerInput(Unit) must survive recompositions during a drag, so read
    // the newest curve through a state instead of restarting the gesture.
    val curveState by rememberUpdatedState(curve)
    val onCurveChangeState by rememberUpdatedState(onCurveChange)
    val onLiveSpeedState by rememberUpdatedState(onLiveSpeed)
    val points = curve.points
    fun speedFromY(y: Float, heightPx: Float): Float {
        val t = (1f - (y / heightPx).coerceIn(0f, 1f))
        val logMin = ln(MIN_CURVE_SPEED.toDouble())
        val logMax = ln(MAX_CURVE_SPEED.toDouble())
        val raw = ln(MIN_CURVE_SPEED.toDouble()) + t * (logMax - logMin)
        return kotlin.math.exp(raw).toFloat().coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
    }
    fun yFromSpeed(speed: Float, heightPx: Float): Float {
        val logMin = ln(MIN_CURVE_SPEED.toDouble())
        val logMax = ln(MAX_CURVE_SPEED.toDouble())
        val t = ((ln(speed.coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED).toDouble()) - logMin) /
            (logMax - logMin)).toFloat().coerceIn(0f, 1f)
        return (1f - t) * heightPx
    }

    Column(Modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .padding(horizontal = 4.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val current = curveState
                            val all = current.points
                            val h = size.height.toFloat()
                            val x = offset.x / size.width.toFloat()
                            dragIndex = all.indices.minByOrNull { index ->
                                val px = all[index].timeRatio
                                val py = yFromSpeed(all[index].speed, h) / h
                                abs(px - x) * 2f + abs(py - offset.y / h)
                            }?.takeIf { index ->
                                val px = all[index].timeRatio * size.width
                                val py = yFromSpeed(all[index].speed, h)
                                (Offset(px, py) - offset).getDistance() <= 56f
                            }
                        },
                        onDragEnd = { dragIndex = null },
                        onDragCancel = { dragIndex = null },
                        onDrag = { change, _ ->
                            val index = dragIndex ?: return@detectDragGestures
                            val current = curveState
                            val point = current.points.getOrNull(index)
                                ?: return@detectDragGestures
                            val h = size.height.toFloat()
                            val ratio = (change.position.x / size.width)
                                .coerceIn(0f, 1f)
                            val speed = speedFromY(change.position.y, h)
                            // Endpoints stay anchored at 0 % / 100 %.
                            val lockedRatio = when (index) {
                                0 -> 0f
                                current.points.lastIndex -> 1f
                                else -> ratio
                            }
                            onLiveSpeedState(speed)
                            onCurveChangeState(
                                current.replacingPoint(index, lockedRatio, speed),
                            )
                            change.consume()
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            // Add a point on the curve at this time (max 6).
                            val current = curveState
                            val ratio = (offset.x / size.width).coerceIn(0f, 1f)
                            val speed = current.speedAtRatio(ratio)
                            onLiveSpeedState(speed)
                            onCurveChangeState(current.withPoint(SpeedPoint(ratio, speed)))
                        },
                        onLongPress = { offset ->
                            val current = curveState
                            val all = current.points
                            val h = size.height.toFloat()
                            val nearest = all.indices.minByOrNull { index ->
                                (Offset(
                                    all[index].timeRatio * size.width,
                                    yFromSpeed(all[index].speed, h),
                                ) - offset).getDistance()
                            } ?: return@detectTapGestures
                            val distance = (Offset(
                                all[nearest].timeRatio * size.width,
                                yFromSpeed(all[nearest].speed, h),
                            ) - offset).getDistance()
                            if (distance <= 56f) {
                                onCurveChangeState(
                                    current.withoutPointNear(all[nearest].timeRatio),
                                )
                            }
                        },
                    )
                },
        ) {
            val w = size.width
            val h = size.height
            val accent2 = Palette.Accent2
            val muted = Palette.Muted
            // Horizontal guides at 0.25/0.5/1/2/4×; the 1× baseline is bright.
            listOf(0.25f, 0.5f, 1f, 2f, 4f).forEach { speed ->
                val y = yFromSpeed(speed, h)
                drawLine(
                    color = if (speed == 1f) muted.copy(alpha = 0.55f) else muted.copy(alpha = 0.18f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (speed == 1f) 1.2f * density.density else 1f * density.density,
                )
            }
            // 0 % / 100 % endpoints of the time axis.
            listOf("0%", "100%").forEachIndexed { index, label ->
                val x = if (index == 0) 0f else w
                drawLine(
                    color = muted.copy(alpha = 0.35f),
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1f * density.density,
                )
            }
            // The polyline, sampled across the whole axis.
            val path = Path()
            val steps = 96
            for (i in 0..steps) {
                val ratio = i.toFloat() / steps
                val x = ratio * w
                val y = yFromSpeed(curve.speedAtRatio(ratio), h)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, accent2, style = Stroke(width = 2.2f * density.density, cap = StrokeCap.Round))
            // Points.
            points.forEachIndexed { index, point ->
                val center = Offset(point.timeRatio * w, yFromSpeed(point.speed, h))
                val active = index == dragIndex
                drawCircle(
                    color = if (active) Palette.Ink else Palette.Accent,
                    radius = (if (active) 7f else 5.5f) * density.density,
                    center = center,
                )
                drawCircle(
                    color = Color(0xFF0C1626),
                    radius = (if (active) 7f else 5.5f) * density.density,
                    center = center,
                    style = Stroke(width = 1.5f * density.density),
                )
            }
        }
    }
}

/** Speed label shared by the curve readout and the timeline chip. */
internal fun formatCurveSpeed(speed: Float): String =
    String.format(java.util.Locale.US, "%.1fx", speed)

/** Rounds a curve speed to the 0.1 step the readout shows. */
internal fun roundCurveSpeed(speed: Float): Float =
    (speed * 10f).roundToInt() / 10f

/** Keyframe grid helper kept next to the editor for the envelope handles. */
internal fun snappedVolumeTime(localMs: Long): Long = KeyframeEval.snapKeyframeMs(localMs)
