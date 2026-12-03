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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.FadeRise
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.PressableScale
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatRelative
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

/** Per-kind totals for the home dashboard. */
private data class KindStat(val count: Int, val bytes: Long, val latest: Long)

private val TabularNumerals = TextStyle(fontFeatureSettings = "tnum")

private val TitleBrush = Brush.verticalGradient(listOf(Color.White, Color(0xFFBFD3EA)))

private val RecentGradients = listOf(
    Color(0xFF155063) to Color(0xFF3BE8C8),
    Color(0xFF3C2A5E) to Color(0xFFC2A7FF),
    Color(0xFF6A4A2A) to Color(0xFFFFC178),
    Color(0xFF243D6E) to Color(0xFF7EA6FF),
    Color(0xFF1C4A4A) to Color(0xFF4FD6C8),
    Color(0xFF3A2B52) to Color(0xFFB79BFF),
)

@Suppress("UNUSED_PARAMETER")
@Composable
fun HomeScreen(repository: MediaRepository, vaultStore: VaultStore) {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var stats by remember { mutableStateOf<Map<MediaKind, KindStat>>(emptyMap()) }
    var recent by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importDone by remember { mutableStateOf(0) }
    var importTotal by remember { mutableStateOf(0) }

    suspend fun refresh() {
        val (videos, photos, audio) = coroutineScope {
            val v = async { repository.listVideos() }
            val p = async { repository.listPhotos() }
            val a = async { repository.listAudio() }
            Triple(v.await(), p.await(), a.await())
        }
        stats = mapOf(
            MediaKind.VIDEO to videos.stat(),
            MediaKind.PHOTO to photos.stat(),
            MediaKind.AUDIO to audio.stat(),
        )
        recent = (videos + photos + audio).sortedByDescending { it.addedAt }.take(6)
        loaded = true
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

    val video = stats[MediaKind.VIDEO] ?: KindStat(0, 0L, 0L)
    val photo = stats[MediaKind.PHOTO] ?: KindStat(0, 0L, 0L)
    val audio = stats[MediaKind.AUDIO] ?: KindStat(0, 0L, 0L)
    val totalBytes = video.bytes + photo.bytes + audio.bytes
    val totalCount = video.count + photo.count + audio.count
    val isEmpty = totalCount == 0

    Box(Modifier.fillMaxSize()) {
        AuroraBackground {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(
                    start = 18.dp,
                    end = 18.dp,
                    top = 4.dp,
                    bottom = 120.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header") {
                    FadeRise(visible = true, delayMs = 0) {
                        HomeHeader(
                            totalCount = totalCount,
                            onSettings = { state.go(Screen.Settings) },
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                }
                item(key = "storage") {
                    FadeRise(visible = true, delayMs = 40) {
                        StorageCard(
                            video = video,
                            photo = photo,
                            audio = audio,
                            totalBytes = totalBytes,
                        )
                    }
                }
                item(key = "video") {
                    FadeRise(visible = true, delayMs = 80) {
                        CategoryTile(
                            icon = Icons.Filled.Movie,
                            tint = Palette.Accent,
                            title = "视频",
                            subtitle = videoSubtitle(video),
                            micro = null,
                            wide = true,
                            onClick = { state.go(Screen.Folder(MediaKind.VIDEO)) },
                        )
                    }
                }
                item(key = "halves") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            FadeRise(visible = true, delayMs = 120) {
                                CategoryTile(
                                    icon = Icons.Filled.Photo,
                                    tint = Palette.Blue,
                                    title = "照片",
                                    subtitle = halfSubtitle(photo, "张"),
                                    micro = "按日期浏览",
                                    wide = false,
                                    onClick = { state.go(Screen.Folder(MediaKind.PHOTO)) },
                                )
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            FadeRise(visible = true, delayMs = 160) {
                                CategoryTile(
                                    icon = Icons.Filled.MusicNote,
                                    tint = Palette.Warm,
                                    title = "音频",
                                    subtitle = halfSubtitle(audio, "个"),
                                    micro = "提取与播放",
                                    wide = false,
                                    onClick = { state.go(Screen.Folder(MediaKind.AUDIO)) },
                                )
                            }
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    item(key = "recent-header") {
                        FadeRise(visible = true, delayMs = 200) {
                            SectionHeader(
                                onViewAll = {
                                    state.go(Screen.Folder(recent.first().kind))
                                },
                            )
                        }
                    }
                    item(key = "recent-grid") {
                        FadeRise(visible = true, delayMs = 240) {
                            RecentGrid(
                                items = recent,
                                repository = repository,
                                onOpen = { state.go(Screen.Folder(it.kind)) },
                            )
                        }
                    }
                } else if (!isEmpty) {
                    // Categories exist but nothing landed in the recent list yet.
                    item(key = "recent-empty") {
                        FadeRise(visible = true, delayMs = 200) {
                            SectionHeader(onViewAll = { state.go(Screen.Folder(MediaKind.VIDEO)) })
                        }
                    }
                }
                if (isEmpty && loaded) {
                    item(key = "empty") {
                        FadeRise(visible = true, delayMs = 200) {
                            EmptyCard()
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

        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 22.dp),
        ) {
            AccentFab(
                text = "导入",
                icon = Icons.Filled.Add,
                onClick = { importLauncher.launch(arrayOf("*/*")) },
            )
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
}

@Composable
private fun HomeHeader(
    totalCount: Int,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "MyMD",
                style = MaterialTheme.typography.headlineLarge.copy(brush = TitleBrush),
                modifier = Modifier.padding(start = 2.dp),
            )
            Text(
                text = "本机媒体 · $totalCount 个文件",
                style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.3.sp),
                color = Palette.Muted,
                modifier = Modifier.padding(start = 2.dp, top = 4.dp),
            )
        }
        GlassIconButton(
            icon = Icons.Filled.Settings,
            description = "设置",
            onClick = onSettings,
        )
    }
}

@Composable
private fun StorageCard(
    video: KindStat,
    photo: KindStat,
    audio: KindStat,
    totalBytes: Long,
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), corner = 22.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "媒体占用",
                    style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.4.sp),
                    color = Palette.Muted,
                )
                Spacer(Modifier.weight(1f))
                if (totalBytes > 0) {
                    val (number, unit) = splitSize(totalBytes)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = number,
                            style = MaterialTheme.typography.headlineMedium
                                .copy(fontFeatureSettings = "tnum"),
                            color = Palette.Ink,
                        )
                        Text(
                            text = unit,
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                            modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
                        )
                    }
                }
            }
            if (totalBytes > 0) {
                SegmentBar(video = video.bytes, photo = photo.bytes, audio = audio.bytes)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendItem(Palette.Accent, "视频", video.bytes)
                    LegendItem(Palette.Blue, "照片", photo.bytes)
                    LegendItem(Palette.Warm, "音频", audio.bytes)
                }
            } else {
                Text(
                    text = "还没有媒体",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SegmentBar(video: Long, photo: Long, audio: Long) {
    val total = video + photo + audio
    val minWeight = (total * 0.02f).coerceAtLeast(1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 13.dp, bottom = 11.dp)
            .height(7.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(Color.White.copy(alpha = 0.06f)),
    ) {
        if (video > 0) {
            Box(
                Modifier
                    .weight(video.toFloat().coerceAtLeast(minWeight))
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            listOf(Palette.Accent, Color(0xFF2BB9E8)),
                        ),
                    ),
            )
        }
        if (photo > 0) {
            Box(
                Modifier
                    .weight(photo.toFloat().coerceAtLeast(minWeight))
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            listOf(Palette.Blue, Color(0xFFA2B8FF)),
                        ),
                    ),
            )
        }
        if (audio > 0) {
            Box(
                Modifier
                    .weight(audio.toFloat().coerceAtLeast(minWeight))
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            listOf(Palette.Warm, Color(0xFFFF9F6B)),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String, bytes: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
            color = Palette.Muted,
            modifier = Modifier.padding(start = 6.dp),
        )
        Text(
            text = formatSize(bytes),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
            maxLines = 1,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun CategoryTile(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    micro: String?,
    wide: Boolean,
    onClick: () -> Unit,
) {
    PressableScale { press ->
        GlassCard(
            modifier = press
                .fillMaxWidth()
                .clickable(onClick = onClick),
            corner = 18.dp,
        ) {
            if (wide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBlock(icon, tint)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.Ink,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = Palette.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    Chevron()
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBlock(icon, tint, size = 40.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 10.dp),
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Palette.Ink,
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                color = Palette.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                        Chevron()
                    }
                    if (micro != null) {
                        Text(
                            text = micro,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
                                letterSpacing = 0.4.sp,
                            ),
                            color = Palette.Muted.copy(alpha = 0.7f),
                            maxLines = 1,
                            modifier = Modifier.padding(start = 2.dp, top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IconBlock(icon: ImageVector, tint: Color, size: Dp = 44.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.linearGradient(
                    listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.05f)),
                ),
            )
            .border(1.dp, tint.copy(alpha = 0.22f), RoundedCornerShape(14.dp)),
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

@Composable
private fun Chevron() {
    Icon(
        imageVector = Icons.Filled.ChevronRight,
        contentDescription = null,
        tint = Palette.Ink.copy(alpha = 0.32f),
        modifier = Modifier.size(18.dp),
    )
}

@Composable
private fun SectionHeader(onViewAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "最近添加",
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
            ),
            color = Palette.Ink.copy(alpha = 0.9f),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "查看全部 ›",
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Accent.copy(alpha = 0.85f),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onViewAll)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun RecentGrid(
    items: List<MediaItem>,
    repository: MediaRepository,
    onOpen: (MediaItem) -> Unit,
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
                            onClick = { onOpen(item) },
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RecentCard(
    item: MediaItem,
    index: Int,
    repository: MediaRepository,
    onClick: () -> Unit,
) {
    val gradient = RecentGradients[index % RecentGradients.size]
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(gradient.first, gradient.second)))
                .border(1.dp, Palette.Line, RoundedCornerShape(14.dp)),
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
            if (item.kind == MediaKind.VIDEO && item.durationMs > 0L) {
                Text(
                    text = "▶ ${formatDuration(item.durationMs)}",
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
private fun EmptyCard() {
    GlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Palette.Accent.copy(alpha = 0.20f),
                                Palette.Accent.copy(alpha = 0.05f),
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    tint = Palette.Accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = "还没有媒体",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = "点右下角「导入」，把视频、照片或音频放进来",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private fun List<MediaItem>.stat(): KindStat = KindStat(
    count = size,
    bytes = sumOf { it.sizeBytes },
    latest = maxOfOrNull { it.addedAt } ?: 0L,
)

private fun videoSubtitle(stat: KindStat): String {
    val base = "${stat.count} 个 · ${formatSize(stat.bytes)}"
    return if (stat.count > 0) "$base · 最近 ${formatRelative(stat.latest)}" else base
}

private fun halfSubtitle(stat: KindStat, unit: String): String =
    "${stat.count} $unit · ${formatSize(stat.bytes)}"

/** "3.3 MB" -> ("3.3", "MB"); keeps the unit smaller than the number. */
private fun splitSize(bytes: Long): Pair<String, String> {
    val text = formatSize(bytes)
    val index = text.lastIndexOf(' ')
    return if (index > 0) text.substring(0, index) to text.substring(index + 1) else text to ""
}
