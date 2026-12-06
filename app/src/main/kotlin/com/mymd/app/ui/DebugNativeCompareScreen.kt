package com.mymd.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.media.ImageReader
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.mymd.app.model.BlendMode
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.MaskShape
import com.mymd.app.model.MaskSpec
import com.mymd.app.render.CropRect
import com.mymd.app.render.DrawOp
import com.mymd.app.render.DrawTexture
import com.mymd.app.render.GlCompositor
import com.mymd.app.render.Layer
import com.mymd.app.render.LayerKind
import com.mymd.app.render.LayerRect
import com.mymd.app.render.LayerSource
import com.mymd.app.render.LayerTransform
import com.mymd.app.render.NativeCompositor
import com.mymd.app.render.RenderPlan
import com.mymd.app.ui.theme.Palette
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Issue #76 spike: is a native GL compositor worth adopting?
 *
 * This hidden debug screen renders the same RenderPlan twice — once through
 * the Kotlin GlCompositor, once through the throwaway JNI compositor in
 * app/src/main/cpp/ — and reports per-frame times (CPU submit + GPU done) for
 * empty calls, 2-layer and 4-layer frames. It does not touch the production
 * preview or export path.
 *
 * Timing caveat: GlCompositor has no glFinish hook, so its number is
 * submit + eglSwapBuffers; the native number includes glFinish. That biases
 * the comparison in the Kotlin path's favour.
 */

private const val FRAME_W = 1920
private const val FRAME_H = 1080

/** Floats per native op; keep in sync with `kOpStride` in native_compositor.cpp. */
private const val OP_STRIDE = 16

/** Layer presets drawn by both renderers. */
private data class LayerPreset(
    val rect: LayerRect,
    val rotation: Float,
    val alpha: Float,
    val textureIndex: Int,
    val mask: MaskSpec? = null,
)

private fun presets(layerCount: Int, masked: Boolean): List<LayerPreset> = buildList {
    add(
        LayerPreset(
            rect = LayerRect(0f, 0f, FRAME_W.toFloat(), FRAME_H.toFloat()),
            rotation = 0f,
            alpha = 1f,
            textureIndex = 0,
        ),
    )
    add(
        LayerPreset(
            rect = LayerRect.centred(FRAME_W / 2f, FRAME_H / 2f, 1280f, 720f),
            rotation = 12f,
            alpha = 0.82f,
            textureIndex = 1,
        ),
    )
    if (layerCount >= 4) {
        add(
            LayerPreset(
                rect = LayerRect.centred(1340f, 340f, 620f, 413f),
                rotation = -15f,
                alpha = 1f,
                textureIndex = 2,
            ),
        )
        add(
            LayerPreset(
                rect = LayerRect.centred(430f, 800f, 560f, 315f),
                rotation = 6f,
                alpha = 0.85f,
                textureIndex = 3,
                mask = if (masked) MaskSpec(shape = MaskShape.LINEAR, feather = 90f) else null,
            ),
        )
    }
}

private fun buildPlan(presets: List<LayerPreset>): RenderPlan {
    val layers = presets.mapIndexed { index, preset ->
        Layer(
            kind = LayerKind.IMAGE,
            trackIndex = 0,
            z = index,
            startMs = 0L,
            endMs = 10_000L,
            transform = LayerTransform(rect = preset.rect, rotation = preset.rotation),
            opacity = preset.alpha,
            crop = CropRect.FULL,
            adjustments = null as ColorAdjust?,
            mask = preset.mask,
            blend = BlendMode.NORMAL,
            source = LayerSource.Image("debug-$index"),
            clipId = "spike-$index",
            sourceKey = "t$index",
        )
    }
    return RenderPlan(
        projectId = "native-spike",
        width = FRAME_W,
        height = FRAME_H,
        fps = 30,
        durationMs = 10_000L,
        layers = layers,
    )
}

/** One DrawOp as 16 floats, the layout native_compositor.cpp expects. */
private fun encodeOp(op: DrawOp): FloatArray {
    val mask = op.mask
    val maskOn = mask != null && mask.shape != MaskShape.NONE
    return floatArrayOf(
        op.destRect.left, op.destRect.top, op.destRect.right, op.destRect.bottom,
        op.alpha,
        op.rotation,
        MASK_ANGLE_DEG,
        MASK_OFFSET_PX,
        mask?.feather ?: 0f,
        if (maskOn) 1f else 0f,
        op.sourceRect.left, op.sourceRect.top, op.sourceRect.right, op.sourceRect.bottom,
        0f,
        0f,
    )
}

