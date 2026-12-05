package com.mymd.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as GeoRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.edit.MosaicRect
import com.mymd.app.model.MediaItem
import com.mymd.app.model.stickerSidePx
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.components.StickerCanvas
import com.mymd.app.ui.components.StickerPicker
import com.mymd.app.ui.components.StickerShapeControls
import com.mymd.app.ui.components.StickerState
import com.mymd.app.ui.components.TextControls
import com.mymd.app.ui.components.TextOverlay
import com.mymd.app.ui.components.TextState
import com.mymd.app.ui.components.decodeSticker
import com.mymd.app.ui.components.drawOverlaySelection
import com.mymd.app.ui.components.renderEmojiBitmap
import com.mymd.app.ui.editor.BODY_DRAG_SLOP_DP
import com.mymd.app.ui.editor.MIN_MOSAIC_BOX_DP
import com.mymd.app.ui.editor.OverlayHandle
import com.mymd.app.ui.editor.OverlayHit
import com.mymd.app.ui.editor.PictureRect
import com.mymd.app.ui.editor.boxCorners
import com.mymd.app.ui.editor.hitTest
import com.mymd.app.ui.editor.normalizeDegrees
import com.mymd.app.ui.editor.pictureRect
import com.mymd.app.ui.editor.resizeBox
import com.mymd.app.ui.editor.rotateAround
import com.mymd.app.ui.editor.toScreen
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private enum class PhotoTab { MOSAIC, STICKER, TEXT }

/** Text sizes are authored against this picture width and scaled on export. */
private const val TEXT_REFERENCE_WIDTH = 1080f

/** Drag mode for the mosaic rectangle overlay. */
private enum class PhotoDragMode { MOVE, RESIZE }

/** Fine / medium / coarse cell counts across the selected region. */
private val photoDivisions = intArrayOf(24, 12, 6)
private val photoDivisionLabels = listOf("小", "中", "大")

/** Holds the small bitmap used to pixelate a region without reallocating. */
private class PixelScratch {
    private var bitmap: Bitmap? = null
    private val canvas = AndroidCanvas()

    fun render(
        source: Bitmap,
        srcRect: Rect,
        dstRect: Rect,
        divisions: Int,
        target: AndroidCanvas,
        clipPath: android.graphics.Path? = null,
    ) {
        val outW = (dstRect.width() / divisions).coerceAtLeast(1)
        val outH = (dstRect.height() / divisions).coerceAtLeast(1)
        var buf = bitmap
        if (buf == null || buf.width != outW || buf.height != outH) {
            buf?.recycle()
            buf = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            bitmap = buf
        }
        canvas.setBitmap(buf)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, srcRect, Rect(0, 0, outW, outH), smooth)
        val blocky = Paint().apply { isFilterBitmap = false }
        val save = target.save()
        if (clipPath != null) target.clipPath(clipPath) else target.clipRect(dstRect)
        target.drawBitmap(buf, Rect(0, 0, outW, outH), dstRect, blocky)
        target.restoreToCount(save)
    }
}

/**
 * Photo editor: a mosaic region and/or one sticker, composited at full
 * resolution and saved as a new JPEG next to the original.
 *
 * [onExported] is an optional hand-off for callers that need to re-encrypt the
 * result (`isVideo` = false); when set it replaces the library save notice and
 * the automatic back navigation, and the caller owns the exported file.
 */
