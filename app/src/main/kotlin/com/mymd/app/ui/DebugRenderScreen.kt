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
import androidx.compose.foundation.layout.heightIn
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
import com.mymd.app.data.ProjectStore
import com.mymd.app.data.AppDirs
import com.mymd.app.debug.PerfLog
import com.mymd.app.debug.StressProjectFactory
import com.mymd.app.edit.ExportSettings
import com.mymd.app.model.Clip
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import com.mymd.app.render.ConsistencyCheck
import com.mymd.app.render.FrameClock
import com.mymd.app.render.GlCompositor
import com.mymd.app.render.GlLayer
import com.mymd.app.render.GlMatrix
import com.mymd.app.render.RenderTimeline
import com.mymd.app.render.TrackDecoder
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.editor.PreviewBackend
import com.mymd.app.ui.editor.PreviewBackendPrefs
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
    THREE("三轨"),
    SINGLE("单路视频"),
    PIP("双路视频(PIP)"),
    ;

    val isVideo: Boolean get() = this == SINGLE || this == PIP
}

/** Names of the three layers drawn in [RenderMode.THREE], bottom to top. */
private val LayerNames = listOf("渐变", "棋盘", "照片")

/** Per-layer transform edited by the 三轨 sliders. */
private data class TriLayerParams(
    val scale: Float,
    val x: Float,
    val y: Float,
    val rotation: Float,
    val alpha: Float,
    val z: Int,
)

private fun defaultTriLayers(): List<TriLayerParams> = listOf(
    TriLayerParams(scale = 1f, x = 0f, y = 0f, rotation = 0f, alpha = 1f, z = 0),
    TriLayerParams(scale = 0.6f, x = -0.1f, y = 0.05f, rotation = 20f, alpha = 0.5f, z = 1),
    TriLayerParams(scale = 0.35f, x = 0.35f, y = -0.25f, rotation = -8f, alpha = 1f, z = 2),
)

/**
 * Hidden hardware test for the GL compositor (issues #8 and #9). Reachable only
 * through 设置 → 版本 seven taps.
 *
 * 贴图 draws two uploaded bitmaps. 三轨 draws a gradient, a checkerboard at
 * 50 % alpha and a photo as three independent layers with per-layer transform
 * sliders, to check z ordering and halo-free blending. 单路视频 and
 * 双路视频(PIP) decode real video frames through [TrackDecoder] into OES
 * textures and present them with [GlCompositor], driven by [FrameClock] at
 * display refresh. This screen also hosts the `预览后端：GL / ExoPlayer` switch
 * for the multitrack editor preview (issue #12a); GL is the default.
 */
