package com.mymd.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.mymd.app.data.AppDirs
import com.mymd.app.data.FolderResult
import com.mymd.app.data.MediaDateRange
import com.mymd.app.data.MediaFilter
import com.mymd.app.data.MediaNaming
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.MediaSearch
import com.mymd.app.data.MediaSort
import com.mymd.app.data.MoveResult
import com.mymd.app.data.PlaybackProgressStore
import com.mymd.app.data.RenameResult
import com.mymd.app.data.WorkbenchPrefs
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.a11yLabel
import com.mymd.app.ui.components.minTouchTarget
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.GlassTokens
import com.mymd.app.ui.theme.IconSize
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import com.mymd.app.ui.util.MediaShare
import com.mymd.app.ui.util.formatDate
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatRelative
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private enum class FileTab(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    PHOTO("照片"),
    AUDIO("音频"),
    EXPORT("导出"),
    RECENT("最近"),
}

private const val SEARCH_DEBOUNCE_MS = 200L

private fun MediaItem.inExportDir(): Boolean =
    MediaShare.isExport(file, AppDirs.exports)

private fun fileTabMatches(tab: FileTab, item: MediaItem): Boolean = when (tab) {
    FileTab.ALL, FileTab.RECENT -> true
    FileTab.VIDEO -> item.kind == MediaKind.VIDEO && !item.inExportDir()
    FileTab.PHOTO -> item.kind == MediaKind.PHOTO
    FileTab.AUDIO -> item.kind == MediaKind.AUDIO
    FileTab.EXPORT -> item.inExportDir()
}

private fun kindTint(kind: MediaKind): Color = when (kind) {
    MediaKind.VIDEO -> Palette.Video
    MediaKind.PHOTO -> Palette.Photo
    MediaKind.AUDIO -> Palette.Audio
}

private fun metaLine(item: MediaItem): String = listOfNotNull(
    item.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
    formatSize(item.sizeBytes),
    formatDate(item.addedAt),
).joinToString(" · ")