private const val MASK_ANGLE_DEG = 35f

/** Offset so the 35° split crosses the 4th layer, making feather visible. */
private const val MASK_OFFSET_PX = -280f

private class Timing(val p50Us: Double, val p95Us: Double, val meanUs: Double) {
    fun perCall(calls: Int): Timing = Timing(p50Us / calls, p95Us / calls, meanUs / calls)
}

private fun Timing.format(): String = String.format(
    java.util.Locale.US,
    "p50 %.0f µs · p95 %.0f µs · 均值 %.0f µs",
    p50Us,
    p95Us,
    meanUs,
)

private fun Timing.formatNanos(): String = String.format(
    java.util.Locale.US,
    "p50 %.0f ns · p95 %.0f ns · 均值 %.0f ns",
    p50Us * 1000.0,
    p95Us * 1000.0,
    meanUs * 1000.0,
)

private data class BenchResult(
    val emptyJni: Timing,
    val emptyKotlin: Timing,
    val kotlin0: Timing,
    val native0: Timing,
    val kotlin2: Timing,
    val kotlin4: Timing,
    val native2: Timing,
    val native4: Timing,
    val native4Mask: Timing,
    val kotlinImage: Bitmap?,
    val nativeImage: Bitmap?,
    val nativeMaskImage: Bitmap?,
    val iterations: Int,
    val warmup: Int,
)

private fun measure(
    iterations: Int,
    warmup: Int,
    block: () -> Unit,
): Timing {
    repeat(warmup) { block() }
    val samples = LongArray(iterations)
    for (i in samples.indices) {
        val start = System.nanoTime()
        block()
        samples[i] = System.nanoTime() - start
    }
    samples.sort()
    val p50 = samples[((samples.size - 1) * 0.50).toInt()] / 1_000.0
    val p95 = samples[((samples.size - 1) * 0.95).toInt()] / 1_000.0
    val mean = samples.average() / 1_000.0
    return Timing(p50, p95, mean)
}

/**
 * [measure] plus a queue drain outside the timed region: the reader must be
 * emptied or the producer stalls, but that wait is not compositor work.
 */
private fun measureDrained(
    iterations: Int,
    warmup: Int,
    harness: KotlinHarness,
    block: () -> Unit,
): Timing {
    repeat(warmup) {
        block()
        harness.drain()
    }
    val samples = LongArray(iterations)
    for (i in samples.indices) {
        val start = System.nanoTime()
        block()
        samples[i] = System.nanoTime() - start
        harness.drain()
    }
    samples.sort()
    return Timing(
        p50Us = samples[((samples.size - 1) * 0.50).toInt()] / 1_000.0,
        p95Us = samples[((samples.size - 1) * 0.95).toInt()] / 1_000.0,
        meanUs = samples.average() / 1_000.0,
    )
}

/** Kotlin-side round trip to an offscreen ImageReader surface. */
private class KotlinHarness(private val width: Int, private val height: Int) {
    private val reader = ImageReader.newInstance(
        width, height, PixelFormat.RGBA_8888, 2,
    )
    // Issue #85: measure the production preview shape (direct, no handler
    // round-trip) rather than the old queued submit.
    private val compositor = GlCompositor(reader.surface, direct = true)

    init {
        compositor.start(width, height)
        compositor.setContentSize(width, height)
        // Same "submit + GPU done" contract as the native glFinish, so the two
        // frame times are comparable. Debug screen only.
        compositor.setDebugGpuFinishSync(true)
    }

    fun upload(bitmap: Bitmap): Int = compositor.upload(bitmap)

    /** Blocking submit only; the caller drains the reader outside its timer. */
    fun submit(ops: List<DrawOp>, textures: Map<String, DrawTexture>): Boolean =
        compositor.drawOpsSync(ops, width, height, textures, 0L)

    /**
     * A window surface backed by ImageReader stops producing once its queue
     * fills, so each loop takes the frame back out — after the timed region.
     */
    fun drain() {
        acquireImage()?.close()
    }

