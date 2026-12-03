package com.mymd.app.ui.components

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mymd.app.ui.theme.Palette
import kotlin.random.Random

private val BackgroundTopDark = Color(0xFF060A12)
private val BackgroundBottomDark = Color(0xFF080D18)
private val BackgroundTopLight = Color(0xFFF4F7FC)
private val BackgroundBottomLight = Color(0xFFF1F5FB)

private val AuroraTeal = Color(0xFF1E6F63)
private val AuroraIndigo = Color(0xFF2A4F8F)
private val AuroraDeepTeal = Color(0xFF1B4A6B)

private val AuroraTealLight = Color(0xFF22D3C5)
private val AuroraBlueLight = Color(0xFF3A8DFF)
private val AuroraDeepLight = Color(0xFF1E6FE0)

private class AuroraBlob(
    val xFraction: Float,
    val yFraction: Float,
    val radiusDp: Float,
    val color: Color,
    val alpha: Float,
    val driftXDp: Float,
    val driftYDp: Float,
    val grow: Float,
)

/** Positions are fractions of the canvas; drift stays well under 40dp. */
private val AuroraBlobsDark = listOf(
    AuroraBlob(-0.02f, -0.02f, 300f, AuroraTeal, 0.16f, 34f, 26f, 1.10f),
    AuroraBlob(1.04f, 0.10f, 310f, AuroraIndigo, 0.14f, -28f, 40f, 1.12f),
    AuroraBlob(0.36f, 1.00f, 340f, AuroraDeepTeal, 0.12f, 22f, -30f, 1.06f),
)

/** Light mode keeps the same drift with pale teal/blue light (alpha <= .10). */
private val AuroraBlobsLight = listOf(
    AuroraBlob(-0.02f, -0.02f, 300f, AuroraTealLight, 0.10f, 34f, 26f, 1.10f),
    AuroraBlob(1.04f, 0.10f, 310f, AuroraBlueLight, 0.08f, -28f, 40f, 1.12f),
    AuroraBlob(0.36f, 1.00f, 340f, AuroraDeepLight, 0.06f, 22f, -30f, 1.06f),
)

private const val PARTICLE_COUNT = 28
private const val PARTICLE_STRIDE = 4

/**
 * SPEC §1 background: deep canvas, three slowly drifting aurora blobs and a
 * sparse layer of rising particles. Every frame draws from pre-built native
 * paints, so the particle loop allocates nothing.
 */
