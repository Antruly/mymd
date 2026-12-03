package com.mymd.app.ui.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.ProjectStore
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import com.mymd.app.model.addClip
import com.mymd.app.model.durationMs
import com.mymd.app.model.removeClip
import com.mymd.app.model.reflowTracks
import com.mymd.app.model.updateClip
import com.mymd.app.model.videoClips
import com.mymd.app.ui.LocalAppState
import com.mymd.app.ui.LocalMediaImageLoader
import com.mymd.app.ui.Screen
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.STICKER_EMOJI
import com.mymd.app.ui.components.StickerPicker
import com.mymd.app.ui.components.TextControls
import com.mymd.app.ui.components.TextState
import com.mymd.app.ui.components.decodeSticker
import com.mymd.app.ui.components.renderEmojiBitmap
import com.mymd.app.ui.components.writeStickerPng
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * P1 multitrack editor: preview plays the video clips sequentially, the strip
 * edits their timing, text and stickers are overlaid live, and export produces
 * one ffmpeg pass that mirrors the preview. Autosaves after edits settle.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(projectId: String, repository: MediaRepository) {
    val context = LocalContext.current
    val appState = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val store = remember { ProjectStore(File(context.filesDir, "projects")) }
    val playback = remember {
        TimelinePlayback(
            ExoPlayer.Builder(context).build().apply { repeatMode = ExoPlayer.REPEAT_MODE_OFF },
        )
    }
    val exporter = remember { TimelineExporter() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var project by remember { mutableStateOf<Project?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }
    var addSheet by remember { mutableStateOf(false) }
    var stickerSheetFor by remember { mutableStateOf<String?>(null) }
    var pendingStickerClipId by remember { mutableStateOf<String?>(null) }
    var longPressClip by remember { mutableStateOf<Clip?>(null) }
    var export by remember { mutableStateOf<ExportState?>(null) }
    var exportResult by remember { mutableStateOf<TimelineExportResult?>(null) }

    suspend fun loadProject() {
        loading = true
        val loaded = withContext(Dispatchers.IO) { store.load(projectId) }
        project = loaded
        loading = false
    }

    LaunchedEffect(projectId) { loadProject() }

    val pickStickerImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pendingStickerClipId
        pendingStickerClipId = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val bitmap = decodeSticker(context, uri, 512) ?: return@withContext null
                val dir = store.assetsDir()
                if (!dir.isDirectory && !dir.mkdirs()) return@withContext null
                val file = File(dir, "sticker-${UUID.randomUUID()}.png")
                writeStickerPng(bitmap, file)?.absolutePath
            }
            if (saved == null) {
                snackbarHostState.showSnackbar("无法读取这张图片")
                return@launch
            }
            val current = project
            if (current != null) {
                if (target != null) {
                    project = current.updateClip(target) { it.copy(stickerPath = saved) }
                } else {
                    project = addStickerClip(current, saved)
                }
            }
        }
    }

    fun refreshPlayback() {
        project?.let { playback.resync(it) }
    }

    // Debounced autosave: any structural change lands within 400 ms.
    LaunchedEffect(project) {
        val snapshot = project ?: return@LaunchedEffect
        delay(400L)
        withContext(Dispatchers.IO) { runCatching { store.save(snapshot) } }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    playback.pause()
                    val snapshot = project
                    if (snapshot != null) {
                        scope.launch(Dispatchers.IO) { runCatching { store.save(snapshot) } }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            playback.release()
        }
    }

    fun startExport() {
        val current = project ?: return
        if (export?.running == true) return
        if (current.videoClips().isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar("先添加至少一个视频片段") }
            return
        }
        playback.pause()
        export = ExportState(running = true, fraction = 0f, label = "正在导出")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    exporter.export(current, onProgress = { fraction ->
                        export = ExportState(true, fraction, "正在导出")
                    })
                }.getOrElse {
                    TimelineExportResult(false, null, "导出失败，请重试")
                }
            }
            if (result.ok) {
                export = null
                exportResult = result
            } else if (result.error == "已取消") {
                export = null
            } else {
                export = ExportState(false, 0f, "", result.error ?: "导出失败，请重试")
            }
        }
    }

    val current = project
    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                EditorHeader(
                    title = current?.name ?: "多轨编辑",
                    onBack = {
                        playback.pause()
                        val snapshot = current
                        if (snapshot != null) {
                            scope.launch(Dispatchers.IO) { runCatching { store.save(snapshot) } }
                        }
                        appState.back()
                    },
                    onExport = { startExport() },
                    exportEnabled = current != null && export?.running != true,
                )
                if (loading) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("正在打开工程…", color = Palette.Muted)
                    }
                } else if (current == null) {
                    MissingProject(onCreate = {
                        scope.launch {
                            val created = withContext(Dispatchers.IO) { store.create("新工程") }
                            appState.go(Screen.ProjectEditor(created.id))
                        }
                    })
                } else {
                    TimelinePreview(
                        project = current,
                        playback = playback,
                        onPictureSize = { },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(320.dp)
                            .clip(RoundedCornerShape(18.dp)),
                    )
                    Transport(
                        playing = playback.playing,
                        playheadMs = playback.playheadMs,
                        totalMs = current.durationMs(),
                        onToggle = { playback.toggle(current) },
                    )
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        corner = 18.dp,
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
                            if (current.videoClips().isEmpty()) {
                                Text(
                                    text = "还没有工程，从一个视频开始",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Palette.Muted,
                                    modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                                )
                            }
                            TimelineStrip(
                                project = current,
                                playheadMs = playback.playheadMs,
                                selectedClipId = selectedClipId,
                                onSelect = { clip ->
                                    selectedClipId = clip?.id
                                    if (clip != null) {
                                        playback.seek(current, clip.timelineStartMs)
                                    }
                                },
                                onSeek = { playback.seek(current, it) },
                                onEditClip = { updated ->
                                    project = current.updateClip(updated.id) { updated }
                                    refreshPlayback()
                                },
                                onLongPressClip = { longPressClip = it },
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AccentFab(
                                    text = "添加",
                                    icon = Icons.Filled.Add,
                                    onClick = { addSheet = true },
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = "${formatDuration(playback.playheadMs)} / " +
                                        formatDuration(current.durationMs()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Palette.Muted,
                                )
                            }
                        }
                    }
                    val selected = current.tracks.flatMap { it.clips }
                        .firstOrNull { it.id == selectedClipId }
                    if (selected != null) {
                        ClipInspector(
                            clip = selected,
                            repository = repository,
                            onClipChange = { updated ->
                                project = current.updateClip(updated.id) { updated }.reflowTracks()
                                refreshPlayback()
                            },
                            onPickSticker = { stickerSheetFor = selected.id },
                            onDelete = {
                                project = current.removeClip(selected.id)
                                selectedClipId = null
                                refreshPlayback()
                            },
                            onDuplicate = {
                                val id = UUID.randomUUID().toString()
                                project = current.addClip(trackKindOf(selected), selected.copy(id = id)).reflowTracks()
                                selectedClipId = id
                                refreshPlayback()
                            },
                        )
                    }
                    Spacer(Modifier.height(96.dp))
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

    if (addSheet) {
        AddClipSheet(
            repository = repository,
            onDismiss = { addSheet = false },
            onAddVideo = { item ->
                addSheet = false
                val duration = item.durationMs.coerceAtLeast(500L)
                val clip = Clip(
                    id = UUID.randomUUID().toString(),
                    sourcePath = item.file.absolutePath,
                    sourceDurationMs = duration,
                    inMs = 0L,
                    outMs = duration,
                    timelineStartMs = playback.playheadMs,
                )
                project = project?.addClip(TrackKind.VIDEO, clip)?.reflowTracks()
                selectedClipId = clip.id
                refreshPlayback()
            },
            onAddPhoto = { item ->
                addSheet = false
                val clip = Clip(
                    id = UUID.randomUUID().toString(),
                    sourcePath = item.file.absolutePath,
                    sourceDurationMs = 3_000L,
                    inMs = 0L,
                    outMs = 3_000L,
                    timelineStartMs = playback.playheadMs,
                )
                project = project?.addClip(TrackKind.VIDEO, clip)?.reflowTracks()
                selectedClipId = clip.id
                refreshPlayback()
            },
            onAddText = {
                addSheet = false
                val base = project ?: return@AddClipSheet
                val clip = newTextClip(base, playback.playheadMs)
                project = base.addClip(TrackKind.TEXT, clip)
                selectedClipId = clip.id
                refreshPlayback()
            },
            onAddSticker = {
                addSheet = false
                stickerSheetFor = ""
            },
        )
    }

    val pickerTarget = stickerSheetFor
    if (pickerTarget != null) {
        val target = pickerTarget.takeIf { it.isNotBlank() }
        StickerPickerDialog(
            selected = target?.let { id ->
                project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }?.stickerPath
            },
            onDismiss = { stickerSheetFor = null },
            onPickEmoji = { emoji ->
                if (emoji == null) {
                    stickerSheetFor = null
                    return@StickerPickerDialog
                }
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        val dir = store.assetsDir()
                        if (!dir.isDirectory && !dir.mkdirs()) return@withContext null
                        val file = File(dir, "sticker-${UUID.randomUUID()}.png")
                        writeStickerPng(renderEmojiBitmap(emoji, 512), file)?.absolutePath
                    }
                    stickerSheetFor = null
                    if (saved == null) {
                        snackbarHostState.showSnackbar("无法生成贴纸")
                        return@launch
                    }
                    val currentProject = project ?: return@launch
                    if (target != null) {
                        project = currentProject.updateClip(target) { it.copy(stickerPath = saved) }
                        refreshPlayback()
                    } else {
                        project = addStickerClip(currentProject, saved)
                    }
                }
            },
            onPickImage = {
                pendingStickerClipId = target
                stickerSheetFor = null
                pickStickerImage.launch(arrayOf("image/*"))
            },
        )
    }

    longPressClip?.let { clip ->
        AlertDialog(
            onDismissRequest = { longPressClip = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("片段操作") },
            text = {
                Text(
                    clip.text?.text?.takeIf { it.isNotBlank() }
                        ?: clip.sourcePath.substringAfterLast('/')
                            .ifBlank { if (clip.stickerPath != null) "贴纸" else "片段" },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val base = project ?: return@TextButton
                    project = base.removeClip(clip.id)
                    if (selectedClipId == clip.id) selectedClipId = null
                    longPressClip = null
                    refreshPlayback()
                }) {
                    Text("删除", color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val base = project ?: return@TextButton
                    val copy = clip.copy(id = UUID.randomUUID().toString())
                    project = base.addClip(trackKindOf(clip), copy).reflowTracks()
                    selectedClipId = copy.id
                    longPressClip = null
                    refreshPlayback()
                }) {
                    Text("复制", color = Palette.Accent)
                }
            },
        )
    }

    export?.let { state ->
        ExportDialog(
            state = state,
            onCancel = { if (state.running) exporter.cancel() else export = null },
        )
    }

    exportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text(if (result.ok) "导出完成" else "导出失败") },
            text = {
                Text(
                    if (result.ok) {
                        "已保存到视频文件夹\n${result.file?.name.orEmpty()}"
                    } else {
                        result.error ?: "导出失败，请重试"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { exportResult = null }) {
                    Text("好", color = Palette.Accent)
                }
            },
        )
    }
}

