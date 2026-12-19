package com.mymd.app.model

import com.mymd.app.edit.ExportCodec
import com.mymd.app.edit.ExportEncoder
import com.mymd.app.edit.ExportResolution
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.normalized
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/** Default timeline zoom, in pixels per second of timeline time. */
const val DEFAULT_ZOOM_PX_PER_SEC = 80f
const val MIN_ZOOM_PX_PER_SEC = 20f
const val MAX_ZOOM_PX_PER_SEC = 640f

/** Shortest clip a trim or split may leave behind (spec §3, §5.2). */
const val MIN_CLIP_MS = 100L

/**
 * Slowest and fastest playback a clip accepts (EDITOR-SPEC §5.3). Raised from
 * 0.25–4× to 0.1–8× for the 曲线变速 editor (issue #70); the regular slider
 * still exposes the 0.25–4× presets.
 */
const val MIN_CLIP_SPEED = MIN_CURVE_SPEED
const val MAX_CLIP_SPEED = MAX_CURVE_SPEED

/** Lower/upper bounds of the regular 变速 slider (EDITOR-SPEC §5.3). */
const val REGULAR_MIN_SPEED = 0.25f
const val REGULAR_MAX_SPEED = 4f

/** Longest audio fade the inspector accepts (spec §10: 0–5 s). */
const val MAX_FADE_MS = 5_000

/** Mixer fader range per track: 0–200 % (issue #106). */
const val MAX_TRACK_VOLUME = 2f

/**
 * 调节 panel values (issue #68). Rendered by the GL compositor in one
 * fragment-shader pass for both preview and export (issue #71). Each field is
 * in -100..100 where 0 is neutral; [sharpen] only uses 0..100 in the panel.
 */
data class ColorAdjust(
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val warmth: Int = 0,
    val sharpen: Int = 0,
) {
    val isNeutral: Boolean
        get() = brightness == 0 && contrast == 0 && saturation == 0 &&
            warmth == 0 && sharpen == 0

    /** Clamps every field to the panel's -100..100 range. */
    fun normalized(): ColorAdjust = ColorAdjust(
        brightness.coerceIn(MIN_VALUE, MAX_VALUE),
        contrast.coerceIn(MIN_VALUE, MAX_VALUE),
        saturation.coerceIn(MIN_VALUE, MAX_VALUE),
        warmth.coerceIn(MIN_VALUE, MAX_VALUE),
        sharpen.coerceIn(MIN_VALUE, MAX_VALUE),
    )

    companion object {
        const val MIN_VALUE = -100
        const val MAX_VALUE = 100
        val RANGE = MIN_VALUE.toFloat()..MAX_VALUE.toFloat()
    }
}

/**
 * 色度抠图 settings of one video / PIP clip (issue #101).
 *
 * [keyColor] is a packed `0xRRGGBB` colour; [strength], [shadow] and [spill]
 * are the panel's 0–100 slider values. The YUV-distance keying and spill
 * suppression live in the shared GL layer shader, so preview and export run
 * the exact same implementation. A clip with a non-null [ChromaKey] has
 * 抠图 enabled; the panel turns it off by clearing the field.
 */
data class ChromaKey(
    val keyColor: Int = DEFAULT_KEY_COLOR,
    val strength: Int = DEFAULT_STRENGTH,
    val shadow: Int = DEFAULT_SHADOW,
    val spill: Int = DEFAULT_SPILL,
) {
    /** Strength 0 keys nothing; every other value enables the shader pass. */
    val isActive: Boolean get() = strength > 0

    /** Clamps the colour to RGB and every slider to the 0–100 panel range. */
    fun normalized(): ChromaKey = ChromaKey(
        keyColor = keyColor and 0x00FFFFFF,
        strength = strength.coerceIn(MIN_VALUE, MAX_VALUE),
        shadow = shadow.coerceIn(MIN_VALUE, MAX_VALUE),
        spill = spill.coerceIn(MIN_VALUE, MAX_VALUE),
    )

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        const val DEFAULT_KEY_COLOR = 0x00FF00
        const val DEFAULT_STRENGTH = 50
        const val DEFAULT_SHADOW = 30
        const val DEFAULT_SPILL = 50
        val RANGE = MIN_VALUE.toFloat()..MAX_VALUE.toFloat()
    }
}

/**
 * 美颜 settings of one visual clip (issue #103): 磨皮 / 美白 / 红润.
 *
 * All three are 0–100 slider values. There is no face-detection model in the
 * app, so the GL shader applies the settings to the whole picture (global
 * beauty) — the panel subtitle says so. The offline shader is a local
 * edge-preserving smoothing approximation plus tone/colour lifts; preview and
 * GL export run the exact same implementation via the plan's resolved values.
 * A clip with a non-null [Beauty] has 美颜 enabled; the panel turns it off by
 * clearing the field (the 关 preset).
 */
data class Beauty(
    val smooth: Int = DEFAULT_SMOOTH,
    val whiten: Int = DEFAULT_WHITEN,
    val rosy: Int = DEFAULT_ROSY,
) {
    /** True when every slider is at zero, so the shader pass can be skipped. */
    val isNeutral: Boolean
        get() = smooth == 0 && whiten == 0 && rosy == 0

    /** Clamps every slider to the panel's 0–100 range. */
    fun normalized(): Beauty = Beauty(
        smooth = smooth.coerceIn(MIN_VALUE, MAX_VALUE),
        whiten = whiten.coerceIn(MIN_VALUE, MAX_VALUE),
        rosy = rosy.coerceIn(MIN_VALUE, MAX_VALUE),
    )

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        const val DEFAULT_SMOOTH = 0
        const val DEFAULT_WHITEN = 0
        const val DEFAULT_ROSY = 0
        val RANGE = MIN_VALUE.toFloat()..MAX_VALUE.toFloat()
    }
}

/** The four 美颜 presets (issue #103): 关 / 低 / 中 / 高. */
enum class BeautyPreset(val label: String, val levels: Beauty) {
    OFF("关", Beauty(0, 0, 0)),
    LOW("低", Beauty(25, 25, 20)),
    MEDIUM("中", Beauty(50, 50, 40)),
    HIGH("高", Beauty(80, 80, 65)),
    ;

    companion object {
        /** Nearest preset whose values equal [beauty], or null for a custom mix. */
        fun match(beauty: Beauty?): BeautyPreset? {
            val current = (beauty ?: Beauty()).normalized()
            return entries.firstOrNull { it.levels == current }
        }
    }
}

/**
 * 变声 presets of one audible clip (issue #104). All six are rendered by
 * local ffmpeg filters on export only; ExoPlayer preview plays the dry
 * source, as stated in the panel. No cloud model or network asset is used.
 */
enum class VoicePreset(val label: String) {
    UNCLE("大叔"),
    LOLI("萝莉"),
    ROBOT("机器人"),
    REVERB("混响"),
    ECHO("回声"),
    SPEED("变速"),
    ;

    companion object {
        fun from(name: String?): VoicePreset? =
            entries.firstOrNull { it.name == name }
    }
}

/**
 * 降噪 levels (issue #104) mapped to ffmpeg `afftdn` parameters. The offline
 * spectral filter needs no trained model; the panel says so.
 */
enum class DenoisePreset(val label: String, val nr: Int, val nf: Int) {
    WEAK("弱", nr = 6, nf = -35),
    MEDIUM("中", nr = 12, nf = -28),
    STRONG("强", nr = 18, nf = -22),
    ;

    companion object {
        fun from(name: String?): DenoisePreset? =
            entries.firstOrNull { it.name == name }
    }
}

/**
 * 画布背景 (issue #102): what fills the part of the project frame a
 * letterboxed source leaves empty. Shown only when the current material's
 * aspect ratio differs from the project frame's. [BLUR] samples the current
 * frame filled (cover) to the canvas and runs the compositor's local Gaussian
 * approximation; [GRADIENT] is a top-to-bottom linear gradient between
 * [CanvasBackground.gradientStart] and [CanvasBackground.gradientEnd].
 */
enum class CanvasBackgroundMode(val label: String) {
    SOLID("纯色"),
    BLUR("模糊"),
    GRADIENT("渐变"),
}

data class CanvasBackground(
    val mode: CanvasBackgroundMode = CanvasBackgroundMode.SOLID,
    /** Solid colour, packed ARGB. */
    val color: Int = DEFAULT_COLOR,
    /** Top colour of the gradient. */
    val gradientStart: Int = DEFAULT_GRADIENT_START,
    /** Bottom colour of the gradient. */
    val gradientEnd: Int = DEFAULT_GRADIENT_END,
    /** Blur slider 0..100; [com.mymd.app.render.RenderPlanBuilder] maps it to px. */
    val blurRadius: Int = DEFAULT_BLUR_RADIUS,
) {
    /** Default solid black equals the old clear colour, so it needs no draw op. */
    val isCustomized: Boolean
        get() = mode != CanvasBackgroundMode.SOLID || color != DEFAULT_COLOR

    fun normalized(): CanvasBackground = copy(
        color = color or OPAQUE,
        gradientStart = gradientStart or OPAQUE,
        gradientEnd = gradientEnd or OPAQUE,
        blurRadius = blurRadius.coerceIn(MIN_BLUR_RADIUS, MAX_BLUR_RADIUS),
    )

    companion object {
        const val OPAQUE = 0xFF000000.toInt()
        const val DEFAULT_COLOR = OPAQUE
        const val DEFAULT_GRADIENT_START = 0xFF0F2027.toInt()
        const val DEFAULT_GRADIENT_END = 0xFF2C5364.toInt()
        const val DEFAULT_BLUR_RADIUS = 40
        const val MIN_BLUR_RADIUS = 0
        const val MAX_BLUR_RADIUS = 100
        val BLUR_RANGE = MIN_BLUR_RADIUS.toFloat()..MAX_BLUR_RADIUS.toFloat()
    }
}

/**
 * The 比例 presets offered by the project tool row (issue #68). [ORIGINAL]
 * restores the dimensions the project was created with; the others set a
 * fixed frame that preview and export both read from `Project.width/height`.
 */
enum class ProjectAspect(val label: String, val frameWidth: Int, val frameHeight: Int) {
    ORIGINAL("原始", 0, 0),
    PORTRAIT_9_16("9:16", 1080, 1920),
    LANDSCAPE_16_9("16:9", 1920, 1080),
    SQUARE_1_1("1:1", 1080, 1080),
    STANDARD_4_3("4:3", 1440, 1080),
}

