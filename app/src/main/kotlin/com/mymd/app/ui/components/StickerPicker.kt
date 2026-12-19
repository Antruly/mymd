package com.mymd.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.data.AppDirs
import com.mymd.app.data.StickerPreferences
import com.mymd.app.model.BUILTIN_STICKERS
import com.mymd.app.model.STICKER_CATEGORIES
import com.mymd.app.model.StickerCategory
import com.mymd.app.model.builtinSticker
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The twelve built-in emoji stickers still used by the photo/mosaic editors. */
val STICKER_EMOJI: List<String> = listOf(
    "😀", "😂", "😍", "😎", "🤔", "😭",
    "🔥", "👍", "🎉", "❤️", "⭐", "🐱",
)

/** One picker tab: [key] is a [StickerCategory.key]. */
private data class StickerTab(val key: String, val label: String)

private val TAB_RECENT = StickerCategory.RECENT.key
private val TAB_FAVORITE = StickerCategory.FAVORITE.key
private val TAB_IMPORT = StickerCategory.IMPORT.key

/** Columns in the library grid; thumbnails stay ~96 dp wide in the sheet. */
private const val GRID_COLUMNS = 4

private val LIBRARY_TABS: List<StickerTab> =
    STICKER_CATEGORIES.map { StickerTab(it.key, it.label) }

/** One project-local imported sticker shown in the `导入` tab. */
data class ImportedSticker(
    val path: String,
    val label: String = path.substringAfterLast('/'),
)

/**
 * The editor's sticker library (SPEC §7, issues #18/#99): 40 bundled vectors
 * split into 表情 / 箭头 / 标签 / 边框 / 节日, plus 导入 / 最近 / 收藏 tabs and
 * an `导入图片` tile.
 *
 * Thumbnails are decoded once at [THUMB_PX] and held in an [LruCache] keyed by
 * the sticker id, so a 40-item grid scrolls without re-rasterising vectors.
 * Recents (20) and stars persist in [StickerPreferences]; only built-in ids
 * are stored, never a project-local imported path. Imported stickers stay on
 * their project and are listed under 导入.
 */
@Composable
fun BuiltinStickerPicker(
    selected: String?,
    onPick: (String) -> Unit,
    onPickImage: () -> Unit,
    imported: List<ImportedSticker> = emptyList(),
    onPickImported: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember(context) { StickerPreferences(context) }
    var recent by remember(prefs) { mutableStateOf(prefs.recents()) }
    var favorites by remember(prefs) { mutableStateOf(prefs.favorites()) }
    var tab by remember { mutableStateOf(StickerCategory.FACE.key) }
    val thumbs = remember { StickerThumbCache() }
    DisposableEffect(thumbs) {
        onDispose { thumbs.clear() }
    }

    val builtinVisible = when (tab) {
        TAB_RECENT -> recent.mapNotNull(::builtinSticker)
        TAB_FAVORITE -> BUILTIN_STICKERS.filter { it.id in favorites }
        TAB_IMPORT -> emptyList()
        else -> StickerCategory.fromKey(tab)?.takeIf { it.hasBuiltins }?.let { category ->
            BUILTIN_STICKERS.filter { it.category == category }
        }.orEmpty()
    }
    val importedVisible = if (tab == TAB_IMPORT) imported else emptyList()
    val hasAny = builtinVisible.isNotEmpty() || importedVisible.isNotEmpty()

    Column(modifier = Modifier.fillMaxWidth()) {
        // Eight tabs in two rows of four: every category stays visible
        // without horizontal scrolling (#99).
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LIBRARY_TABS.chunked(4).forEach { rowTabs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowTabs.forEach { entry ->
                        CategoryTab(
                            label = entry.label,
                            active = tab == entry.key,
                            modifier = Modifier.weight(1f),
                            onClick = { tab = entry.key },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (tab == TAB_IMPORT) {
            // Offline limitation: no local image-classification model is
            // bundled, so imports are grouped by origin instead of being
            // auto-tagged into a semantic category (#99).
            Text(
                text = "导入贴纸统一归入「导入」（本机无图片识别模型，不自动细分）；" +
                    "收藏与最近仅记录内置贴纸。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        if (!hasAny && tab != TAB_IMPORT) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (tab) {
                        TAB_RECENT -> "还没有最近使用的贴纸"
                        TAB_FAVORITE -> "点贴纸右上角的 ☆ 收藏"
                        else -> "该分类暂无贴纸"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        } else {
            // Four columns; height follows the row count so a 4-item category
            // does not leave a large empty sheet below it.
            val cellCount = builtinVisible.size + importedVisible.size + 1
            val rows = ((cellCount + GRID_COLUMNS - 1) / GRID_COLUMNS)
                .coerceIn(1, 3)
            LazyVerticalGrid(
                columns = GridCells.Fixed(GRID_COLUMNS),
                modifier = Modifier
                    .fillMaxWidth()
                    .height((92 * rows + 8 * (rows - 1)).dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 4.dp),
            ) {
                gridItems(builtinVisible, key = { it.id }) { sticker ->
                    LibraryCell(
                        stickerId = sticker.id,
                        label = sticker.label,
                        active = selected == sticker.id,
                        starred = sticker.id in favorites,
                        thumbs = thumbs,
                        onPick = {
                            recent = prefs.recordRecent(sticker.id)
                            onPick(sticker.id)
                        },
                        onStar = {
                            favorites = prefs.toggleFavorite(sticker.id)
                        },
                    )
                }
                gridItems(importedVisible, key = { "import:${it.path}" }) { sticker ->
                    ImportedCell(
                        path = sticker.path,
                        label = sticker.label,
                        active = selected == sticker.path,
                        onPick = { onPickImported(sticker.path) },
                    )
                }
                item(key = "__import__") {
                    ImportCell(onClick = onPickImage)
                }
            }
        }
    }
}

/** 32 dp chip in the tab row; selected state uses an outline, not colour alone. */
@Composable
private fun CategoryTab(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(
                    if (active) Palette.Accent.copy(alpha = 0.16f)
                    else Palette.SurfaceHi.copy(alpha = 0.7f),
                )
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) Palette.Accent else Palette.Muted,
                maxLines = 1,
            )
        }
    }
}

