package com.mymd.app.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mymd.app.data.FontStore
import com.mymd.app.model.MAX_STICKER_SCALE
import com.mymd.app.model.MAX_TEXT_ANIM_MS
import com.mymd.app.model.MAX_TEXT_LETTER_SPACING
import com.mymd.app.model.MIN_STICKER_SCALE
import com.mymd.app.model.MIN_TEXT_ANIM_MS
import com.mymd.app.model.TEXT_FONT_CUSTOM_PREFIX
import com.mymd.app.model.TextAnim
import com.mymd.app.model.TextBubble
import com.mymd.app.model.stickerSidePx
import com.mymd.app.ui.components.MIN_TOUCH_DP
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.editor.BODY_DRAG_SLOP_DP
import com.mymd.app.ui.editor.OverlayHandle
import com.mymd.app.ui.editor.OverlayHit
import com.mymd.app.ui.editor.PictureRect
import com.mymd.app.ui.editor.hitTest
import com.mymd.app.ui.editor.normalizeDegrees
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sticker placement in normalised picture coordinates: the centre (0..1), the
 * edge scale (0.15..3), opacity (0..1) and rotation in degrees. [emoji] is
 * only a hint for the preview fallback; the export always uses a rendered
 * bitmap.
 */
data class StickerState(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
    val alpha: Float,
    val emoji: String?,
    val rotation: Float = 0f,
)

/**
 * Draws the sticker centred on the preview; drag moves it (centre clamped to
 * 0..1), corner handles scale it, the handle above the box rotates it and a
 * pinch does scale, rotate and move together. The edge length is
 * `stickerSidePx(width, scale)` — the same rule as every exporter — so the
 * preview cannot drift from the output (issue #35).
 */