@Composable
fun PhotoEditorScreen(
    item: MediaItem,
    repository: MediaRepository,
    onExported: ((file: File, isVideo: Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scratch = remember { PixelScratch() }

    var tab by remember { mutableStateOf(PhotoTab.MOSAIC) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var rect by remember { mutableStateOf(MosaicRect(0.1f, 0.1f, 0.8f, 0.8f)) }
    var divisionIndex by remember { mutableIntStateOf(1) }
    var export by remember { mutableStateOf<ExportState?>(null) }

    var stickerEmoji by remember { mutableStateOf<String?>(null) }
    var stickerBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var stickerState by remember {
        mutableStateOf(StickerState(0.5f, 0.5f, 1f, 1f, null))
    }
    var textState by remember { mutableStateOf(TextState()) }

    val preview: ImageBitmap? = remember(bitmap) { bitmap?.asImageBitmap() }
    val stickerImage: ImageBitmap? = remember(stickerBitmap) { stickerBitmap?.asImageBitmap() }

    LaunchedEffect(item) {
        bitmap = withContext(Dispatchers.IO) { decodePreview(item.file) }
        loadFailed = bitmap == null
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val picked = withContext(Dispatchers.IO) {
                runCatching { decodeSticker(context, uri, 512) }.getOrNull()
            }
            if (picked == null) {
                snackbarHostState.showSnackbar("无法读取这张图片")
            } else {
                stickerBitmap = picked
                stickerEmoji = null
                stickerState = stickerState.copy(emoji = null)
            }
        }
    }

    fun pickEmoji(emoji: String?) {
        stickerEmoji = emoji
        stickerBitmap = emoji?.let { renderEmojiBitmap(it, 512) }
        stickerState = stickerState.copy(emoji = emoji)
    }

    fun startExport() {
        if (export?.running == true) return
        if (bitmap == null) return
        val snapshotRect = rect
        val snapshotDivisions = photoDivisions[divisionIndex]
        val snapshotSticker = stickerState
        val snapshotStickerBitmap = stickerBitmap
        val snapshotText = textState
        // Text sits on top of the other two effects, so exporting from the
        // text tab keeps whichever of them are present.
        val useMosaic = tab == PhotoTab.MOSAIC || snapshotText.text.isNotBlank()
        val includeSticker = tab == PhotoTab.STICKER || snapshotText.text.isNotBlank()
        export = ExportState(running = true, fraction = 0f, label = "正在导出")
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    exportPhoto(
                        item = item,
                        rect = snapshotRect,
                        divisions = snapshotDivisions,
                        sticker = snapshotSticker,
                        stickerBitmap = snapshotStickerBitmap.takeIf { includeSticker },
                        text = snapshotText,
                        useMosaic = useMosaic,
                        scratch = scratch,
                    ) { fraction ->
                        export = ExportState(true, fraction, "正在导出")
                    }
                }
            }
            outcome.onSuccess { file ->
                export = null
                val handOff = onExported
                if (handOff != null) {
                    handOff(file, false)
                } else {
                    snackbarHostState.showSnackbar("已保存到 照片 文件夹")
                    delay(1200L)
                    state.back()
                }
            }.onFailure {
                export = ExportState(false, 0f, "", "导出失败，请重试")
            }
        }
    }

    var displayedRect by remember { mutableStateOf(rect) }
    displayedRect = rect

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PhotoTopBar(title = "照片编辑", onBack = { state.back() })
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 4.dp, bottom = 12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        val shown = preview
                        if (shown == null) {
                            Text(
                                text = if (loadFailed) "无法打开这张照片" else "正在加载…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.Muted,
                            )
                        } else {
                            PhotoFrame(bitmap = shown, modifier = Modifier.fillMaxSize()) {
                                Image(
                                    bitmap = shown,
                                    contentDescription = item.name,
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (tab == PhotoTab.MOSAIC) {
                                    PhotoMosaicOverlay(
                                        rect = displayedRect,
                                        onRectChange = { rect = it },
                                        source = shown.asAndroidBitmap(),
                                        divisions = photoDivisions[divisionIndex],
                                        scratch = scratch,
                                    )
                                } else if (tab == PhotoTab.STICKER) {
                                    StickerCanvas(
                                        state = stickerState,
                                        bitmap = stickerImage,
                                        emoji = stickerEmoji,
                                        onStateChange = {
                                            stickerState = it.copy(emoji = stickerEmoji)
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    TextOverlay(
                                        state = textState,
                                        onStateChange = { textState = it },
                                        modifier = Modifier.fillMaxSize(),
                                        referenceWidthPx = TEXT_REFERENCE_WIDTH,
                                    )
                                }
                            }
                        }
                    }
                }

                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    corner = 18.dp,
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        PhotoTabs(selected = tab, onSelect = { tab = it })
                        Spacer(Modifier.height(10.dp))
                        if (tab == PhotoTab.MOSAIC) {
                            PhotoMosaicControls(
                                divisionIndex = divisionIndex,
                                onDivisionIndex = { divisionIndex = it },
                                onExport = { startExport() },
                            )
                        } else if (tab == PhotoTab.STICKER) {
                            PhotoStickerControls(
                                emoji = stickerEmoji,
                                hasSticker = stickerBitmap != null,
                                state = stickerState,
                                onPick = { pickEmoji(it) },
                                onPickImage = { pickImage.launch(arrayOf("image/*")) },
                                onStateChange = {
                                    stickerState = it.copy(emoji = stickerEmoji)
                                },
                                onExport = { startExport() },
                            )
                        } else {
                            PhotoTextControls(
                                state = textState,
                                onStateChange = { textState = it },
                                onExport = { startExport() },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(96.dp))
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
            onCancel = { if (!current.running) export = null },
        )
    }
}

