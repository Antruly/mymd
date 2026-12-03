package com.mymd.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymd.app.data.AppDirs
import com.mymd.app.model.BUILTIN_STICKERS
import com.mymd.app.ui.theme.Palette
import java.io.File

/** The twelve built-in emoji stickers still used by the photo/mosaic editors. */
val STICKER_EMOJI: List<String> = listOf(
    "😀", "😂", "😍", "😎", "🤔", "😭",
    "🔥", "👍", "🎉", "❤️", "⭐", "🐱",
)

/**
 * The editor's sticker rail: the twelve bundled vectors (SPEC §7) plus an
 * `导入图片` tile. Built-ins are drawn, not downloaded, and [selected] is a
 * `builtin:<name>` id so the tile can show its active ring.
 */
@Composable
fun BuiltinStickerPicker(
    selected: String?,
    onPick: (String) -> Unit,
    onPickImage: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(BUILTIN_STICKERS, key = { it.id }) { sticker ->
            val active = selected == sticker.id
            val shape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .height(62.dp)
                    .width(56.dp)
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
                    .clickable(
                        onClickLabel = sticker.label,
                        onClick = { onPick(sticker.id) },
                    )
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BuiltinStickerIcon(
                    assetId = sticker.id,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = sticker.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Palette.Accent else Palette.Muted,
                    maxLines = 1,
                )
            }
        }
        item {
            val shape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .height(62.dp)
                    .width(66.dp)
                    .clip(shape)
                    .background(Palette.SurfaceHi.copy(alpha = 0.7f))
                    .border(1.dp, Palette.Line, shape)
                    .clickable(onClick = onPickImage)
                    .padding(horizontal = 4.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.AddPhotoAlternate,
                    contentDescription = null,
                    tint = Palette.Muted,
                    modifier = Modifier.size(22.dp),
                )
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
