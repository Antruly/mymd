package com.mymd.app.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.model.MediaItem
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.GlassRangeSlider
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private const val TRIM_CANCELLED = "已取消"
private const val TRIM_GENERIC_ERROR = "导出失败，请重试"
private const val TRIM_MAX_DEVIATION_MS = 1500L

private sealed interface TrimResult {
    data class Success(val file: File) : TrimResult
    data class Failure(val message: String) : TrimResult
}

/**
 * Select a sub-range of [item] and export it with ffmpeg. The preview loops
 * inside the selection through a ClippingMediaSource.
 *
 * [onExported] is an optional hand-off for callers that need to re-encrypt the
 * result (`isVideo` = true); when set it replaces the library save notice and
 * the automatic back navigation, and the caller owns the exported file.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TrimScreen(
    item: MediaItem,
    repository: MediaRepository,
    onExported: ((file: File, isVideo: Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val editor = remember { FfmpegEditor() }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var durationMs by remember { mutableLongStateOf(item.durationMs.coerceAtLeast(0L)) }
    LaunchedEffect(item) {
        if (durationMs <= 0L) {
            durationMs = withContext(Dispatchers.IO) { repository.durationMs(item.file) }
        }
    }

    // Snap to 100 ms: the usable range is floor(duration, 100 ms) seconds.
    val sliderMax = remember(durationMs) {
        ((durationMs / 100L).coerceAtLeast(1L) / 10f)
    }
    var startSec by remember(durationMs) { mutableFloatStateOf(0f) }
    var endSec by remember(durationMs) { mutableFloatStateOf(sliderMax) }

    val startMs = (startSec * 1000f).roundToLong().coerceIn(0L, durationMs)
    val endMs = (endSec * 1000f).roundToLong().coerceIn(startMs, durationMs)
    val selectionMs = (endMs - startMs).coerceAtLeast(0L)
    val canExport = selectionMs >= 1000L

    val player = remember(durationMs > 0L) {
        if (durationMs > 0L) {
            ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
            }
        } else {
            null
        }
    }
    var wantPlay by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    // Issue #44: this screen is reached from the vault for encrypted video, so
    // hide the preview surface before recents can snapshot it.
    val lifecycleOwner = LocalLifecycleOwner.current
    val vault = state.screen.isVaultScreen()
    var previewView by remember { mutableStateOf<PlayerView?>(null) }

    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    DisposableEffect(lifecycleOwner, player, vault) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (vault) {
                    player?.pause()
                    previewView?.visibility = android.view.View.INVISIBLE
                }
                Lifecycle.Event.ON_RESUME -> if (vault) {
                    previewView?.visibility = android.view.View.VISIBLE
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        p.addListener(listener)
        try {
            awaitCancellation()
        } finally {
            p.removeListener(listener)
        }
    }

    // Rebuild the clip only after the drag settles, so dragging the handles
    // does not thrash the decoder.
    LaunchedEffect(player, item.file, startMs, endMs) {
        val p = player ?: return@LaunchedEffect
        if (endMs <= startMs) return@LaunchedEffect
        delay(250L)
        val source = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
            .createMediaSource(ExoMediaItem.fromUri(Uri.fromFile(item.file)))
        val clip = ClippingMediaSource(source, startMs * 1000L, endMs * 1000L)
        p.setMediaSource(clip)
        p.prepare()
        p.playWhenReady = wantPlay
    }

    fun togglePlayback() {
        val p = player ?: return
        if (p.isPlaying) {
            wantPlay = false
            p.pause()
        } else {
            wantPlay = true
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
            p.play()
        }
    }

    var export by remember { mutableStateOf<ExportState?>(null) }

    fun startExport() {
        if (!canExport || export?.running == true) return
        val from = startMs
        val to = endMs
        export = ExportState(running = true, fraction = 0f, label = "正在导出剪辑")
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    trimBlocking(item, repository, editor, from, to) { fraction ->
                        export = ExportState(true, fraction, "正在导出剪辑")
                    }
                }.getOrElse { TrimResult.Failure(TRIM_GENERIC_ERROR) }
            }
            when (outcome) {
                is TrimResult.Success -> {
                    export = null
                    val handOff = onExported
                    if (handOff != null) {
                        handOff(outcome.file, true)
                    } else {
                        launch { snackbarHostState.showSnackbar("已保存到 视频 文件夹") }
                        delay(1200L)
                        state.back()
                    }
                }
                is TrimResult.Failure -> {
                    if (outcome.message == TRIM_CANCELLED) {
                        export = null
                    } else {
                        export = ExportState(false, 0f, "", outcome.message)
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val topBar: @Composable () -> Unit = { TrimTopBar(onBack = { state.back() }) }
                val previewMaxWidth = (maxWidth - 32.dp).coerceAtLeast(1.dp)
                // Landscape leaves little vertical room; the preview is capped
                // at 60% of the height and the controls sit beside it.
                val landPreviewHeight = (maxHeight * 0.6f)
                    .coerceAtMost(previewMaxWidth * 9f / 16f)
                val portraitPreviewHeight = previewMaxWidth * 9f / 16f

                if (landscape) {
                    Column(Modifier.fillMaxSize()) {
                        topBar()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GlassCard(
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(landPreviewHeight + 16.dp),
                            ) {
                                PreviewBox(
                                    height = landPreviewHeight,
                                    durationMs = durationMs,
                                    player = player,
                                    isPlaying = isPlaying,
                                    onToggle = { togglePlayback() },
                                    onPreviewView = { previewView = it },
                                )
                            }
                            if (durationMs > 0L) {
                                TrimControls(
                                    modifier = Modifier.weight(1f),
                                    startSec = startSec,
                                    endSec = endSec,
                                    sliderMax = sliderMax,
                                    startMs = startMs,
                                    endMs = endMs,
                                    selectionMs = selectionMs,
                                    canExport = canExport,
                                    onRange = { start, end ->
                                        startSec = start.coerceIn(0f, sliderMax)
                                        endSec = end.coerceIn(startSec, sliderMax)
                                    },
                                    onExport = { startExport() },
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        topBar()
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp, bottom = 12.dp),
                        ) {
                            PreviewBox(
                                height = portraitPreviewHeight,
                                durationMs = durationMs,
                                player = player,
                                isPlaying = isPlaying,
                                onToggle = { togglePlayback() },
                                onPreviewView = { previewView = it },
                            )
                        }
                        if (durationMs > 0L) {
                            TrimControls(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                startSec = startSec,
                                endSec = endSec,
                                sliderMax = sliderMax,
                                startMs = startMs,
                                endMs = endMs,
                                selectionMs = selectionMs,
                                canExport = canExport,
                                onRange = { start, end ->
                                    startSec = start.coerceIn(0f, sliderMax)
                                    endSec = end.coerceIn(startSec, sliderMax)
                                },
                                onExport = { startExport() },
                            )
                        }
                        Spacer(Modifier.height(96.dp))
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    export?.let { current ->
        ExportDialog(
            state = current,
            onCancel = {
                if (current.running) editor.cancel() else export = null
            },
        )
    }
}

/** 16:9 preview inside the glass card; taps toggle preview playback. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PreviewBox(
    height: Dp,
    durationMs: Long,
    player: ExoPlayer?,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onPreviewView: (PlayerView?) -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .padding(8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black),
    ) {
        if (durationMs > 0L) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setBackgroundColor(android.graphics.Color.BLACK)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        onPreviewView(this)
                    }
                },
                update = { viewPlayer -> viewPlayer.player = player },
                onRelease = { viewPlayer ->
                    viewPlayer.player = null
                    onPreviewView(null)
                },
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onToggle() },
                contentAlignment = Alignment.Center,
            ) {
                if (!isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(ControlHeight.lg)
                            .clip(Radii.controlShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.22f),
                                        Color.White.copy(alpha = 0.08f),
                                    ),
                                ),
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.22f), Radii.controlShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "播放",
                            tint = Palette.Ink,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "无法读取视频时长",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
            }
        }
    }
}

@Composable
private fun TrimControls(
    modifier: Modifier = Modifier,
    startSec: Float,
    endSec: Float,
    sliderMax: Float,
    startMs: Long,
    endMs: Long,
    selectionMs: Long,
    canExport: Boolean,
    onRange: (Float, Float) -> Unit,
    onExport: () -> Unit,
) {
    GlassCard(modifier = modifier, corner = 18.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            GlassRangeSlider(
                startValue = startSec,
                endValue = endSec,
                onValueChange = onRange,
                valueRange = 0f..sliderMax,
                steps = ((sliderMax * 10f).toInt() - 1).coerceAtLeast(0),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = trimClock(startMs), style = TimeStyle, color = Palette.Muted)
                Text(
                    text = "选中 ${trimSeconds(selectionMs)} 秒",
                    style = TimeStyle,
                    color = Palette.Accent,
                )
                Text(text = trimClock(endMs), style = TimeStyle, color = Palette.Muted)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "拖动两端滑块选择要保留的片段",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                AccentFab(
                    text = "导出",
                    icon = Icons.Filled.IosShare,
                    enabled = canExport,
                    onClick = onExport,
                )
            }
        }
    }
}

@Composable
private fun TrimTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            description = "返回",
            onClick = onBack,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = "剪辑",
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
        )
    }
}

/** Tabular digits keep the clocks from jittering while dragging. */
private val TimeStyle = TextStyle(
    fontSize = 12.sp,
    fontFeatureSettings = "tnum",
    letterSpacing = 0.2.sp,
)

