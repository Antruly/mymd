package com.mymd.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.mymd.app.data.AppDirs
import com.mymd.app.data.DraftCover
import com.mymd.app.data.MediaDateRange
import com.mymd.app.data.MediaFilter
import com.mymd.app.data.MediaNaming
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.MediaSearch
import com.mymd.app.data.MediaSort
import com.mymd.app.data.PlaybackProgress
import com.mymd.app.data.PlaybackProgressStore
import com.mymd.app.data.ProjectBundle
import com.mymd.app.data.ProjectBundleException
import com.mymd.app.data.ProjectStore
import com.mymd.app.data.RenameResult
import com.mymd.app.data.TemplateStore
import com.mymd.app.data.TrashEntry
import com.mymd.app.data.VaultStore
import com.mymd.app.data.WorkbenchPrefs
import com.mymd.app.model.Clip
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.Project
import com.mymd.app.model.durationMs
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.FadeRise
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.PressableScale
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.a11yLabel
import com.mymd.app.ui.components.minTouchTarget
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.GlassTokens
import com.mymd.app.ui.theme.IconSize
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatRelative
import com.mymd.app.ui.util.MediaShare
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID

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

/** Per-kind totals for the workbench. */
private data class KindStat(val count: Int, val bytes: Long)

private val DarkTitleBrush = Brush.verticalGradient(listOf(Color.White, Color(0xFFBFD3EA)))

private val RecentGradients = listOf(
    Color(0xFF155063) to Color(0xFF3BE8C8),
    Color(0xFF3C2A5E) to Color(0xFFC2A7FF),
    Color(0xFF6A4A2A) to Color(0xFFFFC178),
    Color(0xFF243D6E) to Color(0xFF7EA6FF),
    Color(0xFF1C4A4A) to Color(0xFF4FD6C8),
    Color(0xFF3A2B52) to Color(0xFFB79BFF),
)

private enum class Tool { TRIM, MOSAIC, EXTRACT, PHOTO_EDIT }