/** Mosaic rectangle: drag to move, any corner to resize, the top handle to rotate. */
@Composable
private fun PhotoMosaicOverlay(
    rect: MosaicRect,
    onRectChange: (MosaicRect) -> Unit,
    source: Bitmap,
    divisions: Int,
    scratch: PixelScratch,
    rotationEnabled: Boolean = true,
) {
    val currentRect by rememberUpdatedState(rect)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    val density = LocalDensity.current
    val densityPx = density.density
    var selectedHandle by remember { mutableStateOf<OverlayHandle?>(null) }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(rotationEnabled) {
                val minEdgePx = MIN_MOSAIC_BOX_DP.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@awaitEachGesture
                    val picture = PictureRect(0f, 0f, w, h)
                    val start = currentRect
                    val startBox = GeoRect(
                        start.left,
                        start.top,
                        start.left + start.width,
                        start.top + start.height,
                    )
                    val hit = hitTest(
                        down.position,
                        picture,
                        startBox,
                        start.rotation,
                        densityPx,
                    )
                    val handle = (hit as? OverlayHit.Handle)?.handle
                    if (handle == OverlayHandle.ROTATION && !rotationEnabled) {
                        return@awaitEachGesture
                    }
                    val mode = when (hit) {
                        is OverlayHit.Handle -> {
                            if (hit.handle == OverlayHandle.ROTATION) {
                                PhotoMosaicDrag.ROTATE
                            } else {
                                PhotoMosaicDrag.RESIZE
                            }
                        }
                        OverlayHit.Body -> PhotoMosaicDrag.MOVE
                        OverlayHit.None -> return@awaitEachGesture
                    }
                    if (handle != null) selectedHandle = handle
                    val centerPx = toScreen(startBox.center.x, startBox.center.y, picture)
                    val startAngle = atan2(
                        (down.position.y - centerPx.y).toDouble(),
                        (down.position.x - centerPx.x).toDouble(),
                    ).toFloat()
                    val minWidthFrac = minEdgePx / w
                    val minHeightFrac = minEdgePx / h
                    var active = false
                    var pinchSeen = false
                    var pinchBase = start
                    var pinchSpan = 1f
                    var pinchAngle = 0f
                    var pinchCentroid = Offset.Zero
                    val resizeCorner = handle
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
                                pinchBase = currentRect
                                pinchSpan = span
                                pinchAngle = angle
                                pinchCentroid = centroid
                            }
                            val zoom = (span / pinchSpan).takeIf { it.isFinite() } ?: 1f
                            val baseCenter = Offset(
                                (pinchBase.left + pinchBase.width / 2f) * w,
                                (pinchBase.top + pinchBase.height / 2f) * h,
                            )
                            val center = baseCenter + (centroid - pinchCentroid)
                            val width = (pinchBase.width * zoom)
                                .coerceIn(minWidthFrac, 1f)
                            val height = (pinchBase.height * zoom)
                                .coerceIn(minHeightFrac, 1f)
                            val left = (center.x / w - width / 2f)
                                .coerceIn(0f, 1f - width)
                            val top = (center.y / h - height / 2f)
                                .coerceIn(0f, 1f - height)
                            val rotation = if (rotationEnabled) {
                                normalizeDegrees(
                                    pinchBase.rotation + Math.toDegrees(
                                        (angle - pinchAngle).toDouble(),
                                    ).toFloat(),
                                )
                            } else {
                                0f
                            }
                            currentOnRectChange(
                                pinchBase.copy(
                                    left = left,
                                    top = top,
                                    width = width,
                                    height = height,
                                    rotation = rotation,
                                ),
                            )
                            event.changes.forEach { if (it.pressed) it.consume() }
                            continue
                        }
                        if (pinchSeen) break
                        val point = pressed.first().position
                        val travelled = hypot(
                            (point.x - down.position.x).toDouble(),
                            (point.y - down.position.y).toDouble(),
                        ).toFloat()
                        if (!active) {
                            if (handle != null && travelled <= 1f) continue
                            if (handle == null && travelled <= BODY_DRAG_SLOP_DP * densityPx) {
                                continue
                            }
                            active = true
                        }
                        val next = when (mode) {
                            PhotoMosaicDrag.MOVE -> {
                                val dx = (point.x - down.position.x) / w
                                val dy = (point.y - down.position.y) / h
                                start.copy(
                                    left = (start.left + dx).coerceIn(0f, 1f - start.width),
                                    top = (start.top + dy).coerceIn(0f, 1f - start.height),
                                )
                            }
                            PhotoMosaicDrag.RESIZE -> {
                                val corner = resizeCorner ?: OverlayHandle.BOTTOM_RIGHT
                                val result = resizeBox(
                                    rect = picture,
                                    box = startBox,
                                    rotationDeg = start.rotation,
                                    corner = corner,
                                    pointer = point,
                                    minWidthPx = minEdgePx,
                                    minHeightPx = minEdgePx,
                                )
                                val width = result.width.coerceIn(minWidthFrac, 1f)
                                val height = result.height.coerceIn(minHeightFrac, 1f)
                                start.copy(
                                    left = result.left.coerceIn(0f, 1f - width),
                                    top = result.top.coerceIn(0f, 1f - height),
                                    width = width,
                                    height = height,
                                )
                            }
                            PhotoMosaicDrag.ROTATE -> {
                                if (!rotationEnabled) {
                                    start
                                } else {
                                    val angle = atan2(
                                        (point.y - centerPx.y).toDouble(),
                                        (point.x - centerPx.x).toDouble(),
                                    ).toFloat()
                                    start.copy(
                                        rotation = normalizeDegrees(
                                            start.rotation + Math.toDegrees(
                                                (angle - startAngle).toDouble(),
                                            ).toFloat(),
                                        ),
                                    )
                                }
                            }
                        }
                        currentOnRectChange(next)
                        event.changes.forEach { if (it.pressed) it.consume() }
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val box = GeoRect(
            rect.left.coerceIn(0f, 1f),
            rect.top.coerceIn(0f, 1f),
            (rect.left + rect.width).coerceIn(0f, 1f),
            (rect.top + rect.height).coerceIn(0f, 1f),
        )
        if (box.width <= 0f || box.height <= 0f) return@Canvas
        val picture = PictureRect(0f, 0f, w, h)
        val corners = mosaicCorners(rect, w, h)

        // Live pixelation clipped to the rotated box. The source is sampled
        // over the box's axis-aligned bounds so the pixel grid stays aligned
        // with the picture, then masked by the rotated region.
        if (source.width > 1 && source.height > 1) {
            val bounds = boundsPx(corners)
            val srcRect = Rect(
                (bounds.left / w * source.width).roundToInt().coerceIn(0, source.width - 1),
                (bounds.top / h * source.height).roundToInt().coerceIn(0, source.height - 1),
                (bounds.right / w * source.width).roundToInt().coerceIn(1, source.width),
                (bounds.bottom / h * source.height).roundToInt().coerceIn(1, source.height),
            )
            if (srcRect.width() > 1 && srcRect.height() > 1) {
                val dstRect = Rect(
                    bounds.left.roundToInt(),
                    bounds.top.roundToInt(),
                    bounds.right.roundToInt(),
                    bounds.bottom.roundToInt(),
                )
                scratch.render(
                    source = source,
                    srcRect = srcRect,
                    dstRect = dstRect,
                    divisions = divisions,
                    target = drawContext.canvas.nativeCanvas,
                    clipPath = rotatedPath(corners),
                )
            }
        }

        // Dim everything except the selection.
        val dim = Color.Black.copy(alpha = 0.42f)
        val hole = Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRect(GeoRect(0f, 0f, w, h))
            moveTo(corners[0].x, corners[0].y)
            lineTo(corners[1].x, corners[1].y)
            lineTo(corners[2].x, corners[2].y)
            lineTo(corners[3].x, corners[3].y)
            close()
        }
        drawPath(hole, dim)

        drawOverlaySelection(
            picture = picture,
            box = box,
            rotationDeg = rect.rotation,
            accent = Palette.Accent,
            densityPx = densityPx,
            selectedHandle = selectedHandle,
            showRotation = rotationEnabled,
        )
    }
}

