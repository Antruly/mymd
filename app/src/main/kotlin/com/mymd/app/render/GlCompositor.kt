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
import com.mymd.app.BuildConfig
import com.mymd.app.model.Beauty
import com.mymd.app.model.BlendMode
import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.ChromaKey
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.EffectKind
import com.mymd.app.model.EffectSpec
import com.mymd.app.model.LutCube
import com.mymd.app.model.MaskSpec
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
 * [adjustments], [mask] and [blend] are the per-layer 调节 / 蒙版 / 混合
 * settings of issue #71. The fragment shader applies adjustments and the mask
 * in the same pass, and non-[BlendMode.NORMAL] layers are composited through
 * an off-screen RGBA pass with the blend equation in the shader.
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
    val adjustments: ColorAdjust? = null,
    val mask: MaskSpec? = null,
    val blend: BlendMode = BlendMode.NORMAL,
    /** Size of the layer's destination quad in frame pixels, for feather. */
    val destWidth: Float = 0f,
    val destHeight: Float = 0f,
    /**
     * Transition pass side (issue #100): 0 = ordinary layer,
     * [TransitionOp.OUTGOING] / [TransitionOp.INCOMING] pair with the same
     * [transitionMode] run the shared shader at [transitionProgress] 0..1.
     */
    val transitionRole: Int = 0,
    val transitionMode: Int = -1,
    val transitionProgress: Float = 0f,
    /** 色度抠图 parameters for this layer (issue #101); null keeps it opaque. */
    val chromaKey: ChromaKey? = null,
    /** 美颜 parameters for this layer (issue #103); null draws unchanged. */
    val beauty: Beauty? = null,
    /**
     * 画布背景 (issue #102): when non-null this layer is the project's canvas
     * background and is drawn by the background programs instead of the layer
     * shader. [backgroundCrop] is the normalised cover crop for blur mode.
     */
    val background: BackgroundSpec? = null,
    val backgroundCrop: CropRect = CropRect.FULL,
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
        ): GlLayer {
            val spec = (op.source as? LayerSource.Background)?.spec
            if (spec != null) {
                return background(op, frameWidth, frameHeight, spec, texture)
            }
            return GlLayer(
                textureId = texture.textureId,
                matrix = op.matrix(frameWidth, frameHeight),
                alpha = op.alpha,
                z = op.z,
                external = texture.external,
                texMatrix = texture.texMatrix,
                adjustments = op.adjustments,
                mask = op.mask,
                blend = op.blend,
                destWidth = op.destRect.width,
                destHeight = op.destRect.height,
                transitionRole = op.transition?.role ?: 0,
                transitionMode = op.transition?.shaderId ?: -1,
                transitionProgress = op.transition?.progress ?: 0f,
                chromaKey = op.chromaKey,
                beauty = op.beauty,
            )
        }

        /**
         * A background layer from a BACKGROUND [DrawOp]; [texture] is only
         * needed for blur mode (solid/gradient pass null).
         */
        fun background(
            op: DrawOp,
            frameWidth: Int,
            frameHeight: Int,
            spec: BackgroundSpec,
            texture: DrawTexture?,
        ): GlLayer = GlLayer(
            textureId = texture?.textureId ?: 0,
            matrix = op.matrix(frameWidth, frameHeight),
            alpha = 1f,
            z = op.z,
            external = texture?.external ?: false,
            texMatrix = texture?.texMatrix,
            background = spec,
            backgroundCrop = op.sourceRect,
        )
    }
}

/**
 * Minimal EGL14 / GLES3 compositor.
 *
 * By default all GL work happens on a private [HandlerThread] and every public
 * method may be called from any thread. A compositor created with
 * `direct = true` (issue #85) instead renders on the calling thread, straight
 * into [output]: the preview's Choreographer callback calls
 * [drawOps]/[drawFrame] and the frame is swapped before the call returns, so
 * there is no submit → handler → latch round-trip. The direct path still
 * serialises every GL call on one lock and keeps the EGL context current on
 * whichever thread is drawing.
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
 *
 * The draw loop itself is allocation-free (issue #85): matrices are composed
 * into reused buffers and the quad is a static VBO/VAO. `glFinish` is never
 * issued here; the only waits are [finishGpu] before a CPU read-back and the
 * debug harness hook [setDebugGpuFinishSync].
 */
