package com.mymd.app.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.edit.MosaicRect
import com.mymd.app.edit.StickerSpec
import com.mymd.app.edit.TextSpec
import com.mymd.app.model.MediaItem
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.EffectToggleRow
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.GlassRangeSlider
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.components.StickerCanvas
import com.mymd.app.ui.components.StickerPicker
import com.mymd.app.ui.components.StickerShapeControls
import com.mymd.app.ui.components.StickerState
import com.mymd.app.ui.components.TextControls
import com.mymd.app.ui.components.TextOverlay
import com.mymd.app.ui.components.TextState
import com.mymd.app.ui.components.decodeSticker
import com.mymd.app.ui.components.findCjkFont
import com.mymd.app.ui.components.renderEmojiBitmap
import com.mymd.app.ui.components.writeStickerPng
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private const val MOSAIC_CANCELLED = "已取消"
private const val MOSAIC_GENERIC_ERROR = "导出失败，请重试"
private const val MOSAIC_FILTER_UNSUPPORTED = "当前 ffmpeg 不支持该滤镜"
private const val MOSAIC_NO_FONT = "这台设备缺少可用字体"
private const val MOSAIC_MAX_DEVIATION_MS = 1500L

private val mosaicBlocks = intArrayOf(8, 24, 48)
private val mosaicBlockLabels = listOf("小", "中", "大")

private enum class EditorTab { MOSAIC, STICKER, TEXT }

private sealed interface MosaicResult {
    data class Success(val file: File) : MosaicResult
    data class Failure(val message: String) : MosaicResult
}

/** Drag mode for the mosaic rectangle overlay. */
private enum class DragMode { MOVE, RESIZE }

