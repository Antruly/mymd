package com.mymd.app.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.mymd.app.data.VaultStore
import com.mymd.app.media.VaultDataSourceFactory
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Browsable full-screen vault viewer. Portrait hosts a [HorizontalPager] over
 * the entries shown in the grid; landscape shows only the current entry. Every
 * page other than the current one stays inert so a neighboring video never
 * opens a player and a photo only decrypts when it is the current page.
 */
@Composable
fun VaultMediaScreen(entries: List<VaultEntry>, startIndex: Int, store: VaultStore) {
    val state = LocalAppState.current
    val unlocked by store.unlocked.collectAsState()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Backgrounding still drops the session and leaves the vault, same as the
    // single-entry viewers.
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

    if (entries.isEmpty()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text("没有可查看的内容", color = Palette.Muted)
            BackButton(Modifier.align(Alignment.TopStart))
        }
        return
    }

    val safeStart = startIndex.coerceIn(0, entries.lastIndex)
    // Survives an orientation change, so rotating keeps the same entry instead
    // of restarting at the tapped index (configChanges keeps the activity).
    val pagerState = rememberPagerState(initialPage = safeStart) { entries.size }
    val photos = remember { VaultPhotoCache() }
    // Resume a video where it was when the screen rotated and remounted.
    val positions = remember { HashMap<String, Long>() }
    // Zoom survives the portrait/landscape branch switch, which disposes the
    // page composable; it is still cleared when the pager leaves an entry.
    val zooms = remember { HashMap<String, PhotoZoom>() }

    DisposableEffect(Unit) {
        onDispose { photos.evictAll() }
    }

    val page = pagerState.currentPage.coerceIn(0, entries.lastIndex)
    val current = entries[page]

    if (landscape || !unlocked || store.session == null) {
        // Landscape: one entry only, swiping does nothing.
        if (!unlocked || store.session == null) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                Text("保险箱已锁定", color = Palette.Muted, modifier = Modifier.align(Alignment.Center))
                BackButton(Modifier.align(Alignment.TopStart))
            }
        } else {
            MediaPage(
                entry = current,
                index = page,
                total = entries.size,
                current = true,
                store = store,
                photos = photos,
                startPositionMs = positions[current.blobName] ?: 0L,
                onPositionChanged = { positions[current.blobName] = it },
                zooms = zooms,
            )
        }
        return
    }

    HorizontalPager(
        state = pagerState,
        userScrollEnabled = true,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) { pageIndex ->
        val entry = entries[pageIndex]
        val isCurrent = pageIndex == pagerState.currentPage
        MediaPage(
            entry = entry,
            index = pageIndex,
            total = entries.size,
            current = isCurrent,
            store = store,
            photos = photos,
            startPositionMs = positions[entry.blobName] ?: 0L,
            onPositionChanged = { positions[entry.blobName] = it },
            zooms = zooms,
        )
    }
}

