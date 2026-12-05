package com.mymd.app.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.mymd.app.BuildConfig
import com.mymd.app.model.Clip
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One thumbnail per 64 dp of clip width (issue #53). */
internal const val FILMSTRIP_SLOT_DP = 64f

/** Decoded frames are downsampled to this height; the strip lane is ~50 dp. */
internal const val FILMSTRIP_FRAME_HEIGHT_PX = 128

/** Frames are only decoded once scrolling has been still for this long. */
internal const val FILMSTRIP_DEBOUNCE_MS = 120L

/** In-memory and on-disk thumbnails are keyed on a clip plus a time bucket. */
internal const val FILMSTRIP_BUCKET_MS = 500L

/** Total bytes of decoded thumbnails kept in RAM. */
private const val FILMSTRIP_MEMORY_BYTES = 8 * 1024 * 1024

/**
 * Pure layout maths for the timeline filmstrip: how many frames a visible clip
 * needs and which source time each slot shows. Kept free of Android imports so
 * it is covered by `testDebugUnitTest`.
 */
internal object FilmstripSlots {

    /** `N = ceil(clipWidth / slotWidth)`, or 0 for an invisible block. */
    fun slotCount(clipWidthPx: Float, slotWidthPx: Float): Int {
        if (clipWidthPx <= 0f || slotWidthPx <= 0f) return 0
        return ceil(clipWidthPx / slotWidthPx).toInt().coerceAtLeast(1)
    }

    /**
     * Source time drawn in slot [index] of [count], centred inside the slot.
     * The result always sits within the clip's trimmed range, so a filmstrip
     * never asks the decoder for a frame the user cut away.
     */
    fun frameTimeMs(clip: Clip, index: Int, count: Int): Long {
        val start = clip.inMs.coerceAtLeast(0L)
        val end = clip.outMs.coerceAtLeast(start)
        if (count <= 0) return start
        val slot = index.coerceIn(0, count - 1)
        val offset = (end - start).toDouble() * (slot + 0.5) / count
        return (start + offset).toLong().coerceIn(start, end)
    }

    /** Coarse bucket so a slightly moved playhead/scroll reuses a frame. */
    fun bucketMs(atMs: Long): Long =
        (atMs.coerceAtLeast(0L) / FILMSTRIP_BUCKET_MS) * FILMSTRIP_BUCKET_MS

    /** In-memory key: clip plus decoded time bucket. */
    fun cacheKey(clipId: String, atMs: Long): String = "$clipId@${bucketMs(atMs)}"

    /**
     * `projects/<id>/thumbs/<clipId>-<n>.jpg` (issue #53). The clip id is
     * sanitised so a project file with an odd id cannot escape the directory.
     */
    fun fileName(clipId: String, atMs: Long): String =
        "${clipId.replace(Regex("[^A-Za-z0-9_-]"), "_")}-${bucketMs(atMs)}.jpg"
}

/** One frame the strip wants on screen. [video] frames come from a decoder. */
internal data class FilmstripRequest(
    val clipId: String,
    val sourcePath: String,
    val atMs: Long,
    val video: Boolean,
    /**
     * False for vault clips: their plaintext must not gain another on-disk
     * copy (CLAUDE.md), so the frame stays in the in-memory cache only.
     */
    val cacheOnDisk: Boolean = true,
) {
    val key: String get() = FilmstripSlots.cacheKey(clipId, atMs)
}

/**
 * Disk + decoder side of the filmstrip. Reads and writes
 * `projects/<id>/thumbs/` and extracts frames with [MediaMetadataRetriever].
 * Every method is called from the filmstrip worker thread, never from the UI
 * thread.
 */
internal class FilmstripStore(private val dir: File) {

    /** Existing thumbnail for [request], or null when it has not been made. */
    fun read(request: FilmstripRequest): Bitmap? {
        if (!request.cacheOnDisk) return null
        val file = fileFor(request)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    /**
     * Persists [bitmap] as a quality-85 JPEG. Vault frames are skipped; a
     * failed write only means the frame is decoded again next time.
     */
    fun write(request: FilmstripRequest, bitmap: Bitmap) {
        if (!request.cacheOnDisk) return
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return
        val target = fileFor(request)
        if (target.isFile && target.length() > 0L) return
        val temp = File(dir, "${target.name}.tmp")
        runCatching {
            temp.outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure {
            temp.delete()
            if (BuildConfig.DEBUG) Log.w(TAG, "thumbnail write failed: ${it.message}")
        }
    }

    /** Decodes a fresh frame; null when the source is gone or unreadable. */
    fun decode(request: FilmstripRequest): Bitmap? =
        if (request.video) decodeVideoFrame(request.sourcePath, request.atMs)
        else decodePhoto(request.sourcePath)

    private fun fileFor(request: FilmstripRequest): File =
        File(dir, FilmstripSlots.fileName(request.clipId, request.atMs))

    /**
     * One video frame at [atMs], decoded at 128 px display height and rotated
     * to the display orientation. MediaMetadataRetriever returns the unrotated
     * frame, so the rotation metadata is applied here explicitly.
     */
    private fun decodeVideoFrame(path: String, atMs: Long): Bitmap? {
        if (path.isBlank() || !File(path).isFile) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val rawWidth = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawHeight = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val swapped = rotation % 180 != 0
            val displayWidth = if (swapped) rawHeight else rawWidth
            val displayHeight = if (swapped) rawWidth else rawHeight
            val timeUs = atMs.coerceAtLeast(0L) * 1_000L
            val frame = if (displayWidth > 0 && displayHeight > 0) {
                val targetHeight = min(FILMSTRIP_FRAME_HEIGHT_PX, displayHeight)
                val targetWidth = max(2, (displayWidth * targetHeight.toDouble() / displayHeight).roundToInt())
                // getScaledFrameAtTime works in the *unrotated* frame's space.
                val rawTargetWidth = if (swapped) targetHeight else targetWidth
                val rawTargetHeight = if (swapped) targetWidth else targetHeight
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        rawTargetWidth,
                        rawTargetHeight,
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?.let { scaleToHeight(it, targetHeight) }
                }
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?.let { scaleToHeight(it, FILMSTRIP_FRAME_HEIGHT_PX) }
            }
            frame?.let { rotate(it, rotation) }
        } catch (e: RuntimeException) {
            null
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Photo clips draw one still; ImageDecoder applies EXIF rotation and
     * scales while decoding. The fallback samples large originals so a 48 MP
     * photo cannot exhaust the heap for a 128 px strip thumbnail.
     */
    private fun decodePhoto(path: String): Bitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // A software bitmap is safe to keep in the LRU and draw
                    // from a Compose Canvas; hardware bitmaps are not pooled.
                    runCatching { decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE) }
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val targetHeight = min(FILMSTRIP_FRAME_HEIGHT_PX, height)
                    val targetWidth = max(1, (width * targetHeight.toDouble() / height).roundToInt())
                    decoder.setTargetSize(targetWidth, targetHeight)
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outHeight / (sample * 2) >= FILMSTRIP_FRAME_HEIGHT_PX) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return scaleToHeight(decoded, min(FILMSTRIP_FRAME_HEIGHT_PX, decoded.height))
    }

    private fun scaleToHeight(bitmap: Bitmap, height: Int): Bitmap {
        if (height <= 0 || bitmap.height == height) return bitmap
        val width = max(1, (bitmap.width * height.toDouble() / bitmap.height).roundToInt())
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private companion object {
        const val TAG = "Filmstrip"
    }
}

/**
 * Filmstrip cache and background decoder (issue #53). Frames are published as
 * Compose [ImageBitmap]s through a bounded LRU cache; one daemon worker decodes
 * requests, so the UI thread only ever reads a map. [version] changes when a
 * frame arrives and is read from the draw scope, which invalidates the canvas
 * without recomposing the timeline.
 */
internal class FilmstripState(private val store: FilmstripStore) {

    private val memory = object : android.util.LruCache<String, ImageBitmap>(
        FILMSTRIP_MEMORY_BYTES,
    ) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    /** Read by the strip during draw; increments when a new frame lands. */
    val version = mutableIntStateOf(0)

    private val queue = ConcurrentLinkedQueue<FilmstripRequest>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val draining = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        // Decoding one 128 px frame is cheap, but a queued burst must never
        // outrank the UI: the worker yields to the render thread (issue #53).
        Thread(runnable, "mymd-filmstrip").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private var closed = false

    /** Cached frame for [clipId] at [atMs], or null while it is being made. */
    fun image(clipId: String, atMs: Long): ImageBitmap? {
        // Touching the state version subscribes the draw pass to new frames.
        version.intValue
        return memory.get(FilmstripSlots.cacheKey(clipId, atMs))
    }

    /**
     * Replaces the pending work with [requests]. Called after the 120 ms
     * scroll debounce, so a fling never queues hundreds of frames. Frames
     * already on disk still decode here, but the worker yields between them
     * (see [drain]), keeping the UI thread ahead of the queue.
     */
    fun request(requests: List<FilmstripRequest>) {
        if (closed) return
        val fresh = requests.asSequence()
            .filter { memory.get(it.key) == null && it.key !in failed }
            .distinctBy { it.key }
            .toList()
        queue.clear()
        if (fresh.isNotEmpty()) {
            queue.addAll(fresh)
            ensureWorker()
        }
    }

    fun close() {
        closed = true
        queue.clear()
        executor.shutdownNow()
        memory.evictAll()
    }

    private fun ensureWorker() {
        if (draining.compareAndSet(false, true)) {
            executor.execute(::drain)
        }
    }

    private fun drain() {
        try {
            while (!closed) {
                val request = queue.poll() ?: break
                // Small gap between frames: a 60-clip lane would otherwise
                // decode back to back and starve the UI thread's draw pass.
                // Frames already cached on disk still feel instant.
                Thread.sleep(DECODE_GAP_MS)
                if (closed) break
                val cached = runCatching { store.read(request) }.getOrNull()
                val fresh = cached == null
                val bitmap = cached ?: runCatching { store.decode(request) }.getOrNull()
                if (bitmap == null) {
                    failed += request.key
                    continue
                }
                if (fresh && request.cacheOnDisk) {
                    runCatching { store.write(request, bitmap) }
                }
                val image = bitmap.asImageBitmap()
                main.post {
                    if (closed) return@post
                    memory.put(request.key, image)
                    version.intValue++
                }
            }
        } finally {
            draining.set(false)
            if (!closed && queue.isNotEmpty()) ensureWorker()
        }
    }

    private companion object {
        /** Yield between decoded frames so the UI thread keeps its slice. */
        const val DECODE_GAP_MS = 8L
    }
}