private enum class PhotoMosaicDrag { MOVE, RESIZE, ROTATE }

/** Corners of [rect] in a [width] x [height] canvas, after rotation. */
private fun mosaicCorners(rect: MosaicRect, width: Float, height: Float): List<Offset> {
    val left = rect.left.coerceIn(0f, 1f) * width
    val top = rect.top.coerceIn(0f, 1f) * height
    val right = (rect.left + rect.width).coerceIn(0f, 1f) * width
    val bottom = (rect.top + rect.height).coerceIn(0f, 1f) * height
    val center = Offset((left + right) / 2f, (top + bottom) / 2f)
    return listOf(
        Offset(left, top),
        Offset(right, top),
        Offset(right, bottom),
        Offset(left, bottom),
    ).map { rotateAround(it, center, rect.rotation) }
}

/** Axis-aligned bounds of [corners]. */
private fun boundsPx(corners: List<Offset>): GeoRect = GeoRect(
    corners.minOf { it.x },
    corners.minOf { it.y },
    corners.maxOf { it.x },
    corners.maxOf { it.y },
)

/** Android clip path through [corners]. */
private fun rotatedPath(corners: List<Offset>): android.graphics.Path =
    android.graphics.Path().apply {
        moveTo(corners[0].x, corners[0].y)
        lineTo(corners[1].x, corners[1].y)
        lineTo(corners[2].x, corners[2].y)
        lineTo(corners[3].x, corners[3].y)
        close()
    }

