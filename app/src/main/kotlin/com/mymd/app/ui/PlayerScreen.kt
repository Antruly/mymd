package com.mymd.app.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mymd.app.data.AppDirs
import com.mymd.app.data.VaultStore
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.media.VaultDataSourceFactory
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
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
import kotlin.math.roundToInt

private enum class LoopMode(val label: String) {
    OFF("关"),
    ONE("单曲"),
    ALL("列表"),
}

private fun LoopMode.next(): LoopMode = when (this) {
    LoopMode.OFF -> LoopMode.ONE
    LoopMode.ONE -> LoopMode.ALL
    LoopMode.ALL -> LoopMode.OFF
}

private fun LoopMode.repeatMode(): Int = when (this) {
    LoopMode.OFF -> Player.REPEAT_MODE_OFF
    LoopMode.ONE -> Player.REPEAT_MODE_ONE
    LoopMode.ALL -> Player.REPEAT_MODE_ALL
}

private sealed interface ExtractionResult {
    data class Success(val file: File) : ExtractionResult
    data class Failure(val message: String) : ExtractionResult
}

private const val NO_AUDIO_ERROR = "这个视频没有音轨"
private const val CANCELLED_ERROR = "已取消"
private const val GENERIC_ERROR = "导出失败，请重试"

/**
 * Full-screen playback for a plaintext library item (video or audio).
 * Shows the extract actions only for videos.
 */
@Composable
fun PlayerScreen(item: MediaItem) {
    val isAudio = item.kind == MediaKind.AUDIO
    PlaybackScreen(
        title = item.name,
        subtitleBytes = item.sizeBytes,
        isAudio = isAudio,
        durationHintMs = item.durationMs,
        extractItem = if (item.kind == MediaKind.VIDEO) item else null,
        createPlayer = { context ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(ExoMediaItem.fromUri(Uri.fromFile(item.file)))
                prepare()
                playWhenReady = true
            }
        },
    )
}

