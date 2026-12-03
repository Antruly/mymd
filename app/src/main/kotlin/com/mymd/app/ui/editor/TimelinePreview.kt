package com.mymd.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.Canvas as ComposeCanvas
import com.mymd.app.model.Project
import com.mymd.app.model.overlaysAt
import com.mymd.app.ui.components.drawStickerOverlay
import com.mymd.app.ui.components.drawTextOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToLong

/** Letterboxed picture area plus overlays, the gap timecode and the clock. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TimelinePreview(
    project: Project,
    playback: TimelinePlayback,
    onPictureSize: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
) {
    val player = playback.player
    val bitmaps = remember { mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>() }
    val playhead by rememberUpdatedState(playback.playheadMs)
    val projectState by rememberUpdatedState(project)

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

            ComposeCanvas(Modifier.fillMaxSize()) {
                if (size.width <= 0f || size.height <= 0f) return@ComposeCanvas
                val reference = project.height.toFloat().coerceAtLeast(1f)
                overlayClips.forEach { clip ->
                    val cx = (0.5f + clip.transform.x).coerceIn(0f, 1f)
                    val cy = (0.5f + clip.transform.y).coerceIn(0f, 1f)
                    val text = clip.text
                    if (text != null && text.text.isNotBlank()) {
                        drawTextOverlay(
                            text = text.text,
                            centerX = cx,
                            centerY = cy,
                            sizePx = text.sizePx,
                            colorHex = text.colorHex,
                            alpha = clip.transform.alpha,
                            previewHeight = size.height,
                            referenceHeightPx = reference,
                            bold = text.bold,
                        )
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
