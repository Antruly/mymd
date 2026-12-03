package com.mymd.app.ui.editor

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.mymd.app.model.Clip
import com.mymd.app.model.MAX_CLIP_SPEED
import com.mymd.app.model.MIN_CLIP_SPEED
import com.mymd.app.model.PipPlacement
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.pipClipAt
import com.mymd.app.render.RenderArbiter
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Second player for the picture-in-picture track (issue #11).
 *
 * The editor preview plays the base video track on [TimelinePlayback]; this
 * class drives one extra [ExoPlayer] for whichever clip is on the second
 * video track at the shared playhead. It does not own a clock: [sync] is
 * called from the same UI tick as the main preview, so both layers stay on
 * one timeline clock. The PIP player is silent — track audio mixing is the
 * job of the #12 compositor pipeline.
 */
@UnstableApi
class PipPlayback(context: Context) {

    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        repeatMode = ExoPlayer.REPEAT_MODE_OFF
        volume = 0f
    }

    /** Clip currently prepared on [player], or null when no PIP is visible. */
    var activeClipId: String? by mutableStateOf(null)
        private set

    /** Still image shown instead of a player frame, for photo PIP clips. */
    var activeImagePath: String? by mutableStateOf(null)
        private set

    var activeTrackId: String? by mutableStateOf(null)
        private set

    private var lastSyncMs = -1L
    private var lastPlaying = false
    private var appliedSpeed = 1f
    private var map: TimelineMap? = null
    private var mapTrackId: String? = null

    /**
     * Aligns the PIP player with [project] at [playheadMs]. Outside the PIP
     * clip it stops and reports null state so the overlay layer hides.
     */
    fun sync(project: Project, playheadMs: Long, playing: Boolean) {
        // During a GL export the preview must not hold decoders of its own
        // (issue #12c). The pip player is only used by the ExoPlayer backend;
        // the GL backend composites the PIP track itself, so idling it here is
        // safe and frees its decoder for the export.
        if (!RenderArbiter.previewMayOpenDecoders()) {
            idle()
            return
        }
        val placement = project.pipClipAt(playheadMs)
        if (placement == null) {
            idle()
            return
        }
        val placed = mapFor(placement.track).clipAt(playheadMs)
        if (placed == null) {
            idle()
            return
        }
        val clip = placement.clip
        if (isImage(clip.sourcePath)) {
            player.pause()
            player.playWhenReady = false
            showImage(placement, clip)
            return
        }
        activeImagePath = null
        val offset = placed.let { mapFor(placement.track).toSource(it, playheadMs) - clip.inMs }
            .coerceIn(0L, (clip.outMs - clip.inMs).coerceAtLeast(0L))
        val switched = activeClipId != clip.id || activeTrackId != placement.track.id ||
            lastPlaying != playing
        if (switched) {
            activeClipId = clip.id
            activeTrackId = placement.track.id
            player.setMediaItem(buildMediaItem(clip), /* resetPosition = */ true)
            player.prepare()
            player.seekTo(offset)
        } else if (playing) {
            // The clock is authoritative: correct real drift only.
            if (!player.isPlaying) player.playWhenReady = true
            if (abs(player.currentPosition - offset) > DRIFT_TOLERANCE_MS) {
                player.seekTo(offset)
            }
        } else if (lastSyncMs != playheadMs) {
            // Paused scrubbing seeks immediately; repeated ticks are no-ops.
            player.seekTo(offset)
        }
        player.playWhenReady = playing
        // The PIP picture follows the same timeline clock as the base picture,
        // so its decoder must run at the clip's speed too. The player is muted
        // (PIP layers carry no audio), so pitch does not matter here.
        val speed = clip.speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
        if (appliedSpeed != speed) {
            appliedSpeed = speed
            player.playbackParameters = androidx.media3.common.PlaybackParameters(speed, 1f)
        }
        lastSyncMs = playheadMs
        lastPlaying = playing
    }

    /** Rebuilds clip lookup after a structural edit (same as the main player). */
    fun resync() {
        map = null
        mapTrackId = null
    }

    fun pause() {
        player.pause()
        player.playWhenReady = false
    }

    fun release() {
        player.release()
        activeClipId = null
        activeImagePath = null
        activeTrackId = null
    }

    private fun showImage(placement: PipPlacement, clip: Clip) {
        activeClipId = clip.id
        activeTrackId = placement.track.id
        activeImagePath = clip.sourcePath
    }

    private fun idle() {
        if (activeClipId != null) {
            player.pause()
            player.playWhenReady = false
        }
        activeClipId = null
        activeTrackId = null
        activeImagePath = null
        lastSyncMs = -1L
        lastPlaying = false
    }

    private fun mapFor(track: Track): TimelineMap {
        val cached = map
        if (cached != null && mapTrackId == track.id) return cached
        val fresh = TimelineMap(
            Project(
                id = "pip-${track.id}",
                name = "pip",
                createdAt = 0L,
                updatedAt = 0L,
                tracks = listOf(track),
            ),
        )
        map = fresh
        mapTrackId = track.id
        return fresh
    }

    private fun buildMediaItem(clip: Clip): ExoMediaItem =
        ExoMediaItem.Builder()
            .setUri(Uri.fromFile(File(clip.sourcePath)))
            .setClippingConfiguration(
                ExoMediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.inMs)
                    .setEndPositionMs(clip.outMs)
                    .build(),
            )
            .build()

    private fun isImage(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private companion object {
        /** Real drift allowed before the clock re-seeks the PIP player. */
        const val DRIFT_TOLERANCE_MS = 150L
        val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    }
}
