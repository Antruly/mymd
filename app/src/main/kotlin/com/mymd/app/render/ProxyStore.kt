package com.mymd.app.render

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import com.mymd.app.edit.FfmpegEditor
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lifecycle of one source's preview proxy (issue #109). */
enum class ProxyState { QUEUED, GENERATING, READY, FAILED, CANCELLED, SKIPPED }

/** Observable state used by the clip badge and the cancel control. */
data class ProxyInfo(val state: ProxyState)

/** Cancellation handle for one background transcode. */
private class ProxyJob {
    @Volatile var cancelled: Boolean = false
    @Volatile var editor: FfmpegEditor? = null
}

/**
 * Per-project 540p H.264 proxy cache (issue #22).
 *
 * Proxies live in `projects/<id>/proxy/<fingerprint>-<size>.mp4`. A source is
 * fingerprinted from its size plus a sample of its head and tail, so moving or
 * copying a file keeps the key stable without hashing gigabytes on the UI
 * thread. Generation runs on one background thread: MediaCodec transcode first,
 * ffmpeg when the hardware path is unavailable. The preview keeps showing the
 * original until the proxy is ready.
 *
 * Export never consults this store; it always opens the original source.
 */
class ProxyStore(private val projectDir: File) {

    private val proxyDir = File(projectDir, PROXY_DIR)
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mymd-proxy").apply { isDaemon = true }
    }
    private val lock = Any()

    /** source path -> proxy file, or null when it is ineligible/unavailable. */
    private val known = HashMap<String, File?>()

    /** Paths whose normal / forced probe has already been started. */
    private val requestedNormal = HashSet<String>()
    private val requestedForced = HashSet<String>()

    private val jobs = HashMap<String, ProxyJob>()
    private val _states = MutableStateFlow<Map<String, ProxyInfo>>(emptyMap())
    /** Per-source proxy lifecycle for the clip badge / cancel UI (issue #109). */
    val states: StateFlow<Map<String, ProxyInfo>> = _states.asStateFlow()

    @Volatile
    private var closed = false

    private fun publishLocked(sourcePath: String, state: ProxyState) {
        _states.value = _states.value + (sourcePath to ProxyInfo(state))
    }

    private fun clearStateLocked(sourcePath: String) {
        if (sourcePath in _states.value) _states.value = _states.value - sourcePath
    }

    /** Proxy file already resolved for [sourcePath], or null while unknown. */
    fun existing(sourcePath: String): File? = synchronized(lock) {
        val file = known[sourcePath]?.takeIf { it.isFile && it.length() > 0L }
        if (file != null && _states.value[sourcePath]?.state != ProxyState.READY) {
            publishLocked(sourcePath, ProxyState.READY)
        }
        file
    }

    /** Forgets a proxy that failed to decode so the original is used again. */
    fun invalidate(sourcePath: String) {
        synchronized(lock) {
            requestedNormal -= sourcePath
            requestedForced -= sourcePath
            known[sourcePath] = null
            publishLocked(sourcePath, ProxyState.FAILED)
        }
    }

    /**
     * Cancels a queued or running proxy for [sourcePath]. The worker skips a
     * queued task or interrupts the active transcode, and the temporary file
     * is removed so the next request starts clean.
     */
    fun cancel(sourcePath: String) {
        if (sourcePath.isBlank()) return
        val job: ProxyJob?
        synchronized(lock) {
            job = jobs[sourcePath]
            job?.cancelled = true
            requestedNormal -= sourcePath
            requestedForced -= sourcePath
            if (job != null) publishLocked(sourcePath, ProxyState.CANCELLED)
        }
        runCatching { job?.editor?.cancel() }
    }

    /** Cancels every queued/running proxy (user action or screen dispose). */
    fun cancelAll() {
        val paths = synchronized(lock) { jobs.keys.toList() }
        paths.forEach(::cancel)
    }

    /** Releases the worker; any in-flight proxy is cancelled (issue #109). */
    fun close() {
        if (closed) return
        closed = true
        cancelAll()
        executor.shutdownNow()
    }

    /**
     * Asks for a proxy for [sourcePath]; [onReady] runs on the main thread when
     * a proxy becomes usable. Repeated calls for the same source are coalesced.
     * Ineligible sources are remembered so they are only probed once.
     *
     * [force] bypasses the per-source eligibility rule: a long project previews
     * through proxies even when every source is short (issue #22b). A forced
     * project re-probes a source that a normal request already rejected.
     */
    fun request(
        sourcePath: String,
        durationMs: Long,
        force: Boolean = false,
        onReady: () -> Unit,
    ) {
        if (sourcePath.isBlank() || closed) return
        val job = ProxyJob()
        synchronized(lock) {
            if (closed) return
            if (known[sourcePath]?.isFile == true) return
            val started = if (force) requestedForced else requestedNormal
            // A normal probe does not block a later forced one; a forced probe
            // is final.
            if (sourcePath in started) return
            if (force) requestedForced += sourcePath else requestedNormal += sourcePath
            jobs[sourcePath] = job
            publishLocked(sourcePath, ProxyState.QUEUED)
        }
        runCatching {
            executor.execute {
            if (closed || job.cancelled) {
                synchronized(lock) {
                    if (jobs[sourcePath] === job) jobs.remove(sourcePath)
                    if (!closed) publishLocked(sourcePath, ProxyState.CANCELLED)
                }
                return@execute
            }
            synchronized(lock) { publishLocked(sourcePath, ProxyState.GENERATING) }
            val file = runCatching { prepare(File(sourcePath), durationMs, force, job) }
                .onFailure { Log.w(TAG, "proxy failed for ${File(sourcePath).name}: ${it.message}") }
                .getOrNull()
            val cancelled = job.cancelled || closed
            synchronized(lock) {
                val current = jobs[sourcePath] === job
                if (current) jobs.remove(sourcePath)
                if (cancelled) {
                    if (current) publishLocked(sourcePath, ProxyState.CANCELLED)
                } else if (file != null && file.isFile && file.length() > 0L) {
                    known[sourcePath] = file
                    publishLocked(sourcePath, ProxyState.READY)
                } else {
                    known[sourcePath] = null
                    publishLocked(sourcePath, ProxyState.FAILED)
                }
            }
            if (file != null && !cancelled) main.post(onReady)
            }
        }.onFailure {
            synchronized(lock) {
                if (jobs[sourcePath] === job) jobs.remove(sourcePath)
                if (sourcePath in requestedNormal || sourcePath in requestedForced) {
                    publishLocked(sourcePath, ProxyState.CANCELLED)
                }
            }
        }
    }

    private fun prepare(source: File, durationMs: Long, force: Boolean, job: ProxyJob): File? {
        if (job.cancelled || closed) return null
        if (!source.isFile || !source.canRead()) return null
        val size = source.length()
        if (size <= 0L) return null
        val key = ProxyPolicy.cacheKey(fingerprint(source), size)
        val target = File(proxyDir, key)
        if (target.isFile && target.length() > 0L) return target

        val probe = probe(source)
        if (job.cancelled || closed) return null
        val effectiveDuration = if (durationMs > 0L) durationMs else probe.durationMs
        if (!ProxyPolicy.needsProxy(effectiveDuration, probe.width, probe.height, size)) {
            // A long project forces proxies, but only where one actually
            // shrinks the picture; a source already at or below 540p decodes
            // cheaply enough that transcoding it would only add latency.
            if (!force || !ProxyPolicy.proxyWouldShrink(probe.width, probe.height)) {
                return null
            }
        }

        val displayWidth = if (probe.rotation % 180 != 0) probe.height else probe.width
        val displayHeight = if (probe.rotation % 180 != 0) probe.width else probe.height
        val (targetWidth, targetHeight) = ProxyPolicy.proxySize(displayWidth, displayHeight)
        if (targetWidth < 2 || targetHeight < 2) return null

        // The transcode keeps rotation as container metadata, so the encoder
        // scales the *unrotated* frame and the player rotates the result.
        val (rawWidth, rawHeight) = if (probe.rotation % 180 != 0) {
            targetHeight to targetWidth
        } else {
            targetWidth to targetHeight
        }
        val dir = proxyDir.apply { if (!isDirectory) mkdirs() }
        if (!dir.isDirectory) return null
        val temp = File(dir, "$key.tmp")
        temp.delete()
        val codecOk = runCatching {
            MediaCodecProxyTranscoder.transcode(
                source = source,
                target = temp,
                width = rawWidth,
                height = rawHeight,
                durationMs = effectiveDuration,
                isCancelled = { job.cancelled || closed },
            )
        }.getOrElse {
            Log.w(TAG, "MediaCodec proxy failed for ${source.name}: ${it.message}")
            false
        }
        if (job.cancelled || closed) {
            temp.delete()
            return null
        }
        val ok = codecOk ||
            ffmpegTranscode(
                source,
                temp,
                rawWidth,
                rawHeight,
                effectiveDuration,
                probe.rotation,
                job,
            )
        if (!ok || job.cancelled || closed || !temp.isFile || temp.length() <= 0L) {
            temp.delete()
            return null
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        Log.i(TAG, "proxy ready for ${source.name}: ${rawWidth}x${rawHeight} rot=${probe.rotation}, " +
            "${target.length()} bytes")
        return target.takeIf { it.isFile && it.length() > 0L }
    }

    private fun ffmpegTranscode(
        source: File,
        target: File,
        width: Int,
        height: Int,
        durationMs: Long,
        rotation: Int,
        job: ProxyJob,
    ): Boolean {
        if (job.cancelled || closed) return false
        val args = listOf(
            "-y",
            // Keep the rotation as metadata so this path matches MediaCodec.
            "-noautorotate",
            "-i", source.absolutePath,
            "-vf", "scale=$width:$height",
            "-c:v", "libx264",
            "-preset", "veryfast",
            "-b:v", "${ProxyPolicy.PROXY_BITRATE / 1000}k",
            "-an",
            "-movflags", "+faststart",
            target.absolutePath,
        )
        val editor = FfmpegEditor()
        job.editor = editor
        if (job.cancelled || closed) editor.cancel()
        val result = try {
            editor.run(args, durationMs.coerceAtLeast(1L)) { }
        } finally {
            job.editor = null
        }
        if (!result.ok) Log.w(TAG, "ffmpeg proxy failed (rot=$rotation): ${result.error}")
        return result.ok && !job.cancelled && !closed
    }

    private data class Probe(
        val width: Int,
        val height: Int,
        val rotation: Int,
        val durationMs: Long,
    )

    private fun probe(file: File): Probe = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            Probe(
                width = retriever.intMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                height = retriever.intMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                rotation = retriever.intMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION),
                durationMs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrDefault(Probe(0, 0, 0, 0))

    private fun MediaMetadataRetriever.intMetadata(key: Int): Int =
        extractMetadata(key)?.toIntOrNull() ?: 0

    /** SHA-256 over length plus a head and tail sample; stable for a file. */
    private fun fingerprint(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val length = file.length()
        digest.update(ByteBuffer.allocate(8).putLong(length).array())
        RandomAccessFile(file, "r").use { raf ->
            val sample = min(SAMPLE_BYTES, length).toInt()
            if (sample > 0) {
                val head = ByteArray(sample)
                raf.seek(0L)
                val headRead = raf.read(head)
                if (headRead > 0) digest.update(head, 0, headRead)
                if (length > sample) {
                    val tail = ByteArray(sample)
                    raf.seek(length - sample)
                    val tailRead = raf.read(tail)
                    if (tailRead > 0) digest.update(tail, 0, tailRead)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "ProxyStore"
        const val PROXY_DIR = "proxy"
        const val SAMPLE_BYTES = 256L * 1024L
    }
}

/**
 * Decoder → encoder-surface transcode used for the proxy. The decoder renders
 * directly into the encoder's input Surface, so scaling, colour conversion and
 * the muxer stay on the codec hardware. Returns false when the device cannot
 * open the pair; [ProxyStore] then falls back to ffmpeg.
 */
internal object MediaCodecProxyTranscoder {

    private const val TAG = "ProxyTranscoder"
    private const val TIMEOUT_US = 10_000L
    private const val MAX_IDLE_LOOPS = 200

    @Suppress("DEPRECATION")
    fun transcode(
        source: File,
        target: File,
        width: Int,
        height: Int,
        durationMs: Long,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        try {
            extractor.setDataSource(source.absolutePath)
            val videoTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    .orEmpty()
                    .startsWith("video/")
            } ?: return false
            extractor.selectTrack(videoTrack)
            val inputFormat = extractor.getTrackFormat(videoTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
            val rotation = if (inputFormat.containsKey(KEY_ROTATION_DEGREES)) {
                inputFormat.getInteger(KEY_ROTATION_DEGREES)
            } else {
                0
            }

            val encoderFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, ProxyPolicy.PROXY_BITRATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate(inputFormat))
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            enc.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            inputSurface = surface
            enc.start()

            val dec = MediaCodec.createDecoderByType(mime)
            decoder = dec
            dec.configure(inputFormat, surface, null, 0)
            dec.start()

            val mux = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            if (rotation != 0) mux.setOrientationHint(rotation)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderSignaled = false
            var encoderDone = false
            var idleLoops = 0
            while (!encoderDone && idleLoops < MAX_IDLE_LOOPS) {
                if (isCancelled()) return false
                var progressed = false
                if (!inputDone) {
                    val index = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = dec.getInputBuffer(index)
                        if (buffer == null) {
                            dec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(
                                    index,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                                progressed = true
                            }
                        }
                    }
                }

                while (true) {
                    val index = dec.dequeueOutputBuffer(info, 0L)
                    when {
                        index >= 0 -> {
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            dec.releaseOutputBuffer(index, true)
                            progressed = true
                            if (eos) decoderDone = true
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> progressed = true
                        else -> break
                    }
                }

                if (decoderDone && !encoderSignaled) {
                    enc.signalEndOfInputStream()
                    encoderSignaled = true
                }

                while (true) {
                    val index = enc.dequeueOutputBuffer(info, 0L)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = mux.addTrack(enc.outputFormat)
                                mux.start()
                                muxerStarted = true
                            }
                            progressed = true
                        }
                        index >= 0 -> {
                            val buffer = enc.getOutputBuffer(index)
                            if (buffer != null && info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                if (muxerStarted && trackIndex >= 0) {
                                    mux.writeSampleData(trackIndex, buffer, info)
                                }
                            }
                            enc.releaseOutputBuffer(index, false)
                            progressed = true
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                encoderDone = true
                            }
                        }
                        else -> break
                    }
                }

                idleLoops = if (progressed) 0 else idleLoops + 1
                if (!progressed) Thread.sleep(1L)
            }
            if (isCancelled()) return false
            if (!muxerStarted || trackIndex < 0) {
                Log.w(TAG, "encoder produced no track for ${source.name}")
                return false
            }
            return encoderDone
        } catch (t: Throwable) {
            Log.w(TAG, "transcode failed for ${source.name}: ${t.message}")
            return false
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun frameRate(format: MediaFormat): Int {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return 30
        return runCatching {
            val value = format.getInteger(MediaFormat.KEY_FRAME_RATE)
            if (value in 1..120) value else 30
        }.getOrDefault(30)
    }

    private const val KEY_ROTATION_DEGREES = "rotation-degrees"
}
