package com.mymd.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mymd.app.audio.VoiceRecorder
import com.mymd.app.ui.theme.Palette

/**
 * Live recording sheet for 录音/配音 (issue #86): elapsed time, RMS waveform,
 * pause/resume, cancel and stop. Dismissing is only possible through one of
 * those actions while a take is running, so a stray tap cannot lose it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordingSheet(
    state: VoiceRecorder.State,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    val writing = state.phase == VoiceRecorder.Phase.FINALIZING
    val paused = state.phase == VoiceRecorder.Phase.PAUSED
    ModalBottomSheet(
        onDismissRequest = { },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF16233A),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            writing -> "正在写入录音"
                            paused -> "录音已暂停"
                            else -> "正在录音"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.Ink,
                    )
                    Text(
                        text = "起始位置 ${formatRecordTime(state.trackStartMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
                if (!writing) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (paused) Palette.Muted else Palette.Danger),
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    text = formatRecordTime(state.elapsedMs),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Palette.Ink,
                )
            }

            Waveform(levels = state.levels, active = !paused && !writing)

            Text(
                text = "画面会继续播放；麦克风只录入人声，不会录入视频声音。" +
                    "监听已关闭，避免扬声器啸叫。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )

            if (writing) {
                Text(
                    text = "正在编码为 44.1 kHz 单声道 M4A…",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Audio,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !writing,
                    modifier = Modifier.weight(1f),
                ) { Text("取消") }
                Button(
                    onClick = if (paused) onResume else onPause,
                    enabled = !writing,
                    modifier = Modifier.weight(1f),
                ) { Text(if (paused) "继续" else "暂停") }
                Button(
                    onClick = onStop,
                    enabled = !writing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Audio,
                        contentColor = Color(0xFF201306),
                    ),
                    modifier = Modifier.weight(1.2f),
                ) { Text(if (writing) "写入中…" else "停止并添加") }
            }
        }
    }
}

/** Rolling RMS envelope; newest samples sit at the right edge. */
@Composable
private fun Waveform(levels: List<Float>, active: Boolean) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0C1524)),
    ) {
        val centerY = size.height / 2f
        drawLine(
            color = Palette.Muted.copy(alpha = 0.30f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.dp.toPx(),
        )
        if (levels.isEmpty()) return@Canvas
        val slot = size.width / VoiceRecorder.MAX_LEVELS
        val barWidth = (slot * 0.62f).coerceAtLeast(1.dp.toPx())
        val start = size.width - levels.size * slot
        val color = if (active) Palette.Audio else Palette.Audio.copy(alpha = 0.55f)
        levels.forEachIndexed { index, level ->
            val amplitude = (level.coerceIn(0f, 1f) * size.height * 0.44f)
                .coerceAtLeast(1.dp.toPx())
            drawRoundRect(
                color = color,
                topLeft = Offset(start + index * slot + (slot - barWidth) / 2f, centerY - amplitude),
                size = Size(barWidth, amplitude * 2f),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/** `mm:ss` for the sheet's clocks. */
internal fun formatRecordTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}