@Composable
fun StickerCanvas(
    state: StickerState,
    bitmap: ImageBitmap?,
    emoji: String?,
    onStateChange: (StickerState) -> Unit,
    modifier: Modifier = Modifier,
    rotationEnabled: Boolean = true,
) {
    val currentState by rememberUpdatedState(state)
    val currentOnChange by rememberUpdatedState(onStateChange)
    val density = LocalDensity.current
    var selectedHandle by remember { mutableStateOf<OverlayHandle?>(null) }
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(rotationEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@awaitEachGesture
                    val picture = PictureRect(0f, 0f, w, h)
                    val start = currentState
                    val startBox = stickerBox(start, w, h) ?: return@awaitEachGesture
                    val hit = hitTest(
                        down.position,
                        picture,
                        startBox,
                        start.rotation,
                        density.density,
                    )
                    val handle = (hit as? OverlayHit.Handle)?.handle
                    if (handle == OverlayHandle.ROTATION && !rotationEnabled) {
                        return@awaitEachGesture
                    }
                    // Issue #35 acceptance: every handle tap must resolve to
                    // exactly that handle. Debug-only, no user data involved.
                    android.util.Log.d(
                        "OverlayHit",
                        "sticker hit=${handle ?: hit} at ${down.position} " +
                            "box=${startBox.left},${startBox.top}," +
                            "${startBox.right},${startBox.bottom} rot=${start.rotation}",
                    )
                    val mode = when (hit) {
                        is OverlayHit.Handle -> {
                            if (hit.handle == OverlayHandle.ROTATION) {
                                StickerDragMode.ROTATE
                            } else {
                                StickerDragMode.SCALE
                            }
                        }
                        OverlayHit.Body -> StickerDragMode.MOVE
                        OverlayHit.None -> return@awaitEachGesture
                    }
                    if (handle != null) selectedHandle = handle
                    val centerPx = Offset(start.centerX * w, start.centerY * h)
                    val startDistance = hypot(
                        (down.position.x - centerPx.x).toDouble(),
                        (down.position.y - centerPx.y).toDouble(),
                    ).toFloat().coerceAtLeast(1f)
                    val startAngle = atan2(
                        (down.position.y - centerPx.y).toDouble(),
                        (down.position.x - centerPx.x).toDouble(),
                    ).toFloat()
                    val slopPx = BODY_DRAG_SLOP_DP * density.density
                    var active = false
                    var pinchSeen = false
                    var pinchBase = start
                    var pinchSpan = 1f
                    var pinchAngle = 0f
                    var pinchCentroid = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            val points = pressed.map { it.position }
                            val centroid = points.reduce { a, b -> a + b } /
                                points.size.toFloat()
                            val span = hypot(
                                (points[0].x - points[1].x).toDouble(),
                                (points[0].y - points[1].y).toDouble(),
                            ).toFloat().coerceAtLeast(1f)
                            val angle = atan2(
                                (points[1].y - points[0].y).toDouble(),
                                (points[1].x - points[0].x).toDouble(),
                            ).toFloat()
                            if (!pinchSeen) {
                                pinchSeen = true
                                pinchBase = currentState
                                pinchSpan = span
                                pinchAngle = angle
                                pinchCentroid = centroid
                            }
                            val zoom = (span / pinchSpan).takeIf { it.isFinite() } ?: 1f
                            val delta = if (rotationEnabled) {
                                Math.toDegrees((angle - pinchAngle).toDouble()).toFloat()
                            } else {
                                0f
                            }
                            currentOnChange(
                                pinchBase.copy(
                                    centerX = (pinchBase.centerX +
                                        (centroid.x - pinchCentroid.x) / w).coerceIn(0f, 1f),
                                    centerY = (pinchBase.centerY +
                                        (centroid.y - pinchCentroid.y) / h).coerceIn(0f, 1f),
                                    scale = (pinchBase.scale * zoom)
                                        .coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE),
                                    rotation = normalizeDegrees(pinchBase.rotation + delta),
                                    emoji = emoji ?: pinchBase.emoji,
                                ),
                            )
                            event.changes.forEach { if (it.pressed) it.consume() }
                            continue
                        }
                        if (pinchSeen) break
                        val point = pressed.first().position
                        val travelled = hypot(
                            (point.x - down.position.x).toDouble(),
                            (point.y - down.position.y).toDouble(),
                        ).toFloat()
                        if (!active) {
                            if (handle != null && travelled <= 1f) continue
                            if (handle == null && travelled <= slopPx) continue
                            active = true
                        }
                        val next = when (mode) {
                            StickerDragMode.MOVE -> start.copy(
                                centerX = (start.centerX + (point.x - down.position.x) / w)
                                    .coerceIn(0f, 1f),
                                centerY = (start.centerY + (point.y - down.position.y) / h)
                                    .coerceIn(0f, 1f),
                                emoji = emoji ?: start.emoji,
                            )
                            StickerDragMode.SCALE -> {
                                val distance = hypot(
                                    (point.x - centerPx.x).toDouble(),
                                    (point.y - centerPx.y).toDouble(),
                                ).toFloat()
                                start.copy(
                                    scale = (start.scale * (distance / startDistance))
                                        .coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE),
                                    emoji = emoji ?: start.emoji,
                                )
                            }
                            StickerDragMode.ROTATE -> {
                                val angle = atan2(
                                    (point.y - centerPx.y).toDouble(),
                                    (point.x - centerPx.x).toDouble(),
                                ).toFloat()
                                start.copy(
                                    rotation = normalizeDegrees(
                                        start.rotation + Math.toDegrees(
                                            (angle - startAngle).toDouble(),
                                        ).toFloat(),
                                    ),
                                    emoji = emoji ?: start.emoji,
                                )
                            }
                        }
                        currentOnChange(next)
                        event.changes.forEach { if (it.pressed) it.consume() }
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val scale = state.scale.coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE)
        val alpha = state.alpha.coerceIn(0f, 1f)
        val side = stickerSidePx(w, scale)
        val cx = state.centerX.coerceIn(0f, 1f) * w
        val cy = state.centerY.coerceIn(0f, 1f) * h
        val left = cx - side / 2f
        val top = cy - side / 2f
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.rotate(state.rotation, cx, cy)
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
                canvas.drawText(glyph, cx, baseline, paint)
            }
        }
        canvas.restore()

        val box = stickerBox(state, w, h) ?: return@Canvas
        drawOverlaySelection(
            picture = PictureRect(0f, 0f, w, h),
            box = box,
            rotationDeg = state.rotation,
            accent = Palette.Accent,
            densityPx = density.density,
            selectedHandle = selectedHandle,
            showRotation = rotationEnabled,
            // A sticker scales uniformly, so it gets corners plus rotation.
            handles = OverlayHandle.CORNERS_AND_ROTATION,
        )
    }
}

private enum class StickerDragMode { MOVE, SCALE, ROTATE }

