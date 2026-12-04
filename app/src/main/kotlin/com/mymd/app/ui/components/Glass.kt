package com.mymd.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round

/**
 * SPEC §3 glass card: vertical surface gradient, hairline line border, a 1dp
 * top inner highlight and a soft ambient shadow. No hard black drop shadow.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val dark = Palette.dark
    val fill = if (dark) {
        Brush.verticalGradient(
            listOf(Palette.Surface, Palette.Surface.copy(alpha = 0.78f)),
        )
    } else {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.90f)),
        )
    }
    Column(
        modifier = modifier
            .shadow(
                elevation = if (dark) 18.dp else 8.dp,
                shape = shape,
                clip = false,
                ambientColor = if (dark) Color.Black.copy(alpha = 0.5f) else Color(0xFF0C1626).copy(alpha = 0.10f),
                spotColor = if (dark) Color.Black.copy(alpha = 0.6f) else Color(0xFF0C1626).copy(alpha = 0.12f),
            )
            .clip(shape)
            .background(fill)
            .drawWithContent {
                // 1dp inner highlight along the top edge, dark glass only.
                if (dark) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.06f),
                        start = Offset(0f, 0.5.dp.toPx()),
                        end = Offset(size.width, 0.5.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                drawContent()
            }
            .border(1.dp, Palette.Line, shape),
        content = content,
    )
}

/** 48dp glass square for header actions (SPEC §16 hit area). */
@Composable
fun GlassIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val dark = Palette.dark
    PressableScale {
        Box(
            modifier = it
                .size(MIN_TOUCH_DP.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (dark) Palette.Surface.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.94f),
                            if (dark) Palette.Surface.copy(alpha = 0.70f) else Color.White.copy(alpha = 0.84f),
                        ),
                    ),
                )
                .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .a11yButton(description, onTap = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Palette.Ink.copy(alpha = 0.82f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * Supplies a press-scale modifier (0.97) to its content. The modifier should be
 * applied to the clickable surface so the press and the ripple agree.
 */
@Composable
fun PressableScale(
    enabled: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 700f),
        label = "pressScale",
    )
    val pressModifier = Modifier
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val down = event.changes.any { it.pressed }
                    if (pressed != down) pressed = down
                }
            }
        }
    content(pressModifier)
}

/** 52dp accent pill with a soft teal glow behind it. */
@Composable
fun AccentFab(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(percent = 50)
    val dark = Palette.dark
    PressableScale(enabled = enabled) {
        Box(
            modifier = modifier
                .then(it)
                .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
                .clickable(enabled = enabled, onClick = onClick)
                .a11yButton(text, enabled = enabled, onTap = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        scaleX = 1.06f
                        scaleY = 1.18f
                    }
                    .background(
                        if (dark) {
                            Brush.horizontalGradient(
                                listOf(
                                    Palette.Accent.copy(alpha = 0.35f),
                                    Palette.Accent2.copy(alpha = 0.35f),
                                ),
                            )
                        } else {
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.06f),
                                    Color.Black.copy(alpha = 0.06f),
                                ),
                            )
                        },
                        shape,
                    ),
            )
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .shadow(
                        elevation = if (dark) 16.dp else 8.dp,
                        shape = shape,
                        ambientColor = if (dark) {
                            Palette.Accent.copy(alpha = 0.30f)
                        } else {
                            Color.Black.copy(alpha = 0.18f)
                        },
                        spotColor = if (dark) {
                            Palette.Accent2.copy(alpha = 0.35f)
                        } else {
                            Color.Black.copy(alpha = 0.20f)
                        },
                    )
                    .background(Palette.AccentBrush, shape)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Palette.OnAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = text,
                    color = Palette.OnAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = Palette.OnAccent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
        }
    }
}

