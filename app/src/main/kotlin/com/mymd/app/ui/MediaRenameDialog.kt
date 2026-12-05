package com.mymd.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mymd.app.data.MediaNaming
import com.mymd.app.model.MediaItem
import com.mymd.app.ui.components.a11yLabel
import com.mymd.app.ui.theme.Palette

/**
 * 重命名 dialog shared by the workbench quick sheet (issue #36) and the file
 * manager (issue #50): only the stem is editable, the extension stays fixed.
 * [onConfirm] receives the raw stem; the caller still validates and renames.
 */
@Composable
fun MediaRenameDialog(
    item: MediaItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var stem by remember(item.file.absolutePath) { mutableStateOf(MediaNaming.stemOf(item.name)) }
    val extension = MediaNaming.extensionOf(item.name)
    val maxStem = MediaNaming.maxStemLength(extension)
    val trimmed = stem.trim()
    val error = MediaNaming.validationError(stem, extension)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("重命名") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = stem,
                        onValueChange = { stem = MediaNaming.limitStem(it, extension) },
                        singleLine = true,
                        isError = error != null && trimmed.isNotEmpty(),
                        label = { Text("名称") },
                        modifier = Modifier
                            .weight(1f)
                            .a11yLabel("文件名称，最多 $maxStem 个字符"),
                    )
                    if (extension.isNotEmpty()) {
                        Text(
                            text = extension,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted,
                            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                        )
                    }
                }
                val hint = when {
                    error != null && trimmed.isNotEmpty() -> error
                    trimmed.isEmpty() -> "名称不能为空"
                    else -> "扩展名 $extension 保持不变 · 最多 $maxStem 个字符"
                }
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (error != null) Palette.Danger else Palette.Muted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(stem) },
                enabled = error == null,
            ) {
                Text(
                    "保存",
                    color = if (error == null) Palette.Accent else Palette.Muted,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = Palette.Muted)
            }
        },
    )
}
