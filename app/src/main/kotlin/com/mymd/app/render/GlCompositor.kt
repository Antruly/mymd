package com.mymd.app.render

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor

/**
 * One textured quad drawn by [GlCompositor].
 *
 * [matrix] maps the quad's `[-1, 1]` local space to the project frame in NDC.
 * Layers are drawn in ascending [z] order, so a higher [z] is composited on top
 * and two layers that share a [z] keep their submission order.
 *
 * [texMatrix] is the `SurfaceTexture` transform for a decoded video layer
 * (sampled through `GL_TEXTURE_EXTERNAL_OES`); [external] must be true for
 * such ids and false for uploaded bitmaps.
 *
 * Alpha is premultiplied on output: textures arrive premultiplied (Android
 * bitmaps and `SurfaceTexture` frames both are), the shader scales that by
 * [alpha], and the compositor blends with `ONE, ONE_MINUS_SRC_ALPHA`.
 */
data class GlLayer(
    val textureId: Int,
    val matrix: FloatArray,
    val alpha: Float,
    val z: Int,
    val external: Boolean = false,
    val texMatrix: FloatArray? = null,
) {
    companion object {
        /**
         * A [GlLayer] for one [DrawOp] (issue #73). The op carries the whole
         * transform, so the compositor never recomputes fit, scale or offsets;
         * [texture] is resolved by the caller from the op's `sourceKey`.
         */
        fun from(
            op: DrawOp,
            frameWidth: Int,
            frameHeight: Int,
            texture: DrawTexture,
        ): GlLayer = GlLayer(
            textureId = texture.textureId,
            matrix = op.matrix(frameWidth, frameHeight),
            alpha = op.alpha,
            z = op.z,
            external = texture.external,
            texMatrix = texture.texMatrix,
        )
    }
}

/**
 * Minimal EGL14 / GLES3 compositor. All GL work happens on a private
 * [HandlerThread]; every public method may be called from any thread.
 *
 * The caller owns [output] and must not release it while the compositor is
 * running. A renderer is bound to one [Surface]: when the `SurfaceView`
 * destroys its surface, call [stop] and create a new instance once the next
 * surface exists.
 *
 * Drawing clears to opaque black, then blends each [GlLayer] in [GlLayer.z]
 * order. The content frame is letterboxed into the output surface (see
 * [setContentSize]) so resizing or rotating never stretches the picture, and
 * every layer is nudged by half an output pixel so content centred on NDC 0
 * lands on a pixel centre instead of a pixel edge. Textures uploaded with
 * [upload] keep their numeric id across EGL context loss: the same name is
 * re-bound and the retained [Bitmap] re-uploaded after the context is rebuilt,
 * so callers never have to re-map layer texture ids.
 *
 * Video decoding feeds [ExternalTexture]s: a [SurfaceTexture] attached to an
 * OES texture in this context. Those are likewise detached and re-attached
 * across context loss, so a [TrackDecoder]'s output surface keeps working.
 */
class GlCompositor(private val output: Surface) {

    /** A video texture fed by a decoder; release it with [releaseExternalTexture]. */
    class ExternalTexture internal constructor(
        /** Handle passed to [Layer.textureId] and [releaseExternalTexture]. */
        val handle: Int,
        val surfaceTexture: SurfaceTexture,
    )

    private class ExternalEntry(
        val handle: Int,
        val surfaceTexture: SurfaceTexture,
    ) {
        /** GL name in the current context, 0 while the context is gone. */
        var glName: Int = 0
    }

    private class FrameRequest(
        val layers: List<GlLayer>,
        val timeMs: Long,
        /** Encoder timestamp for `eglPresentationTimeANDROID`, null for display. */
        val presentationTimeNs: Long? = null,
    )

    private val thread = HandlerThread("GlCompositor").apply { start() }
    private val handler = Handler(thread.looper)

    private val stopped = AtomicBoolean(false)
    /** Issue #76 harness only; see [setDebugGpuFinishSync]. */
    private val awaitGpuOnReturn = AtomicBoolean(false)
    private val frameQueued = AtomicBoolean(false)
    private val pendingFrame = AtomicReference<FrameRequest?>(null)

    // ---- render-thread state -------------------------------------------------

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var mvpLocation = -1
    private var alphaLocation = -1
    private var textureLocation = -1
    private var texMatrixLocation = -1

    private var externalProgram = 0
    private var externalMvpLocation = -1
    private var externalAlphaLocation = -1
    private var externalTextureLocation = -1
    private var externalTexMatrixLocation = -1

    private var viewportWidth = 0
    private var viewportHeight = 0

    /** Content (project) frame size; letterboxed inside the viewport. */
    private var contentWidth = 0
    private var contentHeight = 0

