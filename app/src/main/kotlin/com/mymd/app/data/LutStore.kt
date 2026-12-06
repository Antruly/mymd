package com.mymd.app.data

import android.content.Context
import com.mymd.app.model.LutCube
import com.mymd.app.model.LutCubeParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** One LUT in the user's library; [file] is the cached `.cube` copy. */
data class LutEntry(
    val name: String,
    val hash: String,
    val size: Int,
    val file: File,
) {
    /** Content hash of the source file; also the GL texture cache key. */
    val id: String get() = hash
}

/**
 * Imported `.cube` LUTs (issue #84), stored under `cacheDir/luts/` with a
 * content-hash file name plus a small `index.json` for the display names.
 * The cache is app-internal and disposable: deleting it makes an imported LUT
 * fall back to the identity, never loses a project (the project JSON keeps the
 * name, hash and size).
 *
 * Deliberately not a [CacheStore] category: LUTs are user-imported content,
 * and `clearAll` only reclaims regenerable thumbnails/proxies.
 */
class LutStore(context: Context) {

    private val root = File(context.cacheDir, "luts")
    private val indexFile = File(root, "index.json")

    /** Every imported LUT whose file still exists, sorted by name. */
    @Synchronized
    fun list(): List<LutEntry> = readIndex()
        .filter { entry -> entry.file.isFile }
        .sortedBy { it.name.lowercase() }

    /** The cached copy of [hash], or null when it was cleaned up. */
    @Synchronized
    fun find(hash: String): LutEntry? {
        if (hash.isBlank()) return null
        val entry = readIndex().firstOrNull { it.hash == hash }
        return entry?.takeIf { it.file.isFile }
    }

    /**
     * Parses and stores [bytes] as [name]. Refuses files over
     * [LutCubeParser.MAX_FILE_BYTES] before parsing, and refuses anything the
     * parser rejects (unsupported size, malformed rows). Re-importing the same
     * content returns the existing entry instead of a duplicate.
     */
    @Synchronized
    fun import(name: String, bytes: ByteArray): LutImportResult {
        if (bytes.size > LutCubeParser.MAX_FILE_BYTES) {
            return LutImportResult(entry = null, error = "LUT 文件超过 4 MB，无法导入")
        }
        val hash = sha256(bytes)
        find(hash)?.let { return LutImportResult(it, error = null) }
        val parsed = LutCubeParser.parse(bytes.toString(Charsets.UTF_8), hash)
        if (!parsed.ok) return LutImportResult(null, parsed.error ?: "LUT 解析失败")
        val cube = parsed.cube ?: return LutImportResult(null, "LUT 解析失败")
        if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) {
            return LutImportResult(null, "无法创建 LUT 缓存目录")
        }
        val displayName = name.substringBeforeLast('.').ifBlank { "LUT ${hash.take(6)}" }
        val target = File(root, "$hash.cube")
        val temp = File(root, "$hash.cube.tmp")
        val entry = LutEntry(displayName, hash, cube.size, target)
        return runCatching {
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) error("写入失败")
            writeIndex(readIndex().filterNot { it.hash == hash } + entry)
            LutImportResult(entry, error = null)
        }.getOrElse {
            temp.delete()
            LutImportResult(null, "LUT 保存失败")
        }
    }

    /** Reads and decodes a cached LUT for the compositor; null when gone. */
    fun loadCube(hash: String): LutCube? {
        val entry = find(hash) ?: return null
        return runCatching {
            LutCubeParser.parse(entry.file.readText(Charsets.UTF_8), entry.hash).cube
        }.getOrNull()
    }

    /** Deletes one cached LUT; a project keeping the reference renders 原片. */
    @Synchronized
    fun delete(hash: String): Boolean {
        if (hash.isBlank()) return false
        val entry = readIndex().firstOrNull { it.hash == hash } ?: return false
        val deleted = entry.file.delete()
        writeIndex(readIndex().filterNot { it.hash == hash })
        return deleted
    }

    private fun readIndex(): List<LutEntry> {
        val text = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull()
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val hash = item.optString("hash")
                val size = item.optInt("size", 0)
                if (hash.isBlank() || size <= 0) return@mapNotNull null
                LutEntry(
                    name = item.optString("name", "LUT"),
                    hash = hash,
                    size = size,
                    file = File(root, "$hash.cube"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(entries: List<LutEntry>) {
        if (!root.isDirectory) root.mkdirs()
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().apply {
                put("name", entry.name)
                put("hash", entry.hash)
                put("size", entry.size)
            })
        }
        runCatching { indexFile.writeText(array.toString(), Charsets.UTF_8) }
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/** Outcome of [LutStore.import]; [error] is a user-facing Chinese line. */
data class LutImportResult(val entry: LutEntry?, val error: String?)