/** Places an aspect-fit picture frame inside its parent. */
@Composable
private fun PhotoFrame(
    bitmap: ImageBitmap,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val aspect = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height else 1f
        val picture = pictureRect(
            Size(maxWidth.value, maxHeight.value),
            aspect,
        )
        Box(
            modifier = Modifier
                .offset(picture.left.dp, picture.top.dp)
                .size(picture.width.dp, picture.height.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun PhotoTopBar(title: String, onBack: () -> Unit) {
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
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
    }
}

@Composable
private fun PhotoTabs(selected: PhotoTab, onSelect: (PhotoTab) -> Unit) {
    val shape = Radii.controlShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ControlHeight.md)
            .clip(shape)
            .background(Palette.SurfaceHi.copy(alpha = 0.6f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        PhotoTab.entries.forEach { tab ->
            val active = tab == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) Palette.Accent else Color.Transparent)
                    .clickable { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (tab) {
                        PhotoTab.MOSAIC -> "马赛克"
                        PhotoTab.STICKER -> "贴纸"
                        PhotoTab.TEXT -> "文字"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) Palette.OnAccent else Palette.Muted,
                )
            }
        }
    }
}

@Composable
private fun PhotoMosaicControls(
    divisionIndex: Int,
    onDivisionIndex: (Int) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            photoDivisionLabels.forEachIndexed { index, label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (index == divisionIndex) Palette.Accent else Palette.Muted,
                )
            }
        }
        GlassSlider(
            value = divisionIndex.toFloat(),
            onValueChange = { onDivisionIndex(it.roundToInt().coerceIn(0, photoDivisions.lastIndex)) },
            onValueChangeFinished = { },
            valueRange = 0f..2f,
            steps = 1,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "拖动画框，右下角调整大小",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            AccentFab(text = "导出", icon = Icons.Filled.IosShare, onClick = onExport)
        }
    }
}

