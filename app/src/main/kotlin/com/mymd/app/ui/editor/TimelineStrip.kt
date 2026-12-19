package com.mymd.app.ui.editor

import android.graphics.Bitmap
import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.BuildConfig
import com.mymd.app.debug.ScrollFrameMeter
import com.mymd.app.model.Clip
import com.mymd.app.model.EffectiveClip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MIN_CLIP_MS
import com.mymd.app.model.MIN_TRANSITION_MS
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transition
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionWindow
import com.mymd.app.model.builtinStickerLabel
import com.mymd.app.model.defaultTrackName
import com.mymd.app.model.durationMs
import com.mymd.app.model.effectiveClipOf
import com.mymd.app.model.clipEffectLabel
import com.mymd.app.model.isEffectItem
import com.mymd.app.model.isEffectTrack
import com.mymd.app.model.effectiveClips
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.endMs
import com.mymd.app.model.moveClipToTrack
import kotlinx.coroutines.flow.collectLatest
import com.mymd.app.render.ProxyInfo
import com.mymd.app.render.ProxyState
import com.mymd.app.model.nearestFreeStart
import com.mymd.app.model.trackOf
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.a11yNode
import com.mymd.app.ui.components.drawSnapLine
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Ruler band above the lanes; the doc's one-screen timeline reserves 24 dp. */
private const val RULER_HEIGHT_DP = 24f
/** Fallback lane height; real rows follow [EditorLayout.kindHeightDp] (#90). */
private const val TRACK_HEIGHT_DP = 56f
/** `大触控模式` adds 8 dp to every lane (EDITOR-SPEC §16, issue #23b). */
private const val LARGE_TRACK_HEIGHT_DP = 64f
private const val TRACK_GAP_DP = 4f
/**
 * Header column: icon + `文字 2`-style names + three 24 dp icon buttons.
 * The doc fixes it at 72 dp so narrow screens leave the lanes more room (#90).
 */
private const val HEADER_WIDTH_DP = 72f
/**
 * Rows visible before the strip scrolls vertically (issue #52). A 280 dp
 * timeline (ruler 24 + four 56 dp lanes + gaps + the option row) keeps three
 * to four rows on screen without growing past the editor page (#90).
 */
private const val MAX_VISIBLE_TRACK_ROWS = 4
/** Snap / 节拍 / zoom-hint row at the bottom of the strip (48 dp rule targets). */
private const val STRIP_OPTIONS_DP = 48f
private const val MIN_CLIP_WIDTH_DP = 24f
/** Minimum width that shows trim handles; 64 dp in 大触控模式. */
private const val LARGE_MIN_CLIP_WIDTH_DP = 64f
/** Visible trim handle width; the lane gives it its 56 dp touch height. */
private const val HANDLE_WIDTH_DP = 24f
/** Invisible expansion past each clip edge on top of the 24 dp handle. */
private const val HANDLE_TOUCH_EXPANSION_DP = 8f
private const val SNAP_THRESHOLD_DP = 8f
private const val TRIM_THUMB_DP = 48f
private const val LONG_PRESS_MS = 300L
private const val THUMB_DEBOUNCE_MS = 80L
private const val THUMB_CACHE_STEP_MS = 100L
private const val THUMB_CACHE_LIMIT = 24

/** Keyframe diamond drawn radius and its (larger) tap target radius, dp. */
private const val KEYFRAME_RADIUS_DP = 4f
/** 24 dp radius = 48 dp hit circle around each diamond (SPEC §16). */
private const val KEYFRAME_TAP_DP = 24f

/** Hit radius of an audio envelope point (issue #70). */
private const val VOLUME_POINT_TAP_DP = 22f
internal const val MIN_CLIP_DURATION_MS = MIN_CLIP_MS

internal enum class DragMode {
    PAN,
    SEEK,
    MOVE,
    MOVE_GROUP,
    /** Long-press drag: free timing plus a same-kind track switch (issue #51). */
    LONG_MOVE,
    TRIM_LEFT,
    TRIM_RIGHT,
    KEYFRAME,
    /** Dragging one audio envelope point (issue #70). */
    VOLUME_POINT,
}

/** Which keyframe diamond the curve panel and strip highlight (clip-local time). */
data class KeyframeSelection(val clipId: String, val atMs: Long)

/** Which trim handle a gesture or the numeric dialog targets. */
enum class TrimHandle { LEFT, RIGHT }

/** The frame to preview while trimming; [atMs] is a source position. */
internal data class TrimPreview(val clipId: String, val atMs: Long, val sourceMs: Long)

/**
 * One track's effective placements plus the start/end/prefix-max arrays the
 * virtualised draw pass needs (issue #109). Built once per project edit so a
 * scroll frame does not rebuild arrays or scan every clip for every track.
 */
internal class TrackPlacements(val items: List<EffectiveClip>) {
    val starts = LongArray(items.size) { items[it].startMs }
    val ends = LongArray(items.size) { items[it].endMs }
    private val prefixMaxEnds = LongArray(items.size).also { prefix ->
        var maxEnd = Long.MIN_VALUE
        for (index in items.indices) {
            maxEnd = maxOf(maxEnd, ends[index])
            prefix[index] = maxEnd
        }
    }

    fun visibleRange(window: StripWindow): IntRange {
        if (items.isEmpty()) return IntRange.EMPTY
        val first = StripWindowMath.lowerBound(prefixMaxEnds, window.startMs + 1L)
            .coerceAtMost(items.size)
        var last = first
        while (last < items.size && starts[last] < window.endMs) last++
        return if (last <= first) IntRange.EMPTY else first until last
    }
}

/** Where a trim preview sits: [centerX]/[topY] are window pixels of the strip. */
internal data class TrimAnchor(val centerX: Float, val topY: Float)

/** Decodes one frame of [path] at [atMs]; `null` when the frame is unavailable. */
internal typealias ThumbnailLoader = suspend (path: String, atMs: Long) -> Bitmap?

/**
 * Bounded LRU of trim frames keyed by (path, source time rounded to 100 ms),
 * so scrubbing an edge back and forth does not decode the same frame twice.
 */
internal class TrimFrameCache(private val limit: Int = THUMB_CACHE_LIMIT) {
    private val entries = object : LinkedHashMap<String, Bitmap>(limit, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > limit
    }
    private var peak = 0

    private fun key(path: String, atMs: Long): String =
        "$path@${(atMs.coerceAtLeast(0L) / THUMB_CACHE_STEP_MS) * THUMB_CACHE_STEP_MS}"

    @Synchronized
    fun get(path: String, atMs: Long): Bitmap? = entries[key(path, atMs)]

    @Synchronized
    fun put(path: String, atMs: Long, bitmap: Bitmap) {
        entries[key(path, atMs)] = bitmap
        if (entries.size > peak) {
            peak = entries.size
            if (BuildConfig.DEBUG) {
                Log.i("TimelineStrip", "thumbnail cache peak=$peak/$limit")
            }
        }
    }
}

/**
 * Canvas timeline: ruler, one header row per track (icon, name, `M`, `👁`,
 * `🔒`), pinch zoom anchored on the centroid, flick pan, clip move/trim with
 * snapping, ruler scrub and long-press gestures. A long press arms a free
 * drag that also switches the clip to a same-kind track (issue #51).
 */
