package com.mymd.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TextPreset
import com.mymd.app.model.TextPresets
import com.mymd.app.ui.theme.Palette

/**
 * 文字 → 花字 page (issue #97): the 12 local presets in a 3×4 grid. Each
 * thumbnail is drawn by the same [drawTextOverlay] the preview and GL export
 * use, so the grid never shows a style the renderer cannot produce.
 */
@Composable
fun TextPresetPanel(
    overlay: TextOverlay,
    onApply: (TextOverlay) -> Unit,
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
) {
    val activeId = TextPresets.normalize(overlay.presetId)
    val active = TextPresets.find(activeId)
    val overrides = if (active != null) TextPresets.overrideLabels(overlay) else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "花字模板 · 选中即套用，之后可在「样式」继续改",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
        TextPresets.all.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { preset ->
                    PresetCell(
                        preset = preset,
                        selected = preset.id == activeId,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onEditStart()
                            onApply(TextPresets.apply(preset, overlay))
                            onEditEnd()
                        },
                    )
                }
                repeat(3 - row.size) {
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }
        if (active != null) {
            val suffix = if (overrides.isEmpty()) {
                "默认参数"
            } else {
                "已改：" + overrides.joinToString("、")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已套用「${active.label}」· ${active.hint} · $suffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Accent2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    onEditStart()
                    onApply(TextPresets.apply(active, overlay))
                    onEditEnd()
                }) {
                    Text("恢复默认", color = Palette.Accent)
                }
            }
        }
        Text(
            text = "预览与 GL 导出使用同一渲染；兼容（ffmpeg）导出仅保留主色、描边、阴影与底色，" +
                "渐变和花字装饰为离线近似。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            textAlign = TextAlign.Start,
        )
    }
}

@Composable
private fun PresetCell(
    preset: TextPreset,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Palette.Surface)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Palette.Accent else Palette.Line,
                shape = shape,
            )
            .clickable(onClickLabel = "花字 ${preset.label}", onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 4.dp),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val sample = TextPresets.sampleOverlay(preset, text = "花字", metricScale = 3f)
            drawTextOverlay(
                canvas = drawContext.canvas.nativeCanvas,
                text = sample,
                frameWidthPx = size.width,
                frameHeightPx = size.height,
                centerX = 0.5f,
                centerY = 0.5f,
                alpha = 1f,
            )
        }
        Text(
            text = preset.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Palette.Accent else Palette.Ink,
            maxLines = 1,
        )
    }
}
