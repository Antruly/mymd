package com.mymd.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Edits one encrypted entry in place: the blob is decrypted into
 * `cacheDir/vault-edit/`, the matching editor runs on that plaintext, and its
 * export is sealed back into the vault as a new entry. The plaintext copy and
 * the export temp are deleted on every exit path, so the scratch directory is
 * empty once this screen goes away.
 */
@Composable
fun VaultEditScreen(edit: Screen.VaultEdit, store: VaultStore, repository: MediaRepository) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val entry = edit.entry

    val scratchDir = remember { File(context.cacheDir, "vault-edit") }
    val temp = remember(entry.blobName) {
        File(scratchDir, "${entry.blobName}.${tempExtension(entry)}")
    }
    var item by remember { mutableStateOf<MediaItem?>(null) }
    var failed by remember { mutableStateOf(false) }
    var encrypting by remember { mutableStateOf(false) }

    fun cleanTemp() {
        temp.delete()
        scratchDir.delete()
    }

    // Whatever happens, no plaintext may survive this screen.
    DisposableEffect(temp) {
        onDispose {
            temp.delete()
            scratchDir.delete()
        }
    }

    LaunchedEffect(entry.blobName, edit.mode) {
        item = null
        failed = false
        // Remove leftovers from a process that was killed mid-edit.
        scratchDir.deleteRecursively()
        val built = withContext(Dispatchers.IO) {
            runCatching {
                store.decryptTo(entry, temp)
                MediaItem(
                    file = temp,
                    name = "${entry.alias}.${tempExtension(entry)}",
                    sizeBytes = temp.length(),
                    durationMs = if (entry.isVideo) repository.durationMs(temp) else 0L,
                    isVideo = entry.isVideo,
                    addedAt = entry.addedAt,
                )
            }.getOrNull()
        }
        // The video editors need a video and the photo editor needs an image;
        // treat a kind mismatch like a failed decrypt instead of opening it.
        val usable = built != null && when (edit.mode) {
            VaultEditMode.TRIM, VaultEditMode.MOSAIC -> built.isVideo
            VaultEditMode.PHOTO -> !built.isVideo
        }
        if (usable) {
            item = built
        } else {
            failed = true
            temp.delete()
        }
    }

    // Same policy as the vault page: leaving the app drops the session and the
    // plaintext, and never leaves an editor over a locked vault.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                cleanTemp()
                store.lock()
                state.home()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun leave() {
        cleanTemp()
        state.back()
    }

    BackHandler { leave() }

    /**
     * Seals the editor's export as a new entry in the same folder. On success
     * both plaintexts are removed; on failure the export is kept in the media
     * library so the user's work is not lost.
     */
    fun sealExport(file: File, isVideo: Boolean) {
        if (encrypting) return
        focusManager.clearFocus()
        encrypting = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    store.add(
                        source = file,
                        isVideo = isVideo,
                        folderId = entry.folderId,
                        displayName = "${entry.alias} · 编辑",
                        onProgress = {},
                    )
                }
            }
            encrypting = false
            // A lock/background while sealing already sent the user home and
            // wiped the session; do not pop a second time or surface a stale
            // success/failure toast over the home screen.
            if (!store.unlocked.value) {
                cleanTemp()
                return@launch
            }
            outcome.onSuccess {
                file.delete()
                cleanTemp()
                Toast.makeText(context, "已生成新密文", Toast.LENGTH_SHORT).show()
                state.back()
            }.onFailure { error ->
                cleanTemp()
                val reason = error.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                Toast.makeText(context, "加密失败：$reason", Toast.LENGTH_LONG).show()
                state.back()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Canvas)) {
        val ready = item
        when {
            ready != null -> when (edit.mode) {
                VaultEditMode.TRIM -> TrimScreen(
                    ready,
                    repository,
                    onExported = { file, isVideo -> sealExport(file, isVideo) },
                )
                VaultEditMode.MOSAIC -> MosaicScreen(
                    ready,
                    repository,
                    onExported = { file, isVideo -> sealExport(file, isVideo) },
                )
                VaultEditMode.PHOTO -> PhotoEditorScreen(
                    ready,
                    repository,
                    onExported = { file, isVideo -> sealExport(file, isVideo) },
                )
            }
            failed -> VaultEditStatus(
                message = "无法解密",
                detail = "文件可能已损坏，或与当前密钥不匹配",
                onBack = { leave() },
            )
            else -> VaultEditStatus(
                message = "正在解密…",
                detail = "明文只在临时文件中短暂存在",
                onBack = { leave() },
                loading = true,
            )
        }

        if (encrypting) {
            Dialog(
                onDismissRequest = {},
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                GlassCard(corner = 22.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            color = Palette.Accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(
                                text = "正在加密…",
                                style = MaterialTheme.typography.titleMedium,
                                color = Palette.Ink,
                            )
                            Text(
                                text = "正在写入保险箱，请稍候",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Spinner / failure page shown before (or instead of) the editor. */
@Composable
private fun VaultEditStatus(
    message: String,
    detail: String,
    onBack: () -> Unit,
    loading: Boolean = false,
) {
    AuroraBackground {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Palette.Ink,
                    )
                }
                Text(
                    text = "编辑密文",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (loading) {
                        CircularProgressIndicator(
                            color = Palette.Accent,
                            modifier = Modifier.size(30.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.Ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        textAlign = TextAlign.Center,
                    )
                    if (!loading) {
                        Spacer(Modifier.height(18.dp))
                        TextButton(onClick = onBack) {
                            Text("返回", color = Palette.Accent)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Temp-file extension. The alias never carries the original name, so videos
 * are always `mp4` and photos default to `jpg` unless the alias itself ends in
 * a known image extension.
 */
private fun tempExtension(entry: VaultEntry): String {
    if (entry.isVideo) return "mp4"
    val alias = entry.alias.lowercase(Locale.ROOT)
    return when {
        alias.endsWith(".png") -> "png"
        alias.endsWith(".jpg") || alias.endsWith(".jpeg") -> "jpg"
        else -> "jpg"
    }
}
