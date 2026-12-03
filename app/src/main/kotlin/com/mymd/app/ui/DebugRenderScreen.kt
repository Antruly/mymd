package com.mymd.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mymd.app.data.MediaRepository
import com.mymd.app.model.Clip
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import com.mymd.app.render.FrameClock
import com.mymd.app.render.GlCompositor
import com.mymd.app.render.GlMatrix
import com.mymd.app.render.RenderTimeline
import com.mymd.app.render.TrackDecoder
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.editor.TimelineMap
import com.mymd.app.ui.theme.Palette
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** How the hidden render test draws its surface. */
private enum class RenderMode(val label: String) {
    TEXTURES("贴图"),
    SINGLE("单路视频"),
    PIP("双路视频(PIP)"),
    ;

    val isVideo: Boolean get() = this != TEXTURES
}

/**
 * Hidden hardware test for the GL compositor (issues #8 and #9). Reachable only
 * through 设置 → 版本 seven taps.
 *
 * 贴图 draws two uploaded bitmaps. 单路视频 and 双路视频(PIP) decode real video
 * frames through [TrackDecoder] into OES textures and present them with
 * [GlCompositor], driven by [FrameClock] at display refresh. The editor preview
 * stays on ExoPlayer until issue #12; this screen is a harness only.
 */
