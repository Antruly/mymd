package com.mymd.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.VaultStore
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.util.formatDuration
import com.mymd.app.ui.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Arrays

/**
 * Compact key label + password row for the editor's `保险箱` source (issue
 * #24). Unlocking reuses the existing [VaultStore] session; the caller keeps
 * it for the editor session only.
 */
@Composable
internal fun VaultUnlockRow(
    store: VaultStore,
    onUnlocked: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val keyLabel = remember(store) { store.activeKey()?.label ?: "未加载密钥" }
    val localKey = remember(store) { store.localKeyAvailable() }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (password.isEmpty() || busy) return
        busy = true
        error = false
        scope.launch {
            val chars = password.toCharArray()
            val result = runCatching { store.unlock(chars) }
            Arrays.fill(chars, '\u0000')
            busy = false
            if (result.isSuccess) {
                password = ""
                onUnlocked()
            } else {
                error = true
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "保险箱已锁定 · 密钥 $keyLabel",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = password,
                onValueChange = {
                    password = it
                    error = false
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = {
                    Text("密码", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                },
                visualTransformation = if (visible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                ),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            imageVector = if (visible) {
                                Icons.Filled.VisibilityOff
                            } else {
                                Icons.Filled.Visibility
                            },
                            contentDescription = if (visible) "隐藏密码" else "显示密码",
                            tint = Palette.Muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Accent,
                    unfocusedBorderColor = Palette.Line,
                    focusedTextColor = Palette.Ink,
                    unfocusedTextColor = Palette.Ink,
                    cursorColor = Palette.Accent,
                ),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                        if (password.isNotEmpty() && !busy) {
                            Palette.AccentBrush
                        } else {
                            androidx.compose.ui.graphics.SolidColor(Palette.Surface)
                        },
                    )
                    .clickable(enabled = password.isNotEmpty() && !busy, onClick = ::submit)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(
                    text = if (busy) "解锁中" else "解锁",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (password.isNotEmpty() && !busy) Palette.OnAccent else Palette.Muted,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = when {
                error && !localKey -> "密码或密钥不正确 · 请先在保险箱导入密钥"
                error -> "密码或密钥不正确"
                !localKey -> "本机未加载密钥，请先到保险箱导入"
                else -> "解锁后仅本次编辑可用"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (error) Palette.Danger else Palette.Muted,
        )
    }
}

/** One vault entry in the editor sheet or the photo-sticker dialog. */
@Composable
internal fun VaultEntryRow(
    entry: VaultEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Palette.Vault.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Palette.CanvasDeep),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (entry.isVideo) Icons.Filled.Movie else Icons.Filled.Photo,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.alias.ifBlank { "保险箱素材" },
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    entry.durationMs.takeIf { it > 0L }?.let { formatDuration(it) },
                    formatSize(entry.sizeBytes),
                    "保险箱",
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(50))
                .background(if (selected) Palette.Vault else Palette.Surface)
                .border(
                    width = 1.dp,
                    color = if (selected) Palette.Vault else Palette.Line,
                    shape = RoundedCornerShape(50),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = "已选择",
                    tint = Palette.OnAccent,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

/**
 * Photo-only vault picker used when a sticker clip should point at a picture
 * kept in the vault. It stays inside the editor session and does not open the
 * full vault screen.
 */
@Composable
internal fun VaultPhotoPickerDialog(
    store: VaultStore,
    onDismiss: () -> Unit,
    onPick: (VaultEntry) -> Unit,
) {
    val unlocked by store.unlocked.collectAsState()
    var entries by remember { mutableStateOf<List<VaultEntry>?>(null) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(unlocked) {
        if (!unlocked) {
            entries = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        entries = withContext(Dispatchers.IO) {
            runCatching { store.entries() }.getOrDefault(emptyList())
                .filter { !it.isVideo && it.trashedAt == null }
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("从保险箱选择照片") },
        text = {
            Column {
                if (!unlocked) {
                    VaultUnlockRow(store)
                } else if (loading) {
                    Box(
                        Modifier.fillMaxWidth().height(80.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("正在读取保险箱…", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                } else {
                    val list = entries.orEmpty()
                    if (list.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(80.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("保险箱里还没有照片", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(list, key = { it.blobName }) { entry ->
                                VaultEntryRow(entry = entry, selected = false) {
                                    onPick(entry)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = Palette.Muted) }
        },
    )
}