    /** Preview zoom about the picture centre; 1 = fit (issue #69). */
    private var previewZoom = 1f
    /** Pan in viewport fractions, clamped so a zoomed picture covers the edge. */
    private var previewPanX = 0f
    private var previewPanY = 0f

    /**
     * Latest picture rectangle published for the Compose overlay layer
     * (issue #49): the real letterboxed picture in surface pixels, computed
     * from the viewport. Written on the GL thread, read on the main thread.
     */
    private val publishedGeometry = AtomicReference<GlGeometry?>(null)
    private val geometryListener = AtomicReference<((GlGeometry) -> Unit)?>(null)

    /** Bitmaps backing uploaded textures, kept so a lost context can be rebuilt. */
    private val uploaded = LinkedHashMap<Int, Bitmap>()
    private var nextTextureId = 1

    /** Video textures by handle; their GL names are context-local. */
    private val externalTextures = LinkedHashMap<Int, ExternalEntry>()
    private var nextExternalHandle = 1

    // -------------------------------------------------------------------------

    /**
     * Sets the output viewport in pixels. Safe to call whenever the surface
     * resizes; the most recent size wins. Does nothing after [stop].
     *
     * Only the viewport changes: the content projection is derived from
     * [setContentSize], so a resize or rotation letterboxes the picture instead
     * of stretching it.
     */
    fun start(width: Int, height: Int) {
        if (stopped.get()) return
        handler.post {
            if (stopped.get()) return@post
            if (!ensureEgl()) return@post
            val nextWidth = if (width > 0) width else querySurfaceWidth()
            val nextHeight = if (height > 0) height else querySurfaceHeight()
            applyViewport(nextWidth, nextHeight)
        }
    }

    /**
     * Sets the project (content) frame size in pixels. Layers are projected into
     * this aspect ratio and the result is panned/letterboxed inside the output
     * viewport, so the picture keeps its proportions on any surface. Pass
     * non-positive values to fall back to the viewport aspect.
     */
    fun setContentSize(width: Int, height: Int) {
        if (stopped.get()) return
        handler.post {
            if (stopped.get()) return@post
            if (width > 0 && height > 0) {
                contentWidth = width
                contentHeight = height
            } else {
                contentWidth = 0
                contentHeight = 0
            }
            publishPictureRect()
        }
    }

    /**
     * Sets the preview picture transform without touching the export path:
     * [zoom] 1..3 about the picture centre and [panX]/[panY] as fractions of
     * the viewport, clamped so the picture still fills an axis it is larger
     * than. Preview-only; the exporter has its own compositor instance.
     */
    fun setPreviewTransform(zoom: Float, panX: Float, panY: Float) {
        if (stopped.get()) return
        handler.post {
            if (stopped.get()) return@post
            val z = zoom.takeIf { it.isFinite() }?.coerceIn(1f, PREVIEW_MAX_ZOOM) ?: 1f
            if (z == previewZoom && panX == previewPanX && panY == previewPanY) return@post
            previewZoom = z
            previewPanX = panX
            previewPanY = panY
            publishPictureRect()
        }
    }

    /** Applies a viewport size on the render thread without stretching. */
    private fun applyViewport(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (width == viewportWidth && height == viewportHeight) return
        viewportWidth = width
        viewportHeight = height
        GLES30.glViewport(0, 0, width, height)
        publishPictureRect()
    }

    /**
     * The picture rectangle the compositor currently draws at, in surface
     * pixels (issue #49). The Compose overlay layer maps normalised overlay
     * coordinates through exactly this rect, so the selection handles wrap the
     * rendered pixels in portrait, landscape and any content aspect.
     */
    fun currentPictureRect(): PictureViewport =
        publishedGeometry.get()?.picture ?: PictureViewport.EMPTY

    /**
     * Listens for viewport/content-size changes on the render thread (issue
     * #49). Called once with the current geometry when registered and again
     * after every change; the callback runs on the GL thread and must not
     * touch views directly.
     */
    fun setGeometryListener(listener: ((GlGeometry) -> Unit)?) {
        geometryListener.set(listener)
        if (listener == null) return
        handler.post {
            publishedGeometry.get()?.let(listener)
        }
    }

    /** Recomputes and publishes the geometry after a size change. */
    private fun publishPictureRect() {
        if (viewportWidth <= 0 || viewportHeight <= 0) return
        val geometry = GlGeometry(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            // The drawn rect, with the half-pixel nudge the projection applies
            // to every layer: the overlay must see the pixels that exist.
            picture = GlViewport.drawnPreviewRect(
                viewportWidth,
                viewportHeight,
                contentWidth,
                contentHeight,
                previewZoom,
                previewPanX,
                previewPanY,
            ),
        )
        publishedGeometry.set(geometry)
        geometryListener.get()?.invoke(geometry)
    }