@Composable
private fun PhotoStickerControls(
    emoji: String?,
    hasSticker: Boolean,
    state: StickerState,
    onPick: (String?) -> Unit,
    onPickImage: () -> Unit,
    onStateChange: (StickerState) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        StickerPicker(
            selected = emoji ?: if (hasSticker) "image" else null,
            onPick = onPick,
            onPickImage = onPickImage,
        )
        Spacer(Modifier.height(6.dp))
        if (hasSticker) {
            StickerShapeControls(
                scale = state.scale,
                alpha = state.alpha,
                onScaleChange = { onStateChange(state.copy(scale = it)) },
                onAlphaChange = { onStateChange(state.copy(alpha = it)) },
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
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

/** Text tab controls for photos; the overlay itself is dragged on the image. */
@Composable
private fun PhotoTextControls(
    state: TextState,
    onStateChange: (TextState) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        TextControls(state = state, onStateChange = onStateChange)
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

/** Preview decode: max side 2048 px, EXIF rotation applied. */
private fun decodePreview(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    return applyExifRotation(file, decoded)
}

/** Full-resolution decode for export; > 40 MP is halved once (SPEC §5.7). */
private fun decodeFull(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val megapixels = bounds.outWidth.toLong() * bounds.outHeight / 1_000_000L
    val options = BitmapFactory.Options().apply { inSampleSize = if (megapixels > 40) 2 else 1 }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    return applyExifRotation(file, decoded)
}

/** android.media.ExifInterface (API 24+) keeps phone photos upright. */
private fun applyExifRotation(file: File, bitmap: Bitmap): Bitmap {
    val rotation = runCatching {
        val exif = android.media.ExifInterface(file.absolutePath)
        when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    }.getOrDefault(0f)
    if (rotation == 0f) return bitmap
    val matrix = android.graphics.Matrix().apply { postRotate(rotation) }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

/** Blocking export; call from Dispatchers.IO. Never overwrites the original. */
private fun exportPhoto(
    item: MediaItem,
    rect: MosaicRect,
    divisions: Int,
    sticker: StickerState,
    stickerBitmap: Bitmap?,
    text: TextState,
    useMosaic: Boolean,
    scratch: PixelScratch,
    onProgress: (Float) -> Unit,
): File {
    onProgress(0.2f)
    val decoded = decodeFull(item.file) ?: error("decode failed")
    val out = decoded.copy(Bitmap.Config.ARGB_8888, true) ?: error("copy failed")
    decoded.recycle()
    val canvas = AndroidCanvas(out)

    if (useMosaic) {
        val corners = mosaicCorners(rect, out.width.toFloat(), out.height.toFloat())
        val bounds = boundsPx(corners)
        val srcRect = Rect(
            bounds.left.roundToInt().coerceIn(0, out.width - 1),
            bounds.top.roundToInt().coerceIn(0, out.height - 1),
            bounds.right.roundToInt().coerceIn(1, out.width),
            bounds.bottom.roundToInt().coerceIn(1, out.height),
        )
        val dstRect = Rect(
            bounds.left.roundToInt(),
            bounds.top.roundToInt(),
            bounds.right.roundToInt(),
            bounds.bottom.roundToInt(),
        )
        if (srcRect.width() > 1 && srcRect.height() > 1) {
            scratch.render(
                source = out,
                srcRect = srcRect,
                dstRect = dstRect,
                divisions = divisions,
                target = canvas,
                clipPath = rotatedPath(corners),
            )
        }
    }
    onProgress(0.6f)

    if (stickerBitmap != null) {
        val side = stickerSidePx(out.width.toFloat(), sticker.scale).roundToInt().coerceAtLeast(1)
        val cx = sticker.centerX.coerceIn(0f, 1f) * out.width
        val cy = sticker.centerY.coerceIn(0f, 1f) * out.height
        val dst = Rect(
            (cx - side / 2f).roundToInt(),
            (cy - side / 2f).roundToInt(),
            (cx + side / 2f).roundToInt(),
            (cy + side / 2f).roundToInt(),
        )
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            alpha = (sticker.alpha.coerceIn(0.3f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        }
        val save = canvas.save()
        if (sticker.rotation != 0f) canvas.rotate(sticker.rotation, cx, cy)
        canvas.drawBitmap(stickerBitmap, null, dst, paint)
        canvas.restoreToCount(save)
    }
    onProgress(0.8f)

    if (text.text.isNotBlank()) {
        drawText(canvas, text, out.width, out.height)
    }
    onProgress(0.9f)

    val dir = AppDirs.photos
    if (!dir.isDirectory && !dir.mkdirs()) error("cannot create photos dir")
    val stem = item.name.substringBeforeLast('.', item.name)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val target = uniqueTarget(dir, "${stem}_编辑_$stamp.jpg")
    target.outputStream().use { stream ->
        if (!out.compress(Bitmap.CompressFormat.JPEG, 92, stream)) error("write failed")
    }
    out.recycle()
    onProgress(1f)
    return target
}

/** Draws the text overlay on the full-resolution bitmap (SPEC §5.7). */
private fun drawText(canvas: AndroidCanvas, text: TextState, width: Int, height: Int) {
    // The exporter scales by picture width, exactly like the preview and the
    // video `drawtext` path (issue #35).
    val scale = width / TEXT_REFERENCE_WIDTH
    val size = (text.sizePx * scale).coerceAtLeast(1f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textSize = size
        textAlign = Paint.Align.CENTER
        color = android.graphics.Color.parseColor(
            text.colorHex.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) } ?: "#FFFFFF",
        )
        alpha = (text.alpha.coerceIn(0.3f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        setShadowLayer(
            (size * 0.08f).coerceAtLeast(1f),
            2f * scale,
            2f * scale,
            android.graphics.Color.argb(115, 0, 0, 0),
        )
    }
    val cx = text.centerX.coerceIn(0f, 1f) * width
    val cy = text.centerY.coerceIn(0f, 1f) * height
    val metrics = paint.fontMetrics
    val baseline = cy - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(text.text, cx, baseline, paint)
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
