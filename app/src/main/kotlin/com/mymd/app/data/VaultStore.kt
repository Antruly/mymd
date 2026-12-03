package com.mymd.app.data

import android.content.Context
import android.content.SharedPreferences
import android.webkit.MimeTypeMap
import com.mymd.app.crypto.LocalKeyVault
import com.mymd.app.crypto.VaultCrypto
import com.mymd.app.crypto.VaultMeta
import com.mymd.app.crypto.VaultReader
import com.mymd.app.crypto.WrongCredentialsException
import com.mymd.app.model.VaultEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64
import java.util.Locale

/**
 * Encrypted vault storage: master key wrapped by [LocalKeyVault] in
 * SharedPreferences, blobs and the entry index under [AppDirs.vault]. The
 * master key in wrapped form never leaves this class; key text is only
 * produced by [createVault] / [exportKeyText] for the user to back up.
 * Nothing here logs key or password material.
 */
class VaultStore(private val context: Context) {

    /** In-memory unwrap key. Never persisted, zeroed on [lock]. */
    data class Session(val kek: ByteArray)

    private data class Meta(val name: String, val mime: String, val addedAt: Long)

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val indexLock = Mutex()
    private val secureRandom = SecureRandom()
    private val mediaRepository = MediaRepository(context)

    @Volatile
    private var sessionState: Session? = null

    /** Unwrapped master key kept only while unlocked; zeroed by [lock]. */
    @Volatile
    private var masterState: ByteArray? = null

    val session: Session? get() = sessionState

    // ---- key / vault state ----------------------------------------------

    /** True when a wrapped master key exists and the keystore can unwrap it. */
    fun hasMasterKey(): Boolean {
        val master = masterKeyFromPrefs() ?: return false
        Arrays.fill(master, 0)
        return true
    }

    /** Local auto-load is available exactly when the wrapped key is readable. */
    fun localKeyAvailable(): Boolean = hasMasterKey()

    fun hasVault(): Boolean = canaryFile().isFile

    /** Drops the wrapped key so the next launch needs a manual import. */
    fun clearLocalKey() {
        prefs.edit()
            .remove(KEY_MASTER_WRAPPED)
            .remove(KEY_MASTER_B64)
            .commit()
    }

    /**
     * Toggles the local auto-load copy. Disabling deletes the wrapped key;
     * enabling re-wraps the in-memory master and is a no-op while locked.
     */
    fun setLocalKeyEnabled(enabled: Boolean) {
        if (!enabled) {
            clearLocalKey()
            return
        }
        val master = masterState ?: return
        storeMaster(master)
    }

    /**
     * Creates a fresh vault: new master key, canary sealed with the password
     * KEK. Returns the key text for immediate export and leaves the vault
     * unlocked with that same KEK. The master is also wrapped and stored for
     * auto-load.
     */
    fun createVault(password: CharArray): String {
        AppDirs.ensure()
        val master = VaultCrypto.newMasterKey()
        try {
            storeMaster(master)
            val kek = VaultCrypto.deriveKek(master, password)
            try {
                writeCanary(kek)
                setSession(kek, master)
            } catch (t: Throwable) {
                Arrays.fill(kek, 0)
                throw t
            }
            return VaultCrypto.encodeKeyText(master)
        } finally {
            Arrays.fill(master, 0)
        }
    }

    /**
     * Replaces the stored master key with the one in [text]. Accepts the
     * exported `MYMD-KEY-1:...` text or raw padded Base64 of the 32-byte key.
     * Returns false when the text cannot be decoded or wrapped. Any live
     * session is dropped because its KEK was derived from the old key.
     */
    fun importKeyText(text: String): Boolean {
        val master = decodeKeyText(text) ?: return false
        try {
            if (!storeMaster(master)) return false
            lock()
            return true
        } finally {
            Arrays.fill(master, 0)
        }
    }

    /** Key text for the export flow, or null when no key is loaded. */
    fun exportKeyText(): String? {
        val current = masterState
        val master = current?.copyOf() ?: masterKeyFromPrefs() ?: return null
        return try {
            VaultCrypto.encodeKeyText(master)
        } finally {
            Arrays.fill(master, 0)
        }
    }

    /**
     * Verifies the canary with the password-derived KEK. [keyText] imports a
     * key first; null uses the locally wrapped key. Throws
     * [WrongCredentialsException] when no key is loaded or the check fails.
     */
    suspend fun unlockWithKey(keyText: String?, password: CharArray) = withContext(Dispatchers.IO) {
        if (keyText != null) {
            val master = decodeKeyText(keyText)
                ?: throw WrongCredentialsException("密钥文件无效")
            try {
                storeMaster(master)
                unlockWithMaster(master, password)
            } finally {
                Arrays.fill(master, 0)
            }
        } else {
            val master = masterKeyFromPrefs()
                ?: throw WrongCredentialsException("未加载密钥")
            try {
                unlockWithMaster(master, password)
            } finally {
                Arrays.fill(master, 0)
            }
        }
    }

