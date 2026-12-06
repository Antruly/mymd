package com.mymd.app.model

import kotlin.math.roundToInt

/**
 * One imported colour LUT, expanded to a cube (issue #84). [rgb] is
 * `size * size * size * 3` bytes, red varying fastest, then green, then blue,
 * so it uploads directly as a `GL_RGB8` 3D texture. [hash] names the cached
 * copy on disk.
 */
data class LutCube(
    val hash: String,
    val size: Int,
    val rgb: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is LutCube && other.hash == hash && other.size == size

    override fun hashCode(): Int = 31 * hash.hashCode() + size
}

/** A refusal or a parsed cube; [error] is already a user-facing Chinese line. */
data class LutParseResult(val cube: LutCube?, val error: String? = null) {
    val ok: Boolean get() = cube != null && error == null
}

/**
 * Parser for Adobe `.cube` files (issue #84), pure JVM so
 * `testDebugUnitTest` covers the format. Both `LUT_1D_SIZE` and
 * `LUT_3D_SIZE` are accepted at 17, 33 and 64; a 1D table is resampled to an
 * equivalent cube so the GL shader has one code path for every LUT.
 */
object LutCubeParser {

    /** Largest accepted file, checked before parsing (issue #84: 4 MB). */
    const val MAX_FILE_BYTES = 4L * 1024 * 1024

    /** Cube edge lengths the importer accepts. */
    val ALLOWED_SIZES = setOf(17, 33, 64)

    /**
     * Parses [text] (the whole `.cube` file). [hash] is the content hash the
     * store already computed; blank hashes are rejected so the cache name is
     * never derived from the file name.
     */
    fun parse(text: String, hash: String): LutParseResult {
        if (hash.isBlank()) return LutParseResult(null, "LUT 文件为空")
        var edge = 0
        var is1d = false
        var declaredRows = 0
        val values = ArrayList<Float>(1024)
        for (rawLine in text.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase()
            when {
                upper.startsWith("TITLE") -> Unit
                upper.startsWith("LUT_1D_SIZE") -> {
                    is1d = true
                    edge = line.substringAfter("LUT_1D_SIZE").trim().toIntOrNull() ?: 0
                }
                upper.startsWith("LUT_3D_SIZE") -> {
                    is1d = false
                    edge = line.substringAfter("LUT_3D_SIZE").trim().toIntOrNull() ?: 0
                }
                upper.startsWith("DOMAIN_MIN") || upper.startsWith("DOMAIN_MAX") -> Unit
                else -> {
                    val parts = line.split(Regex("""\s+"""))
                    if (parts.size != 3) {
                        return LutParseResult(null, "LUT 数据行格式不正确：$line")
                    }
                    val r = parts[0].toFloatOrNull()
                    val g = parts[1].toFloatOrNull()
                    val b = parts[2].toFloatOrNull()
                    if (r == null || g == null || b == null) {
                        return LutParseResult(null, "LUT 数据行格式不正确：$line")
                    }
                    values += r
                    values += g
                    values += b
                    declaredRows++
                }
            }
        }
        if (edge !in ALLOWED_SIZES) {
            return LutParseResult(
                null,
                "仅支持 17/33/64 尺寸的 LUT（当前 ${if (edge > 0) edge else "未知"}）",
            )
        }
        val expected = if (is1d) edge else edge * edge * edge
        if (declaredRows != expected) {
            return LutParseResult(
                null,
                "LUT 数据条数不符：需要 $expected，实际 $declaredRows",
            )
        }
        return if (is1d) {
            LutParseResult(LutCube(hash, edge, resample1d(values, edge)))
        } else {
            LutParseResult(LutCube(hash, edge, toBytes(values)))
        }
    }

    /** Expands a 1D table to a cube by evaluating each channel independently. */
    private fun resample1d(values: List<Float>, size: Int): ByteArray {
        fun table(channel: Int): FloatArray =
            FloatArray(size) { i -> values[i * 3 + channel] }

        val reds = table(0)
        val greens = table(1)
        val blues = table(2)
        val out = ByteArray(size * size * size * 3)
        var index = 0
        for (b in 0 until size) {
            val bv = b.toFloat() / (size - 1)
            for (g in 0 until size) {
                val gv = g.toFloat() / (size - 1)
                for (r in 0 until size) {
                    val rv = r.toFloat() / (size - 1)
                    out[index++] = toByte(evaluate(reds, rv))
                    out[index++] = toByte(evaluate(greens, gv))
                    out[index++] = toByte(evaluate(blues, bv))
                }
            }
        }
        return out
    }

    /** Linear interpolation into a 1D table indexed by normalised input. */
    private fun evaluate(table: FloatArray, value: Float): Float {
        val clamped = value.coerceIn(0f, 1f)
        val position = clamped * (table.size - 1)
        val low = position.toInt().coerceAtMost(table.size - 1)
        val high = (low + 1).coerceAtMost(table.size - 1)
        val fraction = position - low
        return table[low] * (1f - fraction) + table[high] * fraction
    }

    /** Clamps a 0..1 LUT sample into one byte; NaN becomes 0. */
    private fun toByte(value: Float): Byte =
        (value.coerceIn(0f, 1f) * 255f).roundToInt().toByte()

    /** `.cube` rows are already in red-fastest order, matching the texture. */
    private fun toBytes(values: List<Float>): ByteArray {
        val out = ByteArray(values.size)
        values.forEachIndexed { index, value -> out[index] = toByte(value) }
        return out
    }
}
