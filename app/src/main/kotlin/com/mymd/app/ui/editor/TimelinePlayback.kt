package com.mymd.app.ui.editor

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.mymd.app.model.Clip
import com.mymd.app.model.MAX_CLIP_SPEED
import com.mymd.app.model.MIN_CLIP_SPEED
import com.mymd.app.model.Project
import com.mymd.app.model.durationMs
import com.mymd.app.model.trackOf
import com.mymd.app.model.videoClips
import com.mymd.app.model.videoTrack
import com.mymd.app.render.RenderArbiter
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One clip placed on the timeline. [startMs] and [endMs] are timeline
 * positions; the clip's source range is `clip.inMs until clip.outMs`.
 */
data class PlacedClip(val clip: Clip, val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Pure mapping between timeline time and source time for the video track.
 * Gaps between clips are preserved: [clipAt] returns null inside them. The
 * class has no Android dependencies so it runs in `testDebugUnitTest`.
 */
class TimelineMap(project: Project) {

    /** Transition-aware placement of the video track (issue #16). */
    val layout: com.mymd.app.model.TransitionLayout =
        com.mymd.app.model.TransitionWindow.layout(project.videoClips())

    /** Overlap windows in effective timeline time. */
    val overlaps: List<com.mymd.app.model.TransitionOverlapView> = layout.overlaps.mapNotNull { o ->
        val prev = layout.clipOf(o.prev.id) ?: return@mapNotNull null
        val next = layout.clipOf(o.next.id) ?: return@mapNotNull null
        com.mymd.app.model.TransitionOverlapView(o, prev, next)
    }

    /** Playing order of the video track, transitions applied, gaps preserved. */
    val clips: List<PlacedClip> = layout.clips.map { PlacedClip(it.clip, it.startMs, it.endMs) }

    /** Furthest clip end, 0 for an empty project. */
    val endMs: Long = clips.maxOfOrNull { it.endMs } ?: 0L

    /**
     * Clip under [timelineMs], half-open `[startMs, endMs)`, or null in a gap.
     * Inside a transition overlap the incoming clip wins, because the preview
     * is already blending it in.
     */
    fun clipAt(timelineMs: Long): PlacedClip? {
        val overlap = overlaps.firstOrNull { timelineMs >= it.startMs && timelineMs < it.endMs }
        if (overlap != null) {
            return clips.firstOrNull { it.clip.id == overlap.next.id }
        }
        return clips.firstOrNull { timelineMs >= it.startMs && timelineMs < it.endMs }
    }

    /** The transition window containing [timelineMs], if any. */
    fun overlapAt(timelineMs: Long): com.mymd.app.model.TransitionOverlapView? =
        overlaps.firstOrNull { timelineMs >= it.startMs && timelineMs < it.endMs }

    /**
     * Timeline position -> source position, honouring [Clip.speed] or a 曲线
     * (issue #70) and `inMs`. Positions before the clip clamp to [Clip.inMs];
     * after it to [Clip.outMs].
     */
    fun toSource(clip: PlacedClip, timelineMs: Long): Long {
        val source = clip.clip
        val offset = (timelineMs - clip.startMs).coerceIn(0L, clip.durationMs)
        val curve = source.speedCurve
        if (curve != null) {
            return (source.inMs + curve.sourceOffsetMs(sourceSpanOf(source), offset))
                .coerceIn(source.inMs, source.outMs)
        }
        return (source.inMs + offset * speedOf(source)).roundToLong()
            .coerceIn(source.inMs, source.outMs)
    }

    /** Source position -> timeline position, the inverse of [toSource]. */
    fun toTimeline(clip: PlacedClip, sourceMs: Long): Long {
        val source = clip.clip
        val clamped = sourceMs.coerceIn(source.inMs, source.outMs)
        val local = clamped - source.inMs
        val curve = source.speedCurve
        if (curve != null) {
            return (clip.startMs + curve.timelineOffsetMs(sourceSpanOf(source), local))
                .coerceIn(clip.startMs, clip.endMs)
        }
        val offset = (local / speedOf(source)).roundToLong()
        return (clip.startMs + offset).coerceIn(clip.startMs, clip.endMs)
    }

    /** Playback rate at [timelineMs] on [clip] (issue #70). */
    fun speedAt(clip: PlacedClip, timelineMs: Long): Float {
        val curve = clip.clip.speedCurve ?: return speedOf(clip.clip).toFloat()
        val offset = (timelineMs - clip.startMs).coerceIn(0L, clip.durationMs)
        return curve.speedAtTimelineOffset(sourceSpanOf(clip.clip), offset)
    }

    /** Empty spans between clips as inclusive millisecond ranges. */
    fun gaps(): List<LongRange> {
        val result = mutableListOf<LongRange>()
        var cursor = 0L
        clips.sortedBy { it.startMs }.forEach { placed ->
            if (placed.startMs > cursor) result += cursor until placed.startMs
            if (placed.endMs > cursor) cursor = placed.endMs
        }
        return result
    }

    /** The gap range containing [timelineMs], if any. */
    fun gapAt(timelineMs: Long): LongRange? =
        gaps().firstOrNull { timelineMs in it }

    /** First clip starting strictly after [timelineMs]. */
    fun nextClipAfter(timelineMs: Long): PlacedClip? =
        clips.firstOrNull { it.startMs > timelineMs }

    private fun speedOf(clip: Clip): Double =
        clip.speed.toDouble().takeIf { it > 0.0 } ?: 1.0

    private fun sourceSpanOf(clip: Clip): Long =
        (clip.outMs - clip.inMs).coerceAtLeast(0L)
}

/**
 * Player state for the timeline preview: a timeline clock advances the
 * playhead, while a single ExoPlayer shows whichever VIDEO clip is under it.
 * The clock owns time so gaps, photos and speed changes stay in sync with the
 * timeline strip. Gapless playback reuses one player and pre-builds the next
 * clipped [ExoMediaItem] while the current clip plays.
 */
@UnstableApi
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

    /** True while the playhead sits in a gap and the preview shows black. */
    var inGap by mutableStateOf(false)
        private set

    /**
     * Covers the player surface with black while a gap is on screen and until
     * the clip after it is ready, so the previous clip's last frame never
     * leaks into the gap or flashes after it.
     */
    var coverPlayer by mutableStateOf(false)
        private set

    /** Spec §12 loop toggle: at [TimelineMap.endMs] go back to 0 and continue. */
    var loop by mutableStateOf(false)

    /** Gates verbose diagnostics; enabled by long-pressing the time label. */
    var debugDiagnostics = false

    val stats = TimelinePlaybackStats()

    /** Muted track ids, for overlays that carry audio (currently only the video track). */
    var mutedTrackIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** True while the user is scrubbing the ruler with [pauseOnScrub] on. */
    private var scrubPaused = false
    private var scrubbing = false
    private var pendingSeekMs: Long? = null
    private var lastSeekNanos = 0L

    private var appliedSpeed = 1f
    private var appliedVolume = 1f
    private var lastTickNanos = 0L

    /** Set on the clip-edge transition so the next [sync] runs instantly. */
    private var settling = false
    private var settleStartedNanos = 0L

    private var map: TimelineMap? = null
    private var mapProject: Project? = null
    private var currentProject: Project? = null

    private var preparedNext: PreparedItem? = null

    /** Next item built even across a gap, so the gap-to-clip swap is instant. */
    private var pendingTransitionItem: PreparedItem? = null

    /**
     * Clip loaded (paused) while its gap plays, so the player is already
     * READY when the gap ends. [pendingClipSeek] seeks it on entry.
     */
    private var preloadedClipId: String? = null
    private var pendingClipSeek = false
    private var switchStartedNanos = 0L
    private var driftSamples = 0
    private var wasInGap = false
    private var coverStartedNanos = 0L

    /** When the player last became READY; the first decoded frame follows. */
    private var renderingSinceNanos = 0L

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && switchStartedNanos != 0L) {
                stats.switchDone((System.nanoTime() - switchStartedNanos) / 1_000_000L)
                switchStartedNanos = 0L
            }
            if (playbackState == Player.STATE_READY) {
                renderingSinceNanos = System.nanoTime()
                settling = false
            }
            if (playbackState == Player.STATE_ENDED) onPlayerEnded()
        }
    }

    init {
        player.addListener(listener)
    }

    /** Advances the clock; returns true while playback should continue. */
    fun tick(project: Project, elapsedMs: Long): Boolean {
        currentProject = project
        if (!playing) {
            pump(project)
            return false
        }
        val map = mapOf(project)
        val total = map.endMs
        if (total <= 0L) return false
        var next = playheadMs + elapsedMs
        if (next >= total) {
            if (!loop) {
                playheadMs = total
                pause()
                sync(project)
                return false
            }
            // Loop: jump back to the start and keep playing (spec §12).
            settleStartedNanos = 0L
            settling = false
            playheadMs = next % total
            sync(project, forceSeek = true)
            return true
        }
        if (settling) {
            // Hold at the clip edge with the last frame still on screen while
            // the next clip readies; the timeout guards a failed prepare.
            if (System.nanoTime() - settleStartedNanos >= SETTLE_MAX_NANOS) {
                settling = false
            }
            sync(project)
            return true
        }
        playheadMs = next
        skipShortGap(map)
        sync(project)
        checkDrift(map)
        return true
    }

    fun play(project: Project) {
        currentProject = project
        val total = mapOf(project).endMs
        if (total <= 0L) return
        if (playheadMs >= total) playheadMs = 0L
        playing = true
        sync(project, forceSeek = true)
        player.playWhenReady = true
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

    /** Applies a seek requested while the ruler is being scrubbed. */
    fun scrubTo(project: Project, positionMs: Long) {
        currentProject = project
        val target = positionMs.coerceIn(0L, mapOf(project).endMs)
        playheadMs = target
        if (!scrubbing) {
            // A tap on the ruler: exact seek, no throttle.
            pendingSeekMs = null
            sync(project, forceSeek = true)
            return
        }
        pendingSeekMs = target
        if (System.nanoTime() - lastSeekNanos >= SCRUB_THROTTLE_NANOS) {
            pendingSeekMs = null
            sync(project, forceSeek = true)
        }
    }

    /**
     * Called when a ruler scrub starts. Pauses playback when [pauseOnScrub]
     * is on and remembers whether it was playing so [endScrub] can resume.
     */
    fun beginScrub(project: Project, pauseOnScrub: Boolean) {
        currentProject = project
        scrubbing = true
        pendingSeekMs = null
        lastSeekNanos = 0L
        scrubPaused = false
        if (pauseOnScrub && playing) {
            pause()
            scrubPaused = true
        }
    }

    /** On release, applies exactly one seek to the final position. */
    fun endScrub(project: Project) {
        scrubbing = false
        pendingSeekMs = null
        currentProject = project
        sync(project, forceSeek = true)
        if (scrubPaused) {
            scrubPaused = false
            play(project)
        }
    }

    /** Flushes a throttled scrub seek; call from the idle UI ticker. */
    fun pump(project: Project) {
        currentProject = project
        if (pendingSeekMs == null) return
        if (System.nanoTime() - lastSeekNanos < SCRUB_THROTTLE_NANOS) return
        // Only the newest target survives; older requests are dropped.
        pendingSeekMs = null
        sync(project, forceSeek = true)
    }

    /** Jump to [positionMs] and keep the current play/pause state. */
    fun seek(project: Project, positionMs: Long) {
        currentProject = project
        pendingSeekMs = null
        playheadMs = positionMs.coerceIn(0L, mapOf(project).endMs)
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

    /** Wall-clock delta since the previous tick, uncapped; used for loop wrap. */
    private fun rawElapsedSinceLastTickMs(): Long {
        val now = System.nanoTime()
        val delta = if (lastTickNanos == 0L) 0L else (now - lastTickNanos) / 1_000_000L
        lastTickNanos = now
        return delta.coerceAtLeast(0L)
    }

    /** Makes the player show the clip under the playhead at the right offset. */
    fun sync(project: Project, forceSeek: Boolean = false) {
        currentProject = project
        // A GL export owns the device's decoder budget (issue #12c): keep the
        // hidden player idle so it does not hold a codec the exporter needs.
        if (!RenderArbiter.previewMayOpenDecoders()) {
            idlePlayer()
            activeClipId = null
            activeImagePath = null
            inGap = false
            coverPlayer = false
            return
        }
        val map = mapOf(project)
        // A hidden base video track must not show pixels in the preview; PIP
        // tracks above it are drawn by PipPlayback (issue #11).
        val visible = project.videoTrack()?.visible == true
        val placed = if (visible) map.clipAt(playheadMs) else null
        mutedTrackIds = project.tracks.filter { it.muted }.map { it.id }.toSet()

        val gapNow = visible && placed == null && map.clips.isNotEmpty() && playheadMs < map.endMs
        if (gapNow && !wasInGap) stats.blackFrame()
        wasInGap = gapNow
        inGap = gapNow
        // Stay covered through the first moments of the clip after a gap.
        if (gapNow) {
            coverPlayer = true
            coverStartedNanos = System.nanoTime()
        } else if (coverPlayer && placed != null && playerReadyAfterCover()) {
            coverPlayer = false
        }

        if (!visible) {
            idlePlayer()
            activeClipId = null
            activeImagePath = null
            return
        }
        if (placed == null) {
            // Gap: pause and let the ticker run the clock; the UI draws black.
            idlePlayer()
            activeImagePath = null
            pendingSeekMs = null
            // Warm the next clip while the gap plays so entry is instant.
            preloadAcrossGap(map, visible)
            if (appliedSpeed != 1f) {
                appliedSpeed = 1f
                player.playbackParameters = PlaybackParameters(1f, 1f)
            }
            return
        }

        val clip = placed.clip
        if (isImage(clip.sourcePath)) {
            idlePlayer()
            activeClipId = clip.id
            activeImagePath = clip.sourcePath
            if (appliedSpeed != 1f) {
                appliedSpeed = 1f
                player.playbackParameters = PlaybackParameters(1f, 1f)
            }
            return
        }

        activeImagePath = null
        // TimelineMap already places clips after transitions, so the incoming
        // clip's effective start is the correct audio origin (issue #16).
        val offset = (playheadMs - placed.startMs).coerceIn(0L, placed.durationMs)
        val sourceOffset = map.toSource(placed, playheadMs) - clip.inMs
        val preloaded = preloadedClipId == clip.id
        if (activeClipId != clip.id && !preloaded) {
            val loaded = loadClip(placed)
            seekPlayerTo(sourceOffset)
            activeClipId = clip.id
            prepareNext(map, placed)
            if (!loaded) {
                settling = true
                settleStartedNanos = System.nanoTime()
            }
        } else {
            if (preloadedClipId == clip.id) {
                // The gap ended: resume the player warmed during the gap.
                if (pendingClipSeek) {
                    seekPlayerTo(sourceOffset)
                    pendingClipSeek = false
                }
                preloadedClipId = null
                activeClipId = clip.id
                prepareNext(map, placed)
            }
            if (forceSeek) seekPlayerTo(sourceOffset)
        }
        // Review played this clip's audio through the same clock as its
        // picture: the clock advances at timeline rate, so the player must play
        // the source at `speed` for the two to stay aligned. `pitch = 1f`
        // keeps the voice natural; on API < 23 the pitch knob is ignored and
        // the audio is simply sped up (acceptable fallback). ExoPlayer's Sonic
        // stretcher handles the timbre on the devices that honour it.
        val speed = map.speedAt(placed, playheadMs)
            .coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
        if (appliedSpeed != speed) {
            appliedSpeed = speed
            player.playbackParameters = PlaybackParameters(speed, /* pitch = */ 1f)
        }
        val clipTrack = project.trackOf(clip.id)
        // `原声` off, a muted track or a muted clip all silence the base video;
        // the GL preview keeps this player as its audio source only.
        val volume = if (
            !project.originalAudio || clipTrack?.muted == true || clip.muted
        ) {
            0f
        } else {
            clip.volume.coerceIn(0f, 1f)
        }
        if (appliedVolume != volume) {
            appliedVolume = volume
            player.volume = volume
        }
        if (player.playWhenReady != playing) player.playWhenReady = playing
    }

    /** Re-syncs after an edit without moving the playhead. */
    fun resync(project: Project) {
        currentProject = project
        map = null
        mapProject = null
        pendingSeekMs = null
        preparedNext = null
        pendingTransitionItem = null
        preloadedClipId = null
        pendingClipSeek = false
        if (activeClipId != null && mapOf(project).clips.none { it.clip.id == activeClipId }) {
            player.stop()
            activeClipId = null
            activeImagePath = null
        }
        sync(project, forceSeek = true)
    }

    fun release() {
        playing = false
        player.removeListener(listener)
        player.release()
        // The editor may close mid-export; the exporter would otherwise wait
        // out its handover timeout for a preview that no longer exists.
        RenderArbiter.setPreviewOpenSlots(0)
    }

    private fun idlePlayer() {
        if (player.playWhenReady) player.playWhenReady = false
        if (player.isPlaying) player.pause()
    }

    private fun onPlayerEnded() {
        if (!playing) return
        val project = currentProject ?: return
        val map = mapOf(project)
        val placed = map.clipAt(playheadMs) ?: return
        if (activeClipId != placed.clip.id) return
        val next = map.nextClipAfter(placed.startMs)
        // Do NOT pause here: keeping playWhenReady true lets the pre-built
        // next MediaItem start as soon as prepare() finishes, without a
        // black frame. The clock holds at the edge until then.
        playheadMs = placed.endMs
        settling = true
        settleStartedNanos = System.nanoTime()
        if (next == null && !loop) {
            // Last clip: finish like a normal end of timeline.
            settling = false
            playheadMs = map.endMs
            pause()
            sync(project)
            return
        }
        sync(project, forceSeek = true)
    }

    /** Gaps of 120 ms or less are skipped instead of flashing black. */
    private fun skipShortGap(map: TimelineMap) {
        if (!playing) return
        val gap = map.gapAt(playheadMs) ?: return
        if (gap.last - gap.first + 1 <= MAX_SKIPPABLE_GAP_MS) {
            playheadMs = map.nextClipAfter(gap.last)?.startMs ?: map.endMs
        }
    }

    /**
     * Loads the clip after the gap while the gap is on screen. The player
     * stays paused on its first frame; [pendingClipSeek] marks that the entry
     * seek still has to happen.
     */
    private fun preloadAcrossGap(map: TimelineMap, visible: Boolean) {
        if (!visible) return
        val next = map.clips.firstOrNull { it.startMs > playheadMs } ?: return
        val clip = next.clip
        if (preloadedClipId == clip.id) return
        if (clip.sourcePath.isBlank() || isImage(clip.sourcePath)) return
        preloadedClipId = clip.id
        activeClipId = clip.id
        loadClip(next)
        pendingClipSeek = true
        // Don't advance through the clip while warming: seek back on entry.
        player.seekTo(0L)
        prepareNext(map, next)
    }

    private fun loadClip(placed: PlacedClip): Boolean {
        val prebuilt = preparedNext?.takeIf { it.matches(placed.clip) }
            ?: pendingTransitionItem?.takeIf { it.matches(placed.clip) }
        val item = prebuilt?.item ?: buildMediaItem(placed.clip)
        val reused = prebuilt != null
        preparedNext = null
        pendingTransitionItem = null
        preloadedClipId = null
        pendingClipSeek = false
        switchStartedNanos = System.nanoTime()
        // resetPosition=true: the transition seek happens once, here.
        player.setMediaItem(item, /* resetPosition = */ true)
        player.prepare()
        return reused
    }

    private fun prepareNext(map: TimelineMap, current: PlacedClip) {
        val index = map.clips.indexOfFirst { it.clip.id == current.clip.id }
        val next = map.clips.getOrNull(index + 1)
        val gapMs = if (next != null) next.startMs - current.endMs else 0L
        preparedNext = if (
            next != null &&
            next.clip.sourcePath.isNotBlank() &&
            !isImage(next.clip.sourcePath) &&
            gapMs <= MAX_SKIPPABLE_GAP_MS
        ) {
            // Only pre-arm across continuous edges; a real gap shows black first.
            PreparedItem(next.clip, buildMediaItem(next.clip))
        } else {
            null
        }
        // Even across a gap, build the next item now so the transition is cheap.
        if (next != null && next.clip.sourcePath.isNotBlank() && !isImage(next.clip.sourcePath)) {
            pendingTransitionItem = PreparedItem(next.clip, buildMediaItem(next.clip))
        } else {
            pendingTransitionItem = null
        }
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

    private fun seekPlayerTo(positionMs: Long) {
        stats.seekDone()
        lastSeekNanos = System.nanoTime()
        player.seekTo(positionMs)
    }

    private fun checkDrift(map: TimelineMap) {
        val placed = map.clipAt(playheadMs) ?: run { driftSamples = 0; return }
        if (player.playbackState != Player.STATE_READY || !player.isPlaying) return
        // Ignore the settling window right after a load or seek.
        if (System.nanoTime() - lastSeekNanos < 400_000_000L) {
            driftSamples = 0
            return
        }
        val expected = (map.toSource(placed, playheadMs) - placed.clip.inMs).coerceAtLeast(0L)
        if (abs(player.currentPosition - expected) > DRIFT_WARN_MS) {
            driftSamples++
            if (driftSamples >= 3) {
                if (debugDiagnostics) {
                    Log.w(
                        TAG,
                        "preview drift: playhead=$playheadMs expected=$expected " +
                            "player=${player.currentPosition}",
                    )
                }
                driftSamples = 0
            }
        } else {
            driftSamples = 0
        }
    }

    /** The player has a real frame ready, or the cover timeout elapsed. */
    private fun playerReadyAfterCover(): Boolean {
        if (System.nanoTime() - coverStartedNanos >= SETTLE_MAX_NANOS) return true
        // READY alone is not enough across a gap: the surface still shows the
        // old clip until the first frame is decoded and drawn.
        if (player.playbackState != Player.STATE_READY) return false
        return player.isPlaying && System.nanoTime() - renderingSinceNanos >= FRAME_DRAW_NANOS
    }

    private fun mapOf(project: Project): TimelineMap {
        val cached = map
        if (cached != null && mapProject === project) return cached
        val fresh = TimelineMap(project)
        map = fresh
        mapProject = project
        return fresh
    }

    private fun isImage(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private data class PreparedItem(val clip: Clip, val item: ExoMediaItem) {
        fun matches(other: Clip): Boolean =
            other.id == clip.id &&
                other.sourcePath == clip.sourcePath &&
                other.inMs == clip.inMs &&
                other.outMs == clip.outMs
    }

    companion object {
        private const val TAG = "TimelinePlayback"
        private const val SCRUB_THROTTLE_NANOS = 60_000_000L
        private const val DRIFT_WARN_MS = 150L
        private const val MAX_SKIPPABLE_GAP_MS = 120L
        private const val SETTLE_MAX_NANOS = 400_000_000L

        /** Grace period after READY before the cover is lifted (~3 frames). */
        private const val FRAME_DRAW_NANOS = 100_000_000L
        private val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    }
}

/** Counters behind the hidden long-press diagnostics dialog. */
class TimelinePlaybackStats {
    var blackFrames by mutableIntStateOf(0)
        private set
    var seekCount by mutableIntStateOf(0)
        private set
    var switchCount by mutableIntStateOf(0)
        private set
    var switchLatencyTotalMs by mutableLongStateOf(0L)
        private set

    val averageSwitchLatencyMs: Long
        get() = if (switchCount == 0) 0L else switchLatencyTotalMs / switchCount

    internal fun blackFrame() {
        blackFrames++
    }

    internal fun seekDone() {
        seekCount++
    }

    internal fun switchDone(latencyMs: Long) {
        switchCount++
        switchLatencyTotalMs += latencyMs.coerceAtLeast(0L)
    }

    fun summary(): String =
        "黑帧 $blackFrames 次\n切换延迟均值 $averageSwitchLatencyMs ms\n跳转 $seekCount 次"
}