    /** Verifies the canary with the locally wrapped key and [password]. */
    suspend fun unlock(password: CharArray) = unlockWithKey(null, password)

    fun lock() {
        val old = sessionState
        sessionState = null
        val oldMaster = masterState
        masterState = null
        _unlocked.value = false
        old?.let { Arrays.fill(it.kek, 0) }
        oldMaster?.let { Arrays.fill(it, 0) }
    }

    // ---- entries ---------------------------------------------------------

    suspend fun entries(): List<VaultEntry> = withContext(Dispatchers.IO) {
        readIndex()
    }

    /**
     * Encrypts [source] into a new blob and appends it to the index. The
     * alias is derived from the index so it never exposes the source name
     * and never collides with an existing alias.
     */
    suspend fun add(
        source: File,
        isVideo: Boolean,
        onProgress: (Float) -> Unit,
    ): VaultEntry = withContext(Dispatchers.IO) {
        val currentSession = sessionState ?: throw IllegalStateException("vault is locked")
        AppDirs.ensure()
        val total = source.length()
        val addedAt = System.currentTimeMillis()

        var entry: VaultEntry? = null
        indexLock.withLock {
            val index = readIndex()
            val blob = newBlobFile()
            val meta = Meta(
                name = source.name,
                mime = mimeFor(source.name, isVideo),
                addedAt = addedAt,
            )
            try {
                onProgress(0f)
                val input = ProgressInputStream(source.inputStream(), total, onProgress)
                try {
                    VaultCrypto.seal(
                        input = input,
                        plainSize = total,
                        target = blob,
                        kek = currentSession.kek,
                        meta = VaultMeta(meta.name, meta.mime, meta.addedAt),
                    )
                } finally {
                    runCatching { input.close() }
                }
                onProgress(1f)
            } catch (t: Throwable) {
                blob.delete()
                throw t
            }

            val candidate = VaultEntry(
                blobName = blob.name,
                alias = nextAlias(index, isVideo),
                sizeBytes = total,
                durationMs = if (isVideo) mediaRepository.durationMs(source) else 0L,
                isVideo = isVideo,
                addedAt = addedAt,
            )
            try {
                writeIndex(index + candidate)
            } catch (t: Throwable) {
                blob.delete()
                throw t
            }
            entry = candidate
        }
        entry ?: throw IllegalStateException("add failed")
    }

