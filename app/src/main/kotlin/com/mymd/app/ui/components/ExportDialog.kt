package com.mymd.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mymd.app.edit.ExportStage
import com.mymd.app.ui.theme.Palette
import kotlin.math.roundToInt

/** State of a long-running editor export shown by [ExportDialog]. */
data class ExportState(
    val running: Boolean,
    val fraction: Float,
    val label: String,
    val error: String? = null,
    /** Stage that failed or is running; shown as `阶段：编码中` (issue #47). */
    val stage: ExportStage? = null,
    /** Whether the partial file + prepared audio survive for a retry. */
    val canRetry: Boolean = false,
    /** True when the retry continues at the last finished segment (#72). */
    val segmented: Boolean = false,
    /** Wall-clock time of the last completed stage, 0 when unknown. */
    val lastCompletedAt: Long = 0L,
)

/**
 * Blocking export dialog: progress + cancel while running, the failure text
 * with the stage that broke and `从断点重试` afterwards (issue #47). Never
 * dismissed by back or an outside tap.
 */
@Composable
fun ExportDialog(
    state: ExportState,
    onCancel: () -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val fraction = state.fraction.coerceIn(0f, 1f)
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Text(
                    text = if (state.error == null) "正在导出" else "导出失败",
                    style = MaterialTheme.typography.titleMedium,
                    color = Palette.Ink,
                )
                Spacer(Modifier.height(16.dp))

                if (state.error != null) {
                    if (state.stage != null) {
                        Text(
                            text = "失败阶段：${state.stage.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        text = state.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Danger,
                    )
                    if (state.canRetry) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (state.segmented) {
                                "已完成的分段和音频已保留，可从断点重试；重试只编码剩余分段。"
                            } else {
                                "已保留已解码的音频和未完成的文件，可从断点重试；" +
                                    "视频会从第一帧重新编码。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (state.canRetry && onRetry != null) {
                            TextButton(onClick = onRetry) {
                                Text("从断点重试", color = Palette.Accent)
                                }
                        }
                        TextButton(onClick = onCancel) {
                            Text("关闭", color = Palette.Muted)
                        }
                    }
                } else {
                    if (state.stage != null) {
                        Text(
                            text = "阶段：${state.stage.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = Palette.Accent,
                        trackColor = Palette.Line,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${(fraction * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onCancel) {
                            Text("取消", color = Palette.Muted)
                        }
                    }
                }
            }
        }
    }
}
