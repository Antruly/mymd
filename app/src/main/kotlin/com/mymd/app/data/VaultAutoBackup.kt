package com.mymd.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.mymd.app.data.VaultBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps a copy of the encrypted vault in the public Downloads folder so the
 * data survives an uninstall that does not keep app storage. Only ciphertext
 * leaves the app dir; files keep their random names.
 */
object VaultAutoBackup {

    private const val FOLDER = "MyMD"
    private const val PREFIX = "MyMD-备份-"
    private const val KEEP = 3
    private const val THROTTLE_MS = 10 * 60 * 1000L

    /** True when a recent enough backup already exists. */
    fun isFresh(context: Context): Boolean {
        val prefs = context.getSharedPreferences("vault_backup", Context.MODE_PRIVATE)
        return System.currentTimeMillis() - prefs.getLong("last", 0L) < THROTTLE_MS
    }

    /**
     * Writes a ciphertext zip into Downloads/MyMD and trims older copies.
     * No-op below API 29 (scoped storage is what makes this permission-free).
     */
    suspend fun runIfNeeded(context: Context, store: VaultStore, force: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            if (!force && isFresh(context)) return@withContext false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext false
            val scratch = File(context.cacheDir, "vault-auto-${System.currentTimeMillis()}.zip")
            try {
                VaultBackup(store).export(scratch) {}
                if (scratch.length() <= 0L) return@withContext false
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val name = "$PREFIX$stamp.zip"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext false
                resolver.openOutputStream(uri)?.use { out ->
                    scratch.inputStream().use { it.copyTo(out) }
                } ?: run {
                    resolver.delete(uri, null, null)
                    return@withContext false
                }
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null,
                    null,
                )
                context.getSharedPreferences("vault_backup", Context.MODE_PRIVATE)
                    .edit().putLong("last", System.currentTimeMillis()).commit()
                trim(context)
                true
            } catch (t: Throwable) {
                false
            } finally {
                scratch.delete()
            }
        }

    /** Backups that are already sitting in Downloads/MyMD. */
    fun list(context: Context): List<Pair<String, Uri>> {
        val result = ArrayList<Pair<String, Uri>>()
        runCatching {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
            )
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("$PREFIX%")
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Downloads.DATE_ADDED} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (!name.startsWith(PREFIX)) continue
                    val id = cursor.getLong(0)
                    val uri = Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        id.toString(),
                    )
                    result += name to uri
                }
            }
        }
        return result
    }

    private fun trim(context: Context) {
        val items = list(context)
        if (items.size <= KEEP) return
        runCatching {
            items.drop(KEEP).forEach { (_, uri) ->
                context.contentResolver.delete(uri, null, null)
            }
        }
    }
}
