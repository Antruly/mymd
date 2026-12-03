package com.mymd.app.ui

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mymd.app.crypto.WrongCredentialsException
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val KEY_EXPORT_MIME = "application/octet-stream"
private const val MIN_PASSWORD_LENGTH = 6
private const val FAIL_LOCK_MILLIS = 5_000L

/** `MyMD-密钥-<yyyyMMdd-HHmmss>.mymdkey`; never includes key material. */
internal fun keyExportFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    return "MyMD-密钥-$stamp.mymdkey"
}

/**
 * Writes [text] into `Downloads/` through MediaStore (API 29+). Returns the
 * file name on success, null when the platform is older or anything fails,
 * in which case the caller falls back to the SAF picker.
 */
internal fun writeKeyToDownloads(context: Context, text: String): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val name = keyExportFileName()
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, KEY_EXPORT_MIME)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = try {
        resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    } catch (t: Throwable) {
        null
    } ?: return null
    return try {
        val stream = resolver.openOutputStream(uri)
            ?: throw IllegalStateException("no output stream")
        stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
        name
    } catch (t: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        null
    }
}

/**
 * Shared key-export entry point: MediaStore Downloads on API 29+, SAF
 * `CreateDocument` on older devices or on failure. [onExported] fires only
 * after the text actually reached a file.
 */
@Composable
internal fun rememberKeyExporter(
    store: VaultStore,
    snackbarHostState: SnackbarHostState,
    onExported: () -> Unit = {},
    onSafPicker: (Boolean) -> Unit = {},
): (overrideText: String?) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingText by remember { mutableStateOf<String?>(null) }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(KEY_EXPORT_MIME),
    ) { uri ->
        onSafPicker(false)
        val text = pendingText
        pendingText = null
        if (uri == null || text == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: return@runCatching false
                    stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    true
                }.getOrDefault(false)
            }
            if (ok) {
                onExported()
                snackbarHostState.showSnackbar("已导出密钥")
            } else {
                snackbarHostState.showSnackbar("导出失败")
            }
        }
    }

    return { overrideText ->
        val text = overrideText ?: store.exportKeyText()
        if (text == null) {
            scope.launch { snackbarHostState.showSnackbar("未加载密钥") }
        } else {
            scope.launch {
                val written = withContext(Dispatchers.IO) { writeKeyToDownloads(context, text) }
                if (written != null) {
                    onExported()
                    snackbarHostState.showSnackbar("已导出到 下载/$written")
                } else {
                    pendingText = text
                    onSafPicker(true)
                    createDocument.launch(keyExportFileName())
                }
            }
        }
    }
}