@Composable
fun AuroraBackground(
    particles: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val animationsOn = rememberAnimationsEnabled()
    val dark = Palette.dark

    val drift: List<State<Float>> = if (animationsOn) {
        val transition = rememberInfiniteTransition(label = "aurora")
        listOf(
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(24_000, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "blob1",
            ),
            transition.animateFloat(
                initialValue = 1f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(28_000, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "blob2",
            ),
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(32_000, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "blob3",
            ),
        )
    } else {
        remember {
            listOf(
                mutableStateOf(0.4f),
                mutableStateOf(0.6f),
                mutableStateOf(0.5f),
            )
        }
    }

    // Elapsed time since the first frame, in nanos. Written once per frame by a
    // single animation-clock loop and read only inside the draw phase.
    val clock = remember { mutableLongStateOf(0L) }
    // 1 device px == 1 bitmap px; the bitmap is drawn 1:1 into the canvas.
    val density = LocalDensity.current
    // Reused on every frame; resized only when the viewport changes.
    val auroraBitmap = remember { AuroraBitmap() }

    if (animationsOn && particles) {
        LaunchedEffect(Unit) {
            var start = 0L
            var lastWrite = Long.MIN_VALUE
            while (true) {
                withInfiniteAnimationFrameNanos { now ->
                    if (start == 0L) start = now
                    val elapsed = now - start
                    // 30fps is plenty for a slow drift; halves the redraw cost.
                    if (lastWrite == Long.MIN_VALUE || elapsed - lastWrite >= 33_000_000L) {
                        lastWrite = elapsed
                        clock.longValue = elapsed
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Rasterizes the base gradient + aurora into a small bitmap only when the
        // slow drift actually moves; particles are drawn on top each frame.
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    val random = Random(7)
                    val particleColors = if (dark) {
                        listOf(Palette.Accent, Palette.Blue)
                    } else {
                        listOf(Palette.Accent2, Palette.Accent)
                    }
                    val params = FloatArray(PARTICLE_COUNT * PARTICLE_STRIDE)
                    val paints = Array(PARTICLE_COUNT) { index ->
                        val x = random.nextFloat()
                        val y = random.nextFloat()
                        val coreDp = 0.6f + random.nextFloat() * 1.4f
                        val speedDp = 8f + random.nextFloat() * 6f
                        val alpha = if (dark) {
                            0.10f + random.nextFloat() * 0.35f
                        } else {
                            0.05f + random.nextFloat() * 0.09f
                        }
                        val color = particleColors[if (random.nextBoolean()) 1 else 0]
                        val base = index * PARTICLE_STRIDE
                        val haloPx = coreDp.dp.toPx() * 4f
                        params[base] = x
                        params[base + 1] = y
                        params[base + 2] = haloPx
                        params[base + 3] = speedDp.dp.toPx()
                        val shader = RadialGradient(
                            0f,
                            0f,
                            haloPx,
                            color.copy(alpha = alpha).toArgb(),
                            Color.Transparent.toArgb(),
                            Shader.TileMode.CLAMP,
                        )
                        Paint(paint).apply { this.shader = shader }
                    }
                    val auroraPaint = Paint(Paint.FILTER_BITMAP_FLAG)

                    onDrawBehind {
                        val width = size.width.toInt()
                        val height = size.height.toInt()
                        if (width > 0 && height > 0) {
                            val bitmap = auroraBitmap.render(
                                width = width,
                                height = height,
                                density = density,
                                drift = drift,
                                dark = dark,
                            )
                            val native = drawContext.canvas.nativeCanvas
                            native.save()
                            native.scale(
                                width.toFloat() / bitmap.width,
                                height.toFloat() / bitmap.height,
                            )
                            native.drawBitmap(bitmap, 0f, 0f, auroraPaint)
                            native.restore()
                        }
                        if (particles) drawParticles(params, paints, clock.longValue)
                    }
                },
        )
        content()
    }
}

/** Low-res aurora layer: soft, cheap to draw and independent of the scroll cost. */
private const val AURORA_DOWNSCALE = 0.28f

private class AuroraBitmap {
    var bitmap: Bitmap? = null
    var canvas: Canvas? = null
    var width = 0
    var height = 0
    var lastProgress = floatArrayOf(-1f, -1f, -1f)
    var lastDark: Boolean? = null

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobPaints = Array(AuroraBlobsDark.size) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val shadersReady = BooleanArray(AuroraBlobsDark.size)

    fun render(
        width: Int,
        height: Int,
        density: Density,
        drift: List<State<Float>>,
        dark: Boolean,
    ): Bitmap {
        if (lastDark != dark) {
            lastDark = dark
            bitmap = null
            canvas = null
        }
        val blobs = if (dark) AuroraBlobsDark else AuroraBlobsLight
        val scale = AURORA_DOWNSCALE
        val targetWidth = (width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (height * scale).toInt().coerceAtLeast(1)
        if (bitmap == null || this.width != targetWidth || this.height != targetHeight) {
            val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            bitmap = bmp
            canvas = Canvas(bmp)
            this.width = targetWidth
            this.height = targetHeight
            basePaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                targetHeight.toFloat(),
                (if (dark) BackgroundTopDark else BackgroundTopLight).toArgb(),
                (if (dark) BackgroundBottomDark else BackgroundBottomLight).toArgb(),
                Shader.TileMode.CLAMP,
            )
            shadersReady.fill(false)
            lastProgress.fill(-1f)
            bmp.eraseColor(android.graphics.Color.BLACK)
        }
        val activeCanvas = canvas ?: return bitmap!!
        val activeBitmap = bitmap!!

        // The slow drift redraws the aurora only when a blob actually moved.
        var dirty = false
        for (index in blobs.indices) {
            val progress = drift[index].value
            if (progress != lastProgress[index]) {
                lastProgress[index] = progress
                dirty = true
            }
        }
        if (!dirty && shadersReady.all { it }) return activeBitmap

        activeCanvas.drawRect(
            0f,
            0f,
            targetWidth.toFloat(),
            targetHeight.toFloat(),
            basePaint,
        )
        val widthPx = targetWidth.toFloat()
        val heightPx = targetHeight.toFloat()
        for (index in blobs.indices) {
            val blob = blobs[index]
            val paint = blobPaints[index]
            if (!shadersReady[index]) {
                val radiusPx = with(density) { (blob.radiusDp * scale).dp.toPx() }
                paint.shader = RadialGradient(
                    0f,
                    0f,
                    radiusPx,
                    blob.color.copy(alpha = blob.alpha).toArgb(),
                    android.graphics.Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
                shadersReady[index] = true
            }
            val progress = lastProgress[index]
            val centerX = blob.xFraction * widthPx +
                with(density) { (blob.driftXDp * scale * progress).dp.toPx() }
            val centerY = blob.yFraction * heightPx +
                with(density) { (blob.driftYDp * scale * progress).dp.toPx() }
            val growScale = 1f + (blob.grow - 1f) * progress
            activeCanvas.save()
            activeCanvas.translate(centerX, centerY)
            activeCanvas.scale(growScale, growScale)
            activeCanvas.drawCircle(0f, 0f, with(density) { (blob.radiusDp * scale).dp.toPx() }, paint)
            activeCanvas.restore()
        }
        return activeBitmap
    }
}

/** Positions are recomputed from elapsed time, so no per-frame state churn. */
private fun DrawScope.drawParticles(
    params: FloatArray,
    paints: Array<Paint>,
    elapsedNanos: Long,
) {
    val native = drawContext.canvas.nativeCanvas
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return
    val seconds = elapsedNanos / 1_000_000_000f
    for (index in 0 until PARTICLE_COUNT) {
        val base = index * PARTICLE_STRIDE
        val x = params[base] * width
        var y = params[base + 1] * height - params[base + 3] * seconds
        y %= height
        if (y < 0f) y += height
        val radius = params[base + 2]
        // Halo can poke past an edge; skip only fully off-screen halos.
        if (x + radius < 0f || x - radius > width || y + radius < 0f || y - radius > height) {
            continue
        }
        native.save()
        native.translate(x, y)
        native.drawCircle(0f, 0f, radius, paints[index])
        native.restore()
    }
}

/**
 * Animator scale and "remove animations" accessibility setting both turn the
 * background into a single static frame.
 */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        ValueAnimator.areAnimatorsEnabled() && scale > 0f
    }
}
