package com.mymd.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.Canvas as ComposeCanvas
import com.mymd.app.model.Clip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MAX_STICKER_SCALE
import com.mymd.app.model.MIN_STICKER_SCALE
import com.mymd.app.model.PipSnap
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TransitionOverlap
import com.mymd.app.model.durationMs
import com.mymd.app.model.overlayClipsInDrawOrderAt
import com.mymd.app.model.pipClipAt
import com.mymd.app.model.stickerSidePx
import com.mymd.app.model.textFontPx
import com.mymd.app.model.videoTransitionAt
import com.mymd.app.render.GlGeometry
import com.mymd.app.render.GlPreviewView
import com.mymd.app.render.GlViewport
import com.mymd.app.render.RenderTimeline
import com.mymd.app.render.TransitionBlend
import com.mymd.app.ui.components.TextFrame
import com.mymd.app.ui.components.a11yNode
import com.mymd.app.ui.components.drawOverlaySelection
import com.mymd.app.ui.components.drawStickerClip
import com.mymd.app.ui.components.drawTextOverlay
import com.mymd.app.ui.components.textFrameOf
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Placeholder shown for a text clip whose content is empty (never exported). */
private const val TEXT_PLACEHOLDER = "双击编辑文字"

private enum class OverlayDragMode { MOVE, SCALE, ROTATE }