/** One multitrack editing project. Times are milliseconds on the timeline. */
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val width: Int = 1080,
    val height: Int = 1920,
    /** Dimensions the project started with; 比例 → 原始 restores these. */
    val originalWidth: Int = width,
    val originalHeight: Int = height,
    val fps: Int = 30,
    val tracks: List<Track> = emptyList(),
    /**
     * 调节 values (issue #68). Stored now, rendered by V2-3; never silently
     * dropped from an old file.
     */
    val colorAdjust: ColorAdjust = ColorAdjust(),
    /** Last playhead position; restored when the project is reopened. */
    val playheadMs: Long = 0L,
    /** Persisted horizontal zoom of the timeline strip. */
    val zoomPxPerSec: Float = DEFAULT_ZOOM_PX_PER_SEC,
    /** `磁吸` toggle: whether clip drags snap to targets. */
    val snapEnabled: Boolean = true,
    /** `闭合空隙`: deleting a clip shifts the following clips left (spec §3). */
    val rippleDelete: Boolean = false,
    /** Preview share of the editor height, 0.30..0.70 (SPEC §2.2). */
    val previewRatio: Float = 0.45f,
    /** Pause playback while the ruler is being scrubbed (SPEC §4.3). */
    val pauseOnScrub: Boolean = true,
    /** Last export preset chosen for this project (SPEC §13.1, issue #21). */
    val exportSettings: ExportSettings = ExportSettings(),
    /**
     * `原声` switch (EDITOR-SPEC §10, issue #19): when false every video clip's
     * own audio is muted while AUDIO tracks keep playing.
     */
    val originalAudio: Boolean = true,
    /** Beat ruler above the timeline (EDITOR-SPEC §11, issue #20). */
    val showBeats: Boolean = false,
    /** Persisted timeline markers (issue #105); beat markers drive the ruler. */
    val markers: List<Marker> = emptyList(),
    /** Beat zoom pulse toggle (issue #105), evaluated in RenderPlanBuilder. */
    val beatPulse: Boolean = false,
    /**
     * `代理预览` (issue #22): auto (true) uses a generated 540p proxy when one
     * exists; false always previews the original source. Export ignores it.
     */
    val proxyPreview: Boolean = true,
    /**
     * When the project last produced a successful export (issue #32). Null
     * makes it a 草稿 on the workbench; old projects load as drafts until
     * they are exported again.
     */
    val exportedAt: Long? = null,
    /** 画布背景 (issue #102): colour / blur / gradient behind letterboxed media. */
    val canvasBackground: CanvasBackground = CanvasBackground(),
)

/**
 * Applies a 比例 preset (issue #68). 原始 restores the dimensions recorded at
 * creation, the presets set a fixed frame. Stored transform offsets are
 * normalised, so they survive the new frame.
 */
fun Project.withAspect(aspect: ProjectAspect): Project = when (aspect) {
    ProjectAspect.ORIGINAL -> copy(
        width = originalWidth.coerceAtLeast(2),
        height = originalHeight.coerceAtLeast(2),
    )
    else -> copy(width = aspect.frameWidth, height = aspect.frameHeight)
}

/** The preset matching the current frame; 原始 when none does. */
fun Project.currentAspect(): ProjectAspect =
    ProjectAspect.entries.firstOrNull {
        it != ProjectAspect.ORIGINAL &&
            it.frameWidth == width &&
            it.frameHeight == height
    } ?: ProjectAspect.ORIGINAL

/**
 * Track kinds. EFFECT and FILTER (issue #84) hold no media of their own: each
 * item is a time range that applies an effect to every layer drawn below it.
 */
enum class TrackKind { VIDEO, AUDIO, TEXT, STICKER, EFFECT, FILTER }

/**
 * Default name of the [index]-th track of [kind] counted from the bottom of
 * the list, so the base video track is V1 and a track added above it is V2.
 * Numbers are per kind, never global (issue #52).
 */
fun defaultTrackName(kind: TrackKind, index: Int): String = when (kind) {
    TrackKind.VIDEO -> "V${index + 1}"
    TrackKind.AUDIO -> "A${index + 1}"
    TrackKind.TEXT -> "文字 ${index + 1}"
    TrackKind.STICKER -> "贴纸 ${index + 1}"
    TrackKind.EFFECT -> "特效 ${index + 1}"
    TrackKind.FILTER -> "滤镜 ${index + 1}"
}

/**
 * One track. [visible] hides its pixels in the preview; [locked] blocks drag
 * and trim but still allows selection. List order is compositing order: the
 * first track is drawn on top.
 */
data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip>,
    val muted: Boolean = false,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val name: String? = null,
    /** Mixer fader 0..2, applied on top of clip volume in export (#106). */
    val volume: Float = 1f,
    /**
     * Mixer solo is a monitoring-only flag (issue #106): it is persisted and
     * shown in the 混音 panel but deliberately ignored by every export path.
     */
    val solo: Boolean = false,
)

/**
 * The twelve 混合 modes offered by the 混合 panel (issue #71). [shaderId] is
 * the `uMode` uniform of the compositor's blend shader; the render plan and
 * both render paths consume the same enum, so preview and export cannot
 * diverge. The formulas are written out in `docs/BLEND-MODES.md`.
 */
enum class BlendMode(val label: String, val shaderId: Int) {
    NORMAL("正常", 0),
    MULTIPLY("正片叠底", 1),
    SCREEN("滤色", 2),
    OVERLAY("叠加", 3),
    SOFT_LIGHT("柔光", 4),
    HARD_LIGHT("强光", 5),
    LIGHTEN("变亮", 6),
    DARKEN("变暗", 7),
    DIFFERENCE("差值", 8),
    EXCLUSION("排除", 9),
    HUE("色相", 10),
    COLOR("颜色", 11),
    ;

