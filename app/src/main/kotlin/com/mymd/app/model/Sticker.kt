package com.mymd.app.model

/**
 * Sticker catalogue and import rules. Pure Kotlin so the validation and the
 * built-in id round trip stay unit-testable (SPEC §7 / issue #6).
 */

/** Bundled stickers are referenced by `stickerAsset` as `builtin:<name>`. */
const val BUILTIN_STICKER_PREFIX = "builtin:"

/** Default sticker edge as a fraction of the frame width (SPEC §7, issue #6). */
const val STICKER_SIZE_FRACTION = 0.25f

/** Gap between the frame's top edge and the sticker when it is first added. */
const val STICKER_TOP_MARGIN_FRACTION = 0.06f

/** Scale range shared by the preview handles and the exporter. */
const val MIN_STICKER_SCALE = 0.15f
const val MAX_STICKER_SCALE = 3f

/** One of the twelve built-in vector shapes. */
data class BuiltinSticker(val id: String, val label: String)

/** The twelve built-in stickers, in picker order (SPEC §7). */
val BUILTIN_STICKERS: List<BuiltinSticker> = listOf(
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}arrow", "箭头"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}circle", "圆圈"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}highlight", "高亮"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}frame", "边框"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}star", "星标"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}heart", "爱心"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}check", "对勾"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}cross", "叉号"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}spark", "闪光"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}underline", "下划线"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}bracket", "括号"),
    BuiltinSticker("${BUILTIN_STICKER_PREFIX}bubble", "气泡"),
)

private val BUILTIN_BY_ID: Map<String, BuiltinSticker> = BUILTIN_STICKERS.associateBy { it.id }

/** True when [id] names one of the bundled vector stickers. */
fun isBuiltinSticker(id: String?): Boolean = id != null && id in BUILTIN_BY_ID

/** Display name of a built-in sticker id, or null for files/unknown ids. */
fun builtinStickerLabel(id: String?): String? = id?.let { BUILTIN_BY_ID[it]?.label }

/** A clip is a sticker when it references either a bundled id or an image. */
fun Clip.isStickerClip(): Boolean = stickerAsset != null || stickerPath != null

/** The image/catalogue key a clip draws: bundled id first, then file path. */
fun Clip.stickerKey(): String? = stickerAsset ?: stickerPath

/** Edge length of a sticker square in frame pixels, matching export. */
fun stickerSidePx(frameWidth: Float, scale: Float): Float =
    frameWidth.coerceAtLeast(1f) * STICKER_SIZE_FRACTION *
        scale.coerceIn(MIN_STICKER_SCALE, MAX_STICKER_SCALE)

/**
 * Placement for a freshly added sticker: centred horizontally, near the top
 * edge, at the default 25 % frame width. [width]/[height] are project pixels.
 */
fun defaultStickerTransform(
    width: Int,
    height: Int,
    scale: Float = 1f,
): Transform {
    val w = width.coerceAtLeast(1).toFloat()
    val h = height.coerceAtLeast(1).toFloat()
    val side = stickerSidePx(w, scale)
    val centerY = h * STICKER_TOP_MARGIN_FRACTION + side / 2f
    return Transform(
        scale = scale,
        x = 0f,
        y = (centerY / h - 0.5f).coerceIn(-0.49f, 0.49f),
    )
}

/** Import rules for sticker images (SPEC §7). */
object StickerImportRules {

    /** 8 MB, the largest sticker file accepted from SAF. */
    const val MAX_BYTES: Long = 8L * 1024L * 1024L

    /** Formats accepted from the document picker. */
    val SUPPORTED_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif")

    /** Exact messages shown to the user; keep them in one place. */
    const val REASON_FORMAT = "格式不支持"
    const val REASON_SIZE = "超过 8 MB"
    const val REASON_READ = "读取失败"
    const val ANIMATED_NOTE = "动图按首帧处理"

    /** Lower-case extension of [name], or null when it has none. */
    fun extensionOf(name: String?): String? {
        val ext = name
            ?.substringAfterLast('/')
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.trim()
        return ext?.takeIf { it.isNotEmpty() }
    }

    /** Maps a SAF MIME type to an accepted extension when the name has none. */
    fun extensionForMime(mime: String?): String? = when (mime?.lowercase()) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> null
    }

    /**
     * Null when the file may be imported, otherwise the user-facing reason.
     * Format is checked first so a 9 MB BMP says 格式不支持 rather than
     * 超过 8 MB. A negative size means the provider did not report one; the
     * copy itself enforces the limit.
     */
    fun rejection(extension: String?, sizeBytes: Long): String? = when {
        extension == null || extension !in SUPPORTED_EXTENSIONS -> REASON_FORMAT
        sizeBytes > MAX_BYTES -> REASON_SIZE
        else -> null
    }

    /** True for the formats that can carry an animation. */
    fun canAnimate(extension: String?): Boolean =
        extension == "gif" || extension == "webp"
}