/** One drag on a selected text or sticker overlay. */
private data class OverlayDrag(
    val clipId: String,
    val mode: OverlayDragMode,
    val start: Offset,
    val centerPx: Offset,
    val startBox: Rect,
    val initialSizePx: Int,
    val initialScale: Float,
    val initialRotation: Float,
    val initialDistance: Float,
    val initialAngle: Float,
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
    /** Empty project: the `＋ 添加第一段素材` button, null when there is content. */
    emptyHint: (() -> Unit)? = null,
    onTextLiveChange: (Clip) -> Unit = {},
    onTextCommit: (Clip, String) -> Unit = { _, _ -> },
    onTextEditStart: () -> Unit = {},
    onTextEditEnd: () -> Unit = {},
    /** Pocket player for the picture-in-picture track (issue #11). */
    pipPlayback: PipPlayback? = null,
    onPipLiveChange: (Clip) -> Unit = {},
    onPipEditStart: () -> Unit = {},
    onPipEditEnd: () -> Unit = {},
    /** GL compositor (default) or the legacy ExoPlayer preview (issue #12a). */
    previewBackend: PreviewBackend = PreviewBackend.GL,
    /** Fired once when the GL path cannot open a decoder and degrades. */
    onGlFallback: () -> Unit = {},
    /** Measured GL preview frame rate, once per second while playing. */
    onFps: (Int) -> Unit = {},
    /** Missed display callbacks in the current play session (issue #22). */
    onDroppedFrames: (Long) -> Unit = {},
    /** `projects/<id>` for the 540p proxy cache (issue #22). */
    proxyProjectDir: java.io.File? = null,
    /** `代理预览` auto: prefer a proxy when one exists. Export is unaffected. */
    proxyEnabled: Boolean = true,
    /** True while the GL preview is decoding at least one proxy. */
    onUsingProxy: (Boolean) -> Unit = {},
    /** Fired once when the measured preview rate stays below 20 fps (#22). */
    onSlowFrameRate: () -> Unit = {},
) {
    val player = playback.player
    val bitmaps = remember { mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>() }
    val playhead by rememberUpdatedState(playback.playheadMs)
    val projectState by rememberUpdatedState(project)
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    // A codec failure degrades this project to ExoPlayer until the backend is
    // switched; the GL view is removed so its surface is released.
    var glFailed by remember(project.id) { mutableStateOf(false) }
    val useGl = previewBackend == PreviewBackend.GL && !glFailed
    val latestOnGlFallback by rememberUpdatedState(onGlFallback)
    val latestOnFps by rememberUpdatedState(onFps)
    val latestOnDroppedFrames by rememberUpdatedState(onDroppedFrames)
    val latestOnUsingProxy by rememberUpdatedState(onUsingProxy)
    val latestOnSlowFrameRate by rememberUpdatedState(onSlowFrameRate)
    val latestProxyDir by rememberUpdatedState(proxyProjectDir)
    val latestProxyEnabled by rememberUpdatedState(proxyEnabled)
    LaunchedEffect(previewBackend) { glFailed = false }

    // Inline editing is local to the preview: double tap starts it, back or a
    // tap outside commits one undoable text change.
    var editingClipId by remember { mutableStateOf<String?>(null) }
    var editingDraft by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    // Drives the timeline clock; also flushes a throttled scrub seek while idle.
    // The clock steps on the frame clock instead of a `delay(33)` timer: a
    // timer drifts against the display, so some frames advanced the playhead
    // twice per vsync and others not at all (issue #22b measured 24–28 fps for
    // a 30 fps project). Stepping at the project's own frame interval keeps
    // the picture and the clock aligned.
    LaunchedEffect(playback, pipPlayback, useGl) {
        if (useGl) pipPlayback?.pause()
        var lastFrameNs = 0L
        var carriedMs = 0.0
        while (isActive) {
            withFrameNanos { nowNs ->
                val previous = lastFrameNs
                lastFrameNs = nowNs
                if (playback.playing && previous != 0L) {
                    val frameMs = 1_000.0 / projectState.fps.coerceAtLeast(1)
                    carriedMs += (nowNs - previous) / 1_000_000.0
                    if (carriedMs >= frameMs) {
                        val elapsed = carriedMs.toLong().coerceAtLeast(1L)
                        carriedMs -= elapsed
                        playback.tick(projectState, elapsed)
                    }
                } else if (!playback.playing) {
                    carriedMs = 0.0
                    if (previous == 0L) playback.elapsedSinceLastTickMs()
                    playback.pump(projectState)
                }
                // The PIP player follows the same clock but has no clock of
                // its own; outside the PIP clip it idles and the overlay layer
                // stays hidden. The GL backend composites it instead.
                if (!useGl) {
                    pipPlayback?.sync(projectState, playback.playheadMs, playback.playing)
                }
            }
        }
    }

    // Reload when an edit changes clip boundaries or speed, or when the
    // backend swaps the player between video output and audio-only.
    LaunchedEffect(project, useGl) {
        playback.resync(project)
        if (!useGl) pipPlayback?.resync()
    }

    val overlayClips = project.overlayClipsInDrawOrderAt(playhead)
    // Visible video tracks beyond the preview's two-decoder budget (issue
    // #52): the GL compositor skips them and this badge says why. Export has
    // its own decoder budget and still composites every track.
    val budgetOverflow = if (useGl) {
        RenderTimeline.overflowTracksAt(project, playhead)
    } else {
        emptyList()
    }
    // The second video track's clip under the playhead; absent in its gaps,
    // which hides the overlay layer entirely.
    val pipClip = project.pipClipAt(playhead)?.clip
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

    // A photo as the PIP clip needs its still decoded for the overlay layer.
    var pipImage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val pipImagePath = pipClip?.sourcePath?.takeIf { isImageSource(it) }
    LaunchedEffect(pipImagePath) {
        val path = pipImagePath
        if (path == null) {
            pipImage = null
            return@LaunchedEffect
        }
        val cached = bitmaps[path]
        if (cached != null) {
            pipImage = cached
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching { android.graphics.BitmapFactory.decodeFile(path) }.getOrNull()
        }?.asImageBitmap()
        if (decoded == null) return@LaunchedEffect
        bitmaps[path] = decoded
        pipImage = decoded
    }

    val pipSelected = pipClip != null && pipClip.id == selectedTextClipId

    val latestClips by rememberUpdatedState(overlayClips)
    val latestSelected by rememberUpdatedState(selectedTextClipId)
    val latestProject by rememberUpdatedState(project)
    val latestOnSelect by rememberUpdatedState(onSelectText)
    val latestLive by rememberUpdatedState(onTextLiveChange)
    val latestCommit by rememberUpdatedState(onTextCommit)
    val latestEditStart by rememberUpdatedState(onTextEditStart)
    val latestEditEnd by rememberUpdatedState(onTextEditEnd)
    val latestPipLive by rememberUpdatedState(onPipLiveChange)
    val latestPipStart by rememberUpdatedState(onPipEditStart)
    val latestPipEnd by rememberUpdatedState(onPipEditEnd)

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf<OverlayDrag?>(null) }
    // Highlighted handle after a tap; the next drag uses it without moving on
    // the tap itself (issue #35).
    var selectedHandle by remember { mutableStateOf<OverlayHandle?>(null) }
    LaunchedEffect(selectedTextClipId) { selectedHandle = null }
    // PIP guide lines while a drag is snapped to a frame edge or centre.
    var pipGuide by remember { mutableStateOf<PipSnap?>(null) }

    val densityPx = density.density
    val handleVisualRadiusPx = HANDLE_VISUAL_DP * densityPx / 2f
    val bodySlopPx = BODY_DRAG_SLOP_DP * densityPx
    // Room around the picture for the 8 dp outset handles and their 48 dp
    // hit targets, drawn on a canvas that is not clipped to the picture.
    val handleMarginDp = (HANDLE_HIT_DP / 2f + HANDLE_OUTSET_DP + 4f).dp
    val handleMarginPx = with(density) { handleMarginDp.toPx() }
    // Overlay drags snap to the picture's centre lines and edges (issue #6).
    val overlaySnapPx = with(density) { 8.dp.toPx() }

    /**
     * The letterboxed picture inside the expanded handle canvas. The canvas
     * reaches [handleMarginPx] past each picture edge so an 8 dp outset handle
     * stays fully visible and its 48 dp target is reachable (issue #35).
     */
    fun picture(): PictureRect = PictureRect(
        left = handleMarginPx,
        top = handleMarginPx,
        width = canvasSize.width.toFloat(),
        height = canvasSize.height.toFloat(),
    )

    fun textClip(id: String?): Clip? =
        id?.let { clipId -> latestClips.firstOrNull { it.id == clipId && it.text != null } }

    fun overlayClip(id: String?): Clip? =
        id?.let { clipId -> latestClips.firstOrNull { it.id == clipId } }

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

    /**
     * The overlay's unrotated bounds in normalised picture coordinates. Text
     * uses the shared [textFrameOf] layout; a sticker uses the export's
     * `stickerSidePx` rule. Both are then divided by the picture size, so the
     * handles, the hit test and the exporter speak the same units.
     */
    fun boxOf(clip: Clip): Rect? {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return null
        val width = canvasSize.width.toFloat()
        val height = canvasSize.height.toFloat()
        if (clip.text != null) {
            val frame = frameOf(clip, placeholder = TEXT_PLACEHOLDER)
            if (frame.isEmpty) return null
            return Rect(
                left = (frame.left / width).coerceIn(-1f, 2f),
                top = (frame.top / height).coerceIn(-1f, 2f),
                right = (frame.right / width).coerceIn(-1f, 2f),
                bottom = (frame.bottom / height).coerceIn(-1f, 2f),
            )
        }
        val side = stickerSidePx(width, clip.transform.scale)
        if (side <= 0f) return null
        val center = clipCenter(clip)
        return Rect(
            left = (center.x - side / 2f) / width,
            top = (center.y - side / 2f) / height,
            right = (center.x + side / 2f) / width,
            bottom = (center.y + side / 2f) / height,
        )
    }

    fun overlayHit(position: Offset, clip: Clip): OverlayHit {
        val box = boxOf(clip) ?: return OverlayHit.None
        return hitTest(position, picture(), box, clip.transform.rotation, densityPx)
    }

    fun hitOverlay(position: Offset): Clip? {
        if (canvasSize.width == 0 || canvasSize.height == 0) return null
        // The last drawn overlay is the topmost one, so test in reverse.
        return latestClips.asReversed().firstOrNull { clip ->
            overlayHit(position, clip) != OverlayHit.None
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
        val containerSizePx = with(density) {
            Size(containerWidth.toPx(), containerHeight.toPx())
        }
        // Issue #49: the GL compositor renders the project into a letterboxed
        // picture inside its surface, so only it knows where the picture
        // really is. Overlays map through exactly that rect. Before the first
        // geometry arrives — and for the ExoPlayer backend, which letterboxes
        // the video inside its own view — the project-aspect fit of the
        // container is the fallback.
        var glGeometry by remember { mutableStateOf<GlGeometry?>(null) }
        LaunchedEffect(useGl) { if (!useGl) glGeometry = null }
        val fallbackPicture = pictureRect(containerSizePx, aspect)
        val glPicture = remember(useGl, glGeometry, containerSizePx) {
            if (!useGl) {
                null
            } else {
                glGeometry
                    ?.takeIf { it.viewportWidth > 0 && it.viewportHeight > 0 }
                    ?.let { geometry ->
                        GlViewport.intoBox(
                            geometry,
                            containerSizePx.width,
                            containerSizePx.height,
                        ).takeUnless { it.isEmpty }?.toPictureRect()
                    }
            }
        }
        val pictureBox = glPicture ?: fallbackPicture
        val pictureSizePx = IntSize(
            pictureBox.width.roundToInt(),
            pictureBox.height.roundToInt(),
        )

        // The rendering surface fills the whole preview; the compositor (GL)
        // or the player's RESIZE_MODE_FIT (ExoPlayer) puts black bars around
        // the picture itself.
        Box(Modifier.fillMaxSize()) {
            if (useGl) {
                AndroidView(
                    factory = { ctx ->
                        GlPreviewView(ctx).apply {
                            // `this.` because the composable's onFps parameter
                            // would otherwise shadow the view's property.
                            this.onFps = { value -> latestOnFps(value) }
                            this.onDroppedFrames = { value -> latestOnDroppedFrames(value) }
                            this.onUsingProxy = { value -> latestOnUsingProxy(value) }
                            this.onSlowFrameRate = { latestOnSlowFrameRate() }
                            this.proxyProjectDir = latestProxyDir
                            this.proxyEnabled = latestProxyEnabled
                            // The compositor publishes the letterboxed
                            // picture rect whenever the surface or the project
                            // aspect changes (issue #49).
                            this.onGeometry = { geometry -> glGeometry = geometry }
                            this.onFallback = {
                                glFailed = true
                                latestOnGlFallback()
                            }
                            // The clock owns the picture; the hidden player is
                            // only a sound source and is pulled back when it
                            // drifts twice in a row. `Player.getCurrentPosition`
                            // is the source position inside the clipped item.
                            audioPositionMs = {
                                val p = playback.player
                                if (p.playbackState == Player.STATE_READY && p.isPlaying) {
                                    p.currentPosition
                                } else {
                                    null
                                }
                            }
                            onAudioReseek = { expected ->
                                runCatching { playback.player.seekTo(expected) }
                            }
                        }
                    },
                    update = { view ->
                        view.project = projectState
                        view.positionMs = playback.playheadMs
                        view.playing = playback.playing
                        view.proxyProjectDir = latestProxyDir
                        view.proxyEnabled = latestProxyEnabled
                    },
                    onRelease = { view ->
                        view.onGeometry = null
                        view.project = null
                        view.playing = false
                    },
                    // No Compose clip on this view: a graphics layer around a
                    // SurfaceView stops it punching a hole in the window and
                    // the picture would never reach the screen. The picture
                    // layer below clips its own content.
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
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
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Everything below is authored in picture coordinates and placed on
        // the picture rect, so Compose overlays and GL pixels share one frame.
        Box(
            modifier = Modifier
                // Fractional offset, not IntOffset: the compositor's picture edge (and its
                // half-pixel nudge) is on a fractional pixel, and in landscape one
                // overlay pixel is ~4.5 project pixels, so rounding the origin
                // would shift every overlay by up to 2 px (issue #49).
                .offset(
                    with(density) { pictureBox.left.toDp() },
                    with(density) { pictureBox.top.toDp() },
                )
                .requiredSize(
                    with(density) { pictureBox.width.toDp() },
                    with(density) { pictureBox.height.toDp() },
                )
                .onSizeChanged {
                    canvasSize = it
                    onPictureSize(it)
                },
        ) {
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
            // ExoPlayer fallback transition approximation (issue #16,
            // EDITOR-SPEC §9): the player can only cross-fade its one surface,
            // so every kind degrades to a dissolve of the incoming clip. The
            // outgoing clip is not decoded here; the overlay fades the incoming
            // picture in over the previous one, documented as degraded.
            if (!useGl) {
                val transition = project.videoTransitionAt(playhead)
                if (transition != null) {
                    val progress = TransitionBlend.fallbackOpacity(
                        TransitionOverlap(
                            transition.prev,
                            transition.next,
                            transition.transition,
                            transition.startMs,
                            transition.endMs,
                        ),
                        playhead,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 1f - progress)),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Text(
                            text = "转场预览（降级）",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                }
            }
            // Gaps > 120 ms show black with the timeline timecode (issue #4).
            // The cover stays on through the next clip's prepare so the old
            // clip's last frame never appears during or after the gap. The GL
            // compositor clears to black itself, so only the timecode (and the
            // ExoPlayer shutter cover) is drawn here.
            if (playback.inGap || (!useGl && playback.coverPlayer)) {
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

            // Second video track over the base one (issue #11). The GL backend
            // composites it, so only a photo PIP still needs this Compose layer.
            if (!useGl || (pipClip != null && isImageSource(pipClip.sourcePath))) {
                PipOverlayLayer(
                    clip = pipClip,
                    player = if (useGl) null else pipPlayback?.player,
                    image = pipImage,
                    frameSize = pictureSizePx,
                )
            }

            ComposeCanvas(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { canvasSize = it },
            ) {
                if (size.width <= 0f || size.height <= 0f) return@ComposeCanvas
                overlayClips.forEach { clip ->
                    // The ExoPlayer fallback does not composite keyframed
                    // transforms itself, so evaluate them at the playhead here
                    // (issue #14). Same evaluator as the GL path.
                    val shown = if (clip.keyframes.isEmpty()) {
                        clip
                    } else {
                        clip.copy(
                            transform = KeyframeEval.evaluatedTransformAt(clip, playhead),
                        )
                    }
                    val cx = (0.5f + shown.transform.x).coerceIn(0f, 1f)
                    val cy = (0.5f + shown.transform.y).coerceIn(0f, 1f)
                    val text = shown.text
                    // Enter/exit/loop animations are evaluated at the playhead
                    // (issue #17); the selection frame below stays still.
                    val localMs = (playhead - shown.timelineStartMs).coerceAtLeast(0L)
                    val clipDurationMs = shown.durationMs()
                    if (text != null && clip.id != editingClipId) {
                        if (text.text.isNotBlank()) {
                            drawTextOverlay(
                                text = text,
                                centerX = cx,
                                centerY = cy,
                                alpha = shown.transform.alpha,
                                rotation = shown.transform.rotation,
                                localMs = localMs,
                                clipDurationMs = clipDurationMs,
                            )
                        } else if (clip.id == selectedTextClipId) {
                            // Empty text keeps its placeholder in the preview
                            // but is dropped from the export (issue #5).
                            drawTextOverlay(
                                text = text,
                                centerX = cx,
                                centerY = cy,
                                alpha = shown.transform.alpha * 0.5f,
                                rotation = shown.transform.rotation,
                                placeholder = TEXT_PLACEHOLDER,
                                localMs = localMs,
                                clipDurationMs = clipDurationMs,
                            )
                        }
                    }
                    if (shown.text == null) {
                        drawStickerClip(shown, shown.stickerPath?.let { bitmaps[it] })
                    }
                }

                pipGuide?.guideX?.let { fraction ->
                    val x = fraction * size.width
                    drawLine(
                        color = Palette.Accent2.copy(alpha = 0.85f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.5f,
                    )
                }
                pipGuide?.guideY?.let { fraction ->
                    val y = fraction * size.height
                    drawLine(
                        color = Palette.Accent2.copy(alpha = 0.85f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.5f,
                    )
                }
            }

            // Third and further video tracks stay out of the preview because
            // the decoder budget is two (`RenderTimeline.MAX_VIDEO_DECODERS`).
            // The badge documents the rule instead of silently dropping a
            // picture; export composites all of them (issue #52).
            if (budgetOverflow.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.Surface.copy(alpha = 0.88f))
                        .border(1.dp, Palette.Line, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .a11yNode(
                            description = "超出解码预算，${budgetOverflow.size} 条视频轨未在预览中显示",
                            live = true,
                        ),
                ) {
                    Text(
                        text = "超出解码预算",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
            }

            // Handles and gestures live on a canvas larger than the picture,
            // so a corner handle at the picture edge stays visible and its
            // 48 dp target can be touched (issue #35). The dashed frame is
            // drawn here too; content stays on the picture canvas above.
            ComposeCanvas(
                Modifier
                    .offset(0.dp - handleMarginDp, 0.dp - handleMarginDp)
                    .requiredSize(
                        with(density) { pictureBox.width.toDp() } + handleMarginDp * 2,
                        with(density) { pictureBox.height.toDp() } + handleMarginDp * 2,
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { position ->
                                if (editingClipId != null) {
                                    val box = textClip(editingClipId)?.let { boxOf(it) }
                                    val inside = box != null &&
                                        boxContains(position, picture(), box, 0f)
                                    if (!inside) commitEditing()
                                    return@detectTapGestures
                                }
                                latestOnSelect(hitOverlay(position)?.id)
                            },
                            onDoubleTap = { position ->
                                val hit = hitOverlay(position)
                                if (hit != null && hit.text != null) startEditing(hit)
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (editingClipId != null) return@awaitEachGesture
                            val picture = picture()
                            if (picture.width <= 0f || picture.height <= 0f) {
                                return@awaitEachGesture
                            }
                            val selected = latestSelected?.let { overlayClip(it) }
                            var startClip: Clip? = null
                            var hit: OverlayHit = OverlayHit.None
                            if (selected != null) {
                                hit = overlayHit(down.position, selected)
                                if (hit != OverlayHit.None) startClip = selected
                            }
                            if (startClip == null) {
                                startClip = latestClips.asReversed().firstOrNull {
                                    overlayHit(down.position, it) != OverlayHit.None
                                }
                                if (startClip != null) {
                                    hit = overlayHit(down.position, startClip!!)
                                }
                            }
                            val clip = startClip ?: return@awaitEachGesture
                            val box = boxOf(clip) ?: return@awaitEachGesture
                            val centerPx = toScreen(box.center.x, box.center.y, picture)
                            val startDistance = hypot(
                                (down.position.x - centerPx.x).toDouble(),
                                (down.position.y - centerPx.y).toDouble(),
                            ).toFloat().coerceAtLeast(1f)
                            val startAngle = atan2(
                                (down.position.y - centerPx.y).toDouble(),
                                (down.position.x - centerPx.x).toDouble(),
                            ).toFloat()
                            val handle = (hit as? OverlayHit.Handle)?.handle
                            val mode = when (handle) {
                                OverlayHandle.ROTATION -> OverlayDragMode.ROTATE
                                null -> OverlayDragMode.MOVE
                                else -> OverlayDragMode.SCALE
                            }
                            // A tap that lands on a handle selects it without
                            // moving the overlay; only travel starts an edit.
                            if (handle != null) selectedHandle = handle
                            latestOnSelect(clip.id)
                            var active = false
                            var pinchSeen = false
                            var pinchBase = clip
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
                                        pinchBase = overlayClip(clip.id) ?: clip
                                        pinchSpan = span
                                        pinchAngle = angle
                                        pinchCentroid = centroid
                                        if (!active) {
                                            active = true
                                            latestEditStart()
                                        }
                                    }
                                    val zoom = (span / pinchSpan)
                                        .takeIf { it.isFinite() } ?: 1f
                                    val rotationDelta = Math.toDegrees(
                                        (angle - pinchAngle).toDouble(),
                                    ).toFloat()
                                    val baseCenter = Offset(
                                        (0.5f + pinchBase.transform.x) * picture.width,
                                        (0.5f + pinchBase.transform.y) * picture.height,
                                    )
                                    val newCenter = baseCenter + (centroid - pinchCentroid)
                                    val baseText = pinchBase.text
                                    val next = pinchBase.copy(
                                        text = baseText?.copy(
                                            sizePx = (baseText.sizePx * zoom)
                                                .roundToInt().coerceIn(12, 120),
                                        ),
                                        transform = pinchBase.transform.copy(
                                            scale = if (baseText == null) {
                                                (pinchBase.transform.scale * zoom)
                                                    .coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE)
                                            } else {
                                                pinchBase.transform.scale
                                            },
                                            rotation = normalizeDegrees(
                                                pinchBase.transform.rotation + rotationDelta,
                                            ),
                                            x = (newCenter.x / picture.width - 0.5f)
                                                .coerceIn(-0.5f, 0.5f),
                                            y = (newCenter.y / picture.height - 0.5f)
                                                .coerceIn(-0.5f, 0.5f),
                                        ),
                                    )
                                    latestLive(next)
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                    continue
                                }
                                // Dropping from two fingers to one would jump
                                // the scale/rotation; end the gesture instead.
                                if (pinchSeen) break
                                val point = pressed.first().position
                                val travelled = hypot(
                                    (point.x - down.position.x).toDouble(),
                                    (point.y - down.position.y).toDouble(),
                                ).toFloat()
                                if (!active) {
                                    if (handle != null && travelled <= 1f) continue
                                    if (handle == null && travelled <= bodySlopPx) continue
                                    active = true
                                    latestEditStart()
                                }
                                val next = when (mode) {
                                    OverlayDragMode.MOVE -> {
                                        var cx = (centerPx.x + (point.x - down.position.x))
                                            .coerceIn(0f, picture.width)
                                        var cy = (centerPx.y + (point.y - down.position.y))
                                            .coerceIn(0f, picture.height)
                                        fun snap(
                                            value: Float,
                                            half: Float,
                                            extent: Float,
                                        ): Float {
                                            val target = listOf(extent / 2f, half, extent - half)
                                                .minByOrNull { abs(value - it) }
                                            return if (target != null &&
                                                abs(value - target) <= overlaySnapPx
                                            ) {
                                                target
                                            } else {
                                                value
                                            }
                                        }
                                        cx = snap(cx, box.width * picture.width / 2f, picture.width)
                                        cy = snap(cy, box.height * picture.height / 2f, picture.height)
                                        clip.copy(
                                            transform = clip.transform.copy(
                                                x = cx / picture.width - 0.5f,
                                                y = cy / picture.height - 0.5f,
                                            ),
                                        )
                                    }
                                    OverlayDragMode.SCALE -> {
                                        val distance = hypot(
                                            (point.x - centerPx.x).toDouble(),
                                            (point.y - centerPx.y).toDouble(),
                                        ).toFloat()
                                        val ratio = distance / startDistance
                                        if (clip.text != null) {
                                            clip.copy(
                                                text = clip.text.copy(
                                                    sizePx = (clip.text.sizePx * ratio)
                                                        .roundToInt().coerceIn(12, 120),
                                                ),
                                            )
                                        } else {
                                            clip.copy(
                                                transform = clip.transform.copy(
                                                    scale = (clip.transform.scale * ratio)
                                                        .coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE),
                                                ),
                                            )
                                        }
                                    }
                                    OverlayDragMode.ROTATE -> {
                                        val angle = atan2(
                                            (point.y - centerPx.y).toDouble(),
                                            (point.x - centerPx.x).toDouble(),
                                        ).toFloat()
                                        val degrees = clip.transform.rotation +
                                            Math.toDegrees((angle - startAngle).toDouble()).toFloat()
                                        clip.copy(
                                            transform = clip.transform.copy(
                                                rotation = normalizeDegrees(degrees),
                                            ),
                                        )
                                    }
                                }
                                latestLive(next)
                                event.changes.forEach { if (it.pressed) it.consume() }
                            }
                            if (active) latestEditEnd()
                        }
                    }            ) {
                if (size.width <= 0f || size.height <= 0f) return@ComposeCanvas
                val selected = overlayClip(selectedTextClipId)?.takeIf { it.id != editingClipId }
                val selectedBox = selected?.let { boxOf(it) }
                if (selected != null && selectedBox != null) {
                    drawOverlaySelection(
                        picture = picture(),
                        box = selectedBox,
                        rotationDeg = selected.transform.rotation,
                        accent = Palette.Accent,
                        densityPx = densityPx,
                        selectedHandle = selectedHandle,
                    )
                }
                val pipLayout = pipClip?.let {
                    PipLayout.of(it.transform, canvasSize)
                }
                if (pipSelected && pipLayout != null) {
                    val pictureWidth = canvasSize.width.toFloat()
                    val pictureHeight = canvasSize.height.toFloat()
                    val pipBox = Rect(
                        pipLayout.leftPx / pictureWidth,
                        pipLayout.topPx / pictureHeight,
                        (pipLayout.leftPx + pipLayout.widthPx) / pictureWidth,
                        (pipLayout.topPx + pipLayout.heightPx) / pictureHeight,
                    )
                    drawOverlaySelection(
                        picture = picture(),
                        box = pipBox,
                        rotationDeg = pipLayout.rotation,
                        accent = Palette.Accent2,
                        densityPx = densityPx,
                    )
                }
            }

            // Direct manipulation over the PIP clip: drag, corner/rotate
            // handles and two-finger pinch/rotate, one undo step per gesture.
            PipGestureLayer(
                clip = pipClip,
                frameSize = pictureSizePx,
                selected = pipSelected,
                snapThresholdPx = overlaySnapPx,
                onSelect = { id -> latestOnSelect(id) },
                onLiveChange = latestPipLive,
                onEditStart = latestPipStart,
                onEditEnd = latestPipEnd,
                onGuides = { pipGuide = it },
            )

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

            // Empty project (EDITOR-SPEC §15, issue #23b): a centred action
            // over the black picture. Tapping opens 添加 and brings focus to
            // the first material choice.
            emptyHint?.let { onClick ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.35f))
                        .clickable(onClickLabel = "添加第一段素材", onClick = onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "＋ 添加第一段素材",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    width = 1.dp,
                                    color = Palette.Accent.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .background(Palette.Accent.copy(alpha = 0.18f))
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                        Text(
                            text = "从视频、照片或文字开始",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.padding(top = 8.dp),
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