@Composable
private fun MediaPage(
    entry: VaultEntry,
    index: Int,
    total: Int,
    current: Boolean,
    store: VaultStore,
    photos: VaultPhotoCache,
    startPositionMs: Long,
    onPositionChanged: (Long) -> Unit,
    zooms: MutableMap<String, PhotoZoom>,
) {
    when {
        entry.isVideo && current -> VaultVideoPage(
            entry = entry,
            index = index,
            total = total,
            store = store,
            startPositionMs = startPositionMs,
            onPositionChanged = onPositionChanged,
        )
        entry.isVideo -> VideoPlaceholder(entry = entry, index = index, total = total)
        entry.isAudio && current -> VaultAudioPage(
            entry = entry,
            index = index,
            total = total,
            store = store,
            startPositionMs = startPositionMs,
            onPositionChanged = onPositionChanged,
        )
        entry.isAudio -> AudioPlaceholder(entry = entry, index = index, total = total)
        else -> VaultPhotoPage(
            entry = entry,
            index = index,
            total = total,
            store = store,
            photos = photos,
            current = current,
            zooms = zooms,
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VaultVideoPage(
    entry: VaultEntry,
    index: Int,
    total: Int,
    store: VaultStore,
    startPositionMs: Long,
    onPositionChanged: (Long) -> Unit,
) {
    PlaybackScreen(
        title = entry.alias,
        subtitleBytes = entry.sizeBytes,
        isAudio = false,
        durationHintMs = entry.durationMs,
        extractItem = null,
        createPlayer = { context ->
            val blob = store.blobFor(entry)
            val factory = VaultDataSourceFactory(blob) { store.session?.kek }
            val source = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(ExoMediaItem.fromUri(Uri.fromFile(blob)))
            ExoPlayer.Builder(context).build().apply {
                setMediaSource(source)
                prepare()
                playWhenReady = true
            }
        },
        counter = "${index + 1} / $total",
        startPositionMs = startPositionMs,
        onPositionChanged = onPositionChanged,
    )
}

/** Neighbor video pages: no player, just a locked tile naming the entry. */
@Composable
private fun VideoPlaceholder(entry: VaultEntry, index: Int, total: Int) {
    LockedMediaPage(alias = entry.alias, tint = Palette.Video, index = index, total = total)
}

/** Encrypted audio plays through the vault DataSource, same as video. */
@OptIn(UnstableApi::class)
@Composable
private fun VaultAudioPage(
    entry: VaultEntry,
    index: Int,
    total: Int,
    store: VaultStore,
    startPositionMs: Long,
    onPositionChanged: (Long) -> Unit,
) {
    PlaybackScreen(
        title = entry.alias,
        subtitleBytes = entry.sizeBytes,
        isAudio = true,
        durationHintMs = entry.durationMs,
        extractItem = null,
        createPlayer = { context ->
            val blob = store.blobFor(entry)
            val factory = VaultDataSourceFactory(blob) { store.session?.kek }
            val source = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(ExoMediaItem.fromUri(Uri.fromFile(blob)))
            ExoPlayer.Builder(context).build().apply {
                setMediaSource(source)
                prepare()
                playWhenReady = true
            }
        },
        counter = "${index + 1} / $total",
        startPositionMs = startPositionMs,
        onPositionChanged = onPositionChanged,
    )
}

/** Neighbor audio pages: no player, just a locked tile naming the entry. */
@Composable
private fun AudioPlaceholder(entry: VaultEntry, index: Int, total: Int) {
    LockedMediaPage(alias = entry.alias, tint = Palette.Audio, index = index, total = total)
}

@Composable
private fun LockedMediaPage(alias: String, tint: Color, index: Int, total: Int) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = tint.copy(alpha = 0.7f),
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = alias,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }
        MediaTopBar(
            alias = alias,
            counter = "${index + 1} / $total",
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun VaultPhotoPage(
    entry: VaultEntry,
    index: Int,
    total: Int,
    store: VaultStore,
    photos: VaultPhotoCache,
    current: Boolean,
    zooms: MutableMap<String, PhotoZoom>,
) {
    val unlocked by store.unlocked.collectAsState()
    var bitmap by remember(entry.blobName) { mutableStateOf(photos.get(entry.blobName)) }
    var failed by remember(entry.blobName) { mutableStateOf(false) }

    LaunchedEffect(entry.blobName, unlocked) {
        if (bitmap != null) return@LaunchedEffect
        failed = false
        if (!unlocked || store.session == null) return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            runCatching { decryptPhoto(store, entry) }.getOrNull()
        }
        if (decoded != null) {
            photos.put(entry.blobName, decoded)
            bitmap = decoded
        } else {
            failed = true
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val image = bitmap
        when {
            failed -> Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("无法解密这张照片", color = Palette.Muted)
                Spacer(Modifier.height(10.dp))
                Text("返回列表重试", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
            }

            image == null -> CircularProgressIndicator(
                color = Palette.Accent,
                modifier = Modifier.align(Alignment.Center),
            )

            else -> ZoomableVaultPhoto(
                bitmap = image,
                contentDescription = entry.alias,
                entryKey = entry.blobName,
                current = current,
                zooms = zooms,
            )
        }

        MediaTopBar(
            alias = entry.alias,
            counter = "${index + 1} / $total",
            modifier = Modifier.align(Alignment.TopCenter),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .66f))),
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "加密照片 · 仅在内存中解密",
                color = Color.White.copy(alpha = .88f),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Text(
                text = formatSize(entry.sizeBytes),
                color = Color.White.copy(alpha = .6f),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * A vault photo that can be pinched (1×–5×), panned and double-tapped inside
 * the pager. Single-finger gestures stay unconsumed at fit scale so the
 * [HorizontalPager] still gets its swipes; once zoomed, drags pan the image
 * and are consumed so the page does not turn.
 */
@Composable
private fun ZoomableVaultPhoto(
    bitmap: Bitmap,
    contentDescription: String,
    entryKey: String,
    current: Boolean,
    zooms: MutableMap<String, PhotoZoom>,
) {
    // The transform lives in [zooms] so it outlives the composable across the
    // portrait/landscape branch switch; changing a key restarts [pointerInput]
    // so gestures always read the latest values.
    var zoomEntry by remember(entryKey) {
        mutableStateOf(zooms[entryKey] ?: PhotoZoom(MIN_ZOOM, Offset.Zero))
    }
    val zoom = zoomEntry.scale
    val pan = zoomEntry.offset
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    fun applyZoom(scale: Float, offset: Offset) {
        zoomEntry = PhotoZoom(scale, offset)
        zooms[entryKey] = zoomEntry
    }

    // Leaving the page re-centres it, so swiping back never restores a stale
    // pan. Landscape has no pager, so rotating into it keeps the zoom.
    LaunchedEffect(current) {
        if (!current) applyZoom(MIN_ZOOM, Offset.Zero)
    }

    val imageWidth = bitmap.width.toFloat()
    val imageHeight = bitmap.height.toFloat()

    // The image is laid out by ContentScale.Fit; these limits keep the scaled
    // image covering the viewport, so it can never be dragged off-screen.
    fun clampPan(candidate: Offset, atZoom: Float): Offset {
        val width = viewSize.width
        val height = viewSize.height
        if (width == 0 || height == 0) return Offset.Zero
        val fit = min(width / imageWidth, height / imageHeight)
        val maxX = ((imageWidth * fit * atZoom - width) / 2f).coerceAtLeast(0f)
        val maxY = ((imageHeight * fit * atZoom - height) / 2f).coerceAtLeast(0f)
        return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
    }

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewSize = it }
            .pointerInput(entryKey, bitmap) {
                val touchSlop = viewConfiguration.touchSlop
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                val maxTapDuration = viewConfiguration.longPressTimeoutMillis
                var lastTapUp = 0L
                var lastTapPosition = Offset.Zero

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val isSecondTap = lastTapUp != 0L &&
                        down.uptimeMillis - lastTapUp <= doubleTapTimeout &&
                        (down.position - lastTapPosition).getDistance() <= touchSlop * 2f
                    var isTap = true
                    var upTime: Long

                    while (true) {
                        val event = awaitPointerEvent()
                        // Any travel past slop rules out a tap, whether the move
                        // was ours (pan) or the pager's (swipe).
                        val downChange = event.changes.firstOrNull { it.id == down.id }
                        if (downChange != null &&
                            (downChange.position - down.position).getDistance() > touchSlop
                        ) {
                            isTap = false
                        }

                        val pressed = event.changes.filter { it.pressed }
                        when {
                            pressed.size >= 2 -> {
                                isTap = false
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                // Keep the point under the fingers fixed: scale
                                // around the previous centroid, then follow it.
                                val pivot = centroid - panChange -
                                    Offset(viewSize.width / 2f, viewSize.height / 2f)
                                val oldZoom = zoomEntry.scale
                                val newZoom = (oldZoom * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                applyZoom(
                                    newZoom,
                                    clampPan(
                                        (zoomEntry.offset - pivot) * (newZoom / oldZoom) +
                                            pivot + panChange,
                                        newZoom,
                                    ),
                                )
                                pressed.forEach { it.consume() }
                            }

                            pressed.size == 1 -> {
                                val change = pressed.first()
                                if (zoomEntry.scale > PAN_ZOOM_THRESHOLD) {
                                    val delta = change.positionChange()
                                    if (delta != Offset.Zero) {
                                        applyZoom(
                                            zoomEntry.scale,
                                            clampPan(zoomEntry.offset + delta, zoomEntry.scale),
                                        )
                                        change.consume()
                                    }
                                }
                            }
                        }

                        if (event.changes.none { it.pressed }) {
                            upTime = event.changes.maxOf { it.uptimeMillis }
                            break
                        }
                    }

                    if (!isTap || upTime - down.uptimeMillis > maxTapDuration) {
                        return@awaitEachGesture
                    }
                    if (isSecondTap) {
                        if (zoomEntry.scale > PAN_ZOOM_THRESHOLD) {
                            applyZoom(MIN_ZOOM, Offset.Zero)
                        } else {
                            val target = DOUBLE_TAP_ZOOM
                            val tapPoint = down.position -
                                Offset(viewSize.width / 2f, viewSize.height / 2f)
                            applyZoom(target, clampPan(tapPoint * (1f - target), target))
                        }
                        lastTapUp = 0L
                    } else {
                        lastTapUp = upTime
                        lastTapPosition = down.position
                    }
                }
            }
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = pan.x
                translationY = pan.y
            },
    )
}

/** Zoom limits and the scale above which drags pan instead of paging. */
private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val PAN_ZOOM_THRESHOLD = 1.05f

/** Scale plus translation for one vault photo, in page-local pixels. */
private data class PhotoZoom(val scale: Float, val offset: Offset)

/** Top scrim + back arrow, alias and page counter. */
@Composable
private fun MediaTopBar(alias: String, counter: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = .62f), Color.Transparent)),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton()
            Text(
                text = alias,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp),
            )
            Text(
                text = counter,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(end = 14.dp),
            )
        }
    }
}

@Composable
private fun BackButton(modifier: Modifier = Modifier) {
    val state = LocalAppState.current
    IconButton(onClick = { state.back() }, modifier = modifier) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "返回",
            tint = Color.White,
        )
    }
}

/** Decrypts and downscales one photo in memory; never writes plaintext to disk. */
private suspend fun decryptPhoto(store: VaultStore, entry: VaultEntry): Bitmap {
    val bytes = store.decryptBytes(entry)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, PHOTO_MAX_PX)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IllegalStateException("decode failed")
}

private fun sampleSize(width: Int, height: Int, target: Int): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    var w = width
    var h = height
    while (w / 2 > target && h / 2 > target) {
        w /= 2
        h /= 2
        sample *= 2
    }
    return sample
}

private const val PHOTO_MAX_PX = 2048
private const val PHOTO_CACHE_SIZE = 3

/** At most [PHOTO_CACHE_SIZE] decoded photos; evicted bitmaps are recycled. */
private class VaultPhotoCache : LruCache<String, Bitmap>(PHOTO_CACHE_SIZE) {
    override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) {
        if (evicted && oldValue !== newValue && !oldValue.isRecycled) oldValue.recycle()
    }
}