/**
 * Draw a pixelated rectangle and/or overlay one emoji/image sticker on the
 * video. Both effects share normalised picture coordinates, so the ffmpeg
 * crop and overlay match the preview.
 *
 * [onExported] is an optional hand-off for callers that need to re-encrypt the
 * result (`isVideo` = true); when set it replaces the library save notice and
 * the automatic back navigation, and the caller owns the exported file.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun MosaicScreen(
    item: MediaItem,
    repository: MediaRepository,
    onExported: ((file: File, isVideo: Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val editor = remember { FfmpegEditor() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var tab by remember { mutableStateOf(EditorTab.MOSAIC) }
    var rect by remember { mutableStateOf(MosaicRect(0.3f, 0.35f, 0.4f, 0.3f)) }
    var blockIndex by remember { mutableIntStateOf(1) }
    var videoSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var containerPx by remember { mutableStateOf(IntSize.Zero) }
    var videoDurationMs by remember { mutableStateOf(item.durationMs.coerceAtLeast(0L)) }
    var export by remember { mutableStateOf<ExportState?>(null) }

    // Sticker state shared by the preview and the export.
    var stickerEmoji by remember { mutableStateOf<String?>(null) }
    var stickerBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var stickerState by remember {
        mutableStateOf(StickerState(0.5f, 0.5f, 1f, 1f, null))
    }
    var stickerWholeClip by remember { mutableStateOf(true) }
    var stickerStartMs by remember { mutableFloatStateOf(0f) }
    var stickerEndMs by remember { mutableFloatStateOf(0f) }
    var mosaicAlongsideSticker by remember { mutableStateOf(true) }
    var busyDecoding by remember { mutableStateOf(false) }

    // Text overlay state, shared by the preview and the export.
    var textState by remember { mutableStateOf(TextState()) }
    // When on, text exports in one pass with the mosaic region and (if picked)
    // the sticker; off means text-only.
    var textAlongsideEffects by remember { mutableStateOf(false) }
    val stickerImage = remember(stickerBitmap) { stickerBitmap?.asImageBitmap() }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(ExoMediaItem.fromUri(Uri.fromFile(item.file)))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(item) {
        val info = withContext(Dispatchers.IO) {
            repository.videoSize(item.file) to repository.durationMs(item.file)
        }
        videoSize = info.first
        if (info.second > 0L) videoDurationMs = info.second
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyDecoding = true
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { decodeSticker(context, uri, 512) }.getOrNull()
            }
            busyDecoding = false
            if (bitmap == null) {
                snackbarHostState.showSnackbar("无法读取这张图片")
            } else {
                stickerBitmap = bitmap
                stickerEmoji = null
                stickerState = stickerState.copy(emoji = null)
                tab = EditorTab.STICKER
            }
        }
    }

    fun pickEmoji(emoji: String?) {
        stickerEmoji = emoji
        stickerBitmap = emoji?.let { renderEmojiBitmap(it, 512) }
        stickerState = stickerState.copy(emoji = emoji)
        if (emoji != null) tab = EditorTab.STICKER
    }

    fun startExport() {
        if (export?.running == true) return
        val snapshotRect = rect
        val snapshotBlock = mosaicBlocks[blockIndex]
        val snapshotSticker = stickerState
        val snapshotEmoji = stickerEmoji
        val snapshotBitmap = stickerBitmap
        val snapshotWhole = stickerWholeClip
        val snapshotStart = stickerStartMs.toLong()
        val snapshotEnd = stickerEndMs.toLong()
        val useMosaicForSticker = mosaicAlongsideSticker
        val snapshotText = textState
        val snapshotTextAlongside = textAlongsideEffects
        val fallbackWidth = containerPx.width.takeIf { it > 0 } ?: 1280
        val fallbackHeight = containerPx.height.takeIf { it > 0 } ?: 720
        val duration = videoDurationMs.takeIf { it > 0L } ?: item.durationMs
        export = ExportState(running = true, fraction = 0f, label = "正在导出")
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    editorBlocking(
                        item = item,
                        repository = repository,
                        editor = editor,
                        rect = snapshotRect,
                        blockPx = snapshotBlock,
                        fallbackWidth = fallbackWidth,
                        fallbackHeight = fallbackHeight,
                        sticker = snapshotSticker,
                        stickerEmoji = snapshotEmoji,
                        stickerBitmap = snapshotBitmap,
                        wholeClip = snapshotWhole,
                        startMs = snapshotStart,
                        endMs = snapshotEnd,
                        mosaicWhenSticker = useMosaicForSticker,
                        text = snapshotText,
                        textAlongside = snapshotTextAlongside,
                        durationMs = duration,
                    ) { fraction ->
                        export = ExportState(true, fraction, "正在导出")
                    }
                }.getOrElse { MosaicResult.Failure(MOSAIC_GENERIC_ERROR) }
            }
            when (outcome) {
                is MosaicResult.Success -> {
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
                is MosaicResult.Failure -> {
                    if (outcome.message == MOSAIC_CANCELLED) {
                        export = null
                    } else {
                        export = ExportState(false, 0f, "", outcome.message)
                    }
                }
            }
        }
    }

    val previewCard: @Composable (Modifier) -> Unit = { modifier ->
        GlassCard(modifier = modifier) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black)
                    .onSizeChanged { containerPx = it },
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
                if (tab == EditorTab.MOSAIC) {
                    MosaicOverlay(
                        rect = rect,
                        videoSize = videoSize,
                        onRectChange = { rect = it },
                    )
                } else if (tab == EditorTab.STICKER) {
                    AspectFrame(videoSize = videoSize) {
                        StickerCanvas(
                            state = stickerState,
                            bitmap = stickerImage,
                            emoji = stickerEmoji,
                            onStateChange = { next ->
                                stickerState = next.copy(emoji = stickerEmoji)
                            },
                        )
                    }
                } else {
                    AspectFrame(videoSize = videoSize) {
                        TextOverlay(
                            state = textState,
                            onStateChange = { textState = it },
                            referenceHeightPx = (videoSize?.second ?: 720).toFloat(),
                        )
                    }
                }
            }
        }
    }

    val controlCard: @Composable (Modifier) -> Unit = { modifier ->
        GlassCard(modifier = modifier, corner = 18.dp) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                TabPills(selected = tab, onSelect = { tab = it })
                Spacer(Modifier.height(10.dp))
                when (tab) {
                    EditorTab.MOSAIC -> MosaicControls(
                        blockIndex = blockIndex,
                        onBlockIndex = { blockIndex = it },
                        stickerReady = stickerBitmap != null,
                        mosaicAlongsideSticker = mosaicAlongsideSticker,
                        onMosaicAlongsideChange = { mosaicAlongsideSticker = it },
                        onExport = { startExport() },
                    )
                    EditorTab.STICKER -> StickerControls(
                        emoji = stickerEmoji,
                        hasSticker = stickerBitmap != null,
                        decoding = busyDecoding,
                        state = stickerState,
                        onPick = { pickEmoji(it) },
                        onPickImage = { pickImage.launch(arrayOf("image/*")) },
                        onStateChange = {
                            stickerState = it.copy(emoji = stickerEmoji)
                            if (it.centerX != 0.5f || it.centerY != 0.5f) Unit
                        },
                        wholeClip = stickerWholeClip,
                        onWholeClip = { whole ->
                            stickerWholeClip = whole
                            if (!whole && stickerEndMs <= stickerStartMs) {
                                stickerStartMs = 0f
                                stickerEndMs = (videoDurationMs.takeIf { it > 0L } ?: 1L).toFloat()
                            }
                        },
                        startMs = stickerStartMs,
                        endMs = stickerEndMs,
                        durationMs = videoDurationMs.takeIf { it > 0 } ?: 1L,
                        onWindowChange = { start, end ->
                            stickerStartMs = start
                            stickerEndMs = end
                        },
                        mosaicEnabled = stickerBitmap != null && mosaicAlongsideSticker,
                        onMosaicEnabled = { mosaicAlongsideSticker = it },
                        onExport = { startExport() },
                    )
                    EditorTab.TEXT -> TextEditorControls(
                        state = textState,
                        onStateChange = { textState = it },
                        hasSticker = stickerBitmap != null,
                        alongside = textAlongsideEffects,
                        onAlongside = { textAlongsideEffects = it },
                        onExport = { startExport() },
                    )
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val previewMaxWidth = (maxWidth - 32.dp).coerceAtLeast(1.dp)
                val landscapePreviewHeight = (maxHeight * 0.6f)
                    .coerceAtMost(previewMaxWidth * 9f / 16f)

                if (landscape) {
                    Column(Modifier.fillMaxSize()) {
                        EditorTopBar(onBack = { state.back() })
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            previewCard(
                                Modifier
                                    .weight(1.15f)
                                    .height(landscapePreviewHeight + 16.dp),
                            )
                            controlCard(Modifier.weight(1f))
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EditorTopBar(onBack = { state.back() })
                        previewCard(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp, bottom = 12.dp)
                                .height(previewMaxWidth * 9f / 16f),
                        )
                        controlCard(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        )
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

/** Two-pill segmented control for the editor tabs. */
@Composable
private fun TabPills(selected: EditorTab, onSelect: (EditorTab) -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.SurfaceHi.copy(alpha = 0.6f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        EditorTab.entries.forEach { tab ->
            val active = tab == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (active) Palette.Accent else Color.Transparent)
                    .clickable { onSelect(tab) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (tab) {
                        EditorTab.MOSAIC -> "马赛克"
                        EditorTab.STICKER -> "贴纸"
                        EditorTab.TEXT -> "文字"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) Palette.OnAccent else Palette.Muted,
                )
            }
        }
    }
}

