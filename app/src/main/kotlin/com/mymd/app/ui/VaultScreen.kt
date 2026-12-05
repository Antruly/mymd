package com.mymd.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.mymd.app.crypto.BiometricPromptResult
import com.mymd.app.crypto.BiometricToggle
import com.mymd.app.crypto.BiometricUnlockState
import com.mymd.app.crypto.WrongCredentialsException
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultBackup
import com.mymd.app.data.VaultImportItem
import com.mymd.app.data.VaultImportProgress
import com.mymd.app.data.VaultImportRules
import com.mymd.app.data.VaultImportStatus
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.VaultEntry
import com.mymd.app.model.VaultFolder
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.a11yLabel
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

private const val KEY_EXPORT_MIME = "text/plain"
private const val BACKUP_MIME = "application/zip"
private const val MIN_PASSWORD_LENGTH = 6
private const val FAIL_LOCK_MILLIS = 5_000L
private const val THUMB_MAX_PX = 256
private const val THUMB_CACHE_SIZE = 24
private const val THUMB_MAX_BYTES = 64L * 1024L * 1024L

/** Photo picker cap for one 加密导入 batch (issue #34). */
private const val MAX_ALBUM_PICKS = 10
private const val COPY_BUFFER_SIZE = 64 * 1024

/** SAF filter for 从文件. */
private val VAULT_FILE_MIME_TYPES =
    arrayOf("video/*", "image/*", "audio/*")

/** `MyMD-密钥-<yyyyMMdd-HHmmss>.mymdkey`; never includes key material. */
internal fun keyExportFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    return "MyMD-密钥-$stamp.mymdkey"
}

/** `MyMD-备份-<yyyyMMdd-HHmmss>.zip`; contents are ciphertext only. */
internal fun backupFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    return "MyMD-备份-$stamp.zip"
}

/**
 * Key export dialog shared by the vault and settings screens. Offers
 * `保存到文件…` through SAF `CreateDocument` and `分享` through an
 * `ACTION_SEND` chooser carrying the key text. The key text is never logged
 * and never written outside the URI the user picks.
 */
