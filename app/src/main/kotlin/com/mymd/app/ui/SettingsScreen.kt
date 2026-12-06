package com.mymd.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.ThemeMode
import com.mymd.app.ui.editor.EditorPrefs
import com.mymd.app.ui.theme.ThemePrefs
import com.mymd.app.ui.theme.label
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val APP_VERSION = "MyMD ${com.mymd.app.BuildConfig.VERSION_NAME} (${com.mymd.app.BuildConfig.VERSION_CODE})"
private const val HIDDEN_TAP_COUNT = 7
private const val HIDDEN_TAP_WINDOW_MS = 3_000L
private const val PULL_OPEN_DP = 140f

/** Settings: storage path, encrypted count, key state and the hidden entrance. */
@Composable
fun SettingsScreen(
    repository: MediaRepository,
    store: VaultStore,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    val pullThresholdPx = with(LocalDensity.current) { PULL_OPEN_DP.dp.toPx() }

    var taps by remember { mutableIntStateOf(0) }
    var firstTapAt by remember { mutableLongStateOf(0L) }
    var themeDialog by remember { mutableStateOf(false) }
    var hiddenMenu by remember { mutableStateOf(false) }
    val vaultUi = remember { com.mymd.app.data.VaultUiPrefs(context) }
    val vaultHidden by vaultUi.hidden.collectAsState()


    fun openVault() {
        taps = 0
        firstTapAt = 0L
        state.go(Screen.Vault)
    }

    // Silent hidden trigger: 7 taps within 3 s, no toast or visual change until
    // the menu opens. It hosts the vault and the GPU render test (issue #8).
    fun registerVersionTap() {
        val now = System.currentTimeMillis()
        if (now - firstTapAt > HIDDEN_TAP_WINDOW_MS) {
            taps = 1
            firstTapAt = now
        } else {
            taps += 1
        }
        if (taps >= HIDDEN_TAP_COUNT) {
            taps = 0
            firstTapAt = 0L
            hiddenMenu = true
        }
    }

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
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    // Pull down on the header (only when the page is at the top)
                    // opens the hidden vault.
                    .pointerInput(pullThresholdPx) {
                        var accumulated = 0f
                        detectVerticalDragGestures(
                            onDragStart = { accumulated = 0f },
                            onDragEnd = {
                                if (accumulated >= pullThresholdPx && scrollState.value == 0) {
                                    openVault()
                                }
                                accumulated = 0f
                            },
                        ) { change, dragAmount ->
                            if (scrollState.value == 0 && dragAmount > 0f) {
                                accumulated += dragAmount
                                change.consume()
                            }
                        }
                    },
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
                    text = "设置",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val vaultUi = remember { com.mymd.app.data.VaultUiPrefs(context) }
                if (!vaultHidden) {
                    SettingRow(
                        icon = Icons.Filled.Lock,
                        title = "保险箱",
                        value = "加密存储 · 密钥 + 密码",
                        onClick = { state.go(Screen.Vault) },
                    )
                }
                SettingRow(
                    icon = Icons.Filled.Palette,
                    title = "外观",
                    value = themeMode.label,
                    onClick = { themeDialog = true },
                )
                // 大触控模式 applies to the timeline strip (EDITOR-SPEC §16).
                var largeTouch by remember { mutableStateOf(EditorPrefs.largeTouch(context)) }
                SettingRow(
                    icon = Icons.Filled.TouchApp,
                    title = "大触控模式",
                    value = if (largeTouch) {
                        "已开启 · 片段更宽、手柄更大、轨道更高"
                    } else {
                        "时间轴片段与手柄更容易点中"
                    },
                    onClick = {
                        largeTouch = !largeTouch
                        EditorPrefs.setLargeTouch(context, largeTouch)
                    },
                )
                // Storage path: long-press copies it.
                SettingRow(
                    icon = Icons.Filled.Storage,
                    title = "存储位置",
                    value = AppDirs.videos.parentFile?.absolutePath.orEmpty(),
                    onLongClick = {
                        val path = AppDirs.videos.parentFile?.absolutePath ?: return@SettingRow
                        val clipboard =
                            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("path", path))
                        scope.launch { snackbarHostState.showSnackbar("已复制") }
                    },
                )
                // Cache sizes and explicit cleanup (issue #74).
                SettingRow(
                    icon = Icons.Filled.CleaningServices,
                    title = "存储空间",
                    value = "缓存占用、分类清理 · 不影响草稿",
                    onClick = { state.go(Screen.Storage) },
                )
                // Full plaintext library (issue #50).
                SettingRow(
                    icon = Icons.Filled.FolderOpen,
                    title = "文件管理",
                    value = "浏览、移动、重命名与删除",
                    onClick = { state.go(Screen.FileManager) },
                )
                // Plaintext recycle bin: deleted media waits here for 7 days (#33).
                var trashCounts by remember { mutableStateOf<Map<MediaKind, Int>>(emptyMap()) }
                var trashTick by remember { mutableIntStateOf(0) }
                LaunchedEffect(trashTick) {
                    trashCounts = withContext(Dispatchers.IO) { repository.trashCounts() }
                }
                OnResume { trashTick++ }
                val trashTotal = trashCounts.values.sum()
                SettingRow(
                    icon = Icons.Filled.DeleteOutline,
                    title = "媒体回收站（$trashTotal）",
                    value = listOf(
                        MediaKind.VIDEO to "视频",
                        MediaKind.PHOTO to "照片",
                        MediaKind.AUDIO to "音频",
                    ).joinToString(" · ") { (kind, label) -> "$label ${trashCounts[kind] ?: 0}" } +
                        " · 删除的文件保留 7 天",
                    onClick = { state.go(Screen.MediaTrash) },
                )
                Text(
                    text = "MyMD · 视频、照片与音频都保存在本机，不上传任何位置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(4.dp))
                SettingRow(
                    icon = Icons.Filled.Info,
                    title = "关于",
                    value = "版本、仓库与更新",
                    onClick = { state.go(Screen.About) },
                )
                SettingRow(
                    icon = Icons.Filled.Info,
                    title = "版本",
                    value = APP_VERSION,
                    onClick = { registerVersionTap() },
                )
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



    if (themeDialog) {
        ThemeDialog(
            current = themeMode,
            onSelect = { mode ->
                ThemePrefs.write(context, mode)
                onThemeChange(mode)
                themeDialog = false
            },
            onDismiss = { themeDialog = false },
        )
    }

    if (hiddenMenu) {
        HiddenMenuDialog(
            // The 7-tap menu exists precisely so a hidden vault stays reachable;
            // hiding the entry must not hide it from this dialog too.
            showVault = true,
            onVault = {
                hiddenMenu = false
                state.go(Screen.Vault)
            },
            onRenderTest = {
                hiddenMenu = false
                state.go(Screen.DebugRender)
            },
            onNativeCompare = {
                hiddenMenu = false
                state.go(Screen.DebugNativeCompare)
            },
            onDismiss = { hiddenMenu = false },
        )
    }
}

