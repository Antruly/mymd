package com.mymd.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    Column(
        modifier = modifier
            .shadow(
                elevation = 18.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.5f),
                spotColor = Color.Black.copy(alpha = 0.6f),
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Palette.Surface, Palette.Surface.copy(alpha = 0.78f)),
                ),
            )
            .drawWithContent {
                // 1dp inner highlight along the top edge, before the content.
                drawLine(
                    color = Color.White.copy(alpha = 0.06f),
                    start = Offset(0f, 0.5.dp.toPx()),
                    end = Offset(size.width, 0.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                drawContent()
            }
            .border(1.dp, Palette.Line, shape),
        content = content,
    )
}

/** 40dp glass square for header actions. */
@Composable
fun GlassIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    PressableScale {
        Box(
            modifier = it
                .size(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Palette.Surface.copy(alpha = 0.85f),
                            Palette.Surface.copy(alpha = 0.70f),
                        ),
                    ),
                )
                .border(1.dp, Palette.Line, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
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
fun AccentFab(text: String, icon: ImageVector, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    PressableScale {
        Box(
            modifier = it.clickable(onClick = onClick),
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
                        Brush.horizontalGradient(
                            listOf(
                                Palette.Accent.copy(alpha = 0.35f),
                                Palette.Accent2.copy(alpha = 0.35f),
                            ),
                        ),
                        shape,
                    ),
            )
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = shape,
                        ambientColor = Palette.Accent.copy(alpha = 0.30f),
                        spotColor = Palette.Accent2.copy(alpha = 0.35f),
                    )
                    .background(
                        Brush.horizontalGradient(listOf(Palette.Accent, Palette.Accent2)),
                        shape,
                    )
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
