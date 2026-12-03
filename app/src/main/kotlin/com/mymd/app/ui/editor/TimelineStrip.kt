package com.mymd.app.ui.editor

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import com.mymd.app.model.endMs
import com.mymd.app.model.trackOf
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToLong

private const val RULER_HEIGHT_DP = 22f
private const val TRACK_HEIGHT_DP = 46f
private const val TRACK_GAP_DP = 4f
private const val HEADER_WIDTH_DP = 132f
private const val MIN_CLIP_WIDTH_DP = 24f
private const val SNAP_THRESHOLD_DP = 8f
private const val TRIM_THUMB_WIDTH_DP = 78f
private const val TRIM_THUMB_HEIGHT_DP = 44f
private const val LONG_PRESS_MS = 480L
private const val THUMB_DEBOUNCE_MS = 80L
internal const val MIN_CLIP_DURATION_MS = 100L

internal enum class DragMode { PAN, SEEK, MOVE, TRIM_LEFT, TRIM_RIGHT }

/** The frame to preview while trimming; [atMs] is a source position. */
internal data class TrimPreview(val clipId: String, val atMs: Long, val sourceMs: Long)

/** Decodes one frame of [path] at [atMs]; `null` when the frame is unavailable. */
internal typealias ThumbnailLoader = suspend (path: String, atMs: Long) -> Bitmap?

/**
 * Canvas timeline: ruler, one header row per track (icon, name, `M`, `👁`,
 * `🔒`), pinch zoom anchored on the centroid, flick pan, clip move/trim with
 * snapping, ruler scrub and long-press menus.
 */
