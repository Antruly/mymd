package com.mymd.app.data

import com.mymd.app.crypto.CorruptVaultException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable zip backup over the vault directory.
 *
 * The archive carries ciphertext only: blobs keep their opaque on-disk names,
 * the encrypted index and canary travel as-is, and no plaintext file name,
 * folder name or alias is ever written into the zip. Importing validates the
 * canary and index against the current KEK before merging.
 */
class VaultBackup(private val store: VaultStore) {

    private val secureRandom = SecureRandom()

    /** Zips every file under vault/ (ciphertext only) into [target]. */
    suspend fun export(target: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        store.requireUnlocked()
        val vaultDir = AppDirs.vault
        if (!vaultDir.isDirectory) throw IllegalStateException("vault is locked")

        store.withIndexLock {
            val files = collectFiles(vaultDir)
            val total = files.sumOf { it.length() }.coerceAtLeast(1L)
            var written = 0L
            target.parentFile?.mkdirs()
            FileOutputStream(target).use { fileOut ->
                ZipOutputStream(fileOut).use { zip ->
                    for (file in files) {
                        val entry = ZipEntry(file.relativeTo(vaultDir).invariantSeparatorsPath)
                        entry.time = 0L
                        zip.putNextEntry(entry)
                        FileInputStream(file).use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                zip.write(buffer, 0, read)
                                written += read
                                onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
            onProgress(1f)
        }
        Unit
    }

    /** Validates then merges a backup zip; returns how many entries were added. */
    suspend fun import(zip: File, onProgress: (Float) -> Unit): Int = withContext(Dispatchers.IO) {
        store.requireUnlocked()
        if (!zip.isFile || zip.length() == 0L) {
            throw CorruptVaultException(VaultStore.MSG_INVALID_BACKUP)
        }
        AppDirs.ensure()
        val tempDir = File(AppDirs.vault, "import-" + randomHex(8))
        try {
            if (!tempDir.mkdirs()) throw CorruptVaultException(VaultStore.MSG_INVALID_BACKUP)
            onProgress(0f)
            try {
                extract(zip, tempDir, onProgress)
            } catch (e: CorruptVaultException) {
                throw e
            } catch (e: Exception) {
                throw CorruptVaultException(VaultStore.MSG_INVALID_BACKUP)
            }
            // Merge runs under the store's index lock; report its own 0..1 there.
            store.mergeBackupDir(tempDir) { value -> onProgress(0.5f + value * 0.5f) }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Extracts regular files into [targetDir], flattening to their base names
     * so no zip entry can escape the temp directory. Directory entries are
     * ignored; duplicate base names keep the first occurrence.
     */
    private fun extract(zip: File, targetDir: File, onProgress: (Float) -> Unit) {
        val seen = HashSet<String>()
        var processed = 0
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                val base = File(entry.name.replace('\\', '/')).name
                if (base.isEmpty() || base == "." || base == "..") continue
                if (!seen.add(base)) continue
                val outFile = File(targetDir, base)
                FileOutputStream(outFile).use { out ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
                processed++
                onProgress(minOf(0.5f, processed * 0.02f))
            }
        }
        onProgress(0.5f)
    }

    /** Top-level vault files; skips transient index temps and import scratch dirs. */
    private fun collectFiles(vaultDir: File): List<File> =
        vaultDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !file.name.endsWith(".tmp") &&
                    !file.name.startsWith("import-")
            }
            ?.sortedBy { it.name }
            ?: emptyList()

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(byteCount * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        val HEX = "0123456789abcdef".toCharArray()
    }
}
