package com.mymd.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatSize

/**
 * Delete choices shared by the workbench and the folder pages (issue #33):
 * moving to `media/.trash/` is the reversible default, permanent removal is
 * the explicit "these imported originals must go" path.
 */
@Composable
fun DeleteMediaDialog(
    fileName: String,
    sizeBytes: Long,
    onDismiss: () -> Unit,
    onTrash: () -> Unit,
    onPermanent: () -> Unit,
) {
    DeleteDialogFrame(onDismiss = onDismiss) {
        Text(
            text = "删除文件",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = fileName,
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${formatSize(sizeBytes)} · 仅从本机媒体库删除，不进保险箱回收站。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            text = "移到回收站后可在 7 天内撤销。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(12.dp))
        DeleteChoice("移入回收站（7 天可恢复）", Palette.Accent, onTrash)
        Spacer(Modifier.height(2.dp))
        DeleteChoice("彻底删除", Palette.Danger, onPermanent)
        CancelRow(onDismiss)
    }
}

@Composable
fun DeleteMediaBatchDialog(
    count: Int,
    totalBytes: Long,
    onDismiss: () -> Unit,
    onTrash: () -> Unit,
    onPermanent: () -> Unit,
) {
    DeleteDialogFrame(onDismiss = onDismiss) {
        Text(
            text = "删除 $count 项",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "已选 $count 个文件 · 共 ${formatSize(totalBytes)}",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.Ink,
        )
        Text(
            text = "仅从本机媒体库删除，不进保险箱回收站。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            text = "移到回收站后可在 7 天内撤销，一键恢复整批。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(12.dp))
        DeleteChoice("移入回收站（7 天可恢复）", Palette.Accent, onTrash)
        Spacer(Modifier.height(2.dp))
        DeleteChoice("彻底删除", Palette.Danger, onPermanent)
        CancelRow(onDismiss)
    }
}

/** Second confirmation before files bypass the recycle bin. */
@Composable
fun PermanentDeleteDialog(
    fileName: String?,
    count: Int,
    totalBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Palette.SurfaceHi)
                .border(1.dp, Palette.Line, RoundedCornerShape(22.dp))
                .padding(22.dp),
        ) {
            Text(
                text = if (count > 1) "彻底删除 $count 项？" else "彻底删除？",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (fileName != null) {
                    "「$fileName」· ${formatSize(totalBytes)}"
                } else {
                    "$count 个文件 · 共 ${formatSize(totalBytes)}"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "此操作无法撤销，文件会立即从本机删除。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Danger,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = Palette.Muted)
                }
                TextButton(onClick = onConfirm) {
                    Text("彻底删除", color = Palette.Danger)
                }
            }
        }
    }
}

@Composable
private fun DeleteDialogFrame(
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Palette.SurfaceHi)
                .border(1.dp, Palette.Line, RoundedCornerShape(22.dp))
                .padding(22.dp),
            content = content,
        )
    }
}

@Composable
private fun DeleteChoice(label: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .a11yButton(label, onTap = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
        )
    }
}

@Composable
private fun CancelRow(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onDismiss) {
            Text("取消", color = Palette.Muted)
        }
    }
}