/** CapCut-style workbench: hero, four tools, library chips and recent media. */
private const val SEARCH_DEBOUNCE_MS = 200L

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(repository: MediaRepository, vaultStore: VaultStore) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val workDir = AppDirs.videos.parentFile?.absolutePath.orEmpty()

    var stats by remember { mutableStateOf<Map<MediaKind, KindStat>>(emptyMap()) }
    var videos by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var photos by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var audio by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    // Timeline exports (issue #48); also part of `videos` via listVideos().
    var exports by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var recent by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importDone by remember { mutableStateOf(0) }
    var importTotal by remember { mutableStateOf(0) }

    var sourceSheet by remember { mutableStateOf(false) }
    var actionItem by remember { mutableStateOf<MediaItem?>(null) }
    var quickItem by remember { mutableStateOf<MediaItem?>(null) }
    val vaultUi = remember { com.mymd.app.data.VaultUiPrefs(context) }
    val vaultHidden by vaultUi.hidden.collectAsState()
    val vaultVisible = !vaultHidden
    var vaultPickItem by remember { mutableStateOf<MediaItem?>(null) }
    var vaultPickKeys by remember { mutableStateOf<List<com.mymd.app.model.VaultKey>>(emptyList()) }
    var vaultAskPasswordFor by remember { mutableStateOf<com.mymd.app.model.VaultKey?>(null) }
    var vaultPassword by remember { mutableStateOf("") }
    var vaultPasswordError by remember { mutableStateOf(false) }
    var vaultFolderFor by remember { mutableStateOf<MediaItem?>(null) }
    var vaultFolders by remember { mutableStateOf<List<com.mymd.app.model.VaultFolder>>(emptyList()) }
    var vaultTargetLabel by remember { mutableStateOf("") }
    var vaultPendingItem by remember { mutableStateOf<MediaItem?>(null) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var projectSheet by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf<List<Project>>(emptyList()) }
    var projectCovers by remember { mutableStateOf<Map<String, File?>>(emptyMap()) }
    var projectSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // Crash recovery prompt (issue #107): staged unsaved version found at startup.
    var pendingRecovery by remember { mutableStateOf<Pair<String, Project>?>(null) }
    val projectStore = remember { ProjectStore(File(context.filesDir, "projects")) }
    val templateStore = remember { TemplateStore(File(context.filesDir, "templates")) }
    // Projects use the `.mymdproj` zip bundle (edit-spec §14); the launchers
    // only hand over bytes — all zip work runs on IO.
    var exportProject by remember { mutableStateOf<Project?>(null) }
    var renameProject by remember { mutableStateOf<Project?>(null) }
    var renameText by remember { mutableStateOf("") }
    var trashSheet by remember { mutableStateOf(false) }
    var trashEntries by remember { mutableStateOf<List<TrashEntry>>(emptyList()) }

    // Issue #33: multi-select over the recent cards and the plaintext bin.
    var selectMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<MediaItem?>(null) }
    var pendingBatchDelete by remember { mutableStateOf(false) }
    var permanentTarget by remember { mutableStateOf<MediaItem?>(null) }
    var permanentBatch by remember { mutableStateOf<List<MediaItem>?>(null) }

    // Issue #36: share + rename from the workbench.
    var renameTarget by remember { mutableStateOf<MediaItem?>(null) }

    /**
     * Reloads the project list with cached 240 px covers and directory sizes
     * for the draft box (issue #107). Runs directory I/O off the main thread.
     */
    suspend fun reloadProjects() {
        val list = withContext(Dispatchers.IO) {
            runCatching { projectStore.list() }.getOrDefault(emptyList())
        }
        projects = list
        val projectRoot = File(context.filesDir, "projects")
        projectCovers = withContext(Dispatchers.IO) {
            list.associate { project ->
                project.id to runCatching {
                    DraftCover.ensureCover(project, File(projectRoot, project.id))
                }.getOrNull()
            }
        }
        projectSizes = withContext(Dispatchers.IO) {
            list.associate { project ->
                project.id to runCatching { projectStore.projectSizeBytes(project.id) }
                    .getOrDefault(0L)
            }
        }
    }

    suspend fun refresh() {
        val (v, p, a) = coroutineScope {
            val vv = async { repository.listVideos() }
            val pp = async { repository.listPhotos() }
            val aa = async { repository.listAudio() }
            Triple(vv.await(), pp.await(), aa.await())
        }
        videos = v
        photos = p
        audio = a
        exports = repository.listExports()
        stats = mapOf(
            MediaKind.VIDEO to KindStat(v.size, v.sumOf { it.sizeBytes }),
            MediaKind.PHOTO to KindStat(p.size, p.sumOf { it.sizeBytes }),
            MediaKind.AUDIO to KindStat(a.size, a.sumOf { it.sizeBytes }),
        )
        recent = (v + p + a).sortedByDescending { it.addedAt }.take(4)
        // Keeps the hero's `N 个草稿` badge and the sheet in step on resume.
        reloadProjects()
        loaded = true
    }

    // Issue #45: search, sort and filter state for the workbench library.
    val workbenchPrefs = remember { WorkbenchPrefs(context) }
    val progressStore = remember { PlaybackProgressStore(AppDirs.progressFile) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(workbenchPrefs.sort()) }
    var sortMenu by remember { mutableStateOf(false) }
    var kindFilter by remember { mutableStateOf<MediaKind?>(null) }
    // Issue #48: the 导出 chip narrows the workbench to timeline exports.
    var exportOnly by remember { mutableStateOf(false) }
    var longOnly by remember { mutableStateOf(false) }
    var dateRange by remember { mutableStateOf(MediaDateRange.ANY) }
    var progressVersion by remember { mutableStateOf(0) }

    // 200 ms debounce: the filtered grid only recomputes after typing pauses.
    LaunchedEffect(searchText) {
        if (searchText.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
        searchQuery = searchText
    }

    LaunchedEffect(Unit) {
        refresh()
        // Startup crash-recovery check: staged versions survive process death.
        val staged = withContext(Dispatchers.IO) {
            runCatching { projectStore.pendingRecoveries().firstOrNull() }.getOrNull()
        }
        if (staged != null) pendingRecovery = staged.dirId to staged.project
    }
    // Refresh the resume bars when the player hands control back (issue #45).
    // The player writes progress.json on dispose and owns its own store, so
    // this screen must re-read the file rather than trust its cached map.
    OnResume {
        progressStore.reload()
        progressVersion++
        scope.launch { refresh() }
    }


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

    suspend fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val routed = uris.groupBy { kindOf(mimeOf(it)) }.filterKeys { it != null }
        if (routed.isEmpty()) {
            snackbarHostState.showSnackbar("没有可导入的文件")
            return
        }
        importing = true
        importTotal = routed.values.sumOf { it.size }
        importDone = 0
        val imported = mutableListOf<MediaItem>()
        try {
            var processed = 0
            for ((kind, group) in routed) {
                kind ?: continue
                val doneBefore = processed
                imported += repository.import(group, kind) { done, _ ->
                    importDone = doneBefore + done
                }
                processed += group.size
            }
            refresh()
        } catch (t: Throwable) {
            snackbarHostState.showSnackbar("导入失败")
        } finally {
            importing = false
        }
        when {
            imported.isEmpty() -> snackbarHostState.showSnackbar("没有可导入的文件")
            imported.size == 1 -> actionItem = imported.first()
            else -> snackbarHostState.showSnackbar("已导入 ${imported.size} 个文件")
        }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10),
    ) { uris ->
        if (uris.isNotEmpty()) scope.launch { importUris(uris) }
    }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) scope.launch { importUris(uris) }
    }

    fun openAlbum() {
        albumLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
        )
    }

    fun openFiles() {
        fileLauncher.launch(arrayOf("video/*", "image/*"))
    }

    fun snack(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val target = exportProject
        exportProject = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.cacheDir, "export-${UUID.randomUUID()}.mymdproj")
                    try {
                        ProjectBundle.export(target, projectStore, temp)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            temp.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("cannot open $uri")
                    } finally {
                        temp.delete()
                    }
                    true
                }.getOrDefault(false)
            }
            snack(if (ok) "已导出「${target.name}」" else "导出失败")
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.cacheDir, "import-${UUID.randomUUID()}.zip")
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            temp.outputStream().use { out -> input.copyTo(out) }
                        } ?: error("cannot open $uri")
                        ProjectBundle.importZip(temp, projectStore)
                    } finally {
                        temp.delete()
                    }
                }
            }
            result.fold(
                onSuccess = { imported ->
                    reloadProjects()
                    snack("已导入「${imported.project.name}」")
                },
                onFailure = { error ->
                    snack((error as? ProjectBundleException)?.message ?: "导入失败")
                },
            )
        }
    }

    fun exportProjectTo(project: Project) {
        exportProject = project
        exportLauncher.launch("${ProjectStore.sanitiseName(project.name)}.mymdproj")
    }

    fun importProject() {
        importLauncher.launch(
            arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"),
        )
    }

    /** Moves to the recycle bin; 撤销 restores for five seconds (§14). */
    fun deleteProject(project: Project) {
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                runCatching { projectStore.delete(project.id) }.getOrDefault(false)
            }
            if (!moved) {
                snackbarHostState.showSnackbar("删除失败")
                return@launch
            }
            reloadProjects()
            val action = withTimeoutOrNull(5_000L) {
                snackbarHostState.showSnackbar(
                    message = "已移入回收站",
                    actionLabel = "撤销",
                    withDismissAction = false,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            if (action == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) { projectStore.restore(project.id) }
                reloadProjects()
            }
        }
    }

    fun duplicateProject(project: Project) {
        scope.launch {
            val copy = withContext(Dispatchers.IO) {
                runCatching { projectStore.duplicate(project.id) }.getOrNull()
            }
            if (copy == null) {
                snack("复制失败")
            } else {
                reloadProjects()
                snack("已复制为「${copy.name}」")
            }
        }
    }

    fun commitRename(project: Project, name: String) {
        renameProject = null
        scope.launch {
            val renamed = withContext(Dispatchers.IO) { projectStore.rename(project.id, name) }
            if (renamed == null) {
                snack("重命名失败")
            } else {
                reloadProjects()
                snack("已重命名为「${renamed.name}」")
            }
        }
    }

    /** Saves any project as a local template recipe (issue #108). */
    fun saveTemplate(project: Project) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { templateStore.saveFromProject(project, project.name) }.getOrNull()
            }
            snack(
                if (saved != null) {
                    "已存为模板「${saved.name}」· ${saved.slots.size} 个素材槽"
                } else {
                    "保存模板失败"
                },
            )
        }
    }

    fun openTrash() {
        trashSheet = true
        scope.launch { trashEntries = withContext(Dispatchers.IO) { projectStore.listTrash() } }
    }

    fun restoreFromTrash(entry: TrashEntry) {
        scope.launch {
            val restored = withContext(Dispatchers.IO) { projectStore.restore(entry.id) }
            trashEntries = withContext(Dispatchers.IO) { projectStore.listTrash() }
            reloadProjects()
            snack(if (restored != null) "已恢复「${restored.name}」" else "恢复失败")
        }
    }

    fun purgeFromTrash(entry: TrashEntry) {
        scope.launch {
            withContext(Dispatchers.IO) { projectStore.purge(entry.id) }
            trashEntries = withContext(Dispatchers.IO) { projectStore.listTrash() }
            snack("已彻底删除")
        }
    }

    /**
     * Shares [items] through the system chooser (issue #36); [MediaShare]
     * owns the FileProvider URIs and the chooser probe.
     */
    fun shareMedia(items: List<MediaItem>) {
        val result = MediaShare.share(context, items)
        if (!result.shared) snack(result.message ?: "分享失败")
    }

    fun openRename(item: MediaItem) {
        renameTarget = item
    }

    /**
     * Renames through [MediaRepository.rename]; the returned item replaces the
     * old one in every list (a rename changes `file`, which the card and the
     * searchable material sheet key on). A vanished file is reported and the
     * lists refresh so the stale card disappears.
     */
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
                    // Keep a resume bar attached to the file under its new path.
                    progressStore.rename(
                        item.file.absolutePath,
                        result.item.file.absolutePath,
                    )
                    progressVersion++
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

    fun exitSelect() {
        selectMode = false
        selectedKeys = emptySet()
    }

    // Back exits multi-select before it would leave the workbench (issue #33).
    BackHandler(enabled = selectMode) { exitSelect() }

    fun toggleSelect(item: MediaItem) {
        val key = item.file.absolutePath
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }

    /**
     * Moves [items] to `media/.trash/` and offers one undo action for the whole
     * batch (issue #33).
     */
    fun trashMedia(items: List<MediaItem>) {
        if (items.isEmpty()) return
        scope.launch {
            val ids = withContext(Dispatchers.IO) { repository.trashAll(items) }
            refresh()
            exitSelect()
            if (ids.isEmpty()) {
                snackbarHostState.showSnackbar("删除失败")
                return@launch
            }
            val label = if (ids.size == 1) "已删除" else "已删除 ${ids.size} 项"
            val action = withTimeoutOrNull(5_000L) {
                snackbarHostState.showSnackbar(
                    message = "$label · 可在 7 天内撤销",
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

    /** Explicit one-way path for imported originals: no recycle bin, no undo. */
    fun purgeMedia(items: List<MediaItem>) {
        if (items.isEmpty()) return
        scope.launch {
            val failed = withContext(Dispatchers.IO) {
                items.count { runCatching { repository.delete(it) }.isFailure }
            }
            refresh()
            exitSelect()
            snackbarHostState.showSnackbar(
                if (failed == 0) "已彻底删除" else "部分文件删除失败",
            )
        }
    }

    fun play(item: MediaItem) {
        if (item.kind == MediaKind.PHOTO) {
            val list = photos.ifEmpty { listOf(item) }
            state.go(Screen.PhotoViewer(list, list.indexOf(item).coerceAtLeast(0)))
        } else {
            // Issue #45: tapping a card that has progress continues from there.
            val resume = progressStore.resumePosition(item.file.absolutePath, item.durationMs)
            state.go(Screen.Player(item, resume))
        }
    }

    fun trim(item: MediaItem) {
        if (item.kind == MediaKind.VIDEO) state.go(Screen.Trim(item)) else snack("即将上线")
    }

    fun mosaic(item: MediaItem) {
        if (item.kind == MediaKind.VIDEO) state.go(Screen.Mosaic(item)) else snack("照片打码即将上线")
    }

    fun extract(item: MediaItem) {
        if (item.kind == MediaKind.VIDEO) {
            // Uses the player's existing ⋮ menu for the extraction flow.
            state.go(Screen.Player(item))
        } else {
            snack("只有视频可以提取音频")
        }
    }

    /** Creates a one-clip project for [item] and opens the multitrack editor. */
    fun openInTimeline(item: MediaItem) {
        scope.launch {
            val duration = withContext(Dispatchers.IO) {
                if (item.kind == MediaKind.VIDEO) {
                    repository.durationMs(item.file).coerceAtLeast(500L)
                } else {
                    3_000L
                }
            }
            val clip = Clip(
                id = UUID.randomUUID().toString(),
                sourcePath = item.file.absolutePath,
                sourceDurationMs = duration,
                inMs = 0L,
                outMs = duration,
                timelineStartMs = 0L,
            )
            val created = withContext(Dispatchers.IO) {
                projectStore.create(item.name.substringBeforeLast('.'), seedClips = listOf(clip))
            }
            state.go(Screen.ProjectEditor(created.id))
        }
    }

    fun openProjects() {
        projectSheet = true
        scope.launch { reloadProjects() }
    }

    val video = stats[MediaKind.VIDEO] ?: KindStat(0, 0L)
    val photo = stats[MediaKind.PHOTO] ?: KindStat(0, 0L)
    val audioStat = stats[MediaKind.AUDIO] ?: KindStat(0, 0L)
    val totalCount = video.count + photo.count + audioStat.count
    val isEmpty = loaded && totalCount == 0

    // Issue #45: the search field filters the recent grid, and a non-empty
    // query/chip set turns the grid into the full library result list.
    val filter = MediaFilter(
        text = searchQuery,
        kind = kindFilter,
        minDurationMs = if (longOnly) MediaSearch.ONE_MINUTE_MS else 0L,
        dateRange = dateRange,
    )
    // The 最近素材 shelf stays newest-first; sort only shapes the result list
    // once a query/chip narrows the library.
    val filtering = filter.active || exportOnly
    val libraryResults = remember(videos, photos, audio, exports, filter, sort, exportOnly) {
        when {
            exportOnly -> MediaSearch.filter(exports, filter, sort)
            filter.active -> MediaSearch.filter(videos + photos + audio, filter, sort)
            else -> emptyList()
        }
    }
    fun clearFilters() {
        searchText = ""
        searchQuery = ""
        kindFilter = null
        exportOnly = false
        longOnly = false
        dateRange = MediaDateRange.ANY
    }
    // Issue #45: a thinner progress bar at the bottom of each resume-able card.
    // Read in an effect (not during composition) so the player's dispose-save
    // has already landed by the time this screen re-composes on return.
    var progressSnapshot by remember { mutableStateOf<Map<String, PlaybackProgress>>(emptyMap()) }
    LaunchedEffect(progressVersion) {
        progressStore.reload()
        progressSnapshot = progressStore.all()
    }
    fun progressOf(item: MediaItem): PlaybackProgress? =
        progressSnapshot[item.file.absolutePath]?.takeIf { it.resumable() }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(
                    start = Spacing.workbenchGutter,
                    end = Spacing.workbenchGutter,
                    top = Spacing.xs,
                    bottom = 148.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header") {
                    FadeRise(visible = true, delayMs = 0) {
                        if (selectMode) {
                            SelectionHeader(
                                count = selectedKeys.size,
                                onCancel = { exitSelect() },
                                onShare = {
                                    val chosen = recent.filter { it.file.absolutePath in selectedKeys }
                                    if (chosen.isNotEmpty()) shareMedia(chosen)
                                },
                                onDelete = {
                                    val chosen = recent.filter { it.file.absolutePath in selectedKeys }
                                    if (chosen.isNotEmpty()) pendingBatchDelete = true
                                },
                            )
                        } else {
                            HomeHeader(
                                totalCount = totalCount,
                                selectable = recent.isNotEmpty(),
                                onSelect = {
                                    selectMode = true
                                    selectedKeys = emptySet()
                                },
                                onSettings = { state.go(Screen.Settings) },
                                onFiles = { state.go(Screen.FileManager) },
                                onSearch = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) {
                                        searchText = ""
                                        searchQuery = ""
                                    }
                                },
                            )
                        }
                    }
                }
                if (selectMode) {
                    // Selection hides the library tools so the whole sheet is
                    // the recent grid.
                } else if (searchOpen) {
                    item(key = "search") {
                        SearchField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            onClose = {
                                searchOpen = false
                                clearFilters()
                            },
                        )
                    }
                }
                if (!selectMode && (totalCount > 0 || searchOpen)) {
                    item(key = "filters") {
                        FadeRise(visible = true, delayMs = 20) {
                            FilterBar(
                                filter = filter,
                                sort = sort,
                                sortMenu = sortMenu,
                                onSortMenu = { sortMenu = it },
                                onSort = {
                                    sort = it
                                    workbenchPrefs.setSort(it)
                                    sortMenu = false
                                },
                                onKind = { kindFilter = if (kindFilter == it) null else it },
                                onLong = { longOnly = !longOnly },
                                onDate = { dateRange = if (dateRange == it) MediaDateRange.ANY else it },
                            )
                        }
                    }
                }
                if (!filtering) {
                    item(key = "hero") {
                        FadeRise(visible = true, delayMs = 40) {
                            HeroCard(
                                draftCount = projects.count { it.exportedAt == null },
                                onClick = { openProjects() },
                            )
                        }
                    }
                    item(key = "templates") {
                        FadeRise(visible = true, delayMs = 60) {
                            TemplateEntryCard(onClick = { state.go(Screen.Templates) })
                        }
                    }
                    item(key = "tools") {
                        FadeRise(visible = true, delayMs = 80) {
                            ToolsGrid(onTool = { tool = it })
                        }
                    }
                    item(key = "chips") {
                        FadeRise(visible = true, delayMs = 120) {
                            LibraryChips(
                                video = video.count,
                                photo = photo.count,
                                audio = audioStat.count,
                                exported = exports.size,
                                onVideo = { state.go(Screen.Folder(MediaKind.VIDEO)) },
                                onPhoto = { state.go(Screen.Folder(MediaKind.PHOTO)) },
                                onAudio = { state.go(Screen.Folder(MediaKind.AUDIO)) },
                                onExport = {
                                    exportOnly = true
                                    searchOpen = false
                                },
                                onWorkDirTap = { snack(workDir) },
                                onWorkDirCopy = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("path", workDir))
                                    snack("已复制路径")
                                },
                            )
                        }
                    }
                }
                if (filtering) {
                    // Search / filter results are virtualised as two-column
                    // rows so a 500-item library still scrolls smoothly.
                    item(key = "search-header") {
                        FadeRise(visible = true, delayMs = 160) {
                            SectionHeader(
                                title = if (exportOnly) {
                                    "导出 · ${libraryResults.size} 项"
                                } else {
                                    "结果 · ${libraryResults.size} 项"
                                },
                                action = "清除筛选",
                                onAction = ::clearFilters,
                            )
                        }
                    }
                    val resultRows = libraryResults.chunked(2)
                    items(
                        items = resultRows,
                        key = { row -> "result-" + row.joinToString("|") { it.file.absolutePath } },
                    ) { row ->
                        ResultRow(
                            row = row,
                            repository = repository,
                            progressFor = ::progressOf,
                            onOpen = { play(it) },
                            onMore = { quickItem = it },
                        )
                    }
                    if (libraryResults.isEmpty()) {
                        item(key = "search-empty") {
                            FadeRise(visible = true, delayMs = 160) {
                                SearchEmptyCard(
                                    query = searchQuery,
                                    onClear = ::clearFilters,
                                )
                            }
                        }
                    }
                } else if (recent.isNotEmpty()) {
                    item(key = "recent-header") {
                        FadeRise(visible = true, delayMs = 160) {
                            SectionHeader(
                                title = "最近素材",
                                action = "全部 ›",
                                onAction = { state.go(Screen.Folder(recent.first().kind)) },
                            )
                        }
                    }
                    item(key = "recent-grid") {
                        FadeRise(visible = true, delayMs = 190) {
                            RecentGrid(
                                items = recent,
                                repository = repository,
                                selectMode = selectMode,
                                selectedKeys = selectedKeys,
                                progressFor = ::progressOf,
                                onOpen = { play(it) },
                                onLongPress = { item ->
                                    if (!selectMode) {
                                        selectMode = true
                                        selectedKeys = setOf(item.file.absolutePath)
                                    }
                                },
                                onToggleSelect = ::toggleSelect,
                                onMore = { quickItem = it },
                            )
                        }
                    }
                }
                if (isEmpty && !filtering) {
                    item(key = "empty") {
                        FadeRise(visible = true, delayMs = 160) {
                            EmptyCard(onImport = { sourceSheet = true })
                        }
                    }
                }
            }
        }

        // Bottom scrim keeps the FAB legible over scrolling thumbnails.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(160.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Palette.Canvas.copy(alpha = 0.94f)),
                    ),
                ),
        )

        if (importing) {
            LinearProgressIndicator(
                progress = {
                    if (importTotal <= 0) 0f
                    else (importDone.toFloat() / importTotal).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(3.dp),
                color = Palette.Accent,
                trackColor = Color.Transparent,
                drawStopIndicator = {},
            )
        }

        // Fade the list out under the FAB so nothing looks clipped behind it.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(104.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Palette.Canvas.copy(alpha = 0.55f), Palette.Canvas),
                    ),
                ),
        )

        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 22.dp),
        ) {
            if (!selectMode) {
                AccentFab(
                    text = "导入",
                    icon = Icons.Filled.Add,
                    onClick = { sourceSheet = true },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    if (sourceSheet) {
        SourceSheet(
            onDismiss = { sourceSheet = false },
            onAlbum = {
                sourceSheet = false
                openAlbum()
            },
            onFiles = {
                sourceSheet = false
                openFiles()
            },
        )
    }

    if (projectSheet) {
        ProjectSheet(
            projects = projects,
            covers = projectCovers,
            sizes = projectSizes,
            onDismiss = { projectSheet = false },
            onCreate = {
                projectSheet = false
                scope.launch {
                    val created = withContext(Dispatchers.IO) { projectStore.create("新工程") }
                    state.go(Screen.ProjectEditor(created.id))
                }
            },
            onOpen = { project ->
                projectSheet = false
                state.go(Screen.ProjectEditor(project.id))
            },
            onRename = { project ->
                renameProject = project
                renameText = project.name
            },
            onDuplicate = ::duplicateProject,
            onExport = ::exportProjectTo,
            onSaveTemplate = { project ->
                projectSheet = false
                saveTemplate(project)
            },
            onDelete = ::deleteProject,
            onImport = {
                projectSheet = false
                importProject()
            },
            onOpenTrash = ::openTrash,
        )
    }

    pendingRecovery?.let { (dirId, staged) ->
        AlertDialog(
            onDismissRequest = { pendingRecovery = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("检测到未保存的编辑") },
            text = {
                Text("「${staged.name}」上次编辑在保存前中断，可恢复上次编辑。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRecovery = null
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            runCatching { projectStore.acceptRecovery(dirId) }.getOrNull()
                        }
                        if (restored == null) {
                            snack("恢复失败")
                        } else {
                            reloadProjects()
                            projectSheet = false
                            state.go(Screen.ProjectEditor(restored.id))
                        }
                    }
                }) { Text("恢复上次编辑", color = Palette.Accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingRecovery = null
                    scope.launch {
                        withContext(Dispatchers.IO) { projectStore.discardRecovery(dirId) }
                        reloadProjects()
                        snack("已放弃未保存的编辑")
                    }
                }) { Text("放弃", color = Palette.Muted) }
            },
        )
    }

    renameProject?.let { project ->
        AlertDialog(
            onDismissRequest = { renameProject = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("重命名工程") },
            text = {
                Column {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { if (it.length <= 80) renameText = it },
                        singleLine = true,
                        label = { Text("名称") },
                        supportingText = { Text("最多 40 字") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { commitRename(project, renameText) }) {
                    Text("保存", color = Palette.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameProject = null }) {
                    Text("取消", color = Palette.Muted)
                }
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

    if (trashSheet) {
        TrashSheet(
            entries = trashEntries,
            onDismiss = { trashSheet = false },
            onRestore = ::restoreFromTrash,
            onPurge = ::purgeFromTrash,
        )
    }

    actionItem?.let { item ->
        ItemActionSheet(
            item = item,
            onDismiss = { actionItem = null },
            onTrim = {
                actionItem = null
                trim(item)
            },
            onMosaic = {
                actionItem = null
                mosaic(item)
            },
            onExtract = {
                actionItem = null
                extract(item)
            },
            onPhotoEdit = {
                actionItem = null
                snack("照片编辑即将上线")
            },
        )
    }

    vaultPickItem?.let { target ->
        AlertDialog(
            onDismissRequest = { vaultPickItem = null; vaultPickKeys = emptyList() },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("存入哪个保险箱") },
            text = {
                Column {
                    Text("每个密钥对应一套独立的保险箱。", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    vaultPickKeys.forEach { key ->
                        Text(
                            text = key.label + if (key.id == vaultStore.activeKeyId()) "（当前）" else "",
                            color = Palette.Accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val chosen = key
                                    vaultPickItem = null
                                    vaultPickKeys = emptyList()
                                    if (chosen.id == vaultStore.activeKeyId() && vaultStore.session != null) {
                                        vaultTargetLabel = chosen.label
                                        vaultFolderFor = target
                                    } else {
                                        vaultAskPasswordFor = chosen
                                        vaultPassword = ""
                                        vaultPasswordError = false
                                        vaultPendingItem = target
                                    }
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vaultPickItem = null; vaultPickKeys = emptyList() }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
        if (vaultPickKeys.isEmpty()) {
            vaultPickKeys = runCatching { vaultStore.keys() }.getOrDefault(emptyList())
        }
    }

    vaultAskPasswordFor?.let { key ->
        val target = vaultPendingItem
        AlertDialog(
            onDismissRequest = { vaultAskPasswordFor = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("解锁「${key.label}」") },
            text = {
                Column {
                    Text("要先输入这个密钥的密码才能存进去。", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = vaultPassword,
                        onValueChange = { vaultPassword = it; vaultPasswordError = false },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("密码") },
                        isError = vaultPasswordError,
                    )
                    if (vaultPasswordError) {
                        Text("密码不正确", color = Palette.Danger, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = key
                    val pw = vaultPassword.toCharArray()
                    val item = target
                    vaultPassword = ""
                    vaultAskPasswordFor = null
                    vaultPendingItem = null
                    if (item == null) return@TextButton
                    scope.launch {
                        val ok = runCatching {
                            vaultStore.selectKey(chosen.id)
                            vaultStore.unlock(pw)
                            true
                        }.getOrDefault(false)
                        java.util.Arrays.fill(pw, '\u0000')
                        if (!ok) {
                            vaultPasswordError = true
                            vaultAskPasswordFor = chosen
                        } else {
                            vaultTargetLabel = chosen.label
                            vaultFolderFor = item
                        }
                    }
                }) { Text("解锁并存入", color = Palette.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { vaultAskPasswordFor = null }) { Text("取消", color = Palette.Muted) }
            },
        )
    }

    vaultFolderFor?.let { item ->
        AlertDialog(
            onDismissRequest = { vaultFolderFor = null; vaultFolders = emptyList() },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("存到「${vaultTargetLabel}」的哪里") },
            text = {
                Column {
                    Text("选择保险箱里的文件夹。", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    val label = "保险箱根目录"
                    Text(
                        text = label,
                        color = Palette.Accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val target = item
                                vaultFolderFor = null
                                vaultFolders = emptyList()
                                scope.launch {
                                    if (storeToVault(vaultStore, target, null)) {
                                        runCatching { repository.delete(target) }
                                        refresh()
                                        snackbarHostState.showSnackbar("已加密存入「${vaultTargetLabel}」根目录")
                                    } else {
                                        snackbarHostState.showSnackbar("存入失败")
                                    }
                                }
                            }
                            .padding(vertical = 10.dp),
                    )
                    vaultFolders.forEach { folder ->
                        Text(
                            text = folder.name,
                            color = Palette.Ink,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val target = item
                                    val id = folder.id
                                    val name = folder.name
                                    vaultFolderFor = null
                                    vaultFolders = emptyList()
                                    scope.launch {
                                        if (storeToVault(vaultStore, target, id)) {
                                            runCatching { repository.delete(target) }
                                            refresh()
                                            snackbarHostState.showSnackbar("已加密存入「$name」")
                                        } else {
                                            snackbarHostState.showSnackbar("存入失败")
                                        }
                                    }
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                    if (vaultFolders.isEmpty()) {
                        Text(
                            "保险箱里还没有文件夹，可以先存到根目录。",
                            color = Palette.Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vaultFolderFor = null; vaultFolders = emptyList() }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
        if (vaultFolders.isEmpty()) {
            scope.launch { vaultFolders = runCatching { vaultStore.folders() }.getOrDefault(emptyList()) }
        }
    }

    quickItem?.let { item ->
        QuickActionSheet(
            item = item,
            onDismiss = { quickItem = null },
            onPlay = {
                quickItem = null
                play(item)
            },
            onTrim = {
                quickItem = null
                trim(item)
            },
            onMosaic = {
                quickItem = null
                mosaic(item)
            },
            onExtract = {
                quickItem = null
                extract(item)
            },
            onMultiTrack = {
                quickItem = null
                openInTimeline(item)
            },
            onShare = {
                quickItem = null
                shareMedia(listOf(item))
            },
            onRename = {
                quickItem = null
                openRename(item)
            },
            onDelete = {
                quickItem = null
                pendingDelete = item
            },
            onAddToVault = if (vaultVisible) {
                {
                    val target = item
                    quickItem = null
                    val keys = runCatching { vaultStore.keys() }.getOrDefault(emptyList())
                    if (keys.size <= 1) {
                        if (vaultStore.session == null) {
                            val only = keys.firstOrNull()
                            if (only != null) {
                                vaultAskPasswordFor = only
                                vaultPassword = ""
                                vaultPasswordError = false
                                vaultPendingItem = target
                                vaultPickItem = null
                            } else {
                                scope.launch { snackbarHostState.showSnackbar("请先在保险箱里创建密钥") }
                            }
                        } else {
                            vaultTargetLabel = keys.firstOrNull()?.label.orEmpty()
                            vaultFolderFor = target
                        }
                    } else {
                        vaultPickItem = target
                    }
                }
            } else null,
        )
    }

    tool?.let { current ->
        ToolPickerSheet(
            tool = current,
            videos = videos,
            photos = photos,
            onDismiss = { tool = null },
            onPick = { item ->
                tool = null
                when (current) {
                    Tool.TRIM -> trim(item)
                    Tool.MOSAIC -> mosaic(item)
                    Tool.EXTRACT -> extract(item)
                    Tool.PHOTO_EDIT -> snack("照片编辑即将上线")
                }
            },
        )
    }

    pendingDelete?.let { item ->
        DeleteMediaDialog(
            fileName = item.name,
            sizeBytes = item.sizeBytes,
            onDismiss = { pendingDelete = null },
            onTrash = {
                pendingDelete = null
                trashMedia(listOf(item))
            },
            onPermanent = {
                pendingDelete = null
                permanentTarget = item
            },
        )
    }

    if (pendingBatchDelete) {
        val chosen = recent.filter { it.file.absolutePath in selectedKeys }
        DeleteMediaBatchDialog(
            count = chosen.size,
            totalBytes = chosen.sumOf { it.sizeBytes },
            onDismiss = { pendingBatchDelete = false },
            onTrash = {
                pendingBatchDelete = false
                trashMedia(chosen)
            },
            onPermanent = {
                pendingBatchDelete = false
                permanentBatch = chosen
            },
        )
    }

    permanentTarget?.let { item ->
        PermanentDeleteDialog(
            fileName = item.name,
            count = 1,
            totalBytes = item.sizeBytes,
            onDismiss = { permanentTarget = null },
            onConfirm = {
                permanentTarget = null
                purgeMedia(listOf(item))
            },
        )
    }

    permanentBatch?.let { items ->
        if (items.isNotEmpty()) {
            PermanentDeleteDialog(
                fileName = null,
                count = items.size,
                totalBytes = items.sumOf { it.sizeBytes },
                onDismiss = { permanentBatch = null },
                onConfirm = {
                    permanentBatch = null
                    purgeMedia(items)
                },
            )
        }
    }
}

@Composable
private fun HomeHeader(
    totalCount: Int,
    selectable: Boolean,
    onSelect: () -> Unit,
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val titleStyle = if (Palette.dark) {
        MaterialTheme.typography.headlineLarge.copy(brush = DarkTitleBrush)
    } else {
        MaterialTheme.typography.headlineLarge.copy(brush = SolidColor(Palette.Ink))
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "MyMD",
                style = titleStyle,
                modifier = Modifier.padding(start = 2.dp),
            )
            Text(
                text = "本机媒体 · $totalCount 个文件",
                style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.3.sp),
                color = Palette.Muted,
                modifier = Modifier.padding(start = 2.dp, top = 4.dp),
            )
        }
        if (selectable) {
            Text(
                text = "选择",
                style = MaterialTheme.typography.labelLarge,
                color = Palette.Accent,
                modifier = Modifier
                    .minTouchTarget()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onSelect)
                    .a11yButton("选择素材，进入多选", onTap = onSelect)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        GlassIconButton(
            icon = Icons.Filled.FolderOpen,
            description = "文件管理",
            onClick = onFiles,
        )
        Spacer(Modifier.width(4.dp))
        GlassIconButton(
            icon = Icons.Outlined.Search,
            description = "搜索素材",
            onClick = onSearch,
        )
        Spacer(Modifier.width(4.dp))
        GlassIconButton(
            icon = Icons.Outlined.Settings,
            description = "设置",
            onClick = onSettings,
        )
    }
}

/** Multi-select header: `已选 N 项 / 取消 / 分享 / 删除` (issues #33, #36). */
@Composable
private fun SelectionHeader(
    count: Int,
    onCancel: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已选 $count 项",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "取消",
            style = MaterialTheme.typography.labelLarge,
            color = Palette.Muted,
            modifier = Modifier
                .minTouchTarget()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onCancel)
                .a11yButton("取消多选", onTap = onCancel)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
        Text(
            text = "分享",
            style = MaterialTheme.typography.labelLarge,
            color = if (count > 0) Palette.Accent else Palette.Muted.copy(alpha = 0.5f),
            modifier = Modifier
                .minTouchTarget()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = count > 0, onClick = onShare)
                .a11yButton("分享已选 $count 项", enabled = count > 0, onTap = onShare)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
        Text(
            text = "删除",
            style = MaterialTheme.typography.labelLarge,
            color = if (count > 0) Palette.Danger else Palette.Muted.copy(alpha = 0.5f),
            modifier = Modifier
                .minTouchTarget()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = count > 0, onClick = onDelete)
                .a11yButton("删除已选 $count 项", enabled = count > 0, onTap = onDelete)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun HeroCard(draftCount: Int, onClick: () -> Unit) {
    val dark = Palette.dark
    val shape = Radii.cardShape
    PressableScale { press ->
        Box(
            modifier = press
                .fillMaxWidth()
                .heightIn(min = 136.dp)
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Palette.Accent.copy(alpha = if (dark) 0.24f else 0.16f),
                            Palette.Accent2.copy(alpha = if (dark) 0.18f else 0.12f),
                            Palette.Surface.copy(alpha = if (dark) 0.72f else 0.95f),
                        ),
                    ),
                )
                .border(
                    width = 1.dp,
                    color = Palette.Accent.copy(alpha = if (dark) 0.30f else 0.24f),
                    shape = shape,
                )
                .clickable(onClick = onClick)
                .a11yButton("创作工作台，打开多轨编辑器", onTap = onClick)
                .padding(18.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(end = 52.dp),
            ) {
                Text(
                    text = "创作工作台",
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 0.8.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Palette.Accent,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "开始创作",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 21.sp,
                            letterSpacing = (-0.3).sp,
                        ),
                        color = Palette.Ink,
                    )
                    if (draftCount > 0) {
                        Text(
                            text = "$draftCount 个草稿",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = Palette.Accent,
                            modifier = Modifier
                                .padding(start = Spacing.sm)
                                .clip(Radii.controlShape)
                                .background(Palette.Accent.copy(alpha = 0.14f))
                                .border(
                                    1.dp,
                                    Palette.Accent.copy(alpha = 0.30f),
                                    Radii.controlShape,
                                )
                                .padding(horizontal = Spacing.sm, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = "选一段视频或照片\n剪辑 · 打码 · 贴纸 · 提取音频",
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = Palette.Ink.copy(alpha = 0.72f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(40.dp)
                    .clip(Radii.controlShape)
                    .background(Palette.AccentBrush),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "选择素材",
                    tint = Palette.OnAccent,
                    modifier = Modifier.size(IconSize.md),
                )
            }
        }
    }
}

@Composable
private fun TemplateEntryCard(onClick: () -> Unit) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .clickable(onClick = onClick)
            .a11yButton("模板库，6 个内置模板，一键套用", onTap = onClick),
        corner = Radii.card,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(Radii.controlShape)
                    .background(Palette.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmarks,
                    contentDescription = null,
                    tint = Palette.Accent,
                    modifier = Modifier.size(IconSize.md),
                )
            }
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "模板库",
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                )
                Text(
                    text = "旅行 Vlog / 开箱 / 口播 / 卡点 / 美食 / 日常",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = Palette.Muted,
                modifier = Modifier.size(IconSize.md),
            )
        }
    }
}

@Composable
private fun ToolsGrid(onTool: (Tool) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                ToolTile(
                    icon = Icons.Filled.ContentCut,
                    tint = Palette.Video,
                    title = "视频剪辑",
                    subtitle = "裁剪 / 分段",
                    onClick = { onTool(Tool.TRIM) },
                )
            }
            Box(Modifier.weight(1f)) {
                ToolTile(
                    icon = Icons.Filled.BlurOn,
                    tint = Palette.Photo,
                    title = "打码贴纸",
                    subtitle = "马赛克 / 表情",
                    onClick = { onTool(Tool.MOSAIC) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                ToolTile(
                    icon = Icons.Filled.AudioFile,
                    tint = Palette.Audio,
                    title = "提取音频",
                    subtitle = "m4a / 无声",
                    onClick = { onTool(Tool.EXTRACT) },
                )
            }
            Box(Modifier.weight(1f)) {
                ToolTile(
                    icon = Icons.Filled.Photo,
                    tint = Palette.Vault,
                    title = "照片编辑",
                    subtitle = "马赛克 / 贴纸",
                    onClick = { onTool(Tool.PHOTO_EDIT) },
                )
            }
        }
    }
}

@Composable
private fun ToolTile(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    PressableScale { press ->
        GlassCard(
            modifier = press
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .a11yButton(title + "，" + subtitle, onTap = onClick),
            corner = 18.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBlock(icon, tint, size = 38.dp, corner = 13.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = Palette.Ink,
                        maxLines = 1,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryChips(
    video: Int,
    photo: Int,
    audio: Int,
    exported: Int,
    onVideo: () -> Unit,
    onPhoto: () -> Unit,
    onAudio: () -> Unit,
    onExport: () -> Unit,
    onWorkDirTap: () -> Unit,
    onWorkDirCopy: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CountChip("视频", video, Palette.Video, onVideo)
        CountChip("照片", photo, Palette.Photo, onPhoto)
        CountChip("音频", audio, Palette.Audio, onAudio)
        // Issue #48: only offered once the exports folder actually has files.
        if (exported > 0) CountChip("导出", exported, Palette.Accent, onExport)
        WorkDirChip(onTap = onWorkDirTap, onCopy = onWorkDirCopy)
    }
}

/** Small badge holding a single label: 12 dp rect, not a pill. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CountChip(label: String, count: Int, dot: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(ControlHeight.sm)
            .clip(Radii.controlShape)
            .background(GlassTokens.surface(Palette.dark))
            .border(1.dp, GlassTokens.border(Palette.dark), Radii.controlShape)
            .combinedClickable(onClick = onClick, onLongClick = null)
            .padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(dot),
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Ink.copy(alpha = 0.86f),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
            modifier = Modifier.padding(start = Spacing.xs),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkDirChip(onTap: () -> Unit, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .height(ControlHeight.sm)
            .clip(Radii.controlShape)
            .background(GlassTokens.surface(Palette.dark))
            .border(1.dp, GlassTokens.border(Palette.dark), Radii.controlShape)
            .combinedClickable(onClick = onTap, onLongClick = onCopy)
            .padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Folder,
            contentDescription = null,
            tint = Palette.Muted,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = "工作目录",
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Ink.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionHeader(title: String, action: String, onAction: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
            ),
            color = Palette.Ink.copy(alpha = 0.9f),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = action,
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Accent.copy(alpha = 0.85f),
            modifier = Modifier
                .minTouchTarget()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onAction)
                .a11yButton("全部，查看" + title, onTap = onAction)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentGrid(
    items: List<MediaItem>,
    repository: MediaRepository,
    selectMode: Boolean,
    selectedKeys: Set<String>,
    progressFor: (MediaItem) -> PlaybackProgress?,
    onOpen: (MediaItem) -> Unit,
    onLongPress: (MediaItem) -> Unit,
    onToggleSelect: (MediaItem) -> Unit,
    onMore: (MediaItem) -> Unit,
) {
    val rows = items.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEachIndexed { columnIndex, item ->
                    Box(Modifier.weight(1f)) {
                        RecentCard(
                            item = item,
                            index = rowIndex * 2 + columnIndex,
                            repository = repository,
                            selectMode = selectMode,
                            selected = item.file.absolutePath in selectedKeys,
                            progress = progressFor(item),
                            onClick = {
                                if (selectMode) onToggleSelect(item) else onOpen(item)
                            },
                            onLongClick = { onLongPress(item) },
                            onToggleSelect = { onToggleSelect(item) },
                            onMore = { onMore(item) },
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One two-column result row of the library search list (issue #45). Reuses
 * [RecentCard] so search results look exactly like the recent grid but are
 * virtualised by the parent `LazyColumn`.
 */
@Composable
private fun ResultRow(
    row: List<MediaItem>,
    repository: MediaRepository,
    progressFor: (MediaItem) -> PlaybackProgress?,
    onOpen: (MediaItem) -> Unit,
    onMore: (MediaItem) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        row.forEachIndexed { index, item ->
            Box(Modifier.weight(1f)) {
                RecentCard(
                    item = item,
                    index = index,
                    repository = repository,
                    selectMode = false,
                    selected = false,
                    progress = progressFor(item),
                    onClick = { onOpen(item) },
                    onLongClick = {},
                    onToggleSelect = {},
                    onMore = { onMore(item) },
                )
            }
        }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentCard(
    item: MediaItem,
    index: Int,
    repository: MediaRepository,
    selectMode: Boolean,
    selected: Boolean,
    progress: PlaybackProgress?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
    onMore: () -> Unit,
) {
    val progressFraction = progress?.fraction(item.durationMs) ?: 0f
    val gradient = RecentGradients[index % RecentGradients.size]
    // Issue #48: exported files carry a small tag so they are recognisable in
    // 最近素材 without opening the 导出 filter.
    val exported = item.file.parentFile?.absolutePath == AppDirs.exports.absolutePath
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .a11yLabel(
                buildString {
                    append("最近素材 ")
                    append(item.name)
                    if (progress != null) {
                        append("，继续播放 ")
                        append(formatDuration(progress.positionMs))
                    }
                    if (selectMode) append(if (selected) "，已选择" else "，未选择")
                },
                selected = selectMode && selected,
                onTap = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(gradient.first, gradient.second)))
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) Palette.Accent else Palette.Line,
                    shape = RoundedCornerShape(16.dp),
                ),
        ) {
            if (item.kind == MediaKind.AUDIO) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                AsyncImage(
                    model = repository.thumbnailSource(item.file),
                    contentDescription = item.name,
                    imageLoader = LocalMediaImageLoader.current,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(56.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)),
                        ),
                    ),
            )
            if (item.kind != MediaKind.PHOTO && item.durationMs > 0L) {
                Text(
                    text = buildString {
                        append("▶ ")
                        append(formatDuration(item.durationMs))
                        if (exported) {
                            append(" · ")
                            append(formatSize(item.sizeBytes))
                        }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (exported) {
                // Small 导出 tag, clear of the multi-select checkbox.
                Text(
                    text = "导出",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Palette.OnAccent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = if (selectMode) 40.dp else 8.dp, top = 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.Accent.copy(alpha = 0.9f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (progress != null) {
                // Issue #45: thin resume bar pinned to the card's bottom edge.
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp),
                    color = Palette.Accent,
                    trackColor = Color.White.copy(alpha = 0.28f),
                    drawStopIndicator = {},
                )
                Text(
                    text = "继续播放 ${formatDuration(progress.positionMs)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    // 48 dp hit target; the chip still draws 26 dp (SPEC §16).
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .a11yButton(
                        "更多操作 · " + item.name,
                        onTap = onMore,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (!selectMode) {
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.Black.copy(alpha = 0.32f))
                            .clickable(onClick = onMore),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            if (selectMode) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier
                            .size(24.dp)
                            .a11yButton(
                                (if (selected) "取消选择 " else "选择 ") + item.name,
                                selected = selected,
                                onTap = onToggleSelect,
                            ),
                        colors = CheckboxDefaults.colors(
                            checkedColor = Palette.Accent,
                            uncheckedColor = Color.White.copy(alpha = 0.8f),
                            checkmarkColor = Palette.OnAccent,
                        ),
                    )
                }
            }
        }
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
        Text(
            text = "${formatRelative(item.addedAt)} · ${formatSize(item.sizeBytes)}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Muted,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .a11yLabel("搜索素材"),
        singleLine = true,
        placeholder = { Text("搜索名称，或输入日期 20261204 / 12-04") },
        leadingIcon = {
            Icon(Icons.Filled.Search, contentDescription = null, tint = Palette.Muted)
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onValueChange("") }
                            .a11yButton("清除搜索内容", onTap = { onValueChange("") }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Palette.Muted)
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onClose)
                        .a11yButton("关闭搜索", onTap = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", style = MaterialTheme.typography.labelMedium, color = Palette.Accent)
                }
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

/** `Mi`-style 32 dp chip (12 dp radius) used by the workbench filter row (#45). */
@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    leadingIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(ControlHeight.sm)
            .clip(Radii.controlShape)
            .background(
                if (selected) Palette.Accent.copy(alpha = 0.18f) else GlassTokens.surface(Palette.dark),
            )
            .border(
                width = 1.dp,
                color = if (selected) Palette.Accent.copy(alpha = 0.6f) else GlassTokens.border(Palette.dark),
                shape = Radii.controlShape,
            )
            .clickable(onClick = onClick)
            .a11yButton(label, selected = selected, onTap = onClick)
            .padding(horizontal = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (selected) Palette.Accent else Palette.Muted,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(Spacing.xs))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Palette.Accent else Palette.Ink.copy(alpha = 0.86f),
        )
    }
}

/**
 * Sort menu + filter chips (issue #45). A [FlowRow] wraps the chips onto as
 * few lines as the width allows, so 今天/本周 stay reachable without scrolling;
 * the sort chip opens the menu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterBar(
    filter: MediaFilter,
    sort: MediaSort,
    sortMenu: Boolean,
    onSortMenu: (Boolean) -> Unit,
    onSort: (MediaSort) -> Unit,
    onKind: (MediaKind) -> Unit,
    onLong: () -> Unit,
    onDate: (MediaDateRange) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            FilterChip(
                label = sort.label,
                selected = sort != MediaSort.DATE_DESC,
                leadingIcon = Icons.Filled.Sort,
                onClick = { onSortMenu(true) },
            )
            DropdownMenu(
                expanded = sortMenu,
                onDismissRequest = { onSortMenu(false) },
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
                        onClick = { onSort(option) },
                    )
                }
            }
        }
        FilterChip("视频", kindFilterIs(filter.kind, MediaKind.VIDEO)) {
            onKind(MediaKind.VIDEO)
        }
        FilterChip("照片", kindFilterIs(filter.kind, MediaKind.PHOTO)) {
            onKind(MediaKind.PHOTO)
        }
        FilterChip("音频", kindFilterIs(filter.kind, MediaKind.AUDIO)) {
            onKind(MediaKind.AUDIO)
        }
        FilterChip("时长 > 1 分钟", filter.minDurationMs > 0L, onClick = onLong)
        FilterChip("今天", filter.dateRange == MediaDateRange.TODAY) {
            onDate(MediaDateRange.TODAY)
        }
        FilterChip("本周", filter.dateRange == MediaDateRange.THIS_WEEK) {
            onDate(MediaDateRange.THIS_WEEK)
        }
    }
}

private fun kindFilterIs(current: MediaKind?, expected: MediaKind): Boolean = current == expected

/** Empty search result with a one-tap reset (issue #45). */
@Composable
private fun SearchEmptyCard(query: String, onClear: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconBlock(Icons.Filled.Search, Palette.Accent)
            Text(
                text = if (query.isBlank()) "没有符合条件的素材" else "没有找到「$query」",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = "试试文件名的一部分，或输入日期如 20261204、12-04",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                text = "清除筛选",
                style = MaterialTheme.typography.labelMedium,
                color = Palette.Accent,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .minTouchTarget()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClear)
                    .a11yButton("清除筛选", onTap = onClear)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EmptyCard(onImport: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconBlock(Icons.Filled.Add, Palette.Accent)
            Text(
                text = "还没有媒体",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = "点「开始创作」或右下角「导入」，把视频、照片放进来",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                text = "导入素材",
                style = MaterialTheme.typography.labelMedium,
                color = Palette.Accent,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onImport)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun IconBlock(
    icon: ImageVector,
    tint: Color,
    size: Dp = 44.dp,
    corner: Dp = 14.dp,
) {
    val dark = Palette.dark
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = if (dark) 0.22f else 0.16f),
                        tint.copy(alpha = if (dark) 0.05f else 0.04f),
                    ),
                ),
            )
            .border(
                width = 1.dp,
                color = tint.copy(alpha = if (dark) 0.22f else 0.18f),
                shape = RoundedCornerShape(corner),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.48f),
        )
    }
}

