package com.mymd.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import com.mymd.app.data.PlaybackProgressStore
import com.mymd.app.data.VaultStore
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.media.VaultDataSourceFactory
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.IconSize
import com.mymd.app.ui.theme.Motion
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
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
fun PlayerScreen(item: MediaItem, startPositionMs: Long = 0L) {
    val context = LocalContext.current
    // Issue #45: workbench playback records its position so the card can show
    // 继续播放. Stored on dispose, keyed by the absolute path.
    val progressStore = remember(context) { PlaybackProgressStore(AppDirs.progressFile) }
    val isAudio = item.kind == MediaKind.AUDIO
    PlaybackScreen(
        title = item.name,
        subtitleBytes = item.sizeBytes,
        isAudio = isAudio,
        durationHintMs = item.durationMs,
        extractItem = if (item.kind == MediaKind.VIDEO) item else null,
        startPositionMs = startPositionMs,
        onPlaybackStopped = { position ->
            progressStore.save(item.file.absolutePath, position, item.durationMs)
        },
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
        isAudio = entry.isAudio || !entry.isVideo,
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
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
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
internal fun PlaybackScreen(
    title: String,
    subtitleBytes: Long,
    isAudio: Boolean,
    durationHintMs: Long,
    extractItem: MediaItem?,
    createPlayer: (Context) -> ExoPlayer,
    counter: String? = null,
    startPositionMs: Long = 0L,
    onPositionChanged: (Long) -> Unit = {},
    /** Called with the final position when the screen leaves; used by resume. */
    onPlaybackStopped: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val editor = remember { FfmpegEditor() }

    val player = remember { createPlayer(context) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Issue #44: vault playback must not leak its last frame into recents, so
    // pausing needs to know whether this is a vault screen.
    val vault = state.screen.isVaultScreen()
    // The PlayerView owning the SurfaceView, kept so ON_PAUSE can detach it.
    // Null for audio-only playback.
    var playerView by remember { mutableStateOf<PlayerView?>(null) }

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
    // Bumped on every interaction so the auto-hide timer restarts.
    var interactionTick by remember { mutableIntStateOf(0) }

    // Poll the player for progress; ExoPlayer has no compose-native state.
    LaunchedEffect(player) {
        if (startPositionMs > 0L) player.seekTo(startPositionMs)
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val reported = player.duration
            if (reported > 0L) durationMs = reported
            isPlaying = player.isPlaying
            onPositionChanged(positionMs)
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

    // Auto-hide the controls 3 s after they are shown (and after the last
    // interaction), unless the user is scrubbing, the menu is open, or an
    // extraction is running.
    LaunchedEffect(controlsVisible, dragging, menuOpen, extractLabel, interactionTick, isPlaying) {
        if (!controlsVisible || dragging || menuOpen || extractLabel != null || !isPlaying) {
            return@LaunchedEffect
        }
        delay(3000L)
        controlsVisible = false
    }

    // Immersive landscape: hide the bars only while the controls are hidden.
    // The effect always restores them when it leaves or the screen is disposed.
    DisposableEffect(view, landscape, controlsVisible) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        if (landscape && !controlsVisible) {
            controller?.apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    DisposableEffect(view, isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(lifecycleOwner, player, vault) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Recents snapshots the app around pause. Hide the video
                // surface before that happens so an OEM that ignores
                // FLAG_SECURE still cannot keep the last decrypted frame.
                Lifecycle.Event.ON_PAUSE -> if (vault) {
                    player.pause()
                    playerView?.visibility = View.INVISIBLE
                }
                Lifecycle.Event.ON_RESUME -> if (vault) {
                    playerView?.visibility = View.VISIBLE
                }
                Lifecycle.Event.ON_STOP -> player.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(player) {
        onDispose {
            // Report the last position before the player is released; workbench
            // resume (issue #45) persists it here.
            runCatching { onPlaybackStopped?.invoke(player.currentPosition.coerceAtLeast(0L)) }
            player.release()
        }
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

    val slidePx = with(LocalDensity.current) { 12.dp.roundToPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (isAudio) {
            AudioArtwork(title = title, sizeBytes = subtitleBytes, compact = landscape)
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setBackgroundColor(android.graphics.Color.BLACK)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        playerView = this
                    }
                },
                update = { viewPlayer -> viewPlayer.player = player },
                onRelease = { viewPlayer ->
                    viewPlayer.player = null
                    if (playerView === viewPlayer) playerView = null
                },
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
                ) {
                    controlsVisible = !controlsVisible
                    if (controlsVisible) interactionTick++
                }
                .a11yButton(
                    if (controlsVisible) "隐藏播放控件" else "显示播放控件",
                ) {
                    controlsVisible = !controlsVisible
                    if (controlsVisible) interactionTick++
                },
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { slidePx },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { slidePx },
        ) {
            Box(Modifier.fillMaxSize()) {
                // Top fade: the status bar stays legible in portrait, and the
                // picture fades under it instead of sitting behind a black bar.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(96.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                            ),
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                            ),
                        ),
                )

                Column(Modifier.fillMaxSize()) {
                    PlayerTopBar(
                        title = title,
                        counter = counter,
                        showExtract = extractItem != null,
                        menuOpen = menuOpen,
                        onMenuOpenChange = { menuOpen = it },
                        onBack = {
                            interactionTick++
                            state.back()
                        },
                        onExtract = { audio -> beginExtraction(audio) },
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CentrePlayButton(
                            isPlaying = isPlaying,
                            onToggle = {
                                interactionTick++
                                togglePlayback()
                            },
                        )
                    }
                    PlayerBottomBar(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        dragging = dragging,
                        dragValue = dragValue,
                        loopMode = loopMode,
                        landscape = landscape,
                        onDrag = { value ->
                            interactionTick++
                            dragging = true
                            dragValue = value
                        },
                        onDragFinished = {
                            player.seekTo(dragValue.toLong())
                            positionMs = dragValue.toLong()
                            dragging = false
                            interactionTick++
                        },
                        onCycleLoop = {
                            interactionTick++
                            loopMode = loopMode.next()
                        },
                    )
                }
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

/** Tabular digits keep the time labels from jittering as they count. */
private val TimeStyle = TextStyle(
    fontSize = 12.sp,
    fontFeatureSettings = "tnum",
    letterSpacing = 0.2.sp,
)

@Composable
private fun PlayerTopBar(
    title: String,
    counter: String?,
    showExtract: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onExtract: (audio: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            description = "返回",
            onClick = onBack,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        )
        if (counter != null) {
            Text(
                text = counter,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
                maxLines = 1,
            )
        }
        if (showExtract) {
            Box {
                GlassIconButton(
                    icon = Icons.Outlined.MoreVert,
                    description = "更多",
                    onClick = { onMenuOpenChange(true) },
                )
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
            Spacer(Modifier.width(40.dp))
        }
    }
}

/** 44 dp glass play/pause rounded rect; scales down while pressed. */
@Composable
private fun CentrePlayButton(isPlaying: Boolean, onToggle: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = tween(durationMillis = Motion.pressMs, easing = Motion.easeOut),
        label = "playScale",
    )
    Box(
        modifier = Modifier
            .size(ControlHeight.lg)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Radii.controlShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.20f),
                        Color.White.copy(alpha = 0.07f),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.24f), Radii.controlShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onToggle,
            )
            .a11yButton(if (isPlaying) "暂停" else "播放", onTap = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Palette.Ink,
            modifier = Modifier.size(IconSize.lg),
        )
    }
}

@Composable
private fun PlayerBottomBar(
    positionMs: Long,
    durationMs: Long,
    dragging: Boolean,
    dragValue: Float,
    loopMode: LoopMode,
    landscape: Boolean,
    onDrag: (Float) -> Unit,
    onDragFinished: () -> Unit,
    onCycleLoop: () -> Unit,
) {
    val max = maxOf(durationMs, 1L).toFloat()
    val sliderValue = (if (dragging) dragValue else positionMs.toFloat()).coerceIn(0f, max)
    val shownPosition = if (dragging) dragValue.toLong() else positionMs
    val horizontal = if (landscape) 24.dp else 12.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = horizontal, end = horizontal, top = 4.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatDuration(shownPosition),
            style = TimeStyle,
            color = Palette.Ink,
        )
        GlassSlider(
            value = sliderValue,
            onValueChange = onDrag,
            onValueChangeFinished = onDragFinished,
            valueRange = 0f..max,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
            description = "播放进度",
        )
        Text(
            text = formatDuration(durationMs),
            style = TimeStyle,
            color = Palette.Ink,
        )
        Spacer(Modifier.width(8.dp))
        LoopPill(loopMode = loopMode, onClick = onCycleLoop)
    }
}