/**
 * 文件管理 (issue #50): the whole plaintext library in one place, with the
 * 全部 / 视频 / 照片 / 音频 / 导出 / 最近 tabs, list-grid toggle, the shared
 * search/sort rules from the workbench (issue #45) and per-item move, rename
 * and two-level delete.
 *
 * Moving a file does not rewrite any project. Projects keep the old path, so
 * the editor shows 素材已移动 and the relink sheet (issue #23) finds the file
 * through its recursive library scan.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileManagerScreen(repository: MediaRepository) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val prefs = remember { WorkbenchPrefs(context) }
    val progressStore = remember { PlaybackProgressStore(AppDirs.progressFile) }

    var all by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(FileTab.ALL) }
    var grid by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(prefs.sort()) }
    var sortMenu by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }

    var selectMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    var actionItem by remember { mutableStateOf<MediaItem?>(null) }
    var renameTarget by remember { mutableStateOf<MediaItem?>(null) }

    var moveTargets by remember { mutableStateOf<List<MediaItem>?>(null) }
    var moveFolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var moveNewName by remember { mutableStateOf("") }
    var moveCreating by remember { mutableStateOf(false) }

    var deleteTargets by remember { mutableStateOf<List<MediaItem>?>(null) }
    var permanentTargets by remember { mutableStateOf<List<MediaItem>?>(null) }

    suspend fun refresh() {
        all = withContext(Dispatchers.IO) { repository.listAll() }
        loaded = true
    }

    LaunchedEffect(Unit) { refresh() }
    OnResume { scope.launch { refresh() } }

    LaunchedEffect(searchText) {
        if (searchText.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
        searchQuery = searchText
    }

    fun snack(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    fun exitSelect() {
        selectMode = false
        selectedKeys = emptySet()
    }

    BackHandler(enabled = selectMode) { exitSelect() }

    fun selectedItems(): List<MediaItem> =
        all.filter { it.file.absolutePath in selectedKeys }

    fun toggleSelect(item: MediaItem) {
        val key = item.file.absolutePath
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }

    fun openItem(item: MediaItem) {
        when (item.kind) {
            MediaKind.VIDEO, MediaKind.AUDIO -> state.go(Screen.Player(item))
            MediaKind.PHOTO -> {
                val photos = all.filter { it.kind == MediaKind.PHOTO }
                val index = photos.indexOfFirst { it.file.absolutePath == item.file.absolutePath }
                state.go(Screen.PhotoViewer(photos, index.coerceAtLeast(0)))
            }
        }
    }

    fun share(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val result = MediaShare.share(context, items)
        if (!result.shared) snack(result.message ?: "分享失败")
    }

    fun commitRename(item: MediaItem, stem: String) {
        val extension = MediaNaming.extensionOf(item.name)
        MediaNaming.validationError(stem, extension)?.let {
            snack(it)
            return
        }
        renameTarget = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { repository.rename(item, stem) }
            when (result) {
                is RenameResult.Success -> {
                    progressStore.rename(
                        item.file.absolutePath,
                        result.item.file.absolutePath,
                    )
                    refresh()
                    snack("已重命名为「${result.item.name}」")
                }
                is RenameResult.Invalid -> snack(result.message)
                RenameResult.Missing -> {
                    refresh()
                    snack("文件不存在，列表已刷新")
                }
                RenameResult.Failed -> {
                    refresh()
                    snack("重命名失败")
                }
            }
        }
    }

    fun openMove(items: List<MediaItem>) {
        if (items.isEmpty()) return
        moveTargets = items
        moveNewName = ""
    }

    fun createFolder(name: String) {
        if (moveCreating) return
        moveCreating = true
        scope.launch {
            when (val result = withContext(Dispatchers.IO) {
                repository.createFolder(AppDirs.mediaRoot, name)
            }) {
                is FolderResult.Success -> {
                    moveFolders = withContext(Dispatchers.IO) { repository.listFolders() }
                    moveNewName = ""
                    snack("已新建文件夹「${result.dir.name}」")
                }
                is FolderResult.Invalid -> snack(result.message)
                FolderResult.Failed -> snack("新建文件夹失败")
            }
            moveCreating = false
        }
    }

    fun commitMove(items: List<MediaItem>, dir: File) {
        moveTargets = null
        scope.launch {
            val results = withContext(Dispatchers.IO) { repository.moveAll(items, dir) }
            refresh()
            exitSelect()
            val moved = results.count { it is MoveResult.Success }
            val missing = results.count { it is MoveResult.Missing }
            snack(
                when {
                    moved == 0 && missing > 0 -> "文件已不存在"
                    moved == 0 -> "移动失败"
                    moved == items.size -> "已移动 $moved 项到「${dir.name}」"
                    else -> "已移动 $moved/${items.size} 项"
                },
            )
        }
    }

    fun trash(items: List<MediaItem>) {
        if (items.isEmpty()) return
        scope.launch {
            val ids = withContext(Dispatchers.IO) { repository.trashAll(items) }
            refresh()
            exitSelect()
            if (ids.isEmpty()) {
                snackbarHostState.showSnackbar("删除失败")
                return@launch
            }
            val action = withTimeoutOrNull(5_000L) {
                snackbarHostState.showSnackbar(
                    message = "已删除 ${ids.size} 项 · 可在 7 天内撤销",
                    actionLabel = "撤销",
                    withDismissAction = false,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            if (action == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) { repository.restoreTrash(ids) }
                refresh()
                snackbarHostState.showSnackbar("已恢复")
            }
        }
    }

    fun purge(items: List<MediaItem>) {
        if (items.isEmpty()) return
        scope.launch {
            val failed = withContext(Dispatchers.IO) {
                items.count { runCatching { repository.delete(it) }.isFailure }
            }
            refresh()
            exitSelect()
            snackbarHostState.showSnackbar(if (failed == 0) "已彻底删除" else "部分文件删除失败")
        }
    }

    val tabItems = remember(all, tab) { all.filter { fileTabMatches(tab, it) } }
    val filter = MediaFilter(text = searchQuery)
    val items = remember(tabItems, filter, sort) {
        MediaSearch.filter(tabItems, filter, sort)
    }
    val visible = items
    val tabCounts = remember(all) {
        FileTab.entries.associateWith { t -> all.count { fileTabMatches(t, it) } }
    }

    fun closeSearch() {
        searchOpen = false
        searchText = ""
        searchQuery = ""
    }

    Box(Modifier.fillMaxSize().background(Palette.Canvas)) {
        Column(Modifier.fillMaxSize()) {
            // Header: back, title, count, search, list/grid toggle, select.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectMode) {
                    Text(
                        text = "已选 ${selectedKeys.size} 项",
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.Ink,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = Palette.Muted,
                        modifier = Modifier
                            .minTouchTarget()
                            .clip(Radii.controlShape)
                            .clickable(onClick = ::exitSelect)
                            .a11yButton("取消多选", onTap = ::exitSelect)
                            .padding(horizontal = 8.dp),
                    )
                } else {
                    IconButton(onClick = { state.back() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Palette.Ink,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "文件管理",
                            style = MaterialTheme.typography.titleLarge,
                            color = Palette.Ink,
                        )
                        Text(
                            text = "${all.size} 个文件 · 媒体目录",
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Muted,
                        )
                    }
                    GlassIconButton(
                        icon = Icons.Filled.Search,
                        description = "搜索文件",
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) closeSearch()
                        },
                    )
                    Spacer(Modifier.width(4.dp))
                    GlassIconButton(
                        icon = if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                        description = if (grid) "切换为列表" else "切换为网格",
                        onClick = { grid = !grid },
                    )
                    if (visible.isNotEmpty()) {
                        Text(
                            text = "选择",
                            style = MaterialTheme.typography.labelLarge,
                            color = Palette.Accent,
                            modifier = Modifier
                                .minTouchTarget()
                                .clip(Radii.controlShape)
                                .clickable {
                                    selectMode = true
                                    selectedKeys = emptySet()
                                }
                                .a11yButton("选择文件，进入多选", onTap = {
                                    selectMode = true
                                    selectedKeys = emptySet()
                                })
                                .padding(horizontal = 8.dp),
                        )
                    }
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .a11yLabel("搜索文件名或日期"),
                    singleLine = true,
                    placeholder = { Text("搜索名称，或输入日期 20261204 / 12-04") },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = Palette.Muted)
                    },
                    trailingIcon = {
                        TextButton(onClick = ::closeSearch) {
                            Text("取消", color = Palette.Accent)
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Palette.Accent.copy(alpha = 0.7f),
                        unfocusedBorderColor = Palette.Line,
                        focusedContainerColor = Palette.Surface,
                        unfocusedContainerColor = Palette.Surface,
                        cursorColor = Palette.Accent,
                        focusedTextColor = Palette.Ink,
                        unfocusedTextColor = Palette.Ink,
                    ),
                )
            }

            // Tabs: six chips over two wrapped lines so 最近 is never clipped.
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FileTab.entries.forEach { entry ->
                    TabChip(
                        label = "${entry.label} ${tabCounts[entry] ?: 0}",
                        selected = tab == entry,
                        onClick = { tab = entry },
                    )
                }
            }

            // Sort + result count.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Row(
                        modifier = Modifier
                            .height(ControlHeight.sm)
                            .clip(Radii.controlShape)
                            .background(GlassTokens.surface(Palette.dark))
                            .border(1.dp, GlassTokens.border(Palette.dark), Radii.controlShape)
                            .clickable { sortMenu = true }
                            .a11yButton("排序：${sort.label}", onTap = { sortMenu = true })
                            .padding(horizontal = Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Sort,
                            contentDescription = null,
                            tint = Palette.Muted,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(
                            text = sort.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Ink.copy(alpha = 0.86f),
                        )
                    }
                    DropdownMenu(
                        expanded = sortMenu,
                        onDismissRequest = { sortMenu = false },
                        containerColor = Palette.SurfaceHi,
                    ) {
                        MediaSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.label,
                                        color = if (option == sort) Palette.Accent else Palette.Ink,
                                    )
                                },
                                onClick = {
                                    sort = option
                                    prefs.setSort(option)
                                    sortMenu = false
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${visible.size} 项",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }

            if (selectMode) {
                SelectionActions(
                    count = selectedKeys.size,
                    onShare = { share(selectedItems()) },
                    onMove = { openMove(selectedItems()) },
                    onDelete = {
                        val chosen = selectedItems()
                        if (chosen.isNotEmpty()) deleteTargets = chosen
                    },
                )
            }

            when {
                !loaded -> Box(Modifier.fillMaxSize())
                visible.isEmpty() -> EmptyFiles(
                    searching = searchQuery.isNotBlank(),
                    onClear = {
                        closeSearch()
                        tab = FileTab.ALL
                    },
                )
                grid -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(visible, key = { _, item -> item.file.absolutePath }) { _, item ->
                        FileGridCell(
                            item = item,
                            selectMode = selectMode,
                            selected = item.file.absolutePath in selectedKeys,
                            onClick = {
                                if (selectMode) toggleSelect(item) else openItem(item)
                            },
                            onLongClick = {
                                if (!selectMode) {
                                    selectMode = true
                                    selectedKeys = setOf(item.file.absolutePath)
                                }
                            },
                            onMore = { actionItem = item },
                        )
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(visible, key = { _, item -> item.file.absolutePath }) { _, item ->
                        FileListRow(
                            item = item,
                            folderLabel = repository.relativeFolder(
                                item.file.parentFile ?: AppDirs.mediaRoot,
                            ),
                            selectMode = selectMode,
                            selected = item.file.absolutePath in selectedKeys,
                            onClick = {
                                if (selectMode) toggleSelect(item) else openItem(item)
                            },
                            onLongClick = {
                                if (!selectMode) {
                                    selectMode = true
                                    selectedKeys = setOf(item.file.absolutePath)
                                }
                            },
                            onMore = { actionItem = item },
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
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    actionItem?.let { item ->
        FileActionSheet(
            item = item,
            onDismiss = { actionItem = null },
            onOpen = {
                actionItem = null
                openItem(item)
            },
            onShare = {
                actionItem = null
                share(listOf(item))
            },
            onRename = {
                actionItem = null
                renameTarget = item
            },
            onMove = {
                actionItem = null
                openMove(listOf(item))
            },
            onDelete = {
                actionItem = null
                deleteTargets = listOf(item)
            },
        )
    }

    renameTarget?.let { item ->
        MediaRenameDialog(
            item = item,
            onDismiss = { renameTarget = null },
            onConfirm = { commitRename(item, it) },
        )
    }

    val moveItems = moveTargets
    if (moveItems != null) {
        LaunchedEffect(moveItems) {
            moveFolders = withContext(Dispatchers.IO) { repository.listFolders() }
        }
        MoveToFolderDialog(
            count = moveItems.size,
            folders = moveFolders,
            repository = repository,
            newName = moveNewName,
            onNewNameChange = { moveNewName = it },
            creating = moveCreating,
            onDismiss = { moveTargets = null },
            onPick = { dir -> commitMove(moveItems, dir) },
            onCreate = { createFolder(it) },
        )
    }

    val toDelete = deleteTargets
    if (toDelete != null) {
        if (toDelete.size == 1) {
            val item = toDelete.first()
            DeleteMediaDialog(
                fileName = item.name,
                sizeBytes = item.sizeBytes,
                onDismiss = { deleteTargets = null },
                onTrash = {
                    deleteTargets = null
                    trash(toDelete)
                },
                onPermanent = {
                    deleteTargets = null
                    permanentTargets = toDelete
                },
            )
        } else {
            DeleteMediaBatchDialog(
                count = toDelete.size,
                totalBytes = toDelete.sumOf { it.sizeBytes },
                onDismiss = { deleteTargets = null },
                onTrash = {
                    deleteTargets = null
                    trash(toDelete)
                },
                onPermanent = {
                    deleteTargets = null
                    permanentTargets = toDelete
                },
            )
        }
    }

    permanentTargets?.let { targets ->
        PermanentDeleteDialog(
            fileName = targets.singleOrNull()?.name,
            count = targets.size,
            totalBytes = targets.sumOf { it.sizeBytes },
            onDismiss = { permanentTargets = null },
            onConfirm = {
                permanentTargets = null
                purge(targets)
            },
        )
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(ControlHeight.sm)
            .clip(Radii.controlShape)
            .background(if (selected) Palette.Accent.copy(alpha = 0.18f) else GlassTokens.surface(Palette.dark))
            .border(
                1.dp,
                if (selected) Palette.Accent.copy(alpha = 0.6f) else GlassTokens.border(Palette.dark),
                Radii.controlShape,
            )
            .clickable(onClick = onClick)
            .a11yButton(label, selected = selected, onTap = onClick)
            .padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Palette.Accent else Palette.Ink.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}

@Composable
private fun SelectionActions(
    count: Int,
    onShare: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionAction("分享", count, Palette.Accent, onShare)
        SelectionAction("移动", count, Palette.Accent, onMove)
        SelectionAction("删除", count, Palette.Danger, onDelete)
        Spacer(Modifier.weight(1f))
        Text(
            text = "长按可继续选择",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun SelectionAction(
    label: String,
    count: Int,
    tint: Color,
    onClick: () -> Unit,
) {
    val enabled = count > 0
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) tint else Palette.Muted.copy(alpha = 0.5f),
        modifier = Modifier
            .minTouchTarget()
            .clip(Radii.controlShape)
            .clickable(enabled = enabled, onClick = onClick)
            .a11yButton(label + "已选 $count 项", enabled = enabled, onTap = onClick)
            .padding(horizontal = 8.dp),
    )
}

@Composable
private fun FileThumb(item: MediaItem, modifier: Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(kindTint(item.kind).copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        if (item.kind == MediaKind.AUDIO) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = null,
                tint = Palette.Audio,
                modifier = Modifier.size(22.dp),
            )
        } else {
            val request = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                .data(item.file)
                .apply { if (item.kind == MediaKind.VIDEO) videoFrameMillis(1000) }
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileListRow(
    item: MediaItem,
    folderLabel: String,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.14f) else Palette.Surface)
            .border(
                1.dp,
                if (selected) Palette.Accent.copy(alpha = 0.55f) else Palette.Line,
                RoundedCornerShape(14.dp),
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .a11yLabel(
                buildString {
                    append(item.name)
                    append("，")
                    append(metaLine(item))
                    if (folderLabel.isNotEmpty()) append("，文件夹 $folderLabel")
                    if (selectMode) append(if (selected) "，已选择" else "，未选择")
                },
                selected = selectMode && selected,
                onTap = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(24.dp),
                colors = CheckboxDefaults.colors(
                    checkedColor = Palette.Accent,
                    uncheckedColor = Palette.Muted,
                    checkmarkColor = Palette.OnAccent,
                ),
            )
            Spacer(Modifier.width(8.dp))
        }
        FileThumb(
            item = item,
            modifier = Modifier.size(width = 66.dp, height = 50.dp),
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
            Text(
                text = metaLine(item),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
            if (folderLabel.isNotEmpty()) {
                Text(
                    text = "文件夹 · $folderLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Accent.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (!selectMode) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onMore)
                    .a11yButton("文件操作 · ${item.name}", onTap = onMore),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = null,
                    tint = Palette.Muted,
                    modifier = Modifier.size(IconSize.md),
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileGridCell(
    item: MediaItem,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .a11yLabel(
                buildString {
                    append(item.name)
                    append("，")
                    append(metaLine(item))
                    if (selectMode) append(if (selected) "，已选择" else "，未选择")
                },
                selected = selectMode && selected,
                onTap = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) Palette.Accent else Palette.Line,
                    shape = RoundedCornerShape(12.dp),
                ),
        ) {
            FileThumb(item = item, modifier = Modifier.fillMaxSize())
            if (item.durationMs > 0L) {
                Text(
                    text = formatDuration(item.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (selectMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(24.dp),
                    colors = CheckboxDefaults.colors(
                        checkedColor = Palette.Accent,
                        uncheckedColor = Color.White.copy(alpha = 0.8f),
                        checkmarkColor = Palette.OnAccent,
                    ),
                )
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.Black.copy(alpha = 0.34f))
                        .clickable(onClick = onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "文件操作",
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Text(
            text = item.name,
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = "${formatSize(item.sizeBytes)} · ${formatRelative(item.addedAt)}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontFeatureSettings = "tnum"),
            color = Palette.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp, start = 2.dp, end = 2.dp),
        )
    }
}

@Composable
private fun EmptyFiles(searching: Boolean, onClear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.FolderOpen,
            contentDescription = null,
            tint = Palette.Muted.copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = if (searching) "没有找到匹配的文件" else "这个分类下还没有文件",
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.Ink,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = if (searching) "换个关键词，或试试输入日期 12-04" else "在创作页导入视频、照片或音频后会出现在这里",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            text = "查看全部",
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Accent,
            modifier = Modifier
                .padding(top = 10.dp)
                .minTouchTarget()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClear)
                .a11yButton("查看全部文件", onTap = onClear)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Per-item action sheet: 打开 / 分享 / 重命名 / 移动 / 删除. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileActionSheet(
    item: MediaItem,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
        contentColor = Palette.Ink,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Palette.Muted.copy(alpha = 0.4f)) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metaLine(item),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 3.dp, bottom = 6.dp),
            )
            SheetAction(Icons.Filled.PlayArrow, Palette.Accent2, "打开", onOpen)
            SheetAction(Icons.Filled.Share, Palette.Accent2, "分享", onShare)
            SheetAction(Icons.Filled.Edit, Palette.Accent, "重命名", onRename)
            SheetAction(
                Icons.Filled.DriveFileMove,
                Palette.Audio,
                "移动",
                onMove,
            )
            SheetAction(
                Icons.Filled.DeleteOutline,
                Palette.Danger,
                "删除",
                onDelete,
                subtitle = "移入回收站，7 天内可撤销",
            )
        }
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    tint: Color,
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .a11yButton(title + (subtitle?.let { "，$it" } ?: ""), onTap = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(tint.copy(alpha = 0.14f))
                .border(1.dp, tint.copy(alpha = 0.22f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (tint == Palette.Danger) Palette.Danger else Palette.Ink,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * 移动到 folder picker: every visible folder under `media/`, plus an inline
 * "new folder" field that creates a directory at the media root and refreshes
 * the list without leaving the dialog.
 */