@Composable
private fun MosaicControls(
    blockIndex: Int,
    onBlockIndex: (Int) -> Unit,
    stickerReady: Boolean,
    mosaicAlongsideSticker: Boolean,
    onMosaicAlongsideChange: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mosaicBlockLabels.forEachIndexed { index, label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (index == blockIndex) Palette.Accent else Palette.Muted,
                )
            }
        }
        GlassSlider(
            value = blockIndex.toFloat(),
            onValueChange = { onBlockIndex(it.roundToInt().coerceIn(0, mosaicBlocks.lastIndex)) },
            onValueChangeFinished = { },
            valueRange = 0f..2f,
            steps = 1,
        )
        if (stickerReady) {
            EffectToggleRow(
                label = "导出时同时贴上贴纸",
                checked = mosaicAlongsideSticker,
                onCheckedChange = onMosaicAlongsideChange,
            )
            Spacer(Modifier.height(4.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "块大小 ${mosaicBlocks[blockIndex]} px",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "整段视频都会打码",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
            AccentFab(
                text = "导出",
                icon = Icons.Filled.IosShare,
                onClick = onExport,
            )
        }
    }
}

@Composable
private fun StickerControls(
    emoji: String?,
    hasSticker: Boolean,
    decoding: Boolean,
    state: StickerState,
    onPick: (String?) -> Unit,
    onPickImage: () -> Unit,
    onStateChange: (StickerState) -> Unit,
    wholeClip: Boolean,
    onWholeClip: (Boolean) -> Unit,
    startMs: Float,
    endMs: Float,
    durationMs: Long,
    onWindowChange: (Float, Float) -> Unit,
    mosaicEnabled: Boolean,
    onMosaicEnabled: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        if (decoding) {
            Text(
                text = "正在读取图片…",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            StickerPicker(
                selected = emoji ?: if (hasSticker) "image" else null,
                onPick = onPick,
                onPickImage = onPickImage,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (hasSticker) {
            StickerShapeControls(
                scale = state.scale,
                alpha = state.alpha,
                onScaleChange = { onStateChange(state.copy(scale = it)) },
                onAlphaChange = { onStateChange(state.copy(alpha = it)) },
            )
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "显示时段",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.weight(1f),
                )
                TimePill("整段", wholeClip) { onWholeClip(true) }
                Spacer(Modifier.width(6.dp))
                TimePill("自定义", !wholeClip) { onWholeClip(false) }
            }
            if (!wholeClip) {
                val max = durationMs.coerceAtLeast(1L).toFloat()
                GlassRangeSlider(
                    startValue = startMs.coerceIn(0f, max),
                    endValue = endMs.coerceIn(0f, max),
                    onValueChange = { start, end -> onWindowChange(start, end) },
                    valueRange = 0f..max,
                )
                Text(
                    text = "${formatDuration(startMs.toLong())} – ${formatDuration(endMs.toLong())}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
            Spacer(Modifier.height(4.dp))
            EffectToggleRow(
                label = "同时应用马赛克区域",
                checked = mosaicEnabled,
                onCheckedChange = onMosaicEnabled,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = if (hasSticker) "拖动移动 · 双指缩放" else "先选一个贴纸",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            AccentFab(
                text = "导出",
                icon = Icons.Filled.IosShare,
                onClick = onExport,
                enabled = hasSticker,
            )
        }
    }
}

/**
 * Text tab controls. The overlay itself is dragged on the preview; this card
 * only edits the string, size, colour and opacity.
 */
@Composable
private fun TextEditorControls(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    hasSticker: Boolean,
    alongside: Boolean,
    onAlongside: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        TextControls(state = state, onStateChange = onStateChange)
        Spacer(Modifier.height(4.dp))
        EffectToggleRow(
            label = if (hasSticker) "同时应用马赛克与贴纸" else "同时应用马赛克区域",
            checked = alongside,
            onCheckedChange = onAlongside,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state.text.isBlank()) "先输入文字" else "拖动移动文字",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            AccentFab(
                text = "导出",
                icon = Icons.Filled.IosShare,
                onClick = onExport,
                enabled = state.text.isNotBlank(),
            )
        }
    }
}

@Composable
private fun TimePill(label: String, active: Boolean, onClick: () -> Unit) {    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) Palette.Accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

@Composable
private fun EditorTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            description = "返回",
            onClick = onBack,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = "打码 / 贴纸",
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
        )
    }
}

