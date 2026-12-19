package com.mymd.app.render

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.mymd.app.BuildConfig
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.videoTrack
import com.mymd.app.ui.editor.TimelineMap
import java.io.File
import java.util.ArrayDeque
import java.util.Locale

/**
 * The editor preview's GL backend (issue #12a).
 *
 * A [SurfaceView] whose picture is drawn by [GlCompositor] at display refresh,
 * instead of ExoPlayer. Every visible video track (up to
 * [RenderTimeline.MAX_VIDEO_DECODERS]) gets one [TrackDecoder] feeding an OES
 * texture; their current frames are turned into [GlLayer]s by
 * [RenderTimeline.layersAt], so preview geometry is the same math the export
 * uses. Text and sticker overlays stay Compose above this view.
 *
 * The view is display-driven and owns no clock: the caller pushes
 * [positionMs] and [playing] from [com.mymd.app.ui.editor.TimelinePlayback],
 * which remains the single source of truth. Audio is unaffected — the
 * caller's hidden player keeps playing; this view only reports drift through
 * [audioPositionMs] and calls [onAudioReseek] when [AudioDriftGuard] trips.
 *
 * Decoders are created when a track first appears and released when it is no
 * longer visible, its source changes, the preview has been paused and idle for
 * 30 s, or the process reports memory pressure (issue #22). If every decoder
 * track fails to open, [onFallback] fires once and the caller swaps back to the
 * ExoPlayer preview.
 *
 * Long or high-resolution sources are previewed through a 540p proxy from
 * [ProxyStore] when one exists; the exporter never sees a proxy.
 */