class GlCompositor(
    private val output: Surface,
    /**
     * Render on the calling thread instead of a private `HandlerThread`
     * (issue #85). Only for a single producer that already runs at display
     * refresh (the editor preview); exports keep the queued, ordered path.
     */
    private val direct: Boolean = false,
) {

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
        /** SurfaceTexture transform refreshed right after updateTexImage. */
        val texMatrix = FloatArray(16)
        var hasTexMatrix = false
    }

    private class FrameRequest(
        val layers: List<GlLayer>,
        val timeMs: Long,
        /** Encoder timestamp for `eglPresentationTimeANDROID`, null for display. */
        val presentationTimeNs: Long? = null,
        /** Effect / 滤镜 passes in draw order (issue #84). */
        val effects: List<EffectSpec> = emptyList(),
        /** Shallow copy made at submission; direct mode renders it in place. */
        val snapshot: Boolean = true,
    )

    /** Serialises GL calls in direct mode; the worker thread is single-threaded anyway. */
    private val glLock = Any()
    /** Thread whose EGL context is current; guarded by [glLock]. */
    private var glThread: Thread? = null

    /** Created only when the queued (non-direct) path is used. */
    @Volatile private var workerThread: HandlerThread? = null
    @Volatile private var workerHandler: Handler? = null

    private val stopped = AtomicBoolean(false)
    /** Issue #76 harness only; see [setDebugGpuFinishSync]. */
    private val awaitGpuOnReturn = AtomicBoolean(false)
    private val frameQueued = AtomicBoolean(false)
    private val pendingFrame = AtomicReference<FrameRequest?>(null)
    /** Frames replaced in [pendingFrame] before the render thread took them. */
    private var droppedFrames = 0L

    // ---- render-thread state -------------------------------------------------

    /**
     * Reused per-frame scratch (issue #85). The draw loop must not allocate:
     * these hold the projection, per-layer MVP and SurfaceTexture matrices, and
     * the effect list and z-sorted layers for the multi-pass paths.
     */
    private val projectionScratch = FloatArray(16)
    private val mvpScratch = FloatArray(16)
    private val texMatrixScratch = FloatArray(16)
    private val pictureScratch = FloatArray(4)
    private val activeEffects = ArrayList<EffectSpec>(4)
    private val sortedLayers = ArrayList<GlLayer>(8)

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
    private var adjustLocation = -1
    private var sharpenLocation = -1
    private var texelLocation = -1
    private var maskShapeLocation = -1
    private var maskFeatherLocation = -1
    private var maskAspectLocation = -1
    private var maskInvertLocation = -1
    private var chromaEnabledLocation = -1
    private var chromaColorLocation = -1
    private var chromaStrengthLocation = -1
    private var chromaShadowLocation = -1
    private var chromaSpillLocation = -1
    private var beautySmoothLocation = -1
    private var beautyWhitenLocation = -1
    private var beautyRosyLocation = -1

    private var externalProgram = 0
    private var externalMvpLocation = -1
    private var externalAlphaLocation = -1
    private var externalTextureLocation = -1
    private var externalTexMatrixLocation = -1
    private var externalAdjustLocation = -1
    private var externalSharpenLocation = -1
    private var externalTexelLocation = -1
    private var externalMaskShapeLocation = -1
    private var externalMaskFeatherLocation = -1
    private var externalMaskAspectLocation = -1
    private var externalMaskInvertLocation = -1
    private var externalChromaEnabledLocation = -1
    private var externalChromaColorLocation = -1
    private var externalChromaStrengthLocation = -1
    private var externalChromaShadowLocation = -1
    private var externalChromaSpillLocation = -1
    private var externalBeautySmoothLocation = -1
    private var externalBeautyWhitenLocation = -1
    private var externalBeautyRosyLocation = -1

    /** Post-processing pass for effect / 滤镜 tracks (issue #84). */
    private var postProgram = 0
    private var postTexLocation = -1
    private var postMvpLocation = -1
    private var postTexMatrixLocation = -1
    private var postModeLocation = -1
    private var postAmountLocation = -1
    private var postLutLocation = -1
    private var postLutSizeLocation = -1
    private var postTexelLocation = -1

    /** Shared transition shader pass (issue #100), one branch per kind. */
    private var transitionProgram = 0
    private var transitionOutgoingLocation = -1
    private var transitionIncomingLocation = -1
    private var transitionModeLocation = -1
    private var transitionProgressLocation = -1
    private var transitionTexelLocation = -1
    private var transitionContentLocation = -1
    private var transitionAspectLocation = -1
    private var transitionMvpLocation = -1
    private var transitionTexMatrixLocation = -1

    /** 画布背景 programs (issue #102): colour/gradient and 2D/OES blur. */
    private var bgColorProgram = 0
    private var bgColorMvpLocation = -1
    private var bgColorModeLocation = -1
    private var bgColorColorLocation = -1
    private var bgColorColor2Location = -1
    private var bgBlur2dProgram = 0
    private var bgBlur2dMvpLocation = -1
    private var bgBlur2dTexLocation = -1
    private var bgBlur2dTexMatrixLocation = -1
    private var bgBlur2dCropLocation = -1
    private var bgBlur2dBlurLocation = -1
    private var bgBlurExtProgram = 0
    private var bgBlurExtMvpLocation = -1
    private var bgBlurExtTexLocation = -1
    private var bgBlurExtTexMatrixLocation = -1
    private var bgBlurExtCropLocation = -1
    private var bgBlurExtBlurLocation = -1

    /** Uploaded 3D LUT textures by content hash. */
    private val lutTextures = LinkedHashMap<String, Int>()
    private var lutQueue: List<LutCube> = emptyList()

    /** Off-screen pass used by the 混合 modes (issue #71). */
    private var compositeProgram = 0
    private var compositeBaseLocation = -1
    private var compositeLayerLocation = -1
    private var compositeModeLocation = -1
    private var compositeMvpLocation = -1
    private var compositeTexMatrixLocation = -1

    /**
     * RGBA colour buffers for blending. [accum] is the composited result so
     * far, [ping]/[pong] alternate as its next copy, and [layer] holds one
     * layer's own pixels before the blend equation runs.
     */
    private class ColorTarget {
        var framebuffer = 0
        var texture = 0
        var width = 0
        var height = 0
    }

    private val accumTarget = ColorTarget()
    private val pingTarget = ColorTarget()
    private val layerTarget = ColorTarget()
    /** Destination of an effect pass; [accumTarget] holds the picture. */
    private val effectTarget = ColorTarget()
    /** Outgoing / incoming pictures of a transition pass (issue #100). */
    private val transitionFromTarget = ColorTarget()
    private val transitionToTarget = ColorTarget()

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

    /** Bitmaps backing uploaded textures, keyed by handle, kept for context rebuild. */
    private val uploaded = LinkedHashMap<Int, Bitmap>()
    /** GL texture name for each [uploaded] handle (names come from glGenTextures). */
    private val textureNames = HashMap<Int, Int>()
    private var nextTextureHandle = 1

    /** Video textures by handle; their GL names are context-local. */
    private val externalTextures = LinkedHashMap<Int, ExternalEntry>()
    /**
     * Snapshot of [externalTextures] values for the per-frame
     * `updateTexImage` loop; iterating the map directly allocates an iterator
     * every frame (issue #85). Rebuilt only when [externalEntriesDirty] is set
     * by an add/remove, never in the steady state.
     */
    private val externalEntries = ArrayList<ExternalEntry>(8)
    private var externalEntriesDirty = true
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
        callGl {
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
        callGl {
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
        callGl {
            // No takeIf here: it boxes the nullable Float on a per-frame path.
        val z = if (zoom.isFinite()) zoom.coerceIn(1f, PREVIEW_MAX_ZOOM) else 1f
            if (z != previewZoom || panX != previewPanX || panY != previewPanY) {
                previewZoom = z
                previewPanX = panX
                previewPanY = panY
                publishPictureRect()
            }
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
        callGl { publishedGeometry.get()?.let(listener) }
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
     *
     * Writes into [projectionScratch] and returns the same buffer; the caller
     * uploads or multiplies it before the next call. No allocation (issue #85).
     */
    private fun contentProjection(): FloatArray {
        val out = projectionScratch
        val vw = viewportWidth
        val vh = viewportHeight
        val cw = if (contentWidth > 0) contentWidth else vw
        val ch = if (contentHeight > 0) contentHeight else vh
        if (vw <= 0 || vh <= 0 || cw <= 0 || ch <= 0) {
            IDENTITY.copyInto(out, 0)
            return out
        }
        // One source of truth with the overlay layer (issue #49): the fit is
        // GlViewport's, so the published picture rect and the projected quad
        // cannot diverge. The preview zoom/pan (issue #69) scales and shifts
        // that same rect; export never sets it. The write-into overload keeps
        // this allocation-free.
        GlViewport.writePreviewPictureRect(
            pictureScratch,
            vw,
            vh,
            cw,
            ch,
            previewZoom,
            previewPanX,
            previewPanY,
        )
        val left = pictureScratch[0]
        val top = pictureScratch[1]
        val width = pictureScratch[2]
        val height = pictureScratch[3]
        val fitX = width / vw
        val fitY = height / vh
        val centreShiftX = (left + width / 2f - vw / 2f) * 2f / vw
        val centreShiftY = (top + height / 2f - vh / 2f) * 2f / vh
        // The content rectangle is centred on the viewport. Nudge it (and every
        // layer with it) by the sub-pixel amount that puts the centre on a
        // pixel centre, not a pixel boundary: without this a layer centred at
        // NDC 0 straddles four pixels and shimmers when it moves by fractions
        // of a pixel in slow motion.
        val shiftX = 2f * halfPixelDelta(vw / 2f) / vw
        val shiftY = 2f * halfPixelDelta(vh / 2f) / vh
        java.util.Arrays.fill(out, 0f)
        out[0] = fitX
        out[5] = fitY
        out[10] = 1f
        out[12] = shiftX + centreShiftX
        out[13] = shiftY + centreShiftY
        out[15] = 1f
        return out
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
        effects: List<EffectSpec> = emptyList(),
    ): Boolean {
        val layers = ops.mapNotNull { op ->
            if (op.kind == LayerKind.BACKGROUND) {
                val spec = (op.source as? LayerSource.Background)?.spec
                    ?: return@mapNotNull null
                val texture = op.sourceKey?.let { textures[it] }
                return@mapNotNull GlLayer.background(
                    op, frameWidth, frameHeight, spec, texture,
                )
            }
            val texture = op.sourceKey?.let { textures[it] } ?: return@mapNotNull null
            GlLayer.from(op, frameWidth, frameHeight, texture)
        }
        return drawFrame(layers, timeMs, effects)
    }

    /**
     * Makes [luts] available to the legacy [drawFrame] path (the EGL
     * consistency harness), which has no [EffectSpec] list to carry them.
     * Textures upload lazily on the GL thread; call before [drawFrame].
     */
    fun prepareLuts(luts: List<LutCube>) {
        if (luts.isEmpty()) return
        lutQueue = luts
        if (stopped.get()) return
        callGl { true }
    }

    /**
     * Submits a frame. In queued mode the request is coalesced: if frames are
     * produced faster than they render, only the latest one is drawn and the
     * replaced ones are counted (issue #85). In [direct] mode the frame is
     * drawn and swapped before this returns, so the layer list is not copied
     * and must not be mutated until the call returns. [timeMs] is reserved for
     * time-dependent layer animation.
     *
     * Returns false only when the surface could not take the frame (for
     * example it is being destroyed); callers keep showing the previous frame.
     */
    fun drawFrame(layers: List<GlLayer>, timeMs: Long, effects: List<EffectSpec> = emptyList()): Boolean {
        if (stopped.get()) return false
        if (direct) {
            return renderInline(layers, timeMs, null, effects)
        }
        // Copy matrices now: callers are free to mutate or reuse their arrays,
        // and sort once here so the render thread only walks a stable list.
        enqueue(FrameRequest(snapshot(layers), timeMs, effects = orderedEffects(effects)))
        return true
    }

    /** Sorts effect passes only when the caller gave more than one. */
    private fun orderedEffects(effects: List<EffectSpec>): List<EffectSpec> =
        if (effects.size < 2) effects else effects.sortedBy { it.z }

    /**
     * Renders one frame on the calling thread and swaps it before returning
     * (issue #85). Used by the display-driven preview, where a handler
     * round-trip per frame bought nothing. [debugFinish] keeps the #76 timing
     * harness's "submit + GPU done" contract.
     */
    private fun renderInline(
        layers: List<GlLayer>,
        timeMs: Long,
        presentationTimeNs: Long?,
        effects: List<EffectSpec>,
        readback: Boolean = false,
    ): Boolean {
        synchronized(glLock) {
            if (stopped.get() || !bindGlThread()) return false
            render(FrameRequest(layers, timeMs, presentationTimeNs, orderedEffects(effects), snapshot = false))
            if (readback || awaitGpuOnReturn.get()) GLES30.glFinish()
            return true
        }
    }

    /**
     * Queues a frame on the private handler thread. A frame still waiting is
     * replaced and counted, so a slow renderer never builds a backlog.
     */
    private fun enqueue(frame: FrameRequest) {
        val previous = pendingFrame.getAndSet(frame)
        if (previous != null) {
            droppedFrames++
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "frame coalesced, dropped=$droppedFrames")
            }
        }
        if (frameQueued.compareAndSet(false, true)) {
            val posted = glHandler().post(renderRunnable)
            if (!posted) {
                frameQueued.set(false)
                stopped.set(true)
            }
        }
    }

    /** Frames replaced before rendering in queued mode (issue #85 metric). */
    fun droppedFrameCount(): Long = droppedFrames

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
        effects: List<EffectSpec> = emptyList(),
        /** True when the caller reads the pixels back and needs the GPU done. */
        readback: Boolean = false,
    ): Boolean {
        if (stopped.get()) return false
        if (direct) {
            // The caller is already on the render thread: draw in place, no
            // snapshot, no latch.
            return renderInline(layers, timeMs, presentationTimeNs, effects, readback)
        }
        if (Looper.myLooper() === workerThread?.looper) {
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
        val debugFinish = readback || awaitGpuOnReturn.get()
        val posted = glHandler().post {
            if (!stopped.get() && bindGlThread()) {
                // A queued asynchronous frame would otherwise render after
                // this one and leave a stale image on the encoder surface.
                pendingFrame.set(null)
                render(
                    FrameRequest(
                        snapshot, timeMs, presentationTimeNs, orderedEffects(effects),
                    ),
                )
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
     * Blocks until every submitted GL command has completed. Call this before
     * reading pixels back to the CPU (thumbnails, debug captures); the preview
     * loop never does, and never issues a `glFinish` of its own (issue #85).
     */
    fun finishGpu() {
        if (stopped.get()) return
        callGl { GLES30.glFinish() }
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
        effects: List<EffectSpec> = emptyList(),
        /** True when the caller reads the pixels back and needs the GPU done. */
        readback: Boolean = false,
    ): Boolean {
        val layers = ops.mapNotNull { op ->
            if (op.kind == LayerKind.BACKGROUND) {
                val spec = (op.source as? LayerSource.Background)?.spec
                    ?: return@mapNotNull null
                val texture = op.sourceKey?.let { textures[it] }
                return@mapNotNull GlLayer.background(
                    op, frameWidth, frameHeight, spec, texture,
                )
            }
            val texture = op.sourceKey?.let { textures[it] } ?: return@mapNotNull null
            GlLayer.from(op, frameWidth, frameHeight, texture)
        }
        return drawFrameSync(layers, timeMs, presentationTimeNs, effects, readback)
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
                    adjustments = it.adjustments,
                    mask = it.mask,
                    blend = it.blend,
                    destWidth = it.destWidth,
                    destHeight = it.destHeight,
                    transitionRole = it.transitionRole,
                    transitionMode = it.transitionMode,
                    transitionProgress = it.transitionProgress,
                    chromaKey = it.chromaKey,
                    beauty = it.beauty,
                    background = it.background,
                    backgroundCrop = it.backgroundCrop,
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
        if (Looper.myLooper() === workerThread?.looper) return uploadOnGlThread(bitmap)
        return callGl { uploadOnGlThread(bitmap) } ?: -1
    }

    /**
     * Re-uploads [bitmap] into an existing texture id returned by [upload].
     * Used by the exporter's per-frame overlay canvas (issue #12b); the same
     * bitmap may be mutated between calls. Blocks until the GL thread is done.
     */
    fun updateTexture(id: Int, bitmap: Bitmap): Boolean {
        if (stopped.get() || id <= 0) return false
        if (Looper.myLooper() === workerThread?.looper) return updateTextureOnGlThread(id, bitmap)
        return callGl { updateTextureOnGlThread(id, bitmap) } ?: false
    }

    private fun updateTextureOnGlThread(handle: Int, bitmap: Bitmap): Boolean {
        if (stopped.get() || bitmap.isRecycled || !uploaded.containsKey(handle)) return false
        if (!ensureEgl()) return false
        val name = textureNames[handle] ?: return false
        uploaded[handle] = bitmap
        return uploadTexture(name, bitmap)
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
        if (Looper.myLooper() === workerThread?.looper) return createExternalTextureOnGlThread()
        return callGl { createExternalTextureOnGlThread() }
    }

    /**
     * Detaches and frees a texture from [createExternalTexture]. Does nothing
     * for unknown handles or after [stop] (the context teardown already
     * detached it). Idempotent.
     */
    fun releaseExternalTexture(handle: Int) {
        if (direct) {
            synchronized(glLock) {
                val entry = externalTextures.remove(handle)
                if (entry != null) {
                    externalEntriesDirty = true
                    if (!stopped.get() && bindGlThread()) {
                        releaseExternalEntry(entry)
                    } else {
                        // The render thread/context is gone; the SurfaceTexture
                        // can still be freed on its own.
                        runCatching { entry.surfaceTexture.release() }
                    }
                }
            }
            return
        }
        val posted = glHandler().post {
            val entry = externalTextures.remove(handle) ?: return@post
            externalEntriesDirty = true
            releaseExternalEntry(entry)
        }
        if (!posted) {
            // The render thread is gone; the SurfaceTexture can still be freed.
            externalTextures.remove(handle)?.surfaceTexture?.let {
                externalEntriesDirty = true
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
        if (direct) {
            synchronized(glLock) { releaseGl() }
            pendingFrame.set(null)
            return
        }
        val worker = workerThread
        val handler = workerHandler
        val onRenderThread = worker != null && Looper.myLooper() === worker.looper
        if (onRenderThread) {
            releaseGl()
        } else if (handler != null) {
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
        }
        worker?.quitSafely()
        try {
            worker?.join(500)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        pendingFrame.set(null)
    }

    // ---- frame loop ----------------------------------------------------------

    /** Lazily starts the queued render thread; direct mode never needs it. */
    private fun glHandler(): Handler {
        workerHandler?.let { return it }
        synchronized(glLock) {
            workerHandler?.let { return it }
            val thread = HandlerThread("GlCompositor").apply { start() }
            workerThread = thread
            val created = Handler(thread.looper)
            workerHandler = created
            return created
        }
    }

    /**
     * Makes this EGL context current on the calling thread if a different
     * thread used it last (issue #85). Direct mode draws from the caller's
     * thread; the queued path always runs on its own.
     */
    private fun bindGlThread(): Boolean {
        if (!ensureEgl()) return false
        val current = Thread.currentThread()
        if (glThread !== current) {
            if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
                logEglError("eglMakeCurrent")
                teardownEgl()
                return false
            }
            glThread = current
        }
        return true
    }

    /**
     * Runs [block] on the render thread, inline in direct mode and posted (and
     * awaited) in queued mode. Returns null when the compositor is stopped or
     * the GL surface cannot be made current.
     */
    private fun <T> callGl(block: () -> T): T? {
        if (stopped.get()) return null
        if (direct) {
            synchronized(glLock) {
                if (stopped.get() || !bindGlThread()) return null
                return block()
            }
        }
        val latch = CountDownLatch(1)
        val result = AtomicReference<T>()
        val posted = glHandler().post {
            if (!stopped.get() && bindGlThread()) result.set(block())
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

    private val renderRunnable = Runnable {
        frameQueued.set(false)
        val frame = pendingFrame.getAndSet(null) ?: return@Runnable
        if (stopped.get()) return@Runnable
        // The worker owns the context; make it current even after direct-mode
        // calls (or a previous worker) touched it.
        if (!bindGlThread()) return@Runnable
        render(frame)
    }

    private fun render(frame: FrameRequest): Boolean {
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            viewportWidth = querySurfaceWidth()
            viewportHeight = querySurfaceHeight()
            if (viewportWidth <= 0 || viewportHeight <= 0) return false
            publishPictureRect()
        }
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val projection = contentProjection()
        GLES30.glBindVertexArray(vao)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        // Pull the latest decoder frame into every OES texture, even for layers
        // this frame does not draw, so stale frames cannot queue up. Iterates
        // the cached snapshot with an index: no iterator allocation per frame
        // (issue #85).
        if (externalEntriesDirty) {
            externalEntries.clear()
            externalEntries.addAll(externalTextures.values)
            externalEntriesDirty = false
        }
        for (i in externalEntries.indices) {
            val entry = externalEntries[i]
            if (entry.glName == 0) continue
            try {
                entry.surfaceTexture.updateTexImage()
                // Callers snapshot the matrix before drawFrame, which is
                // identity on a decoder's first frame (and on a segment
                // restart); refresh it after latching so both match.
                entry.surfaceTexture.getTransformMatrix(entry.texMatrix)
                entry.hasTexMatrix = true
            } catch (t: Throwable) {
                Log.w(TAG, "updateTexImage failed: ${t.message}")
            }
        }

        // 混合 modes need to read the accumulated picture, which the default
        // framebuffer cannot do, so they render through colour buffers. A plan
        // without a blend mode keeps the original single-pass path. Indexed
        // loops throughout: `forEach`/`any` would allocate an iterator each
        // frame (issue #85).
        activeEffects.clear()
        val effects = frame.effects
        for (i in effects.indices) {
            if (effects[i].shaderMode != 0) activeEffects.add(effects[i])
        }
        var hasTransition = false
        val layers = frame.layers
        for (i in layers.indices) {
            if (layers[i].transitionRole != 0) {
                hasTransition = true
                break
            }
        }
        if (hasTransition) {
            if (!renderWithTransitions(layers, activeEffects, projection)) {
                renderDirect(layers, projection)
            }
        } else if (activeEffects.isNotEmpty()) {
            renderWithEffects(layers, activeEffects, projection)
        } else {
            var needsBlend = false
            for (i in layers.indices) {
                if (layers[i].blend != BlendMode.NORMAL) {
                    needsBlend = true
                    break
                }
            }
            val blended = needsBlend && renderBlended(layers, projection)
            if (!blended) {
                renderDirect(layers, projection)
            }
        }

        GLES30.glBindVertexArray(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        if (logGlErrors("draw")) {
            // A lost context cannot be recovered in place; drop it and let the
            // next frame rebuild the EGL state and re-upload the textures.
            teardownEgl()
            return false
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
            return false
        }
        // No glFinish here: the preview loop must never wait for the GPU
        // (issue #85). Readers call [finishGpu] first.
        return true
    }

    // ---- layer drawing / blend passes (issue #71) ----------------------------

    /** The single-pass path: every layer straight into the bound framebuffer. */
    private fun renderDirect(layers: List<GlLayer>, projection: FloatArray) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        // Premultiplied alpha: the fragment shader multiplies colour and alpha
        // by the layer alpha, and the blend adds the premultiplied source to
        // the destination scaled by one-minus-alpha.
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        for (i in layers.indices) {
            drawLayer(layers[i], projection, contentWidth, contentHeight)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Multi-pass path for 混合 modes: each layer is drawn into its own
     * transparent colour buffer, then the blend equation folds it into the
     * accumulated picture. Layers with 正常 blend only need the copy the
     * equation performs anyway ("over").
     *
     * Colour work (调节 and 蒙版) happens in the layer pass, so the blend
     * shader always sees premultiplied, already-graded pixels. Returns false
     * when the colour buffers cannot be created, letting the caller fall back
     * to the single-pass path.
     */
    private fun renderBlended(layers: List<GlLayer>, projection: FloatArray): Boolean {
        if (viewportWidth <= 0 || viewportHeight <= 0) return false
        if (!ensureTargets(viewportWidth, viewportHeight)) return false
        val width = viewportWidth
        val height = viewportHeight

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, accumTarget.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        var current = accumTarget
        var scratch = pingTarget
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        layers.forEach { layer ->
            // 1. The layer alone, premultiplied, on transparent black.
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layerTarget.framebuffer)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            drawLayer(layer, projection, contentWidth, contentHeight)

            // 2. Fold it into the accumulated picture with the mode's equation.
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, scratch.framebuffer)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glUseProgram(compositeProgram)
            GLES30.glUniform1i(compositeBaseLocation, 0)
            GLES30.glUniform1i(compositeLayerLocation, 1)
            GLES30.glUniform1i(compositeModeLocation, layer.blend.shaderId)
            GLES30.glUniformMatrix4fv(compositeMvpLocation, 1, false, IDENTITY, 0)
            GLES30.glUniformMatrix4fv(compositeTexMatrixLocation, 1, false, IDENTITY, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, current.texture)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layerTarget.texture)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            GLES30.glEnable(GLES30.GL_BLEND)

            val previous = current
            current = scratch
            scratch = previous
        }

        blitToOutput(current.texture)
        return true
    }

    // ---- effect / 滤镜 passes (issue #84) ------------------------------------

    /**
     * Draws the frame with effect passes in between layer groups. Layers are
     * sorted by z; each [EffectSpec] is a barrier: everything with a lower z
     * is drawn into the accumulated buffer, the effect shader reads that
     * buffer and writes the graded picture into the other one, and drawing
     * continues from there. The final buffer is blitted to the output.
     *
     * Ops above the effect (PIP tracks, overlays) are drawn after the pass, so
     * an effect on a track below them never touches them. Returns false when
     * the colour buffers cannot be created; the plain path then runs and the
     * effect is skipped rather than failing the frame.
     */
    private fun renderWithEffects(
        layers: List<GlLayer>,
        effects: List<EffectSpec>,
        projection: FloatArray,
    ): Boolean {
        if (viewportWidth <= 0 || viewportHeight <= 0) return false
        if (!ensureTargets(viewportWidth, viewportHeight)) return false
        val width = viewportWidth
        val height = viewportHeight
        // Reused, stable sort (issue #85): no list or comparator allocation
        // in the draw loop.
        sortedLayers.clear()
        sortedLayers.addAll(layers)
        sortedLayers.sortWith(Z_ORDER)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, accumTarget.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        var current = accumTarget
        var scratch = effectTarget
        var cursor = 0

        for (effectIndex in effects.indices) {
            val effect = effects[effectIndex]
            val barrier = sortedLayers.indexOfFirst { it.z > effect.z }
            val end = if (barrier < 0) sortedLayers.size else barrier
            cursor = drawLayerRange(sortedLayers, cursor, end, current, projection, width, height)
            // Pass: current -> scratch with the effect shader.
            if (!applyEffect(effect, current.texture, scratch)) return false
            val previous = current
            current = scratch
            scratch = previous
        }
        drawLayerRange(sortedLayers, cursor, sortedLayers.size, current, projection, width, height)
        blitToOutput(current.texture)
        return true
    }

    /** Draws [layers] `[from, until)` into [target] and returns the new cursor. */
    private fun drawLayerRange(
        layers: List<GlLayer>,
        from: Int,
        until: Int,
        target: ColorTarget,
        projection: FloatArray,
        width: Int,
        height: Int,
    ): Int {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        var index = from
        while (index < until) {
            drawLayer(layers[index], projection, contentWidth, contentHeight)
            index++
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        return index
    }

    /**
     * Transition-aware path (issue #100). Works like [renderWithEffects] so an
     * effect track still runs at its z barrier, but a transition pair is drawn
     * into two colour buffers and folded by the shared transition shader
     * instead of being layered on top of each other. Preview and GL export
     * both come through here with the same plan ops.
     */
    private fun renderWithTransitions(
        layers: List<GlLayer>,
        effects: List<EffectSpec>,
        projection: FloatArray,
    ): Boolean {
        if (viewportWidth <= 0 || viewportHeight <= 0) return false
        if (!ensureTargets(viewportWidth, viewportHeight)) return false
        if (!ensureTransitionTargets(viewportWidth, viewportHeight)) return false
        val width = viewportWidth
        val height = viewportHeight
        sortedLayers.clear()
        sortedLayers.addAll(layers)
        sortedLayers.sortWith(Z_ORDER)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, accumTarget.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        var current = accumTarget
        var scratch = effectTarget
        var cursor = 0
        for (effectIndex in effects.indices) {
            val effect = effects[effectIndex]
            var barrier = -1
            for (i in cursor until sortedLayers.size) {
                if (sortedLayers[i].z > effect.z) {
                    barrier = i
                    break
                }
            }
            val end = if (barrier < 0) sortedLayers.size else barrier
            cursor = drawLayerRangeWithTransitions(
                sortedLayers, cursor, end, current, projection, width, height,
            )
            if (!applyEffect(effect, current.texture, scratch)) return false
            val previous = current
            current = scratch
            scratch = previous
        }
        drawLayerRangeWithTransitions(
            sortedLayers, cursor, sortedLayers.size, current, projection, width, height,
        )
        blitToOutput(current.texture)
        return true
    }

    /** [drawLayerRange] plus transition pairs rendered by the shared shader. */
    private fun drawLayerRangeWithTransitions(
        layers: List<GlLayer>,
        from: Int,
        until: Int,
        target: ColorTarget,
        projection: FloatArray,
        width: Int,
        height: Int,
    ): Int {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        var index = from
        while (index < until) {
            val layer = layers[index]
            if (layer.transitionRole == TransitionOp.OUTGOING && index + 1 < until) {
                val incoming = layers[index + 1]
                if (incoming.transitionRole == TransitionOp.INCOMING &&
                    incoming.transitionMode == layer.transitionMode
                ) {
                    drawTransition(layer, incoming, target, projection)
                    index += 2
                    continue
                }
            }
            drawLayer(layer, projection, contentWidth, contentHeight)
            index++
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        return until
    }

    /** Renders one transition side into its colour buffer, transparent outside. */
    private fun renderTransitionSide(
        layer: GlLayer,
        target: ColorTarget,
        projection: FloatArray,
    ) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        GLES30.glViewport(0, 0, target.width, target.height)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        drawLayer(layer, projection, contentWidth, contentHeight)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Runs another layer and its pass shader into [target] (issue #100). */
    private fun drawTransition(
        outgoing: GlLayer,
        incoming: GlLayer,
        target: ColorTarget,
        projection: FloatArray,
    ) {
        val width = viewportWidth
        val height = viewportHeight
        renderTransitionSide(outgoing, transitionFromTarget, projection)
        renderTransitionSide(incoming, transitionToTarget, projection)

        // The projection maps the project frame into this rect of the viewport
        // (top-left pixel space); the shader keeps every transition inside it
        // so letterbox bars stay transparent.
        GlViewport.writePreviewPictureRect(
            pictureScratch,
            width,
            height,
            contentWidth,
            contentHeight,
            previewZoom,
            previewPanX,
            previewPanY,
        )
        val contentLeft = pictureScratch[0] / width.coerceAtLeast(1)
        val contentTop = pictureScratch[1] / height.coerceAtLeast(1)
        val contentW = (pictureScratch[2] / width.coerceAtLeast(1)).coerceAtLeast(0.0001f)
        val contentH = (pictureScratch[3] / height.coerceAtLeast(1)).coerceAtLeast(0.0001f)
        val aspect = if (contentWidth > 0 && contentHeight > 0) {
            contentWidth.toFloat() / contentHeight
        } else {
            width.toFloat() / height.coerceAtLeast(1)
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(transitionProgram)
        GLES30.glUniform1i(transitionOutgoingLocation, 0)
        GLES30.glUniform1i(transitionIncomingLocation, 1)
        GLES30.glUniform1i(transitionModeLocation, outgoing.transitionMode)
        GLES30.glUniform1f(
            transitionProgressLocation,
            outgoing.transitionProgress.coerceIn(0f, 1f),
        )
        GLES30.glUniform2f(
            transitionTexelLocation,
            1f / pictureScratch[2].coerceAtLeast(1f),
            1f / pictureScratch[3].coerceAtLeast(1f),
        )
        GLES30.glUniform4f(
            transitionContentLocation,
            contentLeft,
            contentTop,
            contentW,
            contentH,
        )
        GLES30.glUniform1f(transitionAspectLocation, aspect)
        GLES30.glUniformMatrix4fv(transitionMvpLocation, 1, false, IDENTITY, 0)
        GLES30.glUniformMatrix4fv(transitionTexMatrixLocation, 1, false, IDENTITY, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, transitionFromTarget.texture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, transitionToTarget.texture)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Runs one effect shader from [sourceTexture] into [target]. */
    private fun applyEffect(effect: EffectSpec, sourceTexture: Int, target: ColorTarget): Boolean {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.framebuffer)
        GLES30.glViewport(0, 0, target.width, target.height)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(postProgram)
        GLES30.glUniform1i(postTexLocation, 0)
        GLES30.glUniform1i(postModeLocation, effect.shaderMode)
        GLES30.glUniform1f(postAmountLocation, effect.amount.coerceIn(0f, 1f))
        GLES30.glUniform2f(
            postTexelLocation,
            1f / target.width.coerceAtLeast(1),
            1f / target.height.coerceAtLeast(1),
        )
        // Imported LUT: bind the 3D texture on unit 1 (0 when missing).
        var lutTexture = 0
        if (effect.isLut && !effect.lutHash.isNullOrBlank()) {
            lutTexture = lutTextureFor(effect.lutHash, effect.lutSize)
        }
        GLES30.glUniform1i(postLutLocation, if (lutTexture != 0) 1 else 0)
        GLES30.glUniform1f(postLutSizeLocation, effect.lutSize.coerceAtLeast(1).toFloat())
        GLES30.glUniformMatrix4fv(postMvpLocation, 1, false, IDENTITY, 0)
        // The shared vertex shader also transforms UVs by uTexMat; leaving it
        // at the default zero matrix would sample UV (0,0) for every fragment
        // and render a flat corner colour.
        GLES30.glUniformMatrix4fv(postTexMatrixLocation, 1, false, IDENTITY, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val lost = logGlErrors("effect")
        return !lost
    }

    /**
     * Uploads [lut] as a 3D texture now and keeps it for every later frame.
     * The caller loads the cube (cache file → [LutCube]); this method only
     * exists so the GL thread does the upload exactly once per context.
     */
    fun prepareLut(lut: LutCube) {
        lutQueue = lutQueue.filterNot { it.hash == lut.hash } + lut
        if (stopped.get()) return
        callGl { lutTextureFor(lut.hash, lut.size) }
    }

    /** Forgets a LUT (it was deleted): the next frame uses the identity. */
    fun releaseLut(hash: String) {
        lutQueue = lutQueue.filterNot { it.hash == hash }
        if (stopped.get()) return
        callGl {
            val name = lutTextures.remove(hash)
            if (name != null) GLES30.glDeleteTextures(1, intArrayOf(name), 0)
            true
        }
    }

    /**
     * Returns the 3D texture of [hash], uploading it from [lutQueue] (or a
     * 2×2×2 identity if nothing matches) on first use. Kept small and
     * cache-on-GL-thread only; LUTs are uploaded once per context.
     */
    private fun lutTextureFor(hash: String, size: Int): Int {
        lutTextures[hash]?.let { return it }
        val cube = lutQueue.firstOrNull { it.hash == hash }
        val names = IntArray(1)
        GLES30.glGenTextures(1, names, 0)
        val name = names[0]
        if (name == 0) return 0
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, name)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val edge = cube?.size ?: if (size in 0..0) 2 else size.coerceIn(2, 64)
        val data: ByteBuffer = if (cube != null) {
            ByteBuffer.allocateDirect(cube.rgb.size).order(ByteOrder.nativeOrder()).put(cube.rgb)
                .apply { position(0) }
        } else {
            identityCube(edge)
        }
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB8, edge, edge, edge, 0,
            GLES30.GL_RGB, GLES30.GL_UNSIGNED_BYTE, data,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        lutTextures[hash] = name
        return name
    }

    /** Identity cube with [edge] samples per axis, for a missing LUT file. */
    private fun identityCube(edge: Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(edge * edge * edge * 3)
            .order(ByteOrder.nativeOrder())
        val step = 255f / (edge - 1).coerceAtLeast(1)
        for (b in 0 until edge) {
            for (g in 0 until edge) {
                for (r in 0 until edge) {
                    buffer.put((r * step).toInt().toByte())
                    buffer.put((g * step).toInt().toByte())
                    buffer.put((b * step).toInt().toByte())
                }
            }
        }
        buffer.position(0)
        return buffer
    }

    /** Draws the accumulated colour buffer into the default framebuffer. */
    private fun blitToOutput(textureId: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(program)
        GLES30.glUniform1i(textureLocation, 0)
        GLES30.glUniform1f(alphaLocation, 1f)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, IDENTITY, 0)
        // The colour buffer shares the output's lower-left origin, not the
        // bitmap's top-first UV convention, so flip v on the way out.
        GLES30.glUniformMatrix4fv(texMatrixLocation, 1, false, FLIP_V, 0)
        GLES30.glUniform4f(adjustLocation, 0f, 0f, 0f, 0f)
        GLES30.glUniform1f(sharpenLocation, 0f)
        GLES30.glUniform2f(texelLocation, 0f, 0f)
        GLES30.glUniform1i(maskShapeLocation, 0)
        GLES30.glUniform1f(maskFeatherLocation, 0f)
        GLES30.glUniform1f(maskAspectLocation, 1f)
        GLES30.glUniform1i(maskInvertLocation, 0)
        GLES30.glUniform1i(chromaEnabledLocation, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    /**
     * Draws one layer with its 调节 and 蒙版 applied in the fragment shader.
     * The caller has bound the destination framebuffer and set the viewport;
     * this function leaves the blend state as it found it.
     */
    private fun drawLayer(
        layer: GlLayer,
        projection: FloatArray,
        frameWidth: Int,
        frameHeight: Int,
    ) {
        if (layer.background != null) {
            drawBackground(layer, projection)
            return
        }
        val mask = layer.mask?.takeIf { it.isActive }
        val adjust = layer.adjustments
        // No takeIf here: it boxes the nullable Float on a per-frame path.
        val destHeight = if (layer.destHeight > 0f) layer.destHeight else
            frameHeight.toFloat().coerceAtLeast(1f)
        val destWidth = if (layer.destWidth > 0f) layer.destWidth else
            frameWidth.toFloat().coerceAtLeast(1f)
        val maskAspect = (destWidth / destHeight).coerceIn(0.01f, 100f)
        val feather = ((mask?.feather ?: 0f) / destHeight).coerceIn(0f, 1f)
        // One project pixel in source UV, for the 锐化 3x3 taps.
        val sampleWidth = if (frameWidth > 0) frameWidth else viewportWidth.coerceAtLeast(1)
        val sampleHeight = if (frameHeight > 0) frameHeight else viewportHeight.coerceAtLeast(1)
        val texelX = 1f / sampleWidth
        val texelY = 1f / sampleHeight

        // MVP = projection · layer matrix. Composed into a reused buffer so the
        // draw loop allocates nothing (issue #85).
        GlMatrix.multiplyInto(mvpScratch, projection, layer.matrix)

        if (layer.external) {
            val entry = externalTextures[layer.textureId] ?: return
            if (entry.glName == 0 || layer.matrix.size != 16) return
            GLES30.glUseProgram(externalProgram)
            GLES30.glUniform1i(externalTextureLocation, 0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, entry.glName)
            GLES30.glUniform1f(externalAlphaLocation, layer.alpha.coerceIn(0f, 1f))
            GLES30.glUniformMatrix4fv(externalMvpLocation, 1, false, mvpScratch, 0)
            // Our quad has v=0 on its top edge (bitmap convention); the
            // SurfaceTexture matrix expects the opposite, so compose with
            // a vertical flip. Prefer the matrix refreshed after this frame's
            // updateTexImage; the caller snapshot predates the latch and is
            // identity on a decoder's first frame.
            val st = if (entry.hasTexMatrix) entry.texMatrix else (layer.texMatrix ?: IDENTITY)
            GlMatrix.multiplyInto(texMatrixScratch, st, FLIP_V)
            GLES30.glUniformMatrix4fv(
                externalTexMatrixLocation, 1, false, texMatrixScratch, 0,
            )
            setMaterialUniforms(
                adjust = adjust,
                maskShape = mask?.shape?.shaderId ?: 0,
                feather = feather,
                maskAspect = maskAspect,
                invert = mask?.invert == true,
                texelX = texelX,
                texelY = texelY,
                adjustLocation = externalAdjustLocation,
                sharpenLocation = externalSharpenLocation,
                texelLocation = externalTexelLocation,
                maskShapeLocation = externalMaskShapeLocation,
                maskFeatherLocation = externalMaskFeatherLocation,
                maskAspectLocation = externalMaskAspectLocation,
                maskInvertLocation = externalMaskInvertLocation,
            )
            setChromaUniforms(
                chroma = layer.chromaKey,
                enabledLocation = externalChromaEnabledLocation,
                colorLocation = externalChromaColorLocation,
                strengthLocation = externalChromaStrengthLocation,
                shadowLocation = externalChromaShadowLocation,
                spillLocation = externalChromaSpillLocation,
            )
            setBeautyUniforms(
                beauty = layer.beauty,
                smoothLocation = externalBeautySmoothLocation,
                whitenLocation = externalBeautyWhitenLocation,
                rosyLocation = externalBeautyRosyLocation,
            )
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        } else {
            // Non-texture ids (0, or the renderer's -1 black placeholder
            // if that upload failed) draw nothing rather than sampling an
            // unbound name (issue #16).
            if (layer.textureId <= 0 || layer.matrix.size != 16) return
            val glName = textureNames[layer.textureId] ?: return
            GLES30.glUseProgram(program)
            GLES30.glUniform1i(textureLocation, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, glName)
            GLES30.glUniform1f(alphaLocation, layer.alpha.coerceIn(0f, 1f))
            GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvpScratch, 0)
            GLES30.glUniformMatrix4fv(texMatrixLocation, 1, false, IDENTITY, 0)
            setMaterialUniforms(
                adjust = adjust,
                maskShape = mask?.shape?.shaderId ?: 0,
                feather = feather,
                maskAspect = maskAspect,
                invert = mask?.invert == true,
                texelX = texelX,
                texelY = texelY,
                adjustLocation = adjustLocation,
                sharpenLocation = sharpenLocation,
                texelLocation = texelLocation,
                maskShapeLocation = maskShapeLocation,
                maskFeatherLocation = maskFeatherLocation,
                maskAspectLocation = maskAspectLocation,
                maskInvertLocation = maskInvertLocation,
            )
            setChromaUniforms(
                chroma = layer.chromaKey,
                enabledLocation = chromaEnabledLocation,
                colorLocation = chromaColorLocation,
                strengthLocation = chromaStrengthLocation,
                shadowLocation = chromaShadowLocation,
                spillLocation = chromaSpillLocation,
            )
            setBeautyUniforms(
                beauty = layer.beauty,
                smoothLocation = beautySmoothLocation,
                whitenLocation = beautyWhitenLocation,
                rosyLocation = beautyRosyLocation,
            )
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    /**
     * Draws the project's canvas background (issue #102) as a full-content
     * quad. Geometry, colours, blur radius and cover crop all come from the
     * plan's [BackgroundSpec]/[DrawOp]; preview and GL export call this same
     * function. Solid/gradient use a no-texture shader; blur samples the base
     * picture's texture with a 13-tap Gaussian approximation.
     */
    private fun drawBackground(layer: GlLayer, projection: FloatArray) {
        val spec = layer.background ?: return
        GlMatrix.multiplyInto(mvpScratch, projection, layer.matrix)
        if (spec.mode == CanvasBackgroundMode.BLUR) {
            val crop = layer.backgroundCrop
            if (layer.external) {
                val entry = externalTextures[layer.textureId] ?: return
                if (entry.glName == 0) return
                GLES30.glUseProgram(bgBlurExtProgram)
                GLES30.glUniform1i(bgBlurExtTexLocation, 0)
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, entry.glName)
                GLES30.glUniformMatrix4fv(bgBlurExtMvpLocation, 1, false, mvpScratch, 0)
                val st = if (entry.hasTexMatrix) {
                    entry.texMatrix
                } else {
                    layer.texMatrix ?: IDENTITY
                }
                GlMatrix.multiplyInto(texMatrixScratch, st, FLIP_V)
                GLES30.glUniformMatrix4fv(
                    bgBlurExtTexMatrixLocation, 1, false, texMatrixScratch, 0,
                )
                setBackgroundBlurUniforms(
                    crop, spec, bgBlurExtCropLocation, bgBlurExtBlurLocation,
                )
            } else {
                if (layer.textureId <= 0) return
                val glName = textureNames[layer.textureId] ?: return
                GLES30.glUseProgram(bgBlur2dProgram)
                GLES30.glUniform1i(bgBlur2dTexLocation, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, glName)
                GLES30.glUniformMatrix4fv(bgBlur2dMvpLocation, 1, false, mvpScratch, 0)
                GLES30.glUniformMatrix4fv(
                    bgBlur2dTexMatrixLocation, 1, false, IDENTITY, 0,
                )
                setBackgroundBlurUniforms(
                    crop, spec, bgBlur2dCropLocation, bgBlur2dBlurLocation,
                )
            }
        } else {
            GLES30.glUseProgram(bgColorProgram)
            GLES30.glUniformMatrix4fv(bgColorMvpLocation, 1, false, mvpScratch, 0)
            GLES30.glUniform1i(
                bgColorModeLocation,
                if (spec.mode == CanvasBackgroundMode.GRADIENT) 1 else 0,
            )
            setBackgroundColor(bgColorColorLocation, spec.color)
            setBackgroundColor(bgColorColor2Location, spec.colorEnd)
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun setBackgroundBlurUniforms(
        crop: CropRect,
        spec: BackgroundSpec,
        cropLocation: Int,
        blurLocation: Int,
    ) {
        GLES30.glUniform4f(cropLocation, crop.left, crop.top, crop.right, crop.bottom)
        GLES30.glUniform2f(blurLocation, spec.blurUvX, spec.blurUvY)
    }

    /** Packs an ARGB colour into the RGB uniform channels (premultiplied 1.0). */
    private fun setBackgroundColor(location: Int, color: Int) {
        GLES30.glUniform3f(
            location,
            ((color shr 16) and 0xFF) / 255f,
            ((color shr 8) and 0xFF) / 255f,
            (color and 0xFF) / 255f,
        )
    }

    /**
     * Uploads the 调节/蒙版 uniforms to the program currently in use. Takes the
     * uniform locations as ints rather than a holder object so the draw loop
     * allocates nothing (issue #85).
     */
    private fun setMaterialUniforms(
        adjust: ColorAdjust?,
        maskShape: Int,
        feather: Float,
        maskAspect: Float,
        invert: Boolean,
        texelX: Float,
        texelY: Float,
        adjustLocation: Int,
        sharpenLocation: Int,
        texelLocation: Int,
        maskShapeLocation: Int,
        maskFeatherLocation: Int,
        maskAspectLocation: Int,
        maskInvertLocation: Int,
    ) {
        // Clamp in place instead of ColorAdjust.normalized(): the draw loop must
        // not allocate (issue #85).
        val brightness = (adjust?.brightness ?: 0).coerceIn(ColorAdjust.MIN_VALUE, ColorAdjust.MAX_VALUE)
        val contrast = (adjust?.contrast ?: 0).coerceIn(ColorAdjust.MIN_VALUE, ColorAdjust.MAX_VALUE)
        val saturation = (adjust?.saturation ?: 0).coerceIn(ColorAdjust.MIN_VALUE, ColorAdjust.MAX_VALUE)
        val warmth = (adjust?.warmth ?: 0).coerceIn(ColorAdjust.MIN_VALUE, ColorAdjust.MAX_VALUE)
        val sharpen = (adjust?.sharpen ?: 0).coerceIn(ColorAdjust.MIN_VALUE, ColorAdjust.MAX_VALUE)
        GLES30.glUniform4f(
            adjustLocation,
            brightness / 100f,
            contrast / 100f,
            saturation / 100f,
            warmth / 100f,
        )
        // Sharpen is 0..100 in the panel; 0..1 is a useful strength range.
        GLES30.glUniform1f(sharpenLocation, sharpen.coerceIn(0, 100) / 100f)
        GLES30.glUniform2f(texelLocation, texelX, texelY)
        GLES30.glUniform1i(maskShapeLocation, maskShape)
        GLES30.glUniform1f(maskFeatherLocation, feather)
        GLES30.glUniform1f(maskAspectLocation, maskAspect)
        GLES30.glUniform1i(maskInvertLocation, if (invert) 1 else 0)
    }

    /**
     * Uploads 色度抠图 uniforms (issue #101) to the program currently in use.
     * Values are clamped inline rather than via [ChromaKey.normalized] so the
     * draw loop stays allocation-free.
     */
    private fun setChromaUniforms(
        chroma: ChromaKey?,
        enabledLocation: Int,
        colorLocation: Int,
        strengthLocation: Int,
        shadowLocation: Int,
        spillLocation: Int,
    ) {
        val active = chroma != null && chroma.isActive
        GLES30.glUniform1i(enabledLocation, if (active) 1 else 0)
        if (!active) return
        val key = chroma!!
        val color = key.keyColor and 0x00FFFFFF
        GLES30.glUniform3f(
            colorLocation,
            ((color shr 16) and 0xFF) / 255f,
            ((color shr 8) and 0xFF) / 255f,
            (color and 0xFF) / 255f,
        )
        GLES30.glUniform1f(strengthLocation, key.strength.coerceIn(0, 100) / 100f)
        GLES30.glUniform1f(shadowLocation, key.shadow.coerceIn(0, 100) / 100f)
        GLES30.glUniform1f(spillLocation, key.spill.coerceIn(0, 100) / 100f)
    }

    /**
     * Uploads 美颜 uniforms (issue #103) to the program currently in use.
     * The plan already normalised [Beauty]; values are still clamped inline so
     * the draw loop stays allocation-free and a null/neutral value is a no-op.
     */
    private fun setBeautyUniforms(
        beauty: Beauty?,
        smoothLocation: Int,
        whitenLocation: Int,
        rosyLocation: Int,
    ) {
        if (beauty == null || beauty.isNeutral) {
            GLES30.glUniform1f(smoothLocation, 0f)
            GLES30.glUniform1f(whitenLocation, 0f)
            GLES30.glUniform1f(rosyLocation, 0f)
            return
        }
        GLES30.glUniform1f(smoothLocation, beauty.smooth.coerceIn(0, 100) / 100f)
        GLES30.glUniform1f(whitenLocation, beauty.whiten.coerceIn(0, 100) / 100f)
        GLES30.glUniform1f(rosyLocation, beauty.rosy.coerceIn(0, 100) / 100f)
    }

    // ---- colour buffers ------------------------------------------------------

    private fun ensureTargets(width: Int, height: Int): Boolean {
        if (accumTarget.width == width && accumTarget.height == height &&
            accumTarget.texture != 0 && pingTarget.texture != 0 &&
            layerTarget.texture != 0 && effectTarget.texture != 0
        ) {
            return true
        }
        releaseTargets()
        return createTarget(accumTarget, width, height) &&
            createTarget(pingTarget, width, height) &&
            createTarget(layerTarget, width, height) &&
            createTarget(effectTarget, width, height)
    }

    /** Colour buffers for the two transition sides (issue #100). */
    private fun ensureTransitionTargets(width: Int, height: Int): Boolean {
        if (transitionFromTarget.width == width && transitionFromTarget.height == height &&
            transitionFromTarget.texture != 0 && transitionToTarget.texture != 0 &&
            transitionToTarget.width == width && transitionToTarget.height == height
        ) {
            return true
        }
        if (transitionFromTarget.framebuffer != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(transitionFromTarget.framebuffer), 0)
        }
        if (transitionFromTarget.texture != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(transitionFromTarget.texture), 0)
        }
        resetTarget(transitionFromTarget)
        if (transitionToTarget.framebuffer != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(transitionToTarget.framebuffer), 0)
        }
        if (transitionToTarget.texture != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(transitionToTarget.texture), 0)
        }
        resetTarget(transitionToTarget)
        return createTarget(transitionFromTarget, width, height) &&
            createTarget(transitionToTarget, width, height)
    }

    private fun createTarget(target: ColorTarget, width: Int, height: Int): Boolean {
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texture = textures[0]
        if (texture == 0) return false
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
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
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        val buffers = IntArray(1)
        GLES30.glGenFramebuffers(1, buffers, 0)
        val framebuffer = buffers[0]
        if (framebuffer == 0) {
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
            return false
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, texture, 0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.w(TAG, "colour buffer incomplete: 0x${Integer.toHexString(status)}")
            GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
            return false
        }
        target.framebuffer = framebuffer
        target.texture = texture
        target.width = width
        target.height = height
        return true
    }

    private fun releaseTargets() {
        listOf(
            accumTarget, pingTarget, layerTarget, effectTarget,
            transitionFromTarget, transitionToTarget,
        ).forEach { target ->
            if (target.framebuffer != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(target.framebuffer), 0)
            }
            if (target.texture != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(target.texture), 0)
            }
            resetTarget(target)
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
        glThread = Thread.currentThread()
        // Direct mode presents from the caller (the main thread) inside the
        // Choreographer callback. Swap interval 1 would block that thread until
        // the next vsync; the display callback already paces frames, so
        // present without waiting and let coalescing drop stale ones.
        EGL14.eglSwapInterval(display, if (direct) 0 else 1)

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
        // The old context's texture objects died with it; allocate fresh GL
        // names for every uploaded bitmap so they cannot collide with the
        // external video textures or FBO colour buffers generated below.
        textureNames.clear()
        uploaded.forEach { (handle, bitmap) ->
            val names = IntArray(1)
            GLES30.glGenTextures(1, names, 0)
            val name = names[0]
            if (name != 0 && uploadTexture(name, bitmap)) {
                textureNames[handle] = name
            }
        }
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
        glThread = null
        program = 0
        externalProgram = 0
        compositeProgram = 0
        postProgram = 0
        transitionProgram = 0
        bgColorProgram = 0
        bgBlur2dProgram = 0
        bgBlurExtProgram = 0
        vao = 0
        vbo = 0
        mvpLocation = -1
        alphaLocation = -1
        textureLocation = -1
        texMatrixLocation = -1
        adjustLocation = -1
        sharpenLocation = -1
        texelLocation = -1
        maskShapeLocation = -1
        maskFeatherLocation = -1
        maskAspectLocation = -1
        maskInvertLocation = -1
        chromaEnabledLocation = -1
        chromaColorLocation = -1
        chromaStrengthLocation = -1
        chromaShadowLocation = -1
        chromaSpillLocation = -1
        beautySmoothLocation = -1
        beautyWhitenLocation = -1
        beautyRosyLocation = -1
        externalMvpLocation = -1
        externalAlphaLocation = -1
        externalTextureLocation = -1
        externalTexMatrixLocation = -1
        externalAdjustLocation = -1
        externalSharpenLocation = -1
        externalTexelLocation = -1
        externalMaskShapeLocation = -1
        externalMaskFeatherLocation = -1
        externalMaskAspectLocation = -1
        externalMaskInvertLocation = -1
        externalChromaEnabledLocation = -1
        externalChromaColorLocation = -1
        externalChromaStrengthLocation = -1
        externalChromaShadowLocation = -1
        externalChromaSpillLocation = -1
        externalBeautySmoothLocation = -1
        externalBeautyWhitenLocation = -1
        externalBeautyRosyLocation = -1
        compositeBaseLocation = -1
        compositeLayerLocation = -1
        compositeModeLocation = -1
        compositeMvpLocation = -1
        compositeTexMatrixLocation = -1
        postTexLocation = -1
        postMvpLocation = -1
        postTexMatrixLocation = -1
        postModeLocation = -1
        postAmountLocation = -1
        postLutLocation = -1
        postLutSizeLocation = -1
        postTexelLocation = -1
        transitionOutgoingLocation = -1
        transitionIncomingLocation = -1
        transitionModeLocation = -1
        transitionProgressLocation = -1
        transitionTexelLocation = -1
        transitionContentLocation = -1
        transitionAspectLocation = -1
        transitionMvpLocation = -1
        transitionTexMatrixLocation = -1
        bgColorMvpLocation = -1
        bgColorModeLocation = -1
        bgColorColorLocation = -1
        bgColorColor2Location = -1
        bgBlur2dMvpLocation = -1
        bgBlur2dTexLocation = -1
        bgBlur2dTexMatrixLocation = -1
        bgBlur2dCropLocation = -1
        bgBlur2dBlurLocation = -1
        bgBlurExtMvpLocation = -1
        bgBlurExtTexLocation = -1
        bgBlurExtTexMatrixLocation = -1
        bgBlurExtCropLocation = -1
        bgBlurExtBlurLocation = -1
        lutTextures.clear()
        resetTarget(accumTarget)
        resetTarget(pingTarget)
        resetTarget(layerTarget)
        resetTarget(effectTarget)
        resetTarget(transitionFromTarget)
        resetTarget(transitionToTarget)
    }

    private fun resetTarget(target: ColorTarget) {
        target.framebuffer = 0
        target.texture = 0
        target.width = 0
        target.height = 0
    }

    private fun releaseGl() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (program != 0) GLES30.glDeleteProgram(program)
            if (externalProgram != 0) GLES30.glDeleteProgram(externalProgram)
            if (compositeProgram != 0) GLES30.glDeleteProgram(compositeProgram)
            if (postProgram != 0) GLES30.glDeleteProgram(postProgram)
            if (transitionProgram != 0) GLES30.glDeleteProgram(transitionProgram)
            if (bgColorProgram != 0) GLES30.glDeleteProgram(bgColorProgram)
            if (bgBlur2dProgram != 0) GLES30.glDeleteProgram(bgBlur2dProgram)
            if (bgBlurExtProgram != 0) GLES30.glDeleteProgram(bgBlurExtProgram)
            if (lutTextures.isNotEmpty()) {
                val names = lutTextures.values.toIntArray()
                GLES30.glDeleteTextures(names.size, names, 0)
            }
            if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
            releaseTargets()
        }
        // The compositor owns these textures; free them with the context. A
        // caller that already released its handle finds the map empty.
        externalTextures.values.forEach { entry ->
            detachExternal(entry)
            runCatching { entry.surfaceTexture.release() }
        }
        externalTextures.clear()
        externalEntriesDirty = true
        externalEntries.clear()
        teardownEgl()
        uploaded.clear()
        textureNames.clear()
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
        adjustLocation = GLES30.glGetUniformLocation(bitmapProgram, "uAdjust")
        sharpenLocation = GLES30.glGetUniformLocation(bitmapProgram, "uSharpen")
        texelLocation = GLES30.glGetUniformLocation(bitmapProgram, "uTexel")
        maskShapeLocation = GLES30.glGetUniformLocation(bitmapProgram, "uMaskShape")
        maskFeatherLocation = GLES30.glGetUniformLocation(bitmapProgram, "uMaskFeather")
        maskAspectLocation = GLES30.glGetUniformLocation(bitmapProgram, "uMaskAspect")
        maskInvertLocation = GLES30.glGetUniformLocation(bitmapProgram, "uMaskInvert")
        chromaEnabledLocation = GLES30.glGetUniformLocation(bitmapProgram, "uChroma")
        chromaColorLocation = GLES30.glGetUniformLocation(bitmapProgram, "uKeyColor")
        chromaStrengthLocation = GLES30.glGetUniformLocation(bitmapProgram, "uKeyStrength")
        chromaShadowLocation = GLES30.glGetUniformLocation(bitmapProgram, "uKeyShadow")
        chromaSpillLocation = GLES30.glGetUniformLocation(bitmapProgram, "uKeySpill")
        beautySmoothLocation = GLES30.glGetUniformLocation(bitmapProgram, "uBeautySmooth")
        beautyWhitenLocation = GLES30.glGetUniformLocation(bitmapProgram, "uBeautyWhiten")
        beautyRosyLocation = GLES30.glGetUniformLocation(bitmapProgram, "uBeautyRosy")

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
        externalAdjustLocation = GLES30.glGetUniformLocation(videoProgram, "uAdjust")
        externalSharpenLocation = GLES30.glGetUniformLocation(videoProgram, "uSharpen")
        externalTexelLocation = GLES30.glGetUniformLocation(videoProgram, "uTexel")
        externalMaskShapeLocation = GLES30.glGetUniformLocation(videoProgram, "uMaskShape")
        externalMaskFeatherLocation =
            GLES30.glGetUniformLocation(videoProgram, "uMaskFeather")
        externalMaskAspectLocation = GLES30.glGetUniformLocation(videoProgram, "uMaskAspect")
        externalMaskInvertLocation = GLES30.glGetUniformLocation(videoProgram, "uMaskInvert")
        externalChromaEnabledLocation = GLES30.glGetUniformLocation(videoProgram, "uChroma")
        externalChromaColorLocation = GLES30.glGetUniformLocation(videoProgram, "uKeyColor")
        externalChromaStrengthLocation =
            GLES30.glGetUniformLocation(videoProgram, "uKeyStrength")
        externalChromaShadowLocation = GLES30.glGetUniformLocation(videoProgram, "uKeyShadow")
        externalChromaSpillLocation = GLES30.glGetUniformLocation(videoProgram, "uKeySpill")
        externalBeautySmoothLocation = GLES30.glGetUniformLocation(videoProgram, "uBeautySmooth")
        externalBeautyWhitenLocation = GLES30.glGetUniformLocation(videoProgram, "uBeautyWhiten")
        externalBeautyRosyLocation = GLES30.glGetUniformLocation(videoProgram, "uBeautyRosy")

        val blendProgram = linkProgram(COMPOSITE_FRAGMENT_SHADER)
        if (blendProgram == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            program = 0
            externalProgram = 0
            return false
        }
        compositeProgram = blendProgram
        compositeBaseLocation = GLES30.glGetUniformLocation(blendProgram, "uBase")
        compositeLayerLocation = GLES30.glGetUniformLocation(blendProgram, "uLayer")
        compositeModeLocation = GLES30.glGetUniformLocation(blendProgram, "uMode")
        compositeMvpLocation = GLES30.glGetUniformLocation(blendProgram, "uMvp")
        compositeTexMatrixLocation = GLES30.glGetUniformLocation(blendProgram, "uTexMat")

        val effectProgram = linkProgram(POST_FRAGMENT_SHADER)
        if (effectProgram == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            GLES30.glDeleteProgram(blendProgram)
            program = 0
            externalProgram = 0
            compositeProgram = 0
            return false
        }
        postProgram = effectProgram
        postTexLocation = GLES30.glGetUniformLocation(effectProgram, "uTex")
        postMvpLocation = GLES30.glGetUniformLocation(effectProgram, "uMvp")
        postTexMatrixLocation = GLES30.glGetUniformLocation(effectProgram, "uTexMat")
        postModeLocation = GLES30.glGetUniformLocation(effectProgram, "uMode")
        postAmountLocation = GLES30.glGetUniformLocation(effectProgram, "uAmount")
        postLutLocation = GLES30.glGetUniformLocation(effectProgram, "uLut")
        postLutSizeLocation = GLES30.glGetUniformLocation(effectProgram, "uLutSize")
        postTexelLocation = GLES30.glGetUniformLocation(effectProgram, "uTexel")

        val transition = linkProgram(TRANSITION_FRAGMENT_SHADER)
        if (transition == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            GLES30.glDeleteProgram(blendProgram)
            GLES30.glDeleteProgram(effectProgram)
            program = 0
            externalProgram = 0
            compositeProgram = 0
            postProgram = 0
            return false
        }
        transitionProgram = transition
        transitionOutgoingLocation = GLES30.glGetUniformLocation(transition, "uOutgoing")
        transitionIncomingLocation = GLES30.glGetUniformLocation(transition, "uIncoming")
        transitionModeLocation = GLES30.glGetUniformLocation(transition, "uMode")
        transitionProgressLocation = GLES30.glGetUniformLocation(transition, "uProgress")
        transitionTexelLocation = GLES30.glGetUniformLocation(transition, "uTexel")
        transitionContentLocation = GLES30.glGetUniformLocation(transition, "uContent")
        transitionAspectLocation = GLES30.glGetUniformLocation(transition, "uAspect")
        transitionMvpLocation = GLES30.glGetUniformLocation(transition, "uMvp")
        transitionTexMatrixLocation = GLES30.glGetUniformLocation(transition, "uTexMat")

        // 画布背景 programs (issue #102).
        val bgColor = linkProgram(BG_COLOR_FRAGMENT_SHADER, BG_VERTEX_SHADER)
        if (bgColor == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            GLES30.glDeleteProgram(blendProgram)
            GLES30.glDeleteProgram(effectProgram)
            GLES30.glDeleteProgram(transition)
            program = 0
            externalProgram = 0
            compositeProgram = 0
            postProgram = 0
            transitionProgram = 0
            return false
        }
        bgColorProgram = bgColor
        bgColorMvpLocation = GLES30.glGetUniformLocation(bgColor, "uMvp")
        bgColorModeLocation = GLES30.glGetUniformLocation(bgColor, "uMode")
        bgColorColorLocation = GLES30.glGetUniformLocation(bgColor, "uColor")
        bgColorColor2Location = GLES30.glGetUniformLocation(bgColor, "uColor2")

        val bgBlur2d = linkProgram(BG_BLUR_FRAGMENT_SHADER, BG_VERTEX_SHADER)
        if (bgBlur2d == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            GLES30.glDeleteProgram(blendProgram)
            GLES30.glDeleteProgram(effectProgram)
            GLES30.glDeleteProgram(transition)
            GLES30.glDeleteProgram(bgColor)
            program = 0
            externalProgram = 0
            compositeProgram = 0
            postProgram = 0
            transitionProgram = 0
            bgColorProgram = 0
            return false
        }
        bgBlur2dProgram = bgBlur2d
        bgBlur2dMvpLocation = GLES30.glGetUniformLocation(bgBlur2d, "uMvp")
        bgBlur2dTexLocation = GLES30.glGetUniformLocation(bgBlur2d, "uTex")
        bgBlur2dTexMatrixLocation = GLES30.glGetUniformLocation(bgBlur2d, "uTexMat")
        bgBlur2dCropLocation = GLES30.glGetUniformLocation(bgBlur2d, "uCrop")
        bgBlur2dBlurLocation = GLES30.glGetUniformLocation(bgBlur2d, "uBlur")

        val bgBlurExt = linkProgram(BG_BLUR_EXTERNAL_FRAGMENT_SHADER, BG_VERTEX_SHADER)
        if (bgBlurExt == 0) {
            GLES30.glDeleteProgram(bitmapProgram)
            GLES30.glDeleteProgram(videoProgram)
            GLES30.glDeleteProgram(blendProgram)
            GLES30.glDeleteProgram(effectProgram)
            GLES30.glDeleteProgram(transition)
            GLES30.glDeleteProgram(bgColor)
            GLES30.glDeleteProgram(bgBlur2d)
            program = 0
            externalProgram = 0
            compositeProgram = 0
            postProgram = 0
            transitionProgram = 0
            bgColorProgram = 0
            bgBlur2dProgram = 0
            return false
        }
        bgBlurExtProgram = bgBlurExt
        bgBlurExtMvpLocation = GLES30.glGetUniformLocation(bgBlurExt, "uMvp")
        bgBlurExtTexLocation = GLES30.glGetUniformLocation(bgBlurExt, "uTex")
        bgBlurExtTexMatrixLocation = GLES30.glGetUniformLocation(bgBlurExt, "uTexMat")
        bgBlurExtCropLocation = GLES30.glGetUniformLocation(bgBlurExt, "uCrop")
        bgBlurExtBlurLocation = GLES30.glGetUniformLocation(bgBlurExt, "uBlur")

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

    /** Compiles [vertexSource] plus [fragmentSource] and links them. */
    private fun linkProgram(
        fragmentSource: String,
        vertexSource: String = VERTEX_SHADER,
    ): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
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
        val names = IntArray(1)
        GLES30.glGenTextures(1, names, 0)
        val name = names[0]
        if (name == 0) return -1
        val handle = nextTextureHandle++
        uploaded[handle] = bitmap
        textureNames[handle] = name
        if (!uploadTexture(name, bitmap)) {
            uploaded.remove(handle)
            textureNames.remove(handle)
            GLES30.glDeleteTextures(1, names, 0)
            return -1
        }
        return handle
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
        externalEntriesDirty = true
        if (!attachExternal(entry)) {
            externalTextures.remove(handle)
            externalEntriesDirty = true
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

        /** Stable layer order for the effect path; static, so sorting allocates nothing. */
        val Z_ORDER = Comparator<GlLayer> { a, b -> a.z.compareTo(b.z) }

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

        // 画布背景 (issue #102). The vertex stage keeps the content-frame UV
        // (v=0 at the top) so the gradient is top-to-bottom and blur taps stay
        // in frame space; samples map through the plan's cover crop and the
        // source texture matrix.
        val BG_VERTEX_SHADER = """
            #version 300 es
            layout(location = 0) in vec2 aPosition;
            layout(location = 1) in vec2 aTexCoord;
            uniform mat4 uMvp;
            out vec2 vFrameUv;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 0.0, 1.0);
                vFrameUv = aTexCoord;
            }
        """.trimIndent()

        val BG_COLOR_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform int uMode;
            uniform vec3 uColor;
            uniform vec3 uColor2;
            in vec2 vFrameUv;
            out vec4 fragColor;
            void main() {
                vec3 c = uColor;
                if (uMode == 1) {
                    c = mix(uColor, uColor2, clamp(vFrameUv.y, 0.0, 1.0));
                }
                fragColor = vec4(c, 1.0);
            }
        """.trimIndent()

        val BG_BLUR_BODY = """
            uniform mat4 uTexMat;
            uniform vec4 uCrop;
            uniform vec2 uBlur;
            in vec2 vFrameUv;
            out vec4 fragColor;
            vec3 sampleFrame(vec2 frameUv) {
                vec2 uv = clamp(frameUv, 0.0, 1.0);
                vec2 cropped = vec2(
                    mix(uCrop.x, uCrop.z, uv.x),
                    mix(uCrop.y, uCrop.w, uv.y)
                );
                vec2 tuv = (uTexMat * vec4(cropped, 0.0, 1.0)).xy;
                return texture(uTex, tuv).rgb;
            }
            void main() {
                vec2 o = uBlur;
                vec3 c = sampleFrame(vFrameUv) * 0.20;
                c += sampleFrame(vFrameUv + vec2(o.x * 0.55, 0.0)) * 0.09;
                c += sampleFrame(vFrameUv - vec2(o.x * 0.55, 0.0)) * 0.09;
                c += sampleFrame(vFrameUv + vec2(0.0, o.y * 0.55)) * 0.09;
                c += sampleFrame(vFrameUv - vec2(0.0, o.y * 0.55)) * 0.09;
                c += sampleFrame(vFrameUv + vec2(o.x * 0.39, o.y * 0.39)) * 0.06;
                c += sampleFrame(vFrameUv + vec2(-o.x * 0.39, o.y * 0.39)) * 0.06;
                c += sampleFrame(vFrameUv + vec2(o.x * 0.39, -o.y * 0.39)) * 0.06;
                c += sampleFrame(vFrameUv + vec2(-o.x * 0.39, -o.y * 0.39)) * 0.06;
                c += sampleFrame(vFrameUv + vec2(o.x * 1.1, 0.0)) * 0.05;
                c += sampleFrame(vFrameUv - vec2(o.x * 1.1, 0.0)) * 0.05;
                c += sampleFrame(vFrameUv + vec2(0.0, o.y * 1.1)) * 0.05;
                c += sampleFrame(vFrameUv - vec2(0.0, o.y * 1.1)) * 0.05;
                fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
            }
        """.trimIndent()

        val BG_BLUR_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            $BG_BLUR_BODY
        """.trimIndent()

        val BG_BLUR_EXTERNAL_FRAGMENT_SHADER = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            $BG_BLUR_BODY
        """.trimIndent()

        // Uniform block shared by both layer shaders (issue #71): 调节 and
        // 蒙版 run in the same pass as the texture fetch. Distances are in
        // quad space where x is scaled by the layer aspect, so one unit is
        // one layer height in pixels and feather stays physically square.
        val MATERIAL = """
            const vec3 LUMA = vec3(0.299, 0.587, 0.114);
            uniform vec4 uAdjust;
            uniform float uSharpen;
            uniform vec2 uTexel;
            uniform int uMaskShape;
            uniform float uMaskFeather;
            uniform float uMaskAspect;
            uniform int uMaskInvert;

            vec3 unpremul(vec4 c) {
                return c.rgb / max(c.a, 0.0001);
            }

            vec3 applyAdjust(vec3 c) {
                // Brightness: additive shift.
                c += uAdjust.x;
                // Contrast: pivot around mid grey.
                c = (c - 0.5) * (1.0 + uAdjust.y) + 0.5;
                // Saturation: interpolate away from luma.
                float luma = dot(c, LUMA);
                c = mix(vec3(luma), c, 1.0 + uAdjust.z);
                // Warmth: positive warms (red up, blue down).
                c += vec3(uAdjust.w * 0.10, uAdjust.w * 0.02, -uAdjust.w * 0.10);
                return clamp(c, 0.0, 1.0);
            }

            // 美颜 (issue #103): 磨皮 / 美白 / 红润, 0..1 uniforms resolved by
            // RenderPlan. No face-detection model is shipped, so the pass is
            // global. 美白 and 红润 are pure tone/colour lifts; 磨皮 samples
            // neighbours in each shader (bilateral edge-aware blur) and is
            // mixed in before the grade, so preview and GL export agree.
            uniform float uBeautySmooth;
            uniform float uBeautyWhiten;
            uniform float uBeautyRosy;

            vec3 applyBeautyTone(vec3 c) {
                float w = clamp(uBeautyWhiten, 0.0, 1.0);
                if (w > 0.0001) {
                    // Gamma lift + slight desaturation: a brighter, fairer
                    // midtone without clipping the highlights.
                    c = pow(max(c, 0.0), vec3(1.0 - 0.32 * w));
                    float luma = dot(c, LUMA);
                    c = mix(c, vec3(luma), 0.10 * w) + vec3(0.025 * w);
                    c = clamp(c, 0.0, 1.0);
                }
                float r = clamp(uBeautyRosy, 0.0, 1.0);
                if (r > 0.0001) {
                    // Rosy tint concentrated in midtones (skin range), fading
                    // towards deep shadow and blown highlights.
                    float luma = dot(c, LUMA);
                    float mid = clamp(1.0 - abs(luma - 0.55) * 1.7, 0.0, 1.0);
                    c += vec3(0.16, -0.020, 0.012) * (r * mid);
                    c = clamp(c, 0.0, 1.0);
                }
                return c;
            }

            // 色度抠图 (issue #101): YUV-distance keying with a smooth
            // threshold and key-chroma spill suppression. The plan carries the
            // picked colour and three 0..1 values; preview and GL export run
            // this one shader.
            uniform int uChroma;
            uniform vec3 uKeyColor;
            uniform float uKeyStrength;
            uniform float uKeyShadow;
            uniform float uKeySpill;

            vec3 lumaYuv(vec3 c) {
                return vec3(
                    dot(c, LUMA),
                    dot(c, vec3(-0.14713, -0.28886, 0.436)),
                    dot(c, vec3(0.615, -0.51499, -0.10001))
                );
            }

            vec3 yuvRgb(vec3 yuv) {
                return vec3(
                    yuv.x + 1.13983 * yuv.z,
                    yuv.x - 0.39465 * yuv.y - 0.58060 * yuv.z,
                    yuv.x + 2.03211 * yuv.y
                );
            }

            float chromaAlpha(vec3 c) {
                if (uChroma == 0 || uKeyStrength <= 0.0001) return 1.0;
                float strength = clamp(uKeyStrength, 0.0, 1.0);
                float shadow = clamp(uKeyShadow, 0.0, 1.0);
                vec3 yuv = lumaYuv(c);
                vec3 key = lumaYuv(clamp(uKeyColor, 0.0, 1.0));
                vec3 d = yuv - key;
                // 阴影 relaxes luma sensitivity so darker shades of the key
                // colour key out too, and widens the smooth threshold band.
                float lumaWeight = mix(1.0, 0.15, shadow);
                float dist = length(vec3(d.x * lumaWeight, d.y, d.z));
                float radius = strength * 0.42;
                float soft = 0.015 + shadow * 0.075;
                float inner = max(radius - soft, 0.0);
                float outer = radius + soft;
                return smoothstep(inner, outer, dist);
            }

            vec3 removeChromaSpill(vec3 c) {
                if (uChroma == 0 || uKeySpill <= 0.0001) return c;
                vec3 yuv = lumaYuv(c);
                vec2 keyChroma = lumaYuv(clamp(uKeyColor, 0.0, 1.0)).yz;
                float len2 = dot(keyChroma, keyChroma);
                if (len2 <= 0.0001) return c;
                float along = clamp(dot(yuv.yz, keyChroma) / len2, 0.0, 1.0);
                yuv.yz -= keyChroma * along * clamp(uKeySpill, 0.0, 1.0);
                return clamp(yuvRgb(yuv), 0.0, 1.0);
            }

            float heartField(vec2 h) {
                float a = h.x * h.x + h.y * h.y - 1.0;
                return a * a * a - h.x * h.x * h.y * h.y * h.y;
            }

            float heartDistance(vec2 q) {
                // Fit the implicit heart into the [-0.5, 0.5] square; the
                // cusp points down (y is negative at the cusp in GL space).
                vec2 h = vec2(q.x, -q.y) / 0.42;
                float eps = 0.01;
                float f = heartField(h);
                float gx = heartField(h + vec2(eps, 0.0)) - heartField(h - vec2(eps, 0.0));
                float gy = heartField(h + vec2(0.0, eps)) - heartField(h - vec2(0.0, eps));
                float grad = max(length(vec2(gx, gy)) / (2.0 * eps), 0.0001);
                // Back to quad units (the same space as the other shapes).
                return (f / grad) * 0.42;
            }

            float maskAlpha(vec2 uv) {
                if (uMaskShape == 0) return 1.0;
                // p has one unit = layer height; q normalises by the shorter
                // side so every shape is inscribed in the layer, never wider
                // than the picture it masks.
                vec2 p = uv - 0.5;
                p.x *= uMaskAspect;
                float s = min(1.0, uMaskAspect);
                vec2 q = p / max(s, 0.0001);
                float feather = uMaskFeather / max(s, 0.0001);
                float d;
                if (uMaskShape == 1) {
                    // Linear: straight edge across the middle, top half shown.
                    d = q.y;
                } else if (uMaskShape == 2) {
                    // Rectangle: centred box filling the shorter side.
                    d = max(abs(q.x), abs(q.y)) - 0.5;
                } else if (uMaskShape == 3) {
                    // Circle inscribed in the layer.
                    d = length(q) - 0.5;
                } else {
                    // Heart.
                    d = heartDistance(q);
                }
                float a;
                if (feather <= 0.0001) {
                    a = d < 0.0 ? 1.0 : 0.0;
                } else {
                    a = smoothstep(-feather, feather, d);
                }
                if (uMaskInvert == 1) a = 1.0 - a;
                return a;
            }
        """.trimIndent()

        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform float uAlpha;
            $MATERIAL
            in vec2 vTexCoord;
            out vec4 fragColor;
            vec3 sharpenColor(sampler2D tex, vec2 uv) {
                vec3 center = unpremul(texture(tex, uv));
                vec3 left = unpremul(texture(tex, uv + vec2(-uTexel.x, 0.0)));
                vec3 right = unpremul(texture(tex, uv + vec2(uTexel.x, 0.0)));
                vec3 up = unpremul(texture(tex, uv + vec2(0.0, -uTexel.y)));
                vec3 down = unpremul(texture(tex, uv + vec2(0.0, uTexel.y)));
                vec3 blur = (left + right + up + down) * 0.25;
                return center + uSharpen * (center - blur);
            }
            vec4 beautyTap(sampler2D tex, vec2 uv, vec2 off, vec3 center) {
                vec3 s = clamp(
                    unpremul(texture(tex, clamp(uv + off, 0.0, 1.0))),
                    0.0, 1.0
                );
                float d = dot(s - center, LUMA);
                float w = exp(-d * d * 120.0);
                return vec4(s * w, w);
            }
            vec3 beautySmooth(sampler2D tex, vec2 uv, vec3 center) {
                float strength = clamp(uBeautySmooth, 0.0, 1.0);
                float radius = 1.0 + 2.5 * strength;
                vec2 o = uTexel * radius;
                vec3 sum = center;
                float wsum = 1.0;
                vec4 t;
                t = beautyTap(tex, uv, vec2(o.x, 0.0), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTap(tex, uv, vec2(-o.x, 0.0), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTap(tex, uv, vec2(0.0, o.y), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTap(tex, uv, vec2(0.0, -o.y), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTap(tex, uv, vec2(o.x, o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTap(tex, uv, vec2(-o.x, o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTap(tex, uv, vec2(o.x, -o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTap(tex, uv, vec2(-o.x, -o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                return mix(center, sum / wsum, strength * 0.85);
            }
            void main() {
                vec4 c = texture(uTex, vTexCoord);
                vec3 rgb = unpremul(c);
                if (uBeautySmooth > 0.0001) {
                    rgb = beautySmooth(uTex, vTexCoord, clamp(rgb, 0.0, 1.0));
                }
                if (uSharpen > 0.0) {
                    rgb = sharpenColor(uTex, vTexCoord);
                }
                rgb = applyAdjust(clamp(rgb, 0.0, 1.0));
                rgb = applyBeautyTone(rgb);
                float a = c.a * uAlpha * maskAlpha(vTexCoord);
                if (uChroma == 1) {
                    a *= chromaAlpha(rgb);
                    rgb = removeChromaSpill(rgb);
                }
                // Premultiplied output; see the class comment.
                fragColor = vec4(rgb * a, a);
            }
        """.trimIndent()

        val EXTERNAL_FRAGMENT_SHADER = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            uniform float uAlpha;
            $MATERIAL
            in vec2 vTexCoord;
            out vec4 fragColor;
            vec3 sharpenColorExt(vec2 uv) {
                vec3 center = unpremul(texture(uTex, uv));
                vec3 left = unpremul(texture(uTex, uv + vec2(-uTexel.x, 0.0)));
                vec3 right = unpremul(texture(uTex, uv + vec2(uTexel.x, 0.0)));
                vec3 up = unpremul(texture(uTex, uv + vec2(0.0, -uTexel.y)));
                vec3 down = unpremul(texture(uTex, uv + vec2(0.0, uTexel.y)));
                vec3 blur = (left + right + up + down) * 0.25;
                return center + uSharpen * (center - blur);
            }
            vec4 beautyTapExt(vec2 uv, vec2 off, vec3 center) {
                vec3 s = clamp(
                    unpremul(texture(uTex, clamp(uv + off, 0.0, 1.0))),
                    0.0, 1.0
                );
                float d = dot(s - center, LUMA);
                float w = exp(-d * d * 120.0);
                return vec4(s * w, w);
            }
            vec3 beautySmoothExt(vec2 uv, vec3 center) {
                float strength = clamp(uBeautySmooth, 0.0, 1.0);
                float radius = 1.0 + 2.5 * strength;
                vec2 o = uTexel * radius;
                vec3 sum = center;
                float wsum = 1.0;
                vec4 t;
                t = beautyTapExt(uv, vec2(o.x, 0.0), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTapExt(uv, vec2(-o.x, 0.0), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTapExt(uv, vec2(0.0, o.y), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTapExt(uv, vec2(0.0, -o.y), center);
                sum += t.rgb; wsum += t.a;
                t = beautyTapExt(uv, vec2(o.x, o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTapExt(uv, vec2(-o.x, o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTapExt(uv, vec2(o.x, -o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                t = beautyTapExt(uv, vec2(-o.x, -o.y) * 0.7071, center);
                sum += t.rgb * 0.7; wsum += t.a * 0.7;
                return mix(center, sum / wsum, strength * 0.85);
            }
            void main() {
                vec4 c = texture(uTex, vTexCoord);
                vec3 rgb = unpremul(c);
                if (uBeautySmooth > 0.0001) {
                    rgb = beautySmoothExt(vTexCoord, clamp(rgb, 0.0, 1.0));
                }
                if (uSharpen > 0.0) {
                    rgb = sharpenColorExt(vTexCoord);
                }
                rgb = applyAdjust(clamp(rgb, 0.0, 1.0));
                rgb = applyBeautyTone(rgb);
                float a = c.a * uAlpha * maskAlpha(vTexCoord);
                if (uChroma == 1) {
                    a *= chromaAlpha(rgb);
                    rgb = removeChromaSpill(rgb);
                }
                fragColor = vec4(rgb * a, a);
            }
        """.trimIndent()


        // Effect / 滤镜 pass (issue #84). One shader, selected by uMode: 1–6
        // are the 特效 shaders, 10–17 the eight built-in 滤镜 matrices, 20 an
        // imported 3D LUT. Every pass reads the whole frame (full-frame quad,
        // identity uMvp) and writes an opaque RGBA picture.
        val POST_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            precision highp sampler3D;
            uniform sampler2D uTex;
            uniform sampler3D uLut;
            uniform float uLutSize;
            uniform int uMode;
            uniform float uAmount;
            uniform vec2 uTexel;
            uniform mat4 uMvp;
            in vec2 vTexCoord;
            out vec4 fragColor;

            vec3 sampleAt(vec2 uv) {
                return texture(uTex, clamp(uv, 0.0, 1.0)).rgb;
            }

            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }

            // 1 模糊: 13-tap Gaussian, radius 0..40 px scaled by uAmount.
            vec3 blurPass(vec2 uv) {
                float radius = uAmount * 40.0;
                vec2 step = uTexel * radius / 4.0;
                vec3 sum = texture(uTex, uv).rgb * 0.1964825501511404;
                sum += (sampleAt(uv + step * 1.0) + sampleAt(uv - step * 1.0)) * 0.2969069646728344;
                sum += (sampleAt(uv + step * 2.0) + sampleAt(uv - step * 2.0)) * 0.09447039785044732;
                sum += (sampleAt(uv + step * 3.0) + sampleAt(uv - step * 3.0)) * 0.010381362401148057;
                return sum;
            }

            // 2 闪动: horizontal band displacement plus RGB split.
            vec3 glitchPass(vec2 uv) {
                float bands = 14.0;
                float band = floor(uv.y * bands);
                float seed = floor(hash(vec2(band, 7.0)) * 6.0 + 0.5);
                float jitter = (hash(vec2(band, seed)) - 0.5) * 0.06 * uAmount;
                float split = 0.004 * uAmount;
                vec2 shifted = vec2(uv.x + jitter, uv.y);
                return vec3(
                    sampleAt(shifted + vec2(split, 0.0)).r,
                    sampleAt(shifted).g,
                    sampleAt(shifted - vec2(split, 0.0)).b
                );
            }

            // 3 扫描线: alternating dark lines; density 6..90 lines.
            vec3 scanlinePass(vec2 uv) {
                float density = mix(90.0, 6.0, uAmount);
                float line = 0.5 + 0.5 * sin(uv.y * density * 6.2831853);
                float dark = mix(1.0, 0.55, line * uAmount);
                return texture(uTex, uv).rgb * dark;
            }

            // 4 发光: threshold high luma and add it back blurred.
            vec3 glowPass(vec2 uv) {
                vec3 c = texture(uTex, uv).rgb;
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                float threshold = mix(0.9, 0.5, uAmount);
                vec3 bright = c * smoothstep(threshold, 1.0, luma);
                vec2 step = uTexel * (6.0 + 18.0 * uAmount);
                vec3 halo = (sampleAt(uv + vec2(step.x, 0.0)) + sampleAt(uv - vec2(step.x, 0.0)) +
                    sampleAt(uv + vec2(0.0, step.y)) + sampleAt(uv - vec2(0.0, step.y))) * 0.25;
                return c + bright * 0.6 + halo * 0.5 * uAmount;
            }

            // 5 颗粒: per-pixel noise, stronger in the shadows.
            vec3 grainPass(vec2 uv) {
                vec3 c = texture(uTex, uv).rgb;
                float n = hash(uv * 1024.0 + uAmount * 17.0) - 0.5;
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                float weight = 0.35 + 0.65 * (1.0 - luma);
                return c + n * 0.18 * uAmount * weight;
            }

            // 6 锐化: unsharp mask around the 4-neighbour average.
            vec3 sharpenPass(vec2 uv) {
                vec3 c = texture(uTex, uv).rgb;
                vec3 blur = (sampleAt(uv + vec2(uTexel.x, 0.0)) + sampleAt(uv - vec2(uTexel.x, 0.0)) +
                    sampleAt(uv + vec2(0.0, uTexel.y)) + sampleAt(uv - vec2(0.0, uTexel.y))) * 0.25;
                return c + (c - blur) * 2.0 * uAmount;
            }

            vec3 r3(float r, float g, float b) { return vec3(r, g, b); }

            // Built-in 滤镜 as colour-matrix + lift/gain approximations. The
            // matrices match docs/BLEND-MODES.md §LUT so preview and export
            // share one definition.
            vec3 filterPass(vec3 c) {
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                if (uMode == 11) {               // 鲜明
                    c = r3(1.12, 1.12, 1.12) * c + r3(-0.06, -0.06, -0.06);
                    c = mix(vec3(luma), c, 1.35);
                } else if (uMode == 12) {         // 柔和
                    c = r3(0.94, 0.94, 0.94) * c + r3(0.05, 0.05, 0.05);
                    c = mix(vec3(luma), c, 0.85);
                } else if (uMode == 13) {         // 黑白
                    c = vec3(dot(c, vec3(0.299, 0.587, 0.114)));
                    c = (c - 0.5) * 1.05 + 0.5;
                } else if (uMode == 14) {         // 暖阳
                    c = r3(1.08, 1.0, 0.90) * c + r3(0.04, 0.01, 0.0);
                } else if (uMode == 15) {         // 冷调
                    c = r3(0.92, 1.0, 1.08) * c + r3(0.0, 0.01, 0.04);
                } else if (uMode == 16) {         // 胶片
                    c = r3(1.05, 1.02, 0.96) * c + r3(0.02, 0.03, 0.05);
                    c = mix(vec3(luma), c, 0.92);
                    c = (c - 0.5) * 1.10 + 0.5;
                } else if (uMode == 17) {         // 褪色
                    c = c * 0.82 + 0.10;
                    c = mix(c, vec3(luma), 0.25);
                    c = r3(c.r * 1.02, c.g, c.b * 0.98);
                }
                return c;
            }

            void main() {
                vec3 c = texture(uTex, vTexCoord).rgb;
                vec3 outC = c;
                if (uMode == 1) outC = blurPass(vTexCoord);
                else if (uMode == 2) outC = glitchPass(vTexCoord);
                else if (uMode == 3) outC = scanlinePass(vTexCoord);
                else if (uMode == 4) outC = glowPass(vTexCoord);
                else if (uMode == 5) outC = grainPass(vTexCoord);
                else if (uMode == 6) outC = sharpenPass(vTexCoord);
                else if (uMode >= 10 && uMode <= 17) outC = filterPass(clamp(c, 0.0, 1.0));
                else if (uMode == 20) {
                    // 3D LUT: sample the cube, pre-scaled by 1 - 1/N.
                    float edge = max(uLutSize, 2.0);
                    vec3 coord = clamp(c, 0.0, 1.0) * (edge - 1.0) / edge + 0.5 / edge;
                    outC = texture(uLut, coord).rgb;
                }
                // One strength control for every pass: blend with the input.
                outC = mix(c, outC, uAmount);
                fragColor = vec4(clamp(outC, 0.0, 1.0), 1.0);
            }
        """.trimIndent()

        // Shared transition shader (issue #100). uMode selects one of the 20
        // kinds, uProgress runs 0..1 over the overlap; both sides are already
        // rendered into full-viewport colour buffers by the compositor, so the
        // shader only combines them in content-local uv space. Preview and GL
        // export bind the same mode/progress from RenderPlan.
        val TRANSITION_FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            uniform sampler2D uOutgoing;
            uniform sampler2D uIncoming;
            uniform int uMode;
            uniform float uProgress;
            uniform vec2 uTexel;
            uniform vec4 uContent;
            uniform float uAspect;
            uniform mat4 uMvp;
            uniform mat4 uTexMat;
            in vec2 vTexCoord;
            out vec4 fragColor;

            vec4 sampleTex(sampler2D tex, vec2 uv) {
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    return vec4(0.0);
                }
                vec2 screen = uContent.xy + uv * uContent.zw;
                return texture(tex, vec2(screen.x, 1.0 - screen.y));
            }

            vec4 sampleClamped(sampler2D tex, vec2 uv) {
                vec2 c = clamp(uv, 0.0, 1.0);
                vec2 screen = uContent.xy + c * uContent.zw;
                return texture(tex, vec2(screen.x, 1.0 - screen.y));
            }

            vec2 zoomUv(vec2 uv, float scale) {
                return (uv - 0.5) / max(scale, 0.01) + 0.5;
            }

            vec2 rotateUv(vec2 uv, float angle) {
                vec2 d = uv - 0.5;
                float c = cos(angle);
                float s = sin(angle);
                return vec2(d.x * c + d.y * s, -d.x * s + d.y * c) + 0.5;
            }

            float hash21(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }

            vec4 blurAt(sampler2D tex, vec2 uv, float radius) {
                vec2 d = uTexel * radius;
                vec4 sum = sampleClamped(tex, uv) * 0.25;
                sum += (sampleClamped(tex, uv + vec2(d.x, 0.0))
                    + sampleClamped(tex, uv - vec2(d.x, 0.0))
                    + sampleClamped(tex, uv + vec2(0.0, d.y))
                    + sampleClamped(tex, uv - vec2(0.0, d.y))) * 0.125;
                sum += (sampleClamped(tex, uv + vec2(d.x, d.y))
                    + sampleClamped(tex, uv + vec2(-d.x, d.y))
                    + sampleClamped(tex, uv + vec2(d.x, -d.y))
                    + sampleClamped(tex, uv - vec2(d.x, d.y))) * 0.0625;
                return sum;
            }

            void main() {
                vec2 cuv = (vTexCoord - uContent.xy) / uContent.zw;
                if (cuv.x < 0.0 || cuv.x > 1.0 || cuv.y < 0.0 || cuv.y > 1.0) {
                    fragColor = vec4(0.0);
                    return;
                }
                float p = clamp(uProgress, 0.0, 1.0);
                vec4 a = sampleTex(uOutgoing, cuv);
                vec4 b = sampleTex(uIncoming, cuv);
                vec4 outColor = a;

                if (uMode == 0) {
                    // 叠化: direct cross-dissolve.
                    outColor = mix(a, b, p);
                } else if (uMode == 1) {
                    // 黑场: dip through opaque black at the midpoint.
                    float k = 1.0 - abs(2.0 * p - 1.0);
                    outColor = mix(mix(a, b, p), vec4(0.0, 0.0, 0.0, 1.0), k);
                } else if (uMode == 2) {
                    // 白闪: dip through white.
                    float k = 1.0 - abs(2.0 * p - 1.0);
                    outColor = mix(mix(a, b, p), vec4(1.0), k);
                } else if (uMode == 3) {
                    // 左推移: both pictures travel left together.
                    vec2 ua = cuv + vec2(p, 0.0);
                    vec2 ub = cuv + vec2(p - 1.0, 0.0);
                    outColor = ua.x <= 1.0
                        ? sampleTex(uOutgoing, ua)
                        : sampleTex(uIncoming, ub);
                } else if (uMode == 4) {
                    // 右推移.
                    vec2 ua = cuv - vec2(p, 0.0);
                    vec2 ub = cuv + vec2(1.0 - p, 0.0);
                    outColor = cuv.x >= p
                        ? sampleTex(uOutgoing, ua)
                        : sampleTex(uIncoming, ub);
                } else if (uMode == 5) {
                    // 上推移: screen y grows downwards.
                    vec2 ua = cuv + vec2(0.0, p);
                    vec2 ub = cuv + vec2(0.0, p - 1.0);
                    outColor = ua.y <= 1.0
                        ? sampleTex(uOutgoing, ua)
                        : sampleTex(uIncoming, ub);
                } else if (uMode == 6) {
                    // 下推移.
                    vec2 ua = cuv - vec2(0.0, p);
                    vec2 ub = cuv + vec2(0.0, 1.0 - p);
                    outColor = cuv.y >= p
                        ? sampleTex(uOutgoing, ua)
                        : sampleTex(uIncoming, ub);
                } else if (uMode == 7) {
                    // 放大: outgoing pushes in while the incoming settles.
                    vec4 za = sampleTex(uOutgoing, zoomUv(cuv, 1.0 + 0.35 * p));
                    vec4 zb = sampleTex(uIncoming, zoomUv(cuv, 1.15 - 0.15 * p));
                    outColor = mix(za, zb, p);
                } else if (uMode == 8) {
                    // 缩小: both pictures shrink towards the centre.
                    vec4 za = sampleTex(uOutgoing, zoomUv(cuv, 1.0 - 0.35 * p));
                    vec4 zb = sampleTex(uIncoming, zoomUv(cuv, 0.65 + 0.35 * p));
                    outColor = mix(za, zb, p);
                } else if (uMode == 9) {
                    // 旋转: 90-degree turn in opposite directions.
                    float angle = 1.5707963;
                    vec4 ra = sampleTex(uOutgoing, rotateUv(cuv, angle * p));
                    vec4 rb = sampleTex(uIncoming, rotateUv(cuv, -angle * (1.0 - p)));
                    outColor = mix(ra, rb, p);
                } else if (uMode == 10) {
                    // 模糊: Gaussian blur peaks at the midpoint.
                    float radius = sin(3.14159265 * p) * 30.0;
                    vec4 ba = blurAt(uOutgoing, cuv, radius);
                    vec4 bb = blurAt(uIncoming, cuv, radius);
                    outColor = mix(ba, bb, p);
                } else if (uMode == 11) {
                    // 故障: horizontal band displacement + RGB split.
                    float amount = sin(3.14159265 * p);
                    float frame = floor(p * 12.0);
                    float band = floor(cuv.y * 20.0);
                    float jitA = (hash21(vec2(band, frame + 1.0)) - 0.5) * 0.16 * amount;
                    float jitB = (hash21(vec2(band + 11.0, frame + 3.0)) - 0.5) * 0.16 * amount;
                    float split = 0.012 * amount;
                    vec2 ua = vec2(cuv.x + jitA, cuv.y);
                    vec2 ub = vec2(cuv.x + jitB, cuv.y);
                    vec4 ga = vec4(
                        sampleClamped(uOutgoing, ua + vec2(split, 0.0)).r,
                        sampleClamped(uOutgoing, ua).g,
                        sampleClamped(uOutgoing, ua - vec2(split, 0.0)).b,
                        sampleClamped(uOutgoing, ua).a
                    );
                    vec4 gb = vec4(
                        sampleClamped(uIncoming, ub + vec2(split, 0.0)).r,
                        sampleClamped(uIncoming, ub).g,
                        sampleClamped(uIncoming, ub - vec2(split, 0.0)).b,
                        sampleClamped(uIncoming, ub).a
                    );
                    outColor = mix(ga, gb, p);
                    float tear = step(0.96, hash21(vec2(band, frame * 3.0))) * amount;
                    outColor = mix(outColor, vec4(1.0), tear * 0.5);
                } else if (uMode == 12) {
                    // 闪切: hard cut at the midpoint with a short white flash.
                    vec4 cut = p < 0.5 ? a : b;
                    float w = 1.0 - smoothstep(0.04, 0.14, abs(p - 0.5));
                    outColor = mix(cut, vec4(1.0), w);
                } else if (uMode == 13) {
                    // 擦除: soft vertical edge sweeps left to right.
                    float edge = 0.04;
                    float pos = p * (1.0 + edge) - edge;
                    float m = 1.0 - smoothstep(pos, pos + edge, cuv.x);
                    outColor = mix(a, b, m);
                } else if (uMode == 14) {
                    // 圆形: circular iris expanding from the centre.
                    vec2 d = cuv - 0.5;
                    d.x *= uAspect;
                    float radius = length(d);
                    float maxR = 0.5 * length(vec2(uAspect, 1.0));
                    float edge = 0.03;
                    float r = p * (maxR + edge);
                    float m = 1.0 - smoothstep(r - edge, r, radius);
                    outColor = mix(a, b, m);
                } else if (uMode == 15) {
                    // 菱形: L1 diamond iris expanding from the centre.
                    vec2 d = abs(cuv - 0.5);
                    d.x *= uAspect;
                    float dist = d.x + d.y;
                    float maxD = 0.5 * (uAspect + 1.0);
                    float edge = 0.04;
                    float r = p * (maxD + edge);
                    float m = 1.0 - smoothstep(r - edge, r, dist);
                    outColor = mix(a, b, m);
                } else if (uMode == 16) {
                    // 翻页: the outgoing picture folds away to the left.
                    float boundary = 1.0 - p;
                    float fold = sin(3.14159265 * p);
                    if (cuv.x < boundary) {
                        float nx = cuv.x / max(boundary, 0.001);
                        vec4 old = sampleTex(uOutgoing, vec2(nx, cuv.y));
                        float shade = 1.0 - 0.45 * fold * smoothstep(0.5, 1.0, nx);
                        old.rgb *= shade;
                        old.a *= shade;
                        outColor = old;
                    } else {
                        vec4 nw = sampleTex(uIncoming, cuv);
                        float shadow = (1.0 - smoothstep(0.0, 0.08, cuv.x - boundary)) * fold;
                        nw.rgb *= 1.0 - 0.35 * shadow;
                        outColor = nw;
                    }
                } else if (uMode == 17) {
                    // 溶解: deterministic cell-noise threshold dissolve.
                    vec2 cell = floor(cuv * vec2(60.0 * uAspect, 60.0));
                    float t = 0.05 + 0.9 * hash21(cell);
                    float m = smoothstep(t - 0.03, t + 0.03, p);
                    outColor = mix(a, b, m);
                } else if (uMode == 18) {
                    // 抖动: damped two-axis shake with a slight zoom cover.
                    float amount = sin(3.14159265 * p);
                    vec2 offA = vec2(sin(p * 37.0), cos(p * 29.0)) * 0.06 * amount;
                    vec2 offB = vec2(cos(p * 41.0), sin(p * 31.0)) * 0.06 * amount;
                    float zoom = 1.0 + 0.06 * amount;
                    vec4 sa = sampleTex(uOutgoing, zoomUv(cuv + offA, zoom));
                    vec4 sb = sampleTex(uIncoming, zoomUv(cuv + offB, zoom));
                    outColor = mix(sa, sb, p);
                } else if (uMode == 19) {
                    // 拉伸: horizontal stretch cross-fade.
                    float sA = 1.0 + 0.6 * p;
                    float sB = 1.6 - 0.6 * p;
                    vec2 ua = vec2((cuv.x - 0.5) / sA + 0.5, cuv.y);
                    vec2 ub = vec2((cuv.x - 0.5) / sB + 0.5, cuv.y);
                    outColor = mix(
                        sampleTex(uOutgoing, ua),
                        sampleTex(uIncoming, ub),
                        p
                    );
                }
                fragColor = outColor;
            }
        """.trimIndent()

        // Blend equations (issue #71). B/S are straight-alpha pixels; the
        // composite stays premultiplied. See docs/BLEND-MODES.md.
        val COMPOSITE_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uBase;
            uniform sampler2D uLayer;
            uniform int uMode;
            uniform mat4 uMvp;
            uniform mat4 uTexMat;
            in vec2 vTexCoord;
            out vec4 fragColor;

            vec3 rgb2hsv(vec3 c) {
                vec4 k = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
                vec4 p = mix(vec4(c.bg, k.wz), vec4(c.gb, k.xy), step(c.b, c.g));
                vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
                float d = q.x - min(q.w, q.y);
                float e = 1.0e-10;
                return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)),
                    d / (q.x + e), q.x);
            }

            vec3 hsv2rgb(vec3 c) {
                vec4 k = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
                vec3 p = abs(fract(c.xxx + k.xyz) * 6.0 - k.www);
                return c.z * mix(k.xxx, clamp(p - k.xxx, 0.0, 1.0), c.y);
            }

            vec3 softLight(vec3 b, vec3 s) {
                vec3 d = mix(sqrt(b), ((16.0 * b - 12.0) * b + 4.0) * b, step(0.25, b));
                return mix(
                    b - (1.0 - 2.0 * s) * b * (1.0 - b),
                    b + (2.0 * s - 1.0) * (d - b),
                    step(0.5, s)
                );
            }

            vec3 blend(vec3 b, vec3 s) {
                if (uMode == 0) return s;
                if (uMode == 1) return b * s;
                if (uMode == 2) return b + s - b * s;
                if (uMode == 3) return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(0.5, b));
                if (uMode == 4) return softLight(b, s);
                if (uMode == 5) return mix(2.0 * b * s, 1.0 - 2.0 * (1.0 - b) * (1.0 - s), step(0.5, s));
                if (uMode == 6) return max(b, s);
                if (uMode == 7) return min(b, s);
                if (uMode == 8) return abs(b - s);
                if (uMode == 9) return b + s - 2.0 * b * s;
                if (uMode == 10) {
                    vec3 hb = rgb2hsv(b);
                    vec3 hs = rgb2hsv(s);
                    return hsv2rgb(vec3(hs.x, hb.y, hb.z));
                }
                if (uMode == 11) {
                    vec3 hb = rgb2hsv(b);
                    vec3 hs = rgb2hsv(s);
                    return hsv2rgb(vec3(hs.x, hs.y, hb.z));
                }
                return s;
            }

            void main() {
                vec4 base = texture(uBase, vTexCoord);
                vec4 src = texture(uLayer, vTexCoord);
                float ba = clamp(base.a, 0.0, 1.0);
                float sa = clamp(src.a, 0.0, 1.0);
                vec3 b = base.rgb / max(base.a, 0.0001);
                vec3 s = src.rgb / max(src.a, 0.0001);
                vec3 c = blend(clamp(b, 0.0, 1.0), clamp(s, 0.0, 1.0));
                float oa = sa + ba * (1.0 - sa);
                vec3 oc = (1.0 - sa) * base.rgb + sa * (1.0 - ba) * s + sa * ba * c;
                fragColor = vec4(oc, oa);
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
