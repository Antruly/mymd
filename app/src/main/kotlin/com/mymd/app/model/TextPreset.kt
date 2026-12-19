package com.mymd.app.model

import kotlin.math.roundToInt

/** How a 花字 preset paints the glyph fill. */
enum class TextFillStyle {
    SOLID,
    GRADIENT_VERTICAL,
    DUAL_SPLIT,
}

/** Background decoration of a 花字 preset. */
enum class TextBoxStyle {
    NONE,
    ROUNDED,
    PILL,
    STAMP,
    FILM,
    PAPER,
    TAG,
}

/** Extra outline / glow decoration of a 花字 preset. */
enum class TextDecor {
    NONE,
    OUTLINE,
    NEON,
    GOLD,
    COMIC,
}

/** Default style values a preset writes into [TextOverlay]. */
data class TextPresetStyle(
    val colorHex: String = "#FFFFFF",
    val colorHex2: String? = null,
    val fillStyle: TextFillStyle = TextFillStyle.SOLID,
    val decor: TextDecor = TextDecor.NONE,
    val fontFamily: String = "sans",
    val bold: Boolean = true,
    val italic: Boolean = false,
    val strokePx: Int = 0,
    val strokeColor: String = "#000000",
    val shadowPx: Int = 0,
    val shadowColor: String = "#000000",
    val boxStyle: TextBoxStyle = TextBoxStyle.NONE,
    val boxColor: String? = null,
    val boxAlpha: Float = 1f,
    val boxPaddingPx: Int = 12,
    val align: String = "center",
    val lineSpacing: Float = 1f,
)

/**
 * One local 花字 preset (issue #97). A preset is a pure style recipe: choosing
 * it copies [style] into the clip's [TextOverlay] and leaves the text, size
 * and animation alone. Every copied field is then an ordinary override that
 * the user can keep editing in the 样式 tab.
 */
data class TextPreset(
    val id: String,
    val label: String,
    val hint: String,
    val style: TextPresetStyle,
)

/** The resolved visual style consumed by the single text renderer. */
data class TextLook(
    val presetId: String,
    val fillStyle: TextFillStyle,
    val decor: TextDecor,
    val colorHex: String,
    val colorHex2: String?,
    val strokePx: Int,
    val strokeColor: String,
    val outerStrokePx: Int,
    val outerStrokeColor: String?,
    val shadowPx: Int,
    val shadowColor: String,
    val hardShadowPx: Int,
    val hardShadowColor: String?,
    val glowPx: Int,
    val glowColor: String?,
    val accentColor: String?,
    val boxStyle: TextBoxStyle,
    val boxColor: String?,
    val boxAlpha: Float,
    val boxPaddingPx: Int,
    val fontFamily: String,
    val bold: Boolean,
    val italic: Boolean,
    val align: String,
    val lineSpacing: Float,
)

/**
 * The 12 local 花字 presets (issue #97) and the single resolution function
 * from a clip's stored [TextOverlay.presetId] + overrides to [TextLook].
 *
 * Pure Kotlin (no Android imports) so the table and override logic run in
 * `testDebugUnitTest` and stay identical between preview and export.
 */
object TextPresets {

    const val NONE = ""