@Composable
internal fun TimelineStrip(
    project: Project,
    playheadMs: Long,
    selectedClipId: String?,
    /** Extra selected clips while multi-select is active (issue #46). */
    selectedClipIds: Set<String> = emptySet(),
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onSeekStart: () -> Unit = {},
    onSeekEnd: () -> Unit = {},
    onEditClip: (Clip) -> Unit,
    /** Moves the whole multi-selection by [deltaMs] (clamped in the screen). */
    onMoveSelection: (Long) -> Unit = {},
    /**
     * Long-press drag dropped [clip] on another same-kind track at [startMs]
     * (issue #51). Never fires for an incompatible row.
     */
    onMoveClipToTrack: (Clip, String, Long) -> Unit = { _, _, _ -> },
    /** The long-press drag ended over an incompatible (or locked) row. */
    onMoveRejected: () -> Unit = {},
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
    onTrimRejected: () -> Unit = {},
    onEdgeDoubleTap: (Clip, TrimHandle) -> Unit = { _, _ -> },
    /** Long-pressed and released without dragging: enters multi-select (#46). */
    onLongPressClip: (Clip) -> Unit,
    onToggleMute: (Track) -> Unit = {},
    onToggleVisible: (Track) -> Unit = {},
    onToggleLock: (Track) -> Unit = {},
    onTrackReorder: (List<String>) -> Unit = {},
    onToggleSnap: () -> Unit = {},
    onZoomChange: (Float) -> Unit = {},
    /** Project `原声` switch (spec §10, issue #19). */
    originalAudio: Boolean = true,
    onToggleOriginalAudio: () -> Unit = {},
    /** Cached RMS envelopes for AUDIO clips, keyed by clip id. */
    waveforms: Map<String, FloatArray> = emptyMap(),
    /** Clips whose `sourcePath` no longer exists; painted with a hatch. */
    missingClipIds: Set<String> = emptySet(),
    /** 大触控模式: 64 dp clip minimum, 20 dp handles, +8 dp lanes. */
    largeTouch: Boolean = false,
    /**
     * Landscape reference mode: while the content is dragged, the playhead is
     * kept at the centre of the viewport and the time under that centre is
     * reported through [onSeek].
     */
    centerPlayheadOnPan: Boolean = false,
    /** Beat positions in timeline ms drawn as ruler ticks (issue #20). */
    beats: List<Long> = emptyList(),
    /** Project `节拍` toggle; ticks are hidden while false. */
    showBeats: Boolean = false,
    onToggleBeats: () -> Unit = {},
    /** Highlighted keyframe diamond (issue #14). */
    selectedKeyframe: KeyframeSelection? = null,
    /** Tapped a diamond; [atMs] is clip-local. */
    onKeyframeTap: (Clip, Long) -> Unit = { _, _ -> },
    /** Dragged a diamond: [fromMs]/[toMs] are clip-local, snapped to 10 ms. */
    onKeyframeDrag: (Clip, Long, Long) -> Unit = { _, _, _ -> },
    /** Dragged an audio envelope point (issue #70); times clip-local. */
    onVolumePointDrag: (Clip, Long, Long, Float) -> Unit = { _, _, _, _ -> },
    /** Long-pressed the audio lane: add or remove the point at this time. */
    onVolumePointToggle: (Clip, Long) -> Unit = { _, _ -> },
    /** Double-tapped an envelope point: reset its gain to 100 %. */
    onVolumePointReset: (Clip, Long) -> Unit = { _, _ -> },
    /** Tapped a transition join badge (or its `+` bubble) to edit it. */
    onTransitionTap: (Clip) -> Unit = {},
    /** Long-pressed an existing transition badge on the incoming clip. */
    onTransitionLongPress: (Clip) -> Unit = {},
    thumbnailLoader: ThumbnailLoader? = null,
    /**
     * Filmstrip thumbnails for VIDEO clips (issue #53). Null keeps the flat
     * lane colours; a state is owned by the screen and survives zoom/pan.
     */
    filmstrip: FilmstripState? = null,
    /** Per-source preview proxy state for the clip badge (issue #109). */
    proxyStates: Map<String, ProxyInfo> = emptyMap(),
    /**
     * Height the one-screen layout budgets for the whole strip (ruler, lanes
     * and the option row). Null keeps the historical five-row cap (#90).
     */
    maxBandHeight: Dp? = null,
    /** Leading chips of the option row (the `+ 轨道` actions, #90). */
    optionsLeading: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var pps by remember { mutableFloatStateOf(project.zoomPxPerSec) }
    // Read through this state object only in draw/leaf scopes so a pan frame
    // does not recompose the whole strip (issue #109).
    val offsetState = remember { mutableFloatStateOf(0f) }
    /** Vertical scroll of the track lanes, in pixels; the ruler stays put. */
    var scrollYPx by remember { mutableFloatStateOf(0f) }
    var snapGuide by remember { mutableStateOf<SnapResult?>(null) }
    var zoomLabel by remember { mutableStateOf("") }
    // Issue #69: live value chip while a clip drag/trim runs; hidden 600 ms
    // after release.
    var dragReadout by remember { mutableStateOf<TimelineReadout?>(null) }
    var dragReadoutJob by remember { mutableStateOf<Job?>(null) }
    var trimPreview by remember { mutableStateOf<TrimPreview?>(null) }
    var trimAnchor by remember { mutableStateOf<TrimAnchor?>(null) }
    /** Track row highlighted while a long-press drag hovers it (issue #51). */
    var dragTargetRow by remember { mutableStateOf<Int?>(null) }
    var stripSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val haptics = LocalHapticFeedback.current
    val densityPx = LocalDensity.current.density
    val thresholdPx = SNAP_THRESHOLD_DP * densityPx
    // The labels occupy [0, originPx) and slide with the canvas, so the time
    // origin sits at the header width instead of the canvas edge.
    val originPx = with(LocalDensity.current) { HEADER_WIDTH_DP.dp.toPx() }
    // Seeks raised by pans/flings read the freshest callback, not a captured
    // lambda from the first composition.
    val onSeekState by rememberUpdatedState(onSeek)
    val frameCache = remember { TrimFrameCache() }
    val scrollMeter = remember { ScrollFrameMeter() }
    DisposableEffect(scrollMeter) { onDispose { scrollMeter.cancel() } }
    val scope = rememberCoroutineScope()
    var flingJob by remember { mutableStateOf<Job?>(null) }
    // Height the one-screen layout budgets for the strap: ruler + lanes +
    // options row (#90). The caller measures it; `null` keeps the old cap.
    val bandHeight: Dp? = maxBandHeight?.let { band ->
        (band - RULER_HEIGHT_DP.dp - STRIP_OPTIONS_DP.dp).coerceAtLeast(0.dp)
    }
    val projectState by rememberUpdatedState(project)
    // Fling host: animates scroll pixels, translated into timeline seconds.
    val durationMs = remember(project.tracks) { project.effectiveDurationMs() }
    val durationState by rememberUpdatedState(durationMs)
    val flingState = androidx.compose.foundation.gestures.rememberScrollableState { delta ->
        val ppsLocal = pps
        val maxOffset = TimelineZoom.maxOffsetSec(durationState)
        val before = offsetState.floatValue
        val after = (before - delta / ppsLocal).coerceIn(0f, maxOffset)
        offsetState.floatValue = after
        if (centerPlayheadOnPan && after != before) {
            // Keep the centred-playhead invariant while a fling settles.
            val centreMs = ((after + (stripSize.width / 2f - originPx) / ppsLocal) * 1000f)
                .roundToLong()
                .coerceIn(0L, durationState)
            onSeekState(centreMs)
        }
        (before - after) * ppsLocal
    }

    val selectedState by rememberUpdatedState(selectedClipId)
    val selectedIdsState by rememberUpdatedState(selectedClipIds)
    val playheadState by rememberUpdatedState(playheadMs)
    val onEditClipState by rememberUpdatedState(onEditClip)
    val onMoveSelectionState by rememberUpdatedState(onMoveSelection)
    val onMoveClipToTrackState by rememberUpdatedState(onMoveClipToTrack)
    val onMoveRejectedState by rememberUpdatedState(onMoveRejected)
    val onZoomChangeState by rememberUpdatedState(onZoomChange)
    val onSelectState by rememberUpdatedState(onSelect)
    val onSeekStartState by rememberUpdatedState(onSeekStart)
    val onSeekEndState by rememberUpdatedState(onSeekEnd)
    val onEditStartState by rememberUpdatedState(onEditStart)
    val onEditEndState by rememberUpdatedState(onEditEnd)
    val onTrimRejectedState by rememberUpdatedState(onTrimRejected)
    val onEdgeDoubleTapState by rememberUpdatedState(onEdgeDoubleTap)
    val onLongPressState by rememberUpdatedState(onLongPressClip)
    val selectedKeyframeState by rememberUpdatedState(selectedKeyframe)
    val onKeyframeTapState by rememberUpdatedState(onKeyframeTap)
    val onKeyframeDragState by rememberUpdatedState(onKeyframeDrag)
    val onVolumePointDragState by rememberUpdatedState(onVolumePointDrag)
    val onVolumePointToggleState by rememberUpdatedState(onVolumePointToggle)
    val onVolumePointResetState by rememberUpdatedState(onVolumePointReset)
    val beatsState by rememberUpdatedState(beats)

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
    // Per-kind lane geometry (#90): VIDEO rows are 56 dp so the filmstrip has
    // room, text/sticker/audio rows are 40 dp. The gesture, drawing, headers,
    // transition badges and TalkBack nodes all read this one layout.
    val lanes = remember(project.tracks, largeTouch) {
        laneLayoutOf(project.tracks, largeTouch)
    }
    val trackGap = TRACK_GAP_DP.dp
    val fullHeight = rulerHeight + (lanes.totalDp + TRACK_GAP_DP).dp + 4.dp
    // The one-screen layout hands the strip a fixed band; past what fits, the
    // lanes scroll under the pinned ruler (issue #52). Without a band the
    // strip keeps its historical five-row cap.
    val capDp = (bandHeight ?: (rulerHeight + ((TRACK_GAP_DP + maxOf(
        EditorLayout.kindHeightDp(TrackKindLike.VIDEO, largeTouch),
        EditorLayout.kindHeightDp(TrackKindLike.TEXT, largeTouch),
    )) * MAX_VISIBLE_TRACK_ROWS).dp + 4.dp)).coerceAtLeast(rulerHeight + 8.dp)
    val viewportHeight = minOf(fullHeight, capDp)
    val trackViewportPx = with(LocalDensity.current) { (viewportHeight - rulerHeight).toPx() }
    val trackContentPx = with(LocalDensity.current) { (lanes.totalDp + TRACK_GAP_DP).dp.toPx() }
    val maxScrollPx = (trackContentPx - trackViewportPx).coerceAtLeast(0f)
    LaunchedEffect(maxScrollPx) { scrollYPx = scrollYPx.coerceIn(0f, maxScrollPx) }
    fun scrollBy(dyPx: Float) {
        val next = (scrollYPx - dyPx).coerceIn(0f, maxScrollPx)
        if (next != scrollYPx) scrollYPx = next
    }
    // Effective placements are laid out once per project edit, not per draw:
    // drawStrip, the join badges and the a11y nodes all reuse them, so a
    // 30-minute track is not re-sorted on every playhead tick (issue #22b).
    val placementsByTrack = remember(project.tracks) {
        project.tracks.associate { track ->
            track.id to TrackPlacements(track.effectiveClips().sortedBy { it.startMs })
        }
    }
    // Filmstrip (issue #53): once panning/zooming has been still for 120 ms,
    // ask for only the frames the visible clips show. The worker decodes off
    // the UI thread; draw reads the already-decoded cache and never blocks.
    // Observing offsetSec through snapshotFlow keeps pan frames from
    // recomposing or restarting this effect (issue #109).
    LaunchedEffect(
        filmstrip,
        project.tracks,
        missingClipIds,
        pps,
        scrollYPx,
        stripSize,
        largeTouch,
        densityPx,
        originPx,
        trackViewportPx,
        lanes,
        durationMs,
    ) {
        val state = filmstrip ?: return@LaunchedEffect
        if (stripSize.width <= 0 || stripSize.height <= 0) return@LaunchedEffect
        snapshotFlow { offsetState.floatValue to pps }.collectLatest { (offsetSec, ppsNow) ->
            delay(FILMSTRIP_DEBOUNCE_MS)
            val window = StripWindowMath.visible(
                offsetSec = offsetSec - originPx / ppsNow.coerceAtLeast(1f) -
                    (stripSize.width / ppsNow.coerceAtLeast(1f)) / 2f,
                pxPerSec = ppsNow,
                widthPx = stripSize.width * 2f,
                durationMs = durationMs,
            )
            val slotPx = FILMSTRIP_SLOT_DP * densityPx
            val rulerPx = RULER_HEIGHT_DP * densityPx
            // Per-kind lanes: walk every row and ask the shared layout where it
            // starts instead of dividing by a uniform height (#90).
            val requests = ArrayList<FilmstripRequest>()
            for (row in 0 until lanes.count) {
                val track = project.tracks.getOrNull(row) ?: continue
                if (track.kind != TrackKind.VIDEO || !track.visible) continue
                val laneTop = rulerPx + lanes.topsDp[row] * densityPx - scrollYPx
                val trackPx = lanes.heightsDp[row] * densityPx
                if (laneTop + trackPx <= rulerPx || laneTop >= stripSize.height) continue
                val placements = placementsByTrack[track.id] ?: continue
                for (pi in placements.visibleRange(window)) {
                    val placement = placements.items[pi]
                    val clip = placement.clip
                    if (clip.id in missingClipIds) continue
                    if (clip.text != null || clip.stickerAsset != null || clip.stickerPath != null) continue
                    val path = clip.sourcePath
                    if (path.isBlank()) continue
                    val left = originPx + (placement.startMs / 1000f - offsetSec) * ppsNow
                    val fullWidth = placement.durationMs / 1000f * ppsNow
                    val visibleLeft = left.coerceAtLeast(0f)
                    val visibleRight = (left + fullWidth).coerceAtMost(stripSize.width.toFloat())
                    if (visibleRight <= visibleLeft) continue
                    // Vault plaintext stays out of another on-disk copy (CLAUDE.md).
                    val onDisk = clip.vaultOrigin == null
                    when {
                        isImagePath(path) -> requests += FilmstripRequest(
                            clip.id,
                            path,
                            clip.inMs,
                            video = false,
                            cacheOnDisk = onDisk,
                        )
                        isVideoPath(path) -> {
                            val count = FilmstripSlots.slotCount(fullWidth, slotPx)
                            if (count <= 0) continue
                            val first = ((visibleLeft - left) / slotPx).toInt()
                                .coerceIn(0, count - 1)
                            val last = (ceil(((visibleRight - left) / slotPx).toDouble()).toInt() - 1)
                                .coerceIn(0, count - 1)
                            for (slot in first..last) {
                                requests += FilmstripRequest(
                                    clip.id,
                                    path,
                                    FilmstripSlots.frameTimeMs(clip, slot, count),
                                    video = true,
                                    cacheOnDisk = onDisk,
                                )
                            }
                        }
                    }
                }
            }
            state.request(requests)
        }
    }
    // Horizontal drags that start on the labels pan the same strip as the
    // canvas, so labels, ruler and clips always move together.
    fun panBy(dxPx: Float) {
        if (dxPx == 0f) return
        val maxOffset = TimelineZoom.maxOffsetSec(durationMs)
        val before = offsetState.floatValue
        val next = (before - dxPx / pps.coerceAtLeast(1f)).coerceIn(0f, maxOffset)
        if (next == before) return
        offsetState.floatValue = next
        if (centerPlayheadOnPan) {
            val centreMs = ((next + (stripSize.width / 2f - originPx) / pps.coerceAtLeast(1f)) *
                1000f).roundToLong().coerceIn(0L, durationMs)
            onSeekState(centreMs)
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // One pannable strip: the clip canvas covers the full width and the
            // track labels float over its left edge, translated by the same
            // offset so a single horizontal drag pans labels + ruler + clips.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(viewportHeight)
                    .clipToBounds(),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.SurfaceHi.copy(alpha = 0.45f))
                        .onSizeChanged { stripSize = it }
                        // TalkBack: the ruler announces the playhead, and
                        // the whole lane group announces selection/clips.
                        .a11yNode(
                            description = "时间轴，播放头 " + formatTimelineTime(playheadMs),
                            live = true,
                        )
                        .pointerInput(Unit) {
                            timelineGestures(
                                ppsProvider = { pps },
                                setPps = {
                                    pps = it
                                    onZoomChangeState(it)
                                },
                                offsetProvider = { offsetState.floatValue },
                                setOffset = { offsetState.floatValue = it },
                                projectProvider = { projectState },
                                durationProvider = { durationState },
                                selectedClipId = { selectedState },
                                multiSelectedIds = { selectedIdsState },
                                playheadProvider = { playheadState },
                                snapEnabled = { projectState.snapEnabled },
                                thresholdPx = thresholdPx,
                                originPx = originPx,
                                lanes = lanes,
                                centerPlayheadOnPan = centerPlayheadOnPan,
                                scrollProvider = { scrollYPx },
                                setScroll = { scrollYPx = it },
                                maxScrollProvider = { maxScrollPx },
                                onSelect = { onSelectState(it) },
                                onSeek = { onSeekState(it) },
                                onSeekStart = { onSeekStartState() },
                                onSeekEnd = { onSeekEndState() },
                                onEditClip = { onEditClipState(it) },
                                onMoveSelection = { onMoveSelectionState(it) },
                                onMoveClipToTrack = { clip, trackId, startMs ->
                                    onMoveClipToTrackState(clip, trackId, startMs)
                                },
                                onMoveRejected = { onMoveRejectedState() },
                                onDragTargetRow = { dragTargetRow = it },
                                onTrimPreview = { preview, anchor ->
                                    trimPreview = preview
                                    trimAnchor = anchor?.let { a ->
                                        val half = TRIM_THUMB_DP * densityPx / 2f
                                        // Keep the 48 dp box inside the strip.
                                        a.copy(
                                            centerX = a.centerX.coerceIn(
                                                half,
                                                (stripSize.width - half).coerceAtLeast(half),
                                            ),
                                        )
                                    }
                                },
                                onEditStart = { onEditStartState() },
                                onEditEnd = { onEditEndState() },
                                onTrimRejected = { onTrimRejectedState() },
                                onEdgeDoubleTap = { clip, handle -> onEdgeDoubleTapState(clip, handle) },
                                onLongPressClip = { onLongPressState(it) },
                                onLongPressDragStart = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onPanEnd = { velocityPx ->
                                    // Fling settles with animateScrollBy, bounded to 0..duration+2s.
                                    val ppsNow = pps
                                    val maxOffset = TimelineZoom.maxOffsetSec(durationState)
                                    val currentOffset = offsetState.floatValue
                                    val target = (currentOffset - velocityPx / ppsNow)
                                        .coerceIn(0f, maxOffset)
                                    flingJob?.cancel()
                                    flingJob = scope.launch {
                                        // The host clamps every step to 0..duration+2s.
                                        flingState.animateScrollBy((currentOffset - target) * ppsNow)
                                    }
                                },
                                onSnap = { result ->
                                    snapGuide = result
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onClearSnap = { snapGuide = null },
                                onDragReadout = { next ->
                                    dragReadoutJob?.cancel()
                                    if (next == null) {
                                        dragReadoutJob = scope.launch {
                                            delay(600L)
                                            dragReadout = null
                                        }
                                    } else {
                                        dragReadout = next
                                    }
                                },
                                onZoomLabel = { zoomLabel = it },
                                selectedKeyframe = { selectedKeyframeState },
                                onVolumePointDrag = { clip, from, to, gain ->
                                    onVolumePointDragState(clip, from, to, gain)
                                },
                                onVolumePointToggle = { clip, localMs ->
                                    onVolumePointToggleState(clip, localMs)
                                },
                                onVolumePointReset = { clip, localMs ->
                                    onVolumePointResetState(clip, localMs)
                                },
                                onKeyframeTap = { clip, atMs ->
                                    onKeyframeTapState(clip, atMs)
                                },
                                onKeyframeDrag = { clip, fromMs, toMs ->
                                    onKeyframeDragState(clip, fromMs, toMs)
                                },
                                beatsProvider = { beatsState },
                                largeTouch = largeTouch,
                            )
                        },
                ) {
                    val drawStartedNs = System.nanoTime()
                    val drawOffsetSec = offsetState.floatValue
                    drawStrip(
                        project = project,
                        playheadMs = playheadMs,
                        selectedClipId = selectedClipId,
                        selectedClipIds = selectedClipIds,
                        pps = pps,
                        offsetSec = drawOffsetSec,
                        snapGuide = snapGuide,
                        rowCount = project.tracks.size,
                        densityPx = densityPx,
                        originPx = originPx,
                        originalAudio = originalAudio,
                        waveforms = waveforms,
                        selectedKeyframe = selectedKeyframe,
                        beats = beats,
                        showBeats = showBeats,
                        missingClipIds = missingClipIds,
                        largeTouch = largeTouch,
                        lanes = lanes,
                        placementsByTrack = placementsByTrack,
                        dragTargetRow = dragTargetRow,
                        scrollYPx = scrollYPx,
                        filmstrip = filmstrip,
                        proxyStates = proxyStates,
                        durationMs = durationMs,
                    )
                    scrollMeter.onDraw(drawOffsetSec, System.nanoTime() - drawStartedNs)
                }
                trimPreview?.let { preview ->
                    val clip = project.tracks.flatMap { it.clips }.firstOrNull { it.id == preview.clipId }
                    val anchor = trimAnchor
                    TrimThumbnail(
                        clip = clip,
                        atMs = preview.sourceMs,
                        anchor = anchor,
                        loader = thumbnailLoader,
                        cache = frameCache,
                        densityPx = densityPx,
                    )
                }
                // Issue #69: live value chip above the dragged clip. The text
                // is monospaced 12 sp, matching the preview's chip.
                dragReadout?.let { chip ->
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    chip.atX.roundToInt().coerceIn(4, (stripSize.width - 140).coerceAtLeast(4)),
                                    (chip.laneY - 30f * densityPx).roundToInt().coerceAtLeast(2),
                                )
                            }
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Surface.copy(alpha = 0.94f))
                            .border(1.dp, Palette.Accent.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .a11yNode(description = chip.text, live = true),
                    ) {
                        Text(
                            text = chip.text,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                            ),
                            color = Palette.Ink,
                        )
                    }
                }
                TransitionJoinLayer(
                    project = project,
                    placementsByTrack = placementsByTrack,
                    offsetProvider = { offsetState.floatValue },
                    stripWidthPx = stripSize.width.toFloat(),
                    durationMs = durationMs,
                    pps = pps,
                    originPx = originPx,
                    rulerHeight = rulerHeight,
                    lanes = lanes,
                    onTap = onTransitionTap,
                    onLongPress = onTransitionLongPress,
                    scrollYPx = scrollYPx,
                )
                // Canvas clips have no semantics of their own: overlay one
                // invisible, non-sticky node per clip so TalkBack can walk
                // the timeline. Each node announces 片段 <名字>，<时长>，
                // 第 <n> 段，共 <m> 段 (SPEC §16, issue #23c).
                ClipA11yLayer(
                    project = project,
                    placementsByTrack = placementsByTrack,
                    offsetProvider = { offsetState.floatValue },
                    stripWidthPx = stripSize.width.toFloat(),
                    durationMs = durationMs,
                    pps = pps,
                    originPx = originPx,
                    rulerHeight = rulerHeight,
                    lanes = lanes,
                    selectedClipId = selectedClipId,
                    selectedClipIds = selectedClipIds,
                    onSelect = onSelect,
                    scrollYPx = scrollYPx,
                )
                // Labels are part of the same strip: at offset 0 they sit at the
                // left edge; any pan slides them out with the ruler and clips.
                // graphicsLayer defers the offset read to the draw phase, so a
                // pan frame does not recompose or re-layout the header cells
                // (issue #109).
                TrackHeaders(
                    tracks = project.tracks,
                    modifier = Modifier.graphicsLayer {
                        translationX = -offsetState.floatValue * pps
                    },
                    headerWidth = HEADER_WIDTH_DP.dp,
                    lanes = lanes,
                    cellsLargeTouch = largeTouch,
                    trackGap = trackGap,
                    rulerHeight = rulerHeight,
                    densityPx = densityPx,
                    haptics = haptics,
                    onToggleMute = onToggleMute,
                    onToggleVisible = onToggleVisible,
                    onToggleLock = onToggleLock,
                    onReorder = onTrackReorder,
                    onPanBy = ::panBy,
                    scrollPx = scrollYPx,
                )
            }
            // Operator row sits directly under the lane viewport; any band
            // height the lanes did not need stays below it (#90).
            Row(
                // Option chips start under the lanes, not the 72 dp label
                // column: the row's 48 dp targets would push them off a
                // narrow strip (#90). The snap/tick row is an operator bar,
                // not a screen edge, so TalkBack is told what it controls
                // (SPEC §16, issue #23c); it scrolls sideways so every control
                // stays one tap away on a narrow phone or at 1.3× font scale.
                modifier = Modifier
                    .fillMaxWidth()
                    .height(STRIP_OPTIONS_DP.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 8.dp, end = 8.dp)
                    .semantics(mergeDescendants = false) {
                        contentDescription = "时间轴选项"
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                optionsLeading()
                SnapChip(label = "磁吸", active = project.snapEnabled, onClick = onToggleSnap)
                SnapChip(label = "原声", active = originalAudio, onClick = onToggleOriginalAudio)
                SnapChip(label = "节拍", active = showBeats, onClick = onToggleBeats)
                Text(
                    text = if (zoomLabel.isEmpty()) "双指缩放时间轴" else zoomLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted.copy(alpha = if (zoomLabel.isEmpty()) 0.7f else 1f),
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

private fun DrawScope.drawStrip(
    project: Project,
    playheadMs: Long,
    selectedClipId: String?,
    /** Extra selected clips while multi-select is active (issue #46). */
    selectedClipIds: Set<String> = emptySet(),
    pps: Float,
    offsetSec: Float,
    snapGuide: SnapResult?,
    rowCount: Int,
    densityPx: Float,
    /** Screen x of timeline time [offsetSec]; the labels occupy [0, originPx). */
    originPx: Float = 0f,
    originalAudio: Boolean = true,
    waveforms: Map<String, FloatArray> = emptyMap(),
    selectedKeyframe: KeyframeSelection? = null,
    /** Beat ruler positions in timeline ms (issue #20). */
    beats: List<Long> = emptyList(),
    showBeats: Boolean = false,
    /** Clips whose source file is gone draw a grey hatch (issue #23b). */
    missingClipIds: Set<String> = emptySet(),
    largeTouch: Boolean = false,
    /** Per-kind lane tops and heights shared with the gestures and headers (#90). */
    lanes: LaneLayout,
    /** Effective placements per track, laid out once per project edit (#22b). */
    placementsByTrack: Map<String, TrackPlacements> = emptyMap(),
    /** Row highlighted as the drop target during a long-press drag (#51). */
    dragTargetRow: Int? = null,
    /** Vertical lane scroll; the ruler stays pinned above the lanes (#52). */
    scrollYPx: Float = 0f,
    /** Decoded filmstrip frames; null draws the flat lane colour (#53). */
    filmstrip: FilmstripState? = null,
    /** Per-source preview proxy state; ready/generating clips get a badge. */
    proxyStates: Map<String, ProxyInfo> = emptyMap(),
    /** Cached project length; avoids re-laying out every clip per draw (#109). */
    durationMs: Long = project.effectiveDurationMs(),
) {
    val rulerPx = RULER_HEIGHT_DP * densityPx
    val handleMinWidthPx =
        (if (largeTouch) LARGE_MIN_CLIP_WIDTH_DP else MIN_CLIP_WIDTH_DP) * densityPx
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return
    // Multi-select draws every chosen clip as selected, but hides trim handles
    // and keyframe diamonds so a drag can only move the whole selection (#46).
    val multiSelect = selectedClipIds.isNotEmpty()

    val timelineDurationMs = durationMs.coerceAtLeast(1L)
    // Time under screen x=0 and x=width. The labels occupy [0, originPx), so
    // the timeline content starts at originPx when offsetSec is 0.
    val startSec = offsetSec - originPx / pps
    val endSec = (offsetSec + (width - originPx) / pps)
        .coerceAtMost(timelineDurationMs / 1000f + 2f)
    // Only clips, beats and ticks inside this window are drawn (issue #22).
    val window = StripWindowMath.visible(startSec, pps, width, timelineDurationMs)

    // Ruler ticks and labels.
    val step = when {
        pps >= 320f -> 0.25f
        pps >= 160f -> 0.5f
        pps >= 80f -> 1f
        pps >= 40f -> 2f
        else -> 5f
    }
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Muted.toArgb()
        textSize = 11.sp.toPx()
    }
    drawRect(
        color = Palette.SurfaceHi.copy(alpha = 0.35f),
        topLeft = Offset.Zero,
        size = Size(width, rulerPx),
    )
    // Ticks start at the first step at/after t=0; anything left of [originPx]
    // would be drawn under the label column (which is part of the strip).
    var tick = (maxOf(startSec, 0f) / step).toInt() * step
    if (tick < startSec) tick += step
    while (tick <= endSec) {
        val x = originPx + (tick - offsetSec) * pps
        if (x >= originPx && x <= width) {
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

    // Persisted beat markers on the ruler (issues #20/#105): a faint guide
    // through the ruler plus a bright head so every detected beat is visible.
    if (showBeats && beats.isNotEmpty()) {
        StripWindowMath.itemsInWindow(
            items = beats,
            startMs = { it },
            endMs = { it + 1L },
            window = window,
        ).forEach { beatMs ->
            val x = originPx + (beatMs / 1000f - offsetSec) * pps
            if (x >= originPx && x <= width) {
                drawLine(
                    color = Palette.Accent2.copy(alpha = 0.45f),
                    start = Offset(x, rulerPx * 0.35f),
                    end = Offset(x, rulerPx),
                    strokeWidth = 1f * densityPx,
                )
                drawLine(
                    color = Palette.Accent2,
                    start = Offset(x, 0f),
                    end = Offset(x, 9f * densityPx),
                    strokeWidth = 2f * densityPx,
                )
                drawCircle(
                    color = Palette.Accent2,
                    radius = 2.5f * densityPx,
                    center = Offset(x, 5f * densityPx),
                )
            }
        }
    }

    val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Ink.toArgb()
        textSize = 11.sp.toPx()
    }
    // `♪` badge on a video clip's own audio; dimmed when 原声 is off or the
    // clip is muted (spec §10, issue #19).
    val soundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Ink.toArgb()
        textSize = 11.sp.toPx()
    }
    // 素材已移动 caption on a missing clip; readable over the hatch.
    val missingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Danger.toArgb()
        textSize = 11.sp.toPx()
    }
    // 锁 badge on clips decrypted out of the vault (issue #24).
    val vaultPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Vault.toArgb()
        textSize = 8.sp.toPx()
    }
    // 代理 badge on clips using a preview proxy (issue #109).
    val proxyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Canvas.toArgb()
        textSize = 8.sp.toPx()
    }
    // Lanes scroll underneath the ruler; clipping keeps a half-row from
    // painting over the pinned ticks and labels (issue #52).
    clipRect(left = 0f, top = rulerPx, right = width, bottom = height) {
    project.tracks.forEachIndexed { index, track ->
        val laneTopDp = lanes.topsDp.getOrElse(index) { 0f }
        val laneHeightDp = lanes.heightsDp.getOrElse(index) { TRACK_HEIGHT_DP }
        val lanePx = laneHeightDp * densityPx
        val top = rulerPx + laneTopDp * densityPx - scrollYPx
        val laneColor = laneColor(track.kind)
        val isDropTarget = index == dragTargetRow
        drawRoundRect(
            color = if (isDropTarget) {
                laneColor.copy(alpha = 0.22f)
            } else if (Palette.dark) {
                Palette.Surface.copy(alpha = 0.28f)
            } else {
                Palette.SurfaceHi.copy(alpha = 0.55f)
            },
            topLeft = Offset(0f, top),
            size = Size(width, lanePx),
            cornerRadius = CornerRadius(6f * densityPx),
        )
        // The drop row is outlined, not merely tinted (SPEC §16).
        if (isDropTarget) {
            drawRoundRect(
                color = Palette.Accent,
                topLeft = Offset(1f * densityPx, top + 1f * densityPx),
                size = Size(
                    (width - 2f * densityPx).coerceAtLeast(1f),
                    (lanePx - 2f * densityPx).coerceAtLeast(1f),
                ),
                cornerRadius = CornerRadius(6f * densityPx),
                style = Stroke(width = 2f * densityPx),
            )
        }
        val trackAlpha = if (track.visible) 1f else 0.35f
        // VIDEO clips draw at their effective positions so a transition's
        // overlap is visible as two clips meeting inside the window (#16).
        // Placements are cached per project edit and binary-searched to the
        // visible range, instead of re-laying out every clip per frame (#22b).
        val placements = placementsByTrack[track.id]
            ?: TrackPlacements(track.effectiveClips().sortedBy { it.startMs })
        val visible = placements.visibleRange(window)
        for (i in visible) {
            val placement = placements.items[i]
            if (placement.startMs >= window.endMs) break
            if (!window.intersects(placement.startMs, placement.endMs)) continue
            val clip = placement.clip
            val startMs = placement.startMs
            val durationSec = placement.durationMs / 1000f
            if (durationSec <= 0f) continue
            val left = originPx + (startMs / 1000f - offsetSec) * pps
            val right = originPx + (startMs / 1000f + durationSec - offsetSec) * pps
            if (right < 0f || left > width) continue
            val x = left.coerceAtLeast(0f)
            val clipWidth = (right.coerceAtMost(width) - x).coerceAtLeast(3f)
            val inset = 3f * densityPx
            val clipTop = top + inset
            val clipHeight = lanePx - inset * 2f
            val selected = clip.id == selectedClipId || clip.id in selectedClipIds
            drawRoundRect(
                color = laneColor.copy(alpha = (if (selected) 0.55f else 0.30f) * trackAlpha),
                topLeft = Offset(x, clipTop),
                size = Size(clipWidth, clipHeight),
                cornerRadius = CornerRadius(6f * densityPx),
            )
            // Filmstrip over the base colour (issue #53). Frames land
            // asynchronously; until then the lane colour shows through.
            if (filmstrip != null && track.kind == TrackKind.VIDEO && track.visible) {
                drawClipFilmstrip(
                    filmstrip = filmstrip,
                    clip = clip,
                    left = left,
                    fullWidth = right - left,
                    top = clipTop,
                    height = clipHeight,
                    visibleLeft = x,
                    visibleRight = x + clipWidth,
                    densityPx = densityPx,
                    trackAlpha = trackAlpha,
                )
            }
            drawRoundRect(
                color = laneColor.copy(alpha = 0.9f * trackAlpha),
                topLeft = Offset(x, clipTop),
                size = Size(clipWidth, clipHeight),
                cornerRadius = CornerRadius(6f * densityPx),
                // Selection is never colour alone (SPEC §16): 2 dp border.
                style = Stroke(width = (if (selected) 2f else 1f) * densityPx),
            )
            if (selected) {
                drawRoundRect(
                    color = Palette.Ink.copy(alpha = 0.85f * trackAlpha),
                    topLeft = Offset(x + 1f * densityPx, clipTop + 1f * densityPx),
                    size = Size(
                        (clipWidth - 2f * densityPx).coerceAtLeast(1f),
                        (clipHeight - 2f * densityPx).coerceAtLeast(1f),
                    ),
                    cornerRadius = CornerRadius(5f * densityPx),
                    style = Stroke(width = 2f * densityPx),
                )
            }
            if (clipWidth > 26f * densityPx) {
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
            // Missing source (EDITOR-SPEC §15, issue #23b): grey hatch plus the
            // 素材已移动 label so the clip is recognisable without colour alone.
            if (clip.id in missingClipIds) {
                drawMissingHatch(
                    x = x,
                    top = clipTop,
                    width = clipWidth,
                    height = clipHeight,
                    densityPx = densityPx,
                )
                if (clipWidth > 40f * densityPx) {
                    drawContext.canvas.nativeCanvas.drawText(
                        "素材已移动",
                        x + 6f * densityPx,
                        clipTop + clipHeight - 5f * densityPx,
                        missingPaint,
                    )
                }
            }
            // 锁 badge: the clip came out of the vault and has a plaintext copy
            // in the project's media/ directory (issue #24).
            if (clip.vaultOrigin != null && clipWidth > 30f * densityPx) {
                val badgeW = 18f * densityPx
                val badgeH = 12f * densityPx
                drawRoundRect(
                    color = Palette.Vault.copy(alpha = 0.92f),
                    topLeft = Offset(x + 3f * densityPx, clipTop + 2f * densityPx),
                    size = Size(badgeW, badgeH),
                    cornerRadius = CornerRadius(4f * densityPx),
                )
                drawContext.canvas.nativeCanvas.drawText(
                    "锁",
                    x + 6f * densityPx,
                    clipTop + 11f * densityPx,
                    vaultPaint,
                )
            }
            val proxyState = proxyStates[clip.sourcePath]?.state
            if (clip.sourcePath.isNotBlank() &&
                (proxyState == ProxyState.READY || proxyState == ProxyState.QUEUED ||
                    proxyState == ProxyState.GENERATING)
            ) {
                val label = if (proxyState == ProxyState.READY) "代理" else "代理中"
                val badgeW = (if (label.length > 2) 30f else 22f) * densityPx
                val badgeH = 12f * densityPx
                if (clipWidth > badgeW + 6f * densityPx) {
                    val bx = x + clipWidth - badgeW - 3f * densityPx
                    drawRoundRect(
                        color = Palette.Audio.copy(
                            alpha = (if (proxyState == ProxyState.READY) 0.92f else 0.75f) *
                                trackAlpha,
                        ),
                        topLeft = Offset(bx, clipTop + 2f * densityPx),
                        size = Size(badgeW, badgeH),
                        cornerRadius = CornerRadius(4f * densityPx),
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        bx + 3f * densityPx,
                        clipTop + 11f * densityPx,
                        proxyPaint,
                    )
                }
            }
            if (track.kind.isEffectTrack) {
                // Strength meter (issue #84): the item's coverage is its block,
                // the filled part is its strength. Both are read off the model
                // so a trimmed item and its throttle stay in one place.
                val strength = clip.strength.coerceIn(0f, 1f)
                val meterTop = clipTop + clipHeight - 3f * densityPx
                drawLine(
                    color = laneColor(track.kind).copy(alpha = 0.35f * trackAlpha),
                    start = Offset(x + 3f * densityPx, meterTop),
                    end = Offset(x + clipWidth - 3f * densityPx, meterTop),
                    strokeWidth = 2.5f * densityPx,
                )
                drawLine(
                    color = laneColor(track.kind).copy(alpha = 0.95f * trackAlpha),
                    start = Offset(x + 3f * densityPx, meterTop),
                    end = Offset(
                        x + 3f * densityPx + (clipWidth - 6f * densityPx) * strength,
                        meterTop,
                    ),
                    strokeWidth = 2.5f * densityPx,
                )
            } else if (track.kind == TrackKind.AUDIO) {
                // Simple RMS envelope sampled 200 times and cached per clip.
                val points = waveforms[clip.id]
                if (points != null && points.size > 1 && clipWidth > 10f * densityPx) {
                    val peak = points.maxOrNull()?.coerceAtLeast(0.0001f) ?: 0.0001f
                    val midY = clipTop + clipHeight / 2f
                    val barStep = clipWidth / points.size
                    points.forEachIndexed { i, value ->
                        val amplitude = (value / peak).coerceIn(0f, 1f) * clipHeight * 0.36f
                        val px = x + (i + 0.5f) * barStep
                        drawLine(
                            color = Palette.Audio.copy(alpha = 0.85f * trackAlpha),
                            start = Offset(px, midY - amplitude),
                            end = Offset(px, midY + amplitude),
                            strokeWidth = (barStep * 0.7f).coerceAtLeast(1f),
                        )
                    }
                }
                // Volume envelope (issue #70): the same keyframe list the 音频
                // panel edits, drawn as a draggable line with round handles.
                val volumeKeys = clip.keyframes
                    .filter { it.property == KeyframeEval.VOLUME }
                    .sortedBy { it.atMs }
                val envelopeTop = top
                val envelopeH = lanePx
                fun envelopeY(gain: Float): Float =
                    envelopeTop + envelopeH * (1f - gain.coerceIn(0f, 2f) / 2f)
                val aa = 0.95f * trackAlpha
                if (volumeKeys.isNotEmpty()) {
                    val keyPoints = volumeKeys.map { key ->
                        Offset(
                            originPx +
                                (KeyframeEval.timelineMsAt(clip, key.atMs) / 1000f -
                                    offsetSec) * pps,
                            envelopeY(key.value),
                        )
                    }
                    val baselineY = envelopeY(
                        KeyframeEval.valueAt(clip, KeyframeEval.VOLUME, 0L),
                    )
                    drawLine(
                        color = Palette.Audio.copy(alpha = aa * 0.7f),
                        start = Offset(x, baselineY),
                        end = keyPoints.first(),
                        strokeWidth = 1.5f * densityPx,
                    )
                    keyPoints.zipWithNext { a, b ->
                        drawLine(
                            color = Palette.Audio.copy(alpha = aa),
                            start = a,
                            end = b,
                            strokeWidth = 1.5f * densityPx,
                        )
                    }
                    drawLine(
                        color = Palette.Audio.copy(alpha = aa * 0.7f),
                        start = keyPoints.last(),
                        end = Offset(x + clipWidth, keyPoints.last().y),
                        strokeWidth = 1.5f * densityPx,
                    )
                    keyPoints.forEach { point ->
                        drawCircle(
                            color = Color(0xFF0C1626),
                            radius = 4.5f * densityPx,
                            center = point,
                        )
                        drawCircle(
                            color = Palette.Audio,
                            radius = 3.2f * densityPx,
                            center = point,
                        )
                    }
                }
            } else if (track.kind == TrackKind.VIDEO && clipWidth > 22f * densityPx) {
                val audible = originalAudio && !track.muted && !clip.muted && clip.volume > 0f
                soundPaint.alpha = if (audible) 255 else 70
                drawContext.canvas.nativeCanvas.drawText(
                    "♪",
                    x + clipWidth - 12f * densityPx,
                    clipTop + 12f * densityPx,
                    soundPaint,
                )
            }
            // Trim handles only on wide enough clips (spec §4.1 / issue #2).
            // 24 dp wide at each edge; the lane itself gives the 56 dp height.
            if (selected && clipWidth >= handleMinWidthPx && !track.locked && !multiSelect) {
                val handleW = minOf(HANDLE_WIDTH_DP * densityPx, clipWidth / 2f)
                val handleH = clipHeight
                val handleTop = clipTop
                val handleColor = Palette.Accent
                drawRoundRect(
                    color = handleColor.copy(alpha = 0.30f),
                    topLeft = Offset(x, handleTop),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(4f * densityPx),
                )
                drawRoundRect(
                    color = handleColor.copy(alpha = 0.30f),
                    topLeft = Offset(x + clipWidth - handleW, handleTop),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(4f * densityPx),
                )
                // Two grip lines keep the handle legible over any clip colour.
                val gripInset = handleW * 0.34f
                listOf(gripInset, handleW - gripInset).forEach { dxFromEdge ->
                    drawLine(
                        color = handleColor,
                        start = Offset(x + dxFromEdge, handleTop + handleH * 0.28f),
                        end = Offset(x + dxFromEdge, handleTop + handleH * 0.72f),
                        strokeWidth = 2f * densityPx,
                    )
                    drawLine(
                        color = handleColor,
                        start = Offset(x + clipWidth - dxFromEdge, handleTop + handleH * 0.28f),
                        end = Offset(x + clipWidth - dxFromEdge, handleTop + handleH * 0.72f),
                        strokeWidth = 2f * densityPx,
                    )
                }
            }
            // Keyframe diamonds on the selected clip (issue #14). One diamond
            // per distinct local time, even when several properties share it.
            if (selected && clip.keyframes.isNotEmpty() && !multiSelect &&
                track.kind != TrackKind.AUDIO
            ) {
                val diamondHalf = KEYFRAME_RADIUS_DP * densityPx
                val centerY = clipTop + clipHeight * 0.5f
                val highlighted = selectedKeyframe?.takeIf { it.clipId == clip.id }
                KeyframeEval.times(clip).forEach { atMs ->
                    val keyX = originPx + ((startMs + atMs / clip.speed.coerceAtLeast(0.25f)) / 1000f -
                        offsetSec) * pps
                    if (keyX < x - diamondHalf || keyX > x + clipWidth + diamondHalf) {
                        return@forEach
                    }
                    val isSelected = highlighted?.atMs == atMs
                    val color = if (isSelected) Palette.Ink else Palette.Audio
                    val path = Path().apply {
                        moveTo(keyX, centerY - diamondHalf)
                        lineTo(keyX + diamondHalf, centerY)
                        lineTo(keyX, centerY + diamondHalf)
                        lineTo(keyX - diamondHalf, centerY)
                        close()
                    }
                    drawPath(path, color)
                    drawPath(
                        path,
                        if (isSelected) Palette.Accent else Color(0xFF0C1626),
                        style = Stroke(width = 1.5f * densityPx),
                    )
                }
            }
        }
    }
    }

    snapGuide?.let { guide ->
        val x = originPx + (guide.timeMs / 1000f - offsetSec) * pps
        if (x in 0f..width) {
            drawSnapLine(
                xPx = x,
                yPx = null,
                label = SnapEngine.label(guide.kind),
                densityPx = densityPx,
                color = when (guide.kind) {
                    SnapKind.PLAYHEAD -> Palette.Accent
                    SnapKind.CLIP_EDGE -> Palette.Accent2
                    SnapKind.WHOLE_SECOND -> Palette.Audio
                    SnapKind.BEAT -> Palette.Vault
                },
            )
        }
    }

    val playheadX = originPx + (playheadMs / 1000f - offsetSec) * pps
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
    // No tracks yet: the canvas keeps some height so the ruler stays usable.
    if (rowCount == 0) {
        drawLine(
            color = Palette.Muted.copy(alpha = 0.2f),
            start = Offset(originPx, rulerPx),
            end = Offset(width, rulerPx),
            strokeWidth = 1f,
        )
    }
}

