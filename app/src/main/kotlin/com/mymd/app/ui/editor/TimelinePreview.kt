package com.mymd.app.ui.editor

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.Canvas as ComposeCanvas
import com.mymd.app.model.Project
import com.mymd.app.model.durationMs
import com.mymd.app.model.overlaysAt
import com.mymd.app.model.trackOf
import com.mymd.app.model.videoClipAt
import com.mymd.app.model.visibleVideoTrack
import com.mymd.app.model.videoClips
import com.mymd.app.ui.components.drawStickerOverlay
import com.mymd.app.ui.components.drawTextOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Player state for the timeline preview: a timeline clock advances the
 * playhead, while a single ExoPlayer shows whichever VIDEO clip is under it.
 * The clock owns time so gaps, photos and speed changes all stay in sync with
 * the timeline strip.
 */
class TimelinePlayback(val player: ExoPlayer) {

    var playheadMs by mutableStateOf(0L)
        private set

    var playing by mutableStateOf(false)
        private set

    var activeClipId by mutableStateOf<String?>(null)
        private set

    /** Non-null while a still photo occupies the active clip. */
    var activeImagePath by mutableStateOf<String?>(null)
        private set

    /** Muted track ids, for overlays that carry audio (currently only the video track). */
    var mutedTrackIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** True while the user is scrubbing the ruler with [pauseOnScrub] on. */
    private var scrubPaused = false

    private var appliedSpeed = 1f
    private var appliedVolume = 1f
    private var lastTickNanos = 0L

    /** Advances the clock; returns true while playback should continue. */
    fun tick(project: Project, elapsedMs: Long): Boolean {
        if (!playing) return false
        val total = project.durationMs()
        if (total <= 0L) return false
        val next = (playheadMs + elapsedMs).coerceAtMost(total)
        playheadMs = next
        sync(project)
        if (next >= total) {
            pause()
            return false
        }
        return true
    }

    fun play(project: Project) {
        if (project.durationMs() <= 0L) return
        if (playheadMs >= project.durationMs()) playheadMs = 0L
        playing = true
        player.playWhenReady = true
        sync(project, forceSeek = true)
        lastTickNanos = System.nanoTime()
    }

    fun pause() {
        scrubPaused = false
        playing = false
        player.pause()
        player.playWhenReady = false
    }

    fun toggle(project: Project) {
        if (playing) pause() else play(project)
    }

    /**
     * Called when a ruler scrub starts. Pauses playback when [pauseOnScrub]
     * is on and remembers whether it was playing so [endScrub] can resume.
     */
    fun beginScrub(project: Project, pauseOnScrub: Boolean) {
        scrubPaused = false
        if (pauseOnScrub && playing) {
            pause()
            scrubPaused = true
        }
    }

    /** Resumes playback that [beginScrub] interrupted. */
    fun endScrub(project: Project) {
        if (scrubPaused) {
            scrubPaused = false
            play(project)
        }
    }

    /** Jump to [positionMs] and keep the current play/pause state. */
    fun seek(project: Project, positionMs: Long) {
        playheadMs = positionMs.coerceIn(0L, project.durationMs())
        sync(project, forceSeek = true)
    }

    fun elapsedSinceLastTickMs(): Long {
        val now = System.nanoTime()
        if (lastTickNanos == 0L) {
            lastTickNanos = now
            return 0L
        }
        val delta = (now - lastTickNanos) / 1_000_000L
        lastTickNanos = now
        return delta.coerceIn(0L, 250L)
    }

    /** Makes the player show the clip under the playhead at the right offset. */
    fun sync(project: Project, forceSeek: Boolean = false) {
        // A hidden video track must not show pixels in the preview.
        val clip = if (project.visibleVideoTrack() == null) null else project.videoClipAt(playheadMs)
        mutedTrackIds = project.tracks.filter { it.muted }.map { it.id }.toSet()
        if (clip == null) {
            if (activeClipId != null) {
                player.pause()
                activeClipId = null
                activeImagePath = null
            }
            return
        }
        if (isImage(clip.sourcePath)) {
            if (activeClipId != null) player.pause()
            activeClipId = clip.id
            activeImagePath = clip.sourcePath
            return
        }
        activeImagePath = null
        val offset = ((playheadMs - clip.timelineStartMs) * clip.speed.toDouble()).toLong().coerceAtLeast(0L)
        if (activeClipId != clip.id) {
            activeClipId = clip.id
            player.setMediaItem(
                ExoMediaItem.Builder()
                    .setUri(Uri.fromFile(File(clip.sourcePath)))
                    .setClippingConfiguration(
                        ExoMediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.inMs)
                            .setEndPositionMs(clip.outMs)
                            .build(),
                    )
                    .build(),
            )
            player.prepare()
            player.seekTo(offset)
        } else if (forceSeek || abs(player.currentPosition - offset) > 400L) {
            player.seekTo(offset)
        }
        appliedSpeed = clip.speed.coerceIn(0.25f, 4f)
        val clipTrack = project.trackOf(clip.id)
        appliedVolume = if (clipTrack?.muted == true) 0f else clip.volume.coerceIn(0f, 1f)
        player.playbackParameters = PlaybackParameters(appliedSpeed)
        player.volume = appliedVolume
        player.playWhenReady = playing
    }

    /** Re-syncs after an edit without moving the playhead. */
    fun resync(project: Project) {
        if (activeClipId != null && project.videoClips().none { it.id == activeClipId }) {
            player.stop()
            activeClipId = null
            activeImagePath = null
        }
        sync(project, forceSeek = true)
    }

    fun release() {
        playing = false
        player.release()
    }

    private fun isImage(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    }
}

/** Letterboxed picture area plus text/sticker overlays and the transport clock. */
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

    // Drives the timeline clock; also reloads the player when the clip changes.
    LaunchedEffect(playback) {
        while (isActive) {
            if (playback.playing) {
                val elapsed = playback.elapsedSinceLastTickMs()
                playback.tick(projectState, elapsed)
            } else {
                playback.elapsedSinceLastTickMs()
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
        modifier = modifier.background(androidx.compose.ui.graphics.Color.Black),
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
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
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

    // Keep the preview in step with the clock even when paused (scrubbing).
    LaunchedEffect(playhead, project, playback.playing) {
        if (!playback.playing) playback.sync(project, forceSeek = true)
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