@Composable
private fun EditorHeader(
    title: String,
    onBack: () -> Unit,
    onExport: () -> Unit,
    exportEnabled: Boolean,
) {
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
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        ExportPill(enabled = exportEnabled, onClick = onExport)
    }
}

@Composable
private fun ExportPill(enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(
                if (enabled) Palette.AccentBrush
                else androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Palette.SurfaceHi, Palette.SurfaceHi),
                ),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            imageVector = Icons.Filled.IosShare,
            contentDescription = null,
            tint = if (enabled) Palette.OnAccent else Palette.Muted,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = "导出",
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) Palette.OnAccent else Palette.Muted,
        )
    }
}

@Composable
private fun Transport(
    playing: Boolean,
    playheadMs: Long,
    totalMs: Long,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(50))
                .background(Palette.Accent.copy(alpha = 0.16f))
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (playing) "暂停" else "播放",
                tint = Palette.Accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = "${formatTimelineTime(playheadMs)} / ${formatTimelineTime(totalMs)}",
            style = MaterialTheme.typography.bodySmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (playing) "预览播放中" else "已暂停",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun ClipInspector(
    clip: Clip,
    repository: MediaRepository,
    onClipChange: (Clip) -> Unit,
    onPickSticker: () -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
) {
    val kind = trackKindOf(clip)
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        corner = 18.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (kind) {
                        TrackKind.TEXT -> "文字片段"
                        TrackKind.STICKER -> "贴纸片段"
                        TrackKind.AUDIO -> "音频片段"
                        TrackKind.VIDEO -> "视频片段"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDuplicate) {
                    Text("复制", color = Palette.Muted)
                }
                TextButton(onClick = onDelete) {
                    Text("删除", color = Palette.Danger)
                }
            }
            when (kind) {
                TrackKind.TEXT -> TextInspector(clip) { onClipChange(it) }
                TrackKind.STICKER -> StickerInspector(clip, onPickSticker, onClipChange)
                else -> VideoInspector(clip, repository, onClipChange)
            }
        }
    }
}