/**
 * Draws a VIDEO clip's filmstrip inside its rounded block (issue #53). Video
 * clips get one frame per 64 dp slot, centred in each slot and cropped to the
 * slot; a photo clip stretches its single still across the block. Frames the
 * worker has not decoded yet leave the lane colour showing. A black scrim
 * (deeper on the selected clip) keeps the white label readable.
 */
private fun DrawScope.drawClipFilmstrip(
    filmstrip: FilmstripState,
    clip: Clip,
    left: Float,
    fullWidth: Float,
    top: Float,
    height: Float,
    visibleLeft: Float,
    visibleRight: Float,
    densityPx: Float,
    trackAlpha: Float,
) {
    if (fullWidth <= 0f || height <= 0f) return
    val radius = 6f * densityPx
    val path = Path().apply {
        addRoundRect(
            RoundRect(
                left = left.coerceAtMost(visibleLeft),
                top = top,
                right = (left + fullWidth).coerceAtLeast(visibleRight),
                bottom = top + height,
                radiusX = radius,
                radiusY = radius,
            ),
        )
    }
    clipPath(path) {
        if (isImagePath(clip.sourcePath)) {
            val image = filmstrip.image(clip.id, clip.inMs) ?: return@clipPath
            drawThumb(
                image,
                left = left,
                top = top,
                width = fullWidth,
                height = height,
                crop = false,
                alpha = trackAlpha,
            )
        } else {
            val slotPx = FILMSTRIP_SLOT_DP * densityPx
            val count = FilmstripSlots.slotCount(fullWidth, slotPx)
            if (count <= 0) return@clipPath
            val first = ((visibleLeft - left) / slotPx).toInt().coerceIn(0, count - 1)
            val last = (ceil(((visibleRight - left) / slotPx).toDouble()).toInt() - 1)
                .coerceIn(0, count - 1)
            for (slot in first..last) {
                val atMs = FilmstripSlots.frameTimeMs(clip, slot, count)
                val image = filmstrip.image(clip.id, atMs) ?: continue
                drawThumb(
                    image,
                    left = left + slot * slotPx,
                    top = top,
                    width = slotPx,
                    height = height,
                    crop = true,
                    alpha = trackAlpha,
                )
            }
        }
        // Scrim under the label; the clip's border is drawn after this.
        drawRect(
            color = Color.Black.copy(alpha = 0.28f * trackAlpha),
            topLeft = Offset(visibleLeft, top),
            size = Size((visibleRight - visibleLeft).coerceAtLeast(0f), height),
        )
    }
}