@Composable
internal fun KeyExportDialog(
    text: String,
    snackbarHostState: SnackbarHostState,
    onDismiss: () -> Unit,
    onExported: () -> Unit = {},
    onPickerActive: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingSave by remember { mutableStateOf(false) }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(KEY_EXPORT_MIME),
    ) { uri ->
        pendingSave = false
        onPickerActive(false)
        if (uri == null) return@rememberLauncherForActivityResult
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
                onDismiss()
                snackbarHostState.showSnackbar("密钥已保存")
            } else {
                snackbarHostState.showSnackbar("导出失败")
            }
        }
    }

    fun shareKey() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = KEY_EXPORT_MIME
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "MyMD 密钥")
        }
        val chooser = Intent.createChooser(send, "分享密钥")
        onPickerActive(true)
        val launched = runCatching { context.startActivity(chooser) }.isSuccess
        if (!launched) {
            onPickerActive(false)
            scope.launch { snackbarHostState.showSnackbar("没有可用的分享应用") }
            return
        }
        onExported()
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 20.dp),
            ) {
                Text(
                    text = "导出密钥",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "保存为文件或分享到其它应用。密钥丢失后保险箱文件无法恢复。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = {
                        if (pendingSave) return@Button
                        pendingSave = true
                        onPickerActive(true)
                        createDocument.launch(keyExportFileName())
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ControlHeight.md),
                    shape = Radii.controlShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Accent,
                        contentColor = Palette.OnAccent,
                    ),
                ) {
                    Text("保存到文件…")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { shareKey() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ControlHeight.md),
                    shape = Radii.controlShape,
                    border = BorderStroke(1.dp, Palette.Line),
                ) {
                    Text("分享", color = Palette.Ink)
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

/** Vault entry point: create / unlock / unlocked folders and entries. Locks on dispose. */
@Composable
fun VaultScreen(store: VaultStore, repository: MediaRepository) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val unlocked by store.unlocked.collectAsState()
    var vaultExists by remember { mutableStateOf(store.hasVault()) }
    var localKey by remember { mutableStateOf(store.localKeyAvailable()) }
    // Biometric unlock: availability is re-checked on every vault entry and
    // on resume, so a fingerprint enrolled in system settings shows up.
    var biometricAvailable by remember { mutableStateOf(false) }
    var biometricEnrolled by remember { mutableStateOf(false) }
    val biometricPrompt = rememberBiometricPromptRunner()
    var entries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    var folders by remember { mutableStateOf<List<VaultFolder>>(emptyList()) }
    var currentFolderId by remember { mutableStateOf<String?>(null) }
    var trashedCount by remember { mutableIntStateOf(0) }
    val vaultUi = remember { com.mymd.app.data.VaultUiPrefs(context) }
    val entryHidden by vaultUi.hidden.collectAsState()
    val thumbnails = remember { VaultThumbnailCache() }

    // One-time post-creation export dialog.
    var createKeyText by remember { mutableStateOf<String?>(null) }
    var createKeyExported by remember { mutableStateOf(false) }
    // Key text while the export dialog is open; never persisted or logged.
    var keyExportText by remember { mutableStateOf<String?>(null) }

    var pendingDelete by remember { mutableStateOf<VaultEntry?>(null) }
    var pendingEdit by remember { mutableStateOf<VaultEntry?>(null) }
    var pendingMove by remember { mutableStateOf<VaultEntry?>(null) }
    var pendingMoveOut by remember { mutableStateOf<VaultEntry?>(null) }
    var pendingExport by remember { mutableStateOf<VaultEntry?>(null) }
    var pendingFolderDelete by remember { mutableStateOf<VaultFolder?>(null) }
    var pendingRename by remember { mutableStateOf<VaultFolder?>(null) }
    var createFolderOpen by remember { mutableStateOf(false) }
    var confirmKeySwitch by remember { mutableStateOf(false) }
    var keysOpen by remember { mutableStateOf(false) }
    var ConfirmKeyAdd by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<List<Pair<String, android.net.Uri>>>(emptyList()) }

    // Keep the original after encrypting unless the user turns this off.
    var deleteOriginal by remember { mutableStateOf(true) }
    var importSourceOpen by remember { mutableStateOf(false) }

    var libraryPickerOpen by remember { mutableStateOf(false) }
    var libraryItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var libraryLoading by remember { mutableStateOf(false) }
    var librarySelection by remember { mutableStateOf<Set<String>>(emptySet()) }

    var pendingBackup by remember { mutableStateOf<File?>(null) }
    var progressState by remember { mutableStateOf<VaultProgress?>(null) }
    var progressJob by remember { mutableStateOf<Job?>(null) }
    // Per-file queue shown by the 加密导入 progress sheet (issue #34).
    var importQueue by remember { mutableStateOf<List<VaultImportItem>>(emptyList()) }
    var importStartedAt by remember { mutableStateOf(0L) }
    var importProgress by remember { mutableStateOf<VaultImportProgress?>(null) }
    // Set by the sheet's cancel, polled between files so the current one finishes.
    var importCancel by remember { mutableStateOf(false) }

    // A SAF picker or share chooser pauses our activity; do not treat that as
    // "left the page" while it is in front.
    var awaitingPicker by remember { mutableStateOf(false) }

    // Pure enable/unlock rules live in BiometricUnlockState; this only hooks
    // them to the store and the prompt.
    val biometricState = remember(store) {
        BiometricUnlockState(
            available = { biometricAvailable },
            enrolled = { biometricEnrolled },
            forget = {
                store.clearBiometric()
                biometricEnrolled = false
            },
        )
    }

    fun refreshBiometricState() {
        biometricAvailable = biometricUnlockAvailable(context)
        biometricEnrolled = store.biometricEnrollmentPresent()
    }

    /**
     * Enabling: the switch itself only asks for a prompt. The sealed copy is
     * written after the prompt succeeds; a cancel/failure deletes the fresh
     * Keystore key so no half-enabled state is left behind.
     */
    fun toggleBiometric(wanted: Boolean) {
        when (val step = biometricState.setEnabled(wanted, unlocked)) {
            BiometricToggle.NEEDS_PROMPT -> {
                val cipher = store.biometricEncryptCipher()
                val runner = biometricPrompt
                if (cipher == null || runner == null) {
                    refreshBiometricState()
                    scope.launch {
                        snackbarHostState.showSnackbar(BiometricUnlockState.FAILED_MESSAGE)
                    }
                    return
                }
                runner.authenticate(
                    cipher = cipher,
                    title = "开启指纹解锁",
                    subtitle = "验证指纹后即可用指纹打开保险箱",
                ) { result, authorized ->
                    val outcome = biometricState.onEnablePrompt(result) {
                        store.completeBiometricEnrollment(authorized ?: cipher)
                    }
                    refreshBiometricState()
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            BiometricUnlockState.toggleMessage(outcome),
                        )
                    }
                }
            }
            else -> {
                refreshBiometricState()
                scope.launch {
                    snackbarHostState.showSnackbar(BiometricUnlockState.toggleMessage(step))
                }
            }
        }
    }

    /**
     * Unlocking: the prompt authorizes the cipher first, then the sealed
     * master+KEK is opened exactly like a password unlock. Any failure leaves
     * the password field in place with 指纹未通过，请输入密码.
     */
    fun unlockWithBiometric(onMessage: (String?) -> Unit) {
        val cipher = store.biometricDecryptCipher()
        val runner = biometricPrompt
        if (cipher == null || runner == null) {
            refreshBiometricState()
            onMessage(BiometricUnlockState.FALLBACK_MESSAGE)
            return
        }
        runner.authenticate(
            cipher = cipher,
            title = "指纹解锁",
            subtitle = "触摸传感器以打开保险箱",
        ) { result, authorized ->
            if (result != BiometricPromptResult.SUCCESS) {
                refreshBiometricState()
                onMessage(biometricState.unlockMessage(result))
                return@authenticate
            }
            scope.launch {
                val opened = withContext(Dispatchers.IO) {
                    runCatching { store.unlockWithBiometric(authorized ?: cipher) }
                        .getOrDefault(false)
                }
                if (!opened) {
                    refreshBiometricState()
                    onMessage(biometricState.unlockStorageFailure())
                }
            }
        }
    }

    suspend fun refresh() {
        // Blobs without an index row can appear after an interrupted import or
        // an index restore; re-attach them instead of losing data.
        // Keep a ciphertext copy in Downloads so an uninstall cannot lose it.
        runCatching { com.mymd.app.data.VaultAutoBackup.runIfNeeded(context, store) }
        val recovered = runCatching { store.recoverOrphans() }.getOrDefault(0)
        if (recovered > 0) snackbarHostState.showSnackbar("已恢复 $recovered 个未索引的加密文件")
        trashedCount = runCatching { store.trashedEntries().size }.getOrDefault(0)
        val loadedFolders = runCatching { store.folders() }.getOrDefault(emptyList())
        val loadedEntries = runCatching { store.entries() }.getOrDefault(emptyList())
        folders = loadedFolders
        entries = loadedEntries
        val open = currentFolderId
        if (open != null && loadedFolders.none { it.id == open }) currentFolderId = null
        vaultExists = store.hasVault()
        localKey = store.localKeyAvailable()
    }

    LaunchedEffect(unlocked) {
        if (unlocked) {
            refresh()
        } else {
            entries = emptyList()
            folders = emptyList()
            currentFolderId = null
            librarySelection = emptySet()
            thumbnails.clear()
        }
        refreshBiometricState()
    }

    // Leaving the page locks the vault, except when moving straight into the
    // player so the playback session keeps its KEK. Any other exit (back,
    // settings, home, app close) zeroes the session and in-memory key.
    DisposableEffect(Unit) {
        onDispose {
            thumbnails.clear()
            if (!state.screen.keepsVaultUnlocked()) store.lock()
        }
    }

    // Backgrounding the page (home button, recents) locks it too, unless a
    // system file picker or share chooser is what pushed us out. Coming back
    // clears that exemption so the next background locks as usual.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!awaitingPicker) {
                        // Screen lock / app switch: drop the session and leave the
                        // vault entirely, do not sit on an unlock screen.
                        store.lock()
                        state.home()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    awaitingPicker = false
                    // A fingerprint may have been enrolled or removed in
                    // system settings while we were in the background.
                    refreshBiometricState()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun applyImportOutcome(outcome: ImportOutcome) {
        if (outcome.added > 0) refresh()
        snackbarHostState.showSnackbar(importMessage(outcome))
    }

    fun launchProgress(
        initialLabel: String,
        title: String,
        work: suspend () -> Unit,
    ) {
        if (progressJob != null) return
        val job = scope.launch {
            progressState = VaultProgress(title, 0f, initialLabel)
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: CancellationException) {
                // The user closed the dialog; the work stops at the next check.
            } catch (t: Throwable) {
                snackbarHostState.showSnackbar("操作失败，请重试")
            } finally {
                progressState = null
                progressJob = null
            }
        }
        progressJob = job
    }

    // SAF: replace / import a `.mymdkey` text file.
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        awaitingPicker = false
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "restore.zip")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    }
                    store.restoreBackupInto(tmp)
                    tmp.delete()
                }.isSuccess
            }
            if (ok) {
                vaultExists = store.hasVault()
                snackbarHostState.showSnackbar("已恢复，请导入密钥并解锁")
                refresh()
            } else {
                snackbarHostState.showSnackbar("备份文件无效")
            }
        }
    }

    val keyFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        awaitingPicker = false
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readTextDocument(context, uri) }
            val imported = text != null && withContext(Dispatchers.IO) {
                store.addKeyFromText(text, "导入的密钥") != null
            }
            if (imported) {
                localKey = store.localKeyAvailable()
                snackbarHostState.showSnackbar("密钥已加载")
            } else {
                snackbarHostState.showSnackbar("密钥文件无效")
            }
        }
    }
    LaunchedEffect(ConfirmKeyAdd) {
        if (ConfirmKeyAdd) {
            ConfirmKeyAdd = false
            awaitingPicker = true
            keyFileLauncher.launch(arrayOf("text/*", "application/octet-stream"))
        }
    }

    // Photo-picker originals can only be deleted after a system consent dialog,
    // so the batch outcome is parked here for the denial toast.
    val deleteConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        awaitingPicker = false
        val batch = pendingConsentOutcome
        val granted = result.resultCode == android.app.Activity.RESULT_OK
        pendingConsentOutcome = null
        if (granted) {
            // The system deletes the approved items itself.
            scope.launch { snackbarHostState.showSnackbar("已删除原文件") }
        } else if (batch != null && VaultImportRules.originalsKept(batch.deleteRequested, false)) {
            scope.launch { snackbarHostState.showSnackbar(VaultImportRules.ORIGINAL_KEPT) }
        }
    }

    fun startImportPicked(uris: List<Uri>, fromPhotoPicker: Boolean) {
        if (uris.isEmpty()) return
        val folderId = currentFolderId
        val removeSources = deleteOriginal
        importCancel = false
        importQueue = uris.map { uri -> describeImportUri(context, uri, fromPhotoPicker) }
        importStartedAt = System.currentTimeMillis()
        importProgress = VaultImportRules.progress(importQueue, 0L)
        scope.launch {
            // runVaultImport hops to IO for each file; UI state updates here.
            val outcome = runVaultImport(
                context = context,
                uris = uris,
                fromPhotoPicker = fromPhotoPicker,
                store = store,
                folderId = folderId,
                deleteOriginal = removeSources,
                isCancelled = { importCancel },
                onState = { index, item ->
                    importQueue = importQueue.toMutableList().also { it[index] = item }
                    importProgress = VaultImportRules.progress(
                        importQueue,
                        System.currentTimeMillis() - importStartedAt,
                    )
                },
                onFileProgress = { value ->
                    val index = importQueue.indexOfFirst {
                        it.status == VaultImportStatus.ENCRYPTING
                    }
                    if (index >= 0) {
                        importQueue = importQueue.toMutableList().also {
                            it[index] = it[index].copy(progress = value)
                        }
                        importProgress = VaultImportRules.progress(
                            importQueue,
                            System.currentTimeMillis() - importStartedAt,
                        )
                    }
                },
            )
            applyImportOutcome(outcome)
            importProgress = null
            importQueue = emptyList()
            // Photo-picker originals need one MediaStore consent prompt.
            val consent = outcome.consentUris.mapNotNull { mediaStoreUriOf(context, it) }
            if (consent.isNotEmpty()) {
                awaitingPicker = true
                requestDeleteConsent(context, deleteConsentLauncher, consent, outcome) {
                    awaitingPicker = false
                    scope.launch { snackbarHostState.showSnackbar(VaultImportRules.ORIGINAL_KEPT) }
                }
            } else if (outcome.consentUris.isNotEmpty()) {
                // Picker URIs on a platform without consent support: keep them.
                snackbarHostState.showSnackbar(VaultImportRules.ORIGINAL_KEPT)
            }
        }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_ALBUM_PICKS),
    ) { uris ->
        awaitingPicker = false
        startImportPicked(uris, fromPhotoPicker = true)
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        awaitingPicker = false
        startImportPicked(uris, fromPhotoPicker = false)
    }

    val backupSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME),
    ) { uri ->
        awaitingPicker = false
        val file = pendingBackup
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        launchProgress("正在保存备份", "正在保存备份") {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: return@runCatching false
                    out.use { target ->
                        file.inputStream().use { source -> source.copyTo(target) }
                    }
                    true
                }.getOrDefault(false)
            }
            file.delete()
            pendingBackup = null
            withContext(Dispatchers.Main) {
                snackbarHostState.showSnackbar(if (ok) "备份已保存" else "保存失败")
            }
        }
    }

    val backupShareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        awaitingPicker = false
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        awaitingPicker = false
        if (uri == null) return@rememberLauncherForActivityResult
        launchProgress("正在导入备份", "正在导入备份") {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    AppDirs.ensure()
                    val temp = File(
                        AppDirs.work,
                        "backup-import-${UUID.randomUUID().toString().replace("-", "")}.zip",
                    )
                    try {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("unreadable backup")
                        input.use { source ->
                            temp.outputStream().use { target -> source.copyTo(target) }
                        }
                        VaultBackup(store).import(temp) { value ->
                            progressState = VaultProgress(
                                "正在导入备份",
                                value.coerceIn(0f, 1f),
                                "正在合并备份",
                            )
                        }
                    } finally {
                        temp.delete()
                    }
                }
            }
            withContext(Dispatchers.Main) {
                refresh()
                outcome.onSuccess { added ->
                    snackbarHostState.showSnackbar("已合并 $added 个条目")
                }.onFailure { error ->
                    if (error !is CancellationException) {
                        val message = if (error is WrongCredentialsException) {
                            VaultStore.MSG_BACKUP_KEY_MISMATCH
                        } else {
                            VaultStore.MSG_INVALID_BACKUP
                        }
                        snackbarHostState.showSnackbar(message)
                    }
                }
            }
        }
    }

    fun startBackup() {
        if (progressJob != null) return
        val job = scope.launch {
            progressState = VaultProgress("正在备份", 0f, "正在打包密文")
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    AppDirs.ensure()
                    // Drop stale archives from earlier attempts before writing.
                    AppDirs.work.listFiles()
                        ?.filter { it.name.startsWith("MyMD-备份-") && it.name.endsWith(".zip") }
                        ?.forEach { it.delete() }
                    val target = File(AppDirs.work, backupFileName())
                    VaultBackup(store).export(target) { value ->
                        progressState = VaultProgress("正在备份", value, "正在打包密文")
                    }
                    target
                }
            }
            progressState = null
            progressJob = null
            outcome.onSuccess { pendingBackup = it }
                .onFailure { error ->
                    if (error !is CancellationException) {
                        snackbarHostState.showSnackbar("备份失败")
                    }
                }
        }
        progressJob = job
    }

    fun shareBackup(file: File) {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            scope.launch { snackbarHostState.showSnackbar("分享失败") }
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = BACKUP_MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "MyMD 备份")
            clipData = ClipData.newRawUri("MyMD backup", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享备份").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pendingBackup = null
        awaitingPicker = true
        val launched = runCatching { backupShareLauncher.launch(chooser) }.isSuccess
        if (!launched) {
            awaitingPicker = false
            scope.launch { snackbarHostState.showSnackbar("分享失败") }
        }
    }

    fun moveOutToOrigin(entry: VaultEntry) {
        if (progressJob != null) return
        val job = scope.launch {
            progressState = VaultProgress("正在移出保险箱", 0f, "正在解密到原目录")
            val outcome = withContext(Dispatchers.IO) { runCatching { store.restoreEntry(entry) } }
            progressState = null
            progressJob = null
            outcome.onSuccess { file ->
                refresh()
                snackbarHostState.showSnackbar("已恢复到 ${displayPath(file)}")
            }.onFailure { error ->
                if (error !is CancellationException) {
                    snackbarHostState.showSnackbar("移出失败")
                }
            }
        }
        progressJob = job
    }

    fun exportToChosen(entry: VaultEntry, treeUri: Uri) {
        if (progressJob != null) return
        val job = scope.launch {
            progressState = VaultProgress("正在移出保险箱", 0f, "正在解密并写入所选目录")
            val outcome = withContext(Dispatchers.IO) { runCatching { store.exportTo(entry, treeUri) } }
            progressState = null
            progressJob = null
            outcome.onSuccess {
                snackbarHostState.showSnackbar("已保存到你选择的目录")
            }.onFailure { error ->
                if (error !is CancellationException) {
                    snackbarHostState.showSnackbar("保存失败")
                }
            }
        }
        progressJob = job
    }

    val exportTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        awaitingPicker = false
        val entry = pendingExport
        pendingExport = null
        if (uri == null || entry == null) return@rememberLauncherForActivityResult
        exportToChosen(entry, uri)
    }

    fun openAlbumPicker() {
        awaitingPicker = true
        albumLauncher.launch(
            androidx.activity.result.PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageAndVideo,
            ),
        )
    }

    fun openLibraryPicker() {        librarySelection = emptySet()
        libraryPickerOpen = true
        if (libraryLoading) return
        scope.launch {
            libraryLoading = true
            libraryItems = withContext(Dispatchers.IO) {
                repository.listVideos() + repository.listPhotos()
            }
            libraryLoading = false
        }
    }

    BackHandler(enabled = unlocked && currentFolderId != null) {
        currentFolderId = null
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
                    onRestore = {
                        awaitingPicker = true
                        restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    },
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
                    onChooseKeyFile = { confirmKeySwitch = true },
                    onManageKeys = { keysOpen = true },
                    keyCount = store.keys().size,
                    onPasteKey = { text ->
                        scope.launch {
                            val imported = withContext(Dispatchers.IO) {
                                store.importKeyText(text)
                            }
                            if (imported) {
                                localKey = store.localKeyAvailable()
                                snackbarHostState.showSnackbar("密钥已更换：可切回原密钥查看旧文件")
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
                    showBiometric = biometricState.buttonVisible(),
                    onBiometricUnlock = { onMessage -> unlockWithBiometric(onMessage) },
                )
                else -> UnlockedVaultContent(
                    store = store,
                    entryHidden = entryHidden,
                    onToggleHidden = { vaultUi.setHidden(!entryHidden) },
                    biometricAvailable = biometricAvailable,
                    biometricEnabled = biometricEnrolled,
                    onToggleBiometric = { wanted -> toggleBiometric(wanted) },
                    trashCount = trashedCount,
                    onOpenTrash = { state.go(Screen.VaultTrash) },
                    folders = folders,
                    entries = entries,
                    currentFolderId = currentFolderId,
                    thumbnails = thumbnails,
                    onRoot = { currentFolderId = null },
                    onOpenFolder = { currentFolderId = it.id },
                    onRenameFolder = { pendingRename = it },
                    onDeleteFolder = { pendingFolderDelete = it },
                    onCreateFolder = { createFolderOpen = true },
                    onImport = { importSourceOpen = true },
                    onBackup = { startBackup() },
                    onImportBackup = {
                        awaitingPicker = true
                        backupImportLauncher.launch(
                            arrayOf("application/zip", "application/octet-stream"),
                        )
                    },
                    onExportKey = {
                        val text = store.exportKeyText()
                        if (text == null) {
                            scope.launch { snackbarHostState.showSnackbar("未加载密钥") }
                        } else {
                            keyExportText = text
                        }
                    },
                    onOpenEntry = { mediaEntries, index ->
                        state.go(Screen.VaultMedia(mediaEntries, index))
                    },
                    onEditEntry = { pendingEdit = it },
                    onMoveEntry = { pendingMove = it },
                    onMoveOutEntry = { pendingMoveOut = it },
                    onDeleteEntry = { pendingDelete = it },
                )
            }
        }

        if (keysOpen) {
            val keys = store.keys()
            val active = store.activeKeyId()
            AlertDialog(
                onDismissRequest = { keysOpen = false },
                containerColor = Palette.SurfaceHi,
                titleContentColor = Palette.Ink,
                textContentColor = Palette.Muted,
                title = { Text("密钥库（${keys.size}）") },
                text = {
                    Column {
                        Text(
                            "每个密钥对应一套独立的保险箱；切换后需要输入该密钥的密码。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(10.dp))
                        keys.take(6).forEach { key ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        store.selectKey(key.id)
                                        keysOpen = false
                                        snackbarHostState.let { }
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.Key,
                                    contentDescription = null,
                                    tint = if (key.id == active) Palette.Accent else Palette.Muted,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = key.label,
                                    color = if (key.id == active) Palette.Accent else Palette.Ink,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 8.dp),
                                )
                                if (key.id == active) {
                                    Text("当前", color = Palette.Accent, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        ConfirmKeyAdd = true
                        keysOpen = false
                    }) { Text("导入密钥", color = Palette.Accent) }
                },
                dismissButton = {
                    TextButton(onClick = { keysOpen = false }) { Text("关闭", color = Palette.Muted) }
                },
            )
        }

        if (pendingRestore.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { pendingRestore = emptyList() },
                containerColor = Palette.SurfaceHi,
                titleContentColor = Palette.Ink,
                textContentColor = Palette.Muted,
                title = { Text("从备份恢复") },
                text = {
                    Column {
                        Text("选择一个下载目录里的备份（只含密文）。恢复后需要导入对应密钥并输入密码才能查看。")
                        Spacer(Modifier.height(8.dp))
                        pendingRestore.take(4).forEach { (name, uri) ->
                            Text(
                                text = name,
                                color = Palette.Accent,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pendingRestore = emptyList()
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val tmp = File(context.cacheDir, "restore.zip")
                                                    context.contentResolver.openInputStream(uri)?.use { input ->
                                                        tmp.outputStream().use { input.copyTo(it) }
                                                    }
                                                    store.restoreBackupInto(tmp)
                                                    tmp.delete()
                                                }.isSuccess
                                            }
                                            if (ok) {
                                                vaultExists = store.hasVault()
                                                snackbarHostState.showSnackbar("已恢复，请导入密钥并解锁")
                                                refresh()
                                            } else {
                                                snackbarHostState.showSnackbar("备份文件无效")
                                            }
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { pendingRestore = emptyList() }) {
                        Text("取消", color = Palette.Muted)
                    }
                },
            )
        }

        if (confirmKeySwitch) {
            AlertDialog(
                onDismissRequest = { confirmKeySwitch = false },
                containerColor = Palette.SurfaceHi,
                titleContentColor = Palette.Ink,
                textContentColor = Palette.Muted,
                title = { Text("更换密钥？") },
                text = {
                    Text(
                        "更换后，用新密钥只能看到它自己的条目；\n" +
                            "当前密钥下的加密文件不会被删除，但暂时不可见。\n" +
                            "切回原密钥并输入原密码即可重新查看。\n\n" +
                            "建议先导出当前密钥再更换。",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmKeySwitch = false
                        awaitingPicker = true
                        keyFileLauncher.launch(arrayOf("text/*", "application/octet-stream"))
                    }) { Text("继续更换", color = Palette.Accent) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmKeySwitch = false }) { Text("取消", color = Palette.Muted) }
                },
            )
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
            onExport = { keyExportText = text },
            onDismiss = { if (createKeyExported) createKeyText = null },
        )
    }

    keyExportText?.let { text ->
        KeyExportDialog(
            text = text,
            snackbarHostState = snackbarHostState,
            onDismiss = { keyExportText = null },
            onExported = { createKeyExported = true },
            onPickerActive = { awaitingPicker = it },
        )
    }

    if (createFolderOpen) {
        FolderNameDialog(
            title = "新建文件夹",
            confirmLabel = "创建",
            onDismiss = { createFolderOpen = false },
            onConfirm = { name ->
                createFolderOpen = false
                scope.launch {
                    runCatching { store.createFolder(name) }
                        .onFailure { snackbarHostState.showSnackbar("创建失败") }
                    refresh()
                }
            },
        )
    }

    pendingRename?.let { folder ->
        FolderNameDialog(
            title = "重命名文件夹",
            confirmLabel = "保存",
            initial = folder.name,
            onDismiss = { pendingRename = null },
            onConfirm = { name ->
                pendingRename = null
                scope.launch {
                    runCatching { store.renameFolder(folder.id, name) }
                        .onFailure { snackbarHostState.showSnackbar("重命名失败") }
                    refresh()
                }
            },
        )
    }

    pendingFolderDelete?.let { folder ->
        val count = VaultStore.liveFolderEntryCount(entries, folder.id)
        AlertDialog(
            onDismissRequest = { pendingFolderDelete = null },
            containerColor = Palette.Surface,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("删除文件夹") },
            text = { Text("将删除文件夹「${folder.name}」及其中 $count 个条目，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingFolderDelete = null
                    scope.launch {
                        runCatching { store.deleteFolder(folder.id, deleteContents = true) }
                            .onFailure { snackbarHostState.showSnackbar("删除失败") }
                        refresh()
                    }
                }) {
                    Text("删除", color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFolderDelete = null }) {
                    Text("取消", color = Palette.Muted)
                }
            },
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

    pendingMove?.let { target ->
        MoveEntryDialog(
            entry = target,
            folders = folders,
            onDismiss = { pendingMove = null },
            onMove = { folderId ->
                pendingMove = null
                scope.launch {
                    runCatching { store.moveEntry(target, folderId) }
                        .onFailure { snackbarHostState.showSnackbar("移动失败") }
                    refresh()
                }
            },
        )
    }

    pendingEdit?.let { target ->
        VaultEditSheet(
            entry = target,
            onDismiss = { pendingEdit = null },
            onMode = { mode ->
                pendingEdit = null
                state.go(Screen.VaultEdit(target, mode))
            },
        )
    }

    pendingMoveOut?.let { target ->
        MoveOutSheet(
            entry = target,
            onRestoreToOrigin = {
                pendingMoveOut = null
                moveOutToOrigin(target)
            },
            onChooseDirectory = {
                pendingMoveOut = null
                pendingExport = target
                awaitingPicker = true
                exportTreeLauncher.launch(null)
            },
            onDismiss = { pendingMoveOut = null },
        )
    }

    pendingBackup?.let { file ->
        BackupReadyDialog(
            fileName = file.name,
            onSave = {
                awaitingPicker = true
                backupSaveLauncher.launch(backupFileName())
            },
            onShare = { shareBackup(file) },
            onDismiss = {
                file.delete()
                pendingBackup = null
            },
        )
    }

    if (importSourceOpen) {
        ImportSourceSheet(
            deleteOriginal = deleteOriginal,
            onToggleDeleteOriginal = { deleteOriginal = it },
            onAlbum = {
                importSourceOpen = false
                openAlbumPicker()
            },
            onFiles = {
                importSourceOpen = false
                awaitingPicker = true
                importLauncher.launch(VAULT_FILE_MIME_TYPES)
            },
            onLibrary = {
                importSourceOpen = false
                openLibraryPicker()
            },
            onDismiss = { importSourceOpen = false },
        )
    }

    if (libraryPickerOpen) {
        LibraryPickerDialog(
            items = libraryItems,
            loading = libraryLoading,
            selected = librarySelection,
            deleteOriginal = deleteOriginal,
            onToggleDeleteOriginal = { deleteOriginal = it },
            onToggleItem = { item ->
                val key = item.file.absolutePath
                librarySelection = if (key in librarySelection) {
                    librarySelection - key
                } else {
                    librarySelection + key
                }
            },
            onSelectAll = {
                librarySelection = if (librarySelection.size == libraryItems.size) {
                    emptySet()
                } else {
                    libraryItems.map { it.file.absolutePath }.toSet()
                }
            },
            onDismiss = {
                libraryPickerOpen = false
                librarySelection = emptySet()
            },
            onConfirm = {
                val chosen = libraryItems.filter { it.file.absolutePath in librarySelection }
                libraryPickerOpen = false
                librarySelection = emptySet()
                if (chosen.isEmpty()) return@LibraryPickerDialog
                val folderId = currentFolderId
                val removeSources = deleteOriginal
                launchProgress("正在加密 0/${chosen.size}", "正在加密") {
                    val outcome = importFromLibrary(
                        items = chosen,
                        store = store,
                        repository = repository,
                        folderId = folderId,
                        deleteOriginal = removeSources,
                        onProgress = { done, total, fraction ->
                            progressState = VaultProgress("正在加密", fraction, "正在加密 $done/$total")
                        },
                    )
                    withContext(Dispatchers.Main) { applyImportOutcome(outcome) }
                }
            },
        )
    }

    progressState?.let { current ->
        VaultProgressDialog(
            state = current,
            onCancel = {
                progressJob?.cancel()
                progressJob = null
                progressState = null
            },
        )
    }

    importProgress?.let { progress ->
        VaultImportProgressDialog(
            items = importQueue,
            progress = progress,
            onCancel = { importCancel = true },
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
private fun CreateVaultContent(onRestore: () -> Unit, onCreate: (String) -> Unit) {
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
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRestore) {
            Text("从下载目录的备份恢复", color = Palette.Accent)
        }
        Spacer(Modifier.height(6.dp))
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
    onManageKeys: () -> Unit,
    keyCount: Int,
    onChooseKeyFile: () -> Unit,
    onPasteKey: (String) -> Unit,
    onUnlock: (password: String, onWrong: () -> Unit) -> Unit,
    showBiometric: Boolean,
    onBiometricUnlock: (onMessage: (String?) -> Unit) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var wrongCount by remember { mutableIntStateOf(0) }
    var lockUntil by remember { mutableStateOf(0L) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var error by remember { mutableStateOf(false) }
    var biometricMessage by remember { mutableStateOf<String?>(null) }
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

        TextButton(onClick = onManageKeys) {
            Text("密钥库 · $keyCount 个", color = Palette.Accent, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(4.dp))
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
                colors = SwitchDefaults.colors(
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
                shape = Radii.controlShape,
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
        if (showBiometric) {
            BiometricUnlockButton(onTap = { onBiometricUnlock { biometricMessage = it } })
            Spacer(Modifier.height(16.dp))
        }
        PasswordField(
            value = password,
            onValueChange = {
                password = it
                error = false
                biometricMessage = null
            },
            label = "密码",
            visible = showPassword,
            onToggleVisible = { showPassword = !showPassword },
            imeAction = ImeAction.Done,
        )
        if (error) {
            Spacer(Modifier.height(6.dp))
            ErrorText("密码或密钥不正确")
        } else if (biometricMessage != null) {
            Spacer(Modifier.height(6.dp))
            ErrorText(biometricMessage!!)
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
    store: VaultStore,
    entryHidden: Boolean,
    onToggleHidden: () -> Unit,
    biometricAvailable: Boolean,
    biometricEnabled: Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    trashCount: Int,
    onOpenTrash: () -> Unit,
    folders: List<VaultFolder>,
    entries: List<VaultEntry>,
    currentFolderId: String?,
    thumbnails: VaultThumbnailCache,
    onRoot: () -> Unit,
    onOpenFolder: (VaultFolder) -> Unit,
    onRenameFolder: (VaultFolder) -> Unit,
    onDeleteFolder: (VaultFolder) -> Unit,
    onCreateFolder: () -> Unit,
    onImport: () -> Unit,
    onBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onExportKey: () -> Unit,
    onOpenEntry: (entries: List<VaultEntry>, index: Int) -> Unit,
    onEditEntry: (VaultEntry) -> Unit,
    onMoveEntry: (VaultEntry) -> Unit,
    onMoveOutEntry: (VaultEntry) -> Unit,
    onDeleteEntry: (VaultEntry) -> Unit,
) {
    val visibleFolders = if (currentFolderId == null) folders else emptyList()
    // Recycle-bin entries stay out of the grid and every folder count.
    val visibleEntries = VaultStore.visibleVaultEntries(entries, currentFolderId)
    val currentFolder = folders.firstOrNull { it.id == currentFolderId }
    val isEmpty = visibleFolders.isEmpty() && visibleEntries.isEmpty()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            VaultActionBar(
                showFolderAction = currentFolderId == null,
                onCreateFolder = onCreateFolder,
                onBackup = onBackup,
                onImportBackup = onImportBackup,
                onExportKey = onExportKey,
                onOpenTrash = onOpenTrash,
                trashCount = trashCount,
                entryHidden = entryHidden,
                onToggleHidden = onToggleHidden,
            )
            if (biometricAvailable) {
                BiometricSettingRow(
                    enabled = biometricEnabled,
                    onToggle = onToggleBiometric,
                )
                Text(
                    text = "指纹仅用于代替密码 · 密钥仍在本机 Keystore 中加密保存",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(start = 18.dp),
                )
            }
            if (currentFolder != null) {
                VaultBreadcrumb(name = currentFolder.name, onRoot = onRoot)
            }
            if (isEmpty) {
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
                        text = if (currentFolderId == null) "保险箱还是空的" else "这个文件夹还是空的",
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
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 2.dp,
                        bottom = 120.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (visibleFolders.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SectionLabel("文件夹")
                        }
                        items(visibleFolders, key = { "f:${it.id}" }) { folder ->
                            FolderCard(
                                folder = folder,
                                count = VaultStore.liveFolderEntryCount(entries, folder.id),
                                onClick = { onOpenFolder(folder) },
                                onRename = { onRenameFolder(folder) },
                                onDelete = { onDeleteFolder(folder) },
                            )
                        }
                        if (visibleEntries.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                SectionLabel("条目")
                            }
                        }
                    }
                    items(visibleEntries, key = { "e:${it.blobName}" }) { entry ->
                        VaultCard(
                            entry = entry,
                            store = store,
                            thumbnails = thumbnails,
                            onClick = {
                                onOpenEntry(visibleEntries, visibleEntries.indexOf(entry))
                            },
                            onEdit = { onEditEntry(entry) },
                            onMove = { onMoveEntry(entry) },
                            onMoveOut = { onMoveOutEntry(entry) },
                            onDelete = { onDeleteEntry(entry) },
                        )
                    }
                }
            }
        }

        AccentFab(
            text = "加密导入",
            icon = Icons.Filled.Add,
            onClick = onImport,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        )
    }
}