@Composable
fun DebugRenderScreen() {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { MediaRepository(context) }

    var mode by remember { mutableStateOf(RenderMode.TEXTURES) }
    var rotationDeg by remember { mutableIntStateOf(90) }
    var alpha by remember { mutableStateOf(0.85f) }
    var fps by remember { mutableIntStateOf(0) }
    var decodedFrames by remember { mutableLongStateOf(0L) }
    var seekLatencyMs by remember { mutableLongStateOf(-1L) }
    var playing by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var selectedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var library by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var showLibrary by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<GlDebugView?>(null) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        library = withContext(Dispatchers.IO) {
            runCatching { repository.listVideos() }.getOrDefault(emptyList())
        }
    }

    fun choose(files: List<File>) {
        selectedFiles = when (mode) {
            RenderMode.PIP -> files.distinctBy { it.absolutePath }.take(3)
            else -> files.take(1)
        }
    }

    /** Library rows accumulate while in PIP mode so two files can be paired. */
    fun toggleFromLibrary(file: File) {
        if (mode != RenderMode.PIP) {
            choose(listOf(file))
            return
        }
        val current = selectedFiles
        selectedFiles = if (file in current) {
            current - file
        } else {
            (current + file).distinctBy { it.absolutePath }.take(3)
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            val imported = withContext(Dispatchers.IO) {
                runCatching { repository.import(uris, MediaKind.VIDEO) { _, _ -> } }
                    .getOrDefault(emptyList())
            }
            importing = false
            if (imported.isEmpty()) {
                status = "导入失败"
            } else {
                choose(imported.map { it.file })
                library = withContext(Dispatchers.IO) {
                    runCatching { repository.listVideos() }.getOrDefault(library)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { state.back() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Palette.Ink,
                )
            }
            Text(
                text = "渲染测试",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "EGL / GLES3 · $fps fps · $decodedFrames 帧",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(end = 10.dp),
            )
        }

        AndroidView(
            factory = { ctx ->
                GlDebugView(ctx).apply {
                    onFps = { value -> fps = value }
                    onStats = { decoded, _, latency ->
                        decodedFrames = decoded
                        seekLatencyMs = latency
                    }
                    onProgress = { position, total, isPlaying ->
                        positionMs = position
                        durationMs = total
                        playing = isPlaying
                    }
                    onStatus = { text -> status = text }
                    this.rotationDeg = rotationDeg.toFloat()
                    overlayAlpha = alpha
                    view = this
                }
            },
            update = { v ->
                v.mode = mode
                v.videoFiles = selectedFiles
                v.playing = playing
                v.rotationDeg = rotationDeg.toFloat()
                v.overlayAlpha = alpha
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RenderMode.entries.forEach { candidate ->
                    ModeChip(
                        label = candidate.label,
                        selected = mode == candidate,
                        onClick = {
                            mode = candidate
                            scrubMs = null
                            status = ""
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (mode.isVideo) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionChip(
                        label = if (importing) "导入中…" else "选择文件",
                        enabled = !importing,
                        onClick = { picker.launch(arrayOf("video/*")) },
                    )
                    ActionChip(
                        label = "媒体库",
                        enabled = true,
                        onClick = {
                            showLibrary = !showLibrary
                            scope.launch {
                                library = withContext(Dispatchers.IO) {
                                    runCatching { repository.listVideos() }
                                        .getOrDefault(emptyList())
                                }
                            }
                        },
                    )
                    if (selectedFiles.isNotEmpty()) {
                        ActionChip(
                            label = "清空",
                            enabled = true,
                            onClick = { selectedFiles = emptyList() },
                        )
                    }
                }
                if (selectedFiles.isNotEmpty()) {
                    Text(
                        text = selectedFiles.joinToString(" · ") { it.name },
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        maxLines = 2,
                    )
                } else {
                    Text(
                        text = if (mode == RenderMode.PIP) {
                            "选择 1 个视频单路播放，2 个进入 PIP，3 个以上第 3 路显示占位。"
                        } else {
                            "选择一个视频，解码帧走 OES 纹理由 GL 合成。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
                if (showLibrary) {
                    if (library.isEmpty()) {
                        Text(
                            text = "媒体库为空，请先选择文件导入。",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    } else {
                        library.take(6).forEach { item ->
                            val picked = item.file in selectedFiles
                            Text(
                                text = if (picked) "✓ ${item.name}" else item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (picked) Palette.Accent2 else Palette.Ink,
                                maxLines = 1,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Surface)
                                    .clickable { toggleFromLibrary(item.file) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionChip(
                        label = if (playing) "暂停" else "播放",
                        enabled = selectedFiles.isNotEmpty(),
                        onClick = {
                            if (playing) {
                                view?.pause()
                            } else {
                                view?.play()
                            }
                        },
                    )
                    Text(
                        text = "  ${formatMs(scrubMs ?: positionMs)} / ${formatMs(durationMs)}",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = Palette.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    ActionChip(
                        label = "跳到 50%",
                        enabled = durationMs > 0L,
                        onClick = {
                            scrubMs = null
                            view?.seekTo(durationMs / 2L)
                        },
                    )
                    ActionChip(
                        label = "开合 10 次",
                        enabled = selectedFiles.isNotEmpty(),
                        onClick = { view?.stressOpenClose() },
                    )
                }
                GlassSlider(
                    value = (scrubMs ?: positionMs).toFloat(),
                    onValueChange = { scrubMs = it.toLong() },
                    onValueChangeFinished = {
                        scrubMs?.let { target -> view?.seekTo(target) }
                        scrubMs = null
                    },
                    valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                    enabled = durationMs > 0L,
                )
                Text(
                    text = buildString {
                        append(status.ifBlank { "等待解码" })
                        if (seekLatencyMs >= 0) append(" · seek ${seekLatencyMs}ms")
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Muted,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "旋转",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = String.format(Locale.US, "%d°", rotationDeg),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = Palette.Ink,
                    )
                }
                GlassSlider(
                    value = rotationDeg.toFloat(),
                    onValueChange = { rotationDeg = it.toInt() },
                    onValueChangeFinished = {},
                    valueRange = -180f..180f,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "透明度",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = String.format(Locale.US, "%.0f%%", alpha * 100f),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = Palette.Ink,
                    )
                }
                GlassSlider(
                    value = alpha,
                    onValueChange = { alpha = it },
                    onValueChangeFinished = {},
                    valueRange = 0f..1f,
                )
                Text(
                    text = "渐变层按比例适配画面，棋盘层绕中心旋转并叠加。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Palette.OnAccent else Palette.Muted,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Accent else Palette.Surface)
            .border(1.dp, if (selected) Palette.Accent else Palette.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
    )
}

@Composable
private fun ActionChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) Palette.Accent2 else Palette.Muted.copy(alpha = .55f),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

private fun formatMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    return String.format(Locale.US, "%d:%02d.%d", safe / 60_000L, (safe / 1_000L) % 60L, (safe % 1_000L) / 100L)
}

/**
 * A [SurfaceView] whose content is drawn by [GlCompositor] at display refresh
 * rate. In video modes a [FrameClock] maps timeline time to per-track source
 * time and pulls decoded frames through OES textures.
 */
private class GlDebugView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    var onFps: ((Int) -> Unit)? = null
    var onStats: ((decodedFrames: Long, frameIndex: Long, seekLatencyMs: Long) -> Unit)? = null
    var onProgress: ((positionMs: Long, durationMs: Long, playing: Boolean) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null

    var rotationDeg: Float = 90f
        set(value) {
            field = value
            clock.requestFrame()
        }
    var overlayAlpha: Float = 0.85f
        set(value) {
            field = value
            clock.requestFrame()
        }

    /** Decoding mode; changing it tears the video pipeline down and rebuilds. */
    var mode: RenderMode = RenderMode.TEXTURES
        set(value) {
            if (field == value) return
            field = value
            pipelineKey = null
            clock.requestFrame()
        }

    /** Files selected by the user; the pipeline takes at most the decoder cap. */
    var videoFiles: List<File> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            pipelineKey = null
            clock.requestFrame()
        }

    var playing: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) clock.play() else clock.pause()
            clock.requestFrame()
        }

    private val gradient: Bitmap = makeGradientBitmap(1024, 576)
    // 2:1 so a 90° rotation visibly swaps its long and short axes.
    private val checker: Bitmap = makeCheckerBitmap(640, 320)
    private val placeholder: Bitmap = makePlaceholderBitmap(480, 270)

    private var compositor: GlCompositor? = null
    private var gradientTexture = 0
    private var checkerTexture = 0
    private var placeholderTexture = 0

    private var timelineDurationMs = 0L
    private var pipelineKey: String? = null
    private var videoTracks: List<VideoTrack> = emptyList()
    private var overflowTracks: List<OverflowTrack> = emptyList()
    private var lastFailure: String? = null

    private val clock = FrameClock(
        durationMs = {
            if (mode == RenderMode.TEXTURES) TEXTURE_CLOCK_MS else timelineDurationMs
        },
    )

    private var frameCount = 0
    private var fpsWindowStartNs = 0L
    private var lastProgressNs = 0L
    private var settleUntilNs = 0L
    private var stressing = false
    private var lastStatsNs = 0L
    private var lastReportedPositionMs = -1L
    private var animating = false
    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos -> doFrame(frameTimeNanos) }

    init {
        holder.addCallback(this)
        holder.setFormat(PixelFormat.RGBA_8888)
        setZOrderOnTop(false)
        clock.onPlayingChanged = { isPlaying ->
            if (playing != isPlaying) {
                playing = isPlaying
                reportProgress(force = true)
            }
        }
        clock.play()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val c = GlCompositor(holder.surface)
        compositor = c
        resize(holder)
        gradientTexture = c.upload(gradient)
        checkerTexture = c.upload(checker)
        placeholderTexture = c.upload(placeholder)
        pipelineKey = null
        animating = true
        fpsWindowStartNs = 0L
        frameCount = 0
        clock.requestFrame()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        resize(holder)
        if (!animating) {
            animating = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        animating = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        releaseVideoPipeline()
        clock.pause()
        compositor?.stop()
        compositor = null
        gradientTexture = 0
        checkerTexture = 0
        placeholderTexture = 0
    }

    fun play() {
        clock.play()
        clock.requestFrame()
        reportProgress(force = true)
    }

    fun pause() {
        clock.pause()
        clock.requestFrame()
        reportProgress(force = true)
    }

    /** Pauses, jumps the clock and flushes every decoder to [positionMs]. */
    fun seekTo(positionMs: Long) {
        clock.pause()
        clock.seekTo(positionMs)
        val target = clock.positionMs
        videoTracks.forEach { video ->
            val slice = RenderTimeline.sliceAt(video.track, video.map, target) ?: return@forEach
            video.decoder.seek(slice.sourceMs)
        }
        // A flushed codec needs frames pumped until it catches up to the new
        // position, so keep drawing while any decoder still reports a seek.
        settleUntilNs = System.nanoTime() + SEEK_SETTLE_NANOS
        clock.requestFrame()
        reportProgress(force = true)
    }

    /**
     * Opens, decodes one frame and releases the video pipeline ten times, then
     * lets the regular loop rebuild it. Used to prove codecs do not leak.
     * Runs on a worker thread so the harness UI stays responsive; the
     * compositor's texture calls are safe from any thread.
     */
    fun stressOpenClose() {
        val c = compositor ?: return
        val files = selectedFilesForMode()
        if (files.isEmpty()) return
        if (stressing) return
        stressing = true
        setStatus("开合测试中…")
        Thread({
            val started = System.nanoTime()
            try {
                repeat(STRESS_CYCLES) {
                    val resources = ArrayList<Pair<TrackDecoder, GlCompositor.ExternalTexture>>()
                    files.take(RenderTimeline.MAX_VIDEO_DECODERS).forEach { file ->
                        val external = c.createExternalTexture() ?: return@forEach
                        val decoder = TrackDecoder(file, external.surfaceTexture, external.handle)
                        decoder.prepare(0L)
                        decoder.renderFrameAt(200L)
                        resources += decoder to external
                    }
                    resources.forEach { (decoder, external) ->
                        runCatching { decoder.release() }
                        c.releaseExternalTexture(external.handle)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "stress failed", t)
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            Log.i(TAG, "stress: $STRESS_CYCLES open/close cycles in ${elapsedMs}ms")
            post {
                stressing = false
                pipelineKey = null
                clock.requestFrame()
                onStatus?.invoke("开合 $STRESS_CYCLES 次 · ${elapsedMs}ms")
            }
        }, "render-stress").start()
    }

    private fun resize(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        val width = if (frame.width() > 0) frame.width() else this.width
        val height = if (frame.height() > 0) frame.height() else this.height
        compositor?.start(width, height)
    }

    private fun doFrame(frameTimeNanos: Long) {
        if (!animating) return
        val c = compositor
        if (c != null) ensurePipeline()
        if (settleUntilNs != 0L && System.nanoTime() >= settleUntilNs) settleUntilNs = 0L
        val tick = clock.tick(frameTimeNanos)
        // While paused a seek still needs frames pumped: the decoder catches up
        // from its sync point over several calls to renderFrameAt.
        val settling = settleUntilNs != 0L && videoTracks.any { it.decoder.seekPending }
        if ((tick != null || settling) && c != null) {
            val drawn = if (mode == RenderMode.TEXTURES) {
                drawTextures(c, frameTimeNanos)
            } else {
                drawVideo(c, frameTimeNanos)
            }
            if (drawn && tick != null) countFrame(frameTimeNanos)
            if (settling) reportStats(frameTimeNanos / 1_000_000L)
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    // ---- video pipeline ------------------------------------------------------

    private fun selectedFilesForMode(): List<File> = when (mode) {
        RenderMode.SINGLE -> videoFiles.take(1)
        RenderMode.PIP -> videoFiles.take(MAX_FILES)
        RenderMode.TEXTURES -> emptyList()
    }

    private fun ensurePipeline() {
        if (mode == RenderMode.TEXTURES) {
            if (videoTracks.isNotEmpty() || overflowTracks.isNotEmpty()) releaseVideoPipeline()
            return
        }
        val files = selectedFilesForMode()
        val key = mode.name + "|" + files.joinToString("|") { it.absolutePath }
        if (key == pipelineKey) return
        releaseVideoPipeline()
        pipelineKey = key
        if (files.isEmpty()) {
            timelineDurationMs = 0L
            setStatus("请选择视频文件")
            return
        }
        buildPipeline(files, resetClock = true)
    }

    private fun buildPipeline(files: List<File>, resetClock: Boolean) {
        val c = compositor ?: return
        val tracks = files.mapIndexed { index, file -> buildTrack(file, index) }
        val project = Project(
            id = "render-test",
            name = "render-test",
            createdAt = 0L,
            updatedAt = 0L,
            tracks = tracks,
        )
        timelineDurationMs = project.durationMs()
        val requested = if (mode == RenderMode.PIP) tracks else tracks.take(1)
        val built = ArrayList<VideoTrack>()
        requested.take(RenderTimeline.MAX_VIDEO_DECODERS).forEachIndexed { index, track ->
            val external = c.createExternalTexture()
            if (external == null) {
                Log.w(TAG, "could not create OES texture for ${track.name}")
                return@forEachIndexed
            }
            val file = files[index]
            val decoder = TrackDecoder(file, external.surfaceTexture, external.handle)
            decoder.prepare(0L)
            if (decoder.failed) {
                Log.w(TAG, "decoder failed for ${file.name}: ${decoder.failureReason}")
            }
            built += VideoTrack(
                track = track,
                map = RenderTimeline.mapOf(track),
                decoder = decoder,
                external = external,
            )
        }
        videoTracks = built
        overflowTracks = requested.drop(RenderTimeline.MAX_VIDEO_DECODERS).map { track ->
            OverflowTrack(track, RenderTimeline.mapOf(track))
        }
        if (resetClock) {
            clock.seekTo(0L)
            if (clock.playing) clock.play()
        }
        val detail = buildString {
            append("${built.size} 路解码")
            if (overflowTracks.isNotEmpty()) append(" · ${overflowTracks.size} 路占位")
            built.firstOrNull { it.decoder.failed }?.let {
                append(" · 失败：${it.decoder.failureReason}")
            }
        }
        setStatus(detail)
        Log.i(TAG, "pipeline ready: $detail, duration=${timelineDurationMs}ms")
    }

    private fun buildTrack(file: File, index: Int): Track {
        val duration = probeDurationMs(file).coerceAtLeast(MIN_TEST_CLIP_MS)
        val clip = Clip(
            id = "clip-$index",
            sourcePath = file.absolutePath,
            sourceDurationMs = duration,
            inMs = 0L,
            outMs = duration,
            timelineStartMs = 0L,
        )
        return Track(
            id = "track-$index",
            kind = TrackKind.VIDEO,
            clips = listOf(clip),
            name = file.name,
        )
    }

    private fun probeDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            Log.w(TAG, "duration probe failed for ${file.name}: ${t.message}")
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun releaseVideoPipeline() {
        videoTracks.forEach { video ->
            runCatching { video.decoder.release() }
            compositor?.releaseExternalTexture(video.external.handle)
        }
        videoTracks = emptyList()
        overflowTracks = emptyList()
        lastFailure = null
    }

    private fun drawVideo(c: GlCompositor, frameTimeNanos: Long): Boolean {
        val frameWidth = width.coerceAtLeast(1)
        val frameHeight = height.coerceAtLeast(1)
        val nowMs = frameTimeNanos / 1_000_000L
        val timelineMs = clock.positionMs
        val layers = ArrayList<GlCompositor.Layer>(videoTracks.size + overflowTracks.size)
        val texMatrix = FloatArray(16)

        videoTracks.forEachIndexed { index, video ->
            val slice = RenderTimeline.sliceAt(video.track, video.map, timelineMs)
                ?: return@forEachIndexed
            video.decoder.renderFrameAt(slice.sourceMs)
            val decoder = video.decoder
            if (decoder.failed) {
                reportFailure(decoder.failureReason)
                return@forEachIndexed
            }
            var sourceWidth = decoder.width
            var sourceHeight = decoder.height
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                sourceWidth = 16
                sourceHeight = 9
            }
            // Rotation metadata swaps the displayed axes; the harness only
            // corrects the aspect, not the picture orientation.
            if (decoder.rotationDegrees % 180 != 0) {
                val swap = sourceWidth
                sourceWidth = sourceHeight
                sourceHeight = swap
            }
            val fit = GlMatrix.fitMatrix(sourceWidth, sourceHeight, frameWidth, frameHeight)
            val matrix = if (mode == RenderMode.PIP && index > 0) {
                pipMatrix(sourceWidth, sourceHeight, frameWidth, frameHeight, fit)
            } else {
                fit
            }
            video.external.surfaceTexture.getTransformMatrix(texMatrix)
            layers += ExternalLayer(video.external.handle, matrix, 1f, texMatrix.copyOf())
        }

        overflowTracks.forEach { overflow ->
            val slice = RenderTimeline.sliceAt(overflow.track, overflow.map, timelineMs)
            if (slice == null || placeholderTexture <= 0) return@forEach
            val widthPx = frameWidth * PLACEHOLDER_SCALE
            val heightPx = widthPx * placeholder.height / placeholder.width
            layers += BitmapLayer(
                textureId = placeholderTexture,
                matrix = GlMatrix.pixelMatrix(frameWidth, frameHeight, widthPx, heightPx, 0f),
                alpha = 0.9f,
            )
        }

        if (layers.isEmpty()) return false
        c.drawFrame(layers, nowMs)
        reportStats(nowMs)
        return true
    }

    private fun drawTextures(c: GlCompositor, frameTimeNanos: Long): Boolean {
        if (gradientTexture == 0 || checkerTexture == 0) return false
        val frameWidth = width.coerceAtLeast(1)
        val frameHeight = height.coerceAtLeast(1)
        val background = BitmapLayer(
            textureId = gradientTexture,
            matrix = GlMatrix.fitMatrix(
                gradient.width, gradient.height, frameWidth, frameHeight,
            ),
            alpha = 1f,
        )
        val radians = Math.toRadians(rotationDeg.toDouble())
        val axisX = abs(cos(radians)).toFloat()
        val axisY = abs(sin(radians)).toFloat()
        // Board size in pixels, keeping its 2:1 pixel aspect. Fit its rotated
        // bounding box into 80% of the frame.
        val aspect = checker.height.toFloat() / checker.width
        val widthFit = 0.8f * frameWidth / (axisX + axisY * aspect)
        val heightFit = 0.8f * frameHeight / (axisY + axisX * aspect)
        val boardWidthPx = minOf(widthFit, heightFit)
        val boardHeightPx = boardWidthPx * aspect
        val overlay = BitmapLayer(
            textureId = checkerTexture,
            matrix = GlMatrix.pixelMatrix(
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                widthPx = boardWidthPx,
                heightPx = boardHeightPx,
                rotationDeg = rotationDeg,
            ),
            alpha = overlayAlpha,
        )
        c.drawFrame(listOf(background, overlay), frameTimeNanos / 1_000_000L)
        reportStats(frameTimeNanos / 1_000_000L)
        return true
    }

    /**
     * Shrinks [fit] to 40% of the frame and moves it to the top-right corner,
     * keeping the video's pixel aspect.
     */
    private fun pipMatrix(
        sourceWidth: Int,
        sourceHeight: Int,
        frameWidth: Int,
        frameHeight: Int,
        @Suppress("UNUSED_PARAMETER") fit: FloatArray,
    ): FloatArray {
        val aspect = sourceHeight.toFloat() / sourceWidth.coerceAtLeast(1)
        var boxWidth = frameWidth * PIP_SCALE
        var boxHeight = boxWidth * aspect
        val maxHeight = frameHeight * PIP_SCALE
        if (boxHeight > maxHeight) {
            boxHeight = maxHeight
            boxWidth = boxHeight / aspect
        }
        val centered = GlMatrix.pixelMatrix(frameWidth, frameHeight, boxWidth, boxHeight, 0f)
        val marginX = frameWidth * PIP_MARGIN
        val marginY = frameHeight * PIP_MARGIN
        val tx = 1f - boxWidth / frameWidth - 2f * marginX / frameWidth
        val ty = 1f - boxHeight / frameHeight - 2f * marginY / frameHeight
        return GlMatrix.multiply(translation(tx, ty), centered)
    }

    private fun translation(x: Float, y: Float): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        x, y, 0f, 1f,
    )

    private fun reportFailure(reason: String?) {
        val text = "解码失败：${reason ?: "未知"}"
        if (text != lastFailure) {
            lastFailure = text
            onStatus?.invoke(text)
        }
    }

    // ---- stats ---------------------------------------------------------------

    private fun countFrame(frameTimeNanos: Long) {
        frameCount++
        if (fpsWindowStartNs == 0L) {
            fpsWindowStartNs = frameTimeNanos
        } else if (frameTimeNanos - fpsWindowStartNs >= 1_000_000_000L) {
            val seconds = (frameTimeNanos - fpsWindowStartNs) / 1_000_000_000.0
            onFps?.invoke((frameCount / seconds).toInt())
            frameCount = 0
            fpsWindowStartNs = frameTimeNanos
        }
    }

    private fun reportStats(nowMs: Long) {
        if (nowMs - lastStatsNs < PROGRESS_INTERVAL_MS) return
        lastStatsNs = nowMs
        val decoded = videoTracks.sumOf { it.decoder.decodedFrames }
        val latency = videoTracks.maxOfOrNull { it.decoder.lastSeekLatencyMs } ?: -1L
        onStats?.invoke(decoded, clock.frameIndex, latency)
        reportProgress(force = false)
    }

    private fun reportProgress(force: Boolean) {
        val now = clock.positionMs
        if (!force && now == lastReportedPositionMs) return
        lastReportedPositionMs = now
        onProgress?.invoke(clock.positionMs, timelineDurationMs, clock.playing)
    }

    private fun setStatus(text: String) {
        if (text != lastStatus) {
            lastStatus = text
            onStatus?.invoke(text)
        }
    }

    private var lastStatus: String = ""

    private class VideoTrack(
        val track: Track,
        val map: TimelineMap,
        val decoder: TrackDecoder,
        val external: GlCompositor.ExternalTexture,
    )

    private class OverflowTrack(val track: Track, val map: TimelineMap)

    private class BitmapLayer(
        override val textureId: Int,
        override val matrix: FloatArray,
        override val alpha: Float,
    ) : GlCompositor.Layer

    private class ExternalLayer(
        override val textureId: Int,
        override val matrix: FloatArray,
        override val alpha: Float,
        override val texMatrix: FloatArray,
    ) : GlCompositor.Layer {
        override val external: Boolean get() = true
    }

    private companion object {
        const val TAG = "GlDebugView"
        const val MAX_FILES = 4
        const val STRESS_CYCLES = 10
        const val MIN_TEST_CLIP_MS = 1_000L
        const val TEXTURE_CLOCK_MS = 8_000L
        const val PROGRESS_INTERVAL_MS = 250L

        /** How long the render loop keeps pumping after a paused seek. */
        const val SEEK_SETTLE_NANOS = 3_000_000_000L
        const val PIP_SCALE = 0.4f
        const val PIP_MARGIN = 0.02f
        const val PLACEHOLDER_SCALE = 0.5f

        /** Diagonal four-stop gradient with a dark vignette at the edges. */
        fun makeGradientBitmap(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(
                        Color.rgb(0x1E, 0x6F, 0xE0),
                        Color.rgb(0x22, 0xD3, 0xC5),
                        Color.rgb(0x0F, 0xA7, 0x9B),
                        Color.rgb(0x04, 0x24, 0x1F),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            return bitmap
        }

        /** Alternating checkerboard; 90° rotation is obvious on 2:1. Opaque so
         *  the alpha slider exercises the shader tint, not bitmap alpha. */
        fun makeCheckerBitmap(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val tile = 40
            val light = Paint().apply { color = Color.rgb(0xEC, 0xF4, 0xFF) }
            val dark = Paint().apply { color = Color.rgb(0x07, 0x0B, 0x12) }
            var row = 0
            var y = 0
            while (y < height) {
                var column = 0
                var x = 0
                while (x < width) {
                    canvas.drawRect(
                        x.toFloat(),
                        y.toFloat(),
                        (x + tile).toFloat(),
                        (y + tile).toFloat(),
                        if ((row + column) % 2 == 0) light else dark,
                    )
                    column++
                    x += tile
                }
                row++
                y += tile
            }
            return bitmap
        }

        /** Stand-in for a third video track: says why it is not decoded. */
        fun makePlaceholderBitmap(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val fill = Paint().apply { color = Color.argb(0xD0, 0x16, 0x23, 0x3A) }
            canvas.drawRoundRect(
                RectF(2f, 2f, width - 2f, height - 2f), 18f, 18f, fill,
            )
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0x22, 0xD3, 0xC5)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(RectF(4f, 4f, width - 4f, height - 4f), 16f, 16f, stroke)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0xEC, 0xF4, 0xFF)
                textSize = height * 0.14f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("占位", width / 2f, height * 0.46f, text)
            text.textSize = height * 0.09f
            text.color = Color.rgb(0x93, 0xA4, 0xBE)
            canvas.drawText("第 3 路解码上限", width / 2f, height * 0.66f, text)
            return bitmap
        }
    }
}