/** Draws one frame into a block, cropping to fill (video) or stretching (photo). */
private fun DrawScope.drawThumb(
    image: ImageBitmap,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    crop: Boolean,
    alpha: Float,
) {
    if (width <= 0f || height <= 0f || image.width <= 0 || image.height <= 0) return
    val sourceWidth = image.width
    val sourceHeight = image.height
    var srcLeft = 0
    var srcTop = 0
    var srcWidth = sourceWidth
    var srcHeight = sourceHeight
    if (crop) {
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val targetAspect = width / height
        if (sourceAspect > targetAspect) {
            srcWidth = (sourceHeight * targetAspect).roundToInt().coerceAtLeast(1)
            srcLeft = (sourceWidth - srcWidth) / 2
        } else if (sourceAspect < targetAspect) {
            srcHeight = (sourceWidth / targetAspect).roundToInt().coerceAtLeast(1)
            srcTop = (sourceHeight - srcHeight) / 2
        }
    }
    drawImage(
        image = image,
        srcOffset = IntOffset(srcLeft, srcTop),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = IntSize(
            width.roundToInt().coerceAtLeast(1),
            height.roundToInt().coerceAtLeast(1),
        ),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

/** Grey diagonal hatching that marks a clip whose source file is gone. */
private fun DrawScope.drawMissingHatch(
    x: Float,
    top: Float,
    width: Float,
    height: Float,
    densityPx: Float,
) {
    drawRoundRect(
        color = Color(0xFF6B7484).copy(alpha = 0.45f),
        topLeft = Offset(x, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(6f * densityPx),
    )
    val step = 7f * densityPx
    val stroke = 1.2f * densityPx
    // Clip to the clip's rounded rect so hatches cannot spill into the lane.
    val path = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                left = x,
                top = top,
                right = x + width,
                bottom = top + height,
                radiusX = 6f * densityPx,
                radiusY = 6f * densityPx,
            ),
        )
    }
    clipPath(path) {
        var offset = -height
        while (offset < width) {
            drawLine(
                color = Color(0xFFE6EBF3).copy(alpha = 0.30f),
                start = Offset(x + offset, top + height),
                end = Offset(x + offset + height, top),
                strokeWidth = stroke,
            )
            offset += step
        }
    }
}

