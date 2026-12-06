package com.mymd.app.render

import kotlin.math.cos
import kotlin.math.sin

/**
 * Column-major 4×4 matrices for the GL compositor.
 *
 * All matrices are stored the way `glUniformMatrix4fv(..., transpose = false)`
 * expects them, so they can be handed to OpenGL unchanged. Positions are
 * normalised device coordinates on the frame: `(-1, -1)` is the bottom-left
 * corner and `(1, 1)` the top-right, i.e. one unit is half the frame.
 *
 * Pure Kotlin (no Android imports) so the math is unit-testable on the JVM.
 */
object GlMatrix {

    /** The 4×4 identity. */
    fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    /**
     * `T(x, y) · R(rotationDeg) · S(scaleX, scaleY)` for the unit quad that spans
     * `[-1, 1]` frame space. Rotation and scale happen around the frame centre,
     * then the result is translated by [x]/[y] (also in `[-1, 1]` units, so
     * `x = 0.5` moves the centre to the midpoint of the right half).
     */
    fun modelMatrix(
        x: Float,
        y: Float,
        scaleX: Float,
        scaleY: Float,
        rotationDeg: Float,
    ): FloatArray {
        val radians = Math.toRadians(rotationDeg.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        return floatArrayOf(
            c * scaleX, s * scaleX, 0f, 0f,
            -s * scaleY, c * scaleY, 0f, 0f,
            0f, 0f, 1f, 0f,
            x, y, 0f, 1f,
        )
    }

    /**
     * Letterbox/pillarbox fit of a `sourceWidth × sourceHeight` image into a
     * `frameWidth × frameHeight` frame, returned as an NDC projection matrix.
     *
     * The image is scaled by the smaller axis ratio, so no distortion occurs and
     * one axis fills the frame exactly. The result is centred: no translation.
     */
    fun fitMatrix(
        sourceWidth: Int,
        sourceHeight: Int,
        frameWidth: Int,
        frameHeight: Int,
    ): FloatArray {
        if (sourceWidth <= 0 || sourceHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) {
            return identity()
        }
        val scale = minOf(
            frameWidth.toFloat() / sourceWidth,
            frameHeight.toFloat() / sourceHeight,
        )
        val scaleX = sourceWidth * scale / frameWidth
        val scaleY = sourceHeight * scale / frameHeight
        return floatArrayOf(
            scaleX, 0f, 0f, 0f,
            0f, scaleY, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    /**
     * Like [modelMatrix], but [rotationDeg] is applied in *pixel* space rather
     * than in NDC. A frame is not square, so rotating an NDC quad bends right
     * angles; this builds `A · R · S` where the quad is first scaled to
     * `widthPx × heightPx`, rotated isotropically, then mapped to NDC. Use it
     * whenever a layer must turn without shearing (stickers, text, photos).
     */
    fun pixelMatrix(
        frameWidth: Int,
        frameHeight: Int,
        widthPx: Float,
        heightPx: Float,
        rotationDeg: Float,
    ): FloatArray {
        if (frameWidth <= 0 || frameHeight <= 0) return identity()
        val scalePx = floatArrayOf(
            widthPx / 2f, 0f, 0f, 0f,
            0f, heightPx / 2f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val toNdc = floatArrayOf(
            2f / frameWidth, 0f, 0f, 0f,
            0f, 2f / frameHeight, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val rotated = multiply(rotationMatrix(rotationDeg), scalePx)
        return multiply(toNdc, rotated)
    }

    /** Pure rotation in whatever space its input lives in. */
    fun rotationMatrix(rotationDeg: Float): FloatArray {
        val radians = Math.toRadians(rotationDeg.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        return floatArrayOf(
            c, s, 0f, 0f,
            -s, c, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    /** Returns `a · b` (apply [b] first, then [a]), both column-major. */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        require(a.size == 16 && b.size == 16) { "4x4 matrices expected" }
        val out = FloatArray(16)
        multiplyInto(out, a, b)
        return out
    }

    /**
     * `out = a · b`, written into [out] without allocating (issue #85). [out]
     * may alias neither [a] nor [b].
     */
    fun multiplyInto(out: FloatArray, a: FloatArray, b: FloatArray) {
        require(a.size == 16 && b.size == 16 && out.size == 16) {
            "4x4 matrices expected"
        }
        require(out !== a && out !== b) { "out must be a distinct buffer" }
        for (column in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[k * 4 + row] * b[column * 4 + k]
                }
                out[column * 4 + row] = sum
            }
        }
    }

    /** Transforms the 2D point `(x, y)` and returns homogeneous `(x', y', z', w')`. */
    fun mapPoint(matrix: FloatArray, x: Float, y: Float): FloatArray {
        require(matrix.size == 16) { "4x4 matrix expected" }
        return floatArrayOf(
            matrix[0] * x + matrix[4] * y + matrix[12],
            matrix[1] * x + matrix[5] * y + matrix[13],
            matrix[2] * x + matrix[6] * y + matrix[14],
            matrix[3] * x + matrix[7] * y + matrix[15],
        )
    }
}