/** mm:ss.d, e.g. 00:01.5. */
private fun trimClock(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0L) / 100.0).roundToLong()
    val minutes = tenths / 600L
    val seconds = (tenths % 600L) / 10L
    val decimal = tenths % 10L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, decimal)
}

/** 3500 -> "3.5". */
private fun trimSeconds(ms: Long): String =
    String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000.0)

/**
 * Blocking trim worker; call from Dispatchers.IO. Copies the stream first and
 * falls back to a re-encode when the copy fails or the duration is off.
 */
private fun trimBlocking(
    item: MediaItem,
    repository: MediaRepository,
    editor: FfmpegEditor,
    startMs: Long,
    endMs: Long,
    onProgress: (Float) -> Unit,
): TrimResult {
    val expected = endMs - startMs
    if (expected <= 0L) return TrimResult.Failure(TRIM_GENERIC_ERROR)
    val dir = AppDirs.videos
    if (!dir.isDirectory && !dir.mkdirs()) {
        return TrimResult.Failure(TRIM_GENERIC_ERROR)
    }

    val input = item.file.absolutePath
    val stem = item.name.substringBeforeLast('.', item.name)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val output = uniqueOutput(dir, "${stem}_剪辑_$stamp.mp4")

    fun durationOk(): Boolean {
        if (!output.isFile || output.length() <= 0L) return false
        val actual = repository.durationMs(output)
        return actual > 0L && abs(actual - expected) <= TRIM_MAX_DEVIATION_MS
    }

    var result = editor.run(
        EditPlan.trimCopyArgs(input, output.absolutePath, startMs, endMs),
        expected,
        onProgress,
    )
    if (result.error == TRIM_CANCELLED) {
        output.delete()
        return TrimResult.Failure(TRIM_CANCELLED)
    }

    if (!result.ok || !durationOk()) {
        result = editor.run(
            EditPlan.trimReencodeArgs(input, output.absolutePath, startMs, endMs),
            expected,
            onProgress,
        )
        if (result.error == TRIM_CANCELLED) {
            output.delete()
            return TrimResult.Failure(TRIM_CANCELLED)
        }
    }

    if (!result.ok) {
        output.delete()
        return TrimResult.Failure(result.error ?: TRIM_GENERIC_ERROR)
    }
    if (!durationOk()) {
        output.delete()
        return TrimResult.Failure(TRIM_GENERIC_ERROR)
    }
    return TrimResult.Success(output)
}

/** First free name in [dir], deduping as `stem (1).ext`. Never overwrites. */
private fun uniqueOutput(dir: File, name: String): File {
    var candidate = File(dir, name)
    if (!candidate.exists()) return candidate
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val extension = if (dot > 0) name.substring(dot) else ""
    var counter = 1
    while (candidate.exists()) {
        candidate = File(dir, "$stem ($counter)$extension")
        counter++
    }
    return candidate
}