/** Header column: one row per track, drag a row vertically to reorder. */
@Composable
private fun TrackHeaders(
    tracks: List<Track>,
    modifier: Modifier = Modifier,
    headerWidth: androidx.compose.ui.unit.Dp,
    lanes: LaneLayout,
    /** 大触控模式, so a drag targets the same lane heights the canvas draws. */
    cellsLargeTouch: Boolean = false,
    trackGap: androidx.compose.ui.unit.Dp,
    rulerHeight: androidx.compose.ui.unit.Dp,
    densityPx: Float,
    haptics: HapticFeedback,
    onToggleMute: (Track) -> Unit,
    onToggleVisible: (Track) -> Unit,
    onToggleLock: (Track) -> Unit,
    onReorder: (List<String>) -> Unit,
    onPanBy: (Float) -> Unit = {},
    /** Vertical lane scroll shared with the canvas (#52). */
    scrollPx: Float = 0f,
) {
    val tracksState by rememberUpdatedState(tracks)
    val onPanByState by rememberUpdatedState(onPanBy)
    Column(modifier.width(headerWidth).fillMaxHeight()) {
        Spacer(Modifier.height(rulerHeight))
        // Headers move with the lanes but the ruler row above them does not.
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .offset(y = with(LocalDensity.current) { (-scrollPx).toDp() }),
            ) {
        tracks.forEachIndexed { index, track ->
            TrackHeaderCell(
                track = track,
                // Number tracks within their own kind from the bottom up, so
                // the base track is V1 and one added above it is V2 (#52).
                index = tracks.drop(index).count { it.kind == track.kind } - 1,
                onToggleMute = { onToggleMute(track) },
                onToggleVisible = { onToggleVisible(track) },
                onToggleLock = { onToggleLock(track) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(lanes.heightsDp.getOrElse(index) { TRACK_HEIGHT_DP }.dp)
                    .padding(bottom = trackGap)
                    .pointerInput(track.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalDy = 0f
                            var totalDx = 0f
                            var dragged = false
                            var horizontal = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                totalDy = change.position.y - down.position.y
                                totalDx = change.position.x - down.position.x
                                if (!dragged && (abs(totalDy) > viewConfiguration.touchSlop ||
                                        abs(totalDx) > viewConfiguration.touchSlop)
                                ) {
                                    dragged = true
                                    // Dominant horizontal drag pans the strip;
                                    // a vertical one reorders the tracks.
                                    horizontal = abs(totalDx) > abs(totalDy)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                if (dragged) event.changes.forEach { it.consume() }
                            }
                            if (!dragged) return@awaitEachGesture
                            if (horizontal) {
                                onPanByState(totalDx)
                                return@awaitEachGesture
                            }
                            val current = tracksState
                            val from = current.indexOfFirst { it.id == track.id }
                            if (from < 0) return@awaitEachGesture
                            // Per-kind lanes: convert the drag into content
                            // space and take the nearest row edge, instead of
                            // dividing by one uniform cell height (#90).
                            val laneLayout = laneLayoutOf(current, cellsLargeTouch)
                            val target = EditorLayout.nearestRowBoundary(
                                laneLayout,
                                laneLayout.topsDp[from] + totalDy / densityPx,
                            ).coerceIn(0, current.size - 1)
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
    // 72 dp column (doc rule 6): the icon + name own the first row, the three
    // 24 dp controls the second. All three controls fit side by side, so the
    // header cannot squeeze one out of the lane.
    val trackLabel = track.name ?: defaultTrackName(track.kind, index)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Surface.copy(alpha = 0.45f))
            .padding(start = 3.dp, end = 1.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = trackIcon(track.kind),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = laneColor(track.kind),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                text = trackLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // The glyph alone is ambiguous to TalkBack, so the content
        // description names both the action and the track (issue #23b §2).
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeaderToggle(
                label = "M",
                active = track.muted,
                description = (if (track.muted) "取消静音 " else "静音 ") + trackLabel,
                onClick = onToggleMute,
            )
            HeaderToggle(
                label = if (track.visible) "👁" else "—",
                active = !track.visible,
                description = (if (track.visible) "隐藏轨道 " else "显示轨道 ") + trackLabel,
                onClick = onToggleVisible,
            )
            HeaderToggle(
                label = if (track.locked) "🔒" else "🔓",
                active = track.locked,
                description = (if (track.locked) "解锁轨道 " else "锁定轨道 ") + trackLabel,
                onClick = onToggleLock,
            )
        }
    }
}

@Composable
private fun HeaderToggle(label: String, active: Boolean, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            // Three 22 dp controls fit the 72 dp header's inner width. The
            // visible square doubles as the target; TalkBack announces it.
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (active) {
                    Modifier.border(2.dp, Palette.Accent, RoundedCornerShape(6.dp))
                } else {
                    Modifier
                },
            )
            .clickable(onClickLabel = description, onClick = onClick)
            .a11yButton(description, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            // One glyph in 22 dp: a fixed 10 sp so 1.3× font scale cannot
            // overflow the glyph box (#90).
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

/** 32 dp rounded-rect toggle (12 dp radius) used by 磁吸 / 原声 / 节拍. */
@Composable
private fun SnapChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            // 40 dp target: the option row is a fixed 48 dp band (#90).
            .height(40.dp)
            .clickable(onClickLabel = label, onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
                // Active state adds a 2 dp outline, not just colour (SPEC §16).
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) Palette.Accent else Palette.Muted,
            )
        }
    }
}

/**
 * 48 dp first/last-frame preview anchored above the handle being dragged. The
 * frame is debounced 80 ms and decoded off the main thread through [loader],
 * with [cache] keyed on 100 ms buckets.
 */
