package com.mymd.app.render

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.io.File

/**
 * Decodes one video file into a [SurfaceTexture], one instance per timeline
 * track (issue #9).
 *
 * The decoder owns a [MediaCodec] and a [MediaExtractor]; the caller owns the
 * [surfaceTexture] and the GL context it is attached to, and must call
 * [release] before releasing that texture. All methods are main-thread only.
 *
 * Playback is pull-based: [renderFrameAt] feeds samples up to
 * `sourceMs + LOOKAHEAD_US` and renders the newest decoded frame at or before
 * `sourceMs`, so the caller can drive it at display refresh instead of running
 * a real-time playback thread. Large backward or forward jumps seek
 * automatically, which is what timeline loops and gaps rely on.
 */
class TrackDecoder(
    private val file: File,
    private val surfaceTexture: SurfaceTexture,
    /** Compositor handle of the external texture built on [surfaceTexture]. */
    val textureId: Int,
) {

    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var format: MediaFormat? = null
    private val bufferInfo = MediaCodec.BufferInfo()

    /** Output size; 0 until the codec reports its format. */
    var width = 0
        private set
    var height = 0
        private set

    /** Container duration, 0 when unknown. */
    var durationMs = 0L
        private set

    /** Container rotation hint in degrees; the renderer applies it. */
    var rotationDegrees = 0
        private set

    /** Output buffers that carried picture data, including dropped ones. */
    var decodedFrames = 0L
        private set

    /** Output buffers released to the [surfaceTexture]. */
    var renderedFrames = 0L
        private set
    var lastRenderedPtsMs = -1L
        private set

    /** Wall time from [seek] to the first frame shown afterwards; -1 if none. */
    var lastSeekLatencyMs = -1L
        private set

    /**
     * True from a [seek] until a frame at or past the requested position has
     * been rendered. A flush restarts at the previous sync point, so the caller
     * should keep pumping [renderFrameAt] while this is set.
     */
    var seekPending = false
        private set

    /** Source position of the last [seek], in milliseconds. */
    var seekTargetMs = 0L
        private set

    /**
     * True when the decoder has already decoded the frame just past the last
     * requested position and is holding it. [lastRenderedPtsMs] is then the
     * newest frame at or before that position, which is the picture a display
     * at that timestamp should show. The exporter uses this to know a frame is
     * exact instead of stopping at the first frame within a tolerance.
     */
    val holdingFutureFrame: Boolean
        get() = pendingIndex >= 0

    /** Wall time from [seek] until a frame at or past the target rendered. */
    var seekCompleteMs = -1L
        private set

    var failed = false
        private set
    var failureReason: String? = null
        private set

    private var inputEos = false
    private var outputEos = false
    private var hasRenderedFrame = false
    private var pendingIndex = -1
    private var pendingPtsUs = 0L
    private var pendingEos = false
    private var lastTargetUs = -1L
    private var seekStartedNs = 0L
    private var requestedMs = 0L
    private var released = false

    /**
     * Opens the codec and positions it at [startMs] (source time). Safe to call
     * again after a failure or surface loss; the previous codec is released.
     */
    fun prepare(startMs: Long) {
        if (released) return
        requestedMs = startMs.coerceAtLeast(0L)
        failed = false
        failureReason = null
        releaseCodec()
        try {
            openExtractor()
            openCodec()
            seekInternal(requestedMs, flush = false)
        } catch (t: Throwable) {
            fail("prepare", t)
        }
    }

    /**
     * Advances the decoder and requests the frame for [sourceMs] (source
     * milliseconds). Returns silently when the frame is already on screen.
     */
    fun renderFrameAt(sourceMs: Long) {
        if (released || failed) return
        if (surface?.isValid != true) {
            recreate()
            if (failed) return
        }
        val c = codec ?: return
        val targetUs = sourceMs.coerceAtLeast(0L) * 1_000L
        if (lastTargetUs >= 0 && (
                targetUs < lastTargetUs - BACKWARD_JUMP_US ||
                    targetUs > lastTargetUs + FORWARD_JUMP_US
                )
        ) {
            seekInternal(sourceMs.coerceAtLeast(0L), flush = true)
        }
        lastTargetUs = targetUs
        if (outputEos) return
        try {
            if (seekPending) {
                // A flush resumes at the previous sync point; catch up to the
                // requested position now instead of one buffer per display
                // frame. Intermediate frames are dropped by drain().
                val deadline = System.nanoTime() + SEEK_PUMP_BUDGET_NS
                while (true) {
                    feed(c, targetUs)
                    drain(c, targetUs)
                    if (!seekPending || outputEos) break
                    if (System.nanoTime() >= deadline) break
                }
            } else {
                feed(c, targetUs)
                drain(c, targetUs)
            }
        } catch (t: Throwable) {
            fail("decode", t)
        }
    }

    /** Flushes the codec and restarts decoding at [sourceMs]. */
    fun seek(sourceMs: Long) {
        if (released) return
        if (failed) {
            prepare(sourceMs)
            return
        }
        seekInternal(sourceMs.coerceAtLeast(0L), flush = true)
    }

    /** Releases codec, surface and extractor; the caller then drops the texture. */
    fun release() {
        if (released) return
        released = true
        releaseCodec()
    }

    // ---- setup ---------------------------------------------------------------

    private fun openExtractor() {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            var videoTrack = -1
            var videoFormat: MediaFormat? = null
            for (index in 0 until ex.trackCount) {
                val candidate = ex.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrack = index
                    videoFormat = candidate
                    break
                }
            }
            if (videoTrack < 0 || videoFormat == null) {
                error("no video track in ${file.name}")
            }
            ex.selectTrack(videoTrack)
            extractor = ex
            format = videoFormat
            width = videoFormat.intOr(MediaFormat.KEY_WIDTH, 0)
            height = videoFormat.intOr(MediaFormat.KEY_HEIGHT, 0)
            durationMs = videoFormat.longOr(MediaFormat.KEY_DURATION, 0L) / 1_000L
            rotationDegrees = videoFormat.intOr(KEY_ROTATION_DEGREES, 0)
            if (width > 0 && height > 0) {
                surfaceTexture.setDefaultBufferSize(width, height)
            }
        } catch (t: Throwable) {
            ex.release()
            throw t
        }
    }

    private fun openCodec() {
        val videoFormat = format ?: error("extractor not prepared")
        val mime = videoFormat.getString(MediaFormat.KEY_MIME)
            ?: error("video track has no mime")
        val target = Surface(surfaceTexture)
        surface = target
        val created = MediaCodec.createDecoderByType(mime)
        codec = created
        created.configure(videoFormat, target, null, 0)
        created.start()
        inputEos = false
        outputEos = false
        hasRenderedFrame = false
        pendingIndex = -1
        lastTargetUs = -1L
    }

    private fun seekInternal(sourceMs: Long, flush: Boolean) {
        requestedMs = sourceMs.coerceAtLeast(0L)
        seekTargetMs = requestedMs
        val c = codec
        val ex = extractor
        lastTargetUs = requestedMs * 1_000L
        seekStartedNs = System.nanoTime()
        lastSeekLatencyMs = -1L
        seekCompleteMs = -1L
        seekPending = true
        try {
            if (pendingIndex >= 0) {
                c?.releaseOutputBuffer(pendingIndex, false)
                pendingIndex = -1
            }
            if (flush && c != null) c.flush()
            inputEos = false
            outputEos = false
            pendingEos = false
            hasRenderedFrame = false
            ex?.seekTo(requestedMs * 1_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        } catch (t: Throwable) {
            fail("seek", t)
        }
    }

    /**
     * Rebuilds the codec when its output surface died (e.g. the GL context
     * behind the SurfaceTexture was recreated, or the producer was detached).
     */
    private fun recreate() {
        Log.w(TAG, "surface lost for ${file.name}, recreating codec")
        val resumeMs = requestedMs
        releaseCodec()
        failed = false
        failureReason = null
        try {
            openExtractor()
            openCodec()
            seekInternal(resumeMs, flush = false)
        } catch (t: Throwable) {
            fail("recreate", t)
        }
    }

    // ---- pipeline ------------------------------------------------------------

    private fun feed(c: MediaCodec, targetUs: Long) {
        val ex = extractor ?: return
        var guard = 0
        while (!inputEos && guard++ < MAX_LOOP) {
            val sampleUs = ex.sampleTime
            // Don't pull an input buffer for a sample we are not ready to use:
            // there is no way to hand an unused buffer back to the codec.
            if (sampleUs >= 0 && sampleUs > targetUs + LOOKAHEAD_US) return
            val inIndex = c.dequeueInputBuffer(0)
            if (inIndex < 0) return
            val input = c.getInputBuffer(inIndex) ?: return
            if (sampleUs < 0) {
                c.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEos = true
                return
            }
            input.clear()
            val size = ex.readSampleData(input, 0)
            if (size < 0) {
                c.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEos = true
                return
            }
            c.queueInputBuffer(inIndex, 0, size, sampleUs, 0)
            ex.advance()
        }
    }

    /**
     * Releases every output up to [targetUs], but only *renders* the newest one
     * so a seek does not enqueue a burst of stale frames into the texture.
     */
    @Suppress("DEPRECATION") // INFO_OUTPUT_BUFFERS_CHANGED is still emitted on old codecs.
    private fun drain(c: MediaCodec, targetUs: Long) {
        if (pendingIndex >= 0) {
            // Hold future frames during playback, but once a seek target is
            // reached the held frame is the result: release it to finish.
            val reachedTarget = seekPending &&
                pendingPtsUs >= seekTargetMs * 1_000L - SEEK_TOLERANCE_US
            if (!hasRenderedFrame || pendingPtsUs <= targetUs || reachedTarget) {
                val eos = pendingEos
                releaseRendered(c, pendingIndex, pendingPtsUs)
                pendingIndex = -1
                pendingEos = false
                if (eos) outputEos = true
            }
            if (pendingIndex >= 0) return
        }
        var candidateIndex = -1
        var candidatePtsUs = 0L
        var candidateEos = false
        var guard = 0
        while (guard++ < MAX_LOOP) {
            val index = c.dequeueOutputBuffer(bufferInfo, 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    applyOutputFormat(c)
                    continue
                }
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> continue
                index >= 0 -> {
                    val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (bufferInfo.size <= 0) {
                        c.releaseOutputBuffer(index, false)
                        if (eos) {
                            outputEos = true
                            // The stream ended before the seek target: the last
                            // frame is all there is, so the seek is done.
                            if (seekPending) {
                                seekPending = false
                                lastSeekLatencyMs =
                                    (System.nanoTime() - seekStartedNs) / 1_000_000L
                                seekCompleteMs = lastSeekLatencyMs
                                seekStartedNs = 0L
                            }
                            break
                        }
                        continue
                    }
                    decodedFrames++
                    val ptsUs = bufferInfo.presentationTimeUs
                    if (!hasRenderedFrame || ptsUs <= targetUs) {
                        // Superseded by a newer frame; drop without displaying.
                        if (candidateIndex >= 0) c.releaseOutputBuffer(candidateIndex, false)
                        candidateIndex = index
                        candidatePtsUs = ptsUs
                        candidateEos = eos
                        if (eos) break
                    } else {
                        // Hold the future frame: releasing it now would show the
                        // wrong picture. It is rendered when the target reaches it.
                        pendingIndex = index
                        pendingPtsUs = ptsUs
                        pendingEos = eos
                        break
                    }
                }
                else -> break
            }
        }
        if (candidateIndex >= 0) {
            releaseRendered(c, candidateIndex, candidatePtsUs)
            if (candidateEos) outputEos = true
        }
    }

    private fun applyOutputFormat(c: MediaCodec) {
        try {
            val output = c.outputFormat
            val w = output.intOr(MediaFormat.KEY_WIDTH, width)
            val h = output.intOr(MediaFormat.KEY_HEIGHT, height)
            if (w > 0 && h > 0 && (w != width || h != height)) {
                width = w
                height = h
                surfaceTexture.setDefaultBufferSize(w, h)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "output format change failed for ${file.name}: ${t.message}")
        }
    }

    private fun releaseRendered(c: MediaCodec, index: Int, ptsUs: Long) {
        c.releaseOutputBuffer(index, true)
        renderedFrames++
        lastRenderedPtsMs = ptsUs / 1_000L
        hasRenderedFrame = true
        if (seekStartedNs != 0L) {
            val elapsed = (System.nanoTime() - seekStartedNs) / 1_000_000L
            if (lastSeekLatencyMs < 0L) lastSeekLatencyMs = elapsed
            if (seekPending && ptsUs >= seekTargetMs * 1_000L - SEEK_TOLERANCE_US) {
                seekPending = false
                seekCompleteMs = elapsed
                seekStartedNs = 0L
                Log.i(
                    TAG,
                    "seek ${seekTargetMs}ms -> frame ${lastRenderedPtsMs}ms in " +
                        "${lastSeekLatencyMs}ms first frame, ${seekCompleteMs}ms settled " +
                        "(${file.name})",
                )
            }
        }
    }

    private fun releaseCodec() {
        if (pendingIndex >= 0) {
            runCatching { codec?.releaseOutputBuffer(pendingIndex, false) }
            pendingIndex = -1
        }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { surface?.release() }
        surface = null
        runCatching { extractor?.release() }
        extractor = null
        format = null
        inputEos = false
        outputEos = false
        hasRenderedFrame = false
    }

    private fun fail(stage: String, t: Throwable) {
        failed = true
        failureReason = "$stage: ${t.message ?: t.javaClass.simpleName}"
        Log.e(TAG, "decoder failed for ${file.name} ($stage): ${t.message}", t)
        releaseCodec()
    }

    private fun MediaFormat.intOr(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    private fun MediaFormat.longOr(key: String, default: Long): Long =
        if (containsKey(key)) getLong(key) else default

    private companion object {
        const val TAG = "TrackDecoder"

        /** Input is fed this far past the requested frame. */
        const val LOOKAHEAD_US = 250_000L

        /** Going back more than this means a seek, not normal playback. */
        const val BACKWARD_JUMP_US = 50_000L

        /** Forward gaps longer than this are seeked instead of decoded. */
        const val FORWARD_JUMP_US = 1_500_000L

        const val MAX_LOOP = 128

        /** Wall-clock budget for one seek catch-up call (keeps the UI responsive). */
        const val SEEK_PUMP_BUDGET_NS = 180_000_000L

        /** A frame this close behind the seek target counts as arrived. */
        const val SEEK_TOLERANCE_US = 40_000L

        const val KEY_ROTATION_DEGREES = "rotation-degrees"
    }
}