/** Normalised box of [state] inside a [w] x [h] picture, or null if empty. */
private fun stickerBox(state: StickerState, w: Float, h: Float): Rect? {
    if (w <= 0f || h <= 0f) return null
    val side = stickerSidePx(w, state.scale.coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE))
    if (side <= 0f) return null
    val cx = state.centerX.coerceIn(0f, 1f) * w
    val cy = state.centerY.coerceIn(0f, 1f) * h
    return Rect((cx - side / 2f) / w, (cy - side / 2f) / h, (cx + side / 2f) / w, (cy + side / 2f) / h)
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
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable { onCheckedChange(!checked) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .height(ControlHeight.sm)
                    .clip(Radii.controlShape)
                    .background(
                        if (checked) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHi,
                    )
                    .border(
                        width = 1.dp,
                        color = if (checked) Palette.Accent.copy(alpha = 0.65f) else Palette.Line,
                        shape = Radii.controlShape,
                    )
                    .padding(horizontal = Spacing.md),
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
 * `width / referenceWidthPx` so a video-pixel font size maps onto the
 * letterboxed preview exactly as the exporter's `fontsize = sizePx *
 * frameWidth / 1080` does (issue #35). Pass 0 to use preview pixels as-is.
 */
@Composable
fun TextOverlay(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    modifier: Modifier = Modifier,
    referenceWidthPx: Float = 0f,
) {
    val currentState by rememberUpdatedState(state)
    val currentOnChange by rememberUpdatedState(onStateChange)
    val density = LocalDensity.current
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(referenceWidthPx) {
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
        val scale = if (referenceWidthPx > 0f) w / referenceWidthPx else 1f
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

        // Selection frame and the corner handles. Text scales uniformly, so it
        // gets corners only and no rotation handle (issue #69).
        val bounds = android.graphics.Rect()
        paint.getTextBounds(state.text, 0, state.text.length, bounds)
        val halfW = bounds.width() / 2f + 6.dp.toPx()
        val halfH = (bounds.height() / 2f + 4.dp.toPx())
        drawOverlaySelection(
            picture = PictureRect(0f, 0f, w, h),
            box = Rect(
                (cx - halfW) / w,
                (cy - halfH) / h,
                (cx + halfW) / w,
                (cy + halfH) / h,
            ),
            rotationDeg = 0f,
            accent = Palette.Accent,
            densityPx = density.density,
            showRotation = false,
            handles = OverlayHandle.CORNERS_AND_ROTATION,
        )
    }
}

/**
 * Text field, size slider, colour swatches and opacity slider, shared by the
 * video and photo editors. [onTextChange] receives a single-line value capped
 * at 40 characters. The editor additionally passes [overlay] and
 * [onOverlayChange] to edit the full SPEC §6.2 style block; sliders there are
 * wrapped in [onEditStart]/[onEditEnd] so each release is one undo step.
 */
@Composable
fun TextControls(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    modifier: Modifier = Modifier,
    extra: (@Composable () -> Unit)? = null,
    overlay: com.mymd.app.model.TextOverlay? = null,
    onOverlayChange: ((com.mymd.app.model.TextOverlay) -> Unit)? = null,
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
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
        // The cinematic editor uses the full style bar below, which carries
        // font size and colour itself; the photo/video editors keep this pair.
        if (overlay == null) {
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
                onValueChange = { onStateChange(state.copy(sizePx = it.roundToInt().coerceIn(12, 120))) },
                onValueChangeFinished = onEditEnd,
                valueRange = 12f..120f,
                modifier = Modifier.pointerInput(Unit) {
                    detectTapGestures(onPress = { onEditStart() })
                },
                description = "字号",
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
                                // 48 dp target; the swatch is drawn 26 dp (SPEC §16).
                                .size(MIN_TOUCH_DP.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable { onStateChange(state.copy(colorHex = hex)) }
                                .a11yButton(
                                    "文字颜色 " + label,
                                    selected = active,
                                    onTap = { onStateChange(state.copy(colorHex = hex)) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(textColor(hex))
                                    .border(
                                        width = if (active) 2.dp else 1.dp,
                                        color = if (active) Palette.Accent else Palette.Line,
                                        shape = RoundedCornerShape(50),
                                    ),
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) Palette.Accent else Palette.Muted,
                        )
                    }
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
            onValueChangeFinished = onEditEnd,
            valueRange = 0.3f..1f,
            modifier = Modifier.pointerInput(Unit) {
                detectTapGestures(onPress = { onEditStart() })
            },
            description = "不透明度",
        )
        if (overlay != null && onOverlayChange != null) {
            Spacer(Modifier.height(10.dp))
            TextStyleBar(
                overlay = overlay,
                onChange = onOverlayChange,
                onEditStart = onEditStart,
                onEditEnd = onEditEnd,
            )
        }
        extra?.invoke()
    }
}

/** Font options offered by the style bar: model value and label. */
private val TEXT_FONTS = listOf(
    "sans" to "系统",
    "serif" to "衬线",
    "mono" to "等宽",
)

/** Colours offered for fill, stroke, shadow and box. */
private val STYLE_SWATCHES = listOf(
    "#FFFFFF", "#000000", "#FF4D4F", "#FFD400", "#00E5FF",
    "#4CAF50", "#FF9800", "#9C27B0",
)

/** `#RRGGBB` or null; `#RGB` is expanded and a missing `#` is allowed. */
internal fun normalizeHex(raw: String): String? {
    val trimmed = raw.trim().removePrefix("#")
    val hexDigits = "0123456789abcdefABCDEF"
    if (trimmed.length == 3 && trimmed.all { it in hexDigits }) {
        val rgb = trimmed.uppercase(java.util.Locale.US)
        return "#" + rgb.map { "$it$it" }.joinToString("")
    }
    if (trimmed.length != 6 || !trimmed.all { it in hexDigits }) return null
    return "#" + trimmed.uppercase(java.util.Locale.US)
}

/**
 * The horizontally-scrollable SPEC §6.2 style bar: font, size, colour and hex,
 * bold/italic, stroke, shadow, background box, alignment and line spacing.
 * Continuous controls call [onEditStart] on the first change of a gesture and
 * [onEditEnd] when the slider is released, so undo rolls back the whole drag.
 * The toolbar row scrolls horizontally; each control keeps its own label so
 * the bar stays usable at phone width.
 */
@Composable
fun TextStyleBar(
    overlay: com.mymd.app.model.TextOverlay,
    onChange: (com.mymd.app.model.TextOverlay) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val context = LocalContext.current
    var customFonts by remember { mutableStateOf(FontStore.list()) }
    var fontNotice by remember { mutableStateOf<String?>(null) }
    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val imported = runCatching { FontStore.importFont(context, uri) }.getOrNull()
        if (imported != null) {
            customFonts = FontStore.list()
            fontNotice = null
            onChange(overlay.copy(fontFamily = TEXT_FONT_CUSTOM_PREFIX + imported))
        } else {
            fontNotice = "字体导入失败：请选择 TTF/OTF 字体文件"
        }
    }
    val hScroll = rememberScrollState()
    Column {
        TextStyleSectionLabel("字体")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(hScroll),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TEXT_FONTS.forEach { (value, label) ->
                PillButton(
                    label = label,
                    active = overlay.fontFamily == value,
                    onClick = { onChange(overlay.copy(fontFamily = value)) },
                )
            }
            customFonts.forEach { font ->
                val value = TEXT_FONT_CUSTOM_PREFIX + font.fileName
                PillButton(
                    label = font.label,
                    active = overlay.fontFamily == value,
                    onClick = { onChange(overlay.copy(fontFamily = value)) },
                )
            }
            PillButton(
                label = "导入 TTF",
                active = false,
                onClick = {
                    fontNotice = null
                    fontPicker.launch(
                        arrayOf(
                            "font/ttf",
                            "font/otf",
                            "font/ttc",
                            "application/x-font-ttf",
                            "application/octet-stream",
                            "*/*",
                        ),
                    )
                },
            )
        }
        fontNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Accent2,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(6.dp))

        TextStyleSectionLabel("字形与对齐")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PillButton(
                label = "B",
                active = overlay.bold,
                onClick = { onChange(overlay.copy(bold = !overlay.bold)) },
            )
            PillButton(
                label = "I",
                active = overlay.italic,
                onClick = { onChange(overlay.copy(italic = !overlay.italic)) },
            )
            listOf("left" to "左", "center" to "中", "right" to "右").forEach { (value, label) ->
                PillButton(
                    label = label,
                    active = overlay.align == value,
                    onClick = { onChange(overlay.copy(align = value)) },
                )
            }
            PillButton(
                label = "背景",
                active = overlay.boxColor != null,
                onClick = {
                    onChange(
                        overlay.copy(boxColor = if (overlay.boxColor == null) "#000000" else null),
                    )
                },
            )
        }
        Spacer(Modifier.height(8.dp))

        TextSlider(
            label = "字号 ${overlay.sizePx}px",
            value = overlay.sizePx.toFloat(),
            range = 12f..120f,
            steps = 107,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = { onChange(overlay.copy(sizePx = it.roundToInt().coerceIn(12, 120))) },
        )
        TextSlider(
            label = String.format(java.util.Locale.US, "字间距 %.2f em", overlay.letterSpacing),
            value = overlay.letterSpacing,
            range = 0f..MAX_TEXT_LETTER_SPACING,
            steps = 24,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = {
                onChange(
                    overlay.copy(letterSpacing = it.coerceIn(0f, MAX_TEXT_LETTER_SPACING)),
                )
            },
        )
        TextSlider(
            label = String.format(java.util.Locale.US, "行距 %.2f", overlay.lineSpacing),
            value = overlay.lineSpacing,
            range = 0.8f..1.6f,
            steps = 15,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = { onChange(overlay.copy(lineSpacing = it.coerceIn(0.8f, 1.6f))) },
        )

        TextStyleSectionLabel("气泡")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PillButton(
                label = TextBubble.label(TextBubble.NONE),
                active = TextBubble.of(overlay.bubbleStyle) == TextBubble.NONE,
                onClick = { onChange(overlay.copy(bubbleStyle = TextBubble.NONE)) },
            )
            TextBubble.ALL.forEach { style ->
                PillButton(
                    label = TextBubble.label(style),
                    active = TextBubble.of(overlay.bubbleStyle) == style,
                    onClick = {
                        onChange(
                            overlay.copy(
                                bubbleStyle = style,
                                // Give a fresh bubble a visible fill; the swatches
                                // below recolour both the bubble and the box.
                                boxColor = overlay.boxColor ?: "#CC101010",
                            ),
                        )
                    },
                )
            }
        }
        if (overlay.boxColor != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val bubbleActive = TextBubble.of(overlay.bubbleStyle) != TextBubble.NONE
                Text(
                    if (bubbleActive) "气泡色" else "背景色",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
                STYLE_SWATCHES.take(5).forEach { hex ->
                    SwatchDot(
                        hex = hex,
                        active = overlay.boxColor.equals(hex, ignoreCase = true),
                        size = 22,
                        onClick = { onChange(overlay.copy(boxColor = hex)) },
                    )
                }
            }
            TextSlider(
                label = "内边距 ${overlay.boxPaddingPx}px",
                value = overlay.boxPaddingPx.toFloat(),
                range = 0f..48f,
                steps = 47,
                onStart = onEditStart,
                onEnd = onEditEnd,
                onChange = {
                    onChange(overlay.copy(boxPaddingPx = it.roundToInt().coerceIn(0, 48)))
                },
            )
        } else {
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(4.dp))

        TextStyleSectionLabel("描边")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("描边 ${overlay.strokePx}px", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
            STYLE_SWATCHES.take(5).forEach { hex ->
                val active = overlay.strokeColor.equals(hex, ignoreCase = true)
                SwatchDot(
                    hex = hex,
                    active = active,
                    size = 22,
                    onClick = { onChange(overlay.copy(strokeColor = hex)) },
                )
            }
        }
        TextSlider(
            label = "描边粗细",
            value = overlay.strokePx.toFloat(),
            range = 0f..8f,
            steps = 7,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = { onChange(overlay.copy(strokePx = it.roundToInt().coerceIn(0, 8))) },
        )
        Spacer(Modifier.height(4.dp))

        TextStyleSectionLabel("阴影")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("阴影 ${overlay.shadowPx}px", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
            STYLE_SWATCHES.take(5).forEach { hex ->
                val active = overlay.shadowColor.equals(hex, ignoreCase = true)
                SwatchDot(
                    hex = hex,
                    active = active,
                    size = 22,
                    onClick = { onChange(overlay.copy(shadowColor = hex)) },
                )
            }
        }
        TextSlider(
            label = "阴影模糊",
            value = overlay.shadowPx.toFloat(),
            range = 0f..16f,
            steps = 15,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = { onChange(overlay.copy(shadowPx = it.roundToInt().coerceIn(0, 16))) },
        )
        if (overlay.shadowPx > 0) {
            TextSlider(
                label = "阴影偏移 X ${overlay.shadowOffsetX}px",
                value = overlay.shadowOffsetX.toFloat(),
                range = -16f..16f,
                steps = 31,
                onStart = onEditStart,
                onEnd = onEditEnd,
                onChange = {
                    onChange(overlay.copy(shadowOffsetX = it.roundToInt().coerceIn(-16, 16)))
                },
            )
            TextSlider(
                label = "阴影偏移 Y ${overlay.shadowOffsetY}px",
                value = overlay.shadowOffsetY.toFloat(),
                range = -16f..16f,
                steps = 31,
                onStart = onEditStart,
                onEnd = onEditEnd,
                onChange = {
                    onChange(overlay.copy(shadowOffsetY = it.roundToInt().coerceIn(-16, 16)))
                },
            )
        }
        Spacer(Modifier.height(4.dp))

        AnimPillRow("入场", TextAnim.ENTER, overlay.enterAnim) { value ->
            onChange(overlay.copy(enterAnim = value))
        }
        AnimPillRow("出场", TextAnim.EXIT, overlay.exitAnim) { value ->
            onChange(overlay.copy(exitAnim = value))
        }
        AnimPillRow("循环", TextAnim.LOOP, overlay.loopAnim) { value ->
            onChange(overlay.copy(loopAnim = value))
        }
        TextSlider(
            label = String.format(
                java.util.Locale.US,
                "动画时长 %.1f s",
                overlay.animMs.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS) / 1000f,
            ),
            value = overlay.animMs.toFloat(),
            range = MIN_TEXT_ANIM_MS.toFloat()..MAX_TEXT_ANIM_MS.toFloat(),
            steps = (MAX_TEXT_ANIM_MS - MIN_TEXT_ANIM_MS) / 50 - 1,
            onStart = onEditStart,
            onEnd = onEditEnd,
            onChange = {
                onChange(overlay.copy(animMs = it.roundToInt().coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS)))
            },
        )
        HexColorField(
            label = "文字色",
            value = overlay.colorHex,
            onValue = { onChange(overlay.copy(colorHex = it)) },
        )
    }
}