    companion object {
        /** Enum by stored name; unknown or missing values fall back to 正常. */
        fun from(name: String?): BlendMode =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/** One of the four 蒙版 shapes (issue #71). [shaderId] is `uMaskShape`. */
enum class MaskShape(val label: String, val shaderId: Int) {
    NONE("无", 0),
    LINEAR("线性", 1),
    RECTANGLE("矩形", 2),
    CIRCLE("圆形", 3),
    HEART("爱心", 4),
    ;

    companion object {
        fun from(name: String?): MaskShape =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}

/**
 * A per-layer 蒙版 (issue #71). [feather] is 0–100 **pixels of the layer's
 * destination height**, so the soft edge keeps its physical size whatever the
 * layer scale. The shape is resolved in the layer's own quad, so a moved,
 * scaled or rotated layer masks in its own space and preview/export agree by
 * construction. Animatable later through keyframes; the shader receives the
 * evaluated values as uniforms.
 */
data class MaskSpec(
    val shape: MaskShape = MaskShape.NONE,
    val feather: Float = 0f,
    val invert: Boolean = false,
) {
    val isActive: Boolean get() = shape != MaskShape.NONE

    /** Feather clamped to the panel's 0–100 px range. */
    fun normalized(): MaskSpec = copy(
        feather = if (feather.isFinite()) feather.coerceIn(0f, MAX_FEATHER_PX) else 0f,
    )

    companion object {
        const val MAX_FEATHER_PX = 100f
        val NONE = MaskSpec()
    }
}

/**
 * One clip on a track. For VIDEO clips [inMs]/[outMs] select a range of the
 * source; for TEXT/STICKER clips the source is empty and the clip lasts
 * `outMs - inMs` on the timeline.
 */
data class Clip(
    val id: String,
    val sourcePath: String,
    val sourceDurationMs: Long,
    val inMs: Long,
    val outMs: Long,
    val timelineStartMs: Long,
    val speed: Float = 1f,
    /**
     * Optional 曲线变速 (issue #70). Null means the regular, constant [speed].
     * When present the curve defines duration and source/time mapping and
     * [speed] caches its average rate for code that only knows one number.
     */
    val speedCurve: SpeedCurve? = null,
    /** 0..2, i.e. 0–200 % (EDITOR-SPEC §10). Kept per clip, not per track. */
    val volume: Float = 1f,
    /** Mutes this clip's audio without losing its [volume] setting. */
    val muted: Boolean = false,
    /** Ramp-in length in timeline milliseconds; 0 disables it (spec §10). */
    val fadeInMs: Int = 0,
    /** Ramp-out length in timeline milliseconds; 0 disables it (spec §10). */
    val fadeOutMs: Int = 0,
    val transform: Transform = Transform(),
    val text: TextOverlay? = null,
    /**
     * Imported sticker image copied into the project's `assets/` directory.
     * Bundled stickers use [stickerAsset] instead; the two are mutually
     * exclusive but old projects only know this field.
     */
    val stickerPath: String? = null,
    /** Bundled sticker id such as `builtin:arrow` (issue #6). */
    val stickerAsset: String? = null,
    /**
     * The imported source (GIF/WebP) was animated; only its first frame is
     * drawn today. Kept on the clip so a later version can play the stored
     * original without re-importing or a schema migration (issue #18).
     */
    val stickerAnimated: Boolean = false,
    /** Sticker enter animation, using the same catalogue as text (issue #99). */
    val enterAnim: String = TextAnim.NONE,
    /** Sticker exit animation, played over the last [animMs] ms (issue #99). */
    val exitAnim: String = TextAnim.NONE,
    /** Sticker loop animation, runs for the whole clip (issue #99). */
    val loopAnim: String = TextAnim.NONE,
    /** Sticker animation length, clamped to [MIN_TEXT_ANIM_MS]..[MAX_TEXT_ANIM_MS]. */
    val animMs: Int = DEFAULT_TEXT_ANIM_MS,
    /** Easing of each sticker animation section (issue #99). */
    val enterEasing: String = TextEasing.LINEAR,
    val exitEasing: String = TextEasing.LINEAR,
    val loopEasing: String = TextEasing.LINEAR,
    /** Animation keys, positioned relative to the clip's timeline start. */
    val keyframes: List<Keyframe> = emptyList(),
    /**
     * Blob name of the vault entry this clip was decrypted from (issue #24).
     * The plaintext lives only under `projects/<id>/media/`; this marker lets
     * the UI show a lock badge and drives `清理保险箱素材`.
     */
    val vaultOrigin: String? = null,
    /**
     * Transition at the join with the previous clip on the same track
     * (EDITOR-SPEC §9, issue #16). Null means a hard cut.
     */
    val transitionIn: Transition? = null,
    /** 混合 mode of this layer against the tracks below it (issue #71). */
    val blend: BlendMode = BlendMode.NORMAL,
    /** Per-layer 蒙版; null draws the whole picture (issue #71). */
    val mask: MaskSpec? = null,
    /**
     * Effect track item (issue #84): one of [EffectPreset]. An effect item has
     * no source of its own; `durationMs()` is its on-timeline window.
     */
    val effectId: String? = null,
    /**
     * Filter track item (issue #84): one of [FilterPreset] or
     * [FilterPreset.LUT_ID] with [lut] set. Same timing rules as [effectId].
     */
    val filterId: String? = null,
    /** Imported `.cube` LUT of a [FilterPreset.LUT_ID] item. */
    val lut: LutRef? = null,
    /** Strength of an effect/filter item, 0..1 (issue #84). */
    val strength: Float = 1f,
    /** 色度抠图 of a video / PIP clip (issue #101); null keeps the picture. */
    val chromaKey: ChromaKey? = null,
    /** 美颜 of a visual clip (issue #103); null keeps the picture unchanged. */
    val beauty: Beauty? = null,
    /** 变声 of an audible clip (issue #104); export-only, preview is dry. */
    val voice: VoicePreset? = null,
    /** 降噪 of an audible clip (issue #104); export-only, preview is dry. */
    val denoise: DenoisePreset? = null,
)

/** One animation key (spec §8): value of [property] at [atMs] into the clip. */
data class Keyframe(
    val atMs: Long,
    val property: String,
    val value: Float,
    val easing: String = "LINEAR",
)

/**
 * Normalised geometry. For TEXT/STICKER clips [x]/[y] are offsets from the
 * picture centre (0 = centred), [scale] multiplies the nomimal size.
 */
data class Transform(
    val scale: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = 0f,
    val alpha: Float = 1f,
)

/**
 * One text overlay's styling. [sizePx], [strokePx], [shadowPx] and
 * [boxPaddingPx] are design pixels relative to a 1080-wide frame (SPEC §6.1),
 * so preview and export scale them by `frameWidth / 1080`. [fontFamily] is one
 * of `sans`, `serif`, `mono`; [align] one of `left`, `center`, `right`.
 * All style fields have defaults so projects saved before styles existed load.
 */
data class TextOverlay(
    val text: String,
    val sizePx: Int = 42,
    val colorHex: String = "#FFFFFF",
    val fontFamily: String = "sans",
    val bold: Boolean = true,
    val italic: Boolean = false,
    val strokePx: Int = 0,
    val strokeColor: String = "#000000",
    val shadowPx: Int = 0,
    val shadowColor: String = "#000000",
    val boxColor: String? = null,
    val boxPaddingPx: Int = 12,
    val align: String = "center",
    val lineSpacing: Float = 1.0f,
    val maxWidthFrac: Float = 0.9f,
    /** One of [TextAnim.ENTER]; step in over the first [animMs] ms (issue #17). */
    val enterAnim: String = TextAnim.NONE,
    /** One of [TextAnim.EXIT]; played over the last [animMs] ms (issue #17). */
    val exitAnim: String = TextAnim.NONE,
    /** One of [TextAnim.LOOP]; runs for the whole clip (issue #17). */
    val loopAnim: String = TextAnim.NONE,
    /** Enter/exit animation length, clamped to [MIN_TEXT_ANIM_MS]..[MAX_TEXT_ANIM_MS]. */
    val animMs: Int = DEFAULT_TEXT_ANIM_MS,
    /** Easing of each animation section (issue #98), one of [TextEasing.ALL]. */
    val enterEasing: String = TextEasing.LINEAR,
    val exitEasing: String = TextEasing.LINEAR,
    val loopEasing: String = TextEasing.LINEAR,
    /**
     * Local 花字 preset id (issue #97), empty for the classic style. The
     * preset's style values are stored in the fields above, so any later edit
     * is an override that survives reload.
     */
    val presetId: String = "",
    /** Second colour: gradient end, dual-colour bottom, neon glow, tag accent. */
    val colorHex2: String? = null,
) {
    /** Model view of the enter animation (issue #98). */
    val enterAnimation: TextAnimation
        get() = TextAnimation(enterAnim, animMs, enterEasing)

    /** Model view of the exit animation (issue #98). */
    val exitAnimation: TextAnimation
        get() = TextAnimation(exitAnim, animMs, exitEasing)

    /** Model view of the loop animation (issue #98). */
    val loopAnimation: TextAnimation
        get() = TextAnimation(loopAnim, animMs, loopEasing)
}

/** Bounds of the text animation length (0.2–2 s, issue #98). */
const val MIN_TEXT_ANIM_MS = 200
const val MAX_TEXT_ANIM_MS = 2000
const val DEFAULT_TEXT_ANIM_MS = 400

/** Vertical travel of the RISE presets, in dp at preview scale. */
const val TEXT_ANIM_RISE_DP = 16f

/** Vertical travel of the DROP/BOUNCE presets, in dp at preview scale. */
const val TEXT_ANIM_DROP_DP = 24f

/** Horizontal travel of the SLIDE presets, in dp at preview scale. */
const val TEXT_ANIM_SLIDE_DP = 56f

/**
 * Easing curves available to text animations (issue #98). Values are stable
 * strings so the project JSON stays readable and forward compatible.
 */
object TextEasing {
    const val LINEAR = "LINEAR"
    const val EASE_IN = "EASE_IN"
    const val EASE_OUT = "EASE_OUT"
    const val EASE_IN_OUT = "EASE_IN_OUT"

    val ALL = listOf(LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT)

    /** Coerces [value] to a known easing, falling back to [LINEAR]. */
    fun normalize(value: String): String = value.takeIf { it in ALL } ?: LINEAR

    /** Short Chinese label used by the animation panel. */
    fun label(value: String): String = when (normalize(value)) {
        EASE_IN -> "缓入"
        EASE_OUT -> "缓出"
        EASE_IN_OUT -> "缓入缓出"
        else -> "线性"
    }

    /** Maps normalised progress `0..1` through the curve. */
    fun apply(value: String, t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return when (normalize(value)) {
            EASE_IN -> x * x * x
            EASE_OUT -> {
                val u = 1f - x
                1f - u * u * u
            }
            EASE_IN_OUT -> if (x < 0.5f) {
                4f * x * x * x
            } else {
                val u = -2f * x + 2f
                1f - u * u * u / 2f
            }
            else -> x
        }
    }
}

/**
 * One animation applied to a text overlay (issue #98). [kind] is one of the
 * lists in [TextAnim], [duration] is milliseconds in
 * [MIN_TEXT_ANIM_MS]..[MAX_TEXT_ANIM_MS], and [easing] is one of
 * [TextEasing.ALL]. `NONE` combined with any duration/easing is the identity.
 */
data class TextAnimation(
    val kind: String = TextAnim.NONE,
    val duration: Int = DEFAULT_TEXT_ANIM_MS,
    val easing: String = TextEasing.LINEAR,
) {
    val normalized: TextAnimation
        get() = TextAnimation(
            kind = kind,
            duration = duration.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS),
            easing = TextEasing.normalize(easing),
        )
}

/**
 * Animation presets for text overlays (EDITOR-SPEC §6.3, issue #98): 12 enter
 * / 8 exit / 6 loop entries, each starting with [NONE]. Values are stored as
 * strings so the on-disk JSON stays readable and forward compatible.
 */
object TextAnim {
    const val NONE = "NONE"

    const val FADE_IN = "FADE_IN"
    const val FADE_TYPEWRITER = "FADE_TYPEWRITER"
    const val RISE = "RISE"
    const val DROP = "DROP"
    const val POP = "POP"
    const val ZOOM = "ZOOM"
    const val SLIDE_LEFT = "SLIDE_LEFT"
    const val SLIDE_RIGHT = "SLIDE_RIGHT"
    const val WIPE = "WIPE"
    const val SPIN_IN = "SPIN_IN"
    const val BOUNCE = "BOUNCE"

    const val FADE = "FADE"
    const val SHRINK = "SHRINK"
    const val DROP_OUT = "DROP_OUT"
    const val SLIDE_LEFT_OUT = "SLIDE_LEFT_OUT"
    const val SLIDE_RIGHT_OUT = "SLIDE_RIGHT_OUT"
    const val SPIN_OUT = "SPIN_OUT"

    const val BREATH = "BREATH"
    const val SHAKE = "SHAKE"
    const val SWING = "SWING"
    const val BLINK = "BLINK"
    const val FLOAT = "FLOAT"

    /** 12 enter presets; the first is [NONE] ("无"). */
    val ENTER = listOf(
        NONE,
        FADE_IN,
        FADE_TYPEWRITER,
        RISE,
        DROP,
        POP,
        ZOOM,
        SLIDE_LEFT,
        SLIDE_RIGHT,
        WIPE,
        SPIN_IN,
        BOUNCE,
    )

    /** 8 exit presets; the first is [NONE] ("无"). */
    val EXIT = listOf(
        NONE,
        FADE,
        SHRINK,
        RISE,
        DROP_OUT,
        SLIDE_LEFT_OUT,
        SLIDE_RIGHT_OUT,
        SPIN_OUT,
    )

    /** 6 loop presets; the first is [NONE] ("无"). */
    val LOOP = listOf(
        NONE,
        BREATH,
        SHAKE,
        SWING,
        BLINK,
        FLOAT,
    )

    /** Coerces [value] to a known enter preset, falling back to [NONE]. */
    fun enter(value: String): String = value.takeIf { it in ENTER } ?: NONE

    /** Coerces [value] to a known exit preset, falling back to [NONE]. */
    fun exit(value: String): String = value.takeIf { it in EXIT } ?: NONE

    /** Coerces [value] to a known loop preset, falling back to [NONE]. */
    fun loop(value: String): String = value.takeIf { it in LOOP } ?: NONE

    /** Short Chinese label used by the style panel and the timeline. */
    fun label(value: String): String = when (value) {
        FADE_IN -> "淡入"
        FADE_TYPEWRITER -> "打字机"
        RISE -> "上浮"
        DROP -> "下落"
        POP -> "弹入"
        ZOOM -> "缩放"
        SLIDE_LEFT -> "左滑入"
        SLIDE_RIGHT -> "右滑入"
        WIPE -> "擦除"
        SPIN_IN -> "旋转进入"
        BOUNCE -> "弹跳"
        FADE -> "淡出"
        SHRINK -> "缩小"
        DROP_OUT -> "下移"
        SLIDE_LEFT_OUT -> "左滑出"
        SLIDE_RIGHT_OUT -> "右滑出"
        SPIN_OUT -> "旋转消失"
        BREATH -> "呼吸"
        SHAKE -> "抖动"
        SWING -> "摆动"
        BLINK -> "闪烁"
        FLOAT -> "漂浮"
        else -> "无"
    }
}

/**
 * One resolved animation frame computed by RenderPlan for a text layer.
 * [riseDp] is positive while the text sits below its resting position (enter)
 * and negative above it (exit RISE); [shakeDp] is horizontal travel in dp.
 * [charFraction] < 1 reveals only that fraction of the characters (typewriter).
 * [clipLeft]..[clipBottom] are fractions of the text box kept visible (0..1),
 * and [rotationDeg] is added to the clip's rotation.
 */
data class TextAnimFrame(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val riseDp: Float = 0f,
    val shakeDp: Float = 0f,
    val charFraction: Float = 1f,
    val rotationDeg: Float = 0f,
    val clipLeft: Float = 0f,
    val clipTop: Float = 0f,
    val clipRight: Float = 1f,
    val clipBottom: Float = 1f,
) {
    /** True when the frame crops part of the text box away. */
    val clipped: Boolean
        get() = clipLeft > 0f || clipTop > 0f || clipRight < 1f || clipBottom < 1f
}

/**
 * Evaluates [text]'s enter/exit/loop animation [localMs] into the clip, whose
 * timeline length is [clipDurationMs]. Delegates to [TextAnimationEval] in the
 * render package, the one implementation shared by preview and export.
 */
fun textAnimAt(text: TextOverlay, localMs: Long, clipDurationMs: Long): TextAnimFrame =
    com.mymd.app.render.TextAnimationEval.frameAt(text, localMs, clipDurationMs)

/** Width of the reference frame the text size is expressed against. */
const val TEXT_REFERENCE_WIDTH_PX = 1080f

/** Text size in picture pixels for a frame [frameWidthPx] wide. */
fun textFontPx(sizePx: Int, frameWidthPx: Float): Float =
    (sizePx * frameWidthPx / TEXT_REFERENCE_WIDTH_PX).coerceAtLeast(1f)

/**
 * Rough advance width of [line] at [fontPx], in pixels. It is deliberately the
 * same estimate in the preview and the exporter so line wrapping cannot drift;
 * CJK and full-width characters count as one em, Latin as a fraction of one.
 */
fun estimatedTextWidth(line: String, fontPx: Float): Float {
    var width = 0f
    for (ch in line) {
        val code = ch.code
        width += fontPx * when {
            code in 0x2E80..0x9FFF || code in 0xAC00..0xD7A3 ||
                code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF -> 1.0f
            ch == ' ' -> 0.28f
            code in 0x30..0x39 -> 0.56f
            ch in "il.,:;!'|" -> 0.30f
            ch in "mwMW@" -> 0.86f
            code in 0x41..0x5A -> 0.66f
            else -> 0.56f
        }
    }
    return width
}

/**
 * Greedy line wrapping: explicit `\n` starts a new line, then each paragraph
 * breaks at the last space (or exactly at the limit for CJK and long words)
 * that keeps the estimated width at or below [maxWidthPx]. The same function
 * feeds the preview and the `textfile=` written for ffmpeg.
 */
fun wrapTextLines(text: String, maxWidthPx: Float, measure: (String) -> Float): List<String> {
    val limit = maxWidthPx.coerceAtLeast(1f)
    val lines = mutableListOf<String>()
    text.split('\n').forEach { paragraph ->
        if (paragraph.isEmpty()) {
            lines += ""
            return@forEach
        }
        var start = 0
        var lastSpace = -1
        var i = start
        while (i < paragraph.length) {
            val candidate = paragraph.substring(start, i + 1)
            if (measure(candidate) > limit && i > start) {
                val cut = if (lastSpace > start) lastSpace else i
                lines += paragraph.substring(start, cut)
                start = if (lastSpace > start) lastSpace + 1 else cut
                lastSpace = -1
                i = start
            } else {
                if (paragraph[i] == ' ') lastSpace = i
                i++
            }
        }
        lines += paragraph.substring(start)
    }
    return lines
}

/** Timeline length of one clip after speed: `(out - in) / speed`. */
fun Clip.durationMs(): Long {
    val span = (outMs - inMs).coerceAtLeast(0L)
    val curve = speedCurve
    if (curve != null) return curve.durationMs(span)
    val rate = speed.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    return (span / rate).toLong().coerceAtLeast(0L)
}

/**
 * Source span this clip plays at 1×, i.e. the length it would have without the
 * speed change. The inspector shows it alongside the resulting duration.
 */
fun Clip.sourceSpanMs(): Long = (outMs - inMs).coerceAtLeast(0L)

/**
 * Returns a copy with [speed] clamped to [MIN_CLIP_SPEED]..[MAX_CLIP_SPEED]
 * and keyframe times retimed so their on-timeline positions follow the new
 * rate (EDITOR-SPEC §5.3). All writes to `Clip.speed` should go through here.
 *
 * A curve (issue #70) is cleared: setting a regular speed makes the clip
 * flat again, so the cached average and the curve cannot disagree.
 */
fun Clip.withSpeed(value: Float): Clip {
    val clamped = if (value.isFinite()) {
        value.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
    } else {
        speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
    }
    if (clamped == speed && speedCurve == null) return this
    return copy(
        speed = clamped,
        speedCurve = null,
        keyframes = KeyframeEval.retimeKeyframes(this, oldSpeed = speed, newSpeed = clamped),
    )
}

/**
 * Replaces [clip]'s speed with [curve] (issue #70). `Clip.speed` becomes the
 * curve's average rate over the source span so audio tempo and every consumer
 * that only knows one speed stay consistent. Keyframes are left alone: they
 * are positioned in source-local time and remain where they were.
 */
fun Clip.withSpeedCurve(curve: SpeedCurve): Clip {
    val span = (outMs - inMs).coerceAtLeast(0L)
    val rate = curve.averageSpeed(span).coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
    return copy(speed = rate, speedCurve = curve)
}

/** Removes the curve, restoring the regular [speed]. */
fun Clip.clearSpeedCurve(): Clip = copy(speedCurve = null)

/**
 * Changes [clipId]'s speed, moving its right edge while keeping the start.
 * Later clips stay put — the right edge simply ends earlier or later. With
 * `磁吸` on (spec §5.3) the following clips slide by the same delta, keeping
 * the track gapless; with it off they are left where they were.
 */
fun Project.respeedClip(clipId: String, speed: Float): Project {
    val track = trackOf(clipId) ?: return this
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this
    val updated = clip.withSpeed(speed)
    if (updated == clip) return this
    return replaceWithRespeed(track, clip, updated)
}

/**
 * Applies a 曲线变速 (issue #70) with the same ripple rules as [respeedClip]:
 * the clip's right edge moves, and with `磁吸` on the following clips slide by
 * the same delta. `Clip.speed` is set to the curve's average rate.
 */
fun Project.respeedCurveClip(clipId: String, curve: SpeedCurve): Project {
    val track = trackOf(clipId) ?: return this
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this
    val updated = clip.withSpeedCurve(curve)
    if (updated == clip) return this
    return replaceWithRespeed(track, clip, updated)
}

private fun Project.replaceWithRespeed(track: Track, clip: Clip, updated: Clip): Project {
    val delta = updated.durationMs() - clip.durationMs()
    val oldEnd = clip.endMs()
    val clips = track.clips.map { other ->
        when {
            other.id == clip.id -> updated
            snapEnabled && delta != 0L && other.timelineStartMs >= oldEnd ->
                other.copy(
                    timelineStartMs = (other.timelineStartMs + delta).coerceAtLeast(0L),
                )
            else -> other
        }
    }
    return copy(
        tracks = tracks.map { if (it.id == track.id) it.copy(clips = clips) else it },
    )
}


/** End of the clip on the timeline. */
fun Clip.endMs(): Long = timelineStartMs + durationMs()

/** Length of the whole project: the furthest clip end. */
fun Project.durationMs(): Long =
    tracks.flatMap { it.clips }.maxOfOrNull { it.timelineStartMs + it.durationMs() } ?: 0L

/**
 * The base video track, which the preview's main player plays sequentially.
 * It is the bottom-most video track: track order is compositing order (first
 * track on top, SPEC §4.4), so anything before it is a PIP overlay (#11).
 */
fun Project.videoTrack(): Track? = tracks.lastOrNull { it.kind == TrackKind.VIDEO }

/** The video track whose pixels the preview shows (topmost visible one). */
fun Project.visibleVideoTrack(): Track? =
    tracks.firstOrNull { it.kind == TrackKind.VIDEO && it.visible }

/** The track holding [clipId], if any. */
fun Project.trackOf(clipId: String): Track? =
    tracks.firstOrNull { track -> track.clips.any { it.id == clipId } }

/** VIDEO clips sorted by timeline position, ready for playback and export. */
fun Project.videoClips(): List<Clip> =
    videoTrack()?.clips.orEmpty().sortedBy { it.timelineStartMs }

/** Clips of [kind] sorted by start time. */
fun Project.clipsOf(kind: TrackKind): List<Clip> =
    tracks.filter { it.kind == kind }.flatMap { it.clips }.sortedBy { it.timelineStartMs }

/** VIDEO clip playing at [positionMs], or null inside a gap. */
fun Project.videoClipAt(positionMs: Long): Clip? =
    videoClips().firstOrNull { positionMs >= it.timelineStartMs && positionMs < it.endMs() }

/** TEXT/STICKER clips visible at [positionMs], topmost track first. */
fun Project.overlaysAt(positionMs: Long): List<Clip> =
    tracks.filter { it.kind == TrackKind.TEXT || it.kind == TrackKind.STICKER }
        .flatMap { track -> if (track.visible) track.clips else emptyList() }
        .filter { positionMs >= it.timelineStartMs && positionMs < it.endMs() }

/**
 * All TEXT/STICKER clips in compositing order, bottom-most track first, so
 * drawing them in list order gives the same layer order as the track list
 * (first track wins, SPEC §4.4). The preview uses the position-filtered
 * variant and the exporter uses this full list with per-clip time windows;
 * sharing the order keeps preview and output consistent (issue #6).
 */
fun Project.overlayClipsInDrawOrder(): List<Clip> =
    tracks.asReversed()
        .filter { it.kind == TrackKind.TEXT || it.kind == TrackKind.STICKER }
        .flatMap { track -> if (track.visible) track.clips else emptyList() }

/** [overlayClipsInDrawOrder] restricted to clips visible at [positionMs]. */
fun Project.overlayClipsInDrawOrderAt(positionMs: Long): List<Clip> =
    overlayClipsInDrawOrder().filter {
        positionMs >= it.timelineStartMs && positionMs < it.endMs()
    }

/** Moves the track with [trackId] to [toIndex], changing compositing order. */
fun Project.moveTrack(trackId: String, toIndex: Int): Project {
    val from = tracks.indexOfFirst { it.id == trackId }
    if (from < 0 || toIndex !in tracks.indices || from == toIndex) return this
    val reordered = tracks.toMutableList()
    val track = reordered.removeAt(from)
    reordered.add(toIndex, track)
    return copy(tracks = reordered)
}

/** Inserts [newClip] right after [clipId] on the same track (spec §5.4 copy). */
fun Project.insertClipAfter(clipId: String, newClip: Clip): Project = copy(
    tracks = tracks.map { track ->
        val index = track.clips.indexOfFirst { it.id == clipId }
        if (index < 0) track else track.copy(
            clips = track.clips.toMutableList().apply { add(index + 1, newClip) },
        )
    },
)

/**
 * Splits the clip at [atMs] (a timeline position) into two clips and returns
 * the project plus the id of the right-hand clip, or null when [atMs] is not
 * strictly inside the clip or either half would be shorter than [MIN_CLIP_MS].
 * Both halves keep every other property.
 */
fun Project.splitClipAt(clipId: String, atMs: Long, newId: String): Pair<Project, String?> {
    val (project, rightId, _) = splitClipDetailed(clipId, atMs, newId)
    return project to rightId
}

/**
 * Like [splitClipAt] but also reports how many keyframes fell outside the new
 * windows and were dropped (the editor toasts that count, spec §8.2).
 * Keyframes are clip-relative, so the right half shifts them back by the
 * split offset; the left half keeps only those within the new window.
 */
fun Project.splitClipDetailed(
    clipId: String,
    atMs: Long,
    newId: String,
): Triple<Project, String?, Int> {
    val track = trackOf(clipId) ?: return Triple(this, null, 0)
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return Triple(this, null, 0)
    // Both sides must stay on the timeline for at least MIN_CLIP_MS.
    if (atMs - clip.timelineStartMs < MIN_CLIP_MS) return Triple(this, null, 0)
    if (clip.endMs() - atMs < MIN_CLIP_MS) return Triple(this, null, 0)
    val span = (clip.outMs - clip.inMs).coerceAtLeast(1L)
    val curve = clip.speedCurve
    val offsetMs = if (clip.sourcePath.isBlank()) {
        atMs - clip.timelineStartMs
    } else if (curve != null) {
        curve.sourceOffsetMs(span, atMs - clip.timelineStartMs)
    } else {
        val speed = clip.speed.coerceAtLeast(MIN_CLIP_SPEED)
        ((atMs - clip.timelineStartMs) * speed).roundToLong()
    }
    val splitOut = clip.inMs + offsetMs
    if (splitOut - clip.inMs < MIN_CLIP_MS || clip.outMs - splitOut < MIN_CLIP_MS) {
        return Triple(this, null, 0)
    }
    // A curve is split at the same source ratio, so each half keeps its own
    // tempo shape instead of inheriting the whole curve (issue #70).
    val splitRatio = ((splitOut - clip.inMs).toFloat() / span).coerceIn(0f, 1f)
    val leftCurve = curve?.subCurve(0f, splitRatio)
    val rightCurve = curve?.subCurve(splitRatio, 1f)
    // Keys are clip-relative source time, not timeline time: a 2× clip's key
    // at local 1000 ms sits 500 ms into the clip on the timeline. Split at the
    // source offset so the cut lands on the same frames the preview showed.
    val cutLocalMs = offsetMs
    // A key outside the clip's own span is stale (the clip was trimmed
    // earlier) and gets dropped; the rest are split by the cut, and the right
    // half shifts them back by the in-point delta.
    val usable = clip.keyframes.filter { it.atMs in 0..(clip.outMs - clip.inMs) }
    val dropped = clip.keyframes.size - usable.size
    val leftKeys = usable.filter { it.atMs < cutLocalMs }
    val rightKeys = usable
        .filter { it.atMs >= cutLocalMs }
        .map { it.copy(atMs = it.atMs - cutLocalMs) }
    val left = clip.copy(outMs = splitOut, keyframes = leftKeys).let { half ->
        if (leftCurve != null) half.withSpeedCurve(leftCurve) else half
    }
    val right = clip.copy(
        id = newId,
        inMs = splitOut,
        timelineStartMs = atMs,
        keyframes = rightKeys,
    ).let { half ->
        if (rightCurve != null) half.withSpeedCurve(rightCurve) else half
    }
    val index = track.clips.indexOfFirst { it.id == clipId }
    val clips = track.clips.toMutableList().apply {
        this[index] = left
        add(index + 1, right)
    }
    val next = copy(tracks = tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
    return Triple(next, newId, dropped)
}

/**
 * Deletes [clipId]; with [ripple] the following clips of the same track slide
 * left by its duration so no gap is left behind (spec §3, §5.4).
 */
fun Project.deleteClip(clipId: String, ripple: Boolean = false): Project {
    val track = trackOf(clipId) ?: return this
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this
    val gap = clip.durationMs()
    val remaining = track.clips.filterNot { it.id == clipId }
    val shifted = if (!ripple) {
        remaining
    } else {
        remaining.map { other ->
            if (other.timelineStartMs >= clip.timelineStartMs) {
                other.copy(timelineStartMs = (other.timelineStartMs - gap).coerceAtLeast(0L))
            } else {
                other
            }
        }
    }
    return copy(
        tracks = tracks.map { if (it.id == track.id) it.copy(clips = shifted) else it },
    )
}

/**
 * Duplicates [clipId] right after the source clip on the same track, selecting
 * nothing here (the caller selects [newId]). The copy starts where the source
 * ends and later clips stay put, so reflow the track at the call site when
 * needed.
 */
fun Project.duplicateClip(clipId: String, newId: String): Pair<Project, String?> {
    val track = trackOf(clipId) ?: return this to null
    val clip = track.clips.firstOrNull { it.id == clipId } ?: return this to null
    val copy = clip.copy(id = newId, timelineStartMs = clip.endMs())
    return insertClipAfter(clipId, copy) to newId
}

/**
 * Moves [clipId] to [targetTrackId] at [startMs] (issue #51). Only a track of
 * the same [TrackKind] accepts the clip; locked or unknown tracks leave the
 * project unchanged. The clip's `transitionIn` is cleared because it described
 * the join with its previous neighbour, which the move breaks. The target
 * track is not reflowed: the caller resolves collisions with
 * [nearestFreeStart] before calling this.
 */
fun Project.moveClipToTrack(clipId: String, targetTrackId: String, startMs: Long): Project {
    val source = trackOf(clipId) ?: return this
    val clip = source.clips.firstOrNull { it.id == clipId } ?: return this
    val start = startMs.coerceAtLeast(0L)
    if (source.id == targetTrackId) {
        return if (clip.timelineStartMs == start) this
        else updateClip(clipId) { it.copy(timelineStartMs = start) }
    }
    val target = tracks.firstOrNull { it.id == targetTrackId } ?: return this
    if (target.kind != source.kind || target.locked) return this
    val moved = clip.copy(timelineStartMs = start, transitionIn = null)
    return copy(
        tracks = tracks.map { track ->
            when (track.id) {
                source.id -> track.copy(clips = track.clips.filterNot { it.id == clipId })
                target.id -> track.copy(clips = track.clips + moved)
                else -> track
            }
        },
    )
}

/**
 * The free start time closest to [requestedMs] where a clip of
 * [durationMs] fits on this track without overlapping another clip
 * (issue #51). The dragged clip itself is ignored through [excludeClipId].
 * A drag that would collide is clamped to the nearest gap edge (before or
 * after the blocking clip), never written on top of it.
 */
fun Track.nearestFreeStart(
    requestedMs: Long,
    durationMs: Long,
    excludeClipId: String? = null,
): Long {
    val span = durationMs.coerceAtLeast(1L)
    val occupied = clips
        .filter { it.id != excludeClipId }
        .map { it.timelineStartMs to it.timelineStartMs + it.durationMs() }
        .sortedBy { it.first }
    if (occupied.isEmpty()) return requestedMs.coerceAtLeast(0L)
    val wanted = requestedMs.coerceAtLeast(0L)
    val candidates = buildList {
        add(wanted)
        add(0L)
        occupied.forEach { (start, end) ->
            add(start - span)
            add(end)
        }
    }
    return candidates
        .filter { candidate ->
            candidate >= 0L && occupied.none { (start, end) ->
                candidate < end && candidate + span > start
            }
        }
        .minByOrNull { kotlin.math.abs(it - wanted) }
        // The area after the last clip is always free; this is unreachable.
        ?: occupied.last().second
}

/** Replaces one clip in place, keeping track order. */
fun Project.updateClip(clipId: String, change: (Clip) -> Clip): Project = copy(
    tracks = tracks.map { track ->
        track.copy(
            clips = track.clips.map { clip -> if (clip.id == clipId) change(clip) else clip },
        )
    },
)

/** Replaces one track in place, keeping track order. */
fun Project.updateTrack(trackId: String, change: (Track) -> Track): Project = copy(
    tracks = tracks.map { track -> if (track.id == trackId) change(track) else track },
)

/**
 * Cuts [clipId] at every timeline position in [beatsMs] inside its window
 * (EDITOR-SPEC §11, issue #20). Uses [splitClipDetailed] so each piece keeps
 * the source range, speed, volume, transform, text, stickers and keyframes of
 * the original; cuts that would leave a piece shorter than [MIN_CLIP_MS] (or
 * that fall outside the clip) are skipped, exactly like a manual split.
 *
 * [sliceId] supplies the id of each new right-hand piece. The result is one
 * project value, so the caller records a single undo entry.
 */
fun Project.sliceClipAtBeats(
    clipId: String,
    beatsMs: List<Long>,
    sliceId: () -> String = { java.util.UUID.randomUUID().toString() },
): Project {
    var project = this
    // After each split the id `clipId` belongs to the left piece; the cuts
    // still to come live in the newest right-hand tail.
    var tailId = clipId
    beatsMs.distinct().sorted().forEach { beat ->
        val (next, rightId, _) = project.splitClipDetailed(tailId, beat, sliceId())
        if (rightId != null) {
            project = next
            tailId = rightId
        }
    }
    return project
}

/** Removes [clipId] from whichever track holds it. */
fun Project.removeClip(clipId: String): Project = copy(
    tracks = tracks.map { track -> track.copy(clips = track.clips.filterNot { it.id == clipId }) },
)

/** Appends [clip] to the first track of [kind], creating the track when absent. */
fun Project.addClip(kind: TrackKind, clip: Clip): Project {
    val index = tracks.indexOfFirst { it.kind == kind }
    if (index < 0) {
        return copy(
            tracks = tracks + Track(
                id = "track-$kind",
                kind = kind,
                clips = listOf(clip),
                name = nextTrackName(kind),
            ),
        )
    }
    return copy(
        tracks = tracks.mapIndexed { i, track ->
            if (i == index) track.copy(clips = track.clips + clip) else track
        },
    )
}

/**
 * Inserts an empty track of [kind] (issue #52). There is no per-kind limit:
 * the new track is named within its kind (V3, 文字 2, …) and placed directly
 * above the other tracks of the same kind, so it composites in front of them.
 * An audio track has no pixels, but keeping it next to its siblings means the
 * `A1/A2` rows stay together in the strip.
 */
fun Project.addTrack(kind: TrackKind, newTrackId: String): Project {
    val track = Track(
        id = newTrackId,
        kind = kind,
        clips = emptyList(),
        name = nextTrackName(kind),
    )
    val firstSame = tracks.indexOfFirst { it.kind == kind }
    val insertAt = if (firstSame >= 0) firstSame else tracks.size
    return copy(
        tracks = tracks.toMutableList().apply { add(insertAt, track) },
    )
}

/**
 * Next unused default name of [kind], counted within the kind only. Explicit
 * names such as V2 are skipped even when a lower-numbered track was deleted,
 * so two tracks never share a visible name.
 */
internal fun Project.nextTrackName(kind: TrackKind): String {
    val used = tracks
        .filter { it.kind == kind }
        .mapNotNull { track -> track.name?.let { name -> Regex("""(\d+)\s*$""").find(name) } }
        .mapNotNull { match -> match.groupValues.getOrNull(1)?.toIntOrNull() }
        .toSet()
    var number = tracks.count { it.kind == kind } + 1
    while (number in used) number++
    return defaultTrackName(kind, number - 1)
}

/** Appends [clip] to a specific track; unknown ids leave the project unchanged. */
fun Project.addClipToTrack(trackId: String, clip: Clip): Project = updateTrack(trackId) { track ->
    track.copy(clips = track.clips + clip)
}

/**
 * Adds a video [clip] where it belongs (issue #11, issue #52): the base track
 * takes it while that track is empty, otherwise it goes to the first PIP track
 * above the base, which is created on first use. This is a placement
 * preference, not a cap: the user can add any number of video tracks with
 * [addTrack] and drag clips between them. A clip landing on a PIP track
 * without an explicit transform gets [defaultPipTransform] so it appears as a
 * 40 % inset instead of full-frame.
 */
fun Project.addVideoClip(clip: Clip, newTrackId: String): Project {
    val videoTracks = tracks.filter { it.kind == TrackKind.VIDEO }
    val base = videoTracks.lastOrNull()
    if (base == null) {
        return copy(
            tracks = tracks + Track(
                id = newTrackId,
                kind = TrackKind.VIDEO,
                clips = listOf(clip),
                name = "V1",
            ),
        )
    }
    if (base.clips.isEmpty()) {
        return updateTrack(base.id) {
            it.copy(name = it.name ?: "V1", clips = it.clips + clip)
        }
    }
    val pipClip = clip.copy(
        transform = if (clip.transform == Transform()) defaultPipTransform() else clip.transform,
    )
    val pipTrack = videoTracks.firstOrNull { it.id != base.id }
    if (pipTrack != null) {
        return updateTrack(pipTrack.id) { it.copy(clips = it.clips + pipClip) }
    }
    val named = updateTrack(base.id) { it.copy(name = it.name ?: "V1") }
    val index = named.tracks.indexOfFirst { it.id == base.id }
    val created = Track(
        id = newTrackId,
        kind = TrackKind.VIDEO,
        clips = listOf(pipClip),
        name = "V2",
    )
    // Inserted before the base so the PIP track composites over it.
    return named.copy(
        tracks = named.tracks.toMutableList().apply { add(index, created) },
    )
}

/** Visible video tracks that composite over the base track (PIP layers). */
fun Project.pipVideoTracks(): List<Track> {
    val baseId = videoTrack()?.id
    return tracks.filter { it.kind == TrackKind.VIDEO && it.id != baseId && it.visible }
}

/**
 * Every visible video clip above the base track, bottom-most layer first, so
 * drawing them in list order gives the same stacking as [Project.tracks]
 * (first track wins). The ffmpeg compatibility exporter iterates this list
 * after the base chain; the GL path gets the same order from
 * [com.mymd.app.render.RenderTimeline.layersAt] (issue #52).
 */
fun Project.pipVideoClipsInDrawOrder(): List<Clip> {
    val baseId = videoTrack()?.id
    return tracks.asReversed()
        .filter { it.kind == TrackKind.VIDEO && it.id != baseId && it.visible }
        .flatMap { it.clips }
        .sortedBy { it.timelineStartMs }
}

/** One PIP layer: the track it lives on and the clip under the playhead. */
data class PipPlacement(val track: Track, val clip: Clip)

/** The PIP clip visible at [positionMs], topmost track first, or null. */
fun Project.pipClipAt(positionMs: Long): PipPlacement? {
    pipVideoTracks().forEach { track ->
        track.clips
            .sortedBy { it.timelineStartMs }
            .firstOrNull { positionMs >= it.timelineStartMs && positionMs < it.endMs() }
            ?.let { return PipPlacement(track, it) }
    }
    return null
}

/**
 * Moves a video track to [videoIndex] among the video tracks (0 = base).
 * Other kinds keep their absolute position, so the surrounding text/audio
 * layout does not jump when only the video stacking order changes.
 */
fun Project.moveVideoTrack(trackId: String, videoIndex: Int): Project {
    val videoTracks = tracks.filter { it.kind == TrackKind.VIDEO }
    val from = videoTracks.indexOfFirst { it.id == trackId }
    val to = videoIndex.coerceIn(0, (videoTracks.size - 1).coerceAtLeast(0))
    if (from < 0 || from == to) return this
    val reordered = videoTracks.toMutableList().apply { add(to, removeAt(from)) }
    var cursor = 0
    return copy(
        tracks = tracks.map { track ->
            if (track.kind == TrackKind.VIDEO) reordered[cursor++] else track
        },
    )
}

/**
 * Pushes clips right so they never overlap inside a track: sorted by start,
 * a clip that begins before the previous end is moved to that end.
 *
 * Effect/filter tracks (issue #84) never reflow: their items are independent
 * time ranges that cover media below them, not sequential pieces.
 */
fun Track.reflow(): Track {
    if (kind.isEffectTrack) return copy(clips = clips.sortedBy { it.timelineStartMs })
    return reflowClips()
}

private fun Track.reflowClips(): Track {
    var previousEnd = 0L
    val sorted = clips.sortedBy { it.timelineStartMs }.map { clip ->
        val start = clip.timelineStartMs.coerceAtLeast(0L)
        val shifted = if (start < previousEnd) clip.copy(timelineStartMs = previousEnd) else clip
        previousEnd = shifted.timelineStartMs + shifted.durationMs()
        shifted
    }
    return copy(clips = sorted)
}

/** Reflows every track after a structural edit. */
fun Project.reflowTracks(): Project = copy(tracks = tracks.map { it.reflow() })

/**
 * Places an effect or filter item on its own track (issue #84). The item
 * covers `[startMs, startMs + lengthMs)` and applies to every layer drawn
 * below it. The track is created above every other track on first use, so a
 * new effect sits over V2 and covers V1 + V2 by default; a `spect` item
 * reuses the first track of its kind.
 */
fun Project.addEffectItem(
    trackKind: TrackKind,
    item: Clip,
    newTrackId: String,
): Project {
    require(trackKind.isEffectTrack) { "not an effect track: $trackKind" }
    val existing = tracks.indexOfFirst { it.kind == trackKind }
    if (existing >= 0) {
        return copy(
            tracks = tracks.toMutableList().apply {
                this[existing] = this[existing].copy(clips = this[existing].clips + item)
            },
        )
    }
    val track = Track(
        id = newTrackId,
        kind = trackKind,
        clips = listOf(item),
        name = nextTrackName(trackKind),
    )
    // Track list order is compositing order (first = top), so an effect track
    // is inserted at the top: it then covers every existing video track.
    return copy(tracks = listOf(track) + tracks)
}

/**
 * Effect and filter items visible at [timeMs], in draw order: the bottom-most
 * track first, so applying them in list order nests the passes exactly like
 * the layer stack (an upper effect sees the output of a lower one).
 */
fun Project.effectsAt(timeMs: Long): List<Pair<Track, Clip>> = tracks.asReversed()
    .filter { it.kind.isEffectTrack && it.visible }
    .flatMap { track ->
        track.clips
            .filter { timeMs >= it.timelineStartMs && timeMs < it.endMs() }
            .map { track to it }
    }

/**
 * Converts one visible effect/filter item into its render-plan description
 * (issue #84). [z] is the compositing slot of its track: everything already
 * drawn at a lower z is what the effect reads.
 */
fun Project.effectSpecOf(track: Track, clip: Clip, z: Int): EffectSpec? {
    val kind = when {
        clip.filterId != null -> EffectKind.FILTER
        clip.effectId != null -> EffectKind.EFFECT
        else -> return null
    }
    return EffectSpec(
        kind = kind,
        presetId = clip.filterId ?: clip.effectId ?: return null,
        amount = clip.strength.coerceIn(0f, 1f),
        z = z,
        startMs = clip.timelineStartMs,
        endMs = clip.endMs(),
        lutHash = clip.lut?.hash,
        lutSize = clip.lut?.size ?: 0,
    )
}

/** Stable JSON for `projects/<id>/project.json`; round-trips through [decode]. */
object TimelineJson {

    /** On-disk schema version; readers migrate older files (§17). */
    const val VERSION = 1

    fun encode(project: Project): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("id", project.id)
        root.put("name", project.name)
        root.put("createdAt", project.createdAt)
        root.put("updatedAt", project.updatedAt)
        root.put("width", project.width)
        root.put("height", project.height)
        root.put("originalWidth", project.originalWidth)
        root.put("originalHeight", project.originalHeight)
        root.put("fps", project.fps)
        root.put("colorAdjust", JSONObject().apply {
            val adjust = project.colorAdjust
            put("brightness", adjust.brightness)
            put("contrast", adjust.contrast)
            put("saturation", adjust.saturation)
            put("warmth", adjust.warmth)
            put("sharpen", adjust.sharpen)
        })
        root.put("canvasBackground", JSONObject().apply {
            val background = project.canvasBackground.normalized()
            put("mode", background.mode.name)
            put("color", background.color)
            put("gradientStart", background.gradientStart)
            put("gradientEnd", background.gradientEnd)
            put("blurRadius", background.blurRadius)
        })
        root.put("playheadMs", project.playheadMs)
        root.put("zoomPxPerSec", project.zoomPxPerSec.toDouble())
        root.put("snapEnabled", project.snapEnabled)
        root.put("rippleDelete", project.rippleDelete)
        root.put("previewRatio", project.previewRatio.toDouble())
        root.put("pauseOnScrub", project.pauseOnScrub)
        root.put("originalAudio", project.originalAudio)
        root.put("showBeats", project.showBeats)
        root.put("beatPulse", project.beatPulse)
        root.put("markers", JSONArray().apply {
            project.markers.sortedBy { it.atMs }.forEach { marker ->
                put(JSONObject().apply {
                    put("atMs", marker.atMs)
                    put("beat", marker.beat)
                    if (marker.label.isNotEmpty()) put("label", marker.label)
                    marker.sourceClipId?.let { put("sourceClipId", it) }
                })
            }
        })
        root.put("proxyPreview", project.proxyPreview)
        project.exportedAt?.let { root.put("exportedAt", it) }
        root.put("exportSettings", JSONObject().apply {
            val settings = project.exportSettings
            put("resolution", settings.resolution.name)
            put("fps", settings.fps)
            put("codec", settings.codec.name)
            put("bitrateMbps", settings.bitrateMbps)
            put("audioKbps", settings.audioKbps)
            put("name", settings.name)
            put("encoder", settings.encoder.name)
        })
        root.put("tracks", JSONArray().apply {
            project.tracks.forEach { track ->
                put(JSONObject().apply {
                    put("id", track.id)
                    put("kind", track.kind.name)
                    put("muted", track.muted)
                    put("visible", track.visible)
                    put("locked", track.locked)
                    put("volume", track.volume.toDouble())
                    put("solo", track.solo)
                    track.name?.let { put("name", it) }
                    put("clips", JSONArray().apply {
                        track.clips.forEach { clip -> put(encodeClip(clip)) }
                    })
                })
            }
        })
        return root.toString()
    }

    /** Returns null for malformed JSON or an unknown content version. */
    fun decode(text: String): Project? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("version", 0) != VERSION) return null
        val tracksJson = root.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until tracksJson.length()).map { i ->
            val trackJson = tracksJson.getJSONObject(i)
            val clipsJson = trackJson.optJSONArray("clips") ?: JSONArray()
            Track(
                id = trackJson.getString("id"),
                kind = TrackKind.valueOf(trackJson.getString("kind")),
                muted = trackJson.optBoolean("muted", false),
                visible = trackJson.optBoolean("visible", true),
                locked = trackJson.optBoolean("locked", false),
                name = trackJson.optString("name").takeIf { it.isNotBlank() },
                volume = trackJson.optDouble("volume", 1.0).toFloat()
                    .let {
                        if (it.isFinite()) it.coerceIn(0f, MAX_TRACK_VOLUME) else 1f
                    },
                solo = trackJson.optBoolean("solo", false),
                clips = (0 until clipsJson.length()).map { c -> decodeClip(clipsJson.getJSONObject(c)) },
            )
        }
        Project(
            id = root.getString("id"),
            name = root.optString("name", "未命名工程"),
            createdAt = root.optLong("createdAt", 0L),
            updatedAt = root.optLong("updatedAt", 0L),
            width = root.optInt("width", 1080),
            height = root.optInt("height", 1920),
            originalWidth = root.optInt("originalWidth", root.optInt("width", 1080)),
            originalHeight = root.optInt("originalHeight", root.optInt("height", 1920)),
            fps = root.optInt("fps", 30),
            colorAdjust = root.optJSONObject("colorAdjust")?.let { adjust ->
                ColorAdjust(
                    brightness = adjust.optInt("brightness", 0),
                    contrast = adjust.optInt("contrast", 0),
                    saturation = adjust.optInt("saturation", 0),
                    warmth = adjust.optInt("warmth", 0),
                    sharpen = adjust.optInt("sharpen", 0),
                ).normalized()
            } ?: ColorAdjust(),
            canvasBackground = root.optJSONObject("canvasBackground")?.let { bg ->
                CanvasBackground(
                    mode = runCatching {
                        CanvasBackgroundMode.valueOf(
                            bg.optString("mode", CanvasBackgroundMode.SOLID.name),
                        )
                    }.getOrDefault(CanvasBackgroundMode.SOLID),
                    color = bg.optInt("color", CanvasBackground.DEFAULT_COLOR),
                    gradientStart = bg.optInt(
                        "gradientStart",
                        CanvasBackground.DEFAULT_GRADIENT_START,
                    ),
                    gradientEnd = bg.optInt(
                        "gradientEnd",
                        CanvasBackground.DEFAULT_GRADIENT_END,
                    ),
                    blurRadius = bg.optInt("blurRadius", CanvasBackground.DEFAULT_BLUR_RADIUS),
                ).normalized()
            } ?: CanvasBackground(),
            tracks = tracks,
            playheadMs = root.optLong("playheadMs", 0L).coerceAtLeast(0L),
            zoomPxPerSec = root.optDouble("zoomPxPerSec", DEFAULT_ZOOM_PX_PER_SEC.toDouble())
                .toFloat()
                .let { if (it.isFinite()) it.coerceIn(MIN_ZOOM_PX_PER_SEC, MAX_ZOOM_PX_PER_SEC) else DEFAULT_ZOOM_PX_PER_SEC },
            snapEnabled = root.optBoolean("snapEnabled", true),
            rippleDelete = root.optBoolean("rippleDelete", false),
            previewRatio = root.optDouble("previewRatio", 0.45).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0.30f, 0.70f) else 0.45f },
            pauseOnScrub = root.optBoolean("pauseOnScrub", true),
            originalAudio = root.optBoolean("originalAudio", true),
            showBeats = root.optBoolean("showBeats", false),
            markers = root.optJSONArray("markers")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val atMs = item.optLong("atMs", -1L)
                    if (atMs < 0L) {
                        null
                    } else {
                        Marker(
                            atMs = atMs,
                            beat = item.optBoolean("beat", true),
                            label = item.optString("label", ""),
                            sourceClipId = item.optString("sourceClipId", "")
                                .takeIf { it.isNotBlank() },
                        )
                    }
                }.sortedBy { it.atMs }
            }.orEmpty(),
            beatPulse = root.optBoolean("beatPulse", false),
            proxyPreview = root.optBoolean("proxyPreview", true),
            exportedAt = root.optLong("exportedAt", 0L).takeIf { it > 0L },
            exportSettings = decodeExportSettings(root.optJSONObject("exportSettings")),
        )
    }.getOrNull()

    /** Old projects have no `exportSettings`; they get the defaults. */
    private fun decodeExportSettings(json: JSONObject?): ExportSettings {
        if (json == null) return ExportSettings()
        return ExportSettings(
            resolution = runCatching {
                ExportResolution.valueOf(
                    json.optString("resolution", ExportResolution.P1080.name),
                )
            }.getOrDefault(ExportResolution.P1080),
            fps = json.optInt("fps", 0),
            codec = runCatching {
                ExportCodec.valueOf(json.optString("codec", ExportCodec.H264.name))
            }.getOrDefault(ExportCodec.H264),
            bitrateMbps = json.optInt("bitrateMbps", 8),
            audioKbps = json.optInt("audioKbps", 192),
            name = json.optString("name", ""),
            encoder = runCatching {
                ExportEncoder.valueOf(
                    json.optString("encoder", ExportEncoder.GL.name),
                )
            }.getOrDefault(ExportEncoder.GL),
        ).normalized()
    }

    private fun encodeClip(clip: Clip): JSONObject = JSONObject().apply {
        put("id", clip.id)
        put("sourcePath", clip.sourcePath)
        put("sourceDurationMs", clip.sourceDurationMs)
        put("inMs", clip.inMs)
        put("outMs", clip.outMs)
        put("timelineStartMs", clip.timelineStartMs)
        put("speed", clip.speed.toDouble())
        clip.speedCurve?.let { curve ->
            put("speedCurve", JSONArray().apply {
                curve.points.forEach { point ->
                    put(JSONObject().apply {
                        put("timeRatio", point.timeRatio.toDouble())
                        put("speed", point.speed.toDouble())
                    })
                }
            })
        }
        put("volume", clip.volume.toDouble())
        put("muted", clip.muted)
        put("fadeInMs", clip.fadeInMs)
        put("fadeOutMs", clip.fadeOutMs)
        put("transform", JSONObject().apply {
            put("scale", clip.transform.scale.toDouble())
            put("x", clip.transform.x.toDouble())
            put("y", clip.transform.y.toDouble())
            put("rotation", clip.transform.rotation.toDouble())
            put("alpha", clip.transform.alpha.toDouble())
        })
        clip.text?.let { text ->
            put("text", JSONObject().apply {
                put("text", text.text)
                put("sizePx", text.sizePx)
                put("colorHex", text.colorHex)
                put("fontFamily", text.fontFamily)
                put("bold", text.bold)
                put("italic", text.italic)
                put("strokePx", text.strokePx)
                put("strokeColor", text.strokeColor)
                put("shadowPx", text.shadowPx)
                put("shadowColor", text.shadowColor)
                text.boxColor?.let { put("boxColor", it) }
                put("boxPaddingPx", text.boxPaddingPx)
                put("align", text.align)
                put("lineSpacing", text.lineSpacing.toDouble())
                put("maxWidthFrac", text.maxWidthFrac.toDouble())
                put("enterAnim", TextAnim.enter(text.enterAnim))
                put("exitAnim", TextAnim.exit(text.exitAnim))
                put("loopAnim", TextAnim.loop(text.loopAnim))
                put("animMs", text.animMs.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS))
                put("enterEasing", TextEasing.normalize(text.enterEasing))
                put("exitEasing", TextEasing.normalize(text.exitEasing))
                put("loopEasing", TextEasing.normalize(text.loopEasing))
                TextPresets.normalize(text.presetId).takeIf { it.isNotEmpty() }
                    ?.let { put("presetId", it) }
                text.colorHex2?.takeIf { it.isNotBlank() }?.let { put("colorHex2", it) }
            })
        }
        clip.stickerPath?.let { put("stickerPath", it) }
        clip.stickerAsset?.let { put("stickerAsset", it) }
        clip.vaultOrigin?.takeIf { it.isNotBlank() }?.let { put("vaultOrigin", it) }
        if (clip.stickerAnimated) put("stickerAnimated", true)
        if (clip.enterAnim != TextAnim.NONE) put("enterAnim", TextAnim.enter(clip.enterAnim))
        if (clip.exitAnim != TextAnim.NONE) put("exitAnim", TextAnim.exit(clip.exitAnim))
        if (clip.loopAnim != TextAnim.NONE) put("loopAnim", TextAnim.loop(clip.loopAnim))
        if (clip.animMs != DEFAULT_TEXT_ANIM_MS) {
            put("animMs", clip.animMs.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS))
        }
        if (clip.enterEasing != TextEasing.LINEAR) {
            put("enterEasing", TextEasing.normalize(clip.enterEasing))
        }
        if (clip.exitEasing != TextEasing.LINEAR) {
            put("exitEasing", TextEasing.normalize(clip.exitEasing))
        }
        if (clip.loopEasing != TextEasing.LINEAR) {
            put("loopEasing", TextEasing.normalize(clip.loopEasing))
        }
        clip.transitionIn?.let { transition ->
            put("transitionIn", JSONObject().apply {
                put("kind", transition.kind)
                put("durationMs", transition.durationMs)
            })
        }
        clip.effectId?.let { put("effectId", it) }
        clip.filterId?.let { put("filterId", it) }
        clip.lut?.let { lut ->
            put("lut", JSONObject().apply {
                put("name", lut.name)
                put("hash", lut.hash)
                put("size", lut.size)
            })
        }
        if (clip.strength != 1f) put("strength", clip.strength.coerceIn(0f, 1f).toDouble())
        clip.chromaKey?.normalized()?.let { chroma ->
            put("chromaKey", JSONObject().apply {
                put("color", chroma.keyColor)
                put("strength", chroma.strength)
                put("shadow", chroma.shadow)
                put("spill", chroma.spill)
            })
        }
        clip.beauty?.normalized()?.takeIf { !it.isNeutral }?.let { beauty ->
            put("beauty", JSONObject().apply {
                put("smooth", beauty.smooth)
                put("whiten", beauty.whiten)
                put("rosy", beauty.rosy)
            })
        }
        clip.voice?.let { put("voice", it.name) }
        clip.denoise?.let { put("denoise", it.name) }
        if (clip.blend != BlendMode.NORMAL) put("blend", clip.blend.name)
        clip.mask?.takeIf { it.isActive }?.normalized()?.let { mask ->
            put("mask", JSONObject().apply {
                put("shape", mask.shape.name)
                put("feather", mask.feather.toDouble())
                put("invert", mask.invert)
            })
        }
        if (clip.keyframes.isNotEmpty()) {
            put("keyframes", JSONArray().apply {
                clip.keyframes.forEach { key ->
                    put(JSONObject().apply {
                        put("atMs", key.atMs)
                        put("property", key.property)
                        put("value", key.value.toDouble())
                        put("easing", key.easing)
                    })
                }
            })
        }
    }

    private fun decodeClip(json: JSONObject): Clip {
        val transformJson = json.optJSONObject("transform") ?: JSONObject()
        val textJson = json.optJSONObject("text")
        return Clip(
            id = json.getString("id"),
            sourcePath = json.optString("sourcePath", ""),
            sourceDurationMs = json.optLong("sourceDurationMs", 0L),
            inMs = json.optLong("inMs", 0L),
            outMs = json.optLong("outMs", 0L),
            timelineStartMs = json.optLong("timelineStartMs", 0L),
            speed = json.optDouble("speed", 1.0).toFloat()
                .let { if (it.isFinite()) it.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED) else 1f },
            speedCurve = json.optJSONArray("speedCurve")?.takeIf { it.length() > 0 }?.let { array ->
                SpeedCurve.of(
                    (0 until array.length()).mapNotNull { i ->
                        val point = array.optJSONObject(i) ?: return@mapNotNull null
                        val ratio = point.optDouble("timeRatio", Double.NaN).toFloat()
                        val speed = point.optDouble("speed", Double.NaN).toFloat()
                        if (!ratio.isFinite() || !speed.isFinite()) null else {
                            SpeedPoint(ratio, speed)
                        }
                    },
                )
            },
            volume = json.optDouble("volume", 1.0).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0f, 2f) else 1f },
            muted = json.optBoolean("muted", false),
            fadeInMs = json.optInt("fadeInMs", 0).coerceIn(0, MAX_FADE_MS),
            fadeOutMs = json.optInt("fadeOutMs", 0).coerceIn(0, MAX_FADE_MS),
            transform = Transform(
                scale = transformJson.optDouble("scale", 1.0).toFloat(),
                x = transformJson.optDouble("x", 0.0).toFloat(),
                y = transformJson.optDouble("y", 0.0).toFloat(),
                rotation = transformJson.optDouble("rotation", 0.0).toFloat(),
                alpha = transformJson.optDouble("alpha", 1.0).toFloat(),
            ),
            text = textJson?.let {
                TextOverlay(
                    text = it.optString("text", ""),
                    sizePx = it.optInt("sizePx", 42),
                    colorHex = it.optString("colorHex", "#FFFFFF"),
                    fontFamily = it.optString("fontFamily", "sans"),
                    bold = it.optBoolean("bold", true),
                    italic = it.optBoolean("italic", false),
                    strokePx = it.optInt("strokePx", 0).coerceIn(0, 8),
                    strokeColor = it.optString("strokeColor", "#000000"),
                    shadowPx = it.optInt("shadowPx", 0).coerceIn(0, 16),
                    shadowColor = it.optString("shadowColor", "#000000"),
                    boxColor = it.optString("boxColor")
                        .takeIf { color -> color.isNotBlank() },
                    boxPaddingPx = it.optInt("boxPaddingPx", 12).coerceIn(0, 64),
                    align = it.optString("align", "center"),
                    lineSpacing = it.optDouble("lineSpacing", 1.0).toFloat()
                        .let { v -> if (v.isFinite()) v.coerceIn(0.8f, 1.6f) else 1f },
                    maxWidthFrac = it.optDouble("maxWidthFrac", 0.9).toFloat()
                        .let { v -> if (v.isFinite()) v.coerceIn(0.1f, 1f) else 0.9f },
                    enterAnim = TextAnim.enter(it.optString("enterAnim", TextAnim.NONE)),
                    exitAnim = TextAnim.exit(it.optString("exitAnim", TextAnim.NONE)),
                    loopAnim = TextAnim.loop(it.optString("loopAnim", TextAnim.NONE)),
                    animMs = it.optInt("animMs", DEFAULT_TEXT_ANIM_MS)
                        .coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS),
                    enterEasing = TextEasing.normalize(it.optString("enterEasing", TextEasing.LINEAR)),
                    exitEasing = TextEasing.normalize(it.optString("exitEasing", TextEasing.LINEAR)),
                    loopEasing = TextEasing.normalize(it.optString("loopEasing", TextEasing.LINEAR)),
                    presetId = TextPresets.normalize(it.optString("presetId", "")),
                    colorHex2 = it.optString("colorHex2").takeIf { c -> c.isNotBlank() },
                )
            },
            stickerPath = json.optString("stickerPath").takeIf { it.isNotBlank() },
            stickerAsset = json.optString("stickerAsset").takeIf { it.isNotBlank() },
            stickerAnimated = json.optBoolean("stickerAnimated", false),
            enterAnim = TextAnim.enter(json.optString("enterAnim", TextAnim.NONE)),
            exitAnim = TextAnim.exit(json.optString("exitAnim", TextAnim.NONE)),
            loopAnim = TextAnim.loop(json.optString("loopAnim", TextAnim.NONE)),
            animMs = json.optInt("animMs", DEFAULT_TEXT_ANIM_MS)
                .coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS),
            enterEasing = TextEasing.normalize(json.optString("enterEasing", TextEasing.LINEAR)),
            exitEasing = TextEasing.normalize(json.optString("exitEasing", TextEasing.LINEAR)),
            loopEasing = TextEasing.normalize(json.optString("loopEasing", TextEasing.LINEAR)),
            vaultOrigin = json.optString("vaultOrigin").takeIf { it.isNotBlank() },
            transitionIn = json.optJSONObject("transitionIn")?.let { transition ->
                Transition(
                    kind = transition.optString("kind", TransitionKind.DISSOLVE)
                        .takeIf { TransitionKind.isValid(it) } ?: TransitionKind.DISSOLVE,
                    durationMs = transition.optInt("durationMs", DEFAULT_TRANSITION_MS)
                        .coerceIn(MIN_TRANSITION_MS, MAX_TRANSITION_MS),
                )
            },
            keyframes = json.optJSONArray("keyframes")?.let { array ->
                (0 until array.length()).map { i ->
                    val key = array.getJSONObject(i)
                    Keyframe(
                        atMs = key.optLong("atMs", 0L),
                        property = key.optString("property", ""),
                        value = key.optDouble("value", 0.0).toFloat(),
                        easing = key.optString("easing", "LINEAR"),
                    )
                }
            }.orEmpty(),
            effectId = json.optString("effectId").takeIf { it.isNotBlank() },
            filterId = json.optString("filterId").takeIf { it.isNotBlank() },
            lut = json.optJSONObject("lut")?.let { lut ->
                LutRef(
                    name = lut.optString("name", "LUT"),
                    hash = lut.optString("hash"),
                    size = lut.optInt("size", 0),
                ).takeIf { it.hash.isNotBlank() && it.size > 0 }
            },
            strength = json.optDouble("strength", 1.0).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
            chromaKey = json.optJSONObject("chromaKey")?.let { chroma ->
                ChromaKey(
                    keyColor = chroma.optInt("color", ChromaKey.DEFAULT_KEY_COLOR),
                    strength = chroma.optInt("strength", ChromaKey.DEFAULT_STRENGTH),
                    shadow = chroma.optInt("shadow", ChromaKey.DEFAULT_SHADOW),
                    spill = chroma.optInt("spill", ChromaKey.DEFAULT_SPILL),
                ).normalized()
            },
            beauty = json.optJSONObject("beauty")?.let { beauty ->
                Beauty(
                    smooth = beauty.optInt("smooth", Beauty.DEFAULT_SMOOTH),
                    whiten = beauty.optInt("whiten", Beauty.DEFAULT_WHITEN),
                    rosy = beauty.optInt("rosy", Beauty.DEFAULT_ROSY),
                ).normalized().takeIf { !it.isNeutral }
            },
            voice = VoicePreset.from(json.optString("voice")),
            denoise = DenoisePreset.from(json.optString("denoise")),
            blend = BlendMode.from(json.optString("blend")),
            mask = json.optJSONObject("mask")?.let { mask ->
                MaskSpec(
                    shape = MaskShape.from(mask.optString("shape")),
                    feather = mask.optDouble("feather", 0.0).toFloat(),
                    invert = mask.optBoolean("invert", false),
                ).normalized()
            }?.takeIf { it.isActive },
        )
    }
}