/**
 * Places content exactly over the letterboxed picture inside its parent, so
 * normalised sticker coordinates map 1:1 onto the video frame.
 */
@Composable
private fun AspectFrame(
    videoSize: Pair<Int, Int>?,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val containerWidth = maxWidth
        val containerHeight = maxHeight
        val videoAspect = videoSize?.let { (w, h) ->
            if (w > 0 && h > 0) w.toFloat() / h else null
        }
        val aspect = videoAspect ?: (containerWidth.value / containerHeight.value)
        val containerAspect = containerWidth.value / containerHeight.value
        val frameWidth: Dp
        val frameHeight: Dp
        if (aspect >= containerAspect) {
            frameWidth = containerWidth
            frameHeight = containerWidth / aspect
        } else {
            frameHeight = containerHeight
            frameWidth = containerHeight * aspect
        }
        val offsetX = (containerWidth - frameWidth) / 2f
        val offsetY = (containerHeight - frameHeight) / 2f
        Box(
            modifier = Modifier
                .offset(offsetX, offsetY)
                .size(frameWidth, frameHeight),
        ) {
            content()
        }
    }
}

/**
 * Aspect-fit rectangle over the PlayerView. The video is letterboxed, so the
 * overlay is placed exactly over the picture; a null [videoSize] means the
 * container itself is assumed to be the picture.
 */