    val all: List<TextPreset> = listOf(
        TextPreset(
            id = "gradient",
            label = "渐变",
            hint = "青紫渐变 + 白描边",
            style = TextPresetStyle(
                colorHex = "#4FE3FF",
                colorHex2 = "#8C5CFF",
                fillStyle = TextFillStyle.GRADIENT_VERTICAL,
                strokePx = 3,
                strokeColor = "#FFFFFF",
                shadowPx = 4,
                shadowColor = "#000000",
            ),
        ),
        TextPreset(
            id = "outline",
            label = "描边",
            hint = "黄字黑边 + 白色外轮廓",
            style = TextPresetStyle(
                colorHex = "#FFD400",
                fillStyle = TextFillStyle.SOLID,
                decor = TextDecor.OUTLINE,
                strokePx = 5,
                strokeColor = "#000000",
                shadowPx = 3,
                shadowColor = "#000000",
            ),
        ),
        TextPreset(
            id = "highlight",
            label = "底色",
            hint = "白字红色底色块",
            style = TextPresetStyle(
                colorHex = "#FFFFFF",
                fillStyle = TextFillStyle.SOLID,
                strokePx = 0,
                shadowPx = 3,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.ROUNDED,
                boxColor = "#E53935",
                boxPaddingPx = 16,
            ),
        ),
        TextPreset(
            id = "duo",
            label = "双色",
            hint = "上黄下红双色字",
            style = TextPresetStyle(
                colorHex = "#FFD400",
                colorHex2 = "#FF4D4F",
                fillStyle = TextFillStyle.DUAL_SPLIT,
                strokePx = 4,
                strokeColor = "#111111",
                shadowPx = 3,
                shadowColor = "#000000",
            ),
        ),
        TextPreset(
            id = "stamp",
            label = "印章",
            hint = "米纸红印双框",
            style = TextPresetStyle(
                colorHex = "#C62828",
                fillStyle = TextFillStyle.SOLID,
                decor = TextDecor.NONE,
                fontFamily = "serif",
                strokePx = 0,
                shadowPx = 2,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.STAMP,
                boxColor = "#FFF3D6",
                boxPaddingPx = 18,
            ),
        ),
        TextPreset(
            id = "neon",
            label = "霓虹",
            hint = "粉紫霓虹发光",
            style = TextPresetStyle(
                colorHex = "#F2F7FF",
                colorHex2 = "#FF3DF2",
                fillStyle = TextFillStyle.SOLID,
                decor = TextDecor.NEON,
                strokePx = 2,
                strokeColor = "#7A2BFF",
                shadowPx = 0,
            ),
        ),
        TextPreset(
            id = "gold",
            label = "描金",
            hint = "鎏金渐变 + 深褐描边",
            style = TextPresetStyle(
                colorHex = "#FFE680",
                colorHex2 = "#B8860B",
                fillStyle = TextFillStyle.GRADIENT_VERTICAL,
                decor = TextDecor.GOLD,
                strokePx = 2,
                strokeColor = "#4A2A00",
                shadowPx = 4,
                shadowColor = "#000000",
            ),
        ),
        TextPreset(
            id = "film",
            label = "胶片",
            hint = "黑底齿孔电影条",
            style = TextPresetStyle(
                colorHex = "#FFF4D6",
                fillStyle = TextFillStyle.SOLID,
                fontFamily = "mono",
                strokePx = 0,
                shadowPx = 2,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.FILM,
                boxColor = "#141414",
                boxPaddingPx = 24,
            ),
        ),
        TextPreset(
            id = "comic",
            label = "漫画",
            hint = "黄字粗黑边 + 硬阴影",
            style = TextPresetStyle(
                colorHex = "#FFE53B",
                colorHex2 = "#FF4D4F",
                fillStyle = TextFillStyle.SOLID,
                decor = TextDecor.COMIC,
                bold = true,
                italic = true,
                strokePx = 5,
                strokeColor = "#000000",
                shadowPx = 5,
                shadowColor = "#000000",
            ),
        ),
        TextPreset(
            id = "typewriter",
            label = "打字机",
            hint = "米色纸卡等宽字",
            style = TextPresetStyle(
                colorHex = "#2B2622",
                fillStyle = TextFillStyle.SOLID,
                fontFamily = "mono",
                bold = false,
                strokePx = 0,
                shadowPx = 2,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.PAPER,
                boxColor = "#F5EFE0",
                boxPaddingPx = 20,
            ),
        ),
        TextPreset(
            id = "lyrics",
            label = "歌词",
            hint = "暖色渐变 + 半透胶囊",
            style = TextPresetStyle(
                colorHex = "#FFFFFF",
                colorHex2 = "#FFE066",
                fillStyle = TextFillStyle.GRADIENT_VERTICAL,
                strokePx = 3,
                strokeColor = "#3A1C71",
                shadowPx = 4,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.PILL,
                boxColor = "#101018",
                boxAlpha = 0.62f,
                boxPaddingPx = 18,
                lineSpacing = 1.15f,
            ),
        ),
        TextPreset(
            id = "label",
            label = "标签",
            hint = "蓝底白字胶囊标签",
            style = TextPresetStyle(
                colorHex = "#FFFFFF",
                fillStyle = TextFillStyle.SOLID,
                strokePx = 0,
                shadowPx = 3,
                shadowColor = "#000000",
                boxStyle = TextBoxStyle.TAG,
                boxColor = "#1E88E5",
                boxPaddingPx = 16,
            ),
        ),
    )

    private val byId: Map<String, TextPreset> = all.associateBy { it.id }

    /** The preset with [id], or null for the classic (no preset) style. */
    fun find(id: String): TextPreset? = byId[id]

    /** Keeps only ids this build knows; unknown ids fall back to [NONE]. */
    fun normalize(id: String): String = if (id in byId) id else NONE

    /**
     * Applies [preset] to [overlay], writing the preset's style values into
     * its fields (the stored overrides). Text, size, animation and wrapping
     * are preserved.
     */
    fun apply(preset: TextPreset, overlay: TextOverlay): TextOverlay {
        val style = preset.style
        return overlay.copy(
            presetId = preset.id,
            colorHex = style.colorHex,
            colorHex2 = style.colorHex2,
            fontFamily = style.fontFamily,
            bold = style.bold,
            italic = style.italic,
            strokePx = style.strokePx,
            strokeColor = style.strokeColor,
            shadowPx = style.shadowPx,
            shadowColor = style.shadowColor,
            boxColor = style.boxColor,
            boxPaddingPx = style.boxPaddingPx,
            align = style.align,
            lineSpacing = style.lineSpacing,
        )
    }

