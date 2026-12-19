package com.mymd.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.ProjectStore
import com.mymd.app.data.TemplateStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.ProjectTemplate
import com.mymd.app.model.TemplatePick
import com.mymd.app.model.TemplateSlot
import com.mymd.app.model.TemplateSlotKind
import com.mymd.app.model.TrackKind
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Local template library (issue #108): six built-ins + templates saved from
 * any project, a slot-filling flow over the on-device media library, and
 * project generation using the existing project/RenderPlan model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateScreen(repository: MediaRepository) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val templateStore = remember { TemplateStore(File(context.filesDir, "templates")) }
    val projectStore = remember { ProjectStore(File(context.filesDir, "projects")) }

    var templates by remember { mutableStateOf<List<ProjectTemplate>>(emptyList()) }
    var media by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<ProjectTemplate?>(null) }
    var picks by remember { mutableStateOf<Map<String, MediaItem>>(emptyMap()) }
    var pickerSlot by remember { mutableStateOf<TemplateSlot?>(null) }
    var projectName by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ProjectTemplate?>(null) }

    suspend fun reload() {
        templates = withContext(Dispatchers.IO) {
            runCatching { templateStore.list() }.getOrDefault(emptyList())
        }
        media = withContext(Dispatchers.IO) {
            runCatching {
                repository.listVideos() + repository.listPhotos() + repository.listAudio()
            }.getOrDefault(emptyList())
        }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    fun snack(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    fun applyTemplate(template: ProjectTemplate) {
        selected = template
        picks = emptyMap()
        projectName = template.name
    }

    fun handleBack() {
        when {
            pickerSlot != null -> pickerSlot = null
            selected != null -> {
                selected = null
                picks = emptyMap()
            }
            else -> state.back()
        }
    }

    fun generate(template: ProjectTemplate) {
        if (generating) return
        val missing = template.orderedSlots.count { it.id !in picks }
        if (missing > 0) {
            snack("还有 $missing 个素材槽未选择")
            return
        }
        generating = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolved = template.orderedSlots.associate { slot ->
                        val item = picks.getValue(slot.id)
                        val probed = if (item.kind == MediaKind.PHOTO) {
                            0L
                        } else {
                            repository.durationMs(item.file)
                        }
                        slot.id to TemplatePick(
                            sourcePath = item.file.absolutePath,
                            sourceDurationMs = probed,
                            isPhoto = item.kind == MediaKind.PHOTO,
                        )
                    }
                    val id = UUID.randomUUID().toString()
                    val name = ProjectStore.sanitiseName(projectName.ifBlank { template.name })
                    val project = template.instantiate(id, name, resolved, System.currentTimeMillis())
                    projectStore.save(project)
                }
            }
            generating = false
            result.fold(
                onSuccess = { saved ->
                    state.home()
                    state.go(Screen.ProjectEditor(saved.id))
                },
                onFailure = { error ->
                    snack(error.message ?: "生成工程失败")
                },
            )
        }
    }

    fun deleteTemplate(template: ProjectTemplate) {
        deleteTarget = null
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching { templateStore.delete(template.id) }.getOrDefault(false)
            }
            if (deleted) {
                templates = withContext(Dispatchers.IO) {
                    runCatching { templateStore.list() }.getOrDefault(emptyList())
                }
                snack("已删除模板「${template.name}」")
            } else {
                snack("内置模板不可删除")
            }
        }
    }

    BackHandler { handleBack() }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            val template = selected
            if (template == null) {
                LibraryContent(
                    templates = templates,
                    loading = loading,
                    onBack = { state.back() },
                    onApply = ::applyTemplate,
                    onDelete = { deleteTarget = it },
                )
            } else {
                FillContent(
                    template = template,
                    picks = picks,
                    projectName = projectName,
                    generating = generating,
                    onProjectName = { if (it.length <= 60) projectName = it },
                    onBack = { selected = null; picks = emptyMap() },
                    onPick = { pickerSlot = it },
                    onGenerate = { generate(template) },
                )
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    val slotToFill = pickerSlot
    if (slotToFill != null) {
        val choices = remember(media, slotToFill.kind) { mediaFor(slotToFill.kind, media) }
        val currentPath = picks[slotToFill.id]?.file?.absolutePath
        ModalBottomSheet(
            onDismissRequest = { pickerSlot = null },
            containerColor = Palette.Surface,
            shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.workbenchGutter)
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = "选择${slotToFill.kind.label}素材",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                )
                Text(
                    text = "${slotToFill.title} · 槽时长 ${formatDuration(slotToFill.durationMs)} · ${slotToFill.kind.hint}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(top = 3.dp, bottom = 8.dp),
                )
                if (choices.isEmpty()) {
                    Text(
                        text = "本机素材库没有${slotToFill.kind.hint}，请先从首页导入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(choices, key = { item -> "${slotToFill.id}-${item.file.absolutePath}" }) { item ->
                            PickerRow(
                                item = item,
                                selected = item.file.absolutePath == currentPath,
                                onClick = {
                                    picks = picks + (slotToFill.id to item)
                                    pickerSlot = null
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("删除模板") },
            text = { Text("确定删除「${target.name}」？只删除模板，不影响现有工程。") },
            confirmButton = {
                TextButton(onClick = { deleteTemplate(target) }) {
                    Text("删除", color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
    }
}

private fun mediaFor(kind: TemplateSlotKind, media: List<MediaItem>): List<MediaItem> =
    media.asSequence()
        .filter { item ->
            when (kind) {
                TemplateSlotKind.VIDEO -> item.kind == MediaKind.VIDEO || item.kind == MediaKind.PHOTO
                TemplateSlotKind.STICKER -> item.kind == MediaKind.PHOTO
                TemplateSlotKind.AUDIO -> item.kind == MediaKind.AUDIO
            }
        }
        .sortedByDescending { it.addedAt }
        .toList()

@Composable
private fun LibraryContent(
    templates: List<ProjectTemplate>,
    loading: Boolean,
    onBack: () -> Unit,
    onApply: (ProjectTemplate) -> Unit,
    onDelete: (ProjectTemplate) -> Unit,
) {
    val builtins = templates.filter { it.builtin }
    val custom = templates.filter { !it.builtin }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = Spacing.workbenchGutter,
            end = Spacing.workbenchGutter,
            top = Spacing.xs,
            bottom = 64.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "header") {
            ScreenHeader(
                title = "模板库",
                subtitle = "本地模板 · ${builtins.size} 个内置 · 离线可用",
                onBack = onBack,
            )
        }
        item(key = "intro") {
            GlassCard(Modifier.fillMaxWidth(), corner = Radii.card) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        text = "套用模板 → 选择素材填槽 → 按槽时长生成工程",
                        style = MaterialTheme.typography.titleSmall,
                        color = Palette.Ink,
                    )
                    Text(
                        text = "模板只保存结构与样式（转场、关键帧、文字、特效/滤镜、调节、画布），不保存任何媒体文件引用。生成后的工程仍由 RenderPlan 统一预览与导出。",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        if (loading) {
            item(key = "loading") {
                Text(
                    text = "正在加载模板…",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            }
        } else {
            item(key = "builtin-title") {
                SectionLabel("内置模板 · ${builtins.size}")
            }
            items(builtins, key = { "builtin-${it.id}" }) { template ->
                TemplateCard(
                    template = template,
                    onApply = { onApply(template) },
                    onDelete = null,
                )
            }
            item(key = "custom-title") {
                SectionLabel(
                    if (custom.isEmpty()) "我的模板 · 在工程菜单「另存为模板」保存" else "我的模板 · ${custom.size}",
                )
            }
            items(custom, key = { "custom-${it.id}" }) { template ->
                TemplateCard(
                    template = template,
                    onApply = { onApply(template) },
                    onDelete = { onDelete(template) },
                )
            }
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            description = "返回",
            onClick = onBack,
        )
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = Palette.Muted,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

@Composable
private fun TemplateCard(
    template: ProjectTemplate,
    onApply: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    GlassCard(Modifier.fillMaxWidth(), corner = Radii.card) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = template.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (template.builtin) "内置" else "我的",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (template.builtin) Palette.Accent else Palette.Accent2,
                    modifier = Modifier
                        .clip(Radii.controlShape)
                        .background(
                            (if (template.builtin) Palette.Accent else Palette.Accent2)
                                .copy(alpha = 0.14f),
                        )
                        .border(
                            1.dp,
                            (if (template.builtin) Palette.Accent else Palette.Accent2)
                                .copy(alpha = 0.30f),
                            Radii.controlShape,
                        )
                        .padding(horizontal = Spacing.sm, vertical = 3.dp),
                )
            }
            if (template.description.isNotBlank()) {
                Text(
                    text = template.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Ink.copy(alpha = 0.78f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val slotText = if (template.orderedSlots.isEmpty()) {
                "无素材槽"
            } else {
                template.orderedSlots.joinToString(" · ") {
                    "${it.kind.label} ${formatDuration(it.durationMs)}"
                }
            }
            Text(
                text = "${template.orderedSlots.size} 个槽 · ${formatDuration(template.durationMs)} · " +
                    "${template.overlayCount} 段文字/贴纸",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = slotText,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
            Text(
                text = designSummary(template),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Accent2,
                modifier = Modifier.padding(top = 3.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                if (onDelete != null) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(Radii.controlShape)
                            .clickable(onClick = onDelete)
                            .a11yButton("删除模板 ${template.name}", onTap = onDelete)
                            .padding(horizontal = Spacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "删除",
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Danger,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onApply)
                        .a11yButton("套用模板 ${template.name}", onTap = onApply),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .height(ControlHeight.md)
                            .clip(Radii.controlShape)
                            .background(Palette.AccentBrush)
                            .padding(horizontal = Spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "套用",
                            style = MaterialTheme.typography.labelLarge,
                            color = Palette.OnAccent,
                        )
                    }
                }
            }
        }
    }
}

private fun designSummary(template: ProjectTemplate): String {
    val textCount = template.tracks.filter { it.kind == TrackKind.TEXT }.sumOf { it.clips.size }
    val audioCount = template.tracks.filter { it.kind == TrackKind.AUDIO }.sumOf { it.clips.size }
    val effectCount = template.tracks
        .filter { it.kind == TrackKind.EFFECT || it.kind == TrackKind.FILTER }
        .sumOf { it.clips.size }
    val transitions = template.tracks.flatMap { it.clips }
        .count { it.transitionIn != null }
    val parts = buildList {
        if (textCount > 0) add("文字 $textCount")
        if (transitions > 0) add("转场 $transitions")
        if (effectCount > 0) add("特效/滤镜 $effectCount")
        if (audioCount > 0) add("音频 $audioCount")
        if (!template.colorAdjust.isNeutral) add("调节")
    }
    return if (parts.isEmpty()) "纯结构模板" else parts.joinToString(" · ")
}

@Composable
private fun FillContent(
    template: ProjectTemplate,
    picks: Map<String, MediaItem>,
    projectName: String,
    generating: Boolean,
    onProjectName: (String) -> Unit,
    onBack: () -> Unit,
    onPick: (TemplateSlot) -> Unit,
    onGenerate: () -> Unit,
) {
    val slots = template.orderedSlots
    val filled = slots.count { it.id in picks }
    val allFilled = filled == slots.size
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = Spacing.workbenchGutter,
            end = Spacing.workbenchGutter,
            top = Spacing.xs,
            bottom = 64.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "header") {
            ScreenHeader(
                title = template.name,
                subtitle = "选择素材填槽 · 已填 $filled/${slots.size}",
                onBack = onBack,
            )
        }
        item(key = "name") {
            OutlinedTextField(
                value = projectName,
                onValueChange = onProjectName,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("工程名称") },
                shape = Radii.controlShape,
            )
        }
        if (slots.isEmpty()) {
            item(key = "no-slots") {
                GlassCard(Modifier.fillMaxWidth(), corner = Radii.card) {
                    Text(
                        text = "这个模板没有素材槽，直接生成即可保留全部文字与效果。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }
        items(slots, key = { "fill-${it.id}" }) { slot ->
            val pick = picks[slot.id]
            SlotCard(
                slot = slot,
                pick = pick,
                onPick = { onPick(slot) },
            )
        }
        item(key = "note") {
            Text(
                text = "按槽时长生成：较长素材会裁到槽时长（保留模板速度/曲线），较短素材按实际长度截取，照片使用槽时长。素材只引用本机文件；文字、转场与效果由 RenderPlan 统一渲染，无云端素材或网络模型。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        item(key = "generate") {
            val enabled = allFilled && !generating
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .then(
                        if (enabled) {
                            Modifier
                                .clickable(onClick = onGenerate)
                                .a11yButton("生成工程", onTap = onGenerate)
                        } else {
                            Modifier
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ControlHeight.lg)
                        .clip(Radii.controlShape)
                        .background(if (enabled) Palette.AccentBrush else androidx.compose.ui.graphics.SolidColor(Palette.SurfaceHi))
                        .border(1.dp, if (enabled) Palette.Accent.copy(alpha = 0.3f) else Palette.Line, Radii.controlShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            generating -> "正在生成工程…"
                            allFilled -> "生成工程 · ${formatDuration(template.durationMs)}"
                            else -> "生成工程 · 还有 ${slots.size - filled} 个槽未填"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (enabled) Palette.OnAccent else Palette.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun SlotCard(
    slot: TemplateSlot,
    pick: MediaItem?,
    onPick: () -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth(), corner = Radii.card) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(Radii.controlShape)
                        .background(Palette.Accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${slot.index}",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Palette.Accent,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = slot.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Palette.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${slot.kind.label} · ${slot.kind.hint} · ${formatDuration(slot.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onPick)
                        .a11yButton("${if (pick == null) "选择" else "更换"}${slot.title}素材", onTap = onPick),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (pick == null) "选择素材" else "更换",
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.Accent,
                        modifier = Modifier
                            .clip(Radii.controlShape)
                            .border(1.dp, Palette.Accent.copy(alpha = 0.45f), Radii.controlShape)
                            .padding(horizontal = Spacing.md, vertical = 6.dp),
                    )
                }
            }
            if (pick != null) {
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (pick.kind == MediaKind.AUDIO) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = Palette.Audio,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            AsyncImage(
                                model = pick.file,
                                contentDescription = pick.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(48.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = pick.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (pick.kind == MediaKind.PHOTO) {
                                "照片 · ${formatSize(pick.sizeBytes)} · 使用槽时长"
                            } else {
                                "${formatDuration(pick.durationMs)} · ${formatSize(pick.sizeBytes)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Muted,
                        )
                        if (pick.kind != MediaKind.PHOTO && pick.durationMs > 0L && pick.durationMs < slot.durationMs) {
                            Text(
                                text = "素材短于槽时长，将按 ${formatDuration(pick.durationMs)} 生成",
                                style = MaterialTheme.typography.labelSmall,
                                color = Palette.Audio,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    item: MediaItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(Radii.controlShape)
            .background(if (selected) Palette.Accent.copy(alpha = 0.10f) else Palette.Surface.copy(alpha = 0f))
            .clickable(onClick = onClick)
            .a11yButton(
                item.name + "，" + formatDuration(item.durationMs) + (if (selected) "，已选择" else ""),
                onTap = onClick,
            )
            .padding(horizontal = Spacing.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Surface),
            contentAlignment = Alignment.Center,
        ) {
            when (item.kind) {
                MediaKind.AUDIO -> Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = Palette.Audio,
                    modifier = Modifier.size(22.dp),
                )
                MediaKind.VIDEO -> AsyncImage(
                    model = item.file,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp),
                )
                MediaKind.PHOTO -> AsyncImage(
                    model = item.file,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (item.kind == MediaKind.PHOTO) {
                    "照片 · ${formatSize(item.sizeBytes)}"
                } else {
                    "${formatDuration(item.durationMs)} · ${formatSize(item.sizeBytes)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "已选择",
                tint = Palette.Accent,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Icon(
                imageVector = when (item.kind) {
                    MediaKind.AUDIO -> Icons.Filled.MusicNote
                    MediaKind.VIDEO -> Icons.Filled.Movie
                    MediaKind.PHOTO -> Icons.Filled.Photo
                },
                contentDescription = null,
                tint = Palette.Muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