@Composable
private fun VaultActionBar(
    showFolderAction: Boolean,
    onCreateFolder: () -> Unit,
    onBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onExportKey: () -> Unit,
    onOpenTrash: () -> Unit,
    trashCount: Int,
    entryHidden: Boolean,
    onToggleHidden: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showFolderAction) {
            item {
                ActionTile("新建文件夹", Icons.Filled.CreateNewFolder, onCreateFolder)
            }
        }
        item { ActionTile("备份", Icons.Filled.Backup, onBackup) }
        item { ActionTile("导入备份", Icons.Filled.Restore, onImportBackup) }
        item { ActionTile("导出密钥", Icons.Filled.Key, onExportKey) }
        item {
            ActionTile(
                label = if (entryHidden) "入口已隐藏" else "隐藏入口",
                icon = if (entryHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                onClick = onToggleHidden,
            )
        }
        item {
            ActionTile(
                label = if (trashCount > 0) "回收站 $trashCount" else "回收站",
                icon = Icons.Filled.Delete,
                onClick = onOpenTrash,
            )
        }
    }
}

@Composable
private fun ActionTile(label: String, icon: ImageVector, onClick: () -> Unit) {
    GlassCard(
        corner = 16.dp,
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Palette.Accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VaultBreadcrumb(name: String, onRoot: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onRoot,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text("保险箱", color = Palette.Accent, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            text = "/",
            color = Palette.Muted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Text(
            text = name,
            color = Palette.Ink,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = Palette.Muted,
        modifier = Modifier.padding(start = 2.dp, top = 4.dp, bottom = 2.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderCard(
    folder: VaultFolder,
    count: Int,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(folder.id) { mutableStateOf(false) }
    Box {
        GlassCard(
            corner = 18.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .a11yButton("文件夹 " + folder.name + "，$count 个", onTap = onClick),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.Vault.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Folder,
                        contentDescription = null,
                        tint = Palette.Vault,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$count 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
                IconButton(
                    onClick = { menuOpen = true },
                    // 48 dp hit area for the small glyph (SPEC §16).
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "文件夹菜单 · " + folder.name,
                        tint = Palette.Muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text("重命名", color = Palette.Ink) },
                onClick = {
                    menuOpen = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text("删除文件夹", color = Palette.Danger) },
                onClick = {
                    menuOpen = false
                    onDelete()
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultCard(
    entry: VaultEntry,
    store: VaultStore,
    thumbnails: VaultThumbnailCache,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onMove: () -> Unit,
    onMoveOut: () -> Unit,
    onDelete: () -> Unit,
    onTrim: (() -> Unit)? = null,
    onMosaic: (() -> Unit)? = null,
    onExtractAudio: (() -> Unit)? = null,
    onExtractSilentVideo: (() -> Unit)? = null,
) {
    val tint = when {
        entry.isVideo -> Palette.Video
        entry.isAudio -> Palette.Audio
        else -> Palette.Photo
    }
    var menuOpen by remember(entry.blobName) { mutableStateOf(false) }
    var thumbnail by remember(entry.blobName) {
        mutableStateOf(thumbnails.get(entry.blobName))
    }

    // Load only while this card is on screen. The cache holds at most 24.
    LaunchedEffect(entry.blobName) {
        if (thumbnail != null) return@LaunchedEffect
        val loaded = loadVaultThumbnail(store, entry)
        if (loaded != null) {
            thumbnails.put(entry.blobName, loaded)
            thumbnail = loaded
        }
    }

    Box {
        GlassCard(
            corner = 18.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .a11yLabel("保险箱条目 " + entry.alias, onTap = onClick),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(tint.copy(alpha = 0.12f)),
            ) {
                val decoded = thumbnail
                if (decoded != null) {
                    Image(
                        bitmap = decoded.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(30.dp),
                    )
                }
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
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        // 48 dp hit area (SPEC §16); the chip still draws 30 dp.
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .a11yButton(
                            "条目菜单 · " + entry.alias,
                            onTap = { menuOpen = true },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.42f))
                            .clickable { menuOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = null,
                        tint = Palette.Ink,
                        modifier = Modifier.size(17.dp),
                    )
                    }
                }
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = Palette.Ink.copy(alpha = 0.75f),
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
                entry.originDir?.let { origin ->
                    Text(
                        text = "来自 ${originLabel(origin)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            DropdownMenuItem(
                text = { Text("播放", color = Palette.Ink) },
                onClick = {
                    menuOpen = false
                    onClick()
                },
            )
            DropdownMenuItem(
                text = { Text("编辑", color = Palette.Ink) },
                onClick = {
                    menuOpen = false
                    onEdit()
                },
            )
            onTrim?.let { action ->
                DropdownMenuItem(
                    text = { Text("剪辑", color = Palette.Ink) },
                    onClick = {
                        menuOpen = false
                        action()
                    },
                )
            }
            onMosaic?.let { action ->
                DropdownMenuItem(
                    text = { Text("马赛克", color = Palette.Ink) },
                    onClick = {
                        menuOpen = false
                        action()
                    },
                )
            }
            onExtractAudio?.let { action ->
                DropdownMenuItem(
                    text = { Text("提取音频", color = Palette.Ink) },
                    onClick = {
                        menuOpen = false
                        action()
                    },
                )
            }
            onExtractSilentVideo?.let { action ->
                DropdownMenuItem(
                    text = { Text("提取无声视频", color = Palette.Ink) },
                    onClick = {
                        menuOpen = false
                        action()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("移动到…", color = Palette.Ink) },
                onClick = {
                    menuOpen = false
                    onMove()
                },
            )
            DropdownMenuItem(
                text = { Text("移出保险箱", color = Palette.Ink) },
                onClick = {
                    menuOpen = false
                    onMoveOut()
                },
            )
            DropdownMenuItem(
                text = { Text("删除", color = Palette.Danger) },
                onClick = {
                    menuOpen = false
                    onDelete()
                },
            )
        }
    }
}

// ---- dialogs / fields ---------------------------------------------------

@Composable
private fun VaultEditSheet(
    entry: VaultEntry,
    onDismiss: () -> Unit,
    onMode: (VaultEditMode) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    text = "编辑「${entry.alias}」",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "解密后进入编辑器；结果会作为新的密文存入当前文件夹，原密文保留。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(14.dp))
                if (entry.isVideo) {
                    SourceOption(
                        icon = Icons.Filled.ContentCut,
                        title = "剪辑",
                        subtitle = "裁剪起止点，导出为新密文",
                        onClick = { onMode(VaultEditMode.TRIM) },
                    )
                    Spacer(Modifier.height(10.dp))
                    SourceOption(
                        icon = Icons.Filled.BlurOn,
                        title = "打码 / 贴纸 / 文字",
                        subtitle = "覆盖画面区域后导出",
                        onClick = { onMode(VaultEditMode.MOSAIC) },
                    )
                } else {
                    SourceOption(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "照片编辑",
                        subtitle = "马赛克、贴纸与文字",
                        onClick = { onMode(VaultEditMode.PHOTO) },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportSourceSheet(
    deleteOriginal: Boolean,
    onToggleDeleteOriginal: (Boolean) -> Unit,
    onAlbum: () -> Unit,
    onFiles: () -> Unit,
    onLibrary: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    text = "加密导入",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "选择来源，文件会加密后存入当前文件夹。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(14.dp))
                SourceOption(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "从相册",
                    subtitle = "系统照片选择器 · 最多 10 项图片与视频",
                    onClick = onAlbum,
                )
                Spacer(Modifier.height(10.dp))
                SourceOption(
                    icon = Icons.Filled.FolderOpen,
                    title = "从文件",
                    subtitle = "系统文件选择器，视频 / 图片 / 音频",
                    onClick = onFiles,
                )
                Spacer(Modifier.height(10.dp))
                SourceOption(
                    icon = Icons.Filled.PhotoLibrary,
                    title = "从媒体库选择",
                    subtitle = "MyMD 里的视频与照片",
                    onClick = onLibrary,
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "加密后删除原文件",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Ink,
                        )
                        Text(
                            text = "原文件只在加密成功后删除",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    }
                    Switch(
                        checked = deleteOriginal,
                        onCheckedChange = onToggleDeleteOriginal,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Palette.OnAccent,
                            checkedTrackColor = Palette.Accent,
                            uncheckedThumbColor = Palette.Muted,
                            uncheckedTrackColor = Palette.SurfaceHi,
                        ),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    GlassCard(
        corner = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Vault.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Palette.Vault,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.Ink,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        }
    }
}

@Composable
private fun LibraryPickerDialog(
    items: List<MediaItem>,
    loading: Boolean,
    selected: Set<String>,
    deleteOriginal: Boolean,
    onToggleDeleteOriginal: (Boolean) -> Unit,
    onToggleItem: (MediaItem) -> Unit,
    onSelectAll: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val allSelected = items.isNotEmpty() && selected.size == items.size

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "从媒体库选择",
                                style = MaterialTheme.typography.titleLarge,
                                color = Palette.Ink,
                            )
                            Text(
                                text = "已选 ${selected.size} 个",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        TextButton(onClick = onSelectAll, enabled = items.isNotEmpty()) {
                            Text(
                                text = if (allSelected) "取消全选" else "全选",
                                color = Palette.Accent,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))

                    Box(Modifier.weight(1f, fill = false)) {
                        if (loading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = Palette.Accent)
                            }
                        } else if (items.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "媒体库里还没有文件",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Palette.Muted,
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 340.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(items, key = { it.file.absolutePath }) { item ->
                                    LibraryRow(
                                        item = item,
                                        checked = item.file.absolutePath in selected,
                                        onToggle = { onToggleItem(item) },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "加密后删除原文件",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.Ink,
                            )
                            Text(
                                text = "原文件只在加密成功后删除",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        Switch(
                            checked = deleteOriginal,
                            onCheckedChange = onToggleDeleteOriginal,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Palette.OnAccent,
                                checkedTrackColor = Palette.Accent,
                                uncheckedThumbColor = Palette.Muted,
                                uncheckedTrackColor = Palette.SurfaceHi,
                            ),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text("取消", color = Palette.Muted)
                        }
                        Button(
                            onClick = onConfirm,
                            enabled = selected.isNotEmpty(),
                            shape = Radii.controlShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Palette.Accent,
                                contentColor = Palette.OnAccent,
                                disabledContainerColor = Palette.SurfaceHi,
                                disabledContentColor = Palette.Muted,
                            ),
                        ) {
                            Text("加密导入 ${selected.size}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryRow(item: MediaItem, checked: Boolean, onToggle: () -> Unit) {
    GlassCard(
        corner = 16.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.SurfaceHi),
                contentAlignment = Alignment.Center,
            ) {
                val request = ImageRequest.Builder(LocalContext.current)
                    .data(item.file)
                    .apply { if (item.isVideo) videoFrameMillis(1000) }
                    .build()
                AsyncImage(
                    model = request,
                    imageLoader = LocalMediaImageLoader.current,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(if (item.isVideo) "视频" else "照片")
                        append(" · ")
                        append(formatSize(item.sizeBytes))
                        if (item.isVideo && item.durationMs > 0L) {
                            append(" · ")
                            append(formatDuration(item.durationMs))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
        }
    }
}

/**
 * "Take out of the vault" choices: back to the folder it was imported from,
 * or into any folder the user picks through SAF.
 */
@Composable
private fun MoveOutSheet(
    entry: VaultEntry,
    onRestoreToOrigin: () -> Unit,
    onChooseDirectory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val origin = originLabel(entry.originDir)
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    text = "移出保险箱",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "解密「${entry.alias}」后保存到文件。恢复到原目录会同时删除保险箱里的密文。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(14.dp))
                SourceOption(
                    icon = Icons.Filled.Restore,
                    title = "恢复到原目录（$origin）",
                    subtitle = "解密后从保险箱移除密文",
                    onClick = onRestoreToOrigin,
                )
                Spacer(Modifier.height(10.dp))
                SourceOption(
                    icon = Icons.Filled.FolderOpen,
                    title = "选择其他目录…",
                    subtitle = "用系统选择器挑一个文件夹，保留保险箱里的密文",
                    onClick = onChooseDirectory,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

/** `""` → 媒体根目录; otherwise the relative folder path as stored. */
private fun originLabel(originDir: String?): String =
    if (originDir.isNullOrEmpty()) "媒体根目录" else originDir

/** Path of [file] relative to the media root, for the restore toast. */
private fun displayPath(file: File): String =
    AppDirs.originDirOf(file)?.let { rel ->
        if (rel.isEmpty()) file.name else "$rel/${file.name}"
    } ?: file.absolutePath

@Composable
private fun MoveEntryDialog(
    entry: VaultEntry,
    folders: List<VaultFolder>,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit,
) {
    val targets = folders.filter { it.id != entry.folderId }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("移动到…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry.folderId != null) {
                    TextButton(
                        onClick = { onMove(null) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text("保险箱根目录", color = Palette.Ink)
                    }
                }
                if (targets.isEmpty()) {
                    Text(
                        text = if (entry.folderId == null) "还没有文件夹，先新建一个。" else "没有其它文件夹。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                } else {
                    targets.forEach { folder ->
                        TextButton(
                            onClick = { onMove(folder.id) },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        ) {
                            Text(folder.name, color = Palette.Ink)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = Palette.Muted)
            }
        },
    )
}

@Composable
private fun FolderNameDialog(
    title: String,
    confirmLabel: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(title) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("文件夹名称", color = Palette.Muted) },
                shape = RoundedCornerShape(10.dp),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
            ) {
                Text(confirmLabel, color = Palette.Accent)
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
private fun BackupReadyDialog(
    fileName: String,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    text = "备份已生成",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "$fileName · 只包含密文与加密索引",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onSave,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ControlHeight.md),
                    shape = Radii.controlShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Accent,
                        contentColor = Palette.OnAccent,
                    ),
                ) {
                    Text("保存到文件…")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ControlHeight.md),
                    shape = Radii.controlShape,
                    border = BorderStroke(1.dp, Palette.Line),
                ) {
                    Text("分享", color = Palette.Ink)
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultProgressDialog(state: VaultProgress, onCancel: () -> Unit) {
    val fraction = state.fraction.coerceIn(0f, 1f)
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp)),
                    color = Palette.Accent,
                    trackColor = Palette.Line,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${(fraction * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Ink,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onCancel) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

/**
 * Queued 加密导入 progress (issue #34): overall bar plus `正在加密 2/5 · 3.4 MB/s`
 * and one row per file. Cancel lets the current file finish.
 */
@Composable
private fun VaultImportProgressDialog(
    items: List<VaultImportItem>,
    progress: VaultImportProgress,
    onCancel: () -> Unit,
) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Text(
                    text = "正在加密",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp)),
                    color = Palette.Accent,
                    trackColor = Palette.Line,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = progress.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(items.size) { index ->
                        ImportQueueRow(item = items[index])
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onCancel) {
                        Text("取消", color = Palette.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportQueueRow(item: VaultImportItem) {
    val tint = when {
        item.isVideo -> Palette.Video
        item.isAudio -> Palette.Audio
        else -> Palette.Photo
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(tint.copy(alpha = 0.7f)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = importRowStatus(item),
                style = MaterialTheme.typography.labelSmall,
                color = if (item.status == VaultImportStatus.FAILED) Palette.Danger else Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${(item.progress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

private fun importRowStatus(item: VaultImportItem): String = when (item.status) {
    VaultImportStatus.QUEUED -> "排队中"
    VaultImportStatus.ENCRYPTING -> "正在加密 · ${formatSize(item.sizeBytes)}"
    VaultImportStatus.DONE -> "已完成 · ${formatSize(item.sizeBytes)}"
    VaultImportStatus.SKIPPED -> item.reason ?: "已跳过"
    VaultImportStatus.FAILED -> item.reason ?: "失败"
}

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
                        shape = Radii.controlShape,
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
            .height(ControlHeight.md),
        shape = Radii.controlShape,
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

// ---- thumbnails ---------------------------------------------------------

/** Bounded in-memory LRU of decrypted previews; only alive while unlocked. */
private class VaultThumbnailCache {
    private val entries = object : LinkedHashMap<String, Bitmap>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > CACHE_SIZE
    }

    @Synchronized
    fun get(key: String): Bitmap? = entries[key]

    @Synchronized
    fun put(key: String, bitmap: Bitmap) {
        entries[key] = bitmap
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private companion object {
        const val CACHE_SIZE = THUMB_CACHE_SIZE
    }
}

/**
 * Decrypts one entry into a temp file under work/, decodes a <=256 px preview
 *, and always deletes the temp. Returns null for locked vaults, oversized
 * entries, undecodable media, or after the vault locks mid-load.
 */
private suspend fun loadVaultThumbnail(store: VaultStore, entry: VaultEntry): Bitmap? =
    withContext(Dispatchers.IO) {
        // Audio has no frame: the card keeps its lock glyph.
        if (entry.isAudio || entry.sizeBytes > THUMB_MAX_BYTES || store.session == null) {
            return@withContext null
        }
        val temp = File(
            AppDirs.work,
            "thumb-${UUID.randomUUID().toString().replace("-", "")}",
        )
        try {
            store.decryptTo(entry, temp)
            if (store.session == null) return@withContext null
            if (entry.isVideo) decodeVideoThumb(temp) else decodeImageThumb(temp)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        } finally {
            temp.delete()
        }
    }

private fun decodeImageThumb(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val longest = max(bounds.outWidth, bounds.outHeight)
    while (longest / sample > THUMB_MAX_PX) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    return scaleDown(decoded, THUMB_MAX_PX)
}

private fun decodeVideoThumb(file: File): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val frame = retriever.getFrameAtTime(1_000_000L) ?: return null
        scaleDown(frame, THUMB_MAX_PX)
    } catch (t: Throwable) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

private fun scaleDown(bitmap: Bitmap, maxPx: Int): Bitmap {
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= maxPx) return bitmap
    val scale = maxPx.toFloat() / longest
    val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
    val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
    if (scaled !== bitmap) bitmap.recycle()
    return scaled
}

// ---- helpers ------------------------------------------------------------

private class VaultProgress(
    val title: String,
    val fraction: Float,
    val label: String,
)

private class ImportOutcome(
    val added: Int,
    val error: String?,
    val notDeleted: Int = 0,
    val cancelled: Boolean = false,
    /** Photo-picker rows that still need a consent request before deletion. */
    val consentUris: List<Uri> = emptyList(),
    /** Delete was requested, so a denied consent must toast 原文件已保留. */
    val deleteRequested: Boolean = false,
)

private fun importMessage(outcome: ImportOutcome): String = when {
    outcome.cancelled && outcome.added > 0 -> "已停止，已加密 ${outcome.added} 个文件"
    outcome.cancelled -> "已停止，没有加密文件"
    outcome.added > 0 && outcome.notDeleted > 0 ->
        "已加密 ${outcome.added} 个文件，${outcome.notDeleted} 个原文件未能删除"
    outcome.added > 0 -> "已加密 ${outcome.added} 个文件"
    outcome.error != null -> outcome.error
    else -> "没有可加密的文件"
}

/**
 * One picker batch awaiting its MediaStore consent answer. Only the import
 * coroutine (main thread) and the consent callback touch it.
 */
private var pendingConsentOutcome: ImportOutcome? = null

/** Asks the system to delete [ids]; a denial means the originals stay. */
private fun requestDeleteConsent(
    context: Context,
    launcher: androidx.activity.result.ActivityResultLauncher<
        androidx.activity.result.IntentSenderRequest,
    >,
    uris: List<Uri>,
    outcome: ImportOutcome,
    onUnavailable: () -> Unit,
) {
    pendingConsentOutcome = outcome
    val request = runCatching {
        MediaStore.createDeleteRequest(context.contentResolver, uris)
    }.getOrNull()
    if (request == null) {
        // No consent UI available: keep the originals and say so.
        pendingConsentOutcome = null
        onUnavailable()
        return
    }
    launcher.launch(
        androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build(),
    )
}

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

/** Reported size for an import URI; -1 when the provider does not say. */
private fun sizeOf(context: Context, uri: Uri): Long = runCatching {
    context.contentResolver
        .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else -1L
            } else {
                -1L
            }
        } ?: -1L
}.getOrDefault(-1L)

/** MediaStore URI behind a photo-picker URI; null when it cannot be resolved. */
private fun mediaStoreUriOf(context: Context, uri: Uri): Uri? {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return null
    return runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
}

/** Best-effort delete of a SAF document after a successful encrypt. */
private fun deleteSafDocument(context: Context, uri: Uri): Boolean = runCatching {
    DocumentsContract.deleteDocument(context.contentResolver, uri)
}.getOrDefault(false)

/** Queue row for one picked URI; the name is only used in memory. */
private fun describeImportUri(
    context: Context,
    uri: Uri,
    fromPhotoPicker: Boolean,
): VaultImportItem {
    val mime = context.contentResolver.getType(uri)
    val name = displayNameOf(context, uri)
    return VaultImportItem(
        name = name ?: uri.lastPathSegment ?: "文件",
        sizeBytes = sizeOf(context, uri),
        isVideo = VaultImportRules.isVideo(mime, name),
        isAudio = VaultImportRules.isAudio(mime, name),
        // Only picker URIs need (and can obtain) a system delete consent.
        needsDeleteConsent = fromPhotoPicker,
    )
}

/**
 * Queued import shared by the photo picker and SAF files (issue #34). Each URI
 * is copied into a scratch file under [AppDirs.work], encrypted through the one
 * [VaultStore.add] path, then the scratch — and, once the entry is committed,
 * the source document — are removed. Runs on IO; [onUpdate] reports each row.
 *
 * Cancellation is cooperative: after [isCancelled] flips, the current file
 * still completes, finished entries stay, untouched ones are never read. A
 * photo-picker delete needs MediaStore consent; that is asked once after the
 * batch (see the caller) so a denied request means the originals are kept.
 */
private suspend fun runVaultImport(
    context: Context,
    uris: List<Uri>,
    fromPhotoPicker: Boolean,
    store: VaultStore,
    folderId: String?,
    deleteOriginal: Boolean,
    isCancelled: () -> Boolean,
    onState: (index: Int, item: VaultImportItem) -> Unit,
    onFileProgress: (Float) -> Unit,
): ImportOutcome {
    AppDirs.ensure()
    var added = 0
    var lastError: String? = null
    var notDeleted = 0
    var cancelled = false
    // Photo-picker deletions are deferred into one consent request at the end.
    val toRequestDelete = ArrayList<Uri>()
    for ((index, uri) in uris.withIndex()) {
        if (isCancelled()) {
            cancelled = true
            break
        }
        var item = withContext(Dispatchers.IO) { describeImportUri(context, uri, fromPhotoPicker) }
        val rejection = VaultImportRules.rejection(
            mime = context.contentResolver.getType(uri),
            name = item.name,
            sizeBytes = item.sizeBytes,
        )
        if (rejection != null) {
            item = item.copy(status = VaultImportStatus.SKIPPED, reason = rejection)
            lastError = rejection
            onState(index, item)
            continue
        }
        item = item.copy(status = VaultImportStatus.ENCRYPTING, progress = 0f)
        onState(index, item)
        val extension = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .takeIf { it.isNotEmpty() && it.length <= 8 && it.all { c -> c.isLetterOrDigit() } }
            ?: when {
                item.isVideo -> "mp4"
                item.isAudio -> "m4a"
                else -> "jpg"
            }
        val scratch = File(
            AppDirs.work,
            "vault_import_${UUID.randomUUID().toString().replace("-", "")}.$extension",
        )
        val failure = try {
            withContext(Dispatchers.IO) {
                try {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException(VaultImportRules.REASON_UNREADABLE)
                    input.use { source ->
                        scratch.outputStream().use { output ->
                            copyWithProgress(source, output, item.sizeBytes, item.isAudio) { fraction ->
                                onFileProgress(fraction)
                            }
                        }
                    }
                    store.add(
                        source = scratch,
                        isVideo = item.isVideo,
                        isAudio = item.isAudio,
                        folderId = folderId,
                        displayName = item.name,
                        originDir = AppDirs.originDirOf(scratch),
                        onProgress = { value -> onFileProgress(value.coerceIn(0f, 1f)) },
                    )
                    null
                } catch (t: Throwable) {
                    t
                } finally {
                    scratch.delete()
                }
            }
        } catch (e: CancellationException) {
            scratch.delete()
            throw e
        }
        if (failure == null) {
            added += 1
            item = item.copy(status = VaultImportStatus.DONE, progress = 1f)
            onState(index, item)
            if (deleteOriginal) {
                if (fromPhotoPicker) {
                    if (item.needsDeleteConsent) toRequestDelete += uri
                } else if (!deleteSafDocument(context, uri)) {
                    notDeleted += 1
                }
            }
        } else {
            val reason = when (failure) {
                is IllegalArgumentException -> failure.message ?: VaultImportRules.REASON_ENCRYPT
                is java.io.IOException -> VaultImportRules.REASON_UNREADABLE
                else -> VaultImportRules.REASON_ENCRYPT
            }
            item = item.copy(status = VaultImportStatus.FAILED, reason = reason)
            lastError = reason
            onState(index, item)
        }
    }
    return ImportOutcome(
        added = added,
        error = lastError.takeIf { added == 0 && !cancelled },
        notDeleted = notDeleted,
        cancelled = cancelled,
        consentUris = toRequestDelete.toList(),
        deleteRequested = deleteOriginal && added > 0,
    )
}

/**
 * Copies [source] into [output] with progress. [sizeBytes] is the provider's
 * reported size (-1 when unknown) for the progress fraction; the audio cap is
 * enforced on the bytes actually streamed either way.
 */
private fun copyWithProgress(
    source: java.io.InputStream,
    output: java.io.OutputStream,
    sizeBytes: Long,
    isAudio: Boolean,
    onProgress: (Float) -> Unit,
) {
    val buffer = ByteArray(COPY_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = source.read(buffer)
        if (read < 0) break
        total += read
        if (isAudio && total > VaultImportRules.AUDIO_MAX_BYTES) {
            throw IllegalArgumentException(VaultImportRules.REASON_AUDIO_SIZE)
        }
        output.write(buffer, 0, read)
        if (sizeBytes > 0L) onProgress((total.toFloat() / sizeBytes).coerceIn(0f, 1f))
    }
}


/**
 * Encrypts items that already live in the app's media dirs, then deletes the
 * plaintext with [MediaRepository.delete] only after each entry is committed.
 */
private suspend fun importFromLibrary(
    items: List<MediaItem>,
    store: VaultStore,
    repository: MediaRepository,
    folderId: String?,
    deleteOriginal: Boolean,
    onProgress: (done: Int, total: Int, fraction: Float) -> Unit,
): ImportOutcome {
    var added = 0
    var lastError: String? = null
    var notDeleted = 0
    for ((index, item) in items.withIndex()) {
        currentCoroutineContext().ensureActive()
        try {
            store.add(
                source = item.file,
                isVideo = item.isVideo,
                isAudio = item.kind == com.mymd.app.model.MediaKind.AUDIO,
                folderId = folderId,
                displayName = item.name,
                originDir = AppDirs.originDirOf(item.file),
                onProgress = { value ->
                    val fraction =
                        (index + value.coerceIn(0f, 1f)) / items.size.toFloat()
                    onProgress(index + 1, items.size, fraction)
                },
            )
            added += 1
            if (deleteOriginal && !runCatching { repository.delete(item) }.isSuccess) {
                notDeleted += 1
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            lastError = "加密失败，请重试"
        }
        onProgress(index + 1, items.size, (index + 1f) / items.size.toFloat())
    }
    return ImportOutcome(added, lastError, notDeleted)
}