    /**
     * Sample overlay for the 3×4 thumbnail grid. [metricScale] enlarges the
     * design-pixel metrics together with the font so the miniature keeps the
     * preset's proportions while staying readable in a small cell.
     */
    fun sampleOverlay(
        preset: TextPreset,
        text: String = "花字",
        metricScale: Float = 3f,
    ): TextOverlay {
        val applied = apply(preset, TextOverlay(text = text, sizePx = 42))
        fun scaled(value: Int): Int =
            if (value <= 0) 0 else (value * metricScale).roundToInt().coerceAtLeast(1)
        return applied.copy(
            sizePx = scaled(42),
            strokePx = scaled(applied.strokePx),
            shadowPx = scaled(applied.shadowPx),
            boxPaddingPx = scaled(applied.boxPaddingPx),
        )
    }

    /** Style fields the user changed after [preset] was applied. */
    fun overrideLabels(overlay: TextOverlay): List<String> {
        val preset = find(overlay.presetId) ?: return emptyList()
        val style = preset.style
        val changed = mutableListOf<String>()
        fun same(a: String?, b: String?): Boolean =
            if (a == null || b == null) a == b else a.equals(b, ignoreCase = true)
        if (!same(overlay.colorHex, style.colorHex)) changed += "主色"
        if (!same(overlay.colorHex2, style.colorHex2)) changed += "副色"
        if (overlay.fontFamily != style.fontFamily) changed += "字体"
        if (overlay.bold != style.bold || overlay.italic != style.italic) changed += "字形"
        if (overlay.strokePx != style.strokePx || !same(overlay.strokeColor, style.strokeColor)) {
            changed += "描边"
        }
        if (overlay.shadowPx != style.shadowPx || !same(overlay.shadowColor, style.shadowColor)) {
            changed += "阴影"
        }
        if (!same(overlay.boxColor, style.boxColor) ||
            overlay.boxPaddingPx != style.boxPaddingPx
        ) {
            changed += "底色"
        }
        if (overlay.align != style.align || overlay.lineSpacing != style.lineSpacing) {
            changed += "排布"
        }
        return changed
    }
}

/**
 * Resolves the clip's preset id and current style fields into one [TextLook].
 * This is the only place that decides fill mode, decorations and box style;
 * both the preview and the exporter draw from the returned look.
 */
fun TextOverlay.resolveLook(): TextLook {
    val preset = TextPresets.find(TextPresets.normalize(presetId))
    val style = preset?.style
    val second = colorHex2?.takeIf { it.isNotBlank() } ?: style?.colorHex2
    val decor = style?.decor ?: TextDecor.NONE
    val baseBox = style?.boxStyle ?: TextBoxStyle.NONE
    val boxStyle = when {
        boxColor == null -> TextBoxStyle.NONE
        baseBox == TextBoxStyle.NONE -> TextBoxStyle.ROUNDED
        else -> baseBox
    }
    val outline = decor == TextDecor.OUTLINE || decor == TextDecor.COMIC
    val outerStrokePx = if (outline) strokePx.coerceIn(0, 8) + 2 else 0
    return TextLook(
        presetId = preset?.id ?: TextPresets.NONE,
        fillStyle = style?.fillStyle ?: TextFillStyle.SOLID,
        decor = decor,
        colorHex = colorHex,
        colorHex2 = second,
        strokePx = strokePx.coerceIn(0, 8),
        strokeColor = strokeColor,
        outerStrokePx = outerStrokePx,
        outerStrokeColor = if (outline) "#FFFFFF" else null,
        shadowPx = if (decor == TextDecor.COMIC) 0 else shadowPx.coerceIn(0, 16),
        shadowColor = shadowColor,
        hardShadowPx = if (decor == TextDecor.COMIC) shadowPx.coerceIn(0, 16) else 0,
        hardShadowColor = if (decor == TextDecor.COMIC) shadowColor else null,
        glowPx = if (decor == TextDecor.NEON) 14 else 0,
        glowColor = if (decor == TextDecor.NEON) second ?: colorHex else null,
        accentColor = if (decor == TextDecor.COMIC) second else null,
        boxStyle = boxStyle,
        boxColor = boxColor,
        boxAlpha = style?.boxAlpha ?: 1f,
        boxPaddingPx = boxPaddingPx.coerceIn(0, 64),
        fontFamily = fontFamily,
        bold = bold,
        italic = italic,
        align = align,
        lineSpacing = lineSpacing.coerceIn(0.8f, 1.6f),
    )
}