@Composable
private fun TextInspector(clip: Clip, onClipChange: (Clip) -> Unit) {
    val text = clip.text ?: TextOverlay("")
    val state = TextState(
        text = text.text,
        centerX = 0.5f + clip.transform.x,
        centerY = 0.5f + clip.transform.y,
        sizePx = text.sizePx,
        colorHex = text.colorHex,
        alpha = clip.transform.alpha,
    )
    TextControls(
        state = state,
        onStateChange = { next ->
            onClipChange(
                clip.copy(
                    text = text.copy(
                        text = next.text,
                        sizePx = next.sizePx,
                        colorHex = next.colorHex,
                    ),
                    transform = clip.transform.copy(alpha = next.alpha),
                ),
            )
        },
    )
}

@Composable
private fun StickerInspector(
    clip: Clip,
    onPickSticker: () -> Unit,
    onClipChange: (Clip) -> Unit,
) {
    Column {
        Text(
            text = clip.stickerPath?.substringAfterLast('/') ?: "还没有贴纸",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("选择贴纸", onClick = onPickSticker)
            PillButton("放大", onClick = {
                onClipChange(
                    clip.copy(
                        transform = clip.transform.copy(
                            scale = (clip.transform.scale * 1.2f).coerceAtMost(3f),
                        ),
                    ),
                )
            })
            PillButton("缩小", onClick = {
                onClipChange(
                    clip.copy(
                        transform = clip.transform.copy(
                            scale = (clip.transform.scale / 1.2f).coerceAtLeast(0.15f),
                        ),
                    ),
                )
            })
        }
    }
}

