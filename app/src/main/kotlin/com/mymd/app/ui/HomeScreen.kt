package com.mymd.app.ui

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.launch
import java.util.Locale

/** Refreshes [onResume] every time the screen comes back to the foreground. */
@Composable
internal fun OnResume(onResume: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onResume()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** One directory row in the home overview. */
@Composable
private fun FolderRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = Palette.Muted,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun HomeScreen(repository: MediaRepository, vaultStore: VaultStore) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var counts by remember { mutableStateOf<Map<MediaKind, Pair<Int, Long>>>(emptyMap()) }
    var vaultCount by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importDone by remember { mutableStateOf(0) }
    var importTotal by remember { mutableStateOf(0) }

    suspend fun refresh() {
        counts = repository.counts()
        vaultCount = runCatching { vaultStore.entries().size }.getOrDefault(0)
    }

    LaunchedEffect(Unit) { refresh() }
    OnResume { scope.launch { refresh() } }

    fun mimeOf(uri: Uri): String? {
        context.contentResolver.getType(uri)?.let { return it }
        val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        if (extension.isNullOrEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    }

    fun kindOf(mime: String?): MediaKind? = when {
        mime == null -> null
        mime.startsWith("video/") -> MediaKind.VIDEO
        mime.startsWith("image/") -> MediaKind.PHOTO
        mime.startsWith("audio/") -> MediaKind.AUDIO
        else -> null
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val grouped = uris.groupBy { kindOf(mimeOf(it)) }
            val routed = grouped.filterKeys { it != null }
            if (routed.isEmpty()) {
                snackbarHostState.showSnackbar("没有可导入的文件")
                return@launch
            }
            importing = true
            importTotal = routed.values.sumOf { it.size }
            importDone = 0
            var imported = 0
            try {
                for ((kind, group) in routed) {
                    kind ?: continue
                    val doneBefore = importDone
                    val items = repository.import(group, kind) { done, _ ->
                        importDone = doneBefore + done
                    }
                    imported += items.size
                }
                refresh()
            } catch (t: Throwable) {
                snackbarHostState.showSnackbar("导入失败")
            } finally {
                importing = false
            }
            snackbarHostState.showSnackbar("已导入 $imported 个文件")
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "MyMD",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { state.go(Screen.Vault) }) {
                    BadgedBox(
                        badge = {
                            if (vaultCount > 0) {
                                Badge(containerColor = Palette.Accent, contentColor = Palette.OnAccent) {
                                    Text("$vaultCount")
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "保险箱",
                            tint = Palette.Ink,
                        )
                    }
                }
                IconButton(onClick = { state.go(Screen.Settings) }) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "设置",
                        tint = Palette.Ink,
                    )
                }
            }

            if (importing) {
                LinearProgressIndicator(
                    progress = {
                        if (importTotal <= 0) 0f
                        else (importDone.toFloat() / importTotal).coerceIn(0f, 1f)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = Palette.Accent,
                    trackColor = Palette.SurfaceHi,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    FolderRow(
                        icon = Icons.Filled.Movie,
                        tint = Palette.Video,
                        title = "视频",
                        subtitle = summary(counts[MediaKind.VIDEO]),
                        onClick = { state.go(Screen.Folder(MediaKind.VIDEO)) },
                    )
                }
                item {
                    FolderRow(
                        icon = Icons.Filled.Photo,
                        tint = Palette.Photo,
                        title = "照片",
                        subtitle = summary(counts[MediaKind.PHOTO]),
                        onClick = { state.go(Screen.Folder(MediaKind.PHOTO)) },
                    )
                }
                item {
                    FolderRow(
                        icon = Icons.Filled.MusicNote,
                        tint = Palette.Audio,
                        title = "音频",
                        subtitle = summary(counts[MediaKind.AUDIO]),
                        onClick = { state.go(Screen.Folder(MediaKind.AUDIO)) },
                    )
                }
                item {
                    FolderRow(
                        icon = Icons.Filled.Lock,
                        tint = Palette.Vault,
                        title = "保险箱",
                        subtitle = "$vaultCount 个 · 已加密",
                        onClick = { state.go(Screen.Vault) },
                    )
                }
                item {
                    Text(
                        text = "存储位置：${AppDirs.videos.parentFile}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
                    )
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { importLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(20.dp),
            containerColor = Palette.Accent,
            contentColor = Palette.OnAccent,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("导入")
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }
}

private fun summary(counts: Pair<Int, Long>?): String {
    val count = counts?.first ?: 0
    val bytes = counts?.second ?: 0L
    return "$count 个 · ${formatSize(bytes)}"
}
