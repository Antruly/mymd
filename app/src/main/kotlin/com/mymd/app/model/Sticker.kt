package com.mymd.app.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Sticker catalogue and import rules. Pure Kotlin so the validation, the
 * manifest round trip and the built-in id list stay unit-testable
 * (SPEC §7 / issues #6, #18).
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

/** `最近` keeps this many ids, newest first (issue #99). */
const val STICKER_RECENT_LIMIT = 20

/**
 * One library section. [key] is stable on disk, [label] is the Chinese tab.
 * The first five hold bundled vectors; 导入 / 最近 / 收藏 are dynamic tabs
 * backed by project assets and [com.mymd.app.data.StickerPreferences].
 */
enum class StickerCategory(val key: String, val label: String) {
    FACE("face", "表情"),
    ARROW("arrow", "箭头"),
    TAG("tag", "标签"),
    FRAME("frame", "边框"),
    FESTIVAL("festival", "节日"),
    IMPORT("import", "导入"),
    RECENT("recent", "最近"),
    FAVORITE("favorite", "收藏"),
    ;

    /** True for the five categories that contain bundled vector stickers. */
    val hasBuiltins: Boolean
        get() = this == FACE || this == ARROW || this == TAG ||
            this == FRAME || this == FESTIVAL

    companion object {
        fun fromKey(key: String?): StickerCategory? =
            entries.firstOrNull { it.key == key }
    }
}

/** Picker tab order (issue #99): 表情/箭头/标签/边框/节日/导入/最近/收藏. */
val STICKER_CATEGORIES: List<StickerCategory> = StickerCategory.entries.toList()

/** One of the forty built-in vector shapes. */
data class BuiltinSticker(
    val id: String,
    val label: String,
    val category: StickerCategory,
)

private fun sticker(name: String, label: String, category: StickerCategory): BuiltinSticker =
    BuiltinSticker("$BUILTIN_STICKER_PREFIX$name", label, category)

/**
 * The forty built-in stickers grouped into the five bundled categories
 * (issue #99): faces (6), arrows (8), tags (10), frames (6), festival (10).
 * Ids of the original twelve are kept so projects saved before #18/#99 still
 * resolve.
 */
val BUILTIN_STICKERS: List<BuiltinSticker> = listOf(
    // Faces (6)
    sticker("smile", "微笑", StickerCategory.FACE),
    sticker("laugh", "大笑", StickerCategory.FACE),
    sticker("wink", "眨眼", StickerCategory.FACE),
    sticker("surprised", "惊讶", StickerCategory.FACE),
    sticker("sad", "难过", StickerCategory.FACE),
    sticker("angry", "生气", StickerCategory.FACE),
    // Arrows (8)
    sticker("arrow", "箭头", StickerCategory.ARROW),
    sticker("arrow_up", "向上", StickerCategory.ARROW),
    sticker("arrow_down", "向下", StickerCategory.ARROW),
    sticker("arrow_left", "向左", StickerCategory.ARROW),
    sticker("arrow_double", "双向", StickerCategory.ARROW),
    sticker("arrow_curve", "弯箭头", StickerCategory.ARROW),
    sticker("arrow_bend", "折箭头", StickerCategory.ARROW),
    sticker("arrow_circle", "环形箭头", StickerCategory.ARROW),
    // Tags / callouts (10)
    sticker("bubble", "气泡", StickerCategory.TAG),
    sticker("bracket", "括号", StickerCategory.TAG),
    sticker("quote", "引号", StickerCategory.TAG),
    sticker("highlight", "高亮", StickerCategory.TAG),
    sticker("underline", "下划线", StickerCategory.TAG),
    sticker("marker", "马克笔", StickerCategory.TAG),
    sticker("circle_mark", "圈重点", StickerCategory.TAG),
    sticker("box_mark", "框重点", StickerCategory.TAG),
    sticker("check", "对勾", StickerCategory.TAG),
    sticker("cross", "叉号", StickerCategory.TAG),
    // Frames (6)
    sticker("frame", "边框", StickerCategory.FRAME),
    sticker("frame_round", "圆角框", StickerCategory.FRAME),
    sticker("frame_dashed", "虚线框", StickerCategory.FRAME),
    sticker("frame_corners", "四角框", StickerCategory.FRAME),
    sticker("frame_double", "双线框", StickerCategory.FRAME),
    sticker("frame_polaroid", "拍立得", StickerCategory.FRAME),
    // Festival / celebration (10)
    sticker("star", "星标", StickerCategory.FESTIVAL),
    sticker("heart", "爱心", StickerCategory.FESTIVAL),
    sticker("spark", "闪光", StickerCategory.FESTIVAL),
    sticker("glow", "光晕", StickerCategory.FESTIVAL),
    sticker("circle", "圆圈", StickerCategory.FESTIVAL),
    sticker("ring", "圆环", StickerCategory.FESTIVAL),
    sticker("diamond", "菱形", StickerCategory.FESTIVAL),
    sticker("triangle", "三角", StickerCategory.FESTIVAL),
    sticker("square", "方块", StickerCategory.FESTIVAL),
    sticker("hexagon", "六边形", StickerCategory.FESTIVAL),
)

/** Shape names [com.mymd.app.ui.components.drawBuiltinSticker] knows how to draw. */
val BUILTIN_STICKER_SHAPES: Set<String> = setOf(
    "arrow", "arrow_up", "arrow_down", "arrow_left",
    "arrow_double", "arrow_curve", "arrow_bend", "arrow_circle",
    "circle", "square", "triangle", "diamond", "star", "heart",
    "hexagon", "ring", "bracket", "bubble",
    "highlight", "underline", "marker", "circle_mark", "box_mark", "glow",
    "frame", "frame_round", "frame_dashed", "frame_corners",
    "frame_double", "frame_polaroid",
    "smile", "laugh", "wink", "surprised", "sad", "angry",
    "check", "cross", "spark", "quote",
)

private val BUILTIN_BY_ID: Map<String, BuiltinSticker> = BUILTIN_STICKERS.associateBy { it.id }

/** The catalogue entry for [id], or null for files/unknown ids. */
fun builtinSticker(id: String?): BuiltinSticker? = id?.let { BUILTIN_BY_ID[it] }

/** True when [id] names one of the bundled vector stickers. */
fun isBuiltinSticker(id: String?): Boolean = id != null && id in BUILTIN_BY_ID

/** Display name of a built-in sticker id, or null for files/unknown ids. */
fun builtinStickerLabel(id: String?): String? = id?.let { BUILTIN_BY_ID[it]?.label }

/** Category of a built-in id, or null for an imported/unknown key. */
fun builtinStickerCategory(id: String?): StickerCategory? = id?.let { BUILTIN_BY_ID[it]?.category }

/** The drawable/vector name behind a built-in id, e.g. `builtin:heart` → `heart`. */
fun builtinStickerShape(id: String?): String? =
    id?.takeIf { it.startsWith(BUILTIN_STICKER_PREFIX) }
        ?.removePrefix(BUILTIN_STICKER_PREFIX)
        ?.takeIf { it in BUILTIN_STICKER_SHAPES }

/** Built-ins belonging to [category], in catalogue order. */
fun builtinStickersIn(category: StickerCategory): List<BuiltinSticker> =
    BUILTIN_STICKERS.filter { it.category == category }

/**
 * New `最近使用` list after picking [picked]: newest first, deduplicated and
 * capped at [limit]. Non-builtin keys are ignored so a project-specific file
 * path never leaks into the global preference.
 */
fun mergeStickerRecent(
    existing: List<String>,
    picked: String,
    limit: Int = STICKER_RECENT_LIMIT,
): List<String> {
    val valid = existing.filter { isBuiltinSticker(it) }.distinct()
    if (!isBuiltinSticker(picked)) return valid.take(limit)
    return (listOf(picked) + valid.filterNot { it == picked }).take(limit)
}

/** Adds/removes [id] from the favourite set; unknown ids are ignored. */
fun toggleStickerFavorite(existing: Set<String>, id: String): Set<String> = when {
    id in existing -> existing - id
    isBuiltinSticker(id) -> existing + id
    else -> existing
}

/**
 * The on-disk library manifest. The catalogue is compiled in, but the same
 * JSON shape is used by the unit tests (and future custom libraries) to prove
 * every id/category pair parses before it reaches the picker.
 */
object StickerManifest {

    const val VERSION = 1

    fun encode(stickers: List<BuiltinSticker> = BUILTIN_STICKERS): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("stickers", JSONArray().apply {
            stickers.forEach { sticker ->
                put(JSONObject().apply {
                    put("id", sticker.id)
                    put("label", sticker.label)
                    put("category", sticker.category.key)
                })
            }
        })
        return root.toString()
    }

    /** Null when [text] is malformed or uses an unknown schema version. */
    fun decode(text: String): List<BuiltinSticker>? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("version", 0) != VERSION) return null
        val array = root.optJSONArray("stickers") ?: return null
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            val label = item.optString("label")
            val category = StickerCategory.fromKey(item.optString("category"))
                ?: return@mapNotNull null
            if (id.isBlank()) null else BuiltinSticker(id, label, category)
        }
    }.getOrNull()
}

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

    /** Badge shown on animated imports (issue #18). */
    const val ANIMATED_BADGE = "动图·首帧"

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

    /**
     * Number of frames in [bytes] when it is a GIF/WebP, from the container's
     * block structure (0 when the bytes are not that format). Used as the
     * pre-API-28 animation check; pure so it is unit-testable.
     */
    fun frameCount(bytes: ByteArray, extension: String?): Int = when (extension) {
        "gif" -> gifFrameCount(bytes)
        "webp" -> webpFrameCount(bytes)
        else -> 0
    }

    /** Walks GIF blocks counting image descriptors (0x2C). */
    private fun gifFrameCount(bytes: ByteArray): Int {
        if (bytes.size < 13 || String(bytes, 0, 3, Charsets.US_ASCII) != "GIF") return 0
        val packed = bytes[10].toInt() and 0xFF
        var pos = 13
        if (packed and 0x80 != 0) pos += 3 * (1 shl ((packed and 0x07) + 1))
        var frames = 0
        while (pos < bytes.size) {
            when (bytes[pos].toInt() and 0xFF) {
                0x3B -> break
                0x21 -> { // Extension: label + sub-blocks.
                    pos++
                    if (pos >= bytes.size) break
                    pos++
                    pos = skipSubBlocks(bytes, pos)
                }
                0x2C -> { // Image descriptor (+ local colour table + LZW data).
                    frames++
                    if (pos + 10 > bytes.size) break
                    val imagePacked = bytes[pos + 9].toInt() and 0xFF
                    pos += 10
                    if (imagePacked and 0x80 != 0) {
                        pos += 3 * (1 shl ((imagePacked and 0x07) + 1))
                    }
                    pos++ // LZW minimum code size
                    pos = skipSubBlocks(bytes, pos)
                }
                else -> return frames
            }
        }
        return frames
    }

    /** Skips a chain of GIF data sub-blocks, returning the next block offset. */
    private fun skipSubBlocks(bytes: ByteArray, start: Int): Int {
        var pos = start
        while (pos < bytes.size) {
            val size = bytes[pos].toInt() and 0xFF
            pos++
            if (size == 0) return pos
            pos += size
        }
        return pos
    }

    /** Counts WebP `ANMF` chunks; an animation needs at least two. */
    private fun webpFrameCount(bytes: ByteArray): Int {
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return 0
        var pos = 12
        var frames = 0
        while (pos + 8 <= bytes.size) {
            val fourCc = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = (bytes[pos + 4].toInt() and 0xFF) or
                ((bytes[pos + 5].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 6].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 7].toInt() and 0xFF) shl 24)
            if (fourCc == "ANMF") frames++
            pos += 8 + size + (size and 1)
        }
        return frames
    }
}
