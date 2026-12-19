package com.mymd.app.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.util.Log
import com.mymd.app.model.Clip
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.durationMs
import com.mymd.app.model.overlayClipsInDrawOrderAt
import com.mymd.app.model.stickerSidePx
import com.mymd.app.ui.components.drawBuiltinSticker
import com.mymd.app.ui.components.drawTextOverlay
import com.mymd.app.ui.editor.TimelineMap
import java.io.File
import java.util.Locale

/**
 * Synchronous timeline frame producer for the GL exporter and the consistency
 * harness (issue #12b).
 *
 * [GlPreviewView] is display-driven and coalesces frames; an export must draw
 * every frame in order, so this class owns the same decoder/transition/overlay
 * setup but drives it one timestamp at a time through
 * [GlCompositor.drawFrameSync]. Layer geometry comes from
 * [RenderTimeline.layersAt], the exact function the preview uses.
 *
 * All methods are blocking and run on the caller's thread. [release] must be
 * called before the compositor is stopped.
 */
class TimelineFramePipeline(
    private val compositor: GlCompositor,
    private val project: Project,
) {

    private class Slot(
        val trackId: String,
        var map: TimelineMap,
        var track: Track,
        val sourcePath: String,
        val decoder: TrackDecoder,
        val external: GlCompositor.ExternalTexture,
    )

    private val slots = LinkedHashMap<String, Slot>()
    private val maps = HashMap<String, TimelineMap>()
    private val clipSlots = LinkedHashMap<String, Slot>()

    private val texMatrix = FloatArray(16)
    private var blackTextureId = 0
    private var overlayTextureId = 0
    private var overlayBitmap: Bitmap? = null
    private val stickerBitmaps = HashMap<String, Bitmap?>()
    private val unavailable = HashSet<String>()

    private var released = false

    /** Decoded LUTs already uploaded to the compositor this run (issue #84). */
    private val uploadedLuts = HashSet<String>()

    /**
     * Decodes an imported LUT by content hash for the export's effect passes
     * (issue #84). Null makes a LUT pass read the identity cube.
     */
    var lutLoader: ((String) -> com.mymd.app.model.LutCube?)? = null

    /**
     * Draws the timeline frame at [timelineMs] into the compositor and blocks
     * until it has been submitted. [presentationTimeNs] is forwarded to EGL so
     * the encoder sees the timeline timestamp. Returns false on pipeline loss.
     *
     * [readback] is true only when the caller will read the pixels back to the
     * CPU (the consistency harness). That is the only place a `glFinish` runs
     * (issue #85): the export's encoder surface and the preview's display
     * surface never need one.
     */
    fun renderAt(
        timelineMs: Long,
        presentationTimeNs: Long? = null,
        readback: Boolean = false,
    ): Boolean {
        if (released) return false
        val ms = timelineMs.coerceAtLeast(0L)
        syncSlots(ms)
        if (released) return false

        val textures = HashMap<String, Int>(slots.size)
        val sourceSizes = HashMap<String, RenderTimeline.SourceSize>(slots.size)
        val texMatrices = HashMap<String, FloatArray>(slots.size)

        slots.values.toList().forEach { slot ->
            val slice = RenderTimeline.sliceAt(slot.track, slot.map, ms) ?: return@forEach
            if (!renderExact(slot.decoder, slice.sourceMs)) {
                Log.w(
                    TAG,
                    "decoder failed at $ms ms for ${File(slot.sourcePath).name}: " +
                        slot.decoder.failureReason,
                )
                unavailable += keyOf(slot.trackId, slot.sourcePath)
                releaseSlot(slot.trackId)
                return@forEach
            }
            val width = slot.decoder.width
            val height = slot.decoder.height
            if (width <= 0 || height <= 0) return@forEach
            val sideways = slot.decoder.rotationDegrees % 180 != 0
            val gotMatrix = runCatching {
                slot.external.surfaceTexture.getTransformMatrix(texMatrix)
            }.isSuccess
            textures[slot.trackId] = slot.decoder.textureId
            sourceSizes[slot.trackId] = RenderTimeline.SourceSize(
                width = if (sideways) height else width,
                height = if (sideways) width else height,
            )
            if (gotMatrix) texMatrices[slot.trackId] = texMatrix.copyOf()
        }

        // The outgoing side of a transition can be a different clip (and file)
        // than the track's current slice, so it needs its own decoder.
        val transitionClips = RenderTimeline.transitionClipsAt(project, ms)
        syncClipSlots(transitionClips, ms)
        val clipTextures = HashMap<String, RenderTimeline.ClipTexture>(transitionClips.size)
        transitionClips.forEach { (clip, startMs) ->
            val slot = clipSlots[keyOfClip(clip)] ?: return@forEach
            val source = RenderTimeline.sourceForClipAt(clip, ms, startMs)
            if (!renderExact(slot.decoder, source)) return@forEach
            val width = slot.decoder.width
            val height = slot.decoder.height
            if (width <= 0 || height <= 0) return@forEach
            val sideways = slot.decoder.rotationDegrees % 180 != 0
            val gotMatrix = runCatching {
                slot.external.surfaceTexture.getTransformMatrix(texMatrix)
            }.isSuccess
            clipTextures[clip.id] = RenderTimeline.ClipTexture(
                textureId = slot.decoder.textureId,
                external = true,
                size = RenderTimeline.SourceSize(
                    width = if (sideways) height else width,
                    height = if (sideways) width else height,
                ),
                texMatrix = if (gotMatrix) texMatrix.copyOf() else null,
            )
        }
        val desiredClipKeys = transitionClips.mapTo(HashSet()) { keyOfClip(it.first) }
        clipSlots.keys.toList().filter { it !in desiredClipKeys }.forEach { releaseClipSlot(it) }

        // Same RenderPlan the preview uses (issue #73): the export only binds
        // its own textures to the plan's draw ops. Every visible track is
        // decoded, so no availability filter is needed here.
        val sizes = HashMap<String, SizePx>(sourceSizes.size)
        sourceSizes.forEach { (key, size) ->
            sizes[key] = SizePx(size.width, size.height)
        }
        clipTextures.forEach { (clipId, texture) ->
            texture.size?.let {
                sizes[RenderPlanBuilder.clipSourceKey(clipId)] = SizePx(it.width, it.height)
            }
        }
        val plan = RenderPlanBuilder.from(
            project = project,
            atMs = ms,
            sourceSizes = sizes,
            includeOverlays = false,
        )
        val bindings = HashMap<String, DrawTexture>(sizes.size + 2)
        textures.forEach { (key, textureId) ->
            bindings[key] = DrawTexture(
                textureId = textureId,
                external = true,
                texMatrix = texMatrices[key],
            )
        }
        clipTextures.forEach { (clipId, texture) ->
            bindings[RenderPlanBuilder.clipSourceKey(clipId)] = DrawTexture(
                textureId = texture.textureId,
                external = texture.external,
                texMatrix = texture.texMatrix,
            )
        }
        // Overlays are rasterised onto one top layer; its op is the plan's
        // full-frame op, bound to the overlay canvas texture (issue #73).
        val ops = plan.composeAt(ms)
            .filter { it.needsTexture }
            .toMutableList()
        overlayLayer(ms)?.let { layer ->
            bindings[OVERLAY_SOURCE] = DrawTexture(layer.textureId)
            ops += DrawOp.fullFrame(
                sourceKey = OVERLAY_SOURCE,
                width = project.width,
                height = project.height,
                z = OVERLAY_Z,
            )
        }
        bindings[RenderPlanBuilder.BLACK_SOURCE] = DrawTexture(ensureBlackTexture())
        // 3D LUTs an effect pass samples (issue #84): decode each once.
        plan.effects.filter { it.isLut }.forEach { effect ->
            val hash = effect.lutHash ?: return@forEach
            if (hash in uploadedLuts) return@forEach
            lutLoader?.invoke(hash)?.let { cube ->
                uploadedLuts += hash
                compositor.prepareLut(cube)
            }
        }
        return compositor.drawOpsSync(
            ops = ops,
            frameWidth = project.width,
            frameHeight = project.height,
            textures = bindings,
            timeMs = ms,
            presentationTimeNs = presentationTimeNs,
            effects = plan.effects,
            readback = readback,
        )
    }

    /** Releases decoders and external textures; call before [GlCompositor.stop]. */
    fun release() {
        if (released) return
        released = true
        slots.values.forEach { slot ->
            runCatching { slot.decoder.release() }
            compositor.releaseExternalTexture(slot.external.handle)
        }
        slots.clear()
        clipSlots.values.forEach { slot ->
            runCatching { slot.decoder.release() }
            compositor.releaseExternalTexture(slot.external.handle)
        }
        clipSlots.clear()
        maps.clear()
        stickerBitmaps.clear()
    }

    // ---- decoders ------------------------------------------------------------

    /**
     * Drives [decoder] until the frame at [sourceMs] has been pushed to its
     * SurfaceTexture. Preview pumps across display frames; an export has to
     * wait, so a decode that lands late is retried within a bounded budget.
     */
    private fun renderExact(decoder: TrackDecoder, sourceMs: Long): Boolean {
        val deadline = System.nanoTime() + FRAME_WAIT_NS
        while (true) {
            if (decoder.failed) {
                Log.w(TAG, "decode error at ${sourceMs}ms: ${decoder.failureReason}")
                return false
            }
            decoder.renderFrameAt(sourceMs)
            if (decoder.failed) {
                Log.w(TAG, "decode error at ${sourceMs}ms: ${decoder.failureReason}")
                return false
            }
            // Exact frame: either the frame at [sourceMs] is on screen, or the
            // decoder already holds the next frame, so the last rendered one
            // is the newest frame at or before the timestamp (preview-identical).
            val reached = !decoder.seekPending && decoder.lastRenderedPtsMs >= 0 &&
                (decoder.lastRenderedPtsMs >= sourceMs || decoder.holdingFutureFrame)
            if (reached) return true
            if (System.nanoTime() >= deadline) {
                Log.w(
                    TAG,
                    "timed out at ${sourceMs}ms (last=${decoder.lastRenderedPtsMs}ms " +
                        "seekPending=${decoder.seekPending} decoded=${decoder.decodedFrames})",
                )
                return decoder.lastRenderedPtsMs >= 0
            }
            Thread.sleep(2L)
        }
    }

    private fun syncSlots(timelineMs: Long) {
        // Export owns the whole decoder budget (`RenderArbiter`), so unlike the
        // preview it opens every visible video track, not just the first two.
        // The output therefore composites all of them in z-order (issue #52).
        val desired = RenderTimeline.visibleTracks(project)
        val desiredIds = desired.mapTo(HashSet()) { it.id }
        slots.keys.toList().filter { it !in desiredIds }.forEach { releaseSlot(it) }

        desired.forEach { track ->
            val map = maps.getOrPut(track.id) { RenderTimeline.mapOf(track) }
            val source = sourceFor(track, map, timelineMs) ?: run {
                releaseSlot(track.id)
                return@forEach
            }
            val existing = slots[track.id]
            if (existing != null && existing.sourcePath == source) {
                existing.track = track
                existing.map = map
                return@forEach
            }
            if (existing != null) releaseSlot(track.id)
            val key = keyOf(track.id, source)
            if (key in unavailable) return@forEach
            val external = compositor.createExternalTexture() ?: return@forEach
            val decoder = TrackDecoder(File(source), external.surfaceTexture, external.handle)
            // Open at the frame about to be drawn, not at 0: a capture at a
            // late timestamp then costs one seek instead of decoding through.
            decoder.prepare(RenderTimeline.sliceAt(track, map, timelineMs)?.sourceMs ?: 0L)
            if (decoder.failed) {
                // Export must not silently drop a visible track: fail the GL
                // pass so the compatibility exporter composites every track.
                runCatching { decoder.release() }
                compositor.releaseExternalTexture(external.handle)
                throw IllegalStateException(
                    "decoder could not open ${File(source).name} for track ${track.id}",
                )
            }
            slots[track.id] = Slot(track.id, map, track, source, decoder, external)
        }
    }

    /**
     * The file a decoder should hold for [track]. Unlike the preview there is
     * no playhead to prefetch around: pick the first source in the track and
     * seek per frame. Gaps and edits only change times, not the open codec.
     */
    private fun sourceFor(track: Track, map: TimelineMap, timelineMs: Long): String? {
        RenderTimeline.sliceAt(track, map, timelineMs)?.clip?.sourcePath
            ?.takeIf { it.isNotBlank() && !isImagePath(it) }
            ?.let { return it }
        return track.clips
            .firstOrNull { it.sourcePath.isNotBlank() && !isImagePath(it.sourcePath) }
            ?.sourcePath
    }

    private fun syncClipSlots(clips: List<Pair<Clip, Long>>, timelineMs: Long) {
        val desiredKeys = clips.mapTo(HashSet()) { keyOfClip(it.first) }
        clipSlots.keys.toList().filter { it !in desiredKeys }.forEach { releaseClipSlot(it) }

        clips.forEach { (clip, startMs) ->
            val key = keyOfClip(clip)
            val existing = clipSlots[key]
            if (existing != null && existing.sourcePath == clip.sourcePath) return@forEach
            if (existing != null) releaseClipSlot(key)
            if (clip.sourcePath.isBlank() || isImagePath(clip.sourcePath)) return@forEach
            if (clip.sourcePath in unavailable) return@forEach
            val external = compositor.createExternalTexture() ?: return@forEach
            val decoder = TrackDecoder(File(clip.sourcePath), external.surfaceTexture, external.handle)
            decoder.prepare(RenderTimeline.sourceForClipAt(clip, timelineMs, startMs))
            if (decoder.failed) {
                Log.w(TAG, "transition decoder could not open ${File(clip.sourcePath).name}")
                unavailable += clip.sourcePath
                runCatching { decoder.release() }
                compositor.releaseExternalTexture(external.handle)
                return@forEach
            }
            clipSlots[key] = Slot(
                trackId = key,
                map = RenderTimeline.mapOf(
                    Track(id = key, kind = TrackKind.VIDEO, clips = listOf(clip)),
                ),
                track = Track(id = key, kind = TrackKind.VIDEO, clips = listOf(clip)),
                sourcePath = clip.sourcePath,
                decoder = decoder,
                external = external,
            )
        }
    }

    private fun releaseSlot(trackId: String) {
        val slot = slots.remove(trackId) ?: return
        runCatching { slot.decoder.release() }
        compositor.releaseExternalTexture(slot.external.handle)
    }

    private fun releaseClipSlot(key: String) {
        val slot = clipSlots.remove(key) ?: return
        runCatching { slot.decoder.release() }
        compositor.releaseExternalTexture(slot.external.handle)
    }

    // ---- overlays ------------------------------------------------------------

    /**
     * Text and stickers are Compose overlays above the preview's SurfaceView;
     * exporting them needs pixels, so they are rasterised onto a transparent
     * project-sized bitmap and composited as one top layer. Drawing helpers
     * are the same ones the preview calls, keeping geometry in sync.
     */
    /**
     * The rasterised canvas holding every text/sticker of the frame, or null
     * when there is none. The caller binds it at [OVERLAY_SOURCE]; the plan
     * supplies the full-frame op that draws it on top (issue #73).
     */
    private fun overlayLayer(timelineMs: Long): GlLayer? {
        val clips = project.overlayClipsInDrawOrderAt(timelineMs)
        if (clips.isEmpty()) return null
        val width = project.width.coerceAtLeast(1)
        val height = project.height.coerceAtLeast(1)
        val bitmap = overlayBitmap ?: Bitmap.createBitmap(
            width, height, Bitmap.Config.ARGB_8888,
        ).also {
            overlayBitmap = it
            overlayTextureId = compositor.upload(it)
        }
        if (overlayTextureId <= 0) return null
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        clips.forEach { original ->
            val shown = if (original.keyframes.isEmpty()) {
                original
            } else {
                original.copy(
                    transform = KeyframeEval.evaluatedTransformAt(original, timelineMs),
                )
            }
            val cx = (0.5f + shown.transform.x).coerceIn(0f, 1f)
            val cy = (0.5f + shown.transform.y).coerceIn(0f, 1f)
            val rotation = shown.transform.rotation
            val alpha = shown.transform.alpha.coerceIn(0f, 1f)
            val text = shown.text
            if (text != null) {
                if (text.text.isNotBlank()) {
                    val localMs = (timelineMs - shown.timelineStartMs).coerceAtLeast(0L)
                    val tf = drawTextOverlay(
                        canvas = canvas,
                        text = text,
                        frameWidthPx = width.toFloat(),
                        frameHeightPx = height.toFloat(),
                        centerX = cx,
                        centerY = cy,
                        rotation = rotation,
                        alpha = alpha,
                        localMs = localMs,
                        clipDurationMs = shown.durationMs(),
                    )
                    if (timelineMs == 0L) {
                        Log.d("TFP", "text='${text.text}' frame=${tf.left},${tf.top},${tf.width}x${tf.height} lines=${tf.lines} preset=${text.presetId}")
                    }
                }
            } else {
                drawSticker(canvas, shown, cx, cy, rotation, alpha)
            }
        }
        val uploaded = compositor.updateTexture(overlayTextureId, bitmap)
        if (timelineMs == 0L) {
            var nonZero = 0
            for (y in height / 2 - 120 until height / 2 + 120 step 4) {
                for (x in width / 2 - 240 until width / 2 + 240 step 4) {
                    if (bitmap.getPixel(x, y) != 0) nonZero++
                }
            }
            Log.d("TFP", "uploaded=$uploaded tex=$overlayTextureId nonZero=$nonZero")
        }
        if (!uploaded) return null
        return GlLayer(
            textureId = overlayTextureId,
            matrix = GlMatrix.identity(),
            alpha = 1f,
            z = OVERLAY_Z,
        )
    }

    private fun drawSticker(
        canvas: Canvas,
        clip: Clip,
        cx: Float,
        cy: Float,
        rotation: Float,
        alpha: Float,
    ) {
        if (alpha <= 0f) return
        val side = stickerSidePx(project.width.toFloat(), clip.transform.scale)
        if (side <= 0f) return
        val centerX = cx * project.width
        val centerY = cy * project.height
        val asset = clip.stickerAsset
        if (asset != null) {
            drawBuiltinSticker(
                canvas = canvas,
                id = asset,
                left = centerX - side / 2f,
                top = centerY - side / 2f,
                side = side,
                rotation = rotation,
                alpha = alpha,
            )
            return
        }
        val path = clip.stickerPath ?: return
        val bitmap = stickerBitmaps.getOrPut(path) {
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        } ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        }
        canvas.save()
        canvas.rotate(rotation, centerX, centerY)
        canvas.drawBitmap(
            bitmap,
            null,
            RectF(
                centerX - side / 2f,
                centerY - side / 2f,
                centerX + side / 2f,
                centerY + side / 2f,
            ),
            paint,
        )
        canvas.restore()
    }

    private fun ensureBlackTexture(): Int {
        if (blackTextureId > 0) return blackTextureId
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLACK)
        blackTextureId = compositor.upload(bitmap)
        if (blackTextureId <= 0) bitmap.recycle()
        return blackTextureId
    }

    private fun keyOf(trackId: String, sourcePath: String): String = "$trackId|$sourcePath"

    private fun keyOfClip(clip: Clip): String = "clip|${clip.id}"

    private fun isImagePath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private companion object {
        const val TAG = "TimelineFramePipeline"

        /** A late decode is retried for this long before giving up. */
        const val FRAME_WAIT_NS = 2_000_000_000L

        /** Above every track/transition layer (they use small multiples of 4). */
        const val OVERLAY_Z = RenderPlanBuilder.OVERLAY_Z

        /** Binding key of the rasterised text/sticker canvas. */
        const val OVERLAY_SOURCE = "overlay-canvas"

        val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    }
}