/** Entrance: fade + 14dp rise, run once per composition (fires when [visible]). */
@Composable
fun FadeRise(visible: Boolean, delayMs: Int, content: @Composable () -> Unit) {
    val animationsOn = rememberAnimationsEnabled()
    val alpha = remember { Animatable(if (visible && !animationsOn) 1f else 0f) }
    val rise = remember { Animatable(if (visible && !animationsOn) 0f else 14f) }
    LaunchedEffect(visible) {
        if (!visible || !animationsOn) {
            alpha.snapTo(if (visible) 1f else 0f)
            rise.snapTo(if (visible) 0f else 14f)
            return@LaunchedEffect
        }
        if (delayMs > 0) delay(delayMs.toLong())
        launch { alpha.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 380f)) }
        rise.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 380f))
    }
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha.value.coerceIn(0f, 1f)
            translationY = rise.value.dp.toPx()
        },
    ) {
        content()
    }
}

/**
 * Single-value seek slider for the player. 4dp track, accent gradient fill and
 * a glass thumb ring; tap-to-seek and horizontal drag both work.
 */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    thumbSize: Dp = 18.dp,
    description: String? = null,
) {
    val span = valueRange.endInclusive - valueRange.start
    val fraction = ((value - valueRange.start) / (if (span > 0f) span else 1f)).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)

    Box(
        modifier = modifier
            .fillMaxWidth()
            // 48 dp hit area; the drawn track stays 4 dp inside it (SPEC §16).
            .heightIn(min = MIN_TOUCH_DP.dp)
            .then(
                if (description != null) {
                    Modifier.a11ySlider(
                        description = description,
                        value = value,
                        range = valueRange,
                        steps = steps,
                        onChange = latestOnChange,
                        onFinished = latestOnFinished,
                    )
                } else {
                    Modifier
                },
            )
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                val thumbRadius = thumbSize.toPx() / 2f
                val toValue = valueMapper(valueRange, steps, thumbRadius)
                detectTapGestures { offset ->
                    latestOnChange(toValue(offset.x, size.width.toFloat()))
                    latestOnFinished()
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                val thumbRadius = thumbSize.toPx() / 2f
                val toValue = valueMapper(valueRange, steps, thumbRadius)
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        latestOnChange(toValue(offset.x, size.width.toFloat()))
                    },
                    onDragEnd = { latestOnFinished() },
                    onDragCancel = { latestOnFinished() },
                ) { change, _ ->
                    change.consume()
                    latestOnChange(toValue(change.position.x, size.width.toFloat()))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        SliderTrack(listOf(fraction), thumbSize, Modifier.fillMaxWidth())
    }
}

/**
 * Two-handle range slider used by the trim editor. Both handles can be dragged
 * and tapped; values snap to the same discrete steps as Material's slider.
 */
