package com.mymd.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mymd.app.render.GlCompositor
import com.mymd.app.render.GlMatrix
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.theme.Palette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hidden hardware test for the GL compositor (issue #8). It is reachable only
 * through 设置 → 版本 seven taps, and draws two uploaded bitmaps through
 * [GlCompositor] straight onto a [SurfaceView]. The editor preview is not wired
 * to it yet; this screen exists to prove the renderer runs on a real device.
 */
@Composable
fun DebugRenderScreen() {
    val state = LocalAppState.current
    var rotationDeg by remember { mutableFloatStateOf(90f) }
    var alpha by remember { mutableFloatStateOf(0.85f) }
    var fps by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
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
                text = "渲染测试",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "EGL / GLES3 · ${fps} fps",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
                modifier = Modifier.padding(end = 14.dp),
            )
        }

        AndroidView(
            factory = { context ->
                GlDebugView(context).apply {
                    onFps = { value -> fps = value }
                    rotationDeg = rotationDeg
                    overlayAlpha = alpha
                }
            },
            update = { view ->
                view.rotationDeg = rotationDeg
                view.overlayAlpha = alpha
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "旋转",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = String.format(Locale.US, "%d°", rotationDeg.toInt()),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Ink,
                )
            }
            GlassSlider(
                value = rotationDeg,
                onValueChange = { rotationDeg = it },
                onValueChangeFinished = {},
                valueRange = -180f..180f,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "透明度",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = String.format(Locale.US, "%.0f%%", alpha * 100f),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Ink,
                )
            }
            GlassSlider(
                value = alpha,
                onValueChange = { alpha = it },
                onValueChangeFinished = {},
                valueRange = 0f..1f,
            )
            Text(
                text = "渐变层按比例适配画面，棋盘层绕中心旋转并叠加。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/**
 * A [SurfaceView] whose content is drawn by [GlCompositor] at display refresh
 * rate. Surface callbacks rebuild the compositor when the window goes away and
 * resize the viewport when the device rotates; the render loop is
 * Choreographer-driven so no frame is scheduled before vsync.
 */
private class GlDebugView(context: Context) : SurfaceView(context),
    SurfaceHolder.Callback, Choreographer.FrameCallback {

    var onFps: ((Int) -> Unit)? = null
    var rotationDeg: Float = 90f
    var overlayAlpha: Float = 0.85f

    private val gradient: Bitmap = makeGradientBitmap(1024, 576)
    // 2:1 so a 90° rotation visibly swaps its long and short axes.
    private val checker: Bitmap = makeCheckerBitmap(640, 320)

    private var compositor: GlCompositor? = null
    private var gradientTexture = 0
    private var checkerTexture = 0

    private var frameCount = 0
    private var fpsWindowStartNs = 0L
    private var animating = false
    private val frameCallback = this

    init {
        holder.addCallback(this)
        holder.setFormat(PixelFormat.RGBA_8888)
        setZOrderOnTop(false)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val c = GlCompositor(holder.surface)
        compositor = c
        resize(holder)
        gradientTexture = c.upload(gradient)
        checkerTexture = c.upload(checker)
        animating = true
        fpsWindowStartNs = 0L
        frameCount = 0
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        resize(holder)
        if (!animating) {
            animating = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        animating = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        compositor?.stop()
        compositor = null
        gradientTexture = 0
        checkerTexture = 0
    }

    private fun resize(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        val width = if (frame.width() > 0) frame.width() else this.width
        val height = if (frame.height() > 0) frame.height() else this.height
        compositor?.start(width, height)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!animating) return
        val c = compositor
        if (c == null || gradientTexture == 0 || checkerTexture == 0) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
            return
        }
        val frameWidth = width.coerceAtLeast(1)
        val frameHeight = height.coerceAtLeast(1)

        // The gradient fills the frame preserving its aspect; the checkerboard
        // is scaled so its *rotated* bounding box fits 80% of the frame, which
        // keeps the 2:1 board fully visible (and visibly turning 1:2) at any
        // rotation, portrait or landscape.
        val background = ReadOnlyLayer(
            textureId = gradientTexture,
            matrix = GlMatrix.fitMatrix(
                gradient.width, gradient.height, frameWidth, frameHeight,
            ),
            alpha = 1f,
        )
        val radians = Math.toRadians(rotationDeg.toDouble())
        val axisX = abs(cos(radians)).toFloat()
        val axisY = abs(sin(radians)).toFloat()
        // Board size in pixels, keeping its 2:1 pixel aspect. Fit its rotated
        // bounding box into 80% of the frame.
        val aspect = checker.height.toFloat() / checker.width
        val widthFit = 0.8f * frameWidth / (axisX + axisY * aspect)
        val heightFit = 0.8f * frameHeight / (axisY + axisX * aspect)
        val boardWidthPx = minOf(widthFit, heightFit)
        val boardHeightPx = boardWidthPx * aspect
        val overlay = ReadOnlyLayer(
            textureId = checkerTexture,
            matrix = GlMatrix.pixelMatrix(
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                widthPx = boardWidthPx,
                heightPx = boardHeightPx,
                rotationDeg = rotationDeg,
            ),
            alpha = overlayAlpha,
        )
        c.drawFrame(listOf(background, overlay), frameTimeNanos / 1_000_000L)

        frameCount++
        if (fpsWindowStartNs == 0L) {
            fpsWindowStartNs = frameTimeNanos
        } else if (frameTimeNanos - fpsWindowStartNs >= 1_000_000_000L) {
            val seconds = (frameTimeNanos - fpsWindowStartNs) / 1_000_000_000.0
            onFps?.invoke((frameCount / seconds).toInt())
            frameCount = 0
            fpsWindowStartNs = frameTimeNanos
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private class ReadOnlyLayer(
        override val textureId: Int,
        override val matrix: FloatArray,
        override val alpha: Float,
    ) : GlCompositor.Layer

    private companion object {
        /** Diagonal four-stop gradient with a dark vignette at the edges. */
        fun makeGradientBitmap(width: Int, height: Int): Bitmap {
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

        /** Alternating checkerboard; 90° rotation is obvious on 2:1. Opaque so
         *  the alpha slider exercises the shader tint, not bitmap alpha. */
        fun makeCheckerBitmap(width: Int, height: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val tile = 40
            val light = Paint().apply { color = Color.rgb(0xEC, 0xF4, 0xFF) }
            val dark = Paint().apply { color = Color.rgb(0x07, 0x0B, 0x12) }
            var row = 0
            var y = 0
            while (y < height) {
                var column = 0
                var x = 0
                while (x < width) {
                    canvas.drawRect(
                        x.toFloat(),
                        y.toFloat(),
                        (x + tile).toFloat(),
                        (y + tile).toFloat(),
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
    }
}
