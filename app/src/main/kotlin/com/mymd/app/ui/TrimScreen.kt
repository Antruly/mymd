package com.mymd.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.theme.Palette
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
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TrimScreen(item: MediaItem, repository: MediaRepository) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val editor = remember { FfmpegEditor() }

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

    DisposableEffect(player) {
        onDispose { player?.release() }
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
                    launch { snackbarHostState.showSnackbar("已保存到 视频 文件夹") }
                    delay(1200L)
                    state.back()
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Column(Modifier.fillMaxSize()) {
            TrimTopBar(
                canExport = canExport,
                onBack = { state.back() },
                onExport = { startExport() },
            )

            if (durationMs > 0L) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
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
                        update = { viewPlayer -> viewPlayer.player = player },
                        onRelease = { viewPlayer -> viewPlayer.player = null },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { togglePlayback() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!isPlaying) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "播放",
                                    tint = Palette.Ink,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "无法读取视频时长",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                }
            }

            if (durationMs > 0L) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 8.dp),
                ) {
                    RangeSlider(
                        value = startSec..endSec,
                        onValueChange = { range ->
                            startSec = range.start.coerceIn(0f, sliderMax)
                            endSec = range.endInclusive.coerceIn(startSec, sliderMax)
                        },
                        valueRange = 0f..sliderMax,
                        steps = ((sliderMax * 10f).toInt() - 1).coerceAtLeast(0),
                        colors = SliderDefaults.colors(
                            thumbColor = Palette.Accent,
                            activeTrackColor = Palette.Accent,
                            inactiveTrackColor = Palette.Line,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "起点 ${trimClock(startMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                        Text(
                            text = "选中 ${trimSeconds(selectionMs)} 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Accent,
                        )
                        Text(
                            text = "终点 ${trimClock(endMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "拖动两端滑块选择要保留的片段",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
            }

            Spacer(Modifier.weight(1f))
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

@Composable
private fun TrimTopBar(
    canExport: Boolean,
    onBack: () -> Unit,
    onExport: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = Palette.Ink,
            )
        }
        Text(
            text = "剪辑",
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onExport, enabled = canExport) {
            Text(
                text = "导出",
                style = MaterialTheme.typography.labelLarge,
                color = if (canExport) Palette.Accent else Palette.Muted,
            )
        }
    }
}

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