@Composable
fun GlassRangeSlider(
    startValue: Float,
    endValue: Float,
    onValueChange: (Float, Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    description: String? = null,
) {
    val span = (valueRange.endInclusive - valueRange.start).let { if (it > 0f) it else 1f }
    val startFraction = ((startValue - valueRange.start) / span).coerceIn(0f, 1f)
    val endFraction = ((endValue - valueRange.start) / span).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestStart by rememberUpdatedState(startValue)
    val latestEnd by rememberUpdatedState(endValue)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_DP.dp)
            .then(
                if (description != null) {
                    Modifier.semantics {
                        contentDescription = description
                        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(
                            startValue,
                            valueRange,
                            steps,
                        )
                    }
                } else {
                    Modifier
                },
            )
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                val thumbRadius = 18.dp.toPx() / 2f
                fun emit(x: Float, moveStart: Boolean) {
                    val raw = fractionAt(x, size.width.toFloat(), thumbRadius)
                    val snapped = snapFraction(raw, steps)
                    val next = valueRange.start + snapped * span
                    if (moveStart) {
                        latestOnChange(next.coerceAtMost(latestEnd), latestEnd)
                    } else {
                        latestOnChange(latestStart, next.coerceAtLeast(latestStart))
                    }
                }
                detectTapGestures { offset ->
                    val raw = fractionAt(offset.x, size.width.toFloat(), thumbRadius)
                    val startHere = ((latestStart - valueRange.start) / span).coerceIn(0f, 1f)
                    val endHere = ((latestEnd - valueRange.start) / span).coerceIn(0f, 1f)
                    emit(offset.x, abs(raw - startHere) <= abs(raw - endHere))
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                val thumbRadius = 18.dp.toPx() / 2f
                var movingStart = true
                fun emit(x: Float) {
                    val raw = fractionAt(x, size.width.toFloat(), thumbRadius)
                    val next = valueRange.start + snapFraction(raw, steps) * span
                    if (movingStart) {
                        latestOnChange(next.coerceAtMost(latestEnd), latestEnd)
                    } else {
                        latestOnChange(latestStart, next.coerceAtLeast(latestStart))
                    }
                }
                detectDragGestures(
                    onDragStart = { offset ->
                        val raw = fractionAt(offset.x, size.width.toFloat(), thumbRadius)
                        val startHere = ((latestStart - valueRange.start) / span).coerceIn(0f, 1f)
                        val endHere = ((latestEnd - valueRange.start) / span).coerceIn(0f, 1f)
                        movingStart = abs(raw - startHere) <= abs(raw - endHere)
                        emit(offset.x)
                    },
                    onDragEnd = { },
                    onDragCancel = { },
                ) { change, _ ->
                    change.consume()
                    emit(change.position.x)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        SliderTrack(listOf(startFraction, endFraction), 18.dp, Modifier.fillMaxWidth())
    }
}

@Composable
private fun SliderTrack(
    fractions: List<Float>,
    thumbSize: Dp,
    modifier: Modifier = Modifier,
) {
    val active = Palette.AccentBrush
    Canvas(modifier) {
        val width = size.width
        val centerY = size.height / 2f
        val trackPx = 4.dp.toPx()
        val radius = thumbSize.toPx() / 2f
        val inset = radius.coerceAtMost(width / 2f)
        val usable = (width - inset * 2f).coerceAtLeast(1f)
        fun xOf(fraction: Float) = inset + fraction.coerceIn(0f, 1f) * usable

        val corners = CornerRadius(trackPx / 2f, trackPx / 2f)
        drawRoundRect(
            color = if (Palette.dark) Color.White.copy(alpha = 0.14f) else Palette.Ink.copy(alpha = 0.12f),
            topLeft = Offset(inset, centerY - trackPx / 2f),
            size = Size(usable, trackPx),
            cornerRadius = corners,
        )
        val left = xOf(fractions.first())
        val right = xOf(fractions.last())
        if (right - left > 1f) {
            drawRoundRect(
                brush = active,
                topLeft = Offset(left, centerY - trackPx / 2f),
                size = Size(right - left, trackPx),
                cornerRadius = corners,
            )
        }
        fractions.forEach { fraction ->
            val center = Offset(xOf(fraction), centerY)
            // 2dp ring around the accent thumb (white on glass, page bg in light).
            drawCircle(if (Palette.dark) Color.White else Palette.Canvas, radius, center)
            drawCircle(Palette.Accent, (radius - 2.dp.toPx()).coerceAtLeast(1f), center)
        }
    }
}

private fun fractionAt(x: Float, widthPx: Float, thumbRadiusPx: Float): Float {
    val usable = (widthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
    return ((x - thumbRadiusPx) / usable).coerceIn(0f, 1f)
}

private fun snapFraction(fraction: Float, steps: Int): Float {
    if (steps <= 0) return fraction.coerceIn(0f, 1f)
    val intervals = (steps + 1).toFloat()
    return (round(fraction * intervals) / intervals).coerceIn(0f, 1f)
}

private fun valueMapper(
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    thumbRadiusPx: Float,
): (x: Float, widthPx: Float) -> Float {
    val span = (range.endInclusive - range.start).let { if (it > 0f) it else 1f }
    return { x, widthPx ->
        range.start + snapFraction(fractionAt(x, widthPx, thumbRadiusPx), steps) * span
    }
}