    /**
     * The projection from layer/NCD frame space to the viewport, and the black
     * bars around it. Layers are authored in the project frame; the frame is
     * fitted into the viewport (no stretch), leaving black bars. The half-pixel
     * correction keeps a layer centred on NDC 0 on a pixel centre.
     */
    private fun contentProjection(): FloatArray {
        val vw = viewportWidth
        val vh = viewportHeight
        val cw = if (contentWidth > 0) contentWidth else vw
        val ch = if (contentHeight > 0) contentHeight else vh
        if (vw <= 0 || vh <= 0 || cw <= 0 || ch <= 0) return GlMatrix.identity()
        // One source of truth with the overlay layer (issue #49): the fit is
        // GlViewport's, so the published picture rect and the projected quad
        // cannot diverge. The preview zoom/pan (issue #69) scales and shifts
        // that same rect; export never sets it.
        val fit = GlViewport.pictureRect(vw, vh, cw, ch)
        val picture = GlViewport.previewPictureRect(
            vw,
            vh,
            cw,
            ch,
            previewZoom,
            previewPanX,
            previewPanY,
        )
        val fitX = picture.width / vw
        val fitY = picture.height / vh
        val centreShiftX = (picture.left + picture.width / 2f - vw / 2f) * 2f / vw
        val centreShiftY = (picture.top + picture.height / 2f - vh / 2f) * 2f / vh
        // The content rectangle is centred on the viewport. Nudge it (and every
        // layer with it) by the sub-pixel amount that puts the centre on a
        // pixel centre, not a pixel boundary: without this a layer centred at
        // NDC 0 straddles four pixels and shimmers when it moves by fractions
        // of a pixel in slow motion.
        val shiftX = 2f * halfPixelDelta(vw / 2f) / vw
        val shiftY = 2f * halfPixelDelta(vh / 2f) / vh
        return floatArrayOf(
            fitX, 0f, 0f, 0f,
            0f, fitY, 0f, 0f,
            0f, 0f, 1f, 0f,
            shiftX + centreShiftX, shiftY + centreShiftY, 0f, 1f,
        )
    }

    /** Distance to the nearest pixel centre (pixel centres sit at `k + 0.5`). */
    private fun halfPixelDelta(centrePx: Float): Float {
        val fract = centrePx - floor(centrePx)
        return 0.5f - fract
    }

    /**
     * Submits the frame described by [ops], resolving each op's texture from
     * [textures] by `sourceKey` (issue #73). This is the compositor's only
     * geometry entry point for the editor: the ops already carry every rect,
     * rotation and alpha, so nothing here recomputes a fit or a transform.
     * Ops without a texture are skipped.
     */
    fun drawOps(
        ops: List<DrawOp>,
        frameWidth: Int,
        frameHeight: Int,
        textures: Map<String, DrawTexture>,
        timeMs: Long,
    ) {
        val layers = ops.mapNotNull { op ->
            val texture = op.sourceKey?.let { textures[it] } ?: return@mapNotNull null
            GlLayer.from(op, frameWidth, frameHeight, texture)
        }
        drawFrame(layers, timeMs)
    }

    /**
     * Submits a frame. The request is coalesced: if frames are produced faster
     * than they render, only the latest one is drawn. [timeMs] is reserved for
     * time-dependent layer animation.
     */
    fun drawFrame(layers: List<GlLayer>, timeMs: Long) {
        if (stopped.get()) return
        // Copy matrices now: callers are free to mutate or reuse their arrays,
        // and sort once here so the render thread only walks a stable list.
        val snapshot = snapshot(layers)
        pendingFrame.set(FrameRequest(snapshot, timeMs))
        if (frameQueued.compareAndSet(false, true)) {
            val posted = handler.post(renderRunnable)
            if (!posted) {
                frameQueued.set(false)
                stopped.set(true)
            }
        }
    }