    suspend fun deleteEntry(entry: VaultEntry) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val index = readIndex()
            val remaining = index.filterNot { it.blobName == entry.blobName }
            writeIndex(remaining)
            blobFor(entry).delete()
        }
        Unit
    }

    /** Decrypts the blob's tail metadata; requires an unlocked session. */
    fun readMeta(entry: VaultEntry): VaultMeta {
        val currentSession = sessionState ?: throw IllegalStateException("vault is locked")
        val blob = blobFor(entry)
        return VaultReader(blob, currentSession.kek.copyOf()).use { it.meta }
    }

    fun blobFor(entry: VaultEntry): File = File(AppDirs.vault, entry.blobName)

    // ---- internals -------------------------------------------------------

    private fun canaryFile(): File = File(AppDirs.vault, CANARY_NAME)

    private fun writeCanary(kek: ByteArray) {
        val plain = ByteArray(CANARY_PLAIN_SIZE)
        secureRandom.nextBytes(plain)
        try {
            VaultCrypto.seal(
                input = plain.inputStream(),
                plainSize = plain.size.toLong(),
                target = canaryFile(),
                kek = kek,
                meta = VaultMeta(CANARY_NAME, "application/octet-stream", System.currentTimeMillis()),
            )
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    @Synchronized
    private fun setSession(kek: ByteArray, master: ByteArray) {
        sessionState?.let { Arrays.fill(it.kek, 0) }
        masterState?.let { Arrays.fill(it, 0) }
        sessionState = Session(kek)
        masterState = master.copyOf()
        _unlocked.value = true
    }

    /** Derives the KEK from [master] and verifies it against the canary. */
    private fun unlockWithMaster(master: ByteArray, password: CharArray) {
        val canary = canaryFile()
        if (!canary.isFile) throw WrongCredentialsException()
        val kek = VaultCrypto.deriveKek(master, password)
        try {
            // VaultReader verifies wrappedKey + meta and zeroes the copy it owns.
            VaultReader(canary, kek.copyOf()).use { reader ->
                if (reader.plainSize != CANARY_PLAIN_SIZE.toLong()) {
                    throw WrongCredentialsException()
                }
            }
        } catch (t: Throwable) {
            Arrays.fill(kek, 0)
            throw t
        }
        setSession(kek, master)
    }

    /**
     * Wraps [master] with the keystore key and commits it. Returns false when
     * the keystore is unavailable or the commit fails.
     */
    private fun storeMaster(master: ByteArray): Boolean {
        val wrapped = LocalKeyVault.wrap(master) ?: return false
        return prefs.edit()
            .putString(KEY_MASTER_WRAPPED, wrapped)
            .remove(KEY_MASTER_B64)
            .commit()
    }

    /**
     * Unwraps the stored master key. Migrates a legacy plaintext `master_b64`
     * to the wrapped form on first read; null means "no key available".
     */
    private fun masterKeyFromPrefs(): ByteArray? {
        prefs.getString(KEY_MASTER_WRAPPED, null)?.let { wrapped ->
            return LocalKeyVault.unwrap(wrapped)?.takeIf { it.size == MASTER_SIZE }
        }
        val legacy = prefs.getString(KEY_MASTER_B64, null)?.trim()
        if (legacy.isNullOrEmpty()) return null
        val decoded = try {
            Base64.getDecoder().decode(legacy)
        } catch (e: IllegalArgumentException) {
            null
        }
        // A malformed legacy value is dropped; the user must import instead.
        prefs.edit().remove(KEY_MASTER_B64).commit()
        if (decoded == null || decoded.size != MASTER_SIZE) return null
        if (!storeMaster(decoded)) return null
        return decoded
    }
    private fun decodeKeyText(text: String): ByteArray? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        VaultCrypto.decodeKeyText(trimmed)?.let { return it }
        // Accept bare Base64 of the 32-byte key as well.
        for (decoder in listOf(Base64.getDecoder(), Base64.getMimeDecoder())) {
            try {
                val decoded = decoder.decode(trimmed)
                if (decoded.size == 32) return decoded
            } catch (e: IllegalArgumentException) {
                // try the next decoder
            }
        }
        return null
    }

    private fun readIndex(): List<VaultEntry> {
        val file = File(AppDirs.vault, INDEX_NAME)
        if (!file.isFile) return emptyList()
        val text = try {
            file.readText()
        } catch (e: IOException) {
            return emptyList()
        }
        return try {
            val array = JSONArray(text)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val objectValue = array.optJSONObject(i) ?: continue
                    val blobName = objectValue.optString("blobName", "")
                    if (blobName.isEmpty()) continue
                    add(
                        VaultEntry(
                            blobName = blobName,
                            alias = objectValue.optString("alias", blobName),
                            sizeBytes = objectValue.optLong("sizeBytes", 0L),
                            durationMs = objectValue.optLong("durationMs", 0L),
                            isVideo = objectValue.optBoolean("isVideo", false),
                            addedAt = objectValue.optLong("addedAt", 0L),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Writes `index.json` via a synced temp file, then atomically replaces. */
    private fun writeIndex(entries: List<VaultEntry>) {
        AppDirs.ensure()
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject().apply {
                    put("blobName", entry.blobName)
                    put("alias", entry.alias)
                    put("sizeBytes", entry.sizeBytes)
                    put("durationMs", entry.durationMs)
                    put("isVideo", entry.isVideo)
                    put("addedAt", entry.addedAt)
                },
            )
        }
        val target = File(AppDirs.vault, INDEX_NAME)
        val temp = File(AppDirs.vault, "$INDEX_NAME.tmp")
        FileOutputStream(temp).use { out ->
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: Exception) {
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
        temp.delete()
    }

    private fun newBlobFile(): File {
        while (true) {
            val name = "blob_" + randomHex(16)
            val file = File(AppDirs.vault, name)
            if (!file.exists()) return file
        }
    }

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

    /** `保险箱视频 01` / `保险箱照片 02`: count of that kind + 1, bumped if taken. */
    private fun nextAlias(index: List<VaultEntry>, isVideo: Boolean): String {
        val prefix = if (isVideo) "保险箱视频 " else "保险箱照片 "
        val taken = index.asSequence()
            .filter { it.isVideo == isVideo }
            .map { it.alias }
            .toSet()
        var number = index.count { it.isVideo == isVideo } + 1
        while (true) {
            val alias = prefix + String.format(Locale.ROOT, "%02d", number)
            if (alias !in taken) return alias
            number++
        }
    }

    private fun mimeFor(name: String, isVideo: Boolean): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)?.let { return it }
        }
        return if (isVideo) "video/*" else "image/*"
    }

    /** Reports bytes consumed as a fraction of [total]. */
    private class ProgressInputStream(
        input: InputStream,
        private val total: Long,
        private val onProgress: (Float) -> Unit,
    ) : FilterInputStream(input) {

        private var consumed = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) {
                consumed++
                report()
            }
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) {
                consumed += count
                report()
            }
            return count
        }

        private fun report() {
            if (total <= 0L) {
                onProgress(1f)
                return
            }
            onProgress((consumed.toFloat() / total).coerceIn(0f, 1f))
        }
    }

    private companion object {
        const val PREFS_NAME = "vault"
        const val KEY_MASTER_WRAPPED = "master_wrapped"
        const val KEY_MASTER_B64 = "master_b64"
        const val MASTER_SIZE = 32
        const val CANARY_NAME = "canary"
        const val CANARY_PLAIN_SIZE = 32
        const val INDEX_NAME = "index.json"
        val HEX = "0123456789abcdef".toCharArray()
    }
}