/** Vault entry point: create / unlock / unlocked grid. Locks on dispose. */
@Composable
fun VaultScreen(store: VaultStore, @Suppress("UNUSED_PARAMETER") repository: MediaRepository) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val unlocked by store.unlocked.collectAsState()
    var vaultExists by remember { mutableStateOf(store.hasVault()) }
    var localKey by remember { mutableStateOf(store.localKeyAvailable()) }
    var entries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }

    // One-time post-creation export dialog.
    var createKeyText by remember { mutableStateOf<String?>(null) }
    var createKeyExported by remember { mutableStateOf(false) }

    var pendingDelete by remember { mutableStateOf<VaultEntry?>(null) }
    var importState by remember { mutableStateOf<ExportState?>(null) }
    var importJob by remember { mutableStateOf<Job?>(null) }

    // A SAF picker pauses our activity; do not treat that as "left the page".
    var awaitingPicker by remember { mutableStateOf(false) }

    val keyExporter = rememberKeyExporter(
        store = store,
        snackbarHostState = snackbarHostState,
        onExported = { createKeyExported = true },
        onSafPicker = { awaitingPicker = it },
    )

    suspend fun refresh() {
        entries = runCatching { store.entries() }.getOrDefault(emptyList())
        vaultExists = store.hasVault()
        localKey = store.localKeyAvailable()
    }

    LaunchedEffect(unlocked) {
        if (unlocked) refresh()
    }

    // Leaving the page locks the vault, except when moving straight into the
    // player so the playback session keeps its KEK. Any other exit (back,
    // settings, home, app close) zeroes the session and in-memory key.
    DisposableEffect(Unit) {
        onDispose {
            if (state.screen !is Screen.VaultPlayer) store.lock()
        }
    }

    // Backgrounding the page (home button, recents) locks it too, unless a
    // system file picker is what pushed us out.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                !awaitingPicker &&
                state.screen !is Screen.VaultPlayer
            ) {
                store.lock()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // SAF: replace / import a `.mymdkey` text file.
    val keyFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        awaitingPicker = false
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readTextDocument(context, uri) }
            val imported = text != null && withContext(Dispatchers.IO) {
                store.importKeyText(text)
            }
            if (imported) {
                localKey = store.localKeyAvailable()
                snackbarHostState.showSnackbar("密钥已加载")
            } else {
                snackbarHostState.showSnackbar("密钥文件无效")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        awaitingPicker = false
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val job = scope.launch {
            importState = ExportState(running = true, fraction = 0f, label = "正在加密 0/${uris.size}")
            val outcome = withContext(Dispatchers.IO) {
                encryptImports(context, uris, store) { done, total, fraction ->
                    importState = ExportState(
                        running = true,
                        fraction = fraction,
                        label = "正在加密 $done/$total",
                    )
                }
            }
            importState = null
            importJob = null
            if (outcome.added > 0) refresh()
            when {
                outcome.error != null -> snackbarHostState.showSnackbar(outcome.error)
                outcome.added > 0 -> snackbarHostState.showSnackbar("已加密 ${outcome.added} 个文件")
                else -> snackbarHostState.showSnackbar("没有可加密的文件")
            }
        }
        importJob = job
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            VaultTopBar(
                unlocked = unlocked,
                onBack = { state.back() },
                onLock = { store.lock() },
            )
            when {
                !vaultExists -> CreateVaultContent(
                    onCreate = { password ->
                        scope.launch {
                            val chars = password.toCharArray()
                            val text = withContext(Dispatchers.IO) {
                                runCatching { store.createVault(chars) }.getOrNull()
                            }
                            Arrays.fill(chars, '\u0000')
                            if (text == null) {
                                snackbarHostState.showSnackbar("创建失败，请重试")
                            } else {
                                createKeyExported = false
                                createKeyText = text
                                refresh()
                            }
                        }
                    },
                )
                !unlocked -> LockedVaultContent(
                    localKey = localKey,
                    autoLoad = localKey,
                    onToggleAutoLoad = { enabled ->
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                if (enabled) {
                                    store.setLocalKeyEnabled(true)
                                } else {
                                    store.clearLocalKey()
                                }
                            }
                            localKey = store.localKeyAvailable()
                            if (!enabled) snackbarHostState.showSnackbar("已关闭本机保存，下次需导入密钥")
                        }
                    },
                    onChooseKeyFile = {
                        awaitingPicker = true
                        keyFileLauncher.launch(
                            arrayOf("text/*", "application/octet-stream"),
                        )
                    },
                    onPasteKey = { text ->
                        scope.launch {
                            val imported = withContext(Dispatchers.IO) {
                                store.importKeyText(text)
                            }
                            if (imported) {
                                localKey = store.localKeyAvailable()
                                snackbarHostState.showSnackbar("密钥已加载")
                            } else {
                                snackbarHostState.showSnackbar("密钥文本无效")
                            }
                        }
                    },
                    onUnlock = { password, onWrong ->
                        scope.launch {
                            val chars = password.toCharArray()
                            try {
                                store.unlockWithKey(null, chars)
                            } catch (e: WrongCredentialsException) {
                                onWrong()
                            } catch (t: Throwable) {
                                onWrong()
                            } finally {
                                Arrays.fill(chars, '\u0000')
                            }
                        }
                    },
                )
                else -> UnlockedVaultContent(
                    entries = entries,
                    onImport = {
                        awaitingPicker = true
                        importLauncher.launch(arrayOf("video/*", "image/*"))
                    },
                    onExportKey = { keyExporter(null) },
                    onOpen = { entry -> state.go(Screen.VaultPlayer(entry)) },
                    onDelete = { entry -> pendingDelete = entry },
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

    createKeyText?.let { text ->
        CreateKeyDialog(
            exported = createKeyExported,
            onExport = { keyExporter(text) },
            onDismiss = { if (createKeyExported) createKeyText = null },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Palette.Surface,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("删除密文") },
            text = { Text("删除后无法恢复，确定删除「${target.alias}」？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        runCatching { store.deleteEntry(target) }
                            .onFailure { snackbarHostState.showSnackbar("删除失败") }
                        refresh()
                    }
                }) {
                    Text("删除", color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
    }

    importState?.let { current ->
        ExportDialog(
            state = current,
            onCancel = {
                importJob?.cancel()
                importJob = null
                importState = null
            },
        )
    }
}

// ---- contents -----------------------------------------------------------

@Composable
private fun VaultTopBar(unlocked: Boolean, onBack: () -> Unit, onLock: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = Palette.Ink,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = "保险箱",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
            if (!unlocked) {
                Text(
                    text = "密钥 + 密码",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        }
        if (unlocked) {
            TextButton(onClick = onLock) {
                Text("锁定", color = Palette.Accent)
            }
        }
    }
}

@Composable
private fun CreateVaultContent(onCreate: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }

    val tooShort = password.length < MIN_PASSWORD_LENGTH
    val mismatch = confirm != password
    val canCreate = !tooShort && !mismatch

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.Vault.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "创建保险箱",
            style = MaterialTheme.typography.titleLarge,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "设置解锁密码，至少 $MIN_PASSWORD_LENGTH 位",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))

        PasswordField(
            value = password,
            onValueChange = { password = it },
            label = "设置密码",
            visible = showPassword,
            onToggleVisible = { showPassword = !showPassword },
        )
        Spacer(Modifier.height(12.dp))
        PasswordField(
            value = confirm,
            onValueChange = { confirm = it },
            label = "确认密码",
            visible = showPassword,
            onToggleVisible = { showPassword = !showPassword },
        )
        if (touched && tooShort) {
            Spacer(Modifier.height(6.dp))
            ErrorText("密码至少 $MIN_PASSWORD_LENGTH 位")
        } else if (touched && mismatch) {
            Spacer(Modifier.height(6.dp))
            ErrorText("两次输入的密码不一致")
        }
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            text = "创建",
            enabled = canCreate,
            onClick = {
                touched = true
                if (canCreate) onCreate(password)
            },
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "密钥与密码缺一不可 · 密钥丢失文件无法恢复",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun LockedVaultContent(
    localKey: Boolean,
    autoLoad: Boolean,
    onToggleAutoLoad: (Boolean) -> Unit,
    onChooseKeyFile: () -> Unit,
    onPasteKey: (String) -> Unit,
    onUnlock: (password: String, onWrong: () -> Unit) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var wrongCount by remember { mutableIntStateOf(0) }
    var lockUntil by remember { mutableStateOf(0L) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var error by remember { mutableStateOf(false) }
    var pasteOpen by remember { mutableStateOf(false) }

    LaunchedEffect(lockUntil) {
        while (lockUntil > System.currentTimeMillis()) {
            nowMs = System.currentTimeMillis()
            delay(200L)
        }
        nowMs = System.currentTimeMillis()
    }
    val cooldownMs = (lockUntil - nowMs).coerceAtLeast(0L)
    val coolingDown = cooldownMs > 0L

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.Vault.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(20.dp))

        // Key status row.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (localKey) "密钥已加载 · 本机保存" else "未加载密钥",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (localKey) Palette.Accent else Palette.Danger,
                )
                Text(
                    text = if (localKey) "本机可自动解包，仍需密码" else "请选择密钥文件或粘贴密钥文本",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
            if (localKey) {
                TextButton(onClick = onChooseKeyFile) {
                    Text("更换", color = Palette.Accent)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
                .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "本机保存密钥",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Ink,
                )
                Text(
                    text = "开启后自动加载，仍需输入密码",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
            Switch(
                checked = autoLoad,
                onCheckedChange = onToggleAutoLoad,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = Palette.OnAccent,
                    checkedTrackColor = Palette.Accent,
                    uncheckedThumbColor = Palette.Muted,
                    uncheckedTrackColor = Palette.SurfaceHi,
                ),
            )
        }

        if (!localKey) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onChooseKeyFile,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Palette.Line),
            ) {
                Text("选择密钥文件", color = Palette.Ink)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { pasteOpen = true }) {
                Text("粘贴密钥文本", color = Palette.Accent)
            }
        }

        Spacer(Modifier.height(24.dp))
        PasswordField(
            value = password,
            onValueChange = {
                password = it
                error = false
            },
            label = "密码",
            visible = showPassword,
            onToggleVisible = { showPassword = !showPassword },
            imeAction = ImeAction.Done,
        )
        if (error) {
            Spacer(Modifier.height(6.dp))
            ErrorText("密码或密钥不正确")
        }
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            text = when {
                coolingDown -> "请稍候 ${(cooldownMs + 999L) / 1000L}s"
                else -> "解锁"
            },
            enabled = !coolingDown && password.isNotEmpty(),
            onClick = {
                onUnlock(password) {
                    error = true
                    wrongCount += 1
                    if (wrongCount >= 3) {
                        lockUntil = System.currentTimeMillis() + FAIL_LOCK_MILLIS
                        wrongCount = 0
                    }
                }
            },
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "密钥与密码缺一不可 · 密钥丢失文件无法恢复",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            textAlign = TextAlign.Center,
        )
    }

    if (pasteOpen) {
        PasteKeyDialog(
            onDismiss = { pasteOpen = false },
            onConfirm = { text ->
                pasteOpen = false
                onPasteKey(text)
            },
        )
    }
}

