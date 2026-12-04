package com.mymd.app.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.MediaTrashEntry
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatRelative
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.launch

private fun trashKindLabel(kind: MediaKind): String = when (kind) {
    MediaKind.VIDEO -> "视频"
    MediaKind.PHOTO -> "照片"
    MediaKind.AUDIO -> "音频"
}

/**
 * Plaintext media recycle bin (issue #33). Files deleted from the workbench or
 * a folder wait here for seven days; this screen restores or purges them.
 */
@Composable
fun MediaTrashScreen(repository: MediaRepository) {
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<MediaTrashEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var pendingPurge by remember { mutableStateOf<MediaTrashEntry?>(null) }

    suspend fun refresh() {
        entries = repository.listTrash()
        loaded = true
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
                Column {
                    Text(
                        "媒体回收站",
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Ink,
                    )
                    Text(
                        "删除的文件保留 7 天",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
            }

            when {
                !loaded -> Box(Modifier.fillMaxSize())
                entries.isEmpty() -> Column(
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
                        "从工作台或文件夹删除的媒体会先放到这里",
                        color = Palette.Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        TrashRow(
                            entry = entry,
                            onRestore = {
                                scope.launch {
                                    repository.restoreTrash(listOf(entry.id))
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
            text = {
                Text("「${entry.fileName}」（${formatSize(entry.sizeBytes)}）将从磁盘清除，无法恢复。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingPurge = null
                    scope.launch {
                        repository.purgeTrash(entry.id)
                        refresh()
                    }
                }) { Text("彻底删除", color = Palette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPurge = null }) { Text("取消", color = Palette.Muted) }
            },
        )
    }
}

@Composable
private fun TrashRow(entry: MediaTrashEntry, onRestore: () -> Unit, onPurge: () -> Unit) {
    GlassCard(corner = 16.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = when (entry.kind) {
                MediaKind.VIDEO -> Palette.Video
                MediaKind.PHOTO -> Palette.Photo
                MediaKind.AUDIO -> Palette.Audio
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tint.copy(alpha = 0.14f))
                    .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    when (entry.kind) {
                        MediaKind.VIDEO -> Icons.Filled.Movie
                        MediaKind.PHOTO -> Icons.Filled.Photo
                        MediaKind.AUDIO -> Icons.Filled.AudioFile
                    },
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            ) {
                Text(
                    entry.fileName,
                    color = Palette.Ink,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${trashKindLabel(entry.kind)} · ${formatSize(entry.sizeBytes)} · " +
                        "${formatRelative(entry.deletedAt)}删除",
                    color = Palette.Muted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onRestore)
                    .a11yButton("恢复 " + entry.fileName, onTap = onRestore),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.RestoreFromTrash,
                    contentDescription = null,
                    tint = Palette.Accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPurge)
                    .a11yButton("彻底删除 " + entry.fileName, onTap = onPurge),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.DeleteForever,
                    contentDescription = null,
                    tint = Palette.Danger,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
