package com.mymd.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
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
 * Vector renderer for the forty bundled stickers (SPEC §7, issues #6/#18).
 * Everything is drawn in a unit square and scaled by the caller, so the
 * preview, the picker and the exported bitmap are the same geometry. No
 * network, no bitmap assets.
 */

private const val ICON_INSET = 0.06f

/** Dark ink used for face features on top of the white face disc. */
private const val FACE_INK = 0xFF1F1F1F.toInt()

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
    val white = Color.WHITE
    val yellow = 0xFFFFD400.toInt()
    val red = 0xFFFF4D4F.toInt()
    when (name) {
        // ---- Arrows (8) -------------------------------------------------
        "arrow" -> drawArrowRight(canvas, white, alpha)
        "arrow_up" -> {
            canvas.save()
            canvas.rotate(-90f, 0.5f, 0.5f)
            drawArrowRight(canvas, white, alpha)
            canvas.restore()
        }
        "arrow_down" -> {
            canvas.save()
            canvas.rotate(90f, 0.5f, 0.5f)
            drawArrowRight(canvas, white, alpha)
            canvas.restore()
        }
        "arrow_left" -> {
            canvas.save()
            canvas.rotate(180f, 0.5f, 0.5f)
            drawArrowRight(canvas, white, alpha)
            canvas.restore()
        }
        "arrow_double" -> {
            val paint = fill(white, alpha)
            canvas.drawRoundRect(RectF(0.24f, 0.43f, 0.76f, 0.57f), 0.05f, 0.05f, paint)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.08f, 0.50f)
                    lineTo(0.34f, 0.28f)
                    lineTo(0.34f, 0.72f)
                    close()
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(0.92f, 0.50f)
                    lineTo(0.66f, 0.28f)
                    lineTo(0.66f, 0.72f)
                    close()
                },
                paint,
            )
        }
        "arrow_curve" -> {
            val paint = stroke(white, alpha, 0.10f)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.18f, 0.82f)
                    cubicTo(0.18f, 0.38f, 0.42f, 0.18f, 0.76f, 0.22f)
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(0.92f, 0.20f)
                    lineTo(0.68f, 0.10f)
                    lineTo(0.70f, 0.34f)
                    close()
                },
                fill(white, alpha),
            )
        }
        "arrow_bend" -> {
            canvas.drawPath(
                Path().apply {
                    moveTo(0.24f, 0.84f)
                    lineTo(0.24f, 0.46f)
                    lineTo(0.72f, 0.46f)
                },
                stroke(white, alpha, 0.10f),
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(0.92f, 0.46f)
                    lineTo(0.68f, 0.29f)
                    lineTo(0.68f, 0.63f)
                    close()
                },
                fill(white, alpha),
            )
        }
        "arrow_circle" -> {
            val arc = stroke(white, alpha, 0.09f)
            canvas.drawArc(RectF(0.16f, 0.16f, 0.84f, 0.84f), 30f, 285f, false, arc)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.90f, 0.18f)
                    lineTo(0.70f, 0.30f)
                    lineTo(0.88f, 0.40f)
                    close()
                },
                fill(white, alpha),
            )
        }

        // ---- Shapes (10) ------------------------------------------------
        "circle" -> canvas.drawCircle(0.5f, 0.5f, 0.34f, stroke(white, alpha, 0.075f))
        "square" -> canvas.drawRoundRect(
            RectF(0.15f, 0.15f, 0.85f, 0.85f),
            0.06f,
            0.06f,
            stroke(white, alpha, 0.075f),
        )
        "triangle" -> canvas.drawPath(
            Path().apply {
                moveTo(0.50f, 0.12f)
                lineTo(0.90f, 0.84f)
                lineTo(0.10f, 0.84f)
                close()
            },
            stroke(white, alpha, 0.075f),
        )
        "diamond" -> canvas.drawPath(
            Path().apply {
                moveTo(0.50f, 0.08f)
                lineTo(0.90f, 0.50f)
                lineTo(0.50f, 0.92f)
                lineTo(0.10f, 0.50f)
                close()
            },
            stroke(white, alpha, 0.075f),
        )
        "star" -> canvas.drawPath(
            fivePointStar(0.5f, 0.49f, 0.41f, 0.18f),
            fill(yellow, alpha),
        )
        "heart" -> canvas.drawPath(heartPath(), fill(red, alpha))
        "hexagon" -> canvas.drawPath(polygonPath(6, 0.5f, 0.5f, 0.40f, -90.0), stroke(white, alpha, 0.075f))
        "ring" -> canvas.drawCircle(0.5f, 0.5f, 0.33f, stroke(white, alpha, 0.12f))
        "bracket" -> {
            val paint = stroke(white, alpha, 0.07f)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.34f, 0.14f)
                    lineTo(0.17f, 0.14f)
                    lineTo(0.17f, 0.86f)
                    lineTo(0.34f, 0.86f)
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(0.66f, 0.14f)
                    lineTo(0.83f, 0.14f)
                    lineTo(0.83f, 0.86f)
                    lineTo(0.66f, 0.86f)
                },
                paint,
            )
        }
        "bubble" -> {
            val paint = fill(white, alpha)
            canvas.drawRoundRect(RectF(0.07f, 0.10f, 0.93f, 0.68f), 0.16f, 0.16f, paint)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.30f, 0.64f)
                    lineTo(0.25f, 0.88f)
                    lineTo(0.47f, 0.64f)
                    close()
                },
                paint,
            )
        }

        // ---- Highlights (6) ---------------------------------------------
        "highlight" -> canvas.drawRoundRect(
            RectF(0.05f, 0.31f, 0.95f, 0.69f),
            0.08f,
            0.08f,
            fill(yellow, alpha * 0.78f),
        )
        "underline" -> canvas.drawRoundRect(
            RectF(0.08f, 0.72f, 0.92f, 0.83f),
            0.055f,
            0.055f,
            fill(white, alpha),
        )
        "marker" -> {
            canvas.save()
            canvas.rotate(-12f, 0.5f, 0.5f)
            canvas.drawRoundRect(
                RectF(0.06f, 0.38f, 0.94f, 0.62f),
                0.05f,
                0.05f,
                fill(yellow, alpha * 0.72f),
            )
            canvas.restore()
        }
        "circle_mark" -> canvas.drawOval(
            RectF(0.10f, 0.15f, 0.90f, 0.85f),
            stroke(red, alpha, 0.055f),
        )
        "box_mark" -> canvas.drawRoundRect(
            RectF(0.09f, 0.15f, 0.91f, 0.85f),
            0.05f,
            0.05f,
            stroke(red, alpha, 0.055f),
        )
        "glow" -> {
            val paint = fill(yellow, alpha).apply {
                shader = RadialGradient(
                    0.5f,
                    0.5f,
                    0.42f,
                    intArrayOf(
                        withAlpha(yellow, alpha * 0.72f),
                        withAlpha(yellow, alpha * 0.28f),
                        0x00000000,
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(0.5f, 0.5f, 0.44f, paint)
        }

        // ---- Frames (6) -------------------------------------------------
        "frame" -> canvas.drawRoundRect(
            RectF(0.07f, 0.14f, 0.93f, 0.86f),
            0.07f,
            0.07f,
            stroke(white, alpha, 0.055f),
        )
        "frame_round" -> canvas.drawRoundRect(
            RectF(0.08f, 0.13f, 0.92f, 0.87f),
            0.20f,
            0.20f,
            stroke(white, alpha, 0.06f),
        )
        "frame_dashed" -> {
            val paint = stroke(white, alpha, 0.06f).apply {
                pathEffect = DashPathEffect(floatArrayOf(0.075f, 0.055f), 0f)
            }
            canvas.drawRoundRect(RectF(0.09f, 0.15f, 0.91f, 0.85f), 0.05f, 0.05f, paint)
        }
        "frame_corners" -> {
            val paint = stroke(white, alpha, 0.07f)
            val from = 0.10f
            val to = 0.90f
            val arm = 0.20f
            // Four L-shaped corners.
            canvas.drawPath(
                Path().apply {
                    moveTo(from, from + arm); lineTo(from, from); lineTo(from + arm, from)
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(to - arm, from); lineTo(to, from); lineTo(to, from + arm)
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(from, to - arm); lineTo(from, to); lineTo(from + arm, to)
                },
                paint,
            )
            canvas.drawPath(
                Path().apply {
                    moveTo(to - arm, to); lineTo(to, to); lineTo(to, to - arm)
                },
                paint,
            )
        }
        "frame_double" -> {
            canvas.drawRoundRect(
                RectF(0.06f, 0.11f, 0.94f, 0.89f),
                0.04f,
                0.04f,
                stroke(white, alpha, 0.045f),
            )
            canvas.drawRoundRect(
                RectF(0.13f, 0.19f, 0.87f, 0.81f),
                0.025f,
                0.025f,
                stroke(white, alpha, 0.045f),
            )
        }
        "frame_polaroid" -> {
            canvas.drawRoundRect(
                RectF(0.08f, 0.10f, 0.92f, 0.90f),
                0.02f,
                0.02f,
                fill(white, alpha),
            )
            canvas.drawRect(
                RectF(0.16f, 0.16f, 0.84f, 0.73f),
                fill(FACE_INK, alpha * 0.85f),
            )
        }

        // ---- Faces (6) --------------------------------------------------
        "smile", "laugh", "wink", "surprised", "sad", "angry" ->
            drawFace(canvas, name, alpha)

        // ---- Symbols (4) ------------------------------------------------
        "check" -> canvas.drawPath(
            Path().apply {
                moveTo(0.17f, 0.52f)
                lineTo(0.41f, 0.76f)
                lineTo(0.83f, 0.25f)
            },
            stroke(white, alpha, 0.115f),
        )
        "cross" -> {
            val paint = stroke(white, alpha, 0.115f)
            canvas.drawLine(0.22f, 0.22f, 0.78f, 0.78f, paint)
            canvas.drawLine(0.78f, 0.22f, 0.22f, 0.78f, paint)
        }
        "spark" -> canvas.drawPath(sparkPath(), fill(white, alpha))
        "quote" -> {
            val paint = fill(white, alpha)
            canvas.drawPath(quoteMark(0.22f), paint)
            canvas.drawPath(quoteMark(0.54f), paint)
        }
    }
}

/** The right-pointing arrow, reused rotated for the other three directions. */
private fun drawArrowRight(canvas: Canvas, tint: Int, alpha: Float) {
    val paint = fill(tint, alpha)
    canvas.drawRoundRect(RectF(0.14f, 0.43f, 0.68f, 0.57f), 0.05f, 0.05f, paint)
    canvas.drawPath(
        Path().apply {
            moveTo(0.64f, 0.28f)
            lineTo(0.92f, 0.50f)
            lineTo(0.64f, 0.72f)
            close()
        },
        paint,
    )
}

/** White face disc with [name]-specific eyes and mouth. */
private fun drawFace(canvas: Canvas, name: String, alpha: Float) {
    val disc = fill(Color.WHITE, alpha)
    val ink = fill(FACE_INK, alpha)
    canvas.drawCircle(0.5f, 0.5f, 0.38f, disc)
    val eyeR = 0.045f
    when (name) {
        "smile" -> {
            canvas.drawCircle(0.36f, 0.42f, eyeR, ink)
            canvas.drawCircle(0.64f, 0.42f, eyeR, ink)
            canvas.drawArc(RectF(0.30f, 0.42f, 0.70f, 0.74f), 20f, 140f, false, stroke(FACE_INK, alpha, 0.045f))
        }
        "laugh" -> {
            // Closed, happy eyes (^ ^) and an open mouth.
            val eye = stroke(FACE_INK, alpha, 0.04f)
            canvas.drawPath(Path().apply { moveTo(0.27f, 0.45f); lineTo(0.35f, 0.37f); lineTo(0.43f, 0.45f) }, eye)
            canvas.drawPath(Path().apply { moveTo(0.57f, 0.45f); lineTo(0.65f, 0.37f); lineTo(0.73f, 0.45f) }, eye)
            canvas.drawPath(
                Path().apply {
                    moveTo(0.30f, 0.57f)
                    cubicTo(0.34f, 0.78f, 0.66f, 0.78f, 0.70f, 0.57f)
                    close()
                },
                ink,
            )
        }
        "wink" -> {
            canvas.drawCircle(0.36f, 0.42f, eyeR, ink)
            canvas.drawLine(0.57f, 0.44f, 0.73f, 0.40f, stroke(FACE_INK, alpha, 0.04f))
            canvas.drawArc(RectF(0.32f, 0.46f, 0.68f, 0.72f), 25f, 130f, false, stroke(FACE_INK, alpha, 0.04f))
        }
        "surprised" -> {
            canvas.drawCircle(0.36f, 0.40f, eyeR, ink)
            canvas.drawCircle(0.64f, 0.40f, eyeR, ink)
            canvas.drawCircle(0.50f, 0.64f, 0.095f, stroke(FACE_INK, alpha, 0.04f))
        }
        "sad" -> {
            canvas.drawCircle(0.36f, 0.40f, eyeR, ink)
            canvas.drawCircle(0.64f, 0.40f, eyeR, ink)
            canvas.drawArc(RectF(0.32f, 0.60f, 0.68f, 0.86f), 200f, 140f, false, stroke(FACE_INK, alpha, 0.04f))
        }
        "angry" -> {
            val line = stroke(FACE_INK, alpha, 0.04f)
            canvas.drawLine(0.28f, 0.33f, 0.44f, 0.40f, line)
            canvas.drawLine(0.56f, 0.40f, 0.72f, 0.33f, line)
            canvas.drawCircle(0.36f, 0.47f, eyeR, ink)
            canvas.drawCircle(0.64f, 0.47f, eyeR, ink)
            canvas.drawArc(RectF(0.33f, 0.64f, 0.67f, 0.88f), 200f, 140f, false, stroke(FACE_INK, alpha, 0.04f))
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

private fun withAlpha(color: Int, alpha: Float): Int =
    (color and 0x00FFFFFF) or
        ((alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255) shl 24)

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

/** Regular polygon with [sides] points, starting at [startDeg]. */
private fun polygonPath(
    sides: Int,
    cx: Float,
    cy: Float,
    radius: Float,
    startDeg: Double,
): Path {
    val path = Path()
    repeat(sides) { index ->
        val angle = Math.toRadians(startDeg + index * (360.0 / sides))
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

/** One opening quotation mark starting at [x] in the unit square. */
private fun quoteMark(x: Float): Path = Path().apply {
    moveTo(x, 0.30f)
    lineTo(x + 0.16f, 0.30f)
    lineTo(x + 0.16f, 0.54f)
    cubicTo(x + 0.16f, 0.70f, x + 0.08f, 0.79f, x - 0.03f, 0.81f)
    lineTo(x - 0.03f, 0.70f)
    cubicTo(x + 0.04f, 0.68f, x + 0.06f, 0.63f, x + 0.06f, 0.54f)
    lineTo(x, 0.54f)
    close()
}