@Composable
private fun UnlockedVaultContent(
    entries: List<VaultEntry>,
    onImport: () -> Unit,
    onExportKey: () -> Unit,
    onOpen: (VaultEntry) -> Unit,
    onDelete: (VaultEntry) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onImport,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Accent,
                    contentColor = Palette.OnAccent,
                ),
            ) {
                Text("加密导入")
            }
            OutlinedButton(
                onClick = onExportKey,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Palette.Line),
            ) {
                Text("导出密钥", color = Palette.Ink)
            }
        }
        Spacer(Modifier.height(8.dp))

        if (entries.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = Palette.Vault.copy(alpha = 0.6f),
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "保险箱还是空的",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.Ink,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(entries, key = { it.blobName }) { entry ->
                    VaultCard(
                        entry = entry,
                        onClick = { onOpen(entry) },
                        onLongClick = { onDelete(entry) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultCard(entry: VaultEntry, onClick: () -> Unit, onLongClick: () -> Unit) {
    val tint = if (entry.isVideo) Palette.Video else Palette.Photo
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(30.dp),
            )
            if (entry.isVideo && entry.durationMs > 0L) {
                Text(
                    text = formatDuration(entry.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Ink,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Muted,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(14.dp),
            )
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = entry.alias,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "密文 · ${formatSize(entry.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---- dialogs / fields ---------------------------------------------------

@Composable
private fun CreateKeyDialog(exported: Boolean, onExport: () -> Unit, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 20.dp),
            ) {
                Text(
                    text = "密钥已生成",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "密钥已生成，请立即导出。丢失密钥将无法恢复任何文件。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onExport) {
                        Text("导出密钥", color = Palette.Accent)
                    }
                    Button(
                        onClick = onDismiss,
                        enabled = exported,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Accent,
                            contentColor = Palette.OnAccent,
                            disabledContainerColor = Palette.SurfaceHi,
                            disabledContentColor = Palette.Muted,
                        ),
                    ) {
                        Text("我已保存密钥")
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteKeyDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("粘贴密钥文本") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                placeholder = { Text("MYMD-KEY-1:...", color = Palette.Muted) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = false,
                shape = RoundedCornerShape(10.dp),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
            ) {
                Text("确定", color = Palette.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = Palette.Muted)
            }
        },
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    imeAction: ImeAction = ImeAction.Next,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        ),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                    tint = Palette.Muted,
                )
            }
        },
    )
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = Palette.Accent,
            contentColor = Palette.OnAccent,
            disabledContainerColor = Palette.SurfaceHi,
            disabledContentColor = Palette.Muted,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Palette.Danger,
    )
}