    /**
     * Draws [layers] and swaps the buffer before returning (issue #12b).
     * Used by the exporter, where every frame must reach the encoder surface
     * in order: unlike [drawFrame] this never coalesces or drops a frame.
     * [presentationTimeNs] is passed to `eglPresentationTimeANDROID` so the
     * encoder timestamps the frame instead of stamping it with wall time.
     *
     * Returns false when the compositor is stopped or the frame could not be
     * rendered; the caller should abort an export in that case.
     */
    fun drawFrameSync(
        layers: List<GlLayer>,
        timeMs: Long,
        presentationTimeNs: Long? = null,
    ): Boolean {
        if (stopped.get()) return false
        if (Looper.myLooper() == thread.looper) {
            // Never deadlock a GL callback; the capture/export loops run on
            // their own thread, so this path is only a defensive fallback.
            return false
        }
        val snapshot = snapshot(layers)
        val latch = CountDownLatch(1)
        val rendered = AtomicBoolean(false)
        // Issue #76 harness: after the swap, wait for the GPU to drain so a
        // timing loop can treat the call as "submit + GPU done", the same
        // contract as the native prototype's glFinish. No-op in production.
        val debugFinish = awaitGpuOnReturn.get()
        val posted = handler.post {
            if (!stopped.get() && ensureEgl()) {
                // A queued asynchronous frame would otherwise render after
                // this one and leave a stale image on the encoder surface.
                pendingFrame.set(null)
                render(FrameRequest(snapshot, timeMs, presentationTimeNs))
                if (debugFinish) GLES30.glFinish()
                rendered.set(true)
            }
            latch.countDown()
        }
        if (!posted) return false
        return try {
            latch.await(10, TimeUnit.SECONDS) && rendered.get()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /**
     * Blocking counterpart of [drawOps] for the exporter (issue #73): every
     * frame reaches the encoder surface in order and [presentationTimeNs]
     * timestamps it. Returns false on pipeline loss.
     */
    fun drawOpsSync(
        ops: List<DrawOp>,
        frameWidth: Int,
        frameHeight: Int,
        textures: Map<String, DrawTexture>,
        timeMs: Long,
        presentationTimeNs: Long? = null,
    ): Boolean {
        val layers = ops.mapNotNull { op ->
            val texture = op.sourceKey?.let { textures[it] } ?: return@mapNotNull null
            GlLayer.from(op, frameWidth, frameHeight, texture)
        }
        return drawFrameSync(layers, timeMs, presentationTimeNs)
    }

    /**
     * Debug-harness hook (issue #76): make [drawFrameSync] issue a `glFinish`
     * after the swap, so a timing loop sees "submit + GPU done" like the
     * native prototype's contract. No production caller enables this.
     */
    fun setDebugGpuFinishSync(enabled: Boolean) {
        awaitGpuOnReturn.set(enabled)
    }

    /** Deep-copies a layer list so the render thread sees a stable snapshot. */
    private fun snapshot(layers: List<GlLayer>): List<GlLayer> =
        layers
            .sortedBy { it.z }
            .map {
                GlLayer(
                    textureId = it.textureId,
                    matrix = it.matrix.copyOf(),
                    alpha = it.alpha,
                    z = it.z,
                    external = it.external,
                    texMatrix = it.texMatrix?.copyOf(),
                )
            }

    /**
     * Uploads [bitmap] as an RGBA texture and returns its id, or -1 on failure.
     * Blocks the calling thread until the GL thread has done the upload; never
     * call it from a GL callback. The bitmap must stay unmodified (not
     * recycled) until [stop], because it is retained for context-loss recovery.
     */
    fun upload(bitmap: Bitmap): Int {
        if (stopped.get()) return -1
        if (Looper.myLooper() == thread.looper) return uploadOnGlThread(bitmap)
        val latch = CountDownLatch(1)
        var result = -1
        val posted = handler.post {
            result = uploadOnGlThread(bitmap)
            latch.countDown()
        }
        if (!posted) return -1
        return try {
            if (latch.await(5, TimeUnit.SECONDS)) result else -1
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            -1
        }
    }

    /**
     * Re-uploads [bitmap] into an existing texture id returned by [upload].
     * Used by the exporter's per-frame overlay canvas (issue #12b); the same
     * bitmap may be mutated between calls. Blocks until the GL thread is done.
     */
    fun updateTexture(id: Int, bitmap: Bitmap): Boolean {
        if (stopped.get() || id <= 0) return false
        if (Looper.myLooper() == thread.looper) return updateTextureOnGlThread(id, bitmap)
        val latch = CountDownLatch(1)
        var result = false
        val posted = handler.post {
            result = updateTextureOnGlThread(id, bitmap)
            latch.countDown()
        }
        if (!posted) return false
        return try {
            if (latch.await(5, TimeUnit.SECONDS)) result else false
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun updateTextureOnGlThread(id: Int, bitmap: Bitmap): Boolean {
        if (stopped.get() || bitmap.isRecycled || !uploaded.containsKey(id)) return false
        if (!ensureEgl()) return false
        uploaded[id] = bitmap
        return uploadTexture(id, bitmap)
    }


    /**
     * Creates an OES texture bound to a fresh [SurfaceTexture] on the GL
     * thread. Feed the returned texture to a video decoder and draw layers
     * with `external = true`. Blocks until the texture exists.
     *
     * Returns null when the compositor is stopped or the context cannot be
     * created. Every successful call must be paired with
     * [releaseExternalTexture].
     */
    fun createExternalTexture(): ExternalTexture? {
        if (stopped.get()) return null
        if (Looper.myLooper() == thread.looper) return createExternalTextureOnGlThread()
        val latch = CountDownLatch(1)
        val result = AtomicReference<ExternalTexture?>(null)
        val posted = handler.post {
            result.set(createExternalTextureOnGlThread())
            latch.countDown()
        }
        if (!posted) return null
        return try {
            if (latch.await(5, TimeUnit.SECONDS)) result.get() else null
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    /**
     * Detaches and frees a texture from [createExternalTexture]. Does nothing
     * for unknown handles or after [stop] (the context teardown already
     * detached it). Idempotent.
     */
    fun releaseExternalTexture(handle: Int) {
        val posted = handler.post {
            val entry = externalTextures.remove(handle) ?: return@post
            releaseExternalEntry(entry)
        }
        if (!posted) {
            // The render thread is gone; the SurfaceTexture can still be freed.
            externalTextures.remove(handle)?.surfaceTexture?.let {
                runCatching { it.release() }
            }
        }
    }

    /**
     * Tears the GL context down and quits the render thread. Idempotent, and
     * safe to call from any thread (including inside a GL callback). The output
     * [Surface] is left untouched for its owner.
     */
    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        val onRenderThread = Looper.myLooper() == thread.looper
        if (onRenderThread) {
            releaseGl()
            thread.quitSafely()
        } else {
            val latch = CountDownLatch(1)
            if (handler.post {
                    releaseGl()
                    latch.countDown()
                }
            ) {
                try {
                    // Bounded so a wedged driver cannot ANR the caller (the main
                    // thread calls stop() from SurfaceHolder.Callback).
                    latch.await(1_500, TimeUnit.MILLISECONDS)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            thread.quitSafely()
            try {
                thread.join(500)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        pendingFrame.set(null)
    }

    // ---- frame loop ----------------------------------------------------------

    private val renderRunnable = Runnable {
        frameQueued.set(false)
        val frame = pendingFrame.getAndSet(null) ?: return@Runnable
        if (stopped.get()) return@Runnable
        if (!ensureEgl()) return@Runnable
        render(frame)
    }

    private fun render(frame: FrameRequest) {
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            viewportWidth = querySurfaceWidth()
            viewportHeight = querySurfaceHeight()
            if (viewportWidth <= 0 || viewportHeight <= 0) return
            publishPictureRect()
        }
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        // Premultiplied alpha: the fragment shader multiplies colour and alpha
        // by the layer alpha, and the blend adds the premultiplied source to
        // the destination scaled by one-minus-alpha. Straight-alpha source
        // colour with SRC_ALPHA blending would darken the edges, so the same
        // pair handles both bitmap and video layers.
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        val projection = contentProjection()
        GLES30.glBindVertexArray(vao)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        // Pull the latest decoder frame into every OES texture, even for layers
        // this frame does not draw, so stale frames cannot queue up.
        externalTextures.values.forEach { entry ->
            if (entry.glName == 0) return@forEach
            try {
                entry.surfaceTexture.updateTexImage()
            } catch (t: Throwable) {
                Log.w(TAG, "updateTexImage failed: ${t.message}")
            }
        }

        var activeProgram = -1
        frame.layers.forEach { layer ->
            if (layer.external) {
                val entry = externalTextures[layer.textureId] ?: return@forEach
                if (entry.glName == 0 || layer.matrix.size != 16) return@forEach
                if (activeProgram != externalProgram) {
                    GLES30.glUseProgram(externalProgram)
                    GLES30.glUniform1i(externalTextureLocation, 0)
                    activeProgram = externalProgram
                }
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, entry.glName)
                GLES30.glUniform1f(
                    externalAlphaLocation, layer.alpha.coerceIn(0f, 1f),
                )
                GLES30.glUniformMatrix4fv(
                    externalMvpLocation, 1, false,
                    GlMatrix.multiply(projection, layer.matrix), 0,
                )
                // Our quad has v=0 on its top edge (bitmap convention); the
                // SurfaceTexture matrix expects the opposite, so compose with
                // a vertical flip.
                val st = layer.texMatrix ?: IDENTITY
                GLES30.glUniformMatrix4fv(
                    externalTexMatrixLocation, 1, false, GlMatrix.multiply(st, FLIP_V), 0,
                )
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            } else {
                // Non-texture ids (0, or the renderer's -1 black placeholder
                // if that upload failed) draw nothing rather than sampling an
                // unbound name (issue #16).
                if (layer.textureId <= 0 || layer.matrix.size != 16) return@forEach
                if (activeProgram != program) {
                    GLES30.glUseProgram(program)
                    GLES30.glUniform1i(textureLocation, 0)
                    activeProgram = program
                }
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.textureId)
                GLES30.glUniform1f(alphaLocation, layer.alpha.coerceIn(0f, 1f))
                GLES30.glUniformMatrix4fv(
                    mvpLocation, 1, false, GlMatrix.multiply(projection, layer.matrix), 0,
                )
                GLES30.glUniformMatrix4fv(texMatrixLocation, 1, false, IDENTITY, 0)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            }
        }

        GLES30.glBindVertexArray(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        if (logGlErrors("draw")) {
            // A lost context cannot be recovered in place; drop it and let the
            // next frame rebuild the EGL state and re-upload the textures.
            teardownEgl()
            return
        }

        // Encoder input surfaces timestamp frames from EGL, not from a
        // MediaCodec input buffer; without this the muxer would see wall
        // clock instead of the timeline position (issue #12b).
        frame.presentationTimeNs?.let { pts ->
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, pts)
        }

        if (!EGL14.eglSwapBuffers(display, eglSurface)) {
            val error = EGL14.eglGetError()
            when (error) {
                EGL14.EGL_CONTEXT_LOST,
                EGL14.EGL_BAD_CONTEXT,
                EGL14.EGL_BAD_SURFACE,
                EGL14.EGL_BAD_NATIVE_WINDOW,
                -> {
                    Log.w(TAG, "swap failed (0x${Integer.toHexString(error)}), rebuilding")
                    teardownEgl()
                }
                else -> Log.w(TAG, "eglSwapBuffers failed 0x${Integer.toHexString(error)}")
            }
        }
    }

    // ---- EGL lifecycle -------------------------------------------------------

    private fun ensureEgl(): Boolean {
        if (context != EGL14.EGL_NO_CONTEXT && eglSurface != EGL14.EGL_NO_SURFACE) {
            // The context is current on this thread until we tear it down, so a
            // cheap check is enough; a lost context fails the next GL call and
            // is handled by the error paths instead of stalling every frame.
            return true
        }
        return createEgl()
    }

    private fun createEgl(): Boolean {
        if (!output.isValid) {
            Log.w(TAG, "output surface is not valid")
            return false
        }
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) {
            logEglError("eglGetDisplay")
            return false
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            logEglError("eglInitialize")
            display = EGL14.EGL_NO_DISPLAY
            return false
        }

        val es3Attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        var chosen = EGL14.eglChooseConfig(
            display, es3Attribs, 0, configs, 0, configs.size, numConfigs, 0,
        )
        if (!chosen || numConfigs[0] == 0) {
            // Older drivers may not advertise the ES3 renderable bit even when
            // an ES3 context can be created; retry without constraining it.
            val fallback = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE,
            )
            chosen = EGL14.eglChooseConfig(
                display, fallback, 0, configs, 0, configs.size, numConfigs, 0,
            )
        }
        if (!chosen || numConfigs[0] == 0) {
            logEglError("eglChooseConfig")
            teardownEgl()
            return false
        }
        val eglConfig = configs[0] ?: run {
            teardownEgl()
            return false
        }

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE,
        )
        context = EGL14.eglCreateContext(
            display, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0,
        )
        if (context == EGL14.EGL_NO_CONTEXT) {
            logEglError("eglCreateContext")
            teardownEgl()
            return false
        }

        eglSurface = EGL14.eglCreateWindowSurface(
            display, eglConfig, output, intArrayOf(EGL14.EGL_NONE), 0,
        )
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            logEglError("eglCreateWindowSurface")
            teardownEgl()
            return false
        }
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
            logEglError("eglMakeCurrent")
            teardownEgl()
            return false
        }
        EGL14.eglSwapInterval(display, 1)

        if (!buildPrograms()) {
            teardownEgl()
            return false
        }
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            viewportWidth = querySurfaceWidth()
            viewportHeight = querySurfaceHeight()
        }
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        publishPictureRect()
        // The old context's texture objects died with it; re-upload everything.
        uploaded.forEach { (id, bitmap) -> uploadTexture(id, bitmap) }
        externalTextures.values.forEach { attachExternal(it) }
        Log.i(TAG, "EGL ready ${viewportWidth}x$viewportHeight")
        return true
    }