@Composable
private fun TrimThumbnail(
    clip: Clip?,
    atMs: Long,
    anchor: TrimAnchor?,
    loader: ThumbnailLoader?,
    cache: TrimFrameCache,
    densityPx: Float,
) {
    val path = clip?.sourcePath.orEmpty()
    if (clip == null || path.isBlank() || loader == null || isImagePath(path)) return
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path, atMs) {
        val hit = cache.get(path, atMs)
        if (hit != null) {
            bitmap = hit
            return@LaunchedEffect
        }
        bitmap = null
        delay(THUMB_DEBOUNCE_MS)
        val frame = withTimeoutOrNull(1_500L) { loader(path, atMs) }
        if (frame != null) {
            cache.put(path, atMs, frame)
            bitmap = frame
        }
    }
    if (anchor == null) return
    val thumbPx = TRIM_THUMB_DP * densityPx
    val density = LocalDensity.current
    // Centre the preview on the handle, just above its lane; on the first
    // lane clamp to the strip's top edge instead of clipping above it.
    val x = anchor.centerX - thumbPx / 2f
    val y = (anchor.topY - thumbPx - 6f * densityPx).coerceAtLeast(0f)
    Box(
        modifier = Modifier
            .offset(x = with(density) { x.toDp() }, y = with(density) { y.toDp() })
            .size(TRIM_THUMB_DP.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.SurfaceHi)
            .border(1.dp, Palette.Accent.copy(alpha = 0.7f), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val frame = bitmap
        if (frame != null) {
            Image(
                bitmap = frame.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = formatTrimTime(atMs),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

private fun isImagePath(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase() in
        setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")

private val FILMSTRIP_VIDEO_EXTENSIONS =
    setOf("mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "ts")

private fun isVideoPath(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase() in FILMSTRIP_VIDEO_EXTENSIONS

private fun clipLabel(clip: Clip): String = when {
    clip.filterId != null || clip.effectId != null -> clipEffectLabel(clip)
    clip.text != null -> clip.text.text.ifBlank { "文字" }
    clip.stickerAsset != null -> builtinStickerLabel(clip.stickerAsset) ?: "贴纸"
    clip.stickerPath != null -> "保险箱素材".takeIf { clip.vaultOrigin != null } ?: "贴纸"
    clip.vaultOrigin != null -> "保险箱素材"
    else -> clip.sourcePath.substringAfterLast('/')
}

internal fun trackIcon(kind: TrackKind): String = when (kind) {
    TrackKind.VIDEO -> "V"
    TrackKind.AUDIO -> "A"
    TrackKind.TEXT -> "T"
    TrackKind.STICKER -> "S"
    TrackKind.EFFECT -> "FX"
    TrackKind.FILTER -> "滤"
}

internal fun laneColor(kind: TrackKind): Color = when (kind) {
    TrackKind.VIDEO -> Palette.Accent2
    TrackKind.AUDIO -> Palette.Vault
    TrackKind.TEXT -> Palette.Accent
    TrackKind.STICKER -> Palette.Audio
    // Effect tracks sit over the picture but must stay distinguishable from
    // video; 滤镜 reuses the audio amber as its own hue (issue #84).
    TrackKind.EFFECT -> Palette.Danger
    TrackKind.FILTER -> Palette.Audio
}

/**
 * Moves one clip edge to an absolute timeline time from the numeric trim
 * dialog. Returns the clip unchanged when the result would be shorter than
 * [MIN_CLIP_DURATION_MS], leaves the timeline before 0, or moves the in-point
 * past the media's out-point. Unlike dragging this does not snap: the user
 * typed an exact time.
 */
internal fun trimClipTo(clip: Clip, handle: TrimHandle, targetMs: Long): Clip {
    val speed = clip.speed.coerceAtLeast(0.25f)
    val end = clip.endMs()
    return when (handle) {
        TrimHandle.LEFT -> {
            if (targetMs < 0L || end - targetMs < MIN_CLIP_DURATION_MS) return clip
            if (clip.sourcePath.isBlank()) {
                clip.copy(timelineStartMs = targetMs, outMs = clip.inMs + (end - targetMs))
            } else {
                val deltaSource = ((targetMs - clip.timelineStartMs) * speed).roundToLong()
                val newIn = clip.inMs + deltaSource
                if (newIn < 0L || clip.outMs - newIn < MIN_CLIP_DURATION_MS) return clip
                val effectiveStart = clip.timelineStartMs +
                    ((newIn - clip.inMs) / speed.toDouble()).roundToLong()
                clip.copy(timelineStartMs = effectiveStart, inMs = newIn)
            }
        }
        TrimHandle.RIGHT -> {
            if (targetMs - clip.timelineStartMs < MIN_CLIP_DURATION_MS) return clip
            if (clip.sourcePath.isBlank()) {
                clip.copy(outMs = clip.inMs + (targetMs - clip.timelineStartMs))
            } else {
                val deltaSource = ((targetMs - end) * speed).roundToLong()
                val newOut = clip.outMs + deltaSource
                if (newOut - clip.inMs < MIN_CLIP_DURATION_MS) return clip
                if (clip.sourceDurationMs > 0L && newOut > clip.sourceDurationMs) return clip
                clip.copy(outMs = newOut)
            }
        }
    }
}

/**
 * Absolute overlay drawing the transition affordances on the strip (issue #16):
 * a small `＋` bubble at every adjacent join on a VIDEO track without a
 * transition, and a badge on joins that have one. Taps open the picker;
 * long-pressing a badge opens 修改 / 删除. Positions are recomputed from the
 * live scroll state so they follow pan and zoom.
 */
@Composable
private fun TransitionJoinLayer(
    project: Project,
    placementsByTrack: Map<String, TrackPlacements>,
    offsetProvider: () -> Float,
    stripWidthPx: Float,
    durationMs: Long,
    pps: Float,
    originPx: Float = 0f,
    rulerHeight: androidx.compose.ui.unit.Dp,
    lanes: LaneLayout,
    onTap: (Clip) -> Unit,
    onLongPress: (Clip) -> Unit,
    /** Vertical lane scroll; badges move with their lanes (#52). */
    scrollYPx: Float = 0f,
) {
    val offsetSec = offsetProvider()
    val window = StripWindowMath.visible(
        offsetSec = offsetSec - originPx / pps.coerceAtLeast(1f) -
            (stripWidthPx / pps.coerceAtLeast(1f)) / 2f,
        pxPerSec = pps,
        widthPx = stripWidthPx * 2f,
        durationMs = durationMs,
    )
    project.tracks.forEachIndexed { index, track ->
        if (track.kind != TrackKind.VIDEO || track.locked) return@forEachIndexed
        // Effective placements are already sorted and carry the transition
        // shift, so neither the layout nor `effectiveClipOf` runs per join.
        val sorted = placementsByTrack[track.id] ?: return@forEachIndexed
        for (clipIndex in sorted.visibleRange(window)) {
            if (clipIndex == 0) continue
            val placed = sorted.items[clipIndex]
            val incoming = placed.clip
            val outgoing = sorted.items[clipIndex - 1].clip
            if (!TransitionWindow.isAdjacent(outgoing, incoming)) continue
            if (TransitionWindow.maxDurationMs(outgoing, incoming) <
                MIN_TRANSITION_MS
            ) {
                continue
            }
            // A transition moves the incoming clip left to the overlap start,
            // which is where the join is drawn, so the badge follows it.
            val joinMs = placed.startMs
            // `x` is in strip pixels; convert before offsetting in dp.
            val xPx = originPx + ((joinMs / 1000f - offsetSec) * pps) - 11f
            val x = with(LocalDensity.current) { xPx.toDp() }
            val laneTop = rulerHeight + lanes.topsDp.getOrElse(index) { 0f }.dp -
                with(LocalDensity.current) { scrollYPx.toDp() }
            val laneHeight = lanes.heightsDp.getOrElse(index) { TRACK_HEIGHT_DP }.dp
            // A row scrolled under the pinned ruler keeps its clip pixels but
            // not its tap targets.
            if (laneTop + laneHeight <= rulerHeight) continue
            val existing = TransitionWindow.overlapFor(
                outgoing,
                incoming,
                incoming.transitionIn,
            )
            val joinLabel = if (existing != null) {
                "编辑转场 " + transitionSummary(existing.transition)
            } else {
                "添加转场"
            }
            Box(
                modifier = Modifier
                    .offset(x = x, y = laneTop + 2.dp)
                    // 48 dp invisible hit area around the 22 dp badge (SPEC §16).
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .a11yButton(joinLabel, onTap = { onTap(incoming) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                existing != null -> Palette.Accent
                                else -> Palette.SurfaceHi
                            },
                        )
                        .border(
                            width = 1.dp,
                            color = if (existing != null) Palette.Accent else Palette.Line,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .pointerInput(incoming.id, incoming.transitionIn, pps, offsetSec) {
                            detectTapGestures(
                                onTap = { onTap(incoming) },
                                onLongPress = {
                                    if (existing != null) onLongPress(incoming) else onTap(incoming)
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (existing != null) {
                        val kind = incoming.transitionIn?.kind ?: TransitionKind.DISSOLVE
                        Text(
                            text = TransitionKind.shortLabel(kind),
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.OnAccent,
                        )
                    } else {
                        Text(
                            text = "＋",
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Muted,
                        )
                    }
                }
            }
        }
    }
}

/** `叠化 · 0.5 s`, the badge subtitle in the picker and action sheet. */
internal fun transitionSummary(transition: Transition): String =
    "${TransitionKind.label(transition.kind)} · " +
        String.format(java.util.Locale.US, "%.1f s", transition.durationMs / 1000f)

/**
 * TalkBack overlay for the canvas timeline (issue #23c): one transparent node
 * per clip, laid out where the clip is drawn. Nodes are clickable so TalkBack
 * can select a clip, but the gesture layer underneath keeps pointer input, so
 * normal dragging never hits this layer.
 */
@Composable
private fun ClipA11yLayer(
    project: Project,
    placementsByTrack: Map<String, TrackPlacements>,
    offsetProvider: () -> Float,
    stripWidthPx: Float,
    durationMs: Long,
    pps: Float,
    originPx: Float = 0f,
    rulerHeight: androidx.compose.ui.unit.Dp,
    lanes: LaneLayout,
    selectedClipId: String?,
    selectedClipIds: Set<String> = emptySet(),
    onSelect: (Clip?) -> Unit,
    /** Vertical lane scroll; nodes follow their lanes (#52). */
    scrollYPx: Float = 0f,
) {
    val offsetSec = offsetProvider()
    val window = StripWindowMath.visible(
        offsetSec = offsetSec - originPx / pps.coerceAtLeast(1f) -
            (stripWidthPx / pps.coerceAtLeast(1f)) / 2f,
        pxPerSec = pps,
        widthPx = stripWidthPx * 2f,
        durationMs = durationMs,
    )
    val density = LocalDensity.current
    val scrollDp = with(density) { scrollYPx.toDp() }
    project.tracks.forEachIndexed { trackIndex, track ->
        val laneHeight = lanes.heightsDp.getOrElse(trackIndex) { TRACK_HEIGHT_DP }.dp
        val laneHeightPx = with(density) { laneHeight.toPx() }
        val placements = placementsByTrack[track.id] ?: return@forEachIndexed
        val total = placements.items.size
        for (clipIndex in placements.visibleRange(window)) {
            val placement = placements.items[clipIndex]
            val clip = placement.clip
            val left = originPx + (placement.startMs / 1000f - offsetSec) * pps
            val right = originPx +
                (placement.startMs / 1000f + placement.durationMs / 1000f - offsetSec) * pps
            if (right <= 0f) continue
            val x = with(density) { left.coerceAtLeast(0f).toDp() }
            val width = with(density) {
                (right - left).coerceAtLeast(laneHeightPx).toDp()
            }
            val top = rulerHeight +
                lanes.topsDp.getOrElse(trackIndex) { 0f }.dp - scrollDp
            if (top + laneHeight <= rulerHeight) continue
            val label = clipLabel(clip)
            val duration = formatTimelineTime(placement.durationMs)
            Box(
                Modifier
                    .offset(x = x, y = top)
                    .width(width)
                    .height(laneHeight)
                    .a11yNode(
                        description = (if (clip.id in selectedClipIds) "已选，" else "") +
                            "片段 $label，$duration，第 ${clipIndex + 1} 段，共 $total 段",
                        selected = clip.id == selectedClipId || clip.id in selectedClipIds,
                        onTap = { onSelect(clip) },
                    ),
            )
        }
    }
}
fun Project.mediaClipsInOrder(): List<Clip> =
    tracks.flatMap { track -> track.clips.sortedBy { it.timelineStartMs } }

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
    durationProvider: () -> Long = { projectProvider().effectiveDurationMs() },
    selectedClipId: () -> String?,
    /** Non-empty while multi-select is active; taps toggle, drags move all. */
    multiSelectedIds: () -> Set<String> = { emptySet() },
    playheadProvider: () -> Long,
    snapEnabled: () -> Boolean,
    thresholdPx: Float,
    /** Screen x where timeline time equals [offsetProvider]. */
    originPx: Float = 0f,
    /** Per-kind lane geometry, shared with the drawing and the headers (#90). */
    lanes: LaneLayout? = null,
    /** Vertical lane scroll in pixels, shared with the canvas (#52). */
    scrollProvider: () -> Float = { 0f },
    setScroll: (Float) -> Unit = {},
    maxScrollProvider: () -> Float = { 0f },
    /** Keep the playhead centred while content is dragged (landscape). */
    centerPlayheadOnPan: Boolean = false,
    onSelect: (Clip?) -> Unit,
    onSeek: (Long) -> Unit,
    onSeekStart: () -> Unit,
    onSeekEnd: () -> Unit,
    onEditClip: (Clip) -> Unit,
    onMoveSelection: (Long) -> Unit = {},
    /** Long-press drop on another track (issue #51). */
    onMoveClipToTrack: (Clip, String, Long) -> Unit = { _, _, _ -> },
    /** Report the highlighted drop row; null clears it. */
    onDragTargetRow: (Int?) -> Unit = {},
    /** Long-press drag dropped over an incompatible row. */
    onMoveRejected: () -> Unit = {},
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onTrimPreview: (TrimPreview?, TrimAnchor?) -> Unit,
    onTrimRejected: () -> Unit,
    onEdgeDoubleTap: (Clip, TrimHandle) -> Unit,
    onLongPressClip: (Clip) -> Unit,
    /** Haptic acknowledgement when the long-press drag arms. */
    onLongPressDragStart: () -> Unit = {},
    onSnap: (SnapResult) -> Unit,
    onClearSnap: () -> Unit,
    /** Live value chip (issue #69); null means the gesture ended. */
    onDragReadout: (TimelineReadout?) -> Unit = {},
    onZoomLabel: (String) -> Unit,
    onPanEnd: (Float) -> Unit,
    selectedKeyframe: () -> KeyframeSelection? = { null },
    onKeyframeTap: (Clip, Long) -> Unit = { _, _ -> },
    onKeyframeDrag: (Clip, Long, Long) -> Unit = { _, _, _ -> },
    /** Audio envelope gestures (issue #70); times are clip-local. */
    onVolumePointDrag: (Clip, Long, Long, Float) -> Unit = { _, _, _, _ -> },
    onVolumePointToggle: (Clip, Long) -> Unit = { _, _ -> },
    onVolumePointReset: (Clip, Long) -> Unit = { _, _ -> },
    beatsProvider: () -> List<Long> = { emptyList() },
    largeTouch: Boolean = false,
) {
    val rulerPx = RULER_HEIGHT_DP.dp.toPx()
    val density = this.density
    // 8 dp invisible expansion past each clip edge, on top of the 24 dp
    // visible handle; the lane gives the gesture its 56 dp height.
    val edgePx = HANDLE_TOUCH_EXPANSION_DP.dp.toPx()
    val handlePx = HANDLE_WIDTH_DP.dp.toPx()
    val minClipPx =
        (if (largeTouch) LARGE_MIN_CLIP_WIDTH_DP else MIN_CLIP_WIDTH_DP).dp.toPx()
    val thumbPx = TRIM_THUMB_DP.dp.toPx()
    val slop = viewConfiguration.touchSlop
    // Persists across gestures so two quick taps on the same handle count as
    // a double tap, which opens the numeric trim dialog.
    var lastHandleTapMs = 0L
    var lastHandleTapKey: String? = null
    // Original clip and local time of an in-flight keyframe diamond drag, plus
    // its current position so each step moves the diamond from where it is.
    var keyframeDragStart: Pair<Clip, Long>? = null
    var keyframeDragCurrent: Long? = null
    // Audio envelope drag (issue #70): the point's local time and its current
    // gain, so every step updates the same key.
    var volumeDragStart: Pair<Clip, Long>? = null
    var volumeDragCurrent: Long? = null
    var lastVolumeTapMs = 0L
    var lastVolumeTapKey: String? = null

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val ppsAtDown = ppsProvider()
        val offsetAtDown = offsetProvider()
        val projectAtDown = projectProvider()
        val ruler = down.position.y < rulerPx
        // Row hit-testing works in content space; the ruler is not scrolled.
        val scrollAtDown = scrollProvider()

        fun rowAt(y: Float): Int? {
            if (y < rulerPx) return null
            val contentY = y - rulerPx + scrollAtDown
            if (contentY < 0f) return null
            // Per-kind lanes: ask the shared layout which row this y is in
            // instead of dividing by one uniform height (#90).
            return EditorLayout.rowAt(lanes, contentY / density)
        }

        fun trackAt(y: Float): Track? =
            rowAt(y)?.let { projectAtDown.tracks.getOrNull(it) }

        fun laneHeightPx(row: Int): Float =
            (lanes?.heightsDp?.getOrNull(row) ?: TRACK_HEIGHT_DP) * density

        fun timeAt(x: Float): Long =
            ((offsetAtDown + (x - originPx) / ppsAtDown) * 1000f)
                .roundToLong().coerceAtLeast(0L)

        fun edgeX(forTrack: Track?, clip: Clip, handle: TrimHandle): Float {
            val placed = forTrack?.effectiveClipOf(clip.id)
            val start = placed?.startMs ?: clip.timelineStartMs
            val end = placed?.endMs ?: clip.endMs()
            return originPx + when (handle) {
                TrimHandle.LEFT -> (start / 1000f - offsetAtDown) * ppsAtDown
                TrimHandle.RIGHT -> (end / 1000f - offsetAtDown) * ppsAtDown
            }
        }

        fun anchorFor(edgePxX: Float, laneY: Float): TrimAnchor = TrimAnchor(
            centerX = edgePxX.coerceIn(thumbPx / 2f, size.width - thumbPx / 2f),
            topY = laneY,
        )

        val track = trackAt(down.position.y)
        val hit: Clip? = track?.let { t ->
            val tMs = timeAt(down.position.x)
            val placements = t.effectiveClips().associateBy { it.clip.id }
            t.clips.lastOrNull { clip ->
                val placed = placements[clip.id]
                tMs >= (placed?.startMs ?: clip.timelineStartMs) &&
                    tMs < (placed?.endMs ?: clip.endMs())
            }
        }
        val locked = track?.locked == true
        // In multi-select a drag moves the whole selection, so trim edges and
        // keyframe diamonds are not hit targets (issue #46).
        val multiIds = multiSelectedIds()
        val multiMode = multiIds.isNotEmpty()
        // Lane row's top edge (window pixels), used to hoist the thumbnail and
        // to place the keyframe diamond hit test.
        val laneTop: Float = when {
            down.position.y < rulerPx -> rulerPx
            else -> rulerPx + (
                (lanes?.topsDp?.getOrNull(rowAt(down.position.y) ?: 0) ?: 0f) * density
                ) - scrollAtDown
        }
        // Height of the lane the gesture started on; keyframe diamonds and the
        // audio envelope position against their own kind's lane (#90).
        val trackPx = laneHeightPx(rowAt(down.position.y) ?: 0)
        // Keyframe diamonds are hit before trim edges and clip moves, but only
        // on the selected clip: every other clip keeps its normal gestures.
        val keyframeHit: Pair<Clip, Long>? = if (hit != null && !locked && !multiMode &&
            track?.kind != TrackKind.AUDIO && hit.id == selectedClipId() &&
            hit.keyframes.isNotEmpty()
        ) {
            val centerY = laneTop + trackPx / 2f
            val tapPx = KEYFRAME_TAP_DP.dp.toPx()
            KeyframeEval.times(hit)
                .map { atMs ->
                    val keyX = originPx +
                        (KeyframeEval.timelineMsAt(hit, atMs) / 1000f - offsetAtDown) * ppsAtDown
                    atMs to Offset(keyX, centerY)
                }                .filter { (_, point) -> (down.position - point).getDistance() <= tapPx }
                .minByOrNull { (_, point) -> (down.position - point).getDistance() }
                ?.let { (atMs, _) -> hit to atMs }
        } else {
            null
        }
        // Volume envelope points on a selected AUDIO clip (issue #70). They are
        // hit before clips and trim edges, like keyframe diamonds.
        fun volumeY(gain: Float): Float =
            laneTop + trackPx * (1f - gain.coerceIn(0f, 2f) / 2f)
        val volumeHit: Pair<Clip, Long>? = if (
            hit != null && !locked && !multiMode && track?.kind == TrackKind.AUDIO &&
            hit.id == selectedClipId()
        ) {
            val tapPx = VOLUME_POINT_TAP_DP.dp.toPx()
            KeyframeEval.times(hit)
                .map { atMs ->
                    val key = hit.keyframes.firstOrNull {
                        it.property == KeyframeEval.VOLUME && it.atMs == atMs
                    }
                    val gain = key?.value ?: hit.volume
                    val point = Offset(
                        originPx + (KeyframeEval.timelineMsAt(hit, atMs) / 1000f - offsetAtDown) *
                            ppsAtDown,
                        volumeY(gain),
                    )
                    atMs to point
                }
                .filter { (_, point) -> (down.position - point).getDistance() <= tapPx }
                .minByOrNull { (_, point) -> (down.position - point).getDistance() }
                ?.let { (atMs, _) -> hit to atMs }
        } else {
            null
        }
        val zone: Zone? = if (hit != null && !locked && !multiMode &&
            keyframeHit == null && volumeHit == null
        ) {
            val left = edgeX(track, hit, TrimHandle.LEFT)
            val right = edgeX(track, hit, TrimHandle.RIGHT)
            // Visible 24 dp handle plus 8 dp invisible expansion past the edge.
            val inLeft = down.position.x in (left - edgePx)..(left + handlePx)
            val inRight = down.position.x in (right - handlePx)..(right + edgePx)
            when {
                right - left < minClipPx -> Zone.MIDDLE
                inLeft && inRight ->
                    if (down.position.x - left <= right - down.position.x) Zone.LEFT else Zone.RIGHT
                inLeft -> Zone.LEFT
                inRight -> Zone.RIGHT
                else -> Zone.MIDDLE
            }
        } else {
            null
        }
        var mode: DragMode = when {
            ruler -> DragMode.SEEK
            volumeHit != null -> DragMode.VOLUME_POINT
            keyframeHit != null -> DragMode.KEYFRAME
            zone == Zone.LEFT -> DragMode.TRIM_LEFT
            zone == Zone.RIGHT -> DragMode.TRIM_RIGHT
            hit != null && multiMode && hit.id in multiIds -> DragMode.MOVE_GROUP
            // In multi-select a drag on an unselected clip pans instead of
            // editing it: tapping is how a clip joins the selection (#46).
            hit != null && !multiMode -> DragMode.MOVE
            else -> DragMode.PAN
        }
        val trimHandle: TrimHandle? = when (mode) {
            DragMode.TRIM_LEFT -> TrimHandle.LEFT
            DragMode.TRIM_RIGHT -> TrimHandle.RIGHT
            else -> null
        }
        // Lane row's top edge (window pixels), used to hoist the thumbnail.
        var origin = hit
        var last = down.position
        var totalDx = 0f
        var totalDy = 0f
        var moved = false
        // Timeline ms already applied by an in-flight multi-select drag.
        var groupAppliedMs = 0L
        var zoomed = false
        var seekNotified = false
        var trimRejected = false
        var editStarted = false
        // Long-press drag state (#51): the start column and row are frozen when
        // the drag is armed so the move follows the finger without drift.
        var longPressDrag = false
        var dragStartMs = 0L
        var sourceTrackId = ""
        var targetTrackId = ""
        var targetRow: Int? = null
        var droppedOnIncompatible = false
        val velocityTracker = VelocityTracker()
        velocityTracker.addPosition(down.uptimeMillis, down.position)

        // Race the first pointer event against the long-press timeout: a still
        // finger past the timeout arms the long-press drag; anything earlier
        // is a tap or a normal drag. This keeps the up event for the idle path.
        val first = withTimeoutOrNull(LONG_PRESS_MS) { awaitPointerEvent() }
        val canArmDrag = hit != null && !locked && !multiMode &&
            keyframeHit == null && volumeHit == null
        if (first == null && canArmDrag) {
            val pressedClip = hit!!
            val pressedTrack = track!!
            // Long-press and release without moving still enters multi-select
            // (#46); moving first switches to the free drag below.
            mode = DragMode.LONG_MOVE
            longPressDrag = true
            dragStartMs = pressedClip.timelineStartMs
            sourceTrackId = pressedTrack.id
            targetTrackId = pressedTrack.id
            targetRow = projectAtDown.tracks.indexOfFirst { it.id == pressedTrack.id }
                .takeIf { it >= 0 }
            if (!multiMode) onSelect(pressedClip)
            onDragTargetRow(targetRow)
            onLongPressDragStart()
        } else if (first == null) {
            while (true) {
                val released = awaitPointerEvent()
                if (released.changes.none { it.pressed }) break
            }
            if (hit != null) {
                // In multi-select a long press must not toggle the pressed
                // clip the way a tap does; only the first press selects.
                if (!multiMode) onSelect(hit)
                if (track?.kind == TrackKind.AUDIO && !multiMode && !locked) {
                    // Audio lane: long-press adds a volume point, or removes
                    // the one under the finger (issue #70). It never opens the
                    // clip menu, which is a video-row gesture.
                    onVolumePointToggle(
                        hit,
                        KeyframeEval.snapKeyframeMs(
                            KeyframeEval.localMsAt(hit, timeAt(down.position.x)),
                        ).coerceIn(0L, KeyframeEval.clipSpanMs(hit)),
                    )
                } else {
                    onLongPressClip(hit)
                }
            }
            return@awaitEachGesture
        }

        var event: PointerEvent = first ?: awaitPointerEvent()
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
                val maxOffset = TimelineZoom.maxOffsetSec(projectProvider().effectiveDurationMs())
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
            totalDy += delta.y
            // A long-press drag counts vertical motion too, so a pure row
            // change is an edit, not a still finger.
            val crossedSlop = if (longPressDrag || mode == DragMode.PAN ||
                mode == DragMode.MOVE
            ) {
                totalDx * totalDx + totalDy * totalDy > slop * slop
            } else {
                abs(totalDx) > slop
            }
            if (!moved && crossedSlop) {
                moved = true
                if (mode == DragMode.SEEK) {
                    onSeekStart()
                    seekNotified = true
                }
                // Show the edge frame as soon as the trim starts moving.
                if (origin != null && trimHandle != null) {
                    val c = origin!!
                    onTrimPreview(
                        TrimPreview(c.id, c.timelineStartMs, if (trimHandle == TrimHandle.LEFT) c.inMs else c.outMs),
                        anchorFor(edgeX(track, c, trimHandle), laneTop),
                    )
                }
                if ((mode == DragMode.MOVE || mode == DragMode.MOVE_GROUP ||
                        mode == DragMode.LONG_MOVE || trimHandle != null ||
                        mode == DragMode.KEYFRAME || mode == DragMode.VOLUME_POINT) &&
                    origin != null
                ) {
                    if (mode == DragMode.KEYFRAME) {
                        keyframeDragStart = keyframeHit
                        keyframeDragCurrent = keyframeHit?.second
                    }
                    if (mode == DragMode.VOLUME_POINT) {
                        volumeDragStart = volumeHit
                        volumeDragCurrent = volumeHit?.second
                    }
                    editStarted = true
                    onEditStart()
                }
            }
            if (moved) {
                when (mode) {
                    DragMode.PAN -> {
                        if (abs(totalDy) > abs(totalDx)) {
                            // Vertical drags over the lanes scroll the track
                            // rows under the pinned ruler (issue #52).
                            setScroll((scrollProvider() - delta.y).coerceIn(0f, maxScrollProvider()))
                        } else {
                        val maxOffset = TimelineZoom.maxOffsetSec(durationProvider())
                        val nextOffset = (offsetProvider() - delta.x / ppsProvider())
                            .coerceIn(0f, maxOffset)
                        setOffset(nextOffset)
                        if (centerPlayheadOnPan) {
                            // CapCut-style landscape reference: content moves
                            // under a playhead that stays at the viewport centre.
                            val centreMs = ((nextOffset +
                                (size.width / 2f - originPx) / ppsProvider()) * 1000f)
                                .roundToLong()
                                .coerceIn(0L, durationProvider())
                            onSeek(centreMs)
                        }
                        }
                    }
                    DragMode.SEEK -> onSeek(
                        ((offsetProvider() + (change.position.x - originPx) /
                            ppsProvider()) * 1000f)
                            .roundToLong().coerceIn(0L, durationProvider()),
                    )
                    DragMode.LONG_MOVE -> {
                        // Free drag (issue #51): horizontal time follows the
                        // frozen start, vertical crossing picks a same-kind
                        // row. A row that cannot take the clip keeps the clip
                        // on its source track and reports the rejection on
                        // drop.
                        val projectNow = projectProvider()
                        val movedClip = projectNow.tracks.asSequence()
                            .flatMap { it.clips.asSequence() }
                            .firstOrNull { it.id == hit!!.id }
                        val sourceKind = projectNow.tracks
                            .firstOrNull { it.id == sourceTrackId }?.kind
                        val hoveredRow = rowAt(change.position.y)
                        if (hoveredRow != null) {
                            val rowTrack = projectAtDown.tracks.getOrNull(hoveredRow)
                            val compatible = rowTrack != null &&
                                rowTrack.kind == sourceKind &&
                                !rowTrack.locked
                            when {
                                rowTrack == null -> Unit
                                compatible -> {
                                    targetTrackId = rowTrack.id
                                    targetRow = hoveredRow
                                    droppedOnIncompatible = false
                                    onDragTargetRow(targetRow)
                                }
                                else -> {
                                    // Another kind (or a locked row): show the
                                    // source row as the fallback target and
                                    // remember that the drop is illegal.
                                    targetTrackId = sourceTrackId
                                    targetRow = projectAtDown.tracks
                                        .indexOfFirst { it.id == sourceTrackId }
                                        .takeIf { it >= 0 }
                                    droppedOnIncompatible = true
                                    onDragTargetRow(targetRow)
                                }
                            }
                        }
                        if (movedClip != null) {
                            val requested = (dragStartMs + pxToMs(totalDx, ppsProvider()))
                                .coerceAtLeast(0L)
                            val snap = if (snapEnabled()) {
                                SnapEngine.snap(
                                    timeMs = requested,
                                    project = projectNow,
                                    playheadMs = playheadProvider(),
                                    thresholdPx = thresholdPx,
                                    pxPerSec = ppsProvider(),
                                    enabled = true,
                                    excludeClipId = movedClip.id,
                                    beatPoints = beatsProvider(),
                                )
                            } else {
                                null
                            }
                            val wanted = snap?.timeMs ?: requested
                            val targetTrack = projectNow.tracks
                                .firstOrNull { it.id == targetTrackId }
                            if (targetTrack != null) {
                                // Collisions clamp to the nearest free gap in
                                // the target row instead of overwriting a clip.
                                val start = targetTrack.nearestFreeStart(
                                    requestedMs = wanted,
                                    durationMs = movedClip.durationMs(),
                                    excludeClipId = movedClip.id,
                                )
                                val currentStart = movedClip.timelineStartMs
                                if (start != currentStart ||
                                    targetTrack.id != projectNow.trackOf(movedClip.id)?.id
                                ) {
                                    val updated = movedClip.copy(timelineStartMs = start)
                                    if (targetTrack.id == projectNow.trackOf(movedClip.id)?.id) {
                                        onEditClip(updated)
                                    } else {
                                        onMoveClipToTrack(updated, targetTrack.id, start)
                                    }
                                    if (snap != null && start == snap.timeMs) {
                                        if (snap != lastSnap) onSnap(snap)
                                        lastSnap = snap
                                    } else {
                                        onClearSnap()
                                        lastSnap = null
                                    }
                                    onDragReadout(
                                        TimelineReadout(
                                            timelineReadout(dragStartMs, start - dragStartMs),
                                            originPx + (start / 1000f - offsetProvider()) * ppsProvider(),
                                            laneTop,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    DragMode.MOVE, DragMode.TRIM_LEFT, DragMode.TRIM_RIGHT -> {
                        if (mode == DragMode.MOVE && abs(totalDy) > abs(totalDx)) {
                            // A vertical drag on a clip scrolls the lanes
                            // instead of sliding it in time (#52), so hidden
                            // rows stay reachable even when every lane is full.
                            setScroll((scrollProvider() - delta.y).coerceIn(0f, maxScrollProvider()))
                        } else {
                        val base = origin
                        if (base != null && projectProvider().trackOf(base.id)?.locked != true) {
                            // Every mode snaps its own leading edge to targets
                            // (spec §4.2); a trim follows the dragged edge.
                            val rawEdgeMs = when (mode) {
                                DragMode.TRIM_RIGHT -> base.endMs()
                                else -> base.timelineStartMs
                            } + pxToMs(totalDx, ppsProvider())
                            val snap = if (snapEnabled()) {
                                SnapEngine.snap(
                                    timeMs = rawEdgeMs,
                                    project = projectProvider(),
                                    playheadMs = playheadProvider(),
                                    thresholdPx = thresholdPx,
                                    pxPerSec = ppsProvider(),
                                    enabled = true,
                                    excludeClipId = base.id,
                                    beatPoints = beatsProvider(),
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
                                // The drag crossed the 100 ms floor: keep the last
                                // valid value and flag the rejection visibly.
                                if (mode != DragMode.MOVE && !trimRejected) {
                                    trimRejected = true
                                    onTrimRejected()
                                }
                            } else {
                                trimRejected = false
                                origin = updated
                                totalDx = 0f
                                onEditClip(updated)
                                if (trimHandle != null) {
                                    val halfPx = thumbPx / 2f
                                    val rawEdgeX = when (trimHandle) {
                                        TrimHandle.LEFT -> edgeX(track, updated, TrimHandle.LEFT)
                                        TrimHandle.RIGHT -> edgeX(track, updated, TrimHandle.RIGHT)
                                    }
                                    val centerX = rawEdgeX.coerceIn(halfPx, size.width - halfPx)
                                    onTrimPreview(
                                        TrimPreview(
                                            clipId = updated.id,
                                            atMs = updated.timelineStartMs,
                                            sourceMs = if (trimHandle == TrimHandle.LEFT) updated.inMs
                                            else updated.outMs,
                                        ),
                                        TrimAnchor(centerX, laneTop),
                                    )
                                }
                                // Haptic on entering a new target, not on every
                                // pixel of a drag that stays snapped.
                                if (snap != null && snap != lastSnap) onSnap(snap)
                                if (snap == null) onClearSnap()
                                lastSnap = snap
                                val readoutEdgeMs = when (trimHandle) {
                                    TrimHandle.RIGHT -> updated.endMs()
                                    else -> updated.timelineStartMs
                                }
                                val readoutAnchorMs = when (trimHandle) {
                                    TrimHandle.RIGHT -> base.endMs()
                                    else -> base.timelineStartMs
                                }
                                onDragReadout(
                                    TimelineReadout(
                                        timelineReadout(
                                            readoutAnchorMs,
                                            readoutEdgeMs - readoutAnchorMs,
                                        ),
                                        originPx + (readoutEdgeMs / 1000f - offsetProvider()) *
                                            ppsProvider(),
                                        laneTop,
                                    ),
                                )
                            }
                        }
                        }
                    }
                    DragMode.MOVE_GROUP -> {
                        // The whole selection follows the gesture's total
                        // displacement, so the 8 dp touch slop is not lost and
                        // round-offs do not accumulate. The screen clamps the
                        // group at timeline 0.
                        if (origin != null &&
                            projectProvider().trackOf(origin!!.id)?.locked != true
                        ) {
                            val target = pxToMs(totalDx, ppsProvider())
                            val step = target - groupAppliedMs
                            if (step != 0L) {
                                onMoveSelection(step)
                                groupAppliedMs = target
                                onDragReadout(
                                    TimelineReadout(
                                        groupReadout(target),
                                        size.width / 2f,
                                        laneTop,
                                    ),
                                )
                            }
                        }
                    }
                    DragMode.KEYFRAME -> {
                        // Diamonds slide along the clip at 10 ms steps; the
                        // callbacks report the new clip-local time so the
                        // screen can update the project (one undo step).
                        val start = keyframeDragStart
                        val current = keyframeDragCurrent
                        if (start != null && current != null) {
                            val span = KeyframeEval.clipSpanMs(start.first)
                            val targetMs = KeyframeEval.snapKeyframeMs(
                                start.second + pxToMs(totalDx, ppsProvider()),
                            ).coerceIn(0L, span)
                            if (targetMs != current) {
                                onKeyframeDrag(start.first, current, targetMs)
                                keyframeDragCurrent = targetMs
                            }
                        }
                    }
                    DragMode.VOLUME_POINT -> {
                        // Envelope point (issue #70): x retimes the key on the
                        // 10 ms grid, y sets gain 0–200 %. The callback keeps
                        // the key's identity through `from`.
                        val start = volumeDragStart
                        val current = volumeDragCurrent
                        if (start != null && current != null) {
                            val clip = start.first
                            val span = KeyframeEval.clipSpanMs(clip)
                            val targetMs = KeyframeEval.snapKeyframeMs(
                                KeyframeEval.localMsAt(
                                    clip,
                                    timeAt(change.position.x),
                                ),
                            ).coerceIn(0L, span)
                            val gain = ((1f - (change.position.y - laneTop) / trackPx) * 2f)
                                .coerceIn(0f, 2f)
                            onVolumePointDrag(clip, current, targetMs, gain)
                            volumeDragCurrent = targetMs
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
        // A rejected long-press drop rolls the whole drag back before the
        // screen records its undo step, so no undo entry is left behind.
        if (longPressDrag) {
            onDragTargetRow(null)
            if (droppedOnIncompatible) onMoveRejected()
        }
        if (editStarted) onEditEnd()
        onTrimPreview(null, null)
        onClearSnap()
        onDragReadout(null)

        if (longPressDrag) {
            // A long press that never moved is the multi-select entry gesture
            // (#46); a real drag already consumed the gesture (issue #51).
            if (!moved) hit?.let { onLongPressClip(it) }
        } else if (!moved) {
            when {
                mode == DragMode.KEYFRAME && keyframeHit != null -> {
                    // A tap opens the diamond's small property list.
                    onKeyframeTap(keyframeHit.first, keyframeHit.second)
                }
                mode == DragMode.SEEK ->
                    onSeek(timeAt(down.position.x).coerceAtMost(durationProvider()))
                hit != null -> {
                    // Double tap on an envelope point resets it to 100 %
                    // (issue #70); on a trim handle it opens the numeric
                    // editor (spec §5.2). A single tap just selects the clip.
                    val tapKey = trimHandle?.let { "${hit.id}:$it" }
                    val now = down.uptimeMillis
                    if (volumeHit != null) {
                        val volumeKey = "${hit.id}:vol:${volumeHit.second}"
                        if (lastVolumeTapKey == volumeKey &&
                            now - lastVolumeTapMs <= 320L
                        ) {
                            lastVolumeTapKey = null
                            onVolumePointReset(hit, volumeHit.second)
                        } else {
                            lastVolumeTapKey = volumeKey
                            lastVolumeTapMs = now
                            onSelect(hit)
                        }
                    } else {
                        val doubleTap = tapKey != null && lastHandleTapKey == tapKey &&
                            now - lastHandleTapMs <= 320L
                        if (doubleTap) {
                            lastHandleTapKey = null
                            onEdgeDoubleTap(hit, trimHandle!!)
                        } else {
                            lastHandleTapKey = tapKey
                            lastHandleTapMs = now
                            onSelect(hit)
                        }
                    }
                }
                else -> {
                    onSelect(null)
                    onSeek(timeAt(down.position.x).coerceAtMost(durationProvider()))
                }
            }
        } else if (!multiMode && (mode == DragMode.MOVE || mode == DragMode.TRIM_LEFT)) {
            val edited = origin
            if (edited != null && selectedClipId() != edited.id) onSelect(edited)
        }
        keyframeDragStart = null
        keyframeDragCurrent = null
        volumeDragStart = null
        volumeDragCurrent = null
    }
}

/**
 * Applies one pointer delta to [clip]. [snapTarget], when present, is where the
 * dragged edge should land (computed by the gesture through [SnapEngine]);
 * trims keep the opposite edge fixed and return [clip] unchanged when the
 * result would be shorter than 100 ms (the UI bounces and keeps the last
 * valid value).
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
            // Timeline duration of the clip once its in-point moves; TEXT and
            // STICKER clips have no source, so the start simply moves.
            val requested = clip.timelineStartMs + dtMs
            if (clip.endMs() - requested < minDuration) return clip
            val newStart = snapTime(requested).coerceIn(0L, clip.endMs() - minDuration)
            if (clip.sourcePath.isBlank()) {
                val end = clip.endMs()
                if (end - newStart < minDuration) return clip
                clip.copy(timelineStartMs = newStart, outMs = end - newStart)
            } else {
                val deltaSource = ((newStart - clip.timelineStartMs) * speed).roundToLong()
                val newIn = (clip.inMs + deltaSource).coerceIn(0L, clip.outMs - minDuration)
                val effectiveStart = clip.timelineStartMs +
                    ((newIn - clip.inMs) / speed.toDouble()).roundToLong()
                if (clip.endMs() - effectiveStart < minDuration) return clip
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