@Composable
fun TimelineStrip(
    project: Project,
    playheadMs: Long,
    selectedClipId: String?,
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onSeekStart: () -> Unit = {},
    onSeekEnd: () -> Unit = {},
    onEditClip: (Clip) -> Unit,
    onTrimRejected: () -> Unit = {},
    onLongPressClip: (Clip) -> Unit,
    onToggleMute: (Track) -> Unit = {},
    onToggleVisible: (Track) -> Unit = {},
    onToggleLock: (Track) -> Unit = {},
    onTrackReorder: (List<String>) -> Unit = {},
    onToggleSnap: () -> Unit = {},
    onZoomChange: (Float) -> Unit = {},
    thumbnailLoader: ThumbnailLoader? = null,
    modifier: Modifier = Modifier,
) {
    var pps by remember { mutableFloatStateOf(project.zoomPxPerSec) }
    var offsetSec by remember { mutableFloatStateOf(0f) }
    var snapGuide by remember { mutableStateOf<SnapResult?>(null) }
    var zoomLabel by remember { mutableStateOf("") }
    var trimPreview by remember { mutableStateOf<TrimPreview?>(null) }
    val haptics = LocalHapticFeedback.current
    val densityPx = LocalDensity.current.density
    val thresholdPx = SNAP_THRESHOLD_DP * densityPx
    val scope = rememberCoroutineScope()
    var flingJob by remember { mutableStateOf<Job?>(null) }
    val projectState by rememberUpdatedState(project)
    // Fling host: animates scroll pixels, translated into timeline seconds.
    val flingState = androidx.compose.foundation.gestures.rememberScrollableState { delta ->
        val ppsLocal = pps
        val maxOffset = TimelineZoom.maxOffsetSec(projectState.durationMs())
        val before = offsetSec
        val after = (before - delta / ppsLocal).coerceIn(0f, maxOffset)
        offsetSec = after
        (before - after) * ppsLocal
    }

    val selectedState by rememberUpdatedState(selectedClipId)
    val playheadState by rememberUpdatedState(playheadMs)
    val onEditClipState by rememberUpdatedState(onEditClip)
    val onZoomChangeState by rememberUpdatedState(onZoomChange)
    val onSelectState by rememberUpdatedState(onSelect)
    val onSeekState by rememberUpdatedState(onSeek)
    val onSeekStartState by rememberUpdatedState(onSeekStart)
    val onSeekEndState by rememberUpdatedState(onSeekEnd)
    val onTrimRejectedState by rememberUpdatedState(onTrimRejected)
    val onLongPressState by rememberUpdatedState(onLongPressClip)

    // Restore the persisted zoom when the project is (re)opened.
    LaunchedEffect(project.id, project.zoomPxPerSec) {
        pps = project.zoomPxPerSec
        onZoomChangeState(project.zoomPxPerSec)
    }

    // Snap guide lives briefly after the feedback fires.
    LaunchedEffect(snapGuide) {
        if (snapGuide != null) {
            delay(650L)
            snapGuide = null
        }
    }

    val rulerHeight = RULER_HEIGHT_DP.dp
    val trackHeight = TRACK_HEIGHT_DP.dp
    val trackGap = TRACK_GAP_DP.dp
    val viewportHeight = rulerHeight + (trackHeight + trackGap) * project.tracks.size + 4.dp

    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(viewportHeight),
        ) {
            TrackHeaders(
                tracks = project.tracks,
                headerWidth = HEADER_WIDTH_DP.dp,
                trackHeight = trackHeight,
                trackGap = trackGap,
                rulerHeight = rulerHeight,
                densityPx = densityPx,
                haptics = haptics,
                onToggleMute = onToggleMute,
                onToggleVisible = onToggleVisible,
                onToggleLock = onToggleLock,
                onReorder = onTrackReorder,
            )
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.SurfaceHi.copy(alpha = 0.45f))
                    .pointerInput(Unit) {
                        timelineGestures(
                            ppsProvider = { pps },
                            setPps = {
                                pps = it
                                onZoomChangeState(it)
                            },
                            offsetProvider = { offsetSec },
                            setOffset = { offsetSec = it },
                            projectProvider = { projectState },
                            selectedClipId = { selectedState },
                            playheadProvider = { playheadState },
                            snapEnabled = { projectState.snapEnabled },
                            thresholdPx = thresholdPx,
                            onSelect = { onSelectState(it) },
                            onSeek = { onSeekState(it) },
                            onSeekStart = { onSeekStartState() },
                            onSeekEnd = { onSeekEndState() },
                            onEditClip = { onEditClipState(it) },
                            onTrimPreview = { trimPreview = it },
                            onTrimRejected = { onTrimRejectedState() },
                            onLongPressClip = { onLongPressState(it) },
                            onPanEnd = { velocityPx ->
                                // Fling settles with animateScrollBy, bounded to 0..duration+2s.
                                val pps = pps
                                val maxOffset = TimelineZoom.maxOffsetSec(projectState.durationMs())
                                val target = (offsetSec - velocityPx / pps).coerceIn(0f, maxOffset)
                                flingJob?.cancel()
                                flingJob = scope.launch {
                                    // The host clamps every step to 0..duration+2s.
                                    flingState.animateScrollBy((offsetSec - target) * pps)
                                }
                            },
                            onSnap = { result ->
                                snapGuide = result
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onClearSnap = { snapGuide = null },
                            onZoomLabel = { zoomLabel = it },
                        )
                    },
            ) {
                drawStrip(
                    project = project,
                    playheadMs = playheadMs,
                    selectedClipId = selectedClipId,
                    pps = pps,
                    offsetSec = offsetSec,
                    snapGuide = snapGuide,
                    densityPx = densityPx,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = HEADER_WIDTH_DP.dp + 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SnapChip(active = project.snapEnabled, onClick = onToggleSnap)
            Text(
                text = if (zoomLabel.isEmpty()) "双指缩放时间轴" else zoomLabel,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted.copy(alpha = if (zoomLabel.isEmpty()) 0.7f else 1f),
            )
        }
        trimPreview?.let { preview ->
            val clip = project.tracks.flatMap { it.clips }.firstOrNull { it.id == preview.clipId }
            TrimThumbnail(
                clip = clip,
                atMs = preview.sourceMs,
                loader = thumbnailLoader,
                modifier = Modifier.padding(start = HEADER_WIDTH_DP.dp + 4.dp, top = 4.dp),
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStrip(
    project: Project,
    playheadMs: Long,
    selectedClipId: String?,
    pps: Float,
    offsetSec: Float,
    snapGuide: SnapResult?,
    densityPx: Float,
) {
    val rulerPx = RULER_HEIGHT_DP * densityPx
    val lanePx = TRACK_HEIGHT_DP * densityPx
    val gapPx = TRACK_GAP_DP * densityPx
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return

    val durationMs = project.durationMs().coerceAtLeast(1L)
    val endSec = (offsetSec + width / pps).coerceAtMost(durationMs / 1000f + 2f)

    // Ruler ticks and labels.
    val step = when {
        pps >= 320f -> 0.25f
        pps >= 160f -> 0.5f
        pps >= 80f -> 1f
        pps >= 40f -> 2f
        else -> 5f
    }
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF93A4BE.toInt()
        textSize = 10.sp.toPx()
    }
    drawRect(
        color = Palette.SurfaceHi.copy(alpha = 0.35f),
        topLeft = Offset.Zero,
        size = Size(width, rulerPx),
    )
    var tick = (offsetSec / step).toInt() * step
    while (tick <= endSec) {
        val x = (tick - offsetSec) * pps
        if (x >= 0f && x <= width) {
            val major = abs(tick % 5f) < 0.001f
            drawLine(
                color = Palette.Muted.copy(alpha = if (major) 0.6f else 0.3f),
                start = Offset(x, if (major) 2f else rulerPx * 0.5f),
                end = Offset(x, rulerPx),
                strokeWidth = 1f,
            )
            if (major) {
                val text = formatTimelineTime((tick * 1000).roundToLong())
                drawContext.canvas.nativeCanvas.drawText(text, x + 3f, rulerPx - 5f, labelPaint)
            }
        }
        tick += step
    }

    project.tracks.forEachIndexed { index, track ->
        val top = rulerPx + index * (lanePx + gapPx)
        val laneColor = laneColor(track.kind)
        drawRoundRect(
            color = Palette.Surface.copy(alpha = 0.28f),
            topLeft = Offset(0f, top),
            size = Size(width, lanePx),
            cornerRadius = CornerRadius(6f * densityPx),
        )
        val trackAlpha = if (track.visible) 1f else 0.35f
        track.clips.sortedBy { it.timelineStartMs }.forEach { clip ->
            val durationSec = clip.durationMs() / 1000f
            if (durationSec <= 0f) return@forEach
            val left = (clip.timelineStartMs / 1000f - offsetSec) * pps
            val right = (clip.timelineStartMs / 1000f + durationSec - offsetSec) * pps
            if (right < 0f || left > width) return@forEach
            val x = left.coerceAtLeast(0f)
            val clipWidth = (right.coerceAtMost(width) - x).coerceAtLeast(3f)
            val inset = 3f * densityPx
            val clipTop = top + inset
            val clipHeight = lanePx - inset * 2f
            val selected = clip.id == selectedClipId
            drawRoundRect(
                color = laneColor.copy(alpha = (if (selected) 0.55f else 0.30f) * trackAlpha),
                topLeft = Offset(x, clipTop),
                size = Size(clipWidth, clipHeight),
                cornerRadius = CornerRadius(6f * densityPx),
            )
            drawRoundRect(
                color = laneColor.copy(alpha = 0.9f * trackAlpha),
                topLeft = Offset(x, clipTop),
                size = Size(clipWidth, clipHeight),
                cornerRadius = CornerRadius(6f * densityPx),
                style = Stroke(width = (if (selected) 2f else 1f) * densityPx),
            )
            if (clipWidth > 26f * densityPx) {
                val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFECF4FF.toInt()
                    textSize = 10.sp.toPx()
                }
                drawContext.canvas.nativeCanvas.save()
                drawContext.canvas.nativeCanvas.clipRect(
                    x + 4f * densityPx,
                    clipTop,
                    x + clipWidth - 4f * densityPx,
                    clipTop + clipHeight,
                )
                drawContext.canvas.nativeCanvas.drawText(
                    clipLabel(clip),
                    x + 6f * densityPx,
                    clipTop + clipHeight * 0.62f,
                    clipPaint,
                )
                drawContext.canvas.nativeCanvas.restore()
            }
            // Trim handles only on wide enough clips (spec §4.1 / issue #2).
            if (selected && clipWidth >= MIN_CLIP_WIDTH_DP * densityPx && !track.locked) {
                val handleW = 3f * densityPx
                drawRect(
                    color = Palette.Accent,
                    topLeft = Offset(x, clipTop + clipHeight * 0.2f),
                    size = Size(handleW, clipHeight * 0.6f),
                )
                drawRect(
                    color = Palette.Accent,
                    topLeft = Offset(x + clipWidth - handleW, clipTop + clipHeight * 0.2f),
                    size = Size(handleW, clipHeight * 0.6f),
                )
            }
        }
    }

    snapGuide?.let { guide ->
        val x = (guide.timeMs / 1000f - offsetSec) * pps
        if (x in 0f..width) {
            drawLine(
                color = when (guide.kind) {
                    SnapKind.PLAYHEAD -> Palette.Accent
                    SnapKind.CLIP_EDGE -> Palette.Accent2
                    SnapKind.WHOLE_SECOND -> Palette.Audio
                    SnapKind.BEAT -> Palette.Vault
                },
                start = Offset(x, rulerPx),
                end = Offset(x, height),
                strokeWidth = 1f * densityPx,
            )
        }
    }

    val playheadX = (playheadMs / 1000f - offsetSec) * pps
    if (playheadX in 0f..width) {
        drawLine(
            color = Palette.Accent,
            start = Offset(playheadX, 0f),
            end = Offset(playheadX, height),
            strokeWidth = 1.5f * densityPx,
        )
        drawCircle(
            color = Palette.Accent,
            radius = 4f * densityPx,
            center = Offset(playheadX, 4f * densityPx),
        )
    }
}

/** Header column: one row per track, drag a row vertically to reorder. */
@Composable
private fun TrackHeaders(
    tracks: List<Track>,
    headerWidth: androidx.compose.ui.unit.Dp,
    trackHeight: androidx.compose.ui.unit.Dp,
    trackGap: androidx.compose.ui.unit.Dp,
    rulerHeight: androidx.compose.ui.unit.Dp,
    densityPx: Float,
    haptics: HapticFeedback,
    onToggleMute: (Track) -> Unit,
    onToggleVisible: (Track) -> Unit,
    onToggleLock: (Track) -> Unit,
    onReorder: (List<String>) -> Unit,
) {
    val tracksState by rememberUpdatedState(tracks)
    val cellHeightPx = trackHeight.value * densityPx
    Column(Modifier.width(headerWidth).fillMaxHeight()) {
        Spacer(Modifier.height(rulerHeight))
        tracks.forEachIndexed { index, track ->
            TrackHeaderCell(
                track = track,
                // Number tracks within their own kind (V1/V2, 文字 1, …).
                index = tracks.take(index + 1).count { it.kind == track.kind } - 1,
                onToggleMute = { onToggleMute(track) },
                onToggleVisible = { onToggleVisible(track) },
                onToggleLock = { onToggleLock(track) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .padding(bottom = trackGap)
                    .pointerInput(track.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalDy = 0f
                            var dragged = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                totalDy = change.position.y - down.position.y
                                if (!dragged && abs(totalDy) > viewConfiguration.touchSlop) {
                                    dragged = true
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                if (dragged) event.changes.forEach { it.consume() }
                            }
                            if (!dragged) return@awaitEachGesture
                            val current = tracksState
                            val from = current.indexOfFirst { it.id == track.id }
                            if (from < 0) return@awaitEachGesture
                            val target = (from + (totalDy / cellHeightPx).roundToLong().toInt())
                                .coerceIn(0, current.size - 1)
                            if (target == from) return@awaitEachGesture
                            val ids = current.map { it.id }.toMutableList()
                            val moved = ids.removeAt(from)
                            ids.add(target, moved)
                            onReorder(ids)
                        }
                    },
            )
        }
    }
}

@Composable
private fun TrackHeaderCell(
    track: Track,
    index: Int,
    onToggleMute: () -> Unit,
    onToggleVisible: () -> Unit,
    onToggleLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Surface.copy(alpha = 0.45f))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = trackIcon(track.kind),
            style = MaterialTheme.typography.labelSmall,
            color = laneColor(track.kind),
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = track.name ?: defaultTrackName(track.kind, index),
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Ink,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        HeaderToggle(
            label = "M",
            active = track.muted,
            description = if (track.muted) "取消静音" else "静音",
            onClick = onToggleMute,
        )
        HeaderToggle(
            label = if (track.visible) "👁" else "—",
            active = !track.visible,
            description = if (track.visible) "隐藏轨道" else "显示轨道",
            onClick = onToggleVisible,
        )
        HeaderToggle(
            label = if (track.locked) "🔒" else "🔓",
            active = track.locked,
            description = if (track.locked) "解锁轨道" else "锁定轨道",
            onClick = onToggleLock,
        )
    }
}