/**
 * Plays a vault entry through [VaultDataSourceFactory], decrypting on read.
 * Requires an unlocked session; otherwise shows the locked placeholder.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VaultPlayerScreen(entry: VaultEntry, vaultStore: VaultStore) {
    val unlocked by vaultStore.unlocked.collectAsState()
    if (!unlocked || vaultStore.session == null) {
        LockedPlayer()
        return
    }
    PlaybackScreen(
        title = entry.alias,
        subtitleBytes = entry.sizeBytes,
        isAudio = !entry.isVideo,
        durationHintMs = entry.durationMs,
        extractItem = null,
        createPlayer = { context ->
            val blob = vaultStore.blobFor(entry)
            val factory = VaultDataSourceFactory(blob) { vaultStore.session?.kek }
            val source = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(ExoMediaItem.fromUri(Uri.fromFile(blob)))
            ExoPlayer.Builder(context).build().apply {
                setMediaSource(source)
                prepare()
                playWhenReady = true
            }
        },
    )
}

@Composable
private fun LockedPlayer() {
    val state = LocalAppState.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                text = "保险箱",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "保险箱已锁定",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Muted,
            )
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlaybackScreen(
    title: String,
    subtitleBytes: Long,
    isAudio: Boolean,
    durationHintMs: Long,
    extractItem: MediaItem?,
    createPlayer: (Context) -> ExoPlayer,
) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val editor = remember { FfmpegEditor() }

    val player = remember { createPlayer(context) }

    var isPlaying by remember { mutableStateOf(player.playWhenReady) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(durationHintMs.coerceAtLeast(0L)) }
    var controlsVisible by remember { mutableStateOf(true) }
    var loopMode by remember { mutableStateOf(LoopMode.OFF) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var menuOpen by remember { mutableStateOf(false) }
    var extractLabel by remember { mutableStateOf<String?>(null) }
    var extractProgress by remember { mutableFloatStateOf(0f) }

    // Poll the player for progress; ExoPlayer has no compose-native state.
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val reported = player.duration
            if (reported > 0L) durationMs = reported
            isPlaying = player.isPlaying
            delay(200L)
        }
    }

    LaunchedEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                scope.launch { snackbarHostState.showSnackbar("无法播放该文件") }
            }
        }
        player.addListener(listener)
        try {
            awaitCancellation()
        } finally {
            player.removeListener(listener)
        }
    }

    LaunchedEffect(loopMode) {
        player.repeatMode = loopMode.repeatMode()
    }

    // Auto-hide the controls 3 s after they are shown, unless the user is
    // scrubbing, the menu is open, or an extraction is running.
    LaunchedEffect(controlsVisible, dragging, menuOpen, extractLabel) {
        if (!controlsVisible || dragging || menuOpen || extractLabel != null) return@LaunchedEffect
        delay(3000L)
        controlsVisible = false
    }

    DisposableEffect(view, isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    fun togglePlayback() {
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            player.play()
        }
    }

    fun beginExtraction(audio: Boolean) {
        val item = extractItem ?: return
        if (extractLabel != null) return
        menuOpen = false
        controlsVisible = true
        extractLabel = if (audio) "提取音频" else "提取无声视频"
        extractProgress = 0f
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    extractTrack(item, audio, editor) { fraction -> extractProgress = fraction }
                }.getOrElse { ExtractionResult.Failure(GENERIC_ERROR) }
            }
            extractLabel = null
            when (outcome) {
                is ExtractionResult.Success -> {
                    val folder = if (audio) "音频" else "视频"
                    snackbarHostState.showSnackbar("已保存到 $folder 文件夹")
                }
                is ExtractionResult.Failure -> {
                    if (outcome.message != CANCELLED_ERROR) {
                        snackbarHostState.showSnackbar(outcome.message)
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (isAudio) {
            AudioArtwork(title = title, sizeBytes = subtitleBytes)
        } else {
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
        }

        // Tap layer between the picture and the controls: toggles the overlay.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { controlsVisible = !controlsVisible },
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                PlayerTopBar(
                    title = title,
                    showExtract = extractItem != null,
                    menuOpen = menuOpen,
                    onMenuOpenChange = { menuOpen = it },
                    onBack = { state.back() },
                    onExtract = { audio -> beginExtraction(audio) },
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(
                        onClick = { togglePlayback() },
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Palette.Accent),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = Palette.OnAccent,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                PlayerBottomBar(
                    title = title,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    dragging = dragging,
                    dragValue = dragValue,
                    loopMode = loopMode,
                    onDrag = { value ->
                        dragging = true
                        dragValue = value
                    },
                    onDragFinished = {
                        player.seekTo(dragValue.toLong())
                        positionMs = dragValue.toLong()
                        dragging = false
                    },
                    onCycleLoop = { loopMode = loopMode.next() },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    extractLabel?.let { label ->
        ExtractingDialog(
            label = label,
            progress = extractProgress,
            onCancel = { editor.cancel() },
        )
    }
}

@Composable
private fun PlayerTopBar(
    title: String,
    showExtract: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onExtract: (audio: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp),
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
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showExtract) {
            Box {
                IconButton(onClick = { onMenuOpenChange(true) }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "更多",
                        tint = Palette.Ink,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { onMenuOpenChange(false) },
                    containerColor = Palette.SurfaceHi,
                ) {
                    DropdownMenuItem(
                        text = { Text("提取音频") },
                        onClick = {
                            onMenuOpenChange(false)
                            onExtract(true)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("提取无声视频") },
                        onClick = {
                            onMenuOpenChange(false)
                            onExtract(false)
                        },
                    )
                }
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
    }
}

@Composable
private fun PlayerBottomBar(
    title: String,
    positionMs: Long,
    durationMs: Long,
    dragging: Boolean,
    dragValue: Float,
    loopMode: LoopMode,
    onDrag: (Float) -> Unit,
    onDragFinished: () -> Unit,
    onCycleLoop: () -> Unit,
) {
    val max = maxOf(durationMs, 1L).toFloat()
    val sliderValue = (if (dragging) dragValue else positionMs.toFloat()).coerceIn(0f, max)
    val shownPosition = if (dragging) dragValue.toLong() else positionMs
    val secondary = if (loopMode == LoopMode.OFF) Palette.Muted else Palette.Accent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 10.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatDuration(shownPosition),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
            Slider(
                value = sliderValue,
                onValueChange = onDrag,
                onValueChangeFinished = onDragFinished,
                valueRange = 0f..max,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(
                    thumbColor = Palette.Accent,
                    activeTrackColor = Palette.Accent,
                    inactiveTrackColor = Palette.Line,
                ),
            )
            Text(
                text = formatDuration(durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onCycleLoop)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (loopMode == LoopMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    contentDescription = "循环模式",
                    tint = secondary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = loopMode.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                )
            }
        }
    }
}

@Composable
private fun AudioArtwork(title: String, sizeBytes: Long) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.SurfaceHi)
                .border(1.dp, Palette.Line, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = null,
                tint = Palette.Audio,
                modifier = Modifier.size(88.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = formatSize(sizeBytes),
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun ExtractingDialog(
    label: String,
    progress: Float,
    onCancel: () -> Unit,
) {
    val clamped = progress.coerceIn(0f, 1f)
    AlertDialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        containerColor = Palette.Surface,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text(label) },
        text = {
            Column {
                LinearProgressIndicator(
                    progress = { clamped },
                    modifier = Modifier.fillMaxWidth(),
                    color = Palette.Accent,
                    trackColor = Palette.Line,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${(clamped * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) {
                Text("取消", color = Palette.Muted)
            }
        },
    )
}

/**
 * Blocking extraction worker; call from Dispatchers.IO. Copies or re-encodes
 * the track into media/audio or media/videos and validates the result.
 */
