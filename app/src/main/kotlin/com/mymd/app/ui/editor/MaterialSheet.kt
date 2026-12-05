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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.crypto.WrongCredentialsException
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.TrackKind
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Max items one `添加` may queue (issue #6). */
const val MATERIAL_SELECT_LIMIT = 10

/** Search debounce in milliseconds, per issue #6. */
private const val SEARCH_DEBOUNCE_MS = 200L

private enum class MaterialTab(val label: String, val kind: MediaKind, val track: TrackKind) {
    VIDEO("视频", MediaKind.VIDEO, TrackKind.VIDEO),
    PHOTO("照片", MediaKind.PHOTO, TrackKind.VIDEO),
    AUDIO("音频", MediaKind.AUDIO, TrackKind.AUDIO),
}

private enum class MaterialSort(val label: String) {
    TIME("时间"),
    NAME("名称"),
    SIZE("大小"),
}

private enum class VaultFilter(val label: String, val video: Boolean, val audio: Boolean = false) {
    VIDEO("视频", true),
    PHOTO("照片", false),
    AUDIO("音频", false, audio = true),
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
    onAddVault: suspend (List<VaultEntry>) -> Unit,
    onAddText: () -> Unit,
    onAddSticker: () -> Unit,
) {
    var tab by remember { mutableStateOf(MaterialTab.VIDEO) }
    var vaultMode by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf<Map<MaterialTab, List<MediaItem>>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(MaterialSort.TIME) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var limitHit by remember { mutableIntStateOf(0) }
    val thumbnailCache = remember { MaterialThumbnailCache() }

    val unlocked by vaultStore.unlocked.collectAsState()
    val scope = rememberCoroutineScope()
    var vaultFilter by remember { mutableStateOf(VaultFilter.VIDEO) }
    var vaultEntries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    var vaultLoading by remember { mutableStateOf(false) }
    var vaultSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var password by remember { mutableStateOf("") }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val keyLabel = remember(vaultMode, unlocked) {
        vaultStore.activeKey()?.label ?: "本机密钥"
    }

    LaunchedEffect(tab) {
        selected = emptySet()
        limitHit = 0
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
            }
        }
        loaded = loaded + (tab to items)
        loading = false
    }

    LaunchedEffect(vaultMode, unlocked) {
        if (!vaultMode || !unlocked) {
            vaultEntries = emptyList()
            vaultLoading = false
            if (!vaultMode) vaultSelected = emptySet()
            return@LaunchedEffect
        }
        vaultLoading = true
        vaultEntries = withContext(Dispatchers.IO) {
            runCatching {
                vaultStore.entries().filter { it.trashedAt == null }
            }.getOrDefault(emptyList())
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
    val selectedItems = remember(selected, source) {
        source.filter { it.file.absolutePath in selected }
    }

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

    val vaultFiltered = remember(vaultEntries, vaultFilter) {
        vaultEntries.filter { it.isVideo == vaultFilter.video && it.isAudio == vaultFilter.audio }
    }
    val chosenVault = remember(vaultEntries, vaultSelected) {
        vaultEntries.filter { it.blobName in vaultSelected }
    }
    val selectionCount = if (vaultMode) vaultSelected.size else selected.size
    val addEnabled = if (vaultMode) chosenVault.isNotEmpty() && !importing else selectedItems.isNotEmpty()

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
                    text = "已选 $selectionCount/$MATERIAL_SELECT_LIMIT",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selectionCount >= MATERIAL_SELECT_LIMIT) Palette.Accent else Palette.Muted,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaterialTab.entries.forEach { entry ->
                    val count = loaded[entry]?.size
                    MaterialChip(
                        label = if (count == null) entry.label else "${entry.label} $count",
                        active = !vaultMode && tab == entry,
                        onClick = {
                            vaultMode = false
                            tab = entry
                        },
                    )
                }
                MaterialChip(
                    label = if (unlocked) "保险箱 ${vaultEntries.size}" else "保险箱",
                    active = vaultMode,
                    onClick = { vaultMode = true },
                )
            }
            if (vaultMode) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "密钥 · $keyLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (unlocked) Palette.Accent else Palette.Muted,
                    )
                    Spacer(Modifier.width(4.dp))
                    VaultFilter.entries.forEach { entry ->
                        MaterialChip(
                            label = entry.label,
                            active = vaultFilter == entry,
                            onClick = { vaultFilter = entry },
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
            } else {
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
            }
            Spacer(Modifier.height(8.dp))
            GlassCard(modifier = Modifier.fillMaxWidth(), corner = 14.dp) {
                if (vaultMode) {
                    when {
                        !unlocked -> VaultUnlockRow(
                            keyLabel = keyLabel,
                            password = password,
                            onPasswordChange = {
                                password = it
                                unlockError = null
                            },
                            error = unlockError,
                            busy = unlocking,
                            onUnlock = {
                                val chars = password.toCharArray()
                                scope.launch {
                                    unlocking = true
                                    unlockError = null
                                    try {
                                        withContext(Dispatchers.IO) { vaultStore.unlock(chars) }
                                        password = ""
                                    } catch (e: WrongCredentialsException) {
                                        unlockError = "密码或密钥不正确"
                                    } catch (e: Throwable) {
                                        unlockError = "解锁失败，请重试"
                                    } finally {
                                        chars.fill('\u0000')
                                        unlocking = false
                                    }
                                }
                            },
                        )
                        vaultLoading -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("正在读取保险箱…", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        }
                        vaultFiltered.isEmpty() -> Box(
                            Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = when (vaultFilter) {
                                    VaultFilter.VIDEO -> "保险箱里没有视频素材"
                                    VaultFilter.AUDIO -> "保险箱里没有音频素材"
                                    VaultFilter.PHOTO -> "保险箱里没有照片素材"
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
                            items(vaultFiltered, key = { it.blobName }) { entry ->
                                VaultRow(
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
                TextButton(
                    onClick = onAddText,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("添加文字", color = Palette.Muted)
                }
                TextButton(
                    onClick = onAddSticker,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("贴纸", color = Palette.Muted)
                }
                Spacer(Modifier.weight(1f))
                AddButton(
                    enabled = addEnabled,
                    label = if (importing) "导入中…" else "添加",
                    onClick = {
                        if (vaultMode) {
                            val chosen = chosenVault
                            scope.launch {
                                importing = true
                                try {
                                    onAddVault(chosen)
                                } finally {
                                    importing = false
                                }
                                onDismiss()
                            }
                        } else {
                            onAdd(tab.track, selectedItems)
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MaterialChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            // 48 dp hit target; the chip itself draws 32 dp (SPEC §16).
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(
                    if (active) Palette.Accent.copy(alpha = 0.18f)
                    else Palette.Surface.copy(alpha = 0.6f),
                )
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent.copy(alpha = 0.7f) else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) Palette.Accent else Palette.Muted,
            )
        }
    }
}

@Composable
private fun AddButton(enabled: Boolean, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .a11yButton(label, enabled = enabled, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.md)
                .clip(Radii.controlShape)
                .background(
                    if (enabled) Palette.AccentBrush
                    else androidx.compose.ui.graphics.SolidColor(Palette.Surface),
                )
                .padding(horizontal = Spacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) Palette.OnAccent else Palette.Muted,
            )
        }
    }
}

@Composable
private fun VaultUnlockRow(
    keyLabel: String,
    password: String,
    onPasswordChange: (String) -> Unit,
    error: String?,
    busy: Boolean,
    onUnlock: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "保险箱已锁定 · 密钥 $keyLabel",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("密码") },
            visualTransformation = PasswordVisualTransformation(),
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Palette.Accent,
                unfocusedBorderColor = Palette.Line,
                focusedTextColor = Palette.Ink,
                unfocusedTextColor = Palette.Ink,
                cursorColor = Palette.Accent,
                focusedLabelColor = Palette.Accent,
                unfocusedLabelColor = Palette.Muted,
            ),
        )
        if (error != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Danger,
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onUnlock,
            enabled = password.isNotEmpty() && !busy,
            colors = ButtonDefaults.buttonColors(
                containerColor = Palette.Vault,
                contentColor = Palette.OnAccent,
                disabledContainerColor = Palette.Surface,
                disabledContentColor = Palette.Muted,
            ),
            modifier = Modifier.align(Alignment.End),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Palette.OnAccent,
                )
            } else {
                Text("解锁")
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "解锁后仅在本编辑会话内保留，离开或切到后台即锁定。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun VaultRow(entry: VaultEntry, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            // Selection adds a 2 dp outline (SPEC §16), and TalkBack hears it.
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Palette.Accent else androidx.compose.ui.graphics.Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .a11yButton(
                "保险箱素材 " + entry.alias + (if (selected) "，已选择" else ""),
                selected = selected,
                onTap = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Palette.Vault.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.alias,
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    entry.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
                    formatSize(entry.sizeBytes),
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
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Palette.Accent else androidx.compose.ui.graphics.Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .a11yButton(
                item.name + (if (selected) "，已选择" else ""),
                selected = selected,
                onTap = onClick,
            )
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