// ---- bottom sheets -------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetScaffold(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Palette.SurfaceHi,
        contentColor = Palette.Ink,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = Palette.Muted.copy(alpha = 0.4f))
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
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
        IconBlock(icon, tint, size = 38.dp, corner = 13.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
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
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = Palette.Muted.copy(alpha = 0.6f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Draft-box sort orders (issue #107). */
private enum class DraftSort(val label: String) {
    RECENT("最近编辑"),
    NAME("名称"),
    DURATION("时长"),
    SIZE("大小"),
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ProjectSheet(
    projects: List<Project>,
    covers: Map<String, File?>,
    sizes: Map<String, Long>,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (Project) -> Unit,
    onRename: (Project) -> Unit,
    onDuplicate: (Project) -> Unit,
    onExport: (Project) -> Unit,
    onSaveTemplate: (Project) -> Unit,
    onDelete: (Project) -> Unit,
    onImport: () -> Unit,
    onOpenTrash: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<Project?>(null) }
    var draftQuery by remember { mutableStateOf("") }
    var draftSort by remember { mutableStateOf(DraftSort.RECENT) }
    var draftSortMenu by remember { mutableStateOf(false) }
    val rawDrafts = projects.filter { it.exportedAt == null }
    val drafts = remember(projects, draftQuery, draftSort, sizes) {
        rawDrafts
            .filter { draftQuery.isBlank() || it.name.contains(draftQuery.trim(), ignoreCase = true) }
            .let { list ->
                when (draftSort) {
                    DraftSort.RECENT -> list.sortedByDescending { it.updatedAt }
                    DraftSort.NAME -> list.sortedBy { it.name.lowercase() }
                    DraftSort.DURATION -> list.sortedByDescending { it.durationMs() }
                    DraftSort.SIZE -> list.sortedByDescending { sizes[it.id] ?: 0L }
                }
            }
    }
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = "多轨编辑",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Text(
            text = "一个工程一条时间线：多段视频、文字与贴纸",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 3.dp, bottom = 6.dp),
        )
        SheetActionRow(
            icon = Icons.Filled.Add,
            tint = Palette.Accent,
            title = "新建工程",
            subtitle = "从空白时间线开始",
            onClick = onCreate,
        )
        SheetActionRow(
            icon = Icons.Filled.FileDownload,
            tint = Palette.Accent2,
            title = "导入工程",
            subtitle = "从 .mymdproj 文件恢复",
            onClick = onImport,
        )
        val exported = projects.filter { it.exportedAt != null }
        if (rawDrafts.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draftQuery,
                    onValueChange = { draftQuery = it },
                    modifier = Modifier
                        .weight(1f)
                        .a11yLabel("搜索草稿"),
                    singleLine = true,
                    placeholder = { Text("搜索草稿", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = null,
                            tint = Palette.Muted,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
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
                Box {
                    FilterChip(
                        label = draftSort.label,
                        selected = draftSort != DraftSort.RECENT,
                        leadingIcon = Icons.Filled.Sort,
                        onClick = { draftSortMenu = true },
                    )
                    DropdownMenu(
                        expanded = draftSortMenu,
                        onDismissRequest = { draftSortMenu = false },
                        containerColor = Palette.SurfaceHi,
                    ) {
                        DraftSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.label,
                                        color = if (option == draftSort) Palette.Accent else Palette.Ink,
                                    )
                                },
                                onClick = {
                                    draftSort = option
                                    draftSortMenu = false
                                },
                            )
                        }
                    }
                }
            }
            Text(
                text = if (draftQuery.isBlank()) {
                    "草稿 · ${drafts.size}"
                } else {
                    "草稿 · ${drafts.size} 个匹配"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
            )
            if (drafts.isEmpty()) {
                Text(
                    text = "没有匹配的草稿",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(drafts, key = { "draft-" + it.id }) { project ->
                        ProjectRow(
                            project = project,
                            draft = true,
                            cover = covers[project.id],
                            sizeBytes = sizes[project.id] ?: 0L,
                            menuFor = menuFor,
                            onMenuFor = { menuFor = it },
                            onOpen = onOpen,
                            onRename = onRename,
                            onDuplicate = onDuplicate,
                            onExport = onExport,
                            onSaveTemplate = onSaveTemplate,
                            onDelete = onDelete,
                        )
                    }
                }
            }
        }
        if (exported.isNotEmpty()) {
            Text(
                text = "继续编辑",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(exported, key = { "project-" + it.id }) { project ->
                    ProjectRow(
                        project = project,
                        draft = false,
                        menuFor = menuFor,
                        onMenuFor = { menuFor = it },
                        onOpen = onOpen,
                        onRename = onRename,
                        onDuplicate = onDuplicate,
                        onExport = onExport,
                        onSaveTemplate = onSaveTemplate,
                        onDelete = onDelete,
                    )
                }
            }
        }
        SheetActionRow(
            icon = Icons.Filled.DeleteOutline,
            tint = Palette.Muted,
            title = "回收站",
            subtitle = "删除的工程保留 30 天",
            onClick = onOpenTrash,
        )
    }
}

