package com.mymd.app.ui.editor

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TrackKind
import com.mymd.app.model.clipsOf
import com.mymd.app.model.durationMs
import com.mymd.app.model.endMs
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToLong

private val LANE_KINDS = listOf(TrackKind.VIDEO, TrackKind.TEXT, TrackKind.STICKER)
private const val RULER_HEIGHT_DP = 22f
private const val LANE_HEIGHT_DP = 46f
private const val LANE_GAP_DP = 2f
private const val MIN_PPS = 40f
private const val MAX_PPS = 400f

internal enum class DragMode { PAN, SEEK, MOVE, TRIM_LEFT, TRIM_RIGHT }

/**
 * Canvas timeline: ruler plus one row per track, pinch to zoom (40–400 px/s),
 * tap the ruler to seek, drag empty space to scroll, drag clips to move and
 * their edges to trim, long-press for the delete/duplicate menu.
 */
@Composable
fun TimelineStrip(
    project: Project,
    playheadMs: Long,
    selectedClipId: String?,
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onEditClip: (Clip) -> Unit,
    onLongPressClip: (Clip) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pps by remember { mutableFloatStateOf(80f) }
    var offsetSec by remember { mutableFloatStateOf(0f) }
    var zoomLabel by remember { mutableStateOf("") }

    val currentProject by rememberUpdatedState(project)
    val currentSelected by rememberUpdatedState(selectedClipId)
    val onSelectState by rememberUpdatedState(onSelect)
    val onSeekState by rememberUpdatedState(onSeek)
    val onEditState by rememberUpdatedState(onEditClip)
    val onLongPressState by rememberUpdatedState(onLongPressClip)

    val rulerHeight = RULER_HEIGHT_DP.dp
    val laneHeight = LANE_HEIGHT_DP.dp
    val laneGap = LANE_GAP_DP.dp
    val totalHeight = rulerHeight + (laneHeight + laneGap) * LANE_KINDS.size + 6.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight),
    ) {
        Column(
            modifier = Modifier
                .width(30.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(laneGap),
        ) {
            Box(Modifier.height(rulerHeight))
            LANE_KINDS.forEach { kind ->
                Box(
                    modifier = Modifier.height(laneHeight),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = laneLabel(kind),
                        style = MaterialTheme.typography.labelSmall,
                        color = when (kind) {
                            TrackKind.VIDEO -> Palette.Accent2
                            TrackKind.TEXT -> Palette.Accent
                            else -> Palette.Audio
                        },
                    )
                }
            }
        }
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(8.dp))
                .background(Palette.SurfaceHi.copy(alpha = 0.45f))
                .pointerInput(Unit) {
                    timelineGestures(
                        ppsProvider = { pps },
                        setPps = { pps = it },
                        offsetProvider = { offsetSec },
                        setOffset = { offsetSec = it },
                        currentProject = { currentProject },
                        selectedClipId = { currentSelected },
                        onSelect = { onSelectState(it) },
                        onSeek = { onSeekState(it) },
                        onEditClip = { onEditState(it) },
                        onLongPressClip = { onLongPressState(it) },
                        onZoomLabel = { zoomLabel = it },
                    )
                },
        ) {
            val density = this.density
            val rulerPx = RULER_HEIGHT_DP * density
            val lanePx = LANE_HEIGHT_DP * density
            val gapPx = LANE_GAP_DP * density
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas

            val second = pps * 1f
            val projectDuration = project.durationMs().coerceAtLeast(1L)
            val endSec = (offsetSec + width / pps).coerceAtMost(projectDuration / 1000f + 1f)

            // Ruler ticks and labels.
            val step = when {
                pps >= 240f -> 0.5f
                pps >= 90f -> 1f
                pps >= 45f -> 2f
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
                    if (major && second > 0f) {
                        val text = formatTimelineTime((tick * 1000).toLong())
                        drawContext.canvas.nativeCanvas.drawText(text, x + 3f, rulerPx - 5f, labelPaint)
                    }
                }
                tick += step
            }

            // Lane backgrounds.
            LANE_KINDS.forEachIndexed { index, _ ->
                val top = rulerPx + index * (lanePx + gapPx)
                drawRoundRect(
                    color = Palette.Surface.copy(alpha = 0.28f),
                    topLeft = Offset(0f, top),
                    size = Size(width, lanePx),
                    cornerRadius = CornerRadius(6f * density),
                )
            }

            // Clips.
            LANE_KINDS.forEachIndexed { laneIndex, kind ->
                val laneTop = rulerPx + laneIndex * (lanePx + gapPx)
                val laneBottom = laneTop + lanePx
                project.clipsOf(kind).forEach { clip ->
                    val startSec = clip.timelineStartMs / 1000f
                    val durationSec = clip.durationMs() / 1000f
                    if (durationSec <= 0f) return@forEach
                    val left = (startSec - offsetSec) * pps
                    val right = (startSec + durationSec - offsetSec) * pps
                    if (right < 0f || left > width) return@forEach
                    val x = left.coerceAtLeast(0f)
                    val clipWidth = (right.coerceAtMost(width) - x).coerceAtLeast(3f)
                    val inset = 3f * density
                    val top = laneTop + inset
                    val clipHeight = lanePx - inset * 2f
                    val selected = clip.id == selectedClipId
                    drawRoundRect(
                        color = laneColor(kind).copy(alpha = if (selected) 0.55f else 0.30f),
                        topLeft = Offset(x, top),
                        size = Size(clipWidth, clipHeight),
                        cornerRadius = CornerRadius(6f * density),
                    )
                    drawRoundRect(
                        color = laneColor(kind).copy(alpha = 0.9f),
                        topLeft = Offset(x, top),
                        size = Size(clipWidth, clipHeight),
                        cornerRadius = CornerRadius(6f * density),
                        style = Stroke(width = (if (selected) 2f else 1f) * density),
                    )
                    if (clipWidth > 26f * density) {
                        val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = 0xFFECF4FF.toInt()
                            textSize = 10.sp.toPx()
                        }
                        val label = when {
                            clip.text != null -> clip.text.text.ifBlank { "文字" }
                            clip.stickerPath != null -> "贴纸"
                            else -> clip.sourcePath.substringAfterLast('/')
                        }
                        drawContext.canvas.nativeCanvas.save()
                        drawContext.canvas.nativeCanvas.clipRect(
                            x + 4f * density,
                            top,
                            x + clipWidth - 4f * density,
                            top + clipHeight,
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            label,
                            x + 6f * density,
                            top + clipHeight * 0.62f,
                            clipPaint,
                        )
                        drawContext.canvas.nativeCanvas.restore()
                    }
                    if (selected) {
                        val handleW = 3f * density
                        drawRect(
                            color = Palette.Accent,
                            topLeft = Offset(x, top + clipHeight * 0.2f),
                            size = Size(handleW, clipHeight * 0.6f),
                        )
                        drawRect(
                            color = Palette.Accent,
                            topLeft = Offset(x + clipWidth - handleW, top + clipHeight * 0.2f),
                            size = Size(handleW, clipHeight * 0.6f),
                        )
                    }
                }
                if (laneBottom > height) return@forEachIndexed
            }

            // Playhead line across ruler and lanes.
            val playheadX = (playheadMs / 1000f - offsetSec) * pps
            if (playheadX in 0f..width) {
                drawLine(
                    color = Palette.Accent,
                    start = Offset(playheadX, 0f),
                    end = Offset(playheadX, height),
                    strokeWidth = 1.5f * density,
                )
                drawCircle(
                    color = Palette.Accent,
                    radius = 4f * density,
                    center = Offset(playheadX, 4f * density),
                )
            }
        }
    }

    Text(
        text = if (zoomLabel.isEmpty()) "双指缩放时间轴" else zoomLabel,
        style = MaterialTheme.typography.labelSmall,
        color = Palette.Muted.copy(alpha = if (zoomLabel.isEmpty()) 0.7f else 1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 32.dp, top = 2.dp),
    )
}

