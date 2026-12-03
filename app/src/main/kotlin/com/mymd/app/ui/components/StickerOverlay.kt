package com.mymd.app.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mymd.app.ui.theme.Palette
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sticker placement in normalised picture coordinates: the centre (0..1), the
 * edge scale (0.15..3) and opacity (0..1). [emoji] is only a hint for the
 * preview fallback; the export always uses a rendered bitmap.
 */
data class StickerState(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
    val alpha: Float,
    val emoji: String?,
)

/**
 * Draws the sticker centred on the preview; drag moves it (centre clamped to
 * 0..1) and a pinch scales it (0.15..3). The edge length is
 * `min(w, h) * 0.28 * scale`, matching the ffmpeg export.
 */
@Composable
fun StickerCanvas(
    state: StickerState,
    bitmap: ImageBitmap?,
    emoji: String?,
    onStateChange: (StickerState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentState by rememberUpdatedState(state)
    val currentOnChange by rememberUpdatedState(onStateChange)
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val current = currentState
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@detectTransformGestures
                    currentOnChange(
                        current.copy(
                            centerX = (current.centerX + pan.x / w).coerceIn(0f, 1f),
                            centerY = (current.centerY + pan.y / h).coerceIn(0f, 1f),
                            scale = (current.scale * zoom).coerceIn(0.15f, 3f),
                        ),
                    )
                }
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val scale = state.scale.coerceIn(0.15f, 3f)
        val alpha = state.alpha.coerceIn(0f, 1f)
        val side = min(w, h) * 0.28f * scale
        val cx = state.centerX.coerceIn(0f, 1f) * w
        val cy = state.centerY.coerceIn(0f, 1f) * h
        val left = cx - side / 2f
        val top = cy - side / 2f

        if (bitmap != null) {
            drawImage(
                image = bitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bitmap.width, bitmap.height),
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(
                    side.roundToInt().coerceAtLeast(1),
                    side.roundToInt().coerceAtLeast(1),
                ),
                alpha = alpha,
            )
        } else {
            // Fallback for before the rasterised bitmap is ready.
            val glyph = state.emoji ?: emoji
            if (!glyph.isNullOrEmpty()) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.DEFAULT
                    textSize = side * 0.86f
                    textAlign = Paint.Align.CENTER
                    this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                }
                val metrics = paint.fontMetrics
                val baseline = cy - (metrics.ascent + metrics.descent) / 2f
                drawContext.canvas.nativeCanvas.drawText(glyph, cx, baseline, paint)
            }
        }

        // Selection frame: thin accent outline plus four white corner handles.
        drawRect(
            color = Palette.Accent,
            topLeft = Offset(left, top),
            size = Size(side, side),
            style = Stroke(width = 1.5.dp.toPx()),
        )
        val handleRadius = 4.dp.toPx()
        val corners = listOf(
            Offset(left, top),
            Offset(left + side, top),
            Offset(left, top + side),
            Offset(left + side, top + side),
        )
        for (corner in corners) {
            drawCircle(Color.White, handleRadius, corner)
            drawCircle(Palette.Accent, handleRadius * 0.5f, corner)
        }
    }
}

/** Size and opacity sliders shared by the video and photo sticker editors. */
@Composable
fun StickerShapeControls(
    scale: Float,
    alpha: Float,
    onScaleChange: (Float) -> Unit,
    onAlphaChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("大小", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                String.format(java.util.Locale.US, "%.2f×", scale),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
        }
        GlassSlider(
            value = scale,
            onValueChange = onScaleChange,
            onValueChangeFinished = { },
            valueRange = 0.15f..3f,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("不透明度", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                "${(alpha * 100f).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
        }
        GlassSlider(
            value = alpha,
            onValueChange = onAlphaChange,
            onValueChangeFinished = { },
            valueRange = 0.3f..1f,
        )
    }
}

/** Compact glass on/off pill used to enable mosaic alongside another effect. */
@Composable
fun EffectToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        val shape = RoundedCornerShape(percent = 50)
        Box(
            modifier = Modifier
                .clip(shape)
                .background(
                    if (checked) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHi,
                )
                .border(
                    width = 1.dp,
                    color = if (checked) Palette.Accent.copy(alpha = 0.65f) else Palette.Line,
                    shape = shape,
                )
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 14.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (checked) "开" else "关",
                style = MaterialTheme.typography.labelMedium,
                color = if (checked) Palette.Accent else Palette.Muted,
            )
        }
    }
}
