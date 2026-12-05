package com.mymd.app.ui.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import java.io.File

/**
 * System share sheet for plaintext media (issue #36, reused by the file
 * manager in issue #50). Every file is exposed through the app's
 * [FileProvider] with a temporary read grant, so nothing is copied.
 */
object MediaShare {

    /** Human-readable outcome; a null [message] means the chooser opened. */
    data class Result(val shared: Boolean, val message: String? = null)

    fun share(context: Context, items: List<MediaItem>): Result {
        val existing = items.filter { it.file.isFile }
        if (existing.isEmpty()) return Result(false, "文件不存在")

        val uris = ArrayList<Uri>(existing.size)
        var failures = 0
        existing.forEach { item ->
            val uri = runCatching {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    item.file,
                )
            }.getOrNull()
            if (uri != null) uris += uri else failures++
        }
        if (uris.isEmpty()) return Result(false, "分享失败")

        val mime = mimeOf(existing)
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        send.clipData = ClipData.newRawUri("MyMD", uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // A chooser always launches, so probe for a real handler first.
        val handler = context.packageManager
            .queryIntentActivities(send, 0)
            .any { it.activityInfo.packageName != context.packageName }
        if (!handler) return Result(false, "没有可用的分享应用")

        val chooser = Intent.createChooser(send, "分享").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val launched = runCatching { context.startActivity(chooser) }.isSuccess
        if (!launched) return Result(false, "没有可用的分享应用")
        return Result(true, if (failures > 0) "部分文件无法分享" else null)
    }

    fun mimeOf(items: List<MediaItem>): String {
        val types = items.map { item ->
            when (item.kind) {
                MediaKind.VIDEO -> "video/*"
                MediaKind.PHOTO -> "image/*"
                MediaKind.AUDIO -> "audio/*"
            }
        }.toSet()
        return if (types.size == 1) types.first() else "*/*"
    }

    /** True when [file] lives anywhere under `media/导出/` (issue #48). */
    fun isExport(file: File, exportsDir: File): Boolean =
        file.absoluteFile.toPath().normalize().startsWith(
            exportsDir.absoluteFile.toPath().normalize(),
        )
}