// ---- helpers ------------------------------------------------------------

private class ImportOutcome(val added: Int, val error: String?)

/** Reads a SAF document as UTF-8 text, or null if it cannot be read. */
private fun readTextDocument(context: Context, uri: Uri): String? = runCatching {
    val stream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
    stream.bufferedReader().use { it.readText() }
}.getOrNull()

/** Original display name for an import URI; used only for encrypted metadata. */
private fun displayNameOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && !cursor.isNull(column)) cursor.getString(column) else null
            } else {
                null
            }
        }
}.getOrNull()?.takeIf { it.isNotBlank() }

/**
 * Copies each SAF URI into a scratch file under [AppDirs.work], encrypts it,
 * then deletes the scratch. Runs on IO. Reports `done`/`total` plus an overall
 * fraction for the progress dialog. Source names never reach the index.
 */
private suspend fun encryptImports(
    context: Context,
    uris: List<Uri>,
    store: VaultStore,
    onProgress: (done: Int, total: Int, fraction: Float) -> Unit,
): ImportOutcome {
    var added = 0
    var lastError: String? = null
    for ((index, uri) in uris.withIndex()) {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val isVideo = mime.startsWith("video/")
        val originalName = displayNameOf(context, uri)
        val extension = originalName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && it.length <= 8 }
            ?: if (isVideo) "mp4" else "jpg"
        val scratch = File(
            AppDirs.work,
            "vault_import_${UUID.randomUUID().toString().replace("-", "")}.$extension",
        )
        try {
            val input = context.contentResolver.openInputStream(uri)
            if (input == null) {
                lastError = "有文件无法读取"
            } else {
                input.use { source ->
                    scratch.outputStream().use { output -> source.copyTo(output) }
                }
                store.add(scratch, isVideo, onProgress = { value ->
                    val fraction = (index + value.coerceIn(0f, 1f)) / uris.size.toFloat()
                    onProgress(index + 1, uris.size, fraction)
                })
                added += 1
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            lastError = "加密失败，请重试"
        } finally {
            scratch.delete()
        }
    }
    return ImportOutcome(added, lastError)
}
