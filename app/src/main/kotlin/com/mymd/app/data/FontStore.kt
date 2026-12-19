package com.mymd.app.data

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import com.mymd.app.model.TEXT_FONT_CUSTOM_PREFIX
import java.io.File
import java.util.Locale

/**
 * Imported text fonts (issue #96): TTF/OTF copies live under
 * `AppDirs.fonts` and are referenced by [com.mymd.app.model.TextOverlay.fontFamily]
 * as `custom:<file name>`. The built-in three families stay `sans`, `serif`
 * and `mono`; this object only owns the imported ones.
 */
object FontStore {

    data class FontEntry(val fileName: String, val label: String)

    private const val MAX_FONT_BYTES = 20L * 1024 * 1024
    private val EXTENSIONS = setOf("ttf", "otf", "ttc")

    /** Typefaces are expensive to parse; keep one per file and style. */
    private val typefaceCache = HashMap<String, Typeface>()

    /** Root app-files directory; also holds the media folders from [AppDirs]. */
    private fun appRoot(): File =
        AppDirs.mediaRoot.absoluteFile.parentFile ?: AppDirs.mediaRoot

    /** App-files folder holding imported TTF/OTF fonts (`files/fonts`). */
    fun dir(): File = File(appRoot(), "fonts")

    fun isCustom(fontFamily: String): Boolean =
        fontFamily.startsWith(TEXT_FONT_CUSTOM_PREFIX)

    /** The stored file name of a `custom:` family, or null when malformed. */
    fun fileName(fontFamily: String): String? {
        if (!isCustom(fontFamily)) return null
        val name = fontFamily.removePrefix(TEXT_FONT_CUSTOM_PREFIX)
        return name.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains("..") }
    }

    /** The app-files file behind a `custom:` family, only when it exists. */
    fun fileFor(fontFamily: String): File? =
        fileName(fontFamily)?.let { name -> File(dir(), name).takeIf { it.isFile } }

    fun list(): List<FontEntry> {
        val folder = dir()
        if (!folder.isDirectory) return emptyList()
        return folder.listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension.lowercase(Locale.US) in EXTENSIONS }
            .sortedBy { it.name.lowercase(Locale.US) }
            .map { FontEntry(it.name, it.nameWithoutExtension) }
    }

    /** Label shown on the panel: built-in names or the imported file's stem. */
    fun displayName(fontFamily: String): String = when {
        !isCustom(fontFamily) -> when (fontFamily) {
            "serif" -> "衬线"
            "mono" -> "等宽"
            else -> "系统"
        }
        else -> fontFamily.removePrefix(TEXT_FONT_CUSTOM_PREFIX)
            .substringBeforeLast('.')
            .ifBlank { "自定义" }
    }

    /**
     * Typeface for [fontFamily], including imported files. Returns null for a
     * missing or unreadable import so callers can fall back to the built-in.
     */
    @Synchronized
    fun typefaceFor(fontFamily: String, bold: Boolean, italic: Boolean): Typeface? {
        if (!isCustom(fontFamily)) return null
        val file = fileFor(fontFamily) ?: return null
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val key = "${file.absolutePath}#$style"
        return typefaceCache[key] ?: runCatching {
            val base = Typeface.createFromFile(file)
            Typeface.create(base, style)
        }.getOrNull()?.also { typefaceCache[key] = it }
    }

    /**
     * Copies the font behind [uri] into `AppDirs.fonts` and returns its stored
     * file name, or null when the pick is not a readable TTF/OTF. The copy is
     * written to a temp file and validated with [Typeface.createFromFile]
     * before it becomes visible, so a broken import never shows in the list.
     */
    fun importFont(context: Context, uri: Uri): String? {
        val display = displayNameOf(context, uri)
        val ext = display.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext !in EXTENSIONS) return null
        val folder = dir()
        if (!folder.isDirectory && !folder.mkdirs()) return null
        val stem = display.substringBeforeLast('.').ifBlank { "font" }
        val base = sanitizeStem(stem)
        val temp = File(folder, ".import-${System.nanoTime()}.tmp")
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_FONT_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                }
                true
            } ?: false
            if (!copied) return null
            // Validate the actual font bytes before keeping the file.
            runCatching { Typeface.createFromFile(temp) }.getOrNull() ?: return null
            var candidate = "$base.$ext"
            var counter = 2
            while (File(folder, candidate).exists()) {
                candidate = "$base-$counter.$ext"
                counter++
            }
            val target = File(folder, candidate)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = false)
                temp.delete()
            }
            candidate
        } catch (_: Throwable) {
            null
        } finally {
            temp.delete()
        }
    }

    private fun displayNameOf(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
        val raw = queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "font.ttf"
        return raw.substringAfterLast('/').substringAfterLast(':')
    }

    private fun sanitizeStem(stem: String): String {
        val cleaned = stem.replace(Regex("""[^A-Za-z0-9._-]"""), "_").trim('_', '.')
        return cleaned.take(60).ifBlank { "font" }
    }
}
