package com.mymd.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import com.mymd.app.data.AppDirs
import com.mymd.app.data.CacheCategory
import com.mymd.app.data.CacheReport
import com.mymd.app.data.CacheStore
import com.mymd.app.data.CacheUsage
import com.mymd.app.data.StoragePressure
import com.mymd.app.data.StorageProbe
import com.mymd.app.service.ExportJobs
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置 → 存储 (issue #74): per-category cache sizes and explicit cleanup.
 *
 * The screen only ever deletes the five cache areas in [CacheStore]; drafts in
 * `projects/`, media in `media/` and encrypted blobs in `vault/` are neither
 * counted nor removable. A low-space or low-memory reading adds a one-line
 * hint with the reclaimable amount, but nothing is deleted automatically.
 */
@Composable
fun StorageScreen() {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val store = remember { CacheStore.forApp(context) { ExportJobs.active } }

    var report by remember { mutableStateOf<CacheReport?>(null) }
    var freeBytes by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var lowMemory by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var confirmCategory by remember { mutableStateOf<CacheCategory?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // `work/` belongs to a running export; its segments must not be cleared.
    val exportState by ExportJobs.state.collectAsState()
    val exportRunning = exportState?.running == true

    // Editors write thumbs/proxies/waveforms; rescan whenever settings returns.
    OnResume { refreshTick++ }

    LaunchedEffect(refreshTick) {
        val (scanned, free, memoryLow) = withContext(Dispatchers.IO) {
            Triple(
                store.scan(),
                StorageProbe.freeBytes(AppDirs.mediaRoot),
                StorageProbe.lowMemory(context),
            )
        }
        report = scanned
        freeBytes = free
        lowMemory = memoryLow
    }

    fun clear(category: CacheCategory?) {
        if (busy) return
        busy = true
        scope.launch {
            val freed = withContext(Dispatchers.IO) {
                if (category == null) store.clearAll() else store.clear(category)
            }
            report = withContext(Dispatchers.IO) { store.scan() }
            busy = false
            snackbarHostState.showSnackbar(
                if (freed > 0L) "已清理 ${formatSize(freed)}" else "没有可清理的缓存",
            )
        }
    }

    val total = report?.totalBytes ?: 0L
    val pressureHint = StoragePressure.hint(
        lowSpace = StoragePressure.isLowSpace(freeBytes),
        lowMemory = lowMemory,
        reclaimable = if (total > 0L) formatSize(total) else "",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Column(Modifier.fillMaxSize()) {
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
                    text = "存储",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { refreshTick++ },
                    enabled = !busy,
                ) {
                    Text(text = "刷新", color = if (busy) Palette.Muted else Palette.Accent)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TotalCard(
                    bytes = total,
                    files = report?.totalFiles ?: 0,
                    scanning = report == null,
                    freeBytes = freeBytes,
                )
                if (pressureHint != null) {
                    Text(
                        text = pressureHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Audio,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                CacheCategory.values().forEach { category ->
                    val usage = report?.usageOf(category)
                        ?: CacheUsage(category, 0L, 0)
                    CacheRow(
                        category = category,
                        usage = usage,
                        enabled = !busy && usage.bytes > 0L &&
                            !(exportRunning && category == CacheCategory.EXPORT_TEMP),
                        onClear = { confirmCategory = category },
                    )
                }
                if (exportRunning) {
                    InfoNote(text = "导出进行中，暂不能清理 work/ 中的分段临时文件。")
                }

                // Issue #74: previews regenerate thumbs/proxies, so deleting
                // the whole set would only make the next open pay for them.
                InfoNote(
                    text = "缩略图、波形与预览代理会在打开草稿时按需重新生成；" +
                        "草稿、媒体与保险箱文件不受影响。",
                )

                InfoNote(
                    text = "清理只涉及缩略图、波形、预览代理和临时文件；" +
                        "草稿 (projects/)、媒体 (media/) 与保险箱 (vault/) 永远不会被删除。",
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { confirmAll = true },
                        enabled = !busy && total > 0L,
                    ) {
                        Text(
                            text = "全部清理",
                            color = if (!busy && total > 0L) Palette.Danger else Palette.Muted,
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    val category = confirmCategory
    if (category != null) {
        val usage = report?.usageOf(category) ?: CacheUsage(category, 0L, 0)
        ConfirmDialog(
            title = "清理${categoryLabel(category)}？",
            body = "将删除 ${usage.files} 个文件（${formatSize(usage.bytes)}）。" +
                "草稿、媒体与保险箱文件不受影响。",
            onConfirm = {
                confirmCategory = null
                clear(category)
            },
            onDismiss = { confirmCategory = null },
        )
    }
    if (confirmAll) {
        ConfirmDialog(
            title = "清理全部缓存？",
            body = "将删除 ${report?.totalFiles ?: 0} 个文件（${formatSize(total)}）。" +
                "projects/、media/、vault/ 不会被删除。",
            onConfirm = {
                confirmAll = false
                clear(null)
            },
            onDismiss = { confirmAll = false },
        )
    }
}

@Composable
private fun TotalCard(
    bytes: Long,
    files: Int,
    scanning: Boolean,
    freeBytes: Long,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.SurfaceHi)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "缓存合计",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (scanning) "统计中…" else formatSize(bytes),
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Accent,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (scanning) {
                "正在扫描缓存目录"
            } else {
                "$files 个文件 · 可安全清理"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
        if (freeBytes != Long.MAX_VALUE) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "存储可用 ${formatSize(freeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
    }
}

@Composable
private fun CacheRow(
    category: CacheCategory,
    usage: CacheUsage,
    enabled: Boolean,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = categoryLabel(category),
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${categoryHint(category)} · " +
                    "${usage.files} 个文件 · ${formatSize(usage.bytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onClear, enabled = enabled) {
            Text(
                text = "清理",
                color = if (enabled) Palette.Accent else Palette.Muted,
            )
        }
    }
}

@Composable
private fun InfoNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Palette.Muted,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text(text = title, style = MaterialTheme.typography.titleMedium) },
        text = { Text(text = body, style = MaterialTheme.typography.bodySmall) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = "清理", color = Palette.Danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消", color = Palette.Muted)
            }
        },
    )
}

private fun categoryLabel(category: CacheCategory): String = when (category) {
    CacheCategory.THUMBNAILS -> "缩略图"
    CacheCategory.WAVEFORMS -> "波形"
    CacheCategory.PROXIES -> "预览代理"
    CacheCategory.EXPORT_TEMP -> "导出临时文件"
    CacheCategory.VAULT_EDIT_TEMP -> "保险箱编辑临时"
}

private fun categoryHint(category: CacheCategory): String = when (category) {
    CacheCategory.THUMBNAILS -> "时间轴胶片帧"
    CacheCategory.WAVEFORMS -> "音频包络"
    CacheCategory.PROXIES -> "540p 预览转码"
    CacheCategory.EXPORT_TEMP -> "work/ 中的分段与贴纸"
    CacheCategory.VAULT_EDIT_TEMP -> "编辑加密素材时的明文"
}