@Composable
private fun HeaderToggle(label: String, active: Boolean, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

@Composable
private fun SnapChip(active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = "磁吸",
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

@Composable
private fun TrimThumbnail(
    clip: Clip?,
    atMs: Long,
    loader: ThumbnailLoader?,
    modifier: Modifier = Modifier,
) {
    val path = clip?.sourcePath.orEmpty()
    if (clip == null || path.isBlank() || loader == null || isImagePath(path)) return
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path, atMs) {
        bitmap = null
        delay(THUMB_DEBOUNCE_MS)
        bitmap = withTimeoutOrNull(1_500L) { loader(path, atMs) }
    }
    bitmap?.let { frame ->
        androidx.compose.foundation.Image(
            bitmap = frame.asImageBitmap(),
            contentDescription = "裁剪帧预览",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(TRIM_THUMB_WIDTH_DP.dp, TRIM_THUMB_HEIGHT_DP.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
    }
}

private fun isImagePath(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase() in
        setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")

private fun clipLabel(clip: Clip): String = when {
    clip.text != null -> clip.text.text.ifBlank { "文字" }
    clip.stickerPath != null -> "贴纸"
    else -> clip.sourcePath.substringAfterLast('/')
}

internal fun trackIcon(kind: TrackKind): String = when (kind) {
    TrackKind.VIDEO -> "V"
    TrackKind.AUDIO -> "A"
    TrackKind.TEXT -> "T"
    TrackKind.STICKER -> "S"
}

internal fun defaultTrackName(kind: TrackKind, index: Int): String = when (kind) {
    TrackKind.VIDEO -> "V${index + 1}"
    TrackKind.AUDIO -> "A${index + 1}"
    TrackKind.TEXT -> "文字 ${index + 1}"
    TrackKind.STICKER -> "贴纸 ${index + 1}"
}

internal fun laneColor(kind: TrackKind): Color = when (kind) {
    TrackKind.VIDEO -> Palette.Accent2
    TrackKind.AUDIO -> Palette.Vault
    TrackKind.TEXT -> Palette.Accent
    TrackKind.STICKER -> Palette.Audio
}

private enum class Zone { LEFT, MIDDLE, RIGHT }

/**
 * All timeline gestures in one pointer scope so pinch-zoom, pan, drag, trim,
 * scrub and long-press cannot fight over the same event stream. State and
 * callbacks are read through lambdas so the gesture survives recomposition.
 */
private suspend fun PointerInputScope.timelineGestures(
    ppsProvider: () -> Float,
    setPps: (Float) -> Unit,
    offsetProvider: () -> Float,
    setOffset: (Float) -> Unit,
    projectProvider: () -> Project,
    selectedClipId: () -> String?,
    playheadProvider: () -> Long,
    snapEnabled: () -> Boolean,
    thresholdPx: Float,
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onSeekStart: () -> Unit,
    onSeekEnd: () -> Unit,
    onEditClip: (Clip) -> Unit,
    onTrimPreview: (TrimPreview?) -> Unit,
    onTrimRejected: () -> Unit,
    onLongPressClip: (Clip) -> Unit,
    onSnap: (SnapResult) -> Unit,
    onClearSnap: () -> Unit,
    onZoomLabel: (String) -> Unit,
    onPanEnd: (Float) -> Unit,
) {
    val rulerPx = RULER_HEIGHT_DP.dp.toPx()
    val trackPx = TRACK_HEIGHT_DP.dp.toPx()
    val gapPx = TRACK_GAP_DP.dp.toPx()
    val edgePx = 14.dp.toPx()
    val minClipPx = MIN_CLIP_WIDTH_DP.dp.toPx()
    val slop = viewConfiguration.touchSlop

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val ppsAtDown = ppsProvider()
        val offsetAtDown = offsetProvider()
        val projectAtDown = projectProvider()
        val ruler = down.position.y < rulerPx

        fun trackAt(y: Float): Track? {
            if (y < rulerPx) return null
            val laneIndex = ((y - rulerPx) / (trackPx + gapPx)).toInt()
            val within = (y - rulerPx) - laneIndex * (trackPx + gapPx)
            return projectAtDown.tracks.getOrNull(laneIndex)?.takeIf { within < trackPx }
        }

        fun timeAt(x: Float): Long =
            ((offsetAtDown + x / ppsAtDown) * 1000f).roundToLong().coerceAtLeast(0L)

        val track = trackAt(down.position.y)
        val hit: Clip? = track?.let { t ->
            val tMs = timeAt(down.position.x)
            t.clips.lastOrNull { tMs >= it.timelineStartMs && tMs < it.endMs() }
        }
        val locked = track?.locked == true
        val zone: Zone? = if (hit != null && !locked) {
            val left = (hit.timelineStartMs / 1000f - offsetAtDown) * ppsAtDown
            val right = (hit.endMs() / 1000f - offsetAtDown) * ppsAtDown
            when {
                right - left < minClipPx -> Zone.MIDDLE
                abs(down.position.x - left) <= edgePx -> Zone.LEFT
                abs(down.position.x - right) <= edgePx -> Zone.RIGHT
                else -> Zone.MIDDLE
            }
        } else {
            null
        }
        val mode = when {
            ruler -> DragMode.SEEK
            zone == Zone.LEFT -> DragMode.TRIM_LEFT
            zone == Zone.RIGHT -> DragMode.TRIM_RIGHT
            hit != null -> DragMode.MOVE
            else -> DragMode.PAN
        }
        var origin = hit
        var last = down.position
        var totalDx = 0f
        var moved = false
        var zoomed = false
        var seekNotified = false
        var trimRejected = false
        val velocityTracker = VelocityTracker()
        velocityTracker.addPosition(down.uptimeMillis, down.position)

        // Race the first pointer event against the long-press timeout: a still
        // finger past the timeout means long-press, anything earlier is a tap
        // or drag. This keeps the up event for the tap path.
        val first = withTimeoutOrNull(LONG_PRESS_MS) { awaitPointerEvent() }
        if (first == null) {
            while (true) {
                val released = awaitPointerEvent()
                if (released.changes.none { it.pressed }) break
            }
            if (hit != null) {
                onSelect(hit)
                onLongPressClip(hit)
            }
            return@awaitEachGesture
        }

        var event: androidx.compose.ui.input.pointer.PointerEvent = first
        while (true) {
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            velocityTracker.addPosition(event.changes.first().uptimeMillis, event.changes.first().position)

            if (pressed.size >= 2) {
                // Pinch: keep the time under the previous centroid fixed.
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = false)
                val oldPps = ppsProvider()
                val nextPps = TimelineZoom.scaledPxPerSec(oldPps, zoom)
                val anchor = TimelineZoom.anchorTime(offsetProvider(), oldPps, centroid.x)
                val maxOffset = TimelineZoom.maxOffsetSec(projectProvider().durationMs())
                val nextOffset = (anchor - centroid.x / nextPps - pan.x / nextPps)
                    .coerceIn(0f, maxOffset)
                if (abs(nextPps - oldPps) > 0.01f) {
                    setPps(nextPps)
                    setOffset(nextOffset)
                    onZoomLabel("${nextPps.roundToLong()} px/秒")
                } else if (pan.x != 0f) {
                    setOffset(nextOffset)
                }
                moved = true
                zoomed = true
                event.changes.forEach { it.consume() }
                event = awaitPointerEvent()
                continue
            }
            if (zoomed) {
                // One finger left after a pinch: don't jump, just wait out.
                last = pressed.first().position
                event = awaitPointerEvent()
                continue
            }

            val change = pressed.first()
            val delta = change.position - last
            last = change.position
            totalDx += delta.x
            if (!moved && abs(totalDx) > slop) {
                moved = true
                if (mode == DragMode.SEEK) {
                    onSeekStart()
                    seekNotified = true
                }
            }
            if (moved) {
                when (mode) {
                    DragMode.PAN -> {
                        val maxOffset = TimelineZoom.maxOffsetSec(projectProvider().durationMs())
                        setOffset((offsetProvider() - delta.x / ppsProvider()).coerceIn(0f, maxOffset))
                    }
                    DragMode.SEEK -> onSeek(
                        ((offsetProvider() + change.position.x / ppsProvider()) * 1000f)
                            .roundToLong().coerceIn(0L, projectProvider().durationMs()),
                    )
                    DragMode.MOVE, DragMode.TRIM_LEFT, DragMode.TRIM_RIGHT -> {
                        val base = origin
                        if (base != null && projectProvider().trackOf(base.id)?.locked != true) {
                            val maySnap = snapEnabled() &&
                                (mode == DragMode.MOVE || mode == DragMode.TRIM_LEFT ||
                                    mode == DragMode.TRIM_RIGHT)
                            val snap = if (maySnap) {
                                val edgeMs = when (mode) {
                                    DragMode.TRIM_RIGHT -> base.endMs() + pxToMs(totalDx, ppsProvider())
                                    DragMode.TRIM_LEFT -> base.timelineStartMs + pxToMs(totalDx, ppsProvider())
                                    else -> base.timelineStartMs + pxToMs(totalDx, ppsProvider())
                                }
                                SnapEngine.snap(
                                    timeMs = edgeMs,
                                    project = projectProvider(),
                                    playheadMs = playheadProvider(),
                                    thresholdPx = thresholdPx,
                                    pxPerSec = ppsProvider(),
                                    enabled = true,
                                    excludeClipId = base.id,
                                )
                            } else {
                                null
                            }
                            val updated = dragClip(
                                clip = base,
                                mode = mode,
                                dxPx = totalDx,
                                pps = ppsProvider(),
                                snapTarget = snap,
                            )
                            if (updated == base) {
                                if (mode != DragMode.MOVE && !trimRejected) {
                                    trimRejected = true
                                    onTrimRejected()
                                }
                            } else {
                                trimRejected = false
                                origin = updated
                                totalDx = 0f
                                onEditClip(updated)
                                if (mode != DragMode.MOVE) {
                                    onTrimPreview(
                                        TrimPreview(
                                            clipId = updated.id,
                                            atMs = updated.timelineStartMs,
                                            sourceMs = if (mode == DragMode.TRIM_LEFT) updated.inMs else updated.outMs,
                                        ),
                                    )
                                }
                                // Haptic on entering a new target, not on every
                                // pixel of a drag that stays snapped.
                                if (snap != null && snap != lastSnap) onSnap(snap)
                                if (snap == null) onClearSnap()
                                lastSnap = snap
                            }
                        }
                    }
                }
                change.consume()
            }
            event = awaitPointerEvent()
        }

        if (seekNotified) onSeekEnd()
        lastSnap = null
        if (mode == DragMode.PAN && moved) {
            onPanEnd(velocityTracker.calculateVelocity().x)
        }
        onTrimPreview(null)
        onClearSnap()

        if (!moved) {
            when {
                mode == DragMode.SEEK ->
                    onSeek(timeAt(down.position.x).coerceAtMost(projectProvider().durationMs()))
                hit != null -> onSelect(hit)
                else -> {
                    onSelect(null)
                    onSeek(timeAt(down.position.x).coerceAtMost(projectProvider().durationMs()))
                }
            }
        } else if (mode == DragMode.MOVE || mode == DragMode.TRIM_LEFT) {
            val edited = origin
            if (edited != null && selectedClipId() != edited.id) onSelect(edited)
        }
    }
}

/**
 * Applies one pointer delta to [clip]. [snapTarget], when present, is where the
 * moving edge should land (computed by the gesture through [SnapEngine]);
 * trims keep the opposite edge fixed and return [clip] unchanged when the
 * result would be shorter than 100 ms (the UI bounces and toasts).
 */
internal fun dragClip(
    clip: Clip,
    mode: DragMode,
    dxPx: Float,
    pps: Float,
    snapTarget: SnapResult? = null,
): Clip {
    val dtMs = pxToMs(dxPx, pps)
    fun snapTime(t: Long): Long = snapTarget?.timeMs ?: t.coerceAtLeast(0L)

    val minDuration = MIN_CLIP_DURATION_MS
    val speed = clip.speed.coerceAtLeast(0.25f)
    return when (mode) {
        DragMode.MOVE -> {
            val start = snapTime(clip.timelineStartMs + dtMs).coerceAtLeast(0L)
            clip.copy(timelineStartMs = start)
        }
        DragMode.TRIM_LEFT -> {
            val requested = clip.timelineStartMs + dtMs
            if (clip.endMs() - requested < minDuration) return clip
            val newStart = snapTime(requested).coerceIn(0L, clip.endMs() - minDuration)
            if (clip.sourcePath.isBlank()) {
                val end = clip.endMs()
                clip.copy(timelineStartMs = newStart, outMs = end - newStart)
            } else {
                val deltaSource = ((newStart - clip.timelineStartMs) * speed).roundToLong()
                val newIn = (clip.inMs + deltaSource).coerceIn(0L, clip.outMs - minDuration)
                val effectiveStart = clip.timelineStartMs +
                    ((newIn - clip.inMs) / speed.toDouble()).roundToLong()
                clip.copy(timelineStartMs = effectiveStart, inMs = newIn)
            }
        }
        DragMode.TRIM_RIGHT -> {
            val requested = clip.endMs() + dtMs
            if (requested - clip.timelineStartMs < minDuration) return clip
            val newEnd = snapTime(requested).coerceAtLeast(clip.timelineStartMs + minDuration)
            if (clip.sourcePath.isBlank()) {
                clip.copy(outMs = clip.inMs + (newEnd - clip.timelineStartMs))
            } else {
                val deltaSource = ((newEnd - clip.endMs()) * speed).roundToLong()
                clip.copy(outMs = (clip.outMs + deltaSource).coerceAtLeast(clip.inMs + minDuration))
            }
        }
        else -> clip
    }
}

/** Converts a horizontal pixel delta to timeline milliseconds. */
internal fun pxToMs(dxPx: Float, pps: Float): Long =
    (dxPx / pps.coerceAtLeast(1f) * 1000f).roundToLong()

/** Most recent snap outcome for the current drag, used to avoid haptic spam. */
private var lastSnap: SnapResult? = null
