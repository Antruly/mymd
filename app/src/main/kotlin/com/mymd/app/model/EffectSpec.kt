package com.mymd.app.model

/**
 * Effect and filter presets that can live on their own timeline tracks
 * (issue #84). The [shaderId] is the `uMode` uniform of the compositor's
 * post-processing shader; the render plan and both render paths consume the
 * same enum, so preview and export cannot diverge.
 *
 * Filters are colour-matrix / LUT approximations of the CapCut presets;
 * imported `.cube` LUTs use [LUT_SHADER_ID] plus the texture stored under
 * [Clip.lut].
 */
enum class EffectPreset(val label: String, val shaderId: Int, val hint: String) {
    BLUR("模糊", 1, "半径 0–40 px"),
    GLITCH("闪动", 2, "错位与色散"),
    SCANLINE("扫描线", 3, "横向扫描条纹"),
    GLOW("发光", 4, "高光溢出"),
    GRAIN("颗粒", 5, "胶片颗粒"),
    SHARPEN("锐化", 6, "边缘增强"),
    ;

    companion object {
        fun from(name: String?): EffectPreset? = entries.firstOrNull { it.name == name }
    }
}

/** The eight built-in 滤镜 presets (issue #84); 原片 is the identity. */
enum class FilterPreset(val label: String, val shaderId: Int) {
    ORIGINAL("原片", 10),
    VIVID("鲜明", 11),
    SOFT("柔和", 12),
    BLACK_WHITE("黑白", 13),
    WARM("暖阳", 14),
    COOL("冷调", 15),
    FILM("胶片", 16),
    FADE("褪色", 17),
    ;

    companion object {
        /** `filterId` of an imported LUT track item. */
        const val LUT_ID = "LUT"

        /** `uMode` of the 3D LUT lookup; matched by the GL shader. */
        const val LUT_SHADER_ID = 20

        fun from(name: String?): FilterPreset? = entries.firstOrNull { it.name == name }

        /** Imported LUTs reuse the [LUT_ID] filter id plus the entry's own name. */
        fun labelOf(filterId: String?, lutName: String? = null): String = when (filterId) {
            LUT_ID -> lutName?.takeIf { it.isNotBlank() }?.let { "LUT · $it" } ?: "LUT"
            else -> from(filterId)?.label ?: "滤镜"
        }
    }
}

/**
 * An imported `.cube` LUT stored under the app cache by content hash
 * (issue #84). [size] is the 3D texture edge after import; 1D LUTs are
 * expanded to a cube so one shader path samples every LUT.
 */
data class LutRef(
    val name: String,
    val hash: String,
    val size: Int,
)

/**
 * One effect or filter applied to everything drawn below it (issue #84).
 * [z] is the compositing slot of the owning track: the layer stack is flushed
 * and the post pass runs before layers with a higher z are drawn, which is
 * exactly what "affects V1 and V2 under this track" means. [amount] is 0..1.
 */
data class EffectSpec(
    val kind: EffectKind,
    val presetId: String,
    val amount: Float,
    val z: Int,
    val startMs: Long,
    val endMs: Long,
    val lutHash: String? = null,
    val lutSize: Int = 0,
) {
    /** `uMode` of the compositor post shader. */
    val shaderMode: Int
        get() = when (kind) {
            EffectKind.EFFECT -> EffectPreset.from(presetId)?.shaderId ?: 0
            EffectKind.FILTER ->
                if (presetId == FilterPreset.LUT_ID) {
                    FilterPreset.LUT_SHADER_ID
                } else {
                    FilterPreset.from(presetId)?.shaderId ?: 0
                }
        }

    /** True for an imported LUT filter item. */
    val isLut: Boolean
        get() = kind == EffectKind.FILTER && presetId == FilterPreset.LUT_ID
}

enum class EffectKind { EFFECT, FILTER }

/** True for the two independent effect track kinds (issue #84). */
val TrackKind.isEffectTrack: Boolean
    get() = this == TrackKind.EFFECT || this == TrackKind.FILTER

/** True when this clip is an effect/filter track item rather than media. */
val Clip.isEffectItem: Boolean
    get() = effectId != null || filterId != null

/**
 * Preset label shown on the strip and in the inspector. `lutName` is the
 * imported LUT's display name (the Clip keeps only its [LutRef]); absent for
 * built-in presets.
 */
fun clipEffectLabel(
    clip: Clip,
    lutName: String? = clip.lut?.name,
): String = when {
    clip.filterId != null -> FilterPreset.labelOf(clip.filterId, lutName)
    clip.effectId != null -> EffectPreset.from(clip.effectId)?.label ?: "特效"
    else -> "特效"
}