/** Destinations behind the version-number entrance; not linked from the UI. */
@Composable
private fun HiddenMenuDialog(
    showVault: Boolean,
    onVault: () -> Unit,
    onRenderTest: () -> Unit,
    onNativeCompare: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Ink,
        title = { Text(text = "隐藏入口", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (showVault) {
                    HiddenMenuRow(text = "保险箱", onClick = onVault)
                }
                HiddenMenuRow(text = "渲染测试", onClick = onRenderTest)
                HiddenMenuRow(text = "原生合成对比", onClick = onNativeCompare)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消", color = Palette.Muted)
            }
        },
    )
}

@Composable
private fun HiddenMenuRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.Ink,
        )
    }
}

/** Three-way appearance picker; the choice applies immediately. */
@Composable
private fun ThemeDialog(
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Ink,
        title = {
            Text(
                text = "外观",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                ThemeMode.values().forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(mode) }
                            .padding(horizontal = 4.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Palette.Ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (mode == current) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = Palette.Accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "取消", color = Palette.Muted)
            }
        },
    )
}

/** One settings line; supports tap and long-press, with an optional trailing slot. */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = Palette.Muted,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .combinedClickableCompat(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Palette.Muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = valueColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** Tap + long-press without repeating the experimental opt-in at each site. */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
): Modifier {
    if (onClick == null && onLongClick == null) return this
    return this.then(
        Modifier.combinedClickable(
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick,
        ),
    )
}

/** Reads a SAF document as UTF-8 text, or null if it cannot be read. */
private fun readKeyDocument(context: Context, uri: Uri): String? = runCatching {
    val stream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
    stream.bufferedReader().use { it.readText() }
}.getOrNull()
