package com.mymd.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymd.app.BuildConfig
import com.mymd.app.data.UpdateChecker
import com.mymd.app.data.UpdateInfo
import com.mymd.app.data.UpdateResult
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.theme.Palette
import kotlinx.coroutines.launch

/** About: repo links, release check, star/share and the privacy note. */
@Composable
fun AboutScreen() {
    val state = LocalAppState.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var checking by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var privacyOpen by remember { mutableStateOf(false) }

    fun notify(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun checkUpdate() {
        if (checking) return
        checking = true
        scope.launch {
            val result = UpdateChecker.check(BuildConfig.VERSION_NAME)
            checking = false
            when (result) {
                is UpdateResult.Available -> update = result.info
                UpdateResult.UpToDate -> notify("已是最新版本")
                is UpdateResult.Failed -> notify(result.reason)
            }
        }
    }

    AuroraBackground {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { state.back() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Palette.Ink,
                    )
                }
                Text(
                    text = "关于",
                    style = MaterialTheme.typography.titleLarge,
                    color = Palette.Ink,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard()

                GlassCard(Modifier.fillMaxWidth()) {
                    LinkRow(
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        title = "开源仓库",
                        value = BuildConfig.REPO_URL,
                        onClick = { openUrl(context, BuildConfig.REPO_URL) },
                    )
                    RowDivider()
                    UpdateRow(
                        checking = checking,
                        onClick = { checkUpdate() },
                    )
                    RowDivider()
                    LinkRow(
                        icon = Icons.Filled.Star,
                        title = "给个 Star",
                        value = "在 GitHub 上支持一下",
                        onClick = { openUrl(context, BuildConfig.REPO_URL) },
                    )
                    RowDivider()
                    LinkRow(
                        icon = Icons.Filled.Share,
                        title = "分享给朋友",
                        value = "把 MyMD 推荐给别人",
                        onClick = { shareApp(context) },
                    )
                }

                GlassCard(Modifier.fillMaxWidth()) {
                    LinkRow(
                        icon = Icons.Filled.VerifiedUser,
                        title = "开源协议 AGPL-3.0",
                        value = "查看 LICENSE",
                        onClick = { openUrl(context, BuildConfig.REPO_URL + "/blob/master/LICENSE") },
                    )
                    RowDivider()
                    LinkRow(
                        icon = Icons.Filled.Info,
                        title = "隐私说明",
                        value = "数据只留在本机",
                        onClick = { privacyOpen = true },
                    )
                }

                Text(
                    text = "所有媒体与密钥都保存在本机，MyMD 不收集、不上传任何内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }
    }

    update?.let { info ->
        UpdateDialog(
            info = info,
            onDownload = {
                update = null
                openUrl(context, info.pageUrl)
            },
            onDismiss = { update = null },
        )
    }

    if (privacyOpen) {
        AlertDialog(
            onDismissRequest = { privacyOpen = false },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Ink,
            title = {
                Text(text = "隐私说明", style = MaterialTheme.typography.titleMedium)
            },
            text = {
                Text(
                    text = "所有数据留在本机：视频、照片、音频与保险箱内容都写在应用私有目录，" +
                        "不会上传到任何服务器。检查更新只访问 GitHub 查看版本号，不发送任何个人数据。" +
                        "卸载前请先导出密钥与备份，否则密文会一并删除。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Ink,
                )
            },
            confirmButton = {
                TextButton(onClick = { privacyOpen = false }) {
                    Text(text = "知道了", color = Palette.Accent)
                }
            },
        )
    }
}

@Composable
private fun HeroCard() {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 26.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(82.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.dp, Palette.Line, RoundedCornerShape(22.dp))
                    .background(Palette.SurfaceHi),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(modifier = Modifier.size(82.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "MyMD",
                style = MaterialTheme.typography.headlineMedium,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "本机媒体工作台 · 不联网 · 不上传",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted,
            )
        }
    }
}

/** Renders the launcher icon through PackageManager; adaptive XML icons are not painters. */
@Composable
private fun AppIcon(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap = remember(context) {
        runCatching {
            val pm = context.packageManager
            val drawable = pm.getApplicationIcon(context.packageName)
            val size = drawable.intrinsicWidth.coerceAtLeast(96)
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            }
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    }
}

@Composable
private fun UpdateRow(checking: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = !checking, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = null,
            tint = Palette.Muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "检查更新",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (checking) "正在检查…" else "从 GitHub Releases 获取最新版本",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (checking) {
            Spacer(Modifier.width(12.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = Palette.Accent,
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
private fun LinkRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Palette.Muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .height(1.dp)
            .background(Palette.Line),
    )
}

@Composable
private fun UpdateDialog(
    info: UpdateInfo,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Ink,
        title = {
            Text(
                text = "发现新版本 v${info.version}",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (info.notes.isBlank()) {
                    Text(
                        text = "前往 GitHub Releases 查看详情。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                } else {
                    val notesScroll = rememberScrollState()
                    Text(
                        text = info.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(notesScroll),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDownload) {
                Text(text = "前往下载", color = Palette.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "稍后", color = Palette.Muted)
            }
        },
    )
}

private fun openUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No browser installed; nothing else to do.
    }
}

private fun shareApp(context: Context) {
    val text = "MyMD — 本机视频/照片管理与轻量编辑，支持加密保险箱与备份迁移。" +
        BuildConfig.RELEASES_PAGE
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, "分享给朋友")
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        // No share targets.
    }
}
