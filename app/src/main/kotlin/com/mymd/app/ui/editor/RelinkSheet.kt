package com.mymd.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.data.MediaRepository
import com.mymd.app.model.Clip
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 重新定位 sheet for a clip whose source file is gone (EDITOR-SPEC §15,
 * issue #23b). Media in the library is listed by descending name similarity to
 * the missing file; picking one re-points the clip and leaves every other
 * property (in/out, speed, transform, keyframes) untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelinkSheet(
    clip: Clip,
    repository: MediaRepository,
    onDismiss: () -> Unit,
    onPick: (MediaItem) -> Unit,
) {
    var candidates by remember(clip.id) { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(clip.id) {
        val library = withContext(Dispatchers.IO) {
            runCatching {
                repository.listVideos() + repository.listPhotos() + repository.listAudio()
            }.getOrDefault(emptyList())
        }
        val ranked = EditorChecks.rankRelinkCandidates(
            clip.sourcePath,
            library.map { it.file.absolutePath },
        )
        val byPath = library.associateBy { it.file.absolutePath }
        candidates = ranked.mapNotNull(byPath::get)
    }
    val missingName = clip.sourcePath.substringAfterLast('/').ifBlank { "素材" }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "重新定位素材",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
            Text(
                text = "$missingName 已移动或删除 · 选一个文件替换",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            val loaded = candidates
            when {
                loaded == null -> Text(
                    "正在查找素材…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
                loaded.isEmpty() -> Column {
                    Text(
                        "媒体库里还没有可替换的文件，先导入素材再回来。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                    Spacer(Modifier.padding(top = 4.dp))
                }
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(loaded, key = { it.file.absolutePath }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPick(item) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Palette.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when (item.kind) {
                                        MediaKind.VIDEO -> "视频"
                                        MediaKind.PHOTO -> "照片"
                                        MediaKind.AUDIO -> "音频"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Palette.Muted,
                                )
                            }
                            Text(
                                "替换",
                                style = MaterialTheme.typography.labelMedium,
                                color = Palette.Accent,
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = Palette.Muted, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
        }
    }
}