@Composable
private fun MosaicOverlay(
    rect: MosaicRect,
    videoSize: Pair<Int, Int>?,
    onRectChange: (MosaicRect) -> Unit,
) {
    val currentRect by rememberUpdatedState(rect)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    AspectFrame(videoSize = videoSize) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    val handlePx = 28.dp.toPx()
                    var mode = DragMode.MOVE
                    detectDragGestures(
                        onDragStart = { position ->
                            val current = currentRect
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (w <= 0f || h <= 0f) return@detectDragGestures
                            val right = (current.left + current.width) * w
                            val bottom = (current.top + current.height) * h
                            val nearRight = position.x >= right - handlePx && position.x <= right + handlePx
                            val nearBottom = position.y >= bottom - handlePx && position.y <= bottom + handlePx
                            mode = if (nearRight && nearBottom) DragMode.RESIZE else DragMode.MOVE
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (w <= 0f || h <= 0f) return@detectDragGestures
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val current = currentRect
                            currentOnRectChange(
                                if (mode == DragMode.RESIZE) {
                                    current.copy(
                                        width = (current.width + dx).coerceIn(0.05f, 1f - current.left),
                                        height = (current.height + dy).coerceIn(0.05f, 1f - current.top),
                                    )
                                } else {
                                    current.copy(
                                        left = (current.left + dx).coerceIn(0f, 1f - current.width),
                                        top = (current.top + dy).coerceIn(0f, 1f - current.height),
                                    )
                                },
                            )
                        },
                    )
                },
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val left = rect.left.coerceIn(0f, 1f) * w
            val top = rect.top.coerceIn(0f, 1f) * h
            val right = ((rect.left + rect.width).coerceIn(0f, 1f)) * w
            val bottom = ((rect.top + rect.height).coerceIn(0f, 1f)) * h
            val rectWidth = (right - left).coerceAtLeast(0f)
            val rectHeight = (bottom - top).coerceAtLeast(0f)

            // Dim everything except the selected region.
            val dim = Color.Black.copy(alpha = 0.42f)
            drawRect(dim, topLeft = Offset.Zero, size = Size(w, top))
            drawRect(dim, topLeft = Offset(0f, bottom), size = Size(w, h - bottom))
            drawRect(dim, topLeft = Offset(0f, top), size = Size(left, rectHeight))
            drawRect(
                dim,
                topLeft = Offset(right, top),
                size = Size((w - right).coerceAtLeast(0f), rectHeight),
            )

            // 2dp border.
            drawRect(
                color = Palette.Accent,
                topLeft = Offset(left, top),
                size = Size(rectWidth, rectHeight),
                style = Stroke(width = 2.dp.toPx()),
            )

            // Four corner ticks.
            val tick = minOf(18.dp.toPx(), rectWidth * 0.25f, rectHeight * 0.25f)
            val tickStroke = 3.dp.toPx()
            fun corner(cx: Float, cy: Float, sx: Float, sy: Float) {
                drawLine(
                    color = Palette.Accent,
                    start = Offset(cx, cy),
                    end = Offset(cx + sx * tick, cy),
                    strokeWidth = tickStroke,
                )
                drawLine(
                    color = Palette.Accent,
                    start = Offset(cx, cy),
                    end = Offset(cx, cy + sy * tick),
                    strokeWidth = tickStroke,
                )
            }
            corner(left, top, 1f, 1f)
            corner(right, top, -1f, 1f)
            corner(left, bottom, 1f, -1f)
            corner(right, bottom, -1f, -1f)

            // Bottom-right resize handle.
            val handleSize = 14.dp.toPx()
            val inset = 3.dp.toPx()
            drawRoundRect(
                color = Palette.Accent,
                topLeft = Offset(
                    (right - handleSize - inset).coerceAtLeast(left),
                    (bottom - handleSize - inset).coerceAtLeast(top),
                ),
                size = Size(handleSize, handleSize),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }
}

