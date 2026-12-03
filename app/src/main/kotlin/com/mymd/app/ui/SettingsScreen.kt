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
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Storage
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
import com.mymd.app.data.VaultStore
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val APP_VERSION = "MyMD 0.1.0 (1)"
private const val HIDDEN_TAP_COUNT = 7
private const val HIDDEN_TAP_WINDOW_MS = 3_000L
private const val PULL_OPEN_DP = 140f

/** Settings: storage path, encrypted count, key state and the hidden entrance. */
@Composable
fun SettingsScreen(store: VaultStore) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    val pullThresholdPx = with(LocalDensity.current) { PULL_OPEN_DP.dp.toPx() }

    var entryCount by remember { mutableIntStateOf(0) }
    var keyLoaded by remember { mutableStateOf(store.hasMasterKey()) }
    var autoLoad by remember { mutableStateOf(store.localKeyAvailable()) }
    var taps by remember { mutableIntStateOf(0) }
    var firstTapAt by remember { mutableLongStateOf(0L) }
    var showKeyUnavailable by remember { mutableStateOf(false) }

    suspend fun refresh() {
        entryCount = runCatching { store.entries().size }.getOrDefault(0)
        keyLoaded = withContext(Dispatchers.IO) { store.hasMasterKey() }
        autoLoad = withContext(Dispatchers.IO) { store.localKeyAvailable() }
    }

    LaunchedEffect(Unit) { refresh() }
    OnResume { scope.launch { refresh() } }

    val keyExporter = rememberKeyExporter(store, snackbarHostState)

    fun openVault() {
        taps = 0
        firstTapAt = 0L
        state.go(Screen.Vault)
    }

    val keyFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readKeyDocument(context, uri) }
            val imported = text != null && withContext(Dispatchers.IO) {
                store.importKeyText(text)
            }
            if (imported) {
                snackbarHostState.showSnackbar("密钥已导入")
            } else {
                snackbarHostState.showSnackbar("密钥文件无效")
            }
            refresh()
        }
    }

    // Silent hidden trigger: 7 taps within 3 s, no toast or visual change.
    fun registerVersionTap() {
        val now = System.currentTimeMillis()
        if (now - firstTapAt > HIDDEN_TAP_WINDOW_MS) {
            taps = 1
            firstTapAt = now
        } else {
            taps += 1
        }
        if (taps >= HIDDEN_TAP_COUNT) openVault()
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
                SettingRow(
                    icon = Icons.Filled.Lock,
                    title = "密文条目",
                    value = "$entryCount 个",
                )
                SettingRow(
                    icon = Icons.Filled.Key,
                    title = "密钥",
                    value = if (keyLoaded) "已加载" else "未加载",
                    valueColor = if (keyLoaded) Palette.Accent else Palette.Danger,
                )

                // Auto-load switch: binds to localKeyAvailable / setLocalKeyEnabled.
                SettingRow(
                    icon = Icons.Filled.Key,
                    title = "本机保存密钥（自动加载）",
                    value = if (autoLoad) "已开启" else "已关闭",
                    trailing = {
                        Switch(
                            checked = autoLoad,
                            onCheckedChange = { enabled ->
                                if (enabled && store.session == null) {
                                    showKeyUnavailable = true
                                } else {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            if (enabled) store.setLocalKeyEnabled(true)
                                            else store.setLocalKeyEnabled(false)
                                        }
                                        refresh()
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Palette.OnAccent,
                                checkedTrackColor = Palette.Accent,
                                uncheckedThumbColor = Palette.Muted,
                                uncheckedTrackColor = Palette.SurfaceHi,
                            ),
                        )
                    },
                )

                SettingRow(
                    icon = Icons.Filled.Key,
                    title = "导出密钥",
                    value = if (keyLoaded) "写入下载目录" else "需要先加载密钥",
                    onClick = {
                        if (store.exportKeyText() == null) {
                            scope.launch { snackbarHostState.showSnackbar("未加载密钥") }
                        } else {
                            keyExporter(null)
                        }
                    },
                )
                SettingRow(
                    icon = Icons.Filled.Key,
                    title = "导入密钥",
                    value = "选择 .mymdkey 文件",
                    onClick = {
                        keyFileLauncher.launch(
                            arrayOf("text/*", "application/octet-stream"),
                        )
                    },
                )
                Text(
                    text = "本版本不支持更换密码。若加密时使用的密码遗失，文件同样无法恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(4.dp))
                SettingRow(
                    icon = Icons.Filled.Key,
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

    if (showKeyUnavailable) {
        AlertDialog(
            onDismissRequest = { showKeyUnavailable = false },
            containerColor = Palette.Surface,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("无法开启自动加载") },
            text = { Text("需要先解锁保险箱并加载密钥，才能在本机保存。") },
            confirmButton = {
                TextButton(onClick = { showKeyUnavailable = false }) {
                    Text("知道了", color = Palette.Accent)
                }
            },
        )
    }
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
