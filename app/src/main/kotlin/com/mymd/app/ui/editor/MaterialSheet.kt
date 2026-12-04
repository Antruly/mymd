package com.mymd.app.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.TrackKind
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** Max items one `添加` may queue (issue #6). */
const val MATERIAL_SELECT_LIMIT = 10

/** Search debounce in milliseconds, per issue #6. */
private const val SEARCH_DEBOUNCE_MS = 200L

private enum class MaterialTab(val label: String, val kind: MediaKind?, val track: TrackKind) {
    VIDEO("视频", MediaKind.VIDEO, TrackKind.VIDEO),
    PHOTO("照片", MediaKind.PHOTO, TrackKind.VIDEO),
    AUDIO("音频", MediaKind.AUDIO, TrackKind.AUDIO),

    /** Decrypted-on-import vault entries (issue #24); videos feed video tracks. */
    VAULT("保险箱", null, TrackKind.VIDEO),
}

private enum class MaterialSort(val label: String) {
    TIME("时间"),
    NAME("名称"),
    SIZE("大小"),
}

/**
 * Bounded bitmap cache for the material list. `android.util.LruCache` is
 * capped by decoded bytes so scrolling 500 items cannot grow without limit.
 */
class MaterialThumbnailCache(maxBytes: Int = 12 * 1024 * 1024) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * One bottom sheet for footage/stills/audio. Search settles after 200 ms,
 * sort is 时间/名称/大小, up to [MATERIAL_SELECT_LIMIT] items can be queued
 * and `添加` places them on the matching track at the playhead. Rows are lazy
 * and thumbnails live in [MaterialThumbnailCache].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialSheet(
    repository: MediaRepository,
    vaultStore: VaultStore,
    onDismiss: () -> Unit,
    onAdd: (TrackKind, List<MediaItem>) -> Unit,
    onAddVault: (List<VaultEntry>) -> Unit,
    onAddText: () -> Unit,
    onAddSticker: () -> Unit,
    onPickVaultPhoto: () -> Unit,
) {
    var tab by remember { mutableStateOf(MaterialTab.VIDEO) }
    var loaded by remember { mutableStateOf<Map<MaterialTab, List<MediaItem>>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(MaterialSort.TIME) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var limitHit by remember { mutableIntStateOf(0) }
    val thumbnailCache = remember { MaterialThumbnailCache() }

    val vaultUnlocked by vaultStore.unlocked.collectAsState()
    var vaultEntries by remember { mutableStateOf<List<VaultEntry>?>(null) }
    var vaultLoading by remember { mutableStateOf(false) }
    var vaultSelected by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(tab) {
        selected = emptySet()
        limitHit = 0
        if (tab == MaterialTab.VAULT) {
            loading = false
            return@LaunchedEffect
        }
        if (loaded.containsKey(tab)) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        val items = withContext(Dispatchers.IO) {
            when (tab) {
                MaterialTab.VIDEO -> repository.listVideos()
                MaterialTab.PHOTO -> repository.listPhotos()
                MaterialTab.AUDIO -> repository.listAudio()
                MaterialTab.VAULT -> emptyList()
            }
        }
        loaded = loaded + (tab to items)
        loading = false
    }

    // Vault videos are read only while the session is unlocked; locking the
    // vault (including ON_STOP in the editor) drops them from the sheet.
    LaunchedEffect(tab, vaultUnlocked) {
        if (tab != MaterialTab.VAULT) return@LaunchedEffect
        vaultSelected = emptySet()
        if (!vaultUnlocked) {
            vaultEntries = null
            vaultLoading = false
            return@LaunchedEffect
        }
        vaultLoading = true
        vaultEntries = withContext(Dispatchers.IO) {
            runCatching { vaultStore.entries() }.getOrDefault(emptyList())
                .filter { it.isVideo && it.trashedAt == null }
        }
        vaultLoading = false
    }

    LaunchedEffect(query) {
        delay(SEARCH_DEBOUNCE_MS)
        debouncedQuery = query.trim()
    }

    val source = loaded[tab].orEmpty()
    val visible = remember(source, debouncedQuery, sort) {
        val filtered = if (debouncedQuery.isEmpty()) {
            source
        } else {
            source.filter { it.name.contains(debouncedQuery, ignoreCase = true) }
        }
        when (sort) {
            MaterialSort.TIME -> filtered.sortedByDescending { it.addedAt }
            MaterialSort.NAME -> filtered.sortedBy { it.name.lowercase(Locale.getDefault()) }
            MaterialSort.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }
    val visibleVault = remember(vaultEntries, debouncedQuery, sort) {
        val filtered = vaultEntries.orEmpty().filter { entry ->
            debouncedQuery.isEmpty() ||
                entry.alias.contains(debouncedQuery, ignoreCase = true) ||
                entry.blobName.contains(debouncedQuery, ignoreCase = true)
        }
        when (sort) {
            MaterialSort.TIME -> filtered.sortedByDescending { it.addedAt }
            MaterialSort.NAME -> filtered.sortedBy { it.alias.lowercase(Locale.getDefault()) }
            MaterialSort.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }
    val selectedItems = remember(selected, source) {
        source.filter { it.file.absolutePath in selected }
    }
    val selectedVault = remember(vaultSelected, vaultEntries) {
        vaultEntries.orEmpty().filter { it.blobName in vaultSelected }
    }
    val selectedCount = if (tab == MaterialTab.VAULT) selectedVault.size else selectedItems.size

    fun toggle(item: MediaItem) {
        val key = item.file.absolutePath
        selected = when {
            key in selected -> selected - key
            selected.size >= MATERIAL_SELECT_LIMIT -> {
                limitHit++
                selected
            }
            else -> selected + key
        }
    }

    fun toggleVault(entry: VaultEntry) {
        val key = entry.blobName
        vaultSelected = when {
            key in vaultSelected -> vaultSelected - key
            vaultSelected.size >= MATERIAL_SELECT_LIMIT -> {
                limitHit++
                vaultSelected
            }
            else -> vaultSelected + key
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
        contentColor = Palette.Ink,
        scrimColor = Palette.Canvas.copy(alpha = 0.45f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "添加素材",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "已选 $selectedCount/$MATERIAL_SELECT_LIMIT",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selectedCount >= MATERIAL_SELECT_LIMIT) Palette.Accent else Palette.Muted,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaterialTab.entries.forEach { entry ->
                    val count = when (entry) {
                        MaterialTab.VAULT -> vaultEntries?.size
                        else -> loaded[entry]?.size
                    }
                    MaterialChip(
                        label = if (count == null) entry.label else "${entry.label} $count",
                        active = tab == entry,
                        onClick = { tab = entry },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        "搜索名称",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = Palette.Muted,
                        modifier = Modifier.size(18.dp),
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Accent,
                    unfocusedBorderColor = Palette.Line,
                    focusedTextColor = Palette.Ink,
                    unfocusedTextColor = Palette.Ink,
                    cursorColor = Palette.Accent,
                    focusedPlaceholderColor = Palette.Muted,
                    unfocusedPlaceholderColor = Palette.Muted,
                ),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("排序", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                MaterialSort.entries.forEach { entry ->
                    MaterialChip(
                        label = entry.label,
                        active = sort == entry,
                        onClick = { sort = entry },
                    )
                }
                Spacer(Modifier.weight(1f))
                if (limitHit > 0) {
                    Text(
                        text = "最多选择 $MATERIAL_SELECT_LIMIT 个",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Danger,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            GlassCard(modifier = Modifier.fillMaxWidth(), corner = 14.dp) {
                if (tab == MaterialTab.VAULT) {
                    when {
                        !vaultUnlocked -> Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        ) {
                            VaultUnlockRow(store = vaultStore)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "解锁后可选用保险箱视频；选中时会解密到工程私有目录",
                                style = MaterialTheme.typography.labelSmall,
                                color = Palette.Muted,
                            )
                        }
                        vaultLoading -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("正在读取保险箱…", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        }
                        visibleVault.isEmpty() -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (vaultEntries.isNullOrEmpty()) {
                                    "保险箱里还没有视频"
                                } else {
                                    "没有匹配的素材"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        else -> LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(visibleVault, key = { it.blobName }) { entry ->
                                VaultEntryRow(
                                    entry = entry,
                                    selected = entry.blobName in vaultSelected,
                                    onClick = { toggleVault(entry) },
                                )
                            }
                        }
                    }
                } else {
                    when {
                        loading -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("正在读取素材…", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        }
                        visible.isEmpty() -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = when {
                                    source.isEmpty() && tab == MaterialTab.VIDEO -> "视频库还是空的，先在首页导入视频。"
                                    source.isEmpty() && tab == MaterialTab.PHOTO -> "照片库还是空的。"
                                    source.isEmpty() -> "音频库还是空的。"
                                    else -> "没有匹配的素材"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        else -> LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(visible, key = { it.file.absolutePath }) { item ->
                                MaterialRow(
                                    item = item,
                                    video = tab != MaterialTab.AUDIO,
                                    selected = item.file.absolutePath in selected,
                                    cache = thumbnailCache,
                                    onClick = { toggle(item) },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(onClick = onAddText) {
                    Text("添加文字", color = Palette.Muted)
                }
                TextButton(onClick = onAddSticker) {
                    Text("贴纸", color = Palette.Muted)
                }
                TextButton(onClick = onPickVaultPhoto) {
                    Text("保险箱照片", color = Palette.Vault)
                }
                Spacer(Modifier.weight(1f))
                AddButton(
                    enabled = selectedCount > 0,
                    onClick = {
                        if (tab == MaterialTab.VAULT) {
                            onAddVault(selectedVault)
                        } else {
                            onAdd(tab.track, selectedItems)
                        }
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun MaterialChip(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.Surface.copy(alpha = 0.6f))
            .border(
                width = 1.dp,
                color = if (active) Palette.Accent.copy(alpha = 0.7f) else Palette.Line,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Palette.Accent else Palette.Muted,
        )
    }
}

@Composable
private fun AddButton(enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (enabled) Palette.AccentBrush else androidx.compose.ui.graphics.SolidColor(Palette.Surface))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "添加",
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) Palette.OnAccent else Palette.Muted,
        )
    }
}

@Composable
private fun MaterialRow(
    item: MediaItem,
    video: Boolean,
    selected: Boolean,
    cache: MaterialThumbnailCache,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialThumbnail(item = item, video = video && item.isVideo, cache = cache)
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
                text = listOfNotNull(
                    item.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
                    formatSize(item.sizeBytes),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(50))
                .background(if (selected) Palette.Accent else Palette.Surface)
                .border(
                    width = 1.dp,
                    color = if (selected) Palette.Accent else Palette.Line,
                    shape = RoundedCornerShape(50),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "已选择",
                    tint = Palette.OnAccent,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun MaterialThumbnail(item: MediaItem, video: Boolean, cache: MaterialThumbnailCache) {
    val key = item.file.absolutePath
    var bitmap by remember(key) { mutableStateOf(cache.get(key)) }
    LaunchedEffect(key) {
        if (bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { loadThumbnail(item, video) }
        if (loaded != null) {
            cache.put(key, loaded)
            bitmap = loaded
        }
    }
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(shape)
            .background(Palette.CanvasDeep),
        contentAlignment = Alignment.Center,
    ) {
        val frame = bitmap
        when {
            item.kind == MediaKind.AUDIO -> Icon(
                imageVector = Icons.Filled.Audiotrack,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(22.dp),
            )
            frame != null -> Image(
                bitmap = frame.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(46.dp),
            )
            else -> Icon(
                imageVector = if (item.isVideo) Icons.Filled.Movie else Icons.Filled.Photo,
                contentDescription = null,
                tint = Palette.Muted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Decodes a 92 px thumbnail for one list row; null when unavailable. */
private fun loadThumbnail(item: MediaItem, video: Boolean): Bitmap? {
    if (item.kind == MediaKind.AUDIO) return null
    val path = item.file.absolutePath
    if (video) {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val atUs = (item.durationMs.coerceAtLeast(0L) / 3L) * 1000L
            retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: RuntimeException) {
            null
        } catch (e: java.io.IOException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 92) sample *= 2
        BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }.getOrNull()
}