private fun laneLabel(kind: TrackKind): String = when (kind) {
    TrackKind.VIDEO -> "视频"
    TrackKind.TEXT -> "文字"
    TrackKind.STICKER -> "贴纸"
    TrackKind.AUDIO -> "音频"
}

private fun laneColor(kind: TrackKind): Color = when (kind) {
    TrackKind.VIDEO -> Palette.Accent2
    TrackKind.TEXT -> Palette.Accent
    TrackKind.STICKER -> Palette.Audio
    TrackKind.AUDIO -> Palette.Vault
}

/** Pixel hit zone inside one clip block. */
private enum class Zone { LEFT, MIDDLE, RIGHT }

/**
 * All timeline gestures in one pointer scope so pinch-zoom, drag and
 * long-press cannot fight over the same event stream. State and callbacks are
 * read through lambdas so the gesture survives recomposition mid-drag.
 */
private suspend fun PointerInputScope.timelineGestures(
    ppsProvider: () -> Float,
    setPps: (Float) -> Unit,
    offsetProvider: () -> Float,
    setOffset: (Float) -> Unit,
    currentProject: () -> Project,
    selectedClipId: () -> String?,
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onEditClip: (Clip) -> Unit,
    onLongPressClip: (Clip) -> Unit,
    onZoomLabel: (String) -> Unit,
) {
    val rulerPx = RULER_HEIGHT_DP.dp.toPx()
    val lanePx = LANE_HEIGHT_DP.dp.toPx()
    val gapPx = LANE_GAP_DP.dp.toPx()
    val edgePx = 14.dp.toPx()
    val slop = viewConfiguration.touchSlop

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val ppsAtDown = ppsProvider()
        val offsetAtDown = offsetProvider()
        val ruler = down.position.y < rulerPx

        fun laneAt(y: Float): TrackKind? {
            LANE_KINDS.forEachIndexed { index, kind ->
                val top = rulerPx + index * (lanePx + gapPx)
                if (y >= top && y < top + lanePx) return kind
            }
            return null
        }

        fun timeAt(x: Float): Long =
            ((offsetAtDown + x / ppsAtDown) * 1000f).roundToLong().coerceAtLeast(0L)

        val kind = if (ruler) null else laneAt(down.position.y)
        val hit: Clip? = kind?.let { k ->
            val t = timeAt(down.position.x)
            currentProject().clipsOf(k).lastOrNull { t >= it.timelineStartMs && t < it.endMs() }
        }
        val zone: Zone? = if (hit != null) {
            val left = (hit.timelineStartMs / 1000f - offsetAtDown) * ppsAtDown
            val right = (hit.endMs() / 1000f - offsetAtDown) * ppsAtDown
            when {
                abs(down.position.x - left) <= edgePx -> Zone.LEFT
                abs(down.position.x - right) <= edgePx -> Zone.RIGHT
                else -> Zone.MIDDLE
            }
        } else {
            null
        }
        var mode = when {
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

        // Race the first pointer event against the long-press timeout: a still
        // finger past the timeout means long-press, anything earlier is a tap
        // or drag. This keeps the up event for the tap path.
        val first = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            awaitPointerEvent()
        }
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
            if (pressed.size >= 2) {
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = false)
                val oldPps = ppsProvider()
                val anchorTime = offsetProvider() + centroid.x / oldPps
                val nextPps = (oldPps * zoom).coerceIn(MIN_PPS, MAX_PPS)
                setPps(nextPps)
                setOffset((anchorTime - centroid.x / nextPps - pan.x / nextPps).coerceAtLeast(0f))
                onZoomLabel("${nextPps.roundToLong()} px/秒")
                zoomed = true
                moved = true
                event.changes.forEach { it.consume() }
                event = awaitPointerEvent()
                continue
            }
            if (zoomed) {
                event = awaitPointerEvent()
                continue
            }
            val change = pressed.first()
            val delta = change.position - last
            last = change.position
            totalDx += delta.x
            if (!moved && abs(totalDx) > slop) moved = true
            if (moved) {
                when (mode) {
                    DragMode.PAN -> setOffset(
                        (offsetProvider() - delta.x / ppsProvider()).coerceAtLeast(0f),
                    )
                    DragMode.SEEK -> {
                        onSeek(
                            ((offsetProvider() * 1000f) + change.position.x / ppsProvider() * 1000f)
                                .roundToLong().coerceAtLeast(0L),
                        )
                    }
                    DragMode.MOVE, DragMode.TRIM_LEFT, DragMode.TRIM_RIGHT -> {
                        val base = origin
                        if (base != null) {
                            val updated = dragClip(
                                clip = base,
                                mode = mode,
                                dxPx = totalDx,
                                pps = ppsProvider(),
                                project = currentProject(),
                            )
                            if (updated != base) {
                                origin = updated
                                totalDx = 0f
                                last = change.position
                                onEditClip(updated)
                            }
                        }
                    }
                }
                change.consume()
            }
            event = awaitPointerEvent()
        }

        if (!moved) {
            if (mode == DragMode.SEEK) {
                onSeek(
                    ((offsetProvider() * 1000f) + down.position.x / ppsProvider() * 1000f)
                        .roundToLong().coerceAtLeast(0L),
                )
            } else if (hit != null) {
                onSelect(hit)
                onSeek(((offsetAtDown + down.position.x / ppsAtDown) * 1000f).roundToLong())
            } else {
                onSelect(null)
            }
        } else if (mode == DragMode.MOVE || mode == DragMode.TRIM_LEFT) {
            val edited = origin
            if (edited != null && selectedClipId() != edited.id) onSelect(edited)
        }
    }
}

