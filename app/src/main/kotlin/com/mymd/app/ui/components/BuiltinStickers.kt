package com.mymd.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import com.mymd.app.model.BUILTIN_STICKER_PREFIX
import com.mymd.app.model.isBuiltinSticker
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Vector renderer for the twelve bundled stickers (SPEC §7, issue #6).
 * Everything is drawn in a unit square and scaled by the caller, so the
 * preview, the picker and the exported bitmap are the same geometry. No
 * network, no bitmap assets.
 */

private const val ICON_INSET = 0.06f

/** Draws [id] into [canvas] in a [side]-pixel square at ([left], [top]). */
fun drawBuiltinSticker(
    canvas: Canvas,
    id: String?,
    left: Float,
    top: Float,
    side: Float,
    rotation: Float = 0f,
    alpha: Float = 1f,
) {
    if (id == null || !isBuiltinSticker(id) || side <= 0f) return
    val opacity = alpha.coerceIn(0f, 1f)
    if (opacity <= 0f) return
    canvas.save()
    canvas.rotate(rotation, left + side / 2f, top + side / 2f)
    canvas.translate(left, top)
    canvas.scale(side, side)
    drawUnitSticker(canvas, id.removePrefix(BUILTIN_STICKER_PREFIX), opacity)
    canvas.restore()
}

/** Rasterises [id] into a transparent square PNG-ready bitmap. */
fun renderBuiltinSticker(id: String, sizePx: Int): Bitmap? {
    if (!isBuiltinSticker(id)) return null
    val size = sizePx.coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    drawBuiltinSticker(Canvas(bitmap), id, 0f, 0f, size.toFloat())
    return bitmap
}

/** Compose preview of one built-in sticker, used by the picker tiles. */
@Composable
fun BuiltinStickerIcon(assetId: String, modifier: Modifier = Modifier) {
    ComposeCanvas(modifier) {
        val side = min(size.width, size.height) * (1f - ICON_INSET * 2f)
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        drawBuiltinSticker(
            canvas = drawContext.canvas.nativeCanvas,
            id = assetId,
            left = left,
            top = top,
            side = side,
        )
    }
}

private fun drawUnitSticker(canvas: Canvas, name: String, alpha: Float) {
    when (name) {
        "arrow" -> {
            val paint = fill(Color.WHITE, alpha)
            canvas.drawRoundRect(RectF(0.14f, 0.43f, 0.68f, 0.57f), 0.05f, 0.05f, paint)
            val head = Path().apply {
                moveTo(0.64f, 0.28f)
                lineTo(0.92f, 0.50f)
                lineTo(0.64f, 0.72f)
                close()
            }
            canvas.drawPath(head, paint)
        }
        "circle" -> canvas.drawCircle(0.5f, 0.5f, 0.34f, stroke(Color.WHITE, alpha, 0.075f))
        "highlight" -> canvas.drawRoundRect(
            RectF(0.05f, 0.31f, 0.95f, 0.69f),
            0.08f,
            0.08f,
            fill(0xFFFFD400.toInt(), alpha * 0.78f),
        )
        "frame" -> canvas.drawRoundRect(
            RectF(0.07f, 0.14f, 0.93f, 0.86f),
            0.07f,
            0.07f,
            stroke(Color.WHITE, alpha, 0.055f),
        )
        "star" -> canvas.drawPath(fivePointStar(0.5f, 0.49f, 0.41f, 0.18f), fill(0xFFFFD400.toInt(), alpha))
        "heart" -> canvas.drawPath(heartPath(), fill(0xFFFF4D4F.toInt(), alpha))
        "check" -> {
            val path = Path().apply {
                moveTo(0.17f, 0.52f)
                lineTo(0.41f, 0.76f)
                lineTo(0.83f, 0.25f)
            }
            canvas.drawPath(path, stroke(Color.WHITE, alpha, 0.115f))
        }
        "cross" -> {
            val paint = stroke(Color.WHITE, alpha, 0.115f)
            canvas.drawLine(0.22f, 0.22f, 0.78f, 0.78f, paint)
            canvas.drawLine(0.78f, 0.22f, 0.22f, 0.78f, paint)
        }
        "spark" -> canvas.drawPath(sparkPath(), fill(Color.WHITE, alpha))
        "underline" -> canvas.drawRoundRect(
            RectF(0.08f, 0.72f, 0.92f, 0.83f),
            0.055f,
            0.055f,
            fill(Color.WHITE, alpha),
        )
        "bracket" -> {
            val paint = stroke(Color.WHITE, alpha, 0.07f)
            val left = Path().apply {
                moveTo(0.34f, 0.14f)
                lineTo(0.17f, 0.14f)
                lineTo(0.17f, 0.86f)
                lineTo(0.34f, 0.86f)
            }
            val right = Path().apply {
                moveTo(0.66f, 0.14f)
                lineTo(0.83f, 0.14f)
                lineTo(0.83f, 0.86f)
                lineTo(0.66f, 0.86f)
            }
            canvas.drawPath(left, paint)
            canvas.drawPath(right, paint)
        }
        "bubble" -> {
            val paint = fill(Color.WHITE, alpha)
            canvas.drawRoundRect(RectF(0.07f, 0.10f, 0.93f, 0.68f), 0.16f, 0.16f, paint)
            val tail = Path().apply {
                moveTo(0.30f, 0.64f)
                lineTo(0.25f, 0.88f)
                lineTo(0.47f, 0.64f)
                close()
            }
            canvas.drawPath(tail, paint)
        }
    }
}

private fun fill(tint: Int, alpha: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = tint
    this.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    style = Paint.Style.FILL
}

private fun stroke(tint: Int, alpha: Float, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = tint
    this.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
}

private fun fivePointStar(cx: Float, cy: Float, outer: Float, inner: Float): Path {
    val path = Path()
    repeat(10) { index ->
        val radius = if (index % 2 == 0) outer else inner
        val angle = Math.toRadians(-90.0 + index * 36.0)
        val x = cx + (radius * cos(angle)).toFloat()
        val y = cy + (radius * sin(angle)).toFloat()
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

private fun sparkPath(): Path = Path().apply {
    val cx = 0.5f
    val cy = 0.5f
    val outer = 0.44f
    val inner = 0.075f
    repeat(8) { index ->
        val radius = if (index % 2 == 0) outer else inner
        val angle = Math.toRadians(-90.0 + index * 45.0)
        val x = cx + (radius * cos(angle)).toFloat()
        val y = cy + (radius * sin(angle)).toFloat()
        if (index == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun heartPath(): Path = Path().apply {
    moveTo(0.50f, 0.84f)
    cubicTo(0.50f, 0.84f, 0.08f, 0.56f, 0.12f, 0.32f)
    cubicTo(0.15f, 0.14f, 0.37f, 0.12f, 0.50f, 0.31f)
    cubicTo(0.63f, 0.12f, 0.85f, 0.14f, 0.88f, 0.32f)
    cubicTo(0.92f, 0.56f, 0.50f, 0.84f, 0.50f, 0.84f)
    close()
}