/**
 * One project line shared by the 草稿 and 继续编辑 sections (issue #32).
 * [draft] rows lead with a 继续 affordance and label the meta line as a
 * draft; both open the editor on tap and expose the same ⋮ menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectRow(
    project: Project,
    draft: Boolean,
    cover: File? = null,
    sizeBytes: Long = 0L,
    menuFor: Project?,
    onMenuFor: (Project?) -> Unit,
    onOpen: (Project) -> Unit,
    onRename: (Project) -> Unit,
    onDuplicate: (Project) -> Unit,
    onExport: (Project) -> Unit,
    onSaveTemplate: (Project) -> Unit,
    onDelete: (Project) -> Unit,
) {
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClick = { onOpen(project) },
                    onLongClick = { onMenuFor(project) },
                )
                .a11yLabel(
                    (if (draft) "草稿 " else "工程 ") + project.name + "，" +
                        "${formatDuration(project.durationMs())}，" +
                        (if (draft) {
                            "${project.tracks.sumOf { it.clips.size }} 个片段，" +
                                "${formatSize(sizeBytes)}，" +
                                formatRelative(project.updatedAt) + "，点按继续"
                        } else {
                            formatRelative(project.updatedAt)
                        }),
                    onTap = { onOpen(project) },
                )
                .padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (draft) {
                val shape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .width(64.dp)
                        .height(80.dp)
                        .clip(shape)
                        .background(Palette.Surface),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) {
                        AsyncImage(
                            model = cover,
                            contentDescription = "草稿封面 · ${project.name}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(64.dp)
                                .height(80.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Movie,
                            contentDescription = null,
                            tint = Palette.Muted,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (draft) {
                    Text(
                        text = "${formatDuration(project.durationMs())} · " +
                            "${project.tracks.sumOf { it.clips.size }} 个片段",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = "${formatSize(sizeBytes)} · ${formatRelative(project.updatedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                } else {
                    Text(
                        text = buildString {
                            append(formatDuration(project.durationMs()))
                            append(" · ")
                            append(formatRelative(project.updatedAt))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
            }
            if (draft) {
                Text(
                    text = "继续",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpen(project) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onMenuFor(project) }
                    .a11yButton(
                        "工程菜单 · " + project.name,
                        onTap = { onMenuFor(project) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "更多操作",
                    tint = Palette.Muted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        DropdownMenu(
            expanded = menuFor?.id == project.id,
            onDismissRequest = { onMenuFor(null) },
        ) {
            if (draft) {
                DropdownMenuItem(
                    text = { Text("继续") },
                    leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    onClick = {
                        onMenuFor(null)
                        onOpen(project)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("重命名") },
                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                onClick = {
                    onMenuFor(null)
                    onRename(project)
                },
            )
            DropdownMenuItem(
                text = { Text("复制") },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                onClick = {
                    onMenuFor(null)
                    onDuplicate(project)
                },
            )
            DropdownMenuItem(
                text = { Text("导出工程") },
                leadingIcon = { Icon(Icons.Filled.FileUpload, contentDescription = null) },
                onClick = {
                    onMenuFor(null)
                    onExport(project)
                },
            )
            DropdownMenuItem(
                text = { Text("另存为模板") },
                leadingIcon = { Icon(Icons.Filled.Bookmarks, contentDescription = null) },
                onClick = {
                    onMenuFor(null)
                    onSaveTemplate(project)
                },
            )
            DropdownMenuItem(
                text = { Text("删除", color = Palette.Danger) },
                leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                onClick = {
                    onMenuFor(null)
                    onDelete(project)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrashSheet(
    entries: List<TrashEntry>,
    onDismiss: () -> Unit,
    onRestore: (TrashEntry) -> Unit,
    onPurge: (TrashEntry) -> Unit,
) {
    var confirmPurge by remember { mutableStateOf<TrashEntry?>(null) }
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = "回收站",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Text(
            text = "删除的工程保留 30 天，之后自动清理",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 3.dp, bottom = 8.dp),
        )
        if (entries.isEmpty()) {
            Text(
                text = "回收站是空的",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.project.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = Palette.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "删除于 ${formatRelative(entry.deletedAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Palette.Muted,
                            )
                        }
                        Text(
                            text = "恢复",
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onRestore(entry) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                        Text(
                            text = "彻底删除",
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.Danger,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { confirmPurge = entry }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
    confirmPurge?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmPurge = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("彻底删除工程") },
            text = { Text("「${entry.project.name}」及其素材将被永久删除，无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPurge = null
                    onPurge(entry)
                }) { Text("彻底删除", color = Palette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmPurge = null }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceSheet(
    onDismiss: () -> Unit,
    onAlbum: () -> Unit,
    onFiles: () -> Unit,
) {
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = "导入素材",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        SheetActionRow(
            icon = Icons.Filled.Photo,
            tint = Palette.Photo,
            title = "从相册",
            subtitle = "系统照片选择器 · 最多 10 项",
            onClick = onAlbum,
        )
        SheetActionRow(
            icon = Icons.Filled.Folder,
            tint = Palette.Accent2,
            title = "从本机文件",
            subtitle = "选择视频或图片文件",
            onClick = onFiles,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemActionSheet(
    item: MediaItem,
    onDismiss: () -> Unit,
    onTrim: () -> Unit,
    onMosaic: () -> Unit,
    onExtract: () -> Unit,
    onPhotoEdit: () -> Unit,
) {
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${if (item.kind == MediaKind.VIDEO) "视频" else "照片"} · " +
                "${formatRelative(item.addedAt)} · ${formatSize(item.sizeBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 3.dp, bottom = 6.dp),
        )
        if (item.kind == MediaKind.VIDEO) {
            SheetActionRow(Icons.Filled.ContentCut, Palette.Video, "视频剪辑", onClick = onTrim)
            SheetActionRow(Icons.Filled.BlurOn, Palette.Photo, "打码贴纸", onClick = onMosaic)
            SheetActionRow(Icons.Filled.AudioFile, Palette.Audio, "提取音频", onClick = onExtract)
        } else {
            SheetActionRow(Icons.Filled.Photo, Palette.Photo, "照片编辑", onClick = onPhotoEdit)
            SheetActionRow(Icons.Filled.BlurOn, Palette.Vault, "打码贴纸", onClick = onMosaic)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickActionSheet(
    item: MediaItem,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onTrim: () -> Unit,
    onMosaic: () -> Unit,
    onExtract: () -> Unit,
    onMultiTrack: () -> Unit,
    onAddToVault: (() -> Unit)?,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${formatRelative(item.addedAt)} · ${formatSize(item.sizeBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 3.dp, bottom = 6.dp),
        )
        SheetActionRow(Icons.Filled.PlayArrow, Palette.Accent2, "播放", onClick = onPlay)
        if (item.kind == MediaKind.VIDEO || item.kind == MediaKind.PHOTO) {
            SheetActionRow(
                Icons.Filled.Movie,
                Palette.Accent,
                "在多轨编辑器中打开",
                subtitle = "片段 · 文字 · 贴纸",
                onClick = onMultiTrack,
            )
        }
        if (item.kind == MediaKind.VIDEO) {
            SheetActionRow(Icons.Filled.ContentCut, Palette.Video, "剪辑", onClick = onTrim)
            SheetActionRow(Icons.Filled.BlurOn, Palette.Photo, "打码贴纸", onClick = onMosaic)
            SheetActionRow(Icons.Filled.AudioFile, Palette.Audio, "提取音频", onClick = onExtract)
        } else {
            SheetActionRow(Icons.Filled.BlurOn, Palette.Vault, "打码贴纸", onClick = onMosaic)
        }
        onAddToVault?.let {
            SheetActionRow(Icons.Filled.Lock, Palette.Vault, "添加到保险箱", onClick = it)
        }
        SheetActionRow(
            icon = Icons.Filled.Share,
            tint = Palette.Accent2,
            title = "分享",
            subtitle = "发送到其他应用",
            onClick = onShare,
        )
        SheetActionRow(
            icon = Icons.Filled.Edit,
            tint = Palette.Accent,
            title = "重命名",
            subtitle = "保留文件扩展名",
            onClick = onRename,
        )
        SheetActionRow(
            icon = Icons.Filled.DeleteOutline,
            tint = Palette.Danger,
            title = "删除",
            subtitle = "移入回收站，7 天内可撤销",
            onClick = onDelete,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolPickerSheet(
    tool: Tool,
    videos: List<MediaItem>,
    photos: List<MediaItem>,
    onDismiss: () -> Unit,
    onPick: (MediaItem) -> Unit,
) {
    val items = when (tool) {
        Tool.TRIM, Tool.EXTRACT -> videos
        Tool.MOSAIC -> (videos + photos).sortedByDescending { it.addedAt }
        Tool.PHOTO_EDIT -> photos
    }
    val title = when (tool) {
        Tool.TRIM -> "选择要剪辑的视频"
        Tool.MOSAIC -> "选择要打码的素材"
        Tool.EXTRACT -> "选择要提取音频的视频"
        Tool.PHOTO_EDIT -> "选择要编辑的照片"
    }
    SheetScaffold(onDismiss = onDismiss) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (items.isEmpty()) {
            Text(
                text = "这里还是空的，先导入素材吧。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(items, key = { it.file.absolutePath }) { item ->
                    PickerRow(item, onClick = { onPick(item) })
                }
            }
        }
    }
}

@Composable
private fun PickerRow(item: MediaItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Palette.Photo.copy(alpha = 0.24f),
                            Palette.Accent2.copy(alpha = 0.14f),
                        ),
                    ),
                ),
        ) {
            AsyncImage(
                model = item.file,
                contentDescription = item.name,
                imageLoader = LocalMediaImageLoader.current,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    item.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
                    formatSize(item.sizeBytes),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = Palette.Muted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = Palette.Muted.copy(alpha = 0.6f),
            modifier = Modifier.size(18.dp),
        )
    }
}


/** Encrypts [item] into the currently unlocked vault; false when locked. */
private suspend fun storeToVault(
    store: com.mymd.app.data.VaultStore,
    item: MediaItem,
    folderId: String?,
): Boolean = runCatching {
    store.add(
        source = item.file,
        isVideo = item.isVideo,
        isAudio = item.kind == MediaKind.AUDIO,
        folderId = folderId,
        originDir = com.mymd.app.data.AppDirs.originDirOf(item.file),
    ) { }
}.isSuccess