    /** Draws one frame and returns it, outside every timed region. */
    fun drawAndCapture(
        ops: List<DrawOp>,
        textures: Map<String, DrawTexture>,
        bitmaps: Map<String, Bitmap>,
    ): Bitmap? {
        // A capture-only reader: the timing loop keeps drawing 2- and 4-layer
        // frames through the harness's queue, so a frame still in flight there
        // could otherwise be handed back as this capture (issue #85 made the
        // direct path fast enough that the race showed up reliably). Timed
        // regions below are untouched — this runs after them.
        val captureReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val capture = GlCompositor(captureReader.surface, direct = true)
        return try {
            capture.start(width, height)
            capture.setContentSize(width, height)
            val ids = textures.mapValues { (key, _) -> capture.upload(bitmaps.getValue(key)) }
            if (ids.values.any { it <= 0 }) return null
            val captureTextures = textures.mapValues { (key, tex) ->
                DrawTexture(ids[key]!!, tex.external, tex.texMatrix)
            }
            // The pixels are read back on the CPU, so this is the one place a
            // glFinish is correct (issue #85).
            capture.drawOpsSync(ops, width, height, captureTextures, 0L, readback = true)
            val deadline = System.nanoTime() + 1_000_000_000L
            var image: android.media.Image? = null
            while (System.nanoTime() < deadline && image == null) {
                image = captureReader.acquireLatestImage()
                if (image == null) Thread.sleep(1)
            }
            image?.let { img ->
                try {
                    imageToBitmap(img)
                } finally {
                    img.close()
                }
            }
        } finally {
            capture.stop()
            captureReader.close()
        }
    }


    private fun acquireImage(): android.media.Image? {
        val deadline = System.nanoTime() + 1_000_000_000L
        while (System.nanoTime() < deadline) {
            reader.acquireLatestImage()?.let { return it }
            Thread.sleep(1)
        }
        return null
    }

    fun close() {
        compositor.stop()
        reader.close()
    }

    private fun imageToBitmap(image: android.media.Image): Bitmap {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = image.width
        val h = image.height
        val pixels = IntArray(w * h)
        val row = ByteArray(rowStride)
        for (y in 0 until h) {
            buffer.position(y * rowStride)
            buffer.get(row, 0, rowStride)
            // ImageReader rows are bottom-up, Bitmap rows are top-down.
            val destRow = (h - 1 - y) * w
            for (x in 0 until w) {
                val i = x * pixelStride
                val r = row[i].toInt() and 0xFF
                val g = row[i + 1].toInt() and 0xFF
                val b = row[i + 2].toInt() and 0xFF
                val a = row[i + 3].toInt() and 0xFF
                pixels[destRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}

private fun makeGradientBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(
                Color.rgb(0x1E, 0x6F, 0xE0),
                Color.rgb(0x22, 0xD3, 0xC5),
                Color.rgb(0x0F, 0xA7, 0x9B),
                Color.rgb(0x04, 0x24, 0x1F),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    return bitmap
}

private fun makeCheckerBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val tile = 64
    val light = Paint().apply { color = Color.rgb(0xEC, 0xF4, 0xFF) }
    val dark = Paint().apply { color = Color.rgb(0x07, 0x0B, 0x12) }
    var row = 0
    var y = 0
    while (y < height) {
        var column = 0
        var x = 0
        while (x < width) {
            canvas.drawRect(
                x.toFloat(), y.toFloat(),
                (x + tile).toFloat(), (y + tile).toFloat(),
                if ((row + column) % 2 == 0) light else dark,
            )
            column++
            x += tile
        }
        row++
        y += tile
    }
    return bitmap
}

private fun makePhotoBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val centreX = width / 2f
    val centreY = height / 2f
    val radius = minOf(width, height) * 0.46f
    val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            centreX - radius, centreY - radius,
            centreX + radius, centreY + radius,
            intArrayOf(
                Color.rgb(0xFF, 0xD1, 0x66),
                Color.rgb(0xF2, 0x7A, 0x4A),
                Color.rgb(0x8E, 0x2E, 0x6A),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawCircle(centreX, centreY, radius, disc)
    return bitmap
}

private fun makePanelBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0xE0, 0x16, 0x23, 0x3A)
    }
    canvas.drawRoundRect(
        RectF(2f, 2f, width - 2f, height - 2f), 28f, 28f, fill,
    )
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x22, 0xD3, 0xC5)
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    canvas.drawRoundRect(
        RectF(5f, 5f, width - 5f, height - 5f), 24f, 24f, stroke,
    )
    return bitmap
}

