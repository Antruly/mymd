package com.mymd.app.ui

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDate
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private fun kindLabel(kind: MediaKind): String = when (kind) {
    MediaKind.VIDEO -> "视频"
    MediaKind.PHOTO -> "照片"
    MediaKind.AUDIO -> "音频"
}

private fun kindTint(kind: MediaKind): Color = when (kind) {
    MediaKind.VIDEO -> Palette.Video
    MediaKind.PHOTO -> Palette.Photo
    MediaKind.AUDIO -> Palette.Audio
}

private fun kindMime(kind: MediaKind): String = when (kind) {
    MediaKind.VIDEO -> "video/*"
    MediaKind.PHOTO -> "image/*"
    MediaKind.AUDIO -> "audio/*"
}

private fun kindDir(kind: MediaKind): File = when (kind) {
    MediaKind.VIDEO -> AppDirs.videos
    MediaKind.PHOTO -> AppDirs.photos
    MediaKind.AUDIO -> AppDirs.audio
}

@Composable
private fun Thumbnail(item: MediaItem, modifier: Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.SurfaceHi),
        contentAlignment = Alignment.Center,
    ) {
        if (item.kind == MediaKind.AUDIO) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = null,
                tint = Palette.Audio,
                modifier = Modifier.size(24.dp),
            )
        } else {
            val request = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                .data(item.file)
                .apply {
                    if (item.kind == MediaKind.VIDEO) videoFrameMillis(1000)
                }
                .crossfade(true)
                .build()
            AsyncImage(
                model = request,
                imageLoader = LocalMediaImageLoader.current,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun FileMenu(
    kind: MediaKind,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onView: () -> Unit,
    onTrim: () -> Unit,
    onMosaic: () -> Unit,
    onEditPhoto: () -> Unit,
    onExtract: (audio: Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
    ) {
        when (kind) {
            MediaKind.VIDEO -> {
                DropdownMenuItem(text = { Text("播放") }, onClick = onPlay)
                DropdownMenuItem(text = { Text("剪辑") }, onClick = onTrim)
                DropdownMenuItem(text = { Text("马赛克") }, onClick = onMosaic)
                DropdownMenuItem(text = { Text("提取音频") }, onClick = { onExtract(true) })
                DropdownMenuItem(text = { Text("提取无声视频") }, onClick = { onExtract(false) })
            }
            MediaKind.PHOTO -> {
                DropdownMenuItem(text = { Text("查看") }, onClick = onView)
                DropdownMenuItem(text = { Text("编辑") }, onClick = onEditPhoto)
            }
            MediaKind.AUDIO -> {
                DropdownMenuItem(text = { Text("播放") }, onClick = onPlay)
            }
        }
        DropdownMenuItem(
            text = { Text("删除", color = Palette.Danger) },
            onClick = onDelete,
        )
    }
}

@Composable
private fun ListRow(
    item: MediaItem,
    onClick: () -> Unit,
    menu: @Composable (onDismiss: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(
            item = item,
            modifier = Modifier
                .size(width = 68.dp, height = 56.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = listOfNotNull(
                    formatSize(item.sizeBytes),
                    item.durationMs.takeIf { it > 0 }?.let { formatDuration(it) },
                    formatDate(item.addedAt),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { expanded = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Palette.Muted)
            }
            if (expanded) menu { expanded = false }
        }
    }
}

@Composable
private fun GridCard(
    item: MediaItem,
    video: Boolean,
    onClick: () -> Unit,
    menu: @Composable (onDismiss: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp)),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (video) Modifier.aspectRatio(16f / 9f) else Modifier.aspectRatio(1f))
                    .clickable(onClick = onClick),
            ) {
                Thumbnail(item = item, modifier = Modifier.fillMaxSize())
                if (video && item.durationMs > 0) {
                    Text(
                        text = formatDuration(item.durationMs),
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
                        .align(Alignment.TopEnd)
                        .padding(2.dp),
                ) {
                    IconButton(
                        onClick = { expanded = true },
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp)),
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "更多",
                            tint = Palette.Ink,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (expanded) menu { expanded = false }
                }
            }
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun EmptyState(kind: MediaKind) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = when (kind) {
                MediaKind.VIDEO -> Icons.Filled.Movie
                MediaKind.PHOTO -> Icons.Filled.Photo
                MediaKind.AUDIO -> Icons.Filled.MusicNote
            },
            contentDescription = null,
            tint = kindTint(kind).copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "这个文件夹还是空的",
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = kindDir(kind).absolutePath,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FolderScreen(repository: MediaRepository, kind: MediaKind) {
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var grid by remember(kind) { mutableStateOf(kind != MediaKind.AUDIO) }
    var pendingDelete by remember { mutableStateOf<MediaItem?>(null) }
    var pendingPermanent by remember { mutableStateOf<MediaItem?>(null) }

    suspend fun refresh() {
        items = when (kind) {
            MediaKind.VIDEO -> repository.listVideos()
            MediaKind.PHOTO -> repository.listPhotos()
            MediaKind.AUDIO -> repository.listAudio()
        }
        loaded = true
    }

    LaunchedEffect(kind) {
        grid = kind != MediaKind.AUDIO
        refresh()
    }
    OnResume { scope.launch { refresh() } }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val imported = repository.import(uris, kind) { _, _ -> }
                refresh()
                snackbarHostState.showSnackbar("已导入 ${imported.size} 个文件")
            } catch (t: Throwable) {
                snackbarHostState.showSnackbar("导入失败")
            }
        }
    }

    val openItem: (MediaItem, Int) -> Unit = { item, index ->
        when (kind) {
            MediaKind.VIDEO -> state.go(Screen.Player(item))
            MediaKind.PHOTO -> state.go(Screen.PhotoViewer(items, index))
            MediaKind.AUDIO -> state.go(Screen.Player(item))
        }
    }

    fun extract(item: MediaItem, audio: Boolean) {
        val label = if (audio) "提取音频" else "提取无声视频"
        scope.launch { snackbarHostState.showSnackbar("$label：下一步实现（${item.name}）") }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { state.home() }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "MyMD",
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Muted,
                    )
                    Text(
                        text = " / ",
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Muted,
                    )
                    Text(
                        text = kindLabel(kind),
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Ink,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (kind != MediaKind.AUDIO) {
                    ToggleButton(
                        icon = Icons.AutoMirrored.Filled.ViewList,
                        selected = !grid,
                        description = "列表",
                        onClick = { grid = false },
                    )
                    ToggleButton(
                        icon = Icons.Filled.GridView,
                        selected = grid,
                        description = "网格",
                        onClick = { grid = true },
                    )
                }
            }

            when {
                !loaded -> Box(Modifier.fillMaxSize())
                items.isEmpty() -> EmptyState(kind)
                kind == MediaKind.AUDIO || !grid -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(items, key = { _, item -> item.file.absolutePath }) { index, item ->
                            ListRow(
                                item = item,
                                onClick = { openItem(item, index) },
                                menu = { dismiss ->
                                    FileMenu(
                                        kind = kind,
                                        expanded = true,
                                        onDismiss = dismiss,
                                        onPlay = { dismiss(); openItem(item, index) },
                                        onView = { dismiss(); openItem(item, index) },
                                        onTrim = { dismiss(); state.go(Screen.Trim(item)) },
                                        onMosaic = { dismiss(); state.go(Screen.Mosaic(item)) },
                                        onEditPhoto = { dismiss(); state.go(Screen.PhotoEditor(item)) },
                                        onExtract = { audio -> dismiss(); extract(item, audio) },
                                        onDelete = { dismiss(); pendingDelete = item },
                                    )
                                },
                            )
                        }
                    }
                }
                else -> {
                    val columns = if (kind == MediaKind.VIDEO) 2 else 3
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(items, key = { _, item -> item.file.absolutePath }) { index, item ->
                            GridCard(
                                item = item,
                                video = kind == MediaKind.VIDEO,
                                onClick = { openItem(item, index) },
                                menu = { dismiss ->
                                    FileMenu(
                                        kind = kind,
                                        expanded = true,
                                        onDismiss = dismiss,
                                        onPlay = { dismiss(); openItem(item, index) },
                                        onView = { dismiss(); openItem(item, index) },
                                        onTrim = { dismiss(); state.go(Screen.Trim(item)) },
                                        onMosaic = { dismiss(); state.go(Screen.Mosaic(item)) },
                                        onEditPhoto = { dismiss(); state.go(Screen.PhotoEditor(item)) },
                                        onExtract = { audio -> dismiss(); extract(item, audio) },
                                        onDelete = { dismiss(); pendingDelete = item },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { importLauncher.launch(arrayOf(kindMime(kind))) },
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

    /** Moves to `media/.trash/` with a five-second undo (issue #33). */
    fun trash(target: MediaItem) {
        scope.launch {
            val id = repository.trash(target)
            refresh()
            if (id == null) {
                snackbarHostState.showSnackbar("删除失败")
                return@launch
            }
            val action = withTimeoutOrNull(5_000L) {
                snackbarHostState.showSnackbar(
                    message = "已删除 · 可在 7 天内撤销",
                    actionLabel = "撤销",
                    withDismissAction = false,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            if (action == SnackbarResult.ActionPerformed) {
                repository.restoreTrash(listOf(id))
                refresh()
                snackbarHostState.showSnackbar("已恢复")
            }
        }
    }

    /** Bypasses the bin: the explicit "imported originals must go" path. */
    fun purge(target: MediaItem) {
        scope.launch {
            val ok = runCatching { repository.delete(target) }.isSuccess
            refresh()
            snackbarHostState.showSnackbar(if (ok) "已彻底删除" else "删除失败")
        }
    }

    pendingDelete?.let { target ->
        DeleteMediaDialog(
            fileName = target.name,
            sizeBytes = target.sizeBytes,
            onDismiss = { pendingDelete = null },
            onTrash = {
                pendingDelete = null
                trash(target)
            },
            onPermanent = {
                pendingDelete = null
                pendingPermanent = target
            },
        )
    }

    pendingPermanent?.let { target ->
        PermanentDeleteDialog(
            fileName = target.name,
            count = 1,
            totalBytes = target.sizeBytes,
            onDismiss = { pendingPermanent = null },
            onConfirm = {
                pendingPermanent = null
                purge(target)
            },
        )
    }
}

@Composable
private fun ToggleButton(
    icon: ImageVector,
    selected: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (selected) Palette.Accent else Palette.Muted,
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (selected) Palette.Accent.copy(alpha = 0.14f) else Color.Transparent)
                .padding(1.dp),
        )
    }
}