    private fun teardownEgl() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            // SurfaceTextures must detach while the context is still current.
            externalTextures.values.forEach { detachExternal(it) }
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, eglSurface)
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context)
            }
            EGL14.eglTerminate(display)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        display = EGL14.EGL_NO_DISPLAY
        program = 0
        externalProgram = 0
        vao = 0
        vbo = 0
        mvpLocation = -1
        alphaLocation = -1
        textureLocation = -1
        texMatrixLocation = -1
        externalMvpLocation = -1
        externalAlphaLocation = -1
        externalTextureLocation = -1
        externalTexMatrixLocation = -1
    }

    private fun releaseGl() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (program != 0) GLES30.glDeleteProgram(program)
            if (externalProgram != 0) GLES30.glDeleteProgram(externalProgram)
            if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        }
        // The compositor owns these textures; free them with the context. A
        // caller that already released its handle finds the map empty.
        externalTextures.values.forEach { entry ->
            detachExternal(entry)
            runCatching { entry.surfaceTexture.release() }
        }
        externalTextures.clear()
        teardownEgl()
        uploaded.clear()
    }

    // ---- shaders / geometry --------------------------------------------------

    private fun buildPrograms(): Boolean {
        val bitmapProgram = linkProgram(FRAGMENT_SHADER)
        if (bitmapProgram == 0) return false
        program = bitmapProgram
        mvpLocation = GLES30.glGetUniformLocation(bitmapProgram, "uMvp")
        alphaLocation = GLES30.glGetUniformLocation(bitmapProgram, "uAlpha")
        textureLocation = GLES30.glGetUniformLocation(bitmapProgram, "uTex")
        texMatrixLocation = GLES30.glGetUniformLocation(bitmapProgram, "uTexMat")

        val videoProgram = linkProgram(EXTERNAL_FRAGMENT_SHADER)
        if (videoProgram == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            program = 0
            return false
        }
        externalProgram = videoProgram
        externalMvpLocation = GLES30.glGetUniformLocation(videoProgram, "uMvp")
        externalAlphaLocation = GLES30.glGetUniformLocation(videoProgram, "uAlpha")
        externalTextureLocation = GLES30.glGetUniformLocation(videoProgram, "uTex")
        externalTexMatrixLocation = GLES30.glGetUniformLocation(videoProgram, "uTexMat")

        val data = floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        )
        val buffer = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
        val buffers = IntArray(1)
        GLES30.glGenBuffers(1, buffers, 0)
        vbo = buffers[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buffer, GLES30.GL_STATIC_DRAW)

        val arrays = IntArray(1)
        GLES30.glGenVertexArrays(1, arrays, 0)
        vao = arrays[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glEnableVertexAttribArray(POSITION_LOCATION)
        GLES30.glVertexAttribPointer(
            POSITION_LOCATION, 2, GLES30.GL_FLOAT, false, STRIDE_BYTES, 0,
        )
        GLES30.glEnableVertexAttribArray(TEXCOORD_LOCATION)
        GLES30.glVertexAttribPointer(
            TEXCOORD_LOCATION, 2, GLES30.GL_FLOAT, false, STRIDE_BYTES, 2 * 4,
        )
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        logGlErrors("buildPrograms")
        return true
    }

    /** Compiles [VERTEX_SHADER] plus [fragmentSource] and links them. */
    private fun linkProgram(fragmentSource: String): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        if (vertexShader == 0) return 0
        val fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        if (fragmentShader == 0) {
            GLES30.glDeleteShader(vertexShader)
            return 0
        }
        val created = GLES30.glCreateProgram()
        GLES30.glAttachShader(created, vertexShader)
        GLES30.glAttachShader(created, fragmentShader)
        GLES30.glLinkProgram(created)
        val status = IntArray(1)
        GLES30.glGetProgramiv(created, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)
        if (status[0] == 0) {
            Log.e(TAG, "program link failed: ${GLES30.glGetProgramInfoLog(created)}")
            GLES30.glDeleteProgram(created)
            return 0
        }
        return created
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) return 0
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    // ---- textures ------------------------------------------------------------

    private fun uploadOnGlThread(bitmap: Bitmap): Int {
        if (stopped.get() || bitmap.isRecycled) return -1
        if (!ensureEgl()) return -1
        val id = nextTextureId++
        uploaded[id] = bitmap
        if (!uploadTexture(id, bitmap)) {
            uploaded.remove(id)
            return -1
        }
        return id
    }

    private fun uploadTexture(id: Int, bitmap: Bitmap): Boolean {
        if (bitmap.isRecycled) return false
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE,
        )
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        val ok = hasGlError().not()
        if (!ok) Log.w(TAG, "texture upload $id failed")
        return ok
    }

    private fun createExternalTextureOnGlThread(): ExternalTexture? {
        if (stopped.get() || !ensureEgl()) return null
        val handle = nextExternalHandle++
        val entry = ExternalEntry(handle, SurfaceTexture(false))
        externalTextures[handle] = entry
        if (!attachExternal(entry)) {
            externalTextures.remove(handle)
            runCatching { entry.surfaceTexture.release() }
            return null
        }
        return ExternalTexture(handle, entry.surfaceTexture)
    }

    /** Creates the GL texture name and attaches [entry]'s SurfaceTexture to it. */
    private fun attachExternal(entry: ExternalEntry): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val names = IntArray(1)
        GLES30.glGenTextures(1, names, 0)
        val name = names[0]
        if (name == 0) return false
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name)
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MIN_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MAG_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_S,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_T,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return try {
            entry.surfaceTexture.attachToGLContext(name)
            entry.glName = name
            true
        } catch (t: Throwable) {
            Log.w(TAG, "attachToGLContext failed: ${t.message}")
            GLES30.glDeleteTextures(1, intArrayOf(name), 0)
            false
        }
    }

    /** Detaches [entry] while the current EGL context is alive, then frees it. */
    private fun detachExternal(entry: ExternalEntry) {
        if (entry.glName == 0) return
        runCatching { entry.surfaceTexture.detachFromGLContext() }
            .onFailure { Log.w(TAG, "detachFromGLContext failed: ${it.message}") }
        if (display != EGL14.EGL_NO_DISPLAY) {
            GLES30.glDeleteTextures(1, intArrayOf(entry.glName), 0)
        }
        entry.glName = 0
    }

    private fun releaseExternalEntry(entry: ExternalEntry) {
        detachExternal(entry)
        runCatching { entry.surfaceTexture.release() }
    }

    // ---- helpers -------------------------------------------------------------

    private fun querySurfaceWidth(): Int = querySurface(EGL14.EGL_WIDTH)

    private fun querySurfaceHeight(): Int = querySurface(EGL14.EGL_HEIGHT)

    private fun querySurface(what: Int): Int {
        if (display == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return 0
        val value = IntArray(1)
        return if (EGL14.eglQuerySurface(display, eglSurface, what, value, 0)) value[0] else 0
    }

    private fun hasGlError(): Boolean = GLES30.glGetError() != GLES30.GL_NO_ERROR

    private fun logGlErrors(stage: String): Boolean {
        var code = GLES30.glGetError()
        var lost = false
        var guard = 0
        while (code != GLES30.GL_NO_ERROR && guard++ < 8) {
            Log.w(TAG, "GL error 0x${Integer.toHexString(code)} at $stage")
            if (code == GL_CONTEXT_LOST) lost = true
            code = GLES30.glGetError()
        }
        return lost
    }

    private fun logEglError(stage: String) {
        Log.w(TAG, "$stage failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
    }

    private companion object {
        const val TAG = "GlCompositor"
        const val POSITION_LOCATION = 0
        const val TEXCOORD_LOCATION = 1
        const val STRIDE_BYTES = 4 * 4

        /** `EGL_OPENGL_ES3_BIT_KHR`; not exposed as a constant on `EGL14`. */
        const val EGL_OPENGL_ES3_BIT_KHR = 0x0040

        /** `GL_CONTEXT_LOST` as returned by `glGetError` when the context died. */
        const val GL_CONTEXT_LOST = 0x0507

        // GLSL ES 3.00. The vertex quad spans NDC and carries UVs with v=0 at
        // the bitmap's first row, so Android bitmaps appear upright. Video
        // layers flip v in uTexMat to match SurfaceTexture's convention.
        val VERTEX_SHADER = """
            #version 300 es
            layout(location = 0) in vec2 aPosition;
            layout(location = 1) in vec2 aTexCoord;
            uniform mat4 uMvp;
            uniform mat4 uTexMat;
            out vec2 vTexCoord;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 0.0, 1.0);
                vTexCoord = (uTexMat * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """.trimIndent()

        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform float uAlpha;
            in vec2 vTexCoord;
            out vec4 fragColor;
            void main() {
                // Android bitmaps and SurfaceTexture frames are premultiplied
                // (colour already scaled by alpha), as is OES video output. So
                // the layer alpha scales the premultiplied texel directly and
                // the result stays premultiplied for GL_ONE blending. Scaling
                // rgb by c.a again would double-premultiply soft edges and
                // leave a dark halo at partial alpha.
                vec4 c = texture(uTex, vTexCoord);
                fragColor = vec4(c.rgb * uAlpha, c.a * uAlpha);
            }
        """.trimIndent()

        val EXTERNAL_FRAGMENT_SHADER = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            uniform float uAlpha;
            in vec2 vTexCoord;
            out vec4 fragColor;
            void main() {
                // OES video frames are opaque and premultiplied; see
                // FRAGMENT_SHADER for why rgb is not scaled by c.a again.
                vec4 c = texture(uTex, vTexCoord);
                fragColor = vec4(c.rgb * uAlpha, c.a * uAlpha);
            }
        """.trimIndent()

        /** Flip v so the quad's top-upright UVs match SurfaceTexture's origin. */
        val FLIP_V = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f,
        )

        val IDENTITY: FloatArray = GlMatrix.identity()
    }
}