private fun result(timing: Timing): String =
    "p50=%.0f,p95=%.0f,mean=%.0f".format(
        java.util.Locale.US, timing.p50Us, timing.p95Us, timing.meanUs,
    )

private class SpikeOutput(
    val result: BenchResult,
    val note: String,
)

/**
 * Runs the whole comparison on a worker thread. Never called from the
 * production preview path; only this debug screen invokes it.
 */
private fun runSpike(
    fourLayers: Boolean,
    applyMask: Boolean,
    onStep: (String) -> Unit,
): SpikeOutput {
    val gradient = makeGradientBitmap(FRAME_W, FRAME_H)
    val checker = makeCheckerBitmap(960, 540)
    val photo = makePhotoBitmap(720, 480)
    val panel = makePanelBitmap(640, 360)
    val bitmaps = listOf(gradient, checker, photo, panel)

    val textures2 = mapOf(
        "t0" to DrawTexture(0),
        "t1" to DrawTexture(1),
    )
    val textures4 = mapOf(
        "t0" to DrawTexture(0),
        "t1" to DrawTexture(1),
        "t2" to DrawTexture(2),
        "t3" to DrawTexture(3),
    )

    val plan2 = buildPlan(presets(2, masked = false))
    val plan4 = buildPlan(presets(4, masked = false))
    val plan4Masked = buildPlan(presets(4, masked = true))
    val ops2 = plan2.composeAt(0L)
    val ops4 = plan4.composeAt(0L)
    val ops4Masked = plan4Masked.composeAt(0L)
    val opsVisual = buildPlan(presets(if (fourLayers) 4 else 2, applyMask)).composeAt(0L)

    fun encodeFrame(ops: List<DrawOp>): FloatArray {
        val out = FloatArray(ops.size * OP_STRIDE)
        ops.forEachIndexed { index, op ->
            encodeOp(op).copyInto(out, index * OP_STRIDE)
        }
        return out
    }

    onStep("空调用计时…")
    // A single empty call is near the clock's resolution, so the Kotlin no-op
    // is batched 1M times; the JNI call is timed one at a time (reported per
    // call), because batching would hide the boundary cost in loop overhead.
    val emptyKotlin = measure(20, 3) {
        @Suppress("UNUSED_VARIABLE")
        var sink = 0
        repeat(100_000) { sink += it }
    }.perCall(100_000)
    val emptyJni = measure(20, 3) {
        NativeCompositor.nativeEmpty()
    }.perCall(1)

    onStep("Kotlin GlCompositor 预热与计帧…")
    val harness = KotlinHarness(FRAME_W, FRAME_H)
    try {
        val kotlinIds = bitmaps.map { harness.upload(it) }
        if (kotlinIds.any { it <= 0 }) error("Kotlin 纹理上传失败")
        val kotlinTex2 = textures2.mapValues { DrawTexture(kotlinIds[it.key.substring(1).toInt()]) }
        val kotlinTex4 = textures4.mapValues { DrawTexture(kotlinIds[it.key.substring(1).toInt()]) }

        // Two passes: the first absorbs JIT / driver warm-up; the second is
        // what gets reported. Both are logged for the record.
        // Zero-layer frames: clear + swap + glFinish, no quads. Subtracting
        // these isolates the fixed per-frame cost from per-layer cost.
        val kotlin0 = measureDrained(100, 20, harness) {
            harness.submit(emptyList(), emptyMap())
        }
        val kotlin2a = measureDrained(100, 30, harness) { harness.submit(ops2, kotlinTex2) }
        val kotlin4a = measureDrained(100, 5, harness) { harness.submit(ops4, kotlinTex4) }
        val kotlin2 = measureDrained(100, 5, harness) { harness.submit(ops2, kotlinTex2) }
        val kotlin4 = measureDrained(100, 5, harness) { harness.submit(ops4, kotlinTex4) }

        onStep("Native GL 预热与计帧…")
        if (!NativeCompositor.nativeInit(FRAME_W, FRAME_H)) error("native EGL 初始化失败")
        val nativeIds = bitmaps.map { NativeCompositor.nativeUploadBitmap(it) }
        if (nativeIds.any { it <= 0 }) error("native 纹理上传失败")

        val frameOps2 = encodeFrame(ops2)
        val frameOps4 = encodeFrame(ops4)
        val frameOps4Mask = encodeFrame(ops4Masked)
        val nativeTex2 = intArrayOf(nativeIds[0], nativeIds[1])
        val nativeTex4 = intArrayOf(nativeIds[0], nativeIds[1], nativeIds[2], nativeIds[3])

        val native0 = measure(100, 20) {
            NativeCompositor.nativeRenderFrame(
                FRAME_W, FRAME_H, FloatArray(0), IntArray(0),
            )
        }
        val native2a = measure(100, 30) {
            NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps2, nativeTex2)
        }
        val native4a = measure(100, 5) {
            NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps4, nativeTex4)
        }
        val native2 = measure(100, 5) {
            NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps2, nativeTex2)
        }
        val native4 = measure(100, 5) {
            NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps4, nativeTex4)
        }
        val native4Mask = measure(100, 15) {
            NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps4Mask, nativeTex4)
        }

        onStep("渲染对比图…")
        val kotlinImage: Bitmap?
        val nativeImage: Bitmap?
        val nativeMaskImage: Bitmap?
        run {
            val ids = kotlinIds
            val tex = opsVisual.associate { op ->
                val key = op.sourceKey ?: "t0"
                key to DrawTexture(ids[key.removePrefix("t").toInt()])
            }
            kotlinImage = harness.drawAndCapture(
                opsVisual,
                tex,
                opsVisual.associate { op ->
                    val key = op.sourceKey ?: "t0"
                    key to bitmaps[key.removePrefix("t").toInt()]
                },
            )
        }
        val visualTextures = opsVisual.map { op ->
            nativeIds[op.sourceKey?.removePrefix("t")?.toIntOrNull() ?: 0]
        }.toIntArray()
        NativeCompositor.nativeRenderFrame(
            FRAME_W, FRAME_H, encodeFrame(opsVisual), visualTextures,
        )
        nativeImage = NativeCompositor.nativeReadPixels()?.let { pixels ->
            Bitmap.createBitmap(pixels, FRAME_W, FRAME_H, Bitmap.Config.ARGB_8888)
        }
        NativeCompositor.nativeRenderFrame(FRAME_W, FRAME_H, frameOps4Mask, nativeTex4)
        nativeMaskImage = NativeCompositor.nativeReadPixels()?.let { pixels ->
            Bitmap.createBitmap(pixels, FRAME_W, FRAME_H, Bitmap.Config.ARGB_8888)
        }

        val result = BenchResult(
            emptyJni = emptyJni,
            emptyKotlin = emptyKotlin,
            kotlin0 = kotlin0,
            native0 = native0,
            kotlin2 = kotlin2,
            kotlin4 = kotlin4,
            native2 = native2,
            native4 = native4,
            native4Mask = native4Mask,
            kotlinImage = kotlinImage,
            nativeImage = nativeImage,
            nativeMaskImage = nativeMaskImage,
            iterations = 100,
            warmup = 15,
        )
        android.util.Log.i(
            "NativeSpike",
            "empty_kotlin_ns=" + (emptyKotlin.meanUs * 1000) +
                " empty_jni_ns=" + (emptyJni.meanUs * 1000) +
                " kotlin0=" + result(kotlin0) +
                " native0=" + result(native0) +
                " kotlin2a=" + result(kotlin2a) +
                " kotlin4a=" + result(kotlin4a) +
                " native2a=" + result(native2a) +
                " native4a=" + result(native4a) +
                " kotlin2=" + result(kotlin2) +
                " native2=" + result(native2) +
                " kotlin4=" + result(kotlin4) +
                " native4=" + result(native4) +
                " native4mask=" + result(native4Mask) +
                " layers=" + (if (fourLayers) 4 else 2) +
                " mask=" + applyMask,
        )
        NativeCompositor.nativeRelease()
        return SpikeOutput(
            result = result,
            note = "两侧计时都含 CPU 提交与 glFinish；读数偏高的尾部含模拟器调度抖动。",
        )
    } finally {
        harness.close()
    }
}