class GlPreviewView(context: Context) : SurfaceView(context), SurfaceHolder.Callback,
    ComponentCallbacks2 {

    /** Called once per second while playing with the measured frame rate. */
    var onFps: ((Int) -> Unit)? = null

    /**
     * The letterboxed picture inside the surface, in surface pixels (issue
     * #49), whenever it changes. The Compose overlay layer maps the same
     * normalised coordinates through this rect, so the selection handles wrap
     * the rendered pixels.
     */
    var onGeometry: ((GlGeometry) -> Unit)? = null

    /** Latest published picture rect; read once the surface exists. */
    fun currentPictureRect(): PictureViewport =
        compositor?.currentPictureRect() ?: PictureViewport.EMPTY

    /** Called with the running count of missed display callbacks while playing. */
    var onDroppedFrames: ((Long) -> Unit)? = null

    /** Called once per session when playback stays below [MIN_SMOOTH_FPS]. */
    var onSlowFrameRate: (() -> Unit)? = null

    /** Called when no decoder track can open; the caller shows the fallback. */
    var onFallback: (() -> Unit)? = null

    /**
     * Returns the hidden audio player's position inside the current clip, or
     * null when it is not playing (paused, buffering, or no audio).
     */
    var audioPositionMs: (() -> Long?)? = null

    /** Re-seek the hidden audio player to this clip-relative position. */
    var onAudioReseek: ((Long) -> Unit)? = null

    /** The project being previewed; changing it rebuilds per-track maps. */
    var project: Project? = null
        set(value) {
            if (field === value) return
            field = value
            projectSetNs = System.nanoTime()
            if (value?.id != lastLoggedProjectId) {
                lastLoggedProjectId = value?.id
                if (BuildConfig.DEBUG) Log.i("PerfBench", "preview_project_set id=${value?.id}")
            }
            maps.clear()
            if (value != null) {
                compositor?.setContentSize(value.width, value.height)
            }
            requestFrame()
        }

    /**
     * Decodes an imported LUT by content hash for the effect passes (issue
     * #84). Set by the editor because the view has no cache/context wiring of
     * its own; null disables LUT passes (they fall back to identity).
     */
    var lutLoader: ((String) -> com.mymd.app.model.LutCube?)? = null

    /** Hashes already handed to the compositor; avoids re-reading the file. */
    private val uploadedLuts = HashSet<String>()

    /** `代理预览` auto mode: prefer a generated 540p proxy when one exists. */
    var proxyEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            // The next frame re-resolves every slot through the new policy.
            requestFrame()
        }

    /**
     * Preview-only pinch zoom (issue #69), 1 = fit. Applies to the rendered
     * picture and to the overlay geometry together; export is untouched.
     */
    var previewZoom: Float = 1f
        set(value) {
            val next = value.takeIf { it.isFinite() }?.coerceIn(1f, PREVIEW_MAX_ZOOM) ?: 1f
            if (field == next) return
            field = next
            compositor?.setPreviewTransform(field, previewPanX, previewPanY)
            requestFrame()
        }

    /** Pan in viewport fractions; clamped by the compositor. */
    var previewPanX: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            compositor?.setPreviewTransform(previewZoom, field, previewPanY)
            requestFrame()
        }

    var previewPanY: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            compositor?.setPreviewTransform(previewZoom, previewPanX, field)
            requestFrame()
        }

    /** Pushes the current preview transform into a fresh compositor. */
    private fun applyPreviewTransform() {
        compositor?.setPreviewTransform(previewZoom, previewPanX, previewPanY)
    }

    /**
     * Shared per-project proxy cache (issue #109). The editor owns it so the
     * same state drives clip badges and cancellation; null disables proxies.
     */
    var proxyStore: ProxyStore? = null
        set(value) {
            if (field === value) return
            field = value
            requestFrame()
        }

    /** `projects/<id>`; a `proxy/` cache is kept inside it. Null disables proxies. */
    var proxyProjectDir: File? = null
        set(value) {
            if (field == value) return
            field = value
            if (proxyStore == null) proxyStore = value?.let { ProxyStore(it) }
            requestFrame()
        }

    /** Reports whether any visible slot is currently decoding a proxy. */
    var onUsingProxy: ((Boolean) -> Unit)? = null

    /** Wall time when the current project was handed to this view. */
    private var projectSetNs: Long = 0L
    private var lastLoggedProjectId: String? = null
    private val failedProxies = HashSet<String>()
    /** Sources whose proxy request was already logged once. */
    private val proxyRequested = HashSet<String>()
    private var usingProxy = false

    /** Whether the current project is long enough to force 540p proxies. */
    private val longProject: Boolean
        get() = ProxyPolicy.needsProxyForProject(project?.effectiveDurationMs() ?: 0L)

    /** Timeline playhead in milliseconds. */
    var positionMs: Long = 0L
        set(value) {
            if (field == value) return
            field = value
            // While playing, the display loop redraws anyway; a forced extra
            // frame here would just double the decodes.
            if (!playing) requestFrame()
        }

    var playing: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                framesInWindow = 0
                fpsWindowStartNs = 0L
                fpsWindows = 0
                fpsHistory.clear()
                lastVsyncNs = 0L
            } else {
                // A new play session measures its own misses.
                droppedFrames = 0L
                lastVsyncNs = 0L
            }
            requestFrame()
        }

    private class Slot(
        val trackId: String,
        var map: TimelineMap,
        var track: Track,
        /** File handed to the decoder: the proxy when one is in use. */
        val sourcePath: String,
        /** Original source; export and proxy fallback use this. */
        val originalPath: String,
        val decoder: TrackDecoder,
        val external: GlCompositor.ExternalTexture,
        /** Clip this slot is locked to during a transition; null = track slice. */
        var clipId: String? = null,
    )

    private var compositor: GlCompositor? = null
    private val slots = LinkedHashMap<String, Slot>()
    private val maps = HashMap<String, TimelineMap>()
    private var mapProject: Project? = null

    /** Clip key -> decoder for the outgoing/incoming sides of transitions. */
    private val clipSlots = LinkedHashMap<String, Slot>()

    private var blackTextureId = 0

    /** Last geometry handed to [onGeometry], to dedupe callbacks. */
    private var lastGeometry: GlGeometry = GlGeometry.EMPTY

    /** Source keys (`trackId|path`) whose codec could not be opened. */
    private val unavailable = HashSet<String>()
    private var fallbackTriggered = false

    private var animating = false
    private var forceDraw = true
    private var lastRenderedPositionMs = Long.MIN_VALUE
    private var settleUntilNs = 0L

    /** Last user/clock activity while paused; drives the idle codec release. */
    private var lastActivityNs = System.nanoTime()
    /** Set after an idle/memory release; interaction clears it and redraws. */
    private var pipelineReleased = false
    /** High-water mark for the texture-slot log (debug builds). */
    private var peakSlots = 0
    private var callbacksRegistered = false

    /** Pump window after opening per-clip transition decoders (issue #16). */
    private var clipSettleUntilNs = 0L

    private val driftGuard = AudioDriftGuard()
    private var lastDriftCheckNs = 0L

    private var framesInWindow = 0
    private var fpsWindowStartNs = 0L
    /** Frames coalesced because the playhead advanced more than one project frame. */
    private var coalescedFrames = 0L
    /** Missed display callbacks while playing (issue #22 measurement). */
    private var droppedFrames = 0L
    private var lastVsyncNs = 0L
    private val vsyncNanos: Long = run {
        val hz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.display?.refreshRate?.takeIf { it > 1f } ?: 60f
        } else {
            60f
        }
        (1_000_000_000L / hz).toLong().coerceAtLeast(1L)
    }
    /** 掉帧提示 is once per editor session (SPEC §12). */
    private var slowHintSent = false
    private var fpsWindows = 0
    private val fpsHistory = ArrayDeque<Int>()

    private val texMatrix = FloatArray(16)
    private val frameCallback = Choreographer.FrameCallback { doFrame(it) }

    init {
        holder.addCallback(this)
        holder.setFormat(PixelFormat.RGBA_8888)
        setZOrderOnTop(false)
        // No view background: SurfaceView punches its own hole in the window,
        // and an opaque View background drawn by the window would cover it.
    }

    // ---- surface lifecycle ---------------------------------------------------

    override fun surfaceCreated(holder: SurfaceHolder) {
        // Direct mode (issue #85): the Choreographer callback below draws and
        // swaps straight into this surface, without the compositor's handler
        // thread and latch round-trip. If the surface is not usable the frame
        // is skipped exactly like the queued path skipped it when EGL could
        // not be created; the next display tick retries.
        val compositor = GlCompositor(holder.surface, direct = true)
        this.compositor = compositor
        compositor.setGeometryListener(::deliverGeometry)
        project?.let { compositor.setContentSize(it.width, it.height) }
        applyPreviewTransform()
        resize(holder)
        fallbackTriggered = false
        forceDraw = true
        lastRenderedPositionMs = Long.MIN_VALUE
        if (BuildConfig.DEBUG) Log.i("PerfBench", "preview_surface_ready after=${afterMs()}ms")
        if (!animating) {
            animating = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        resize(holder)
        forceDraw = true
        if (!animating) {
            animating = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopLoop()
        releasePipeline()
        compositor?.stop()
        compositor = null
        uploadedLuts.clear()
        RenderArbiter.setPreviewOpenSlots(0)
        lastRenderedPositionMs = Long.MIN_VALUE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!callbacksRegistered) {
            context.applicationContext.registerComponentCallbacks(this)
            callbacksRegistered = true
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        releasePipeline()
        compositor?.stop()
        compositor = null
        uploadedLuts.clear()
        RenderArbiter.setPreviewOpenSlots(0)
        if (callbacksRegistered) {
            context.applicationContext.unregisterComponentCallbacks(this)
            callbacksRegistered = false
        }
        super.onDetachedFromWindow()
    }

    /**
     * Memory pressure: drop every codec and texture now (issue #22). The next
     * interaction rebuilds the pipeline from scratch.
     */
    override fun onTrimMemory(level: Int) {
        if (!RenderResourcePolicy.shouldReleaseOnTrimMemory(level)) return
        Log.i(TAG, "trim memory $level: releasing ${slots.size + clipSlots.size} decoders")
        releasePipeline()
        pipelineReleased = true
        lastRenderedPositionMs = Long.MIN_VALUE
    }

    override fun onLowMemory() {
        onTrimMemory(RenderResourcePolicy.TRIM_MEMORY_RUNNING_CRITICAL)
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    private fun stopLoop() {
        animating = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun afterMs(): Long =
        if (projectSetNs > 0L) (System.nanoTime() - projectSetNs) / 1_000_000L else -1L

    private fun resize(holder: SurfaceHolder) {
        val compositor = compositor ?: return
        val frame = holder.surfaceFrame
        val width = if (frame.width() > 0) frame.width() else this.width
        val height = if (frame.height() > 0) frame.height() else this.height
        project?.let { compositor.setContentSize(it.width, it.height) }
        compositor.start(width, height)
    }

    private fun requestFrame() {
        forceDraw = true
        pipelineReleased = false
        lastActivityNs = System.nanoTime()
    }

    /**
     * Runs on the GL thread when the viewport or content size changes; hops to
     * the main thread so Compose can read the new geometry (issue #49).
     */
    private fun deliverGeometry(geometry: GlGeometry) {
        post {
            if (geometry == lastGeometry) return@post
            lastGeometry = geometry
            onGeometry?.invoke(geometry)
        }
    }

    // ---- frame loop ----------------------------------------------------------

    private fun doFrame(frameTimeNanos: Long) {
        if (!animating) return
        if (playing) countDisplayTicks(frameTimeNanos)
        val compositor = compositor
        val project = project
        // While a GL export owns the decoder budget the preview must not hold
        // any codecs of its own (issue #12c): release them and keep drawing
        // the last picture until the export finishes.
        val exportOwnsDecoders = !RenderArbiter.previewMayOpenDecoders()
        if (exportOwnsDecoders && (slots.isNotEmpty() || clipSlots.isNotEmpty())) {
            Log.i(TAG, "export owns decoders: releasing ${slots.size + clipSlots.size}")
            releasePipeline()
            // Force the first frame after the handover back to the preview to
            // rebuild its decoders at the current playhead.
            lastRenderedPositionMs = Long.MIN_VALUE
        }
        RenderArbiter.setPreviewOpenSlots(slots.size + clipSlots.size)
        // A paused preview that has not moved for 30 s gives its codecs back
        // (issue #22); any new position/play wakes it through requestFrame().
        if (playing) {
            lastActivityNs = frameTimeNanos
        } else if (!pipelineReleased && !exportOwnsDecoders &&
            RenderResourcePolicy.shouldReleaseOnIdle(
                paused = true,
                idleMs = (frameTimeNanos - lastActivityNs) / 1_000_000L,
            ) && (slots.isNotEmpty() || clipSlots.isNotEmpty())
        ) {
            Log.i(TAG, "preview idle 30s: releasing ${slots.size + clipSlots.size} decoders")
            releasePipeline()
            pipelineReleased = true
            lastRenderedPositionMs = Long.MIN_VALUE
        }
        if (compositor != null && project != null && !fallbackTriggered && !exportOwnsDecoders &&
            !pipelineReleased
        ) {
            // A seek needs several draws to pump the codec from its sync point
            // even while paused; a freshly opened per-clip transition decoder
            // needs the same treatment (issue #16).
            val pumping = frameTimeNanos < clipSettleUntilNs ||
                slots.values.any { it.decoder.seekPending } ||
                clipSlots.values.any { it.decoder.seekPending }
            val settling = frameTimeNanos < settleUntilNs &&
                slots.values.any { it.decoder.seekPending }
            // While playing the clock moves in display-independent steps (the
            // editor ticks it every ~33 ms), so a redraw at every 60 Hz vsync
            // would decode each source frame twice and double the main-thread
            // GL queue without changing the picture (issue #22b). Redraw only
            // when the playhead actually moved, the pipeline needs pumping or
            // something forced it.
            if (forceDraw || positionMs != lastRenderedPositionMs || settling || pumping) {
                renderFrame(compositor, project, frameTimeNanos)
            }
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun renderFrame(compositor: GlCompositor, project: Project, nowNs: Long) {
        if (fallbackTriggered) return
        val firstRender = lastRenderedPositionMs == Long.MIN_VALUE
        val renderStarted = System.nanoTime()
        if (project !== mapProject) {
            maps.clear()
            mapProject = project
        }
        syncSlots(compositor, project)
        val syncDone = System.nanoTime()
        if (fallbackTriggered) return

        val ms = positionMs.coerceAtLeast(0L)
        val previous = lastRenderedPositionMs
        val first = previous == Long.MIN_VALUE
        val scrubbing = !playing && ms != previous
        val backwards = previous != Long.MIN_VALUE && ms < previous - SEEK_BACKWARD_MS
        val forwards = previous != Long.MIN_VALUE && ms > previous + SEEK_FORWARD_JUMP_MS
        // Only the newest position is drawn (issue #85). While playing, a step
        // larger than one project frame means the renderer is more than a frame
        // behind and the in-between pictures were coalesced away; count them
        // for the debug log rather than queueing stale frames.
        if (playing && !first) {
            val projectFrameMs = (1_000L / project.fps.coerceAtLeast(1)).coerceAtLeast(1L)
            val steps = (ms - previous) / projectFrameMs
            if (steps > 1L) coalescedFrames += steps - 1L
        }
        if (!first && (scrubbing || backwards || forwards)) {
            // The clock is authoritative: flush every decoder to the clip's
            // source position rather than decoding through a long jump. The
            // first frame is positioned by [TrackDecoder.prepare], so it never
            // pays for flush-right-after-start. During a transition every
            // per-clip decoder needs the seek too.
            clipsNeedingTransition(project, ms).forEach { (clip, _) ->
                val source = RenderTimeline.sourceForClipAt(clip, ms)
                clipSlots[keyOfClip(clip)]?.decoder?.seek(source)
            }
            slots.values.forEach { slot ->
                val slice = RenderTimeline.sliceAt(slot.track, slot.map, ms)
                if (slice != null) slot.decoder.seek(slice.sourceMs)
            }
            settleUntilNs = nowNs + SETTLE_NANOS
            driftGuard.reset()
        }

        val textures = HashMap<String, Int>(slots.size)
        val sourceSizes = HashMap<String, RenderTimeline.SourceSize>(slots.size)
        val texMatrices = HashMap<String, FloatArray>(slots.size)
        val clipTextures = HashMap<String, RenderTimeline.ClipTexture>()
        val failedTracks = ArrayList<String>(0)
        slots.values.toList().forEach { slot ->
            val slice = RenderTimeline.sliceAt(slot.track, slot.map, ms) ?: return@forEach
            val decoder = slot.decoder
            decoder.renderFrameAt(slice.sourceMs)
            if (decoder.failed) {
                failedTracks += slot.trackId
                return@forEach
            }
            val width = decoder.width
            val height = decoder.height
            if (width <= 0 || height <= 0) return@forEach
            // Rotation metadata only swaps the displayed axes here; the
            // picture itself is the decoder's output (as in the #9 harness).
            val sideways = decoder.rotationDegrees % 180 != 0
            val gotMatrix = runCatching {
                slot.external.surfaceTexture.getTransformMatrix(texMatrix)
            }.isSuccess
            textures[slot.trackId] = decoder.textureId
            sourceSizes[slot.trackId] = RenderTimeline.SourceSize(
                width = if (sideways) height else width,
                height = if (sideways) width else height,
            )
            if (gotMatrix) texMatrices[slot.trackId] = texMatrix.copyOf()
        }
        val slotsDone = System.nanoTime()
        failedTracks.forEach { trackId ->
            val slot = slots[trackId] ?: return@forEach
            Log.w(TAG, "decoder failed at runtime for ${File(slot.sourcePath).name}: " +
                "${slot.decoder.failureReason}")
            unavailable += keyOf(slot.trackId, slot.sourcePath)
            releaseSlot(trackId)
        }
        if (failedTracks.isNotEmpty()) evaluateFallback(project)

        // Transition windows decode both neighbours outside the normal slot
        // map, so one track can show two pictures at once (issue #16).
        val transitionClips = clipsNeedingTransition(project, ms)
        syncClipSlots(compositor, transitionClips)
        enforceSlotBudget()
        transitionClips.forEach { (clip, startMs) ->
            val slot = clipSlots[keyOfClip(clip)] ?: return@forEach
            val source = RenderTimeline.sourceForClipAt(clip, ms, startMs)
            slot.decoder.renderFrameAt(source)
            if (slot.decoder.failed) return@forEach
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
        // Drop per-clip decoders whose window has passed.
        val desiredClipKeys = transitionClips.mapTo(HashSet()) { keyOfClip(it.first) }
        clipSlots.keys.toList().filter { it !in desiredClipKeys }.forEach { releaseClipSlot(it) }

        // Empty layers clear to black; gaps therefore show black under the
        // Compose timecode overlay. Geometry comes from the shared RenderPlan
        // (issue #73): the preview only binds textures to its draw ops.
        val sizes = HashMap<String, SizePx>(sourceSizes.size)
        sourceSizes.forEach { (key, size) ->
            sizes[key] = SizePx(size.width, size.height)
        }
        clipTextures.forEach { (clipId, texture) ->
            texture.size?.let {
                sizes[RenderPlanBuilder.clipSourceKey(clipId)] = SizePx(it.width, it.height)
            }
        }
        val planStarted = System.nanoTime()
        val plan = RenderPlanBuilder.from(
            project = project,
            atMs = ms,
            sourceSizes = sizes,
            availableSources = textures.keys + clipTextures.keys,
        )
        val planDone = System.nanoTime()
        val bindings = HashMap<String, DrawTexture>(sizes.size + 1)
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
        // The compositor binds the plan's ops itself; it never recomputes
        // geometry (issue #73).
        bindings[RenderPlanBuilder.BLACK_SOURCE] = DrawTexture(ensureBlackTexture(compositor))
        uploadPlanLuts(compositor, plan.effects)
        val drawStarted = System.nanoTime()
        compositor.drawOps(
            ops = plan.composeAt(ms).filter { it.needsTexture },
            frameWidth = project.width,
            frameHeight = project.height,
            textures = bindings,
            timeMs = ms,
            effects = plan.effects,
        )
        val drawDone = System.nanoTime()
        lastRenderedPositionMs = ms
        forceDraw = false
        if (firstRender && BuildConfig.DEBUG) {
            Log.i(
                "PerfBench",
                String.format(
                    java.util.Locale.US,
                    "preview_render_ms=%.1f sync_ms=%.1f slot_ms=%.1f plan_ms=%.1f gl_ms=%.1f slots=%d",
                    (System.nanoTime() - renderStarted) / 1_000_000.0,
                    (syncDone - renderStarted) / 1_000_000.0,
                    (slotsDone - syncDone) / 1_000_000.0,
                    (planDone - planStarted) / 1_000_000.0,
                    (drawDone - drawStarted) / 1_000_000.0,
                    slots.size + clipSlots.size,
                ),
            )
        }
        if (first && BuildConfig.DEBUG) {
            val afterMs = if (projectSetNs > 0L) {
                (System.nanoTime() - projectSetNs) / 1_000_000L
            } else {
                -1L
            }
            Log.i(
                TAG,
                "first frame at ${nowNs / 1_000_000L}ms, timeline=$ms, after=${afterMs}ms",
            )
        }
        if (playing) countFrame(nowNs)
        checkAudioDrift(nowNs, project)
    }

    /**
     * Uploads the 3D LUT textures the frame's effect passes will sample
     * (issue #84). [GlPreviewView.lutLoader] decodes the cached `.cube`; a
     * missing file logs once and the compositor substitutes an identity cube.
     */
    private fun uploadPlanLuts(compositor: GlCompositor, effects: List<com.mymd.app.model.EffectSpec>) {
        val loader = lutLoader ?: return
        effects.filter { it.isLut }.forEach { effect ->
            val hash = effect.lutHash ?: return@forEach
            if (hash in uploadedLuts) return@forEach
            val cube = loader(hash) ?: return@forEach
            uploadedLuts += hash
            compositor.prepareLut(cube)
        }
    }

    // ---- decoders ------------------------------------------------------------

    /**
     * Clips whose transition windows include [ms], both sides, with the
     * effective start each is played against (issue #16). These are decoded by
     * [clipSlots] on top of the per-track decoders, so a single track can show
     * two pictures while a transition runs.
     */
    private fun clipsNeedingTransition(project: Project, ms: Long): List<Pair<Clip, Long>> =
        RenderTimeline.transitionClipsAt(project, ms)

    private fun keyOfClip(clip: Clip): String = "clip|${clip.id}"

    /**
     * Opens a decoder per clip of an active transition and releases the ones
     * whose window has passed. Each slot owns its own OES texture so the
     * ordinary per-track slot is untouched.
     */
    private fun syncClipSlots(
        compositor: GlCompositor,
        clips: List<Pair<Clip, Long>>,
    ) {
        if (!RenderArbiter.previewMayOpenDecoders()) return
        clips.forEach { (clip, startMs) ->
            val key = keyOfClip(clip)
            val original = clip.sourcePath
            val source = previewSource(original, clip.sourceDurationMs)
            val existing = clipSlots[key]
            if (existing != null && existing.sourcePath == source) {
                return@forEach
            }
            if (existing != null) releaseClipSlot(key)
            if (source.isBlank() || isImagePath(source)) return@forEach
            if (keyOf(key, source) in unavailable) return@forEach
            val external = compositor.createExternalTexture() ?: return@forEach
            val decoder = TrackDecoder(File(source), external.surfaceTexture, external.handle)
            decoder.prepare(RenderTimeline.sourceForClipAt(clip, positionMs, startMs))
            if (decoder.failed) {
                Log.w(TAG, "transition decoder failed for ${File(source).name}")
                runCatching { decoder.release() }
                compositor.releaseExternalTexture(external.handle)
                markSourceUnavailable(key, original, source)
                return@forEach
            }
            clipSlots[key] = Slot(
                trackId = key,
                map = RenderTimeline.mapOf(Track(id = key, kind = TrackKind.VIDEO, clips = listOf(clip))),
                track = Track(id = key, kind = TrackKind.VIDEO, clips = listOf(clip)),
                sourcePath = source,
                originalPath = original,
                decoder = decoder,
                external = external,
                clipId = clip.id,
            )
            // Keep the display loop running even while paused until the new
            // decoder has produced its first frame.
            clipSettleUntilNs = System.nanoTime() + SETTLE_NANOS
        }
        reportProxyState()
    }

    private fun releaseClipSlot(key: String) {
        val slot = clipSlots.remove(key) ?: return
        runCatching { slot.decoder.release() }
        compositor?.releaseExternalTexture(slot.external.handle)
        reportProxyState()
    }

    /** Opaque black 1×1 texture for the fade-through-black midpoint. */
    private fun ensureBlackTexture(compositor: GlCompositor): Int {
        if (blackTextureId > 0) return blackTextureId
        val bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLACK)
        blackTextureId = compositor.upload(bitmap)
        if (blackTextureId <= 0) bitmap.recycle()
        return blackTextureId
    }

    private fun syncSlots(compositor: GlCompositor, project: Project) {
        if (!RenderArbiter.previewMayOpenDecoders()) return
        val desired = RenderTimeline.decoderTracks(project)
        val desiredIds = desired.mapTo(HashSet()) { it.id }
        slots.keys.toList().filter { it !in desiredIds }.forEach { releaseSlot(it) }

        desired.forEach { track ->
            val map = mapFor(track)
            val original = sourceFor(track, map)
            if (original == null) {
                releaseSlot(track.id)
                return@forEach
            }
            val duration = track.clips
                .firstOrNull { it.sourcePath == original }
                ?.sourceDurationMs ?: 0L
            val source = previewSource(original, duration)
            val existing = slots[track.id]
            if (existing != null && existing.sourcePath == source) {
                // Edits change clip timing and transforms, not the open codec.
                existing.track = track
                existing.map = map
                return@forEach
            }
            if (existing != null) releaseSlot(track.id)
            val key = keyOf(track.id, source)
            if (key in unavailable) return@forEach
            val external = compositor.createExternalTexture() ?: return@forEach
            val decoder = TrackDecoder(File(source), external.surfaceTexture, external.handle)
            val startMs = RenderTimeline.sliceAt(track, map, positionMs)?.sourceMs
                ?: track.clips.firstOrNull { it.sourcePath == original }?.inMs
                ?: 0L
            decoder.prepare(startMs)
            if (decoder.failed) {
                Log.w(
                    TAG,
                    "decoder could not open ${File(source).name}: ${decoder.failureReason}",
                )
                markSourceUnavailable(key, original, source)
                runCatching { decoder.release() }
                compositor.releaseExternalTexture(external.handle)
                return@forEach
            }
            slots[track.id] = Slot(track.id, map, track, source, original, decoder, external)
        }
        reportProxyState()
        evaluateFallback(project)
    }

    /**
     * Resolves a source to its proxy when `代理预览` is auto and a proxy exists.
     * The original is used until the background generation finishes; that
     * callback forces one more frame so this slot re-opens on the proxy.
     */
    private fun previewSource(original: String, durationMs: Long): String {
        val store = proxyStore ?: return original
        if (!proxyEnabled || !RenderArbiter.previewMayOpenDecoders()) return original
        val proxy = store.existing(original)
        if (proxy == null) {
            // A long project previews through 540p proxies even when each
            // source is short (issue #22b); export still uses the original.
            if (!proxyRequested.contains(original)) {
                proxyRequested += original
                Log.i(TAG, "proxy requested for ${File(original).name} (long=$longProject)")
            }
            store.request(original, durationMs, force = longProject) { requestFrame() }
            return original
        }
        return if (proxy.absolutePath in failedProxies) original else proxy.absolutePath
    }

    /** A proxy that cannot decode falls back to the original source. */
    private fun markSourceUnavailable(key: String, original: String, source: String) {
        if (source != original) {
            failedProxies += source
            proxyStore?.invalidate(original)
        } else {
            unavailable += key
        }
    }

    private fun reportProxyState() {
        val active = slots.values.any { it.sourcePath != it.originalPath } ||
            clipSlots.values.any { it.sourcePath != it.originalPath }
        if (active != usingProxy) {
            usingProxy = active
            onUsingProxy?.invoke(active)
        }
    }

    /** Keeps external texture slots inside the 8-slot budget (issue #22). */
    private fun enforceSlotBudget() {
        val open = slots.size + clipSlots.size
        if (open > peakSlots) {
            peakSlots = open
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "texture slots peak=$open (max ${RenderResourcePolicy.MAX_TEXTURE_SLOTS})")
            }
        }
        var excess = RenderResourcePolicy.excessSlots(open)
        while (excess > 0 && clipSlots.isNotEmpty()) {
            // Clip (transition) slots are the newest; drop the oldest first.
            releaseClipSlot(clipSlots.keys.first())
            excess--
        }
    }

    /** The file a decoder should hold for [track] right now, or null. */
    private fun sourceFor(track: Track, map: TimelineMap): String? {
        val slice = RenderTimeline.sliceAt(track, map, positionMs)
        val current = slice?.clip?.sourcePath
        if (current != null && current.isNotBlank()) {
            return if (isImagePath(current)) null else current
        }
        // In a gap the decoder stays on the file the playhead is about to need,
        // so entering the clip does not pay for a fresh codec.
        val next = map.clips.firstOrNull { it.startMs > positionMs }?.clip?.sourcePath
        if (next != null && next.isNotBlank() && !isImagePath(next)) return next
        return track.clips
            .firstOrNull { it.sourcePath.isNotBlank() && !isImagePath(it.sourcePath) }
            ?.sourcePath
    }

    private fun mapFor(track: Track): TimelineMap =
        maps.getOrPut(track.id) { RenderTimeline.mapOf(track) }

    private fun releaseSlot(trackId: String) {
        val slot = slots.remove(trackId) ?: return
        runCatching { slot.decoder.release() }
        compositor?.releaseExternalTexture(slot.external.handle)
        reportProxyState()
    }

    private fun releasePipeline() {
        val compositor = compositor
        slots.values.forEach { slot ->
            runCatching { slot.decoder.release() }
            compositor?.releaseExternalTexture(slot.external.handle)
        }
        slots.clear()
        clipSlots.values.forEach { slot ->
            runCatching { slot.decoder.release() }
            compositor?.releaseExternalTexture(slot.external.handle)
        }
        clipSlots.clear()
        blackTextureId = 0
        RenderArbiter.setPreviewOpenSlots(0)
        reportProxyState()
    }

    /**
     * Falls back to the ExoPlayer preview when every decoder track is
     * unsupported, so a black preview is never left on screen.
     */
    private fun evaluateFallback(project: Project) {
        if (fallbackTriggered) return
        val desired = RenderTimeline.decoderTracks(project)
        if (desired.isEmpty()) return
        val failed = desired.count { track ->
            val source = sourceFor(track, mapFor(track)) ?: return@count false
            keyOf(track.id, source) in unavailable
        }
        if (DecoderFallback.shouldFallBack(failed, desired.size)) {
            fallbackTriggered = true
            Log.w(TAG, "preview fallback: $failed of ${desired.size} decoders unavailable")
            releasePipeline()
            onFallback?.invoke()
        }
    }

    // ---- audio / stats -------------------------------------------------------

    /**
     * The hidden audio player follows the same clock. Measuring its position
     * against the clip's expected source position and re-seeking after two
     * consecutive >120 ms drifts keeps picture and sound together during long
     * playback without thrashing on every late frame.
     */
    private fun checkAudioDrift(nowNs: Long, project: Project) {
        if (!playing) {
            driftGuard.reset()
            return
        }
        if (nowNs - lastDriftCheckNs < DRIFT_CHECK_INTERVAL_NS) return
        lastDriftCheckNs = nowNs
        val audioPosition = audioPositionMs?.invoke()
        if (audioPosition == null) {
            driftGuard.reset()
            return
        }
        val track = project.videoTrack()
        if (track == null || !track.visible) {
            driftGuard.reset()
            return
        }
        val map = mapFor(track)
        val placed = map.clipAt(positionMs)
        if (placed == null) {
            driftGuard.reset()
            return
        }
        val expected = (map.toSource(placed, positionMs) - placed.clip.inMs).coerceAtLeast(0L)
        if (driftGuard.observe(audioPosition - expected)) {
            onAudioReseek?.invoke(expected)
            // Let the player settle into the seek before measuring again.
            lastDriftCheckNs = nowNs + RESEEK_GRACE_NS
        }
    }

    /** Counts display callbacks the main thread missed between two frames. */
    private fun countDisplayTicks(frameTimeNanos: Long) {
        val previous = lastVsyncNs
        lastVsyncNs = frameTimeNanos
        if (previous == 0L) return
        val delta = frameTimeNanos - previous
        if (delta <= 0L) return
        val ticks = (delta + vsyncNanos / 2L) / vsyncNanos
        if (ticks > 1L) {
            droppedFrames += ticks - 1L
            onDroppedFrames?.invoke(droppedFrames)
        }
    }

    private fun countFrame(nowNs: Long) {
        if (fpsWindowStartNs == 0L) fpsWindowStartNs = nowNs
        framesInWindow++
        val elapsed = nowNs - fpsWindowStartNs
        if (elapsed < 1_000_000_000L) return
        val fps = (framesInWindow * 1_000_000_000L / elapsed).toInt()
        framesInWindow = 0
        fpsWindowStartNs = nowNs
        onFps?.invoke(fps)
        onDroppedFrames?.invoke(droppedFrames)
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "preview fps=$fps dropped=$droppedFrames coalesced=$coalescedFrames")
        }
        fpsHistory.addLast(fps)
        while (fpsHistory.size > FPS_WINDOW_S) fpsHistory.removeFirst()
        if (fpsHistory.size == FPS_WINDOW_S) {
            val average = fpsHistory.average()
            val expected = project?.fps?.coerceAtLeast(1) ?: 30
            // 掉帧 > 20% (SPEC §12) rather than a fixed floor, so a 60 fps
            // project is not slowed to 24 fps before the hint appears. The
            // first windows after play starts are warm-up (seek + codec ramp).
            fpsWindows++
            val degraded = fpsWindows > WARMUP_WINDOWS && average < expected * 0.8
            if (degraded && !slowHintSent) {
                slowHintSent = true
                onSlowFrameRate?.invoke()
                Log.w(
                    TAG,
                    "preview fps low: ${String.format(Locale.US, "%.1f", average)} avg over " +
                        "${FPS_WINDOW_S}s (${fpsHistory.joinToString("/")})",
                )
            }
        }
    }

    private fun keyOf(trackId: String, sourcePath: String): String = "$trackId|$sourcePath"

    private fun isImagePath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private companion object {
        const val TAG = "GlPreviewView"

        /** A paused scrub this far from the last frame needs an explicit seek. */
        const val SEEK_BACKWARD_MS = 40L

        /** Forward jumps longer than this are seeked, not decoded through. */
        const val SEEK_FORWARD_JUMP_MS = 1_500L

        /** Extra frames pumped after a seek so the codec catches up. */
        const val SETTLE_NANOS = 2_000_000_000L

        const val DRIFT_CHECK_INTERVAL_NS = 250_000_000L
        const val RESEEK_GRACE_NS = 600_000_000L

        const val MIN_SMOOTH_FPS = 20.0
        const val FPS_WINDOW_S = 3

        /** Warm-up windows ignored after play starts before judging 掉帧. */
        const val WARMUP_WINDOWS = 2

        val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    }
}
