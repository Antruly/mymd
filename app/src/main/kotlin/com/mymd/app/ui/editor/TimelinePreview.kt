package com.mymd.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.Canvas as ComposeCanvas
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.overlaysAt
import com.mymd.app.model.textFontPx
import com.mymd.app.ui.components.TextFrame
import com.mymd.app.ui.components.drawStickerOverlay
import com.mymd.app.ui.components.drawTextOverlay
import com.mymd.app.ui.components.rotatePoint
import com.mymd.app.ui.components.textFrameOf
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Placeholder shown for a text clip whose content is empty (never exported). */
private const val TEXT_PLACEHOLDER = "双击编辑文字"

private enum class TextDragMode { MOVE, SCALE, ROTATE }

private data class TextDrag(
    val clipId: String,
    val mode: TextDragMode,
    val start: Offset,
    val centerPx: Offset,
    val initialSizePx: Int,
    val initialRotation: Float,
    val initialTransformX: Float,
    val initialTransformY: Float,
    val initialDistance: Float,
    val initialAngle: Float,
    val frameWidth: Float,
    val frameHeight: Float,
)

/** Letterboxed picture area plus overlays, the gap timecode and the clock. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TimelinePreview(
    project: Project,
    playback: TimelinePlayback,
    onPictureSize: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
    selectedTextClipId: String? = null,
    onSelectText: (String?) -> Unit = {},
    onTextLiveChange: (Clip) -> Unit = {},
    onTextCommit: (Clip, String) -> Unit = { _, _ -> },
    onTextEditStart: () -> Unit = {},
    onTextEditEnd: () -> Unit = {},
) {
    val player = playback.player
    val bitmaps = remember { mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>() }
    val playhead by rememberUpdatedState(playback.playheadMs)
    val projectState by rememberUpdatedState(project)
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current

    // Inline editing is local to the preview: double tap starts it, back or a
    // tap outside commits one undoable text change.
    var editingClipId by remember { mutableStateOf<String?>(null) }
    var editingDraft by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    // Drives the timeline clock; also flushes a throttled scrub seek while idle.
    LaunchedEffect(playback) {
        while (isActive) {
            if (playback.playing) {
                val elapsed = playback.elapsedSinceLastTickMs()
                playback.tick(projectState, elapsed)
            } else {
                playback.elapsedSinceLastTickMs()
                playback.pump(projectState)
            }
            delay(33L)
        }
    }

    // Reload when an edit changes clip boundaries or speed.
    LaunchedEffect(project) { playback.resync(project) }

    val overlayClips = project.overlaysAt(playhead)
    val stickerPaths = project.tracks.flatMap { it.clips }.mapNotNull { it.stickerPath }.distinct()
    LaunchedEffect(stickerPaths) {
        stickerPaths.forEach { path ->
            if (bitmaps.containsKey(path)) return@forEach
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { android.graphics.BitmapFactory.decodeFile(path) }.getOrNull()
            }
            if (bitmap != null) bitmaps[path] = bitmap.asImageBitmap()
        }
    }

    val latestClips by rememberUpdatedState(overlayClips)
    val latestSelected by rememberUpdatedState(selectedTextClipId)
    val latestProject by rememberUpdatedState(project)
    val latestOnSelect by rememberUpdatedState(onSelectText)
    val latestLive by rememberUpdatedState(onTextLiveChange)
    val latestCommit by rememberUpdatedState(onTextCommit)
    val latestEditStart by rememberUpdatedState(onTextEditStart)
    val latestEditEnd by rememberUpdatedState(onTextEditEnd)

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf<TextDrag?>(null) }

    val handleRadiusPx = with(density) { 22.dp.toPx() }
    val rotateOffsetPx = with(density) { 28.dp.toPx() }

    fun textClip(id: String?): Clip? =
        id?.let { clipId -> latestClips.firstOrNull { it.id == clipId && it.text != null } }

    fun clipCenter(clip: Clip): Offset = Offset(
        (0.5f + clip.transform.x).coerceIn(0f, 1f) * canvasSize.width,
        (0.5f + clip.transform.y).coerceIn(0f, 1f) * canvasSize.height,
    )

    fun frameOf(clip: Clip, placeholder: String? = null): TextFrame {
        val text = clip.text ?: return TextFrame(0f, 0f, 0f, 0f, emptyList(), 1f, 1f, "center", 0f)
        return textFrameOf(
            text = text,
            centerX = 0.5f + clip.transform.x,
            centerY = 0.5f + clip.transform.y,
            frameWidthPx = canvasSize.width.toFloat(),
            frameHeightPx = canvasSize.height.toFloat(),
            placeholder = placeholder,
        )
    }

    fun hitText(position: Offset): Clip? {
        if (canvasSize.width == 0 || canvasSize.height == 0) return null
        return latestClips.firstOrNull { clip ->
            if (clip.text == null || clip.text?.text.isNullOrBlank()) return@firstOrNull false
            val frame = frameOf(clip)
            if (frame.isEmpty) return@firstOrNull false
            val local = rotatePoint(position, Offset(frame.centerX, frame.centerY), -clip.transform.rotation)
            local.x in frame.left - 4f..frame.right + 4f &&
                local.y in frame.top - 4f..frame.bottom + 4f
        }
    }

    fun commitEditing() {
        val id = editingClipId ?: return
        editingClipId = null
        val clip = textClip(id)
        if (clip != null && clip.text?.text.orEmpty() != editingDraft) {
            latestCommit(clip, editingDraft)
        }
        keyboard?.hide()
    }

    fun startEditing(clip: Clip) {
        editingDraft = clip.text?.text.orEmpty()
        editingClipId = clip.id
        latestOnSelect(clip.id)
        latestEditStart()
    }

    BackHandler(enabled = editingClipId != null) { commitEditing() }

    LaunchedEffect(editingClipId) {
        if (editingClipId != null) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    BoxWithConstraints(
        modifier = modifier.background(Color.Black),
    ) {
        val containerWidth = maxWidth
        val containerHeight = maxHeight
        val aspect = project.width.toFloat() / project.height.toFloat()
        val containerAspect = containerWidth.value / containerHeight.value
        val frameWidth = if (aspect >= containerAspect) containerWidth else containerHeight * aspect
        val frameHeight = if (aspect >= containerAspect) containerWidth / aspect else containerHeight
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(frameWidth, frameHeight)
                .onSizeChanged(onPictureSize),
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setBackgroundColor(android.graphics.Color.BLACK)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        // Hold the previous frame through clip transitions
                        // instead of flashing the black shutter (issue #4).
                        setKeepContentOnPlayerReset(true)
                    }
                },
                update = { view -> view.player = player },
                onRelease = { view -> view.player = null },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(2.dp)),
            )
            val image = bitmaps[playback.activeImagePath.orEmpty()]
            if (playback.activeImagePath != null) {
                if (image != null) {
                    androidx.compose.foundation.Image(
                        bitmap = image,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                }
            }
            // Gaps > 120 ms show black with the timeline timecode (issue #4).
            // The cover stays on through the next clip's prepare so the old
            // clip's last frame never appears during or after the gap.
            if (playback.inGap || playback.coverPlayer) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    if (playback.inGap) {
                        Text(
                            text = "空隙 ${formatTimelineTime(playhead)}",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
            }

            ComposeCanvas(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { position ->
                                if (editingClipId != null) {
                                    val frame = textClip(editingClipId)?.let { frameOf(it) }
                                    val inside = frame != null && !frame.isEmpty &&
                                        position.x in frame.left..frame.right &&
                                        position.y in frame.top..frame.bottom
                                    if (!inside) commitEditing()
                                    return@detectTapGestures
                                }
                                latestOnSelect(hitText(position)?.id)
                            },
                            onDoubleTap = { position ->
                                val hit = hitText(position)
                                if (hit != null) startEditing(hit)
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { position ->
                                if (editingClipId != null) return@detectDragGestures
                                val size = canvasSize
                                if (size.width == 0 || size.height == 0) return@detectDragGestures
                                var target = latestSelected?.let { textClip(it) }
                                if (target == null) target = hitText(position)
                                if (target == null) return@detectDragGestures
                                val frame = frameOf(target)
                                if (frame.isEmpty) return@detectDragGestures
                                val center = clipCenter(target)
                                val pivot = Offset(frame.centerX, frame.centerY)
                                val corners = listOf(
                                    Offset(frame.left, frame.top),
                                    Offset(frame.right, frame.top),
                                    Offset(frame.left, frame.bottom),
                                    Offset(frame.right, frame.bottom),
                                ).map { rotatePoint(it, pivot, target.transform.rotation) }
                                val rotateHandle = rotatePoint(
                                    Offset(frame.centerX, frame.top - rotateOffsetPx),
                                    pivot,
                                    target.transform.rotation,
                                )
                                val mode = when {
                                    hypot(
                                        (position.x - rotateHandle.x).toDouble(),
                                        (position.y - rotateHandle.y).toDouble(),
                                    ) <= handleRadiusPx -> TextDragMode.ROTATE
                                    corners.any {
                                        hypot(
                                            (position.x - it.x).toDouble(),
                                            (position.y - it.y).toDouble(),
                                        ) <= handleRadiusPx
                                    } -> TextDragMode.SCALE
                                    else -> TextDragMode.MOVE
                                }
                                drag = TextDrag(
                                    clipId = target.id,
                                    mode = mode,
                                    start = position,
                                    centerPx = center,
                                    initialSizePx = target.text?.sizePx ?: 42,
                                    initialRotation = target.transform.rotation,
                                    initialTransformX = target.transform.x,
                                    initialTransformY = target.transform.y,
                                    initialDistance = hypot(
                                        (position.x - center.x).toDouble(),
                                        (position.y - center.y).toDouble(),
                                    ).toFloat().coerceAtLeast(1f),
                                    initialAngle = atan2(
                                        (position.y - center.y).toDouble(),
                                        (position.x - center.x).toDouble(),
                                    ).toFloat(),
                                    frameWidth = size.width.toFloat(),
                                    frameHeight = size.height.toFloat(),
                                )
                                latestOnSelect(target.id)
                                latestEditStart()
                            },
                            onDragEnd = {
                                if (drag != null) {
                                    drag = null
                                    latestEditEnd()
                                }
                            },
                            onDragCancel = {
                                if (drag != null) {
                                    drag = null
                                    latestEditEnd()
                                }
                            },
                        ) { change, _ ->
                            val state = drag ?: return@detectDragGestures
                            change.consume()
                            val clip = textClip(state.clipId) ?: return@detectDragGestures
                            val pos = change.position
                            val next = when (state.mode) {
                                TextDragMode.MOVE -> {
                                    val cx = (state.centerPx.x + (pos.x - state.start.x))
                                        .coerceIn(0f, state.frameWidth)
                                    val cy = (state.centerPx.y + (pos.y - state.start.y))
                                        .coerceIn(0f, state.frameHeight)
                                    clip.copy(
                                        transform = clip.transform.copy(
                                            x = cx / state.frameWidth - 0.5f,
                                            y = cy / state.frameHeight - 0.5f,
                                        ),
                                    )
                                }
                                TextDragMode.SCALE -> {
                                    val distance = hypot(
                                        (pos.x - state.centerPx.x).toDouble(),
                                        (pos.y - state.centerPx.y).toDouble(),
                                    ).toFloat()
                                    val ratio = distance / state.initialDistance
                                    val sizePx = (state.initialSizePx * ratio)
                                        .roundToInt().coerceIn(12, 120)
                                    clip.copy(text = clip.text?.copy(sizePx = sizePx))
                                }
                                TextDragMode.ROTATE -> {
                                    val angle = atan2(
                                        (pos.y - state.centerPx.y).toDouble(),
                                        (pos.x - state.centerPx.x).toDouble(),
                                    ).toFloat()
                                    val degrees = state.initialRotation +
                                        Math.toDegrees((angle - state.initialAngle).toDouble()).toFloat()
                                    clip.copy(
                                        transform = clip.transform.copy(
                                            rotation = ((degrees + 180f) % 360f + 360f) % 360f - 180f,
                                        ),
                                    )
                                }
                            }
                            latestLive(next)
                        }
                    },
            ) {
                if (size.width <= 0f || size.height <= 0f) return@ComposeCanvas
                overlayClips.forEach { clip ->
                    val cx = (0.5f + clip.transform.x).coerceIn(0f, 1f)
                    val cy = (0.5f + clip.transform.y).coerceIn(0f, 1f)
                    val text = clip.text
                    if (text != null && clip.id != editingClipId) {
                        if (text.text.isNotBlank()) {
                            drawTextOverlay(
                                text = text,
                                centerX = cx,
                                centerY = cy,
                                alpha = clip.transform.alpha,
                                rotation = clip.transform.rotation,
                            )
                        } else if (clip.id == selectedTextClipId) {
                            // Empty text keeps its placeholder in the preview
                            // but is dropped from the export (issue #5).
                            drawTextOverlay(
                                text = text,
                                centerX = cx,
                                centerY = cy,
                                alpha = clip.transform.alpha * 0.5f,
                                rotation = clip.transform.rotation,
                                placeholder = TEXT_PLACEHOLDER,
                            )
                        }
                    }
                    clip.stickerPath?.let { path ->
                        drawStickerOverlay(
                            bitmap = bitmaps[path],
                            centerX = cx,
                            centerY = cy,
                            scale = clip.transform.scale,
                            alpha = clip.transform.alpha,
                            rotation = clip.transform.rotation,
                        )
                    }
                }

                // Dashed selection frame, four corner handles and a rotate
                // handle, all following the text's own rotation.
                val selected = textClip(selectedTextClipId)?.takeIf { it.id != editingClipId }
                if (selected != null) {
                    val frame = frameOf(selected, placeholder = TEXT_PLACEHOLDER)
                    if (!frame.isEmpty) {
                        val accent = Palette.Accent
                        val dash = androidx.compose.ui.graphics.PathEffect
                            .dashPathEffect(floatArrayOf(10f, 6f))
                        rotate(selected.transform.rotation, Offset(frame.centerX, frame.centerY)) {
                            drawLine(
                                color = accent,
                                start = Offset(frame.left, frame.top),
                                end = Offset(frame.right, frame.top),
                                strokeWidth = 2f,
                                pathEffect = dash,
                            )
                            drawLine(
                                color = accent,
                                start = Offset(frame.right, frame.top),
                                end = Offset(frame.right, frame.bottom),
                                strokeWidth = 2f,
                                pathEffect = dash,
                            )
                            drawLine(
                                color = accent,
                                start = Offset(frame.right, frame.bottom),
                                end = Offset(frame.left, frame.bottom),
                                strokeWidth = 2f,
                                pathEffect = dash,
                            )
                            drawLine(
                                color = accent,
                                start = Offset(frame.left, frame.bottom),
                                end = Offset(frame.left, frame.top),
                                strokeWidth = 2f,
                                pathEffect = dash,
                            )
                            val handleRadius = with(density) { 5.dp.toPx() }
                            listOf(
                                Offset(frame.left, frame.top),
                                Offset(frame.right, frame.top),
                                Offset(frame.left, frame.bottom),
                                Offset(frame.right, frame.bottom),
                            ).forEach { point ->
                                drawCircle(Color.White, handleRadius, point)
                                drawCircle(accent, handleRadius * 0.55f, point)
                            }
                            val topCenter = Offset(frame.centerX, frame.top)
                            val rotateHandle = Offset(frame.centerX, frame.top - rotateOffsetPx)
                            drawLine(accent, topCenter, rotateHandle, strokeWidth = 2f)
                            drawCircle(Color.White, handleRadius, rotateHandle)
                            drawCircle(accent, handleRadius * 0.55f, rotateHandle)
                        }
                    }
                }
            }

            // Inline editor: a transparent field placed over the text so the
            // IME popup points at it. Its font matches the drawn overlay.
            val editing = textClip(editingClipId)
            val editingText = editing?.text
            if (editing != null && editingText != null) {
                val draftStyle = editingText.copy(text = editingDraft)
                val frame = frameOf(
                    editing.copy(text = draftStyle),
                    placeholder = TEXT_PLACEHOLDER,
                )
                val fontPx = textFontPx(draftStyle.sizePx, canvasSize.width.toFloat())
                val fontSp = with(density) { fontPx.toSp() }
                val lineHeightSp = with(density) {
                    (fontPx * 1.17f * draftStyle.lineSpacing).toSp()
                }
                val widthPx = (frame.width + frame.boxPadding * 2f + fontPx * 0.6f)
                    .coerceAtLeast(120f)
                val heightPx = (frame.height + fontPx * 0.8f).coerceAtLeast(fontPx * 1.4f)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (frame.centerX - widthPx / 2f).roundToInt(),
                                (frame.centerY - heightPx / 2f).roundToInt(),
                            )
                        }
                        .size(
                            with(density) { widthPx.toDp() },
                            with(density) { heightPx.toDp() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicTextField(
                        value = editingDraft,
                        onValueChange = { editingDraft = it },
                        textStyle = TextStyle(
                            color = runCatching {
                                Color(android.graphics.Color.parseColor(draftStyle.colorHex))
                            }.getOrDefault(Color.White),
                            fontSize = fontSp,
                            fontFamily = when (draftStyle.fontFamily) {
                                "serif" -> FontFamily.Serif
                                "mono" -> FontFamily.Monospace
                                else -> FontFamily.SansSerif
                            },
                            fontWeight = if (draftStyle.bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (draftStyle.italic) FontStyle.Italic else FontStyle.Normal,
                            textAlign = when (draftStyle.align) {
                                "left" -> TextAlign.Left
                                "right" -> TextAlign.Right
                                else -> TextAlign.Center
                            },
                            lineHeight = lineHeightSp,
                        ),
                        cursorBrush = SolidColor(Palette.Accent),
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(focusRequester),
                    )
                }
            }
        }
    }
}

/** Format `m:ss.SS` for the transport display. */
fun formatTimelineTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1000.0
    return String.format(Locale.US, "%d:%05.2f", minutes, seconds)
}

/** Rounds to the nearest 100 ms, as the timeline drag snapping does. */
fun snapMs(ms: Long): Long = ((ms / 100.0).roundToLong() * 100L).coerceAtLeast(0L)