@Composable
private fun VideoInspector(clip: Clip, repository: MediaRepository, onClipChange: (Clip) -> Unit) {
    var sizeLabel by remember(clip.sourcePath) { mutableStateOf("") }
    LaunchedEffect(clip.sourcePath) {
        val path = clip.sourcePath
        if (path.isBlank()) return@LaunchedEffect
        val file = File(path)
        val pair = withContext(Dispatchers.IO) { repository.videoSize(file) }
        sizeLabel = pair?.let { (w, h) -> "$w×$h" }.orEmpty()
    }
    Column {
        Text(
            text = "${clip.sourcePath.substringAfterLast('/')}  $sizeLabel",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("变速", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            listOf(0.5f, 1f, 2f).forEach { speed ->
                TimeChip(
                    label = if (speed == 1f) "1×" else "${speed}×".replace(".0", ""),
                    active = kotlin.math.abs(clip.speed - speed) < 0.01f,
                    onClick = {
                        onClipChange(
                            clip.copy(
                                speed = speed,
                                timelineStartMs = clip.timelineStartMs,
                            ),
                        )
                    },
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${formatDuration(clip.inMs)} – ${formatDuration(clip.outMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

@Composable
private fun TimeChip(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Palette.SurfaceHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.Ink)
    }
}

@Composable
private fun MissingProject(onCreate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "还没有工程，从一个视频开始",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(14.dp))
        AccentFab(text = "新建工程", icon = Icons.Filled.Add, onClick = onCreate)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddClipSheet(
    repository: MediaRepository,
    onDismiss: () -> Unit,
    onAddVideo: (com.mymd.app.model.MediaItem) -> Unit,
    onAddPhoto: (com.mymd.app.model.MediaItem) -> Unit,
    onAddText: () -> Unit,
    onAddSticker: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    var videos by remember { mutableStateOf<List<com.mymd.app.model.MediaItem>>(emptyList()) }
    var photos by remember { mutableStateOf<List<com.mymd.app.model.MediaItem>>(emptyList()) }
    LaunchedEffect(Unit) {
        videos = repository.listVideos()
        photos = repository.listPhotos()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
        contentColor = Palette.Ink,
        scrimColor = Palette.Canvas.copy(alpha = 0.45f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
        ) {
            Text(
                text = "添加片段",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TimeChip("视频 ${videos.size}", tab == 0) { tab = 0 }
                TimeChip("照片 ${photos.size}", tab == 1) { tab = 1 }
                TimeChip("文字", false) {
                    onDismiss()
                    onAddText()
                }
                TimeChip("贴纸", false) {
                    onDismiss()
                    onAddSticker()
                }
            }
            Spacer(Modifier.height(10.dp))
            val items = if (tab == 0) videos else photos
            if (items.isEmpty()) {
                Text(
                    text = if (tab == 0) "视频库还是空的，先在首页导入视频。" else "照片库还是空的。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(items, key = { it.file.absolutePath }) { item ->
                        MediaPickerRow(
                            item = item,
                            onClick = {
                                if (tab == 0) onAddVideo(item) else onAddPhoto(item)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPickerRow(item: com.mymd.app.model.MediaItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = item.file,
            contentDescription = item.name,
            imageLoader = LocalMediaImageLoader.current,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    item.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
                    formatSize(item.sizeBytes),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

@Composable
private fun StickerPickerDialog(
    selected: String?,
    onDismiss: () -> Unit,
    onPickEmoji: (String?) -> Unit,
    onPickImage: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("选择贴纸") },
        text = {
            StickerPicker(
                selected = selected,
                onPick = onPickEmoji,
                onPickImage = onPickImage,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = Palette.Muted) }
        },
    )
}

private fun addStickerClip(project: Project, path: String): Project {
    val start = project.videoClips().firstOrNull()?.timelineStartMs ?: 0L
    val clip = Clip(
        id = UUID.randomUUID().toString(),
        sourcePath = "",
        sourceDurationMs = 0L,
        inMs = 0L,
        outMs = 3_000L,
        timelineStartMs = start,
        stickerPath = path,
        transform = Transform(),
    )
    return project.addClip(TrackKind.STICKER, clip)
}

private fun newTextClip(project: Project, startMs: Long): Clip {
    val start = startMs.coerceAtLeast(project.videoClips().firstOrNull()?.timelineStartMs ?: 0L)
    return Clip(
        id = UUID.randomUUID().toString(),
        sourcePath = "",
        sourceDurationMs = 0L,
        inMs = 0L,
        outMs = 3_000L,
        timelineStartMs = start,
        text = TextOverlay("双击编辑文字"),
    )
}

private fun trackKindOf(clip: Clip): TrackKind = when {
    clip.text != null -> TrackKind.TEXT
    clip.stickerPath != null -> TrackKind.STICKER
    else -> TrackKind.VIDEO
}