/** Small section heading inside the style bar. */
@Composable
private fun TextStyleSectionLabel(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = Palette.Muted,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

/**
 * One `入场/出场/循环` capsule row (EDITOR-SPEC §6.3, issue #17). The label
 * sits on the left and the presets scroll sideways on narrow screens.
 */
@Composable
private fun AnimPillRow(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.width(32.dp),
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { value ->
                PillButton(
                    label = TextAnim.label(value),
                    active = selected == value,
                    onClick = { onSelect(value) },
                )
            }
        }
    }
}

/** Compact 32 dp chip with an active state, used by the style bar toggles. */
@Composable
private fun PillButton(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent.copy(alpha = 0.7f) else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) Palette.Accent else Palette.Ink,
            )
        }
    }
}

/** Round colour swatch; [active] draws the accent ring. */
@Composable
private fun SwatchDot(hex: String, active: Boolean, size: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(MIN_TOUCH_DP.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .a11yButton("颜色 " + hex, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size.dp)
                .clip(RoundedCornerShape(50))
                .background(textColor(hex))
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = RoundedCornerShape(50),
                ),
        )
    }
}

/**
 * Labelled slider that opens one undo step when the finger goes down and
 * closes it when the slider reports its gesture finished or is cancelled.
 */
@Composable
private fun TextSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    onChange: (Float) -> Unit,
) {
    Column {
        if (label.isNotBlank()) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        }
        GlassSlider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onEnd,
            valueRange = range,
            steps = steps,
            modifier = Modifier.pointerInput(Unit) {
                detectTapGestures(onPress = { onStart() })
            },
            description = label,
        )
    }
}

/** `#RRGGBB` entry; invalid input is left alone so typing stays possible. */
@Composable
private fun HexColorField(label: String, value: String, onValue: (String) -> Unit) {
    var draft by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            normalizeHex(raw)?.let(onValue)
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        textStyle = MaterialTheme.typography.bodySmall,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.Accent,
            unfocusedBorderColor = Palette.Line,
            focusedTextColor = Palette.Ink,
            unfocusedTextColor = Palette.Ink,
            cursorColor = Palette.Accent,
            focusedLabelColor = Palette.Accent,
            unfocusedLabelColor = Palette.Muted,
        ),
    )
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
