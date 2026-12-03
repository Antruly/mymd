package com.mymd.app.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.IosShare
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.edit.MosaicRect
import com.mymd.app.model.MediaItem
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MOSAIC_CANCELLED = "已取消"
private const val MOSAIC_GENERIC_ERROR = "导出失败，请重试"
private const val MOSAIC_FILTER_UNSUPPORTED = "当前 ffmpeg 不支持该滤镜"
private const val MOSAIC_MAX_DEVIATION_MS = 1500L

private val mosaicBlocks = intArrayOf(8, 24, 48)
private val mosaicBlockLabels = listOf("小", "中", "大")

private sealed interface MosaicResult {
    data class Success(val file: File) : MosaicResult
    data class Failure(val message: String) : MosaicResult
}

/** Drag mode for the mosaic rectangle overlay. */
private enum class DragMode { MOVE, RESIZE }

/**
 * Draw a pixelated rectangle over the whole video. The rectangle lives in
 * normalised video coordinates, so the ffmpeg crop matches what is on screen.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun MosaicScreen(item: MediaItem, repository: MediaRepository) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val editor = remember { FfmpegEditor() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var rect by remember { mutableStateOf(MosaicRect(0.3f, 0.35f, 0.4f, 0.3f)) }
    var blockIndex by remember { mutableIntStateOf(1) }
    var videoSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var containerPx by remember { mutableStateOf(IntSize.Zero) }
    var export by remember { mutableStateOf<ExportState?>(null) }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(ExoMediaItem.fromUri(Uri.fromFile(item.file)))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(item) {
        videoSize = withContext(Dispatchers.IO) { repository.videoSize(item.file) }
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

    fun startExport() {
        if (export?.running == true) return
        val snapshot = rect
        val blockPx = mosaicBlocks[blockIndex]
        val fallbackWidth = containerPx.width.takeIf { it > 0 } ?: 1280
        val fallbackHeight = containerPx.height.takeIf { it > 0 } ?: 720
        export = ExportState(running = true, fraction = 0f, label = "正在导出马赛克")
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    mosaicBlocking(
                        item, repository, editor, snapshot, blockPx,
                        fallbackWidth, fallbackHeight,
                    ) { fraction ->
                        export = ExportState(true, fraction, "正在导出马赛克")
                    }
                }.getOrElse { MosaicResult.Failure(MOSAIC_GENERIC_ERROR) }
            }
            when (outcome) {
                is MosaicResult.Success -> {
                    export = null
                    launch { snackbarHostState.showSnackbar("已保存到 视频 文件夹") }
                    delay(1200L)
                    state.back()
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
                MosaicOverlay(
                    rect = rect,
                    videoSize = videoSize,
                    onRectChange = { rect = it },
                )
            }
        }
    }
    val controlCard: @Composable (Modifier) -> Unit = { modifier ->
        GlassCard(modifier = modifier, corner = 18.dp) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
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
                    onValueChange = {
                        blockIndex = it.roundToInt().coerceIn(0, mosaicBlocks.lastIndex)
                    },
                    onValueChangeFinished = { },
                    valueRange = 0f..2f,
                    steps = 1,
                )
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
                        onClick = { startExport() },
                    )
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val previewMaxWidth = (maxWidth - 32.dp).coerceAtLeast(1.dp)
                // Portrait: a 16:9 card spanning the width. Landscape: the
                // preview and controls sit side by side, capped at 60% height.
                val landscapePreviewHeight = (maxHeight * 0.6f)
                    .coerceAtMost(previewMaxWidth * 9f / 16f)

                if (landscape) {
                    Column(Modifier.fillMaxSize()) {
                        MosaicTopBar(onBack = { state.back() })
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
                        MosaicTopBar(onBack = { state.back() })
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

@Composable
private fun MosaicTopBar(onBack: () -> Unit) {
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
            text = "马赛克",
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
        )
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
                .size(frameWidth, frameHeight)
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
            Canvas(Modifier.fillMaxSize()) {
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
}

/**
 * Blocking mosaic worker; call from Dispatchers.IO. Tries pixelize first and
 * falls back to the scale-down/up chain when the build lacks the filter.
 */
private fun mosaicBlocking(
    item: MediaItem,
    repository: MediaRepository,
    editor: FfmpegEditor,
    rect: MosaicRect,
    blockPx: Int,
    fallbackWidth: Int,
    fallbackHeight: Int,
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

    val input = item.file.absolutePath
    val stem = item.name.substringBeforeLast('.', item.name)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val output = uniqueMosaicOutput(dir, "${stem}_马赛克_$stamp.mp4")
    val expected = item.durationMs.takeIf { it > 0L } ?: repository.durationMs(item.file)

    fun outputOk(): Boolean {
        if (!output.isFile || output.length() <= 0L) return false
        if (repository.videoSize(output) == null) return false
        if (expected > 0L) {
            val actual = repository.durationMs(output)
            if (actual <= 0L || abs(actual - expected) > MOSAIC_MAX_DEVIATION_MS) return false
        }
        return true
    }

    var result = editor.run(
        EditPlan.mosaicArgs(input, output.absolutePath, rect, blockPx, width, height),
        expected,
        onProgress,
    )
    if (result.error == MOSAIC_CANCELLED) {
        output.delete()
        return MosaicResult.Failure(MOSAIC_CANCELLED)
    }

    if (!result.ok && result.error == MOSAIC_FILTER_UNSUPPORTED) {
        result = editor.run(
            EditPlan.mosaicFallbackArgs(input, output.absolutePath, rect, blockPx, width, height),
            expected,
            onProgress,
        )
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
