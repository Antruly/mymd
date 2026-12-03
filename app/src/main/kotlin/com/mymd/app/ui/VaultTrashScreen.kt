package com.mymd.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.VaultStore
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDate
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Encrypted recycle bin. Deleting inside the vault only moves entries here;
 * blobs are shredded only from this screen.
 */
@Composable
fun VaultTrashScreen(store: VaultStore) {
    val state = LocalAppState.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                store.lock()
                state.home()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    var pendingPurge by remember { mutableStateOf<VaultEntry?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    suspend fun refresh() {
        items = runCatching { store.trashedEntries() }.getOrDefault(emptyList())
    }

    LaunchedEffect(Unit) { refresh() }
    OnResume { scope.launch { refresh() } }

    AuroraBackground {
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
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Palette.Ink,
                    )
                }
                Text("回收站", style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                Spacer(Modifier.weight(1f))
                if (items.isNotEmpty()) {
                    TextButton(onClick = { confirmEmpty = true }) {
                        Text("清空", color = Palette.Danger)
                    }
                }
            }

            if (items.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Filled.DeleteForever,
                        contentDescription = null,
                        tint = Palette.Muted,
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("回收站是空的", color = Palette.Ink)
                    Text(
                        "保险箱里删除的条目会先放到这里",
                        color = Palette.Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.blobName }) { entry ->
                        TrashRow(
                            entry = entry,
                            onRestore = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { store.restoreFromTrash(entry) }
                                    refresh()
                                }
                            },
                            onPurge = { pendingPurge = entry },
                        )
                    }
                }
            }
        }
    }

    pendingPurge?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingPurge = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("彻底删除？") },
            text = { Text("「${entry.alias}」将从磁盘清除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPurge = null
                    scope.launch {
                        withContext(Dispatchers.IO) { store.purgeEntry(entry) }
                        refresh()
                    }
                }) { Text("删除", color = Palette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPurge = null }) { Text("取消", color = Palette.Muted) }
            },
        )
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("清空回收站？") },
            text = { Text("${items.size} 个条目会从磁盘清除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    scope.launch {
                        withContext(Dispatchers.IO) { store.emptyTrash() }
                        refresh()
                    }
                }) { Text("清空", color = Palette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) { Text("取消", color = Palette.Muted) }
            },
        )
    }
}

@Composable
private fun TrashRow(entry: VaultEntry, onRestore: () -> Unit, onPurge: () -> Unit) {
    GlassCard(corner = 16.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Vault.copy(alpha = 0.14f))
                    .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (entry.isVideo) Icons.Filled.Videocam else Icons.Filled.Photo,
                    contentDescription = null,
                    tint = Palette.Vault,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            ) {
                Text(
                    entry.alias,
                    color = Palette.Ink,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatSize(entry.sizeBytes)} · ${entry.trashedAt?.let { formatDate(it) } ?: ""}",
                    color = Palette.Muted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = onRestore) {
                Icon(Icons.Filled.RestoreFromTrash, contentDescription = "恢复", tint = Palette.Accent)
            }
            IconButton(onClick = onPurge) {
                Icon(Icons.Filled.DeleteForever, contentDescription = "彻底删除", tint = Palette.Danger)
            }
        }
    }
}