@Composable
fun DebugNativeCompareScreen() {
    val state = LocalAppState.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var fourLayers by remember { mutableStateOf(false) }
    var applyMask by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<SpikeOutput?>(null) }
    var errorText by remember { mutableStateOf("") }

    fun run() {
        if (running) return
        running = true
        errorText = ""
        status = "运行中…"
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    runSpike(fourLayers, applyMask) { step ->
                        status = step
                    }
                }
            }.onSuccess {
                output = it
                status = "完成"
            }.onFailure {
                errorText = it.message ?: it.toString()
                status = "失败"
            }
            running = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { state.back() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Palette.Ink,
                )
            }
            Text(
                text = "原生合成对比",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = "同一份 RenderPlan 渲染两遍：Kotlin GlCompositor 与 JNI/C++ 合成器。" +
                "模拟器为软件 GPU，数值仅供方向参考，真机需复测。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToggleChip(
                label = if (fourLayers) "4 层" else "2 层",
                selected = fourLayers,
                onClick = {
                    fourLayers = !fourLayers
                    output = null
                },
                modifier = Modifier.weight(1f),
            )
            ToggleChip(
                label = if (applyMask) "蒙版开" else "蒙版关",
                selected = applyMask,
                onClick = {
                    applyMask = !applyMask
                    output = null
                },
                modifier = Modifier.weight(1f),
            )
            ToggleChip(
                label = if (running) "运行中…" else "开始",
                selected = false,
                onClick = { run() },
                modifier = Modifier.weight(1f),
                enabled = !running,
            )
        }

        if (status.isNotBlank()) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }
        if (errorText.isNotBlank()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Danger,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }

        val result = output?.result
        if (result != null) {
            Text(
                text = "对比图（${if (fourLayers) 4 else 2} 层${if (applyMask) " · 蒙版" else ""}）",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ImagePanel(
                    label = "Kotlin GL",
                    bitmap = result.kotlinImage,
                    modifier = Modifier.weight(1f),
                )
                ImagePanel(
                    label = "Native JNI",
                    bitmap = result.nativeImage,
                    modifier = Modifier.weight(1f),
                )
            }
            if (applyMask) {
                Text(
                    text = "GlCompositor 尚未实现蒙版（#71），蒙版只作用于 Native 一侧：" +
                        "大图里第 4 层面板被一条柔边斜线切开，左侧小图没有蒙版。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
                ImagePanel(
                    label = "Native 4 层 + 蒙版",
                    bitmap = result.nativeMaskImage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                )
            }

            Text(
                text = "计时（µs，${result.iterations} 帧，预热 ${result.warmup} 帧）",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            )
            StatRow("空调用 · Kotlin", result.emptyKotlin.formatNanos())
            StatRow("空调用 · JNI", result.emptyJni.formatNanos())
            StatRow("0 层 · Kotlin GL", result.kotlin0.format())
            StatRow("0 层 · Native GL", result.native0.format())
            StatRow("2 层 · Kotlin GL", result.kotlin2.format())
            StatRow("2 层 · Native GL", result.native2.format())
            StatRow("4 层 · Kotlin GL", result.kotlin4.format())
            StatRow("4 层 · Native GL", result.native4.format())
            StatRow("4 层 + 蒙版 · Native", result.native4Mask.format())

            val delta2 = percentChange(result.kotlin2.p50Us, result.native2.p50Us)
            val delta4 = percentChange(result.kotlin4.p50Us, result.native4.p50Us)
            Text(
                text = "p50 差值：2 层 ${delta2}，4 层 ${delta4}（负值 = Native 更快）",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
            Text(
                text = output?.note.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }

        Text(
            text = "仅用于 #76 评估：生产预览/导出路径未改动，退出后 C++ 合成器即释放。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
        )
    }
}

private fun percentChange(kotlinUs: Double, nativeUs: Double): String {
    if (kotlinUs <= 0.0) return "—"
    val percent = (nativeUs - kotlinUs) / kotlinUs * 100.0
    return String.format(java.util.Locale.US, "%+.1f%%", percent)
}

@Composable
private fun ImagePanel(
    label: String,
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, Palette.Line, RoundedCornerShape(8.dp)),
            )
        } else {
            Text(
                text = "$label：无图像",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Surface)
                    .padding(8.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.width(150.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
        )
    }
}

@Composable
private fun ToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = when {
            !enabled -> Palette.Muted.copy(alpha = .55f)
            selected -> Palette.OnAccent
            else -> Palette.Muted
        },
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Accent else Palette.Surface)
            .border(1.dp, if (selected) Palette.Accent else Palette.Line, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
    )
}