private fun extractTrack(
    item: MediaItem,
    audio: Boolean,
    editor: FfmpegEditor,
    onProgress: (Float) -> Unit,
): ExtractionResult {
    val dir = if (audio) AppDirs.audio else AppDirs.videos
    if (!dir.isDirectory && !dir.mkdirs()) {
        return ExtractionResult.Failure(GENERIC_ERROR)
    }

    val input = item.file.absolutePath
    val stem = item.name.substringBeforeLast('.', item.name)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val suffix = if (audio) "_音频_" else "_无声_"
    val extension = if (audio) ".m4a" else ".mp4"
    val output = uniqueTarget(dir, stem + suffix + stamp + extension)

    val firstArgs = if (audio) {
        EditPlan.extractAudioArgs(input, output.absolutePath)
    } else {
        EditPlan.extractSilentVideoArgs(input, output.absolutePath)
    }
    var result = editor.run(firstArgs, item.durationMs) { onProgress(it) }

    // A missing audio stream is reported by ffmpeg as a copy failure; retry
    // once with the AAC encoder before giving up (SPEC §5.3).
    if (audio && !result.ok && result.error == NO_AUDIO_ERROR) {
        result = editor.run(
            EditPlan.extractAudioReencodeArgs(input, output.absolutePath),
            item.durationMs,
        ) { onProgress(it) }
    }
    if (!result.ok) {
        output.delete()
        return ExtractionResult.Failure(result.error ?: GENERIC_ERROR)
    }
    if (isValidOutput(output, audio, item.durationMs)) {
        return ExtractionResult.Success(output)
    }

    // Container/codec mismatch produced something unplayable: re-encode once.
    output.delete()
    val retryArgs = if (audio) {
        EditPlan.extractAudioReencodeArgs(input, output.absolutePath)
    } else {
        EditPlan.extractSilentVideoReencodeArgs(input, output.absolutePath)
    }
    result = editor.run(retryArgs, item.durationMs) { onProgress(it) }
    if (!result.ok) {
        output.delete()
        return ExtractionResult.Failure(result.error ?: GENERIC_ERROR)
    }
    if (!isValidOutput(output, audio, item.durationMs)) {
        output.delete()
        return ExtractionResult.Failure(GENERIC_ERROR)
    }
    return ExtractionResult.Success(output)
}

/** Output must exist, carry the expected stream, and match the source length. */
private fun isValidOutput(file: File, audio: Boolean, expectedMs: Long): Boolean {
    if (!file.isFile || file.length() <= 0L) return false
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val hasTrack = if (audio) {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } else {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        }
        if (!hasTrack) return false
        if (expectedMs > 0L) {
            val actual = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return false
            if (abs(actual - expectedMs) > 1000L) return false
        }
        true
    } catch (e: RuntimeException) {
        false
    } finally {
        runCatching { retriever.release() }
    }
}

/** First free name in [dir], deduping as `stem (1).ext`. Never overwrites. */
private fun uniqueTarget(dir: File, name: String): File {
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
