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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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

/** Text overlay placement in normalised picture coordinates. */
data class TextState(
    val text: String = "",
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val sizePx: Int = 40,
    val colorHex: String = "#FFFFFF",
    val alpha: Float = 1f,
)

/** The five preset text colours: 白 / 黑 / 红 / 黄 / 青. */
val TEXT_COLORS: List<Pair<String, String>> = listOf(
    "#FFFFFF" to "白",
    "#000000" to "黑",
    "#FF4D4F" to "红",
    "#FFD400" to "黄",
    "#00E5FF" to "青",
)

/** `#RRGGBB` to Compose colour; falls back to white. */
fun textColor(hex: String): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(Color.White)

/**
 * Draggable text preview. [state.sizePx] is scaled by
 * `height / referenceHeightPx` so a video-pixel font size maps onto the
 * letterboxed preview; pass 0 to use the preview pixels as-is (photos).
 */
@Composable
fun TextOverlay(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    modifier: Modifier = Modifier,
    referenceHeightPx: Float = 0f,
) {
    val currentState by rememberUpdatedState(state)
    val currentOnChange by rememberUpdatedState(onStateChange)
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, _, _ ->
                    val current = currentState
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@detectTransformGestures
                    currentOnChange(
                        current.copy(
                            centerX = (current.centerX + pan.x / w).coerceIn(0f, 1f),
                            centerY = (current.centerY + pan.y / h).coerceIn(0f, 1f),
                        ),
                    )
                }
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || state.text.isEmpty()) return@Canvas
        val scale = if (referenceHeightPx > 0f) h / referenceHeightPx else 1f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = (state.sizePx * scale).coerceAtLeast(1f)
            textAlign = Paint.Align.CENTER
            color = android.graphics.Color.parseColor(
                state.colorHex.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) } ?: "#FFFFFF",
            )
            alpha = (state.alpha.coerceIn(0.3f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            setShadowLayer(
                (state.sizePx * scale * 0.08f).coerceAtLeast(1f),
                2f * scale,
                2f * scale,
                android.graphics.Color.argb(115, 0, 0, 0),
            )
        }
        val cx = state.centerX.coerceIn(0f, 1f) * w
        val cy = state.centerY.coerceIn(0f, 1f) * h
        val metrics = paint.fontMetrics
        val baseline = cy - (metrics.ascent + metrics.descent) / 2f
        drawContext.canvas.nativeCanvas.drawText(state.text, cx, baseline, paint)

        // Thin selection frame around the text bounds.
        val bounds = android.graphics.Rect()
        paint.getTextBounds(state.text, 0, state.text.length, bounds)
        val halfW = bounds.width() / 2f + 6.dp.toPx()
        val halfH = (bounds.height() / 2f + 4.dp.toPx())
        drawRect(
            color = Palette.Accent.copy(alpha = 0.85f),
            topLeft = Offset(cx - halfW, cy - halfH),
            size = Size(halfW * 2f, halfH * 2f),
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}

/**
 * Text field, size slider, colour swatches and opacity slider, shared by the
 * video and photo editors. [onTextChange] receives a single-line value capped
 * at 40 characters.
 */
@Composable
fun TextControls(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    modifier: Modifier = Modifier,
    extra: (@Composable () -> Unit)? = null,
) {
    Column(modifier) {
        OutlinedTextField(
            value = state.text,
            onValueChange = { raw ->
                val single = raw.replace('\n', ' ').take(40)
                onStateChange(state.copy(text = single))
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text("输入文字（最多 40 字）", style = MaterialTheme.typography.bodySmall)
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            textStyle = MaterialTheme.typography.bodyMedium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Palette.Accent,
                unfocusedBorderColor = Palette.Line,
                focusedTextColor = Palette.Ink,
                unfocusedTextColor = Palette.Ink,
                cursorColor = Palette.Accent,
                focusedPlaceholderColor = Palette.Muted,
                unfocusedPlaceholderColor = Palette.Muted,
            ),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("字号", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                "${state.sizePx} px",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
        }
        GlassSlider(
            value = state.sizePx.toFloat(),
            onValueChange = { onStateChange(state.copy(sizePx = it.roundToInt().coerceIn(18, 72))) },
            onValueChangeFinished = { },
            valueRange = 18f..72f,
        )
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TEXT_COLORS.forEach { (hex, label) ->
                val active = state.colorHex.equals(hex, ignoreCase = true)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(50))
                            .background(textColor(hex))
                            .border(
                                width = if (active) 2.dp else 1.dp,
                                color = if (active) Palette.Accent else Palette.Line,
                                shape = RoundedCornerShape(50),
                            )
                            .clickable { onStateChange(state.copy(colorHex = hex)) },
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) Palette.Accent else Palette.Muted,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("不透明度", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                "${(state.alpha * 100f).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
        }
        GlassSlider(
            value = state.alpha,
            onValueChange = { onStateChange(state.copy(alpha = it.coerceIn(0.3f, 1f))) },
            onValueChangeFinished = { },
            valueRange = 0.3f..1f,
        )
        extra?.invoke()
    }
}

/**
 * First available system CJK font. Entries without a slash are looked up under
 * `/system/fonts`; null means drawtext has no usable font on this device.
 */
fun findCjkFont(): String? {
    val candidates = listOf(
        "/system/fonts/NotoSansCJK-Regular.ttc",
        "NotoSansCJK-Regular.ttc",
        "NotoSansSC-Regular.otf",
        "DroidSansFallback.ttf",
    )
    for (candidate in candidates) {
        val path = if (candidate.contains('/')) candidate else "/system/fonts/$candidate"
        if (java.io.File(path).isFile) return path
    }
    return null
}