@Composable
private fun MoveToFolderDialog(
    count: Int,
    folders: List<File>,
    repository: MediaRepository,
    newName: String,
    onNewNameChange: (String) -> Unit,
    creating: Boolean,
    onDismiss: () -> Unit,
    onPick: (File) -> Unit,
    onCreate: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text(if (count > 1) "移动 $count 项" else "移动文件") },
        text = {
            Column {
                Text(
                    text = "选择媒体目录里的文件夹。移动后工程里的旧路径会显示「素材已移动」，可以直接重新定位。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Spacer(Modifier.height(8.dp))
                val sorted = folders.sortedWith(
                    compareBy<File> { repository.relativeFolder(it).isNotEmpty() }
                        .thenBy { repository.relativeFolder(it) },
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(sorted, key = { it.absolutePath }) { dir ->
                        val relative = repository.relativeFolder(dir)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPick(dir) }
                                .a11yButton("移动到" + (relative.ifEmpty { "媒体根目录" })) {
                                    onPick(dir)
                                }
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = Palette.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = relative.ifEmpty { "媒体根目录" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = onNewNameChange,
                        singleLine = true,
                        label = { Text("新建文件夹") },
                        placeholder = { Text("例如 旅行") },
                        modifier = Modifier
                            .weight(1f)
                            .a11yLabel("新建文件夹名称"),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onCreate(newName) },
                        enabled = newName.isNotBlank() && !creating,
                    ) {
                        Text("新建", color = if (newName.isNotBlank()) Palette.Accent else Palette.Muted)
                    }
                }
                Text(
                    text = "新文件夹会建在媒体根目录，然后在上面的列表里选择它。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (creating) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(2.dp),
                        color = Palette.Accent,
                        trackColor = Color.Transparent,
                    )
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