/**
 * Applies one pointer delta to [clip]. Timeline positions snap to 100 ms and
 * to neighbouring clip edges; trim moves keep the opposite edge fixed.
 */
internal fun dragClip(
    clip: Clip,
    mode: DragMode,
    dxPx: Float,
    pps: Float,
    project: Project,
): Clip {
    val dtMs = (dxPx / pps * 1000).roundToLong()
    val siblings = project.clipsOf(trackKindOf(clip, project)).filter { it.id != clip.id }
    val snapThresholdMs = (10f / pps * 1000).roundToLong().coerceAtLeast(20L)
    val snapPoints = buildList {
        add(0L)
        siblings.forEach {
            add(it.timelineStartMs)
            add(it.endMs())
        }
    }

    fun snap(t: Long): Long {
        val rounded = snapMs(t)
        val nearest = snapPoints.minByOrNull { abs(it - rounded) }
        return when {
            nearest != null && abs(nearest - rounded) <= snapThresholdMs -> nearest
            else -> rounded
        }
    }

    val minDuration = 100L
    return when (mode) {
        DragMode.MOVE -> clip.copy(timelineStartMs = snap(clip.timelineStartMs + dtMs))
        DragMode.TRIM_LEFT -> {
            if (clip.sourcePath.isBlank()) {
                val end = clip.endMs()
                val start = snap(clip.timelineStartMs + dtMs).coerceIn(0L, end - minDuration)
                clip.copy(timelineStartMs = start, outMs = end - start)
            } else {
                val speed = clip.speed.coerceAtLeast(0.25f)
                val newStart = snap(clip.timelineStartMs + dtMs)
                    .coerceAtLeast(0L)
                    .coerceAtMost(clip.endMs() - minDuration)
                val deltaSource = ((newStart - clip.timelineStartMs) * speed).roundToLong()
                val newIn = (clip.inMs + deltaSource).coerceIn(0L, clip.outMs - minDuration)
                clip.copy(timelineStartMs = newStart, inMs = newIn)
            }
        }
        DragMode.TRIM_RIGHT -> {
            if (clip.sourcePath.isBlank()) {
                clip.copy(outMs = (clip.outMs + dtMs).coerceAtLeast(clip.inMs + minDuration))
            } else {
                val speed = clip.speed.coerceAtLeast(0.25f)
                val deltaSource = (dtMs * speed).roundToLong()
                clip.copy(outMs = (clip.outMs + deltaSource).coerceAtLeast(clip.inMs + minDuration))
            }
        }
        else -> clip
    }
}

private fun trackKindOf(clip: Clip, project: Project): TrackKind =
    project.tracks.firstOrNull { track -> track.clips.any { it.id == clip.id } }?.kind
        ?: when {
            clip.text != null -> TrackKind.TEXT
            clip.stickerPath != null -> TrackKind.STICKER
            else -> TrackKind.VIDEO
        }