/** Glass 32 dp chip (12 dp radius): repeat icon plus the current mode label. */
@Composable
private fun LoopPill(loopMode: LoopMode, onClick: () -> Unit) {
    val active = loopMode != LoopMode.OFF
    val tint = if (active) Palette.Accent else Palette.Muted
    val shape = Radii.controlShape
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .a11yButton(
                "循环模式 " + loopMode.label,
                selected = active,
                onTap = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.12f),
                            Color.White.copy(alpha = 0.05f),
                        ),
                    ),
                )
                // Active loop state gets a 2 dp outline (SPEC §16).
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = shape,
                )
                .padding(horizontal = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (loopMode == LoopMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = loopMode.label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun AudioArtwork(title: String, sizeBytes: Long, compact: Boolean) {
    val tile = if (compact) 132.dp else 220.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(tile)
                .clip(RoundedCornerShape(if (compact) 20.dp else 28.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Palette.Warm.copy(alpha = 0.28f),
                            Palette.Accent.copy(alpha = 0.14f),
                            Palette.Surface,
                        ),
                    ),
                )
                .border(1.dp, Palette.Line, RoundedCornerShape(if (compact) 20.dp else 28.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = null,
                tint = Palette.Warm,
                modifier = Modifier.size(if (compact) 56.dp else 88.dp),
            )
        }
        Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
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

/** Unwraps the context chain to reach the host activity's window. */
internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