@Composable
fun DebugRenderScreen() {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { MediaRepository(context) }
    val projectStore = remember { ProjectStore(File(context.filesDir, "projects")) }

    var mode by remember { mutableStateOf(RenderMode.TEXTURES) }
    var rotationDeg by remember { mutableIntStateOf(90) }
    var alpha by remember { mutableStateOf(0.85f) }
    var triLayers by remember { mutableStateOf(defaultTriLayers()) }
    var triTrack by remember { mutableIntStateOf(1) }
    var triCount by remember { mutableIntStateOf(3) }
    val triCurrent = triLayers[triTrack]
    fun updateTri(change: (TriLayerParams) -> TriLayerParams) {
        triLayers = triLayers.mapIndexed { i, p -> if (i == triTrack) change(p) else p }
    }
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
    var previewBackend by remember { mutableStateOf(PreviewBackendPrefs.read(context)) }
    var testProjects by remember { mutableStateOf<List<Project>>(emptyList()) }
    var selectedTestProjectId by remember { mutableStateOf<String?>(null) }
    var consistencyRunning by remember { mutableStateOf(false) }
    var consistencyText by remember { mutableStateOf("") }
    // 30-minute fixture (issue #22b): 60 copies of a 30 s source plus text and
    // sticker overlays. Recreatable here without adb.
    var stressRunning by remember { mutableStateOf(false) }
    var stressText by remember { mutableStateOf("") }
    // Local performance log (issue #23b §4): the last 20 entries and a copy
    // action. File lives in filesDir and is never uploaded.
    var showDiagnostics by remember { mutableStateOf(false) }
    var perfEntries by remember { mutableStateOf<List<com.mymd.app.debug.PerfEntry>>(emptyList()) }
    val clipboardManager = remember {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    }

    LaunchedEffect(Unit) {
        library = withContext(Dispatchers.IO) {
            runCatching { repository.listVideos() }.getOrDefault(emptyList())
        }
        testProjects = withContext(Dispatchers.IO) {
            runCatching { projectStore.list() }.getOrDefault(emptyList())
        }
        selectedTestProjectId = testProjects.firstOrNull()?.id
    }

    fun runConsistency(project: Project) {
        if (consistencyRunning) return
        consistencyRunning = true
        consistencyText = "正在导出测试片段…"
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                ConsistencyCheck.run(project, project.exportSettings) { text ->
                    scope.launch(Dispatchers.Main.immediate) { consistencyText = text }
                }
            }
            consistencyText = report.summary() +
                if (report.passed) " · 通过" else " · 未达标（≥0.98）"
            consistencyRunning = false
        }
    }

    /**
     * Recreates `长片压测` from the project-local 1080p source when the adb
     * fixture is present, otherwise from the first imported video. The source
     * duration decides the timeline length, so a 30 s clip gives 30 minutes.
     */
    fun createStressProject() {
        if (stressRunning) return
        stressRunning = true
        stressText = "正在生成…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val local = File(
                        projectStore.projectDir(StressProjectFactory.PROJECT_ID),
                        "media/" + StressProjectFactory.SOURCE_FILE_NAME,
                    )
                    val source = local.takeIf { it.isFile }
                        ?: AppDirs.videos.listFiles().orEmpty()
                            .filter { it.isFile && it.length() > 0L }
                            .filter { file ->
                                file.extension.lowercase(Locale.US) in
                                    setOf("mp4", "mov", "mkv", "webm", "m4v")
                            }
                            .maxByOrNull { repository.durationMs(it) }
                    if (source == null || !source.isFile) {
                        error("请先导入一个视频")
                    }
                    val duration = repository.durationMs(source)
                    if (duration <= 0L) error("无法读取视频时长")
                    StressProjectFactory.create(
                        store = projectStore,
                        sourcePath = source.absolutePath,
                        sourceDurationMs = duration,
                    )
                }
            }
            stressRunning = false
            result.onSuccess { created ->
                stressText = "已生成 ${created.name} · ${created.tracks.sumOf { it.clips.size }} 个片段"
                state.go(com.mymd.app.ui.Screen.ProjectEditor(created.id))
            }.onFailure { error ->
                stressText = error.message ?: "生成失败"
            }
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "预览后端",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            PreviewBackend.entries.forEach { backend ->
                ModeChip(
                    label = backend.label,
                    selected = previewBackend == backend,
                    onClick = {
                        previewBackend = backend
                        PreviewBackendPrefs.write(context, backend)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            text = "编辑器预览的取帧方式；改完回到编辑器生效。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
        )

        // Preview-vs-export consistency (EDITOR-SPEC §13.3, issue #12b): exports
        // a project, then compares three frames against the preview compositor.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "一致性测试",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            if (testProjects.isEmpty()) {
                Text(
                    text = "暂无工程",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            } else {
                testProjects.take(3).forEach { project ->
                    ModeChip(
                        label = project.name,
                        selected = selectedTestProjectId == project.id,
                        onClick = { selectedTestProjectId = project.id },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            ActionChip(
                label = if (consistencyRunning) "检查中…" else "运行",
                enabled = !consistencyRunning && testProjects.isNotEmpty(),
                onClick = {
                    val project = testProjects.firstOrNull {
                        it.id == selectedTestProjectId
                    } ?: return@ActionChip
                    runConsistency(project)
                },
            )
        }
        if (consistencyText.isNotBlank()) {
            Text(
                text = consistencyText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
            )
        }

        // 30-minute stress fixture (issue #22b). Deterministic JSON layout:
        // `scripts/make_stress_project.sh` writes the same file over adb.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "长片压测",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            ActionChip(
                label = if (stressRunning) "生成中…" else "生成长片压测工程",
                enabled = !stressRunning,
                onClick = { createStressProject() },
            )
        }
        if (stressText.isNotBlank()) {
            Text(
                text = stressText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
            )
        }

        // 诊断信息 (issue #23b): last 20 perf samples, expandable with a copy.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "诊断信息",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            ActionChip(
                label = if (showDiagnostics) "收起" else "查看",
                enabled = true,
                onClick = {
                    showDiagnostics = !showDiagnostics
                    if (showDiagnostics) {
                        scope.launch {
                            perfEntries = withContext(Dispatchers.IO) {
                                PerfLog.forContext(context).tail(20)
                            }
                        }
                    }
                },
            )
            ActionChip(
                label = "复制",
                enabled = perfEntries.isNotEmpty(),
                onClick = {
                    val text = perfEntries.joinToString("\n") { entry ->
                        formatPerfEntry(entry)
                    }
                    clipboardManager.setPrimaryClip(
                        android.content.ClipData.newPlainText("perf.log", text),
                    )
                    status = "已复制 ${perfEntries.size} 条诊断信息"
                },
            )
        }
        if (showDiagnostics) {
            Text(
                text = if (perfEntries.isEmpty()) {
                    "还没有性能记录，打开编辑器或导出一次后再来看。"
                } else {
                    perfEntries.joinToString("\n") { formatPerfEntry(it) }
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Ink.copy(alpha = 0.8f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .heightIn(max = 220.dp),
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
                v.triLayers = triLayers
                v.triCount = triCount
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
            } else if (mode == RenderMode.THREE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "显示轨道数",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "$triCount",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = Palette.Ink,
                    )
                }
                GlassSlider(
                    value = triCount.toFloat(),
                    onValueChange = { triCount = it.toInt().coerceIn(1, LayerNames.size) },
                    onValueChangeFinished = {},
                    valueRange = 1f..LayerNames.size.toFloat(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LayerNames.forEachIndexed { index, name ->
                        ModeChip(
                            label = name,
                            selected = triTrack == index,
                            onClick = { triTrack = index },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                SliderRow(label = "图层 z", valueText = "${triCurrent.z}") {
                    GlassSlider(
                        value = triCurrent.z.toFloat(),
                        onValueChange = { v -> updateTri { it.copy(z = v.toInt()) } },
                        onValueChangeFinished = {},
                        valueRange = 0f..(LayerNames.size - 1).toFloat(),
                    )
                }
                SliderRow(
                    label = "缩放",
                    valueText = String.format(Locale.US, "%.2f", triCurrent.scale),
                ) {
                    GlassSlider(
                        value = triCurrent.scale,
                        onValueChange = { v -> updateTri { it.copy(scale = v) } },
                        onValueChangeFinished = {},
                        valueRange = 0.2f..1.2f,
                    )
                }
                SliderRow(
                    label = "X",
                    valueText = String.format(Locale.US, "%+.2f", triCurrent.x),
                ) {
                    GlassSlider(
                        value = triCurrent.x,
                        onValueChange = { v -> updateTri { it.copy(x = v) } },
                        onValueChangeFinished = {},
                        valueRange = -0.5f..0.5f,
                    )
                }
                SliderRow(
                    label = "Y",
                    valueText = String.format(Locale.US, "%+.2f", triCurrent.y),
                ) {
                    GlassSlider(
                        value = triCurrent.y,
                        onValueChange = { v -> updateTri { it.copy(y = v) } },
                        onValueChangeFinished = {},
                        valueRange = -0.5f..0.5f,
                    )
                }
                SliderRow(
                    label = "旋转",
                    valueText = String.format(Locale.US, "%.0f°", triCurrent.rotation),
                ) {
                    GlassSlider(
                        value = triCurrent.rotation,
                        onValueChange = { v -> updateTri { it.copy(rotation = v) } },
                        onValueChangeFinished = {},
                        valueRange = -180f..180f,
                    )
                }
                SliderRow(
                    label = "透明度",
                    valueText = String.format(Locale.US, "%.0f%%", triCurrent.alpha * 100f),
                ) {
                    GlassSlider(
                        value = triCurrent.alpha,
                        onValueChange = { v -> updateTri { it.copy(alpha = v) } },
                        onValueChangeFinished = {},
                        valueRange = 0f..1f,
                    )
                }
                Text(
                    text = "渐变 / 棋盘 / 照片各为一层：调整 z 验证叠放顺序，" +
                        "透明度 50% 不应出现暗边。",
                    style = MaterialTheme.typography.bodySmall,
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
private fun SliderRow(
    label: String,
    valueText: String,
    content: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Muted,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
        )
    }
    content()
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

/** One diagnostics line: `时间 · 工程 · 后端 · fps · 掉帧 · 导出 · 内存`. */
private fun formatPerfEntry(entry: com.mymd.app.debug.PerfEntry): String {
    val time = java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        .format(java.util.Date(entry.ts))
    val export = if (entry.exportMs > 0L) {
        "${entry.exportEncoder} ${entry.exportMs} ms"
    } else {
        "—"
    }
    return "$time · ${entry.project} · ${entry.previewBackend} · " +
        "${entry.fpsAvg} fps · 掉帧 ${entry.droppedFrames} · $export · ${entry.memoryMb} MB"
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
            if (field == value) return
            field = value
            clock.requestFrame()
        }

    /** 三轨 mode: per-layer transform, drawn in z order by the compositor. */
    var triLayers: List<TriLayerParams> = defaultTriLayers()
        set(value) {
            field = value
            clock.requestFrame()
        }

    /** How many of the three texture layers are visible (1..3). */
    var triCount: Int = 3
        set(value) {
            val count = value.coerceIn(1, LayerNames.size)
            if (field == count) return
            field = count
            clock.requestFrame()
        }

    /** Decoding mode; changing it tears the video pipeline down and rebuilds. */
    var mode: RenderMode = RenderMode.TEXTURES
        set(value) {
            if (field == value) return
            field = value
            pipelineKey = null
            // The content projection depends on the mode (surface aspect vs a
            // letterboxed project frame); re-apply it now, not on next resize.
            val holderFrame = holder.surfaceFrame
            val frameWidth = if (holderFrame.width() > 0) holderFrame.width() else width
            val frameHeight = if (holderFrame.height() > 0) holderFrame.height() else height
            compositor?.let { c ->
                if (value == RenderMode.TEXTURES || value == RenderMode.THREE) {
                    c.setContentSize(0, 0)
                } else {
                    c.setContentSize(TEST_PROJECT_WIDTH, TEST_PROJECT_HEIGHT)
                }
                c.start(frameWidth, frameHeight)
            }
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
    // A photo-like texture with soft alpha edges, so alpha 0.5 shows any halo.
    private val photo: Bitmap = makePhotoBitmap(720, 480)

    private var compositor: GlCompositor? = null
    private var gradientTexture = 0
    private var checkerTexture = 0
    private var placeholderTexture = 0
    private var photoTexture = 0

    private var timelineDurationMs = 0L
    private var pipelineKey: String? = null
    private var videoTracks: List<VideoTrack> = emptyList()
    private var overflowTracks: List<OverflowTrack> = emptyList()
    private var lastFailure: String? = null

    private val clock = FrameClock(
        durationMs = {
            if (mode == RenderMode.TEXTURES || mode == RenderMode.THREE) {
                TEXTURE_CLOCK_MS
            } else {
                timelineDurationMs
            }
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
        photoTexture = c.upload(photo)
        pipelineKey = null
        animating = true
        fpsWindowStartNs = 0L
        frameCount = 0
        // surfaceDestroyed pauses the clock; resume whatever the UI shows as
        // playing, otherwise the harness stays black after backgrounding.
        if (playing) clock.play() else clock.pause()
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
        photoTexture = 0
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
        val c = compositor ?: return
        // 贴图 and 三轨 draw in the surface's own aspect; video modes keep the
        // 16:9-ish decoded aspect letterboxed inside the surface.
        if (mode == RenderMode.TEXTURES || mode == RenderMode.THREE) {
            c.setContentSize(0, 0)
        } else {
            c.setContentSize(TEST_PROJECT_WIDTH, TEST_PROJECT_HEIGHT)
        }
        c.start(width, height)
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
            val drawn = when (mode) {
                RenderMode.TEXTURES -> drawTextures(c, frameTimeNanos)
                RenderMode.THREE -> drawThreeLayers(c, frameTimeNanos)
                else -> drawVideo(c, frameTimeNanos)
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
        RenderMode.TEXTURES, RenderMode.THREE -> emptyList()
    }

    private fun ensurePipeline() {
        if (mode == RenderMode.TEXTURES || mode == RenderMode.THREE) {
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
        // Letterbox within the surface happens in the compositor; layers are
        // authored against the project frame.
        val frameWidth = TEST_PROJECT_WIDTH
        val frameHeight = TEST_PROJECT_HEIGHT
        val nowMs = frameTimeNanos / 1_000_000L
        val timelineMs = clock.positionMs
        val layers = ArrayList<GlLayer>(videoTracks.size + overflowTracks.size)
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
            layers += GlLayer(
                textureId = video.external.handle,
                matrix = matrix,
                alpha = 1f,
                // In PIP the second track is an inset drawn over the first, so
                // it needs the higher z; in SINGLE there is only one layer.
                z = if (mode == RenderMode.PIP) index else 0,
                external = true,
                texMatrix = texMatrix.copyOf(),
            )
        }

        overflowTracks.forEach { overflow ->
            val slice = RenderTimeline.sliceAt(overflow.track, overflow.map, timelineMs)
            if (slice == null || placeholderTexture <= 0) return@forEach
            val widthPx = frameWidth * PLACEHOLDER_SCALE
            val heightPx = widthPx * placeholder.height / placeholder.width
            layers += GlLayer(
                textureId = placeholderTexture,
                matrix = GlMatrix.pixelMatrix(frameWidth, frameHeight, widthPx, heightPx, 0f),
                alpha = 0.9f,
                z = -1,
            )
        }

        if (layers.isEmpty()) return false
        c.drawFrame(layers, nowMs)
        reportStats(nowMs)
        return true
    }

    /**
     * 三轨 mode: gradient, checkerboard and photo as three independent layers.
     * Each layer carries its own transform and alpha, and the compositor sorts
     * by z, so dragging the z slider reorders them live. Alpha 0.5 on the
     * checkerboard must show the gradient through it with no dark halo.
     */
    private fun drawThreeLayers(c: GlCompositor, frameTimeNanos: Long): Boolean {
        if (gradientTexture == 0 || checkerTexture == 0 || photoTexture == 0) return false
        val frameWidth = width.coerceAtLeast(1)
        val frameHeight = height.coerceAtLeast(1)
        val textures = intArrayOf(gradientTexture, checkerTexture, photoTexture)
        val bitmaps = arrayOf(gradient, checker, photo)
        val layers = ArrayList<GlLayer>(triCount)
        for (index in 0 until triCount) {
            val params = triLayers.getOrNull(index) ?: continue
            // The three textures have different sizes; scale them to a common
            // nominal box so each layer's own scale reads clearly.
            val boxWidth = frameWidth * THREE_BASE_FRACTION
            val boxHeight = boxWidth * bitmaps[index].height / bitmaps[index].width
            val scaledWidth = boxWidth * params.scale
            val scaledHeight = boxHeight * params.scale
            val matrix = GlMatrix.multiply(
                translation(params.x, params.y),
                GlMatrix.pixelMatrix(
                    frameWidth = frameWidth,
                    frameHeight = frameHeight,
                    widthPx = scaledWidth,
                    heightPx = scaledHeight,
                    rotationDeg = params.rotation,
                ),
            )
            layers += GlLayer(
                textureId = textures[index],
                matrix = matrix,
                alpha = params.alpha.coerceIn(0f, 1f),
                z = params.z,
            )
        }
        c.drawFrame(layers, frameTimeNanos / 1_000_000L)
        reportStats(frameTimeNanos / 1_000_000L)
        return true
    }

    private fun drawTextures(c: GlCompositor, frameTimeNanos: Long): Boolean {
        if (gradientTexture == 0 || checkerTexture == 0) return false
        val frameWidth = width.coerceAtLeast(1)
        val frameHeight = height.coerceAtLeast(1)
        val background = GlLayer(
            textureId = gradientTexture,
            matrix = GlMatrix.fitMatrix(
                gradient.width, gradient.height, frameWidth, frameHeight,
            ),
            alpha = 1f,
            z = 0,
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
        val overlay = GlLayer(
            textureId = checkerTexture,
            matrix = GlMatrix.pixelMatrix(
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                widthPx = boardWidthPx,
                heightPx = boardHeightPx,
                rotationDeg = rotationDeg,
            ),
            alpha = overlayAlpha,
            z = 1,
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

    private companion object {
        const val TAG = "GlDebugView"
        const val MAX_FILES = 4
        const val STRESS_CYCLES = 10
        const val MIN_TEST_CLIP_MS = 1_000L
        const val TEXTURE_CLOCK_MS = 8_000L
        const val PROGRESS_INTERVAL_MS = 250L

        /** Project frame the video harness draws into (letterboxed by GL). */
        const val TEST_PROJECT_WIDTH = 1920
        const val TEST_PROJECT_HEIGHT = 1080

        /** Nominal box for the 三轨 textures before their per-layer scale. */
        const val THREE_BASE_FRACTION = 0.7f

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
        fun makePlaceholderBitmap(width: Int, height: Int): Bitmap {            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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

        /**
         * Photo stand-in: a warm disc with a soft (antialiased) edge on a
         * transparent background. Partial-alpha edges make a premultiply bug
         * show up as a dark halo at 50 % layer alpha.
         */
        fun makePhotoBitmap(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centreX = width / 2f
            val centreY = height / 2f
            val radius = minOf(width, height) * 0.46f
            val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    centreX - radius, centreY - radius,
                    centreX + radius, centreY + radius,
                    intArrayOf(
                        Color.rgb(0xFF, 0xD1, 0x66),
                        Color.rgb(0xF2, 0x7A, 0x4A),
                        Color.rgb(0x8E, 0x2E, 0x6A),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(centreX, centreY, radius, disc)
            // A bright ring near the edge makes any halo along the soft border
            // easy to spot.
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(0xCC, 0xFF, 0xFF, 0xFF)
                style = Paint.Style.STROKE
                strokeWidth = radius * 0.06f
            }
            canvas.drawCircle(centreX, centreY, radius * 0.82f, ring)
            return bitmap
        }
    }
}