/** Writes the sticker bitmap to a temp PNG; the caller deletes it in finally. */
private fun prepareStickerFile(
    bitmap: android.graphics.Bitmap,
    stamp: Long,
): File? {
    AppDirs.ensure()
    val file = File(AppDirs.work, "sticker-$stamp.png")
    return writeStickerPng(bitmap, file)
}

/**
 * Blocking worker; call from Dispatchers.IO. Chooses the marker/mosaic,
 * sticker, text or combined chain, retries the mosaic fallback when pixelize
 * is missing, and always removes the temp sticker PNG and text file.
 */
private fun editorBlocking(
    item: MediaItem,
    repository: MediaRepository,
    editor: FfmpegEditor,
    rect: MosaicRect,
    blockPx: Int,
    fallbackWidth: Int,
    fallbackHeight: Int,
    sticker: StickerState,
    stickerEmoji: String?,
    stickerBitmap: android.graphics.Bitmap?,
    wholeClip: Boolean,
    startMs: Long,
    endMs: Long,
    mosaicWhenSticker: Boolean,
    text: TextState,
    textAlongside: Boolean,
    durationMs: Long,
    onProgress: (Float) -> Unit,
): MosaicResult {
    val dir = AppDirs.videos
    if (!dir.isDirectory && !dir.mkdirs()) {
        return MosaicResult.Failure(MOSAIC_GENERIC_ERROR)
    }

    val size = repository.videoSize(item.file)
    val width = size?.first ?: fallbackWidth
    val height = size?.second ?: fallbackHeight
    if (width < 2 || height < 2) return MosaicResult.Failure(MOSAIC_GENERIC_ERROR)

    val expected = durationMs.takeIf { it > 0L } ?: item.durationMs
    val input = item.file.absolutePath
    val stem = item.name.substringBeforeLast('.', item.name)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val suffix = when {
        text.text.isNotBlank() -> "_文字_"
        stickerBitmap != null -> "_打码贴纸_"
        else -> "_马赛克_"
    }
    val output = uniqueMosaicOutput(dir, "$stem$suffix$stamp.mp4")

    var stickerFile: File? = null
    var textFile: File? = null
    try {
        fun outputOk(): Boolean {
            if (!output.isFile || output.length() <= 0L) return false
            if (repository.videoSize(output) == null) return false
            if (expected > 0L) {
                val actual = repository.durationMs(output)
                if (actual <= 0L || abs(actual - expected) > MOSAIC_MAX_DEVIATION_MS) return false
            }
            return true
        }

        val bitmap = stickerBitmap
        val spec = if (bitmap != null) {
            stickerFile = prepareStickerFile(bitmap, System.currentTimeMillis())
                ?: return MosaicResult.Failure(MOSAIC_GENERIC_ERROR)
            val side = (min(width, height) * 0.28f * sticker.scale.coerceIn(0.15f, 3f))
                .roundToInt().coerceAtLeast(1)
            val cx = sticker.centerX.coerceIn(0f, 1f) * width
            val cy = sticker.centerY.coerceIn(0f, 1f) * height
            val rawStart = if (wholeClip) 0L else startMs.coerceIn(0L, expected)
            val rawEnd = if (wholeClip) expected else endMs.coerceIn(0L, expected)
            val end = rawEnd.coerceAtLeast(rawStart + 500L).coerceAtMost(expected)
            val start = rawStart.coerceAtMost((end - 1L).coerceAtLeast(0L))
            StickerSpec(
                path = stickerFile!!.absolutePath,
                x = (cx - side / 2f).roundToInt(),
                y = (cy - side / 2f).roundToInt(),
                w = side,
                h = side,
                startMs = start,
                endMs = end,
                alpha = sticker.alpha,
            )
        } else {
            null
        }

        val fontFile = if (text.text.isNotBlank()) {
            findCjkFont() ?: return MosaicResult.Failure(MOSAIC_NO_FONT)
        } else {
            ""
        }
        val textSpec = if (text.text.isNotBlank()) {
            AppDirs.ensure()
            textFile = File(AppDirs.work, "text-${System.nanoTime()}.txt").apply {
                writeText(text.text, Charsets.UTF_8)
            }
            TextSpec(
                text = text.text,
                cx = text.centerX.coerceIn(0f, 1f),
                cy = text.centerY.coerceIn(0f, 1f),
                sizePx = text.sizePx.coerceIn(18, 72),
                colorHex = text.colorHex,
                alpha = text.alpha.coerceIn(0.3f, 1f),
                startMs = 0L,
                endMs = expected,
                textFile = textFile!!.absolutePath,
            )
        } else {
            null
        }
        // Text export: one combined pass with mosaic + (optional) sticker, or
        // text alone when the user switches the other effects off.
        val combinedSticker = if (textAlongside) spec else null
        val useMosaic = spec == null || mosaicWhenSticker
        var result: FfmpegEditor.Result

        result = when {
            textSpec != null && textAlongside -> editor.run(
                EditPlan.mosaicStickerTextArgs(
                    input, rect, blockPx, width, height, combinedSticker, textSpec, fontFile,
                    expected, output.absolutePath,
                ),
                expected,
                onProgress,
            )
            textSpec != null -> editor.run(
                EditPlan.textArgs(input, textSpec, output.absolutePath, fontFile, expected),
                expected,
                onProgress,
            )
            spec != null && useMosaic -> editor.run(
                EditPlan.mosaicAndStickerArgs(
                    input, rect, blockPx, width, height, spec, expected, output.absolutePath,
                ),
                expected,
                onProgress,
            )
            spec != null -> editor.run(
                EditPlan.stickerArgs(input, spec, output.absolutePath, expected),
                expected,
                onProgress,
            )
            else -> editor.run(
                EditPlan.mosaicArgs(input, output.absolutePath, rect, blockPx, width, height),
                expected,
                onProgress,
            )
        }

        if (result.error == MOSAIC_CANCELLED) {
            output.delete()
            return MosaicResult.Failure(MOSAIC_CANCELLED)
        }

        // pixelize is unavailable: retry the mosaic chain with scale. Text and
        // sticker keep their own fallbacks so the overlay still lands.
        if (!result.ok && result.error == MOSAIC_FILTER_UNSUPPORTED) {
            result = when {
                textSpec != null -> editor.run(
                    EditPlan.textArgs(input, textSpec, output.absolutePath, fontFile, expected),
                    expected,
                    onProgress,
                )
                spec != null -> editor.run(
                    EditPlan.stickerArgs(input, spec, output.absolutePath, expected),
                    expected,
                    onProgress,
                )
                else -> editor.run(
                    EditPlan.mosaicFallbackArgs(input, output.absolutePath, rect, blockPx, width, height),
                    expected,
                    onProgress,
                )
            }
            if (result.error == MOSAIC_CANCELLED) {
                output.delete()
                return MosaicResult.Failure(MOSAIC_CANCELLED)
            }
        }

        if (!result.ok) {
            output.delete()
            return MosaicResult.Failure(result.error ?: MOSAIC_GENERIC_ERROR)
        }
        if (!outputOk()) {
            output.delete()
            return MosaicResult.Failure(MOSAIC_GENERIC_ERROR)
        }
        return MosaicResult.Success(output)
    } finally {
        stickerFile?.delete()
        textFile?.delete()
    }
}

/** First free name in [dir], deduping as `stem (1).ext`. Never overwrites. */
private fun uniqueMosaicOutput(dir: File, name: String): File {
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