/** One sticker tile with its 96 px thumbnail, label and star toggle. */
@Composable
private fun LibraryCell(
    stickerId: String,
    label: String,
    active: Boolean,
    starred: Boolean,
    thumbs: StickerThumbCache,
    onPick: () -> Unit,
    onStar: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val bitmap by produceState<Bitmap?>(initialValue = thumbs.thumbnail(stickerId), stickerId) {
        value = thumbs.load(stickerId)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .background(
                    if (active) Palette.Accent.copy(alpha = 0.16f)
                    else Palette.SurfaceHi.copy(alpha = 0.7f),
                )
                .border(
                    width = if (active) 1.5.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = shape,
                )
                .clickable(onClickLabel = label, onClick = onPick)
                .a11yButton(
                    "贴纸 " + label + (if (active) "，已选择" else ""),
                    selected = active,
                    onTap = onPick,
                )
                .padding(8.dp),
        ) {
            Thumbnail(
                bitmap = bitmap,
                label = label,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClickLabel = if (starred) "取消收藏" else "收藏", onClick = onStar)
                    .a11yButton(
                        (if (starred) "取消收藏 " else "收藏 ") + label,
                        selected = starred,
                        onTap = onStar,
                    ),
                contentAlignment = Alignment.TopEnd,
            ) {
                Icon(
                    imageVector = if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = null,
                    tint = if (starred) Palette.Accent else Palette.Muted,
                    modifier = Modifier
                        .padding(5.dp)
                        .size(18.dp),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.Accent else Palette.Muted,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** One project-local imported sticker, decoded from its asset path. */
@Composable
private fun ImportedCell(
    path: String,
    label: String,
    active: Boolean,
    onPick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .background(
                    if (active) Palette.Accent.copy(alpha = 0.16f)
                    else Palette.SurfaceHi.copy(alpha = 0.7f),
                )
                .border(
                    width = if (active) 1.5.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = shape,
                )
                .clickable(onClickLabel = label, onClick = onPick)
                .a11yButton(
                    "导入贴纸 " + label + (if (active) "，已选择" else ""),
                    selected = active,
                    onTap = onPick,
                )
                .padding(8.dp),
        ) {
            Thumbnail(
                bitmap = bitmap,
                label = label,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.Accent else Palette.Muted,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** The `导入图片` tile that closes the grid. */
@Composable
private fun ImportCell(onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .background(Palette.SurfaceHi.copy(alpha = 0.7f))
                .border(1.dp, Palette.Line, shape)
                .clickable(onClick = onClick)
                .a11yButton("导入图片", onTap = onClick)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.AddPhotoAlternate,
                contentDescription = null,
                tint = Palette.Muted,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "导入图片",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Thumbnail(bitmap: Bitmap?, label: String, modifier: Modifier = Modifier) {
    if (bitmap == null || bitmap.isRecycled) {
        Box(modifier = modifier)
    } else {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    }
}

/**
 * Decoded 96 px sticker thumbnails keyed by sticker id. [LruCache] keeps the
 * whole library resident (~1.5 MB at 40 entries) and recycles every bitmap it
 * evicts; call [clear] when the picker leaves composition.
 */
private class StickerThumbCache {

    /**
     * [LruCache] evicts by decoded byte count and calls [entryRemoved] for
     * every dropped entry (eviction and [clear] alike), which is where each
     * bitmap is recycled. Bitmaps are only referenced by the picker's own
     * composition, so disposing it makes recycling safe.
     */
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?,
        ) {
            if (oldValue !== newValue && !oldValue.isRecycled) oldValue.recycle()
        }
    }

    /** Cached bitmap for [id], or null when it has not been decoded yet. */
    fun thumbnail(id: String): Bitmap? = cache.get(id)?.takeIf { !it.isRecycled }

    /** Returns the cached bitmap or rasterises one at [THUMB_PX]. */
    fun load(id: String): Bitmap? {
        thumbnail(id)?.let { return it }
        val rendered = renderBuiltinSticker(id, THUMB_PX) ?: return null
        val previous = cache.put(id, rendered)
        if (previous != null && previous !== rendered && !previous.isRecycled) {
            previous.recycle()
        }
        return rendered
    }

    /** Drops and recycles every thumbnail when the picker leaves the screen. */
    fun clear() = cache.evictAll()

    companion object {
        /** Decode edge for grid thumbnails (issue #18). */
        const val THUMB_PX = 96

        private const val MAX_BYTES = 4 * 1024 * 1024
    }
}

/**
 * Horizontal emoji rail plus a `相册图片` tile. Passing null to [onPick] clears
 * the selection; the image tile only delegates to the caller's SAF launcher.
 */
@Composable
fun StickerPicker(
    selected: String?,
    onPick: (String?) -> Unit,
    onPickImage: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(STICKER_EMOJI) { emoji ->
            val active = selected == emoji
            val shape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(shape)
                    .background(
                        if (active) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHi.copy(alpha = 0.7f),
                    )
                    .border(
                        width = if (active) 1.5.dp else 1.dp,
                        color = if (active) Palette.Accent else Palette.Line,
                        shape = shape,
                    )
                    .clickable { onPick(if (active) null else emoji) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = emoji, fontSize = 22.sp, color = Palette.Ink)
            }
        }
        item {
            val shape = RoundedCornerShape(14.dp)
            RowTile(
                active = selected != null && selected !in STICKER_EMOJI,
                shape = shape,
                onClick = onPickImage,
            )
        }
    }
}

@Composable
private fun RowTile(active: Boolean, shape: RoundedCornerShape, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .height(46.dp)
            .width(76.dp)
            .clip(shape)
            .background(
                if (active) Palette.Accent.copy(alpha = 0.16f) else Palette.SurfaceHi.copy(alpha = 0.7f),
            )
            .border(
                width = if (active) 1.5.dp else 1.dp,
                color = if (active) Palette.Accent else Palette.Line,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.AddPhotoAlternate,
            contentDescription = null,
            tint = if (active) Palette.Accent else Palette.Muted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "相册图片",
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.Accent else Palette.Muted,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Renders [emoji] into a transparent square bitmap with the system emoji font.
 * The exported PNG uses this exact bitmap, so preview and output match.
 */
fun renderEmojiBitmap(emoji: String, sizePx: Int): Bitmap {
    val size = sizePx.coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = size * 0.86f
        textAlign = Paint.Align.CENTER
        color = android.graphics.Color.WHITE
    }
    val metrics = paint.fontMetrics
    val baseline = size / 2f - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(emoji, size / 2f, baseline, paint)
    return bitmap
}

/** Decodes a picked sticker image, scaling it to [targetWidth] px wide. */
fun decodeSticker(context: Context, uri: Uri, targetWidth: Int = 512): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
    } ?: return null
    if (decoded.width <= targetWidth) return decoded
    val height = (decoded.height.toLong() * targetWidth / decoded.width).toInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(decoded, targetWidth, height, true)
    if (scaled !== decoded) decoded.recycle()
    return scaled
}

/** Writes [bitmap] as a PNG into [file]; returns the file or null on failure. */
fun writeStickerPng(bitmap: Bitmap, file: File): File? = runCatching {
    file.parentFile?.mkdirs()
    var ok = false
    file.outputStream().use { stream ->
        ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
    }
    if (ok) file else null
}.getOrNull()

/** A unique temp PNG path under `work/` for one export run. */
fun stickerTempFile(emoji: Boolean, stamp: Long): File = File(
    AppDirs.work,
    if (emoji) "sticker-$stamp.png" else "sticker-img-$stamp.png",
)
