package com.mymd.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.mymd.app.crypto.BiometricPayload
import com.mymd.app.crypto.CorruptVaultException
import com.mymd.app.crypto.LocalKeyVault
import com.mymd.app.crypto.VaultCrypto
import com.mymd.app.crypto.VaultMeta
import com.mymd.app.crypto.VaultReader
import com.mymd.app.crypto.WrongCredentialsException
import com.mymd.app.model.VaultEntry
import com.mymd.app.model.VaultKey
import com.mymd.app.model.VaultFolder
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
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher

/**
 * Encrypted vault storage: master key wrapped by [LocalKeyVault] in
 * SharedPreferences, blobs and the encrypted index under [AppDirs.vault]. The
 * master key in wrapped form never leaves this class; key text is only
 * produced by [createVault] / [exportKeyText] for the user to back up.
 * Nothing here logs key or password material.
 *
 * On disk every name is opaque: blobs are 32 random hex characters with no
 * prefix or extension, and the canary/index live under names derived from the
 * master key. File names, folder names and aliases only exist inside the
 * encrypted index.
 */
class VaultStore(private val context: Context) {

    /** In-memory unwrap key. Never persisted, zeroed on [lock]. */
    data class Session(val kek: ByteArray)

    /** Decrypted index contents. Folder names and aliases never touch disk in plaintext. */
    internal data class IndexData(
        val folders: List<VaultFolder> = emptyList(),
        val entries: List<VaultEntry> = emptyList(),
    )

    /** Movement / restore primitives that only need crypto, usable in JVM tests. */
    internal companion object {
        const val MSG_INVALID_BACKUP = "备份文件无效"
        const val MSG_BACKUP_KEY_MISMATCH = "备份与当前密钥不匹配"

        /**
         * Encrypts and atomically replaces [target] (the derived index or a
         * backup copy). The plaintext JSON is zeroed before returning.
         */
        internal fun sealIndexTo(target: File, kek: ByteArray, data: IndexData) {
            val plain = encodeIndex(data).toByteArray(Charsets.UTF_8)
            val sealed = try {
                VaultCrypto.sealBytes(plain, kek, INDEX_AAD)
            } finally {
                Arrays.fill(plain, 0)
            }
            val temp = File(target.parentFile, target.name + ".tmp")
            try {
                FileOutputStream(temp).use { out ->
                    out.write(sealed)
                    out.flush()
                    out.fd.sync()
                }
                if (target.isFile) {
                    runCatching {
                        target.copyTo(File(target.parentFile, target.name + ".bak"), overwrite = true)
                    }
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
            } finally {
                Arrays.fill(sealed, 0)
                temp.delete()
            }
        }

        /** Opens an encrypted index; throws on a bad key or corrupt payload. */
        internal fun openIndex(file: File, kek: ByteArray): IndexData {
            val sealed = file.readBytes()
            val plain = VaultCrypto.openBytes(sealed, kek, INDEX_AAD)
            return try {
                decodeIndex(String(plain, Charsets.UTF_8))
            } finally {
                Arrays.fill(plain, 0)
            }
        }

        internal fun encodeIndex(data: IndexData): String {
            val folders = JSONArray()
            for (folder in data.folders) {
                folders.put(
                    JSONObject().apply {
                        put("id", folder.id)
                        put("name", folder.name)
                    },
                )
            }
            val entries = JSONArray()
            for (entry in data.entries) {
                entries.put(
                    JSONObject().apply {
                        put("blob", entry.blobName)
                        put("alias", entry.alias)
                        put("folder", entry.folderId ?: JSONObject.NULL)
                        put("size", entry.sizeBytes)
                        put("durationMs", entry.durationMs)
                        put("isVideo", entry.isVideo)
                        put("isAudio", entry.isAudio)
                        put("addedAt", entry.addedAt)
                        put("trashedAt", entry.trashedAt ?: JSONObject.NULL)
                        // Only written when known, so older indexes and
                        // entries without an origin stay byte-for-byte alike.
                        if (entry.originDir != null) put("originDir", entry.originDir)
                    },
                )
            }
            return JSONObject().apply {
                put("version", INDEX_VERSION)
                put("folders", folders)
                put("entries", entries)
            }.toString()
        }

        internal fun decodeIndex(json: String): IndexData {
            val root = JSONObject(json)
            val folderArray = root.optJSONArray("folders") ?: JSONArray()
            val folders = ArrayList<VaultFolder>(folderArray.length())
            for (i in 0 until folderArray.length()) {
                val objectValue = folderArray.optJSONObject(i) ?: continue
                val id = objectValue.optString("id", "")
                val name = objectValue.optString("name", "")
                if (id.isEmpty() || name.isEmpty()) continue
                folders += VaultFolder(id, name)
            }
            val entryArray = root.optJSONArray("entries") ?: JSONArray()
            val entries = ArrayList<VaultEntry>(entryArray.length())
            for (i in 0 until entryArray.length()) {
                val objectValue = entryArray.optJSONObject(i) ?: continue
                val blob = objectValue.optString("blob", "")
                if (blob.isEmpty()) continue
                val folderId = objectValue.optString("folder", "").takeIf { it.isNotEmpty() }
                entries += VaultEntry(
                    blobName = blob,
                    alias = objectValue.optString("alias", blob),
                    sizeBytes = objectValue.optLong("size", 0L),
                    durationMs = objectValue.optLong("durationMs", 0L),
                    isVideo = objectValue.optBoolean("isVideo", false),
                    isAudio = objectValue.optBoolean("isAudio", false),
                    addedAt = objectValue.optLong("addedAt", 0L),
                    folderId = folderId,
                    trashedAt = objectValue.optLong("trashedAt", 0L).takeIf { it > 0L },
                    // Missing (older index) or blank (media root) normalizes to "".
                    originDir = if (objectValue.isNull("originDir")) {
                        null
                    } else {
                        normalizeOriginDir(objectValue.optString("originDir", ""))
                    },
                )
            }
            return IndexData(folders, entries)
        }

        /** Sanitizes a media-root-relative folder path; null means unknown. */
        internal fun normalizeOriginDir(raw: String?): String? {
            if (raw == null) return null
            val parts = raw.replace('\\', '/').split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
            return parts.joinToString("/")
        }

        /**
         * Destination folder for a restore. [originDir] is relative to
         * [mediaRoot]; anything absolute, traversing or otherwise outside the
         * media root falls back to the media root itself.
         */
        internal fun restoreDir(mediaRoot: File, originDir: String?): File {
            val relative = normalizeOriginDir(originDir) ?: return mediaRoot
            val root = mediaRoot.absoluteFile.toPath().normalize()
            val candidate = File(mediaRoot, relative).absoluteFile.toPath().normalize()
            return if (candidate.startsWith(root)) candidate.toFile() else mediaRoot
        }

        /**
         * Grid rows for one folder ([folderId] null = vault root), newest
         * first. Entries in the recycle bin never appear here.
         */
        internal fun visibleVaultEntries(entries: List<VaultEntry>, folderId: String?): List<VaultEntry> =
            entries.filter { it.folderId == folderId && it.trashedAt == null }
                .sortedByDescending { it.addedAt }

        /** Folder-card badge count; trashed children are not counted. */
        internal fun liveFolderEntryCount(entries: List<VaultEntry>, folderId: String): Int =
            entries.count { it.folderId == folderId && it.trashedAt == null }

        /** Recycle bin rows, most recently trashed first. */
        internal fun trashedVaultEntries(entries: List<VaultEntry>): List<VaultEntry> =
            entries.filter { it.trashedAt != null }
                .sortedByDescending { it.trashedAt ?: 0L }

        private const val PREFS_NAME = "vault"
        private const val KEY_MASTER_WRAPPED = "master_wrapped"
        // Biometric copy: master + KEK sealed by the Keystore-gated key.
        private const val KEY_BIO_WRAPPED = "bio_wrapped"
        private const val KEY_BIO_KEY_ID = "bio_key_id"
        private const val KEY_RING = "keyring"
        private const val KEY_ACTIVE = "active_key"
        private const val KEY_MASTER_B64 = "master_b64"
        private const val MASTER_SIZE = 32
        private const val CANARY_TAG = "canary"
        private const val CANARY_PLAIN_SIZE = 32
        private const val INDEX_TAG = "index"
        private const val INDEX_VERSION = 1
        private const val ORPHAN_NAME_LENGTH = 32
        private const val INDEX_AAD = "MYMD-INDEX"
        private const val MIGRATED_BLOB_TAG = "blob:"
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val LEGACY_CANARY_NAME = "canary"
        private const val LEGACY_INDEX_NAME = "index.json"
        private const val LEGACY_INDEX_TMP = "index.json.tmp"
        private val LEGACY_BLOB = Regex("blob_[0-9a-fA-F]+")
        private val HEX = "0123456789abcdef".toCharArray()
    }

    internal data class VaultNames(val canary: String, val index: String)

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

    /**
     * True when the derived canary exists. Also recognizes a pre-migration
     * `canary` file, and falls back to "any file in vault/" when no local key
     * is available (the key may still be imported on the unlock screen).
     */
    fun hasVault(): Boolean {
        val derived = withMaster { master ->
            canaryFileFor(master).isFile || legacyCanaryFile().isFile
        }
        if (derived == true) return true
        return AppDirs.vault.listFiles()?.any { it.isFile } == true
    }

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
                writeCanary(master, kek)
                writeIndex(master, kek, IndexData())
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
            // The active key's master may have changed underneath it.
            clearBiometric()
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

    // ---- biometric unlock ------------------------------------------------

    /**
     * True when a sealed biometric copy exists for the active key and its
     * Keystore key is still on the device. A changed fingerprint enrollment
     * destroys that key, so this then returns false and the UI hides the
     * fingerprint button (password still works).
     */
    fun biometricEnrollmentPresent(): Boolean {
        val wrapped = prefs.getString(KEY_BIO_WRAPPED, null) ?: return false
        if (wrapped.isEmpty()) return false
        if (prefs.getString(KEY_BIO_KEY_ID, null) != activeId()) return false
        return LocalKeyVault.biometricKeyExists()
    }

    /**
     * Deletes the biometric copy and its Keystore key. Used when the user
     * turns 指纹解锁 off, when a prompt fails mid-enrollment, or when the
     * payload no longer matches the active key.
     */
    fun clearBiometric() {
        prefs.edit()
            .remove(KEY_BIO_WRAPPED)
            .remove(KEY_BIO_KEY_ID)
            .commit()
        LocalKeyVault.deleteBiometricKey()
    }

    /**
     * Cipher that will seal the biometric copy once the prompt authorizes it.
     * Null while locked: the master and KEK only exist in memory then.
     */
    fun biometricEncryptCipher(): Cipher? {
        if (masterState == null || sessionState == null) return null
        if (activeId() == null) return null
        return LocalKeyVault.biometricEncryptCipher()
    }

    /**
     * Seals `master ‖ KEK` with the prompt-authorized [cipher] and commits the
     * ciphertext for the active key. Returns false (and stores nothing) when
     * the session, keystore or write fails.
     */
    fun completeBiometricEnrollment(cipher: Cipher): Boolean {
        val master = masterState ?: return false
        val kek = sessionState?.kek ?: return false
        val keyId = activeId() ?: return false
        val payload = BiometricPayload.encode(master, kek) ?: return false
        return try {
            val wrapped = LocalKeyVault.sealWithCipher(cipher, payload) ?: return false
            prefs.edit()
                .putString(KEY_BIO_WRAPPED, wrapped)
                .putString(KEY_BIO_KEY_ID, keyId)
                .commit()
        } finally {
            Arrays.fill(payload, 0)
        }
    }

    /**
     * Cipher positioned to open the stored biometric copy. Returns null when
     * there is nothing to open or the Keystore key was invalidated; a stale
     * copy is deleted so the screen falls back to the password.
     */
    fun biometricDecryptCipher(): Cipher? {
        val wrapped = prefs.getString(KEY_BIO_WRAPPED, null)?.takeIf { it.isNotEmpty() }
            ?: return null
        if (prefs.getString(KEY_BIO_KEY_ID, null) != activeId()) {
            clearBiometric()
            return null
        }
        val cipher = LocalKeyVault.biometricDecryptCipher(wrapped)
        if (cipher == null) clearBiometric()
        return cipher
    }

    /**
     * Opens the biometric copy with the prompt-authorized [cipher] and starts
     * a session after re-verifying the canary, exactly like [unlockWithKey].
     * Returns false without touching disk when the payload is damaged.
     */
    suspend fun unlockWithBiometric(cipher: Cipher): Boolean = withContext(Dispatchers.IO) {
        val wrapped = prefs.getString(KEY_BIO_WRAPPED, null) ?: return@withContext false
        val plain = LocalKeyVault.openWithCipher(cipher, wrapped) ?: return@withContext false
        val keys = BiometricPayload.decode(plain) ?: return@withContext false
        val (master, kek) = keys
        try {
            val canary = canaryFileFor(master)
            if (canary.isFile) {
                verifyCanary(canary, kek)
            } else {
                val legacy = legacyCanaryFile()
                if (!legacy.isFile) return@withContext false
                verifyCanary(legacy, kek)
            }
            migrate(master, kek)
            setSession(kek, master)
            true
        } catch (t: Throwable) {
            Arrays.fill(kek, 0)
            false
        } finally {
            Arrays.fill(master, 0)
        }
    }

    // ---- entries ---------------------------------------------------------

    /** All entries, or an empty list while locked. */
    suspend fun trashedEntries(): List<VaultEntry> = withContext(Dispatchers.IO) {
        if (sessionState == null) return@withContext emptyList()
        val (master, kek) = requireKeys()
        trashedVaultEntries(readIndexFromDisk(master, kek).entries)
    }

    suspend fun entries(): List<VaultEntry> = withContext(Dispatchers.IO) {
        val index = readIndexLocked()
        // Self-heal: an entry pointing at a folder that no longer exists would
        // otherwise be invisible in every view. Move such orphans to the root.
        val folderIds = index.folders.map { it.id }.toHashSet()
        val orphans = index.entries.count { it.folderId != null && it.folderId !in folderIds }
        if (orphans == 0) {
            index.entries
        } else {
            val fixed = index.entries.map {
                if (it.folderId != null && it.folderId !in folderIds) it.copy(folderId = null) else it
            }
            indexLock.withLock {
                val (master, kek) = requireKeys()
                val current = readIndexFromDisk(master, kek)
                val currentIds = current.folders.map { it.id }.toHashSet()
                val healed = current.entries.map {
                    if (it.folderId != null && it.folderId !in currentIds) it.copy(folderId = null) else it
                }
                if (healed != current.entries) writeIndex(master, kek, current.copy(entries = healed))
            }
            fixed
        }
    }

    /** All folders, or an empty list while locked. */
    suspend fun folders(): List<VaultFolder> = withContext(Dispatchers.IO) {
        readIndexLocked().folders
    }

    /**
     * Re-attaches encrypted blobs that exist on disk but are missing from the
     * index (interrupted import, index restored from an older backup, folder
     * operations from an older build). Each orphan is opened with the current
     * KEK; files that do not decrypt are left untouched. Returns how many
     * entries were recovered.
     */
    suspend fun recoverOrphans(): Int = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val known = index.entries.map { it.blobName }.toHashSet()
            val skip = setOf(indexNameFor(master), canaryNameFor(master))
            val recovered = ArrayList<VaultEntry>()
            val files = AppDirs.vault.listFiles() ?: return@withLock 0
            for (file in files) {
                if (!file.isFile) continue
                val name = file.name
                if (name in known || name in skip) continue
                if (name.length != ORPHAN_NAME_LENGTH || !name.all { it in "0123456789abcdef" }) continue
                val reader = runCatching { VaultReader(file, kek.copyOf()) }.getOrNull() ?: continue
                val entry = try {
                    reader.use { r ->
                        val mime = r.meta.mime
                        if (mime.startsWith("application/octet-stream")) null
                        else {
                            val video = mime.startsWith("video/")
                            val audio = mime.startsWith("audio/")
                            val kindLabel = when {
                                video -> "保险箱视频"
                                audio -> "保险箱音频"
                                else -> "保险箱照片"
                            }
                            val count = index.entries.count {
                                it.isVideo == video && it.isAudio == audio
                            } + recovered.count { it.isVideo == video && it.isAudio == audio } + 1
                            VaultEntry(
                                blobName = name,
                                alias = "%s %02d".format(kindLabel, count),
                                sizeBytes = r.plainSize,
                                durationMs = 0L,
                                isVideo = video,
                                isAudio = audio,
                                addedAt = System.currentTimeMillis(),
                                folderId = null,
                            )
                        }
                    }
                } catch (t: Throwable) {
                    null
                }
                if (entry != null) recovered += entry
            }
            if (recovered.isNotEmpty()) {
                writeIndex(master, kek, index.copy(entries = index.entries + recovered))
            }
            recovered.size
        }
    }

    /** Entries in [folderId], or at the root when it is null. */
    suspend fun entriesIn(folderId: String?): List<VaultEntry> = withContext(Dispatchers.IO) {
        readIndexLocked().entries.filter { it.folderId == folderId && it.trashedAt == null }
    }

    /**
     * Encrypts [source] into a new blob and appends it to the index. The
     * alias is derived from the index so it never exposes the source name
     * and never collides with an existing alias. [displayName] only goes
     * into the encrypted metadata; it is what restore-to-library uses.
     */
    suspend fun add(
        source: File,
        isVideo: Boolean,
        folderId: String? = null,
        displayName: String? = null,
        originDir: String? = null,
        isAudio: Boolean = false,
        onProgress: (Float) -> Unit,
    ): VaultEntry = withContext(Dispatchers.IO) {
        val currentSession = sessionState ?: throw IllegalStateException("vault is locked")
        val master = masterState ?: throw IllegalStateException("vault is locked")
        AppDirs.ensure()
        val total = source.length()
        val addedAt = System.currentTimeMillis()

        var entry: VaultEntry? = null
        indexLock.withLock {
            val index = readIndexFromDisk(master, currentSession.kek)
            val folder = folderId?.takeIf { id -> index.folders.any { it.id == id } }
            val blob = newBlobFile(master)
            val meta = Meta(
                name = displayName?.takeIf { it.isNotBlank() } ?: source.name,
                mime = mimeFor(source.name, isVideo, isAudio),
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
                alias = nextAlias(index.entries, isVideo, isAudio),
                sizeBytes = total,
                durationMs = if (isVideo || isAudio) mediaRepository.durationMs(source) else 0L,
                isVideo = isVideo,
                isAudio = isAudio,
                addedAt = addedAt,
                folderId = folder,
                originDir = normalizeOriginDir(originDir),
            )
            try {
                writeIndex(master, currentSession.kek, index.copy(entries = index.entries + candidate))
            } catch (t: Throwable) {
                blob.delete()
                throw t
            }
            entry = candidate
        }
        entry ?: throw IllegalStateException("add failed")
    }

    /**
     * Restores a backup zip over an empty/absent vault (fresh install). Used
     * before the vault can be unlocked, so it only validates the zip layout;
     * the real check happens when the user unlocks with key + password.
     */
    suspend fun restoreBackupInto(zip: File) = withContext(Dispatchers.IO) {
        AppDirs.ensure()
        val target = AppDirs.vault
        var entries = 0
        java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/')
                val hex = name.removeSuffix(".bak")
                if (hex.length != 32 || !hex.all { it in "0123456789abcdef" }) continue
                File(target, name).outputStream().use { out -> input.copyTo(out) }
                entries++
            }
        }
        if (entries == 0) throw java.io.IOException("备份文件无效")
        entries
    }

    /** Moves [entry] into the encrypted recycle bin (blob stays on disk). */
    suspend fun trashEntry(entry: VaultEntry) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val now = System.currentTimeMillis()
            val updated = index.entries.map {
                if (it.blobName == entry.blobName) it.copy(trashedAt = now) else it
            }
            writeIndex(master, kek, index.copy(entries = updated))
        }
    }

    /**
     * Puts a trashed entry back into the vault root (the encrypted index),
     * not to the filesystem. Used by the recycle-bin screen.
     */
    suspend fun restoreFromTrash(entry: VaultEntry) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val updated = index.entries.map {
                if (it.blobName == entry.blobName) it.copy(trashedAt = null, folderId = null) else it
            }
            writeIndex(master, kek, index.copy(entries = updated))
        }
    }

    /**
     * Takes [entry] out of the vault and writes the plaintext into
     * `mediaRoot/originDir` (the media root when [VaultEntry.originDir] is
     * unknown), named after the entry's alias, de-duplicated as
     * `name (2).ext`. The blob and index row are removed only after the file
     * is fully written; on failure the partial file is deleted and the entry
     * is left intact. Returns the written file.
     */
    suspend fun restoreEntry(entry: VaultEntry): File = withContext(Dispatchers.IO) {
        val meta = readMeta(entry).name
        val root = AppDirs.mediaRoot
        val dir = restoreDir(root, entry.originDir)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw java.io.IOException("could not create ${dir.absolutePath}")
        }
        val target = uniqueFile(dir, safeExportName(entry.alias.ifBlank { meta }, entry.isVideo, entry.isAudio))
        try {
            decryptTo(entry, target)
            // Out of the vault for good: unlike the delete action, move-out
            // must not leave a recyclable copy behind.
            purgeEntry(entry)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        target
    }

    /**
     * Decrypts [entry] to a private temp file and copies it into the SAF tree
     * at [treeUri] under its alias. Returns the created document URI. The
     * vault entry is untouched; the temp plaintext is always deleted.
     */
    suspend fun exportTo(entry: VaultEntry, treeUri: Uri): Uri = withContext(Dispatchers.IO) {
        AppDirs.ensure()
        val name = safeExportName(entry.alias.ifBlank { readMeta(entry).name }, entry.isVideo, entry.isAudio)
        val mime = mimeFor(name, entry.isVideo, entry.isAudio)
        val temp = File(AppDirs.work, "export-${UUID.randomUUID()}.tmp")
        try {
            decryptTo(entry, temp)
            createSafDocument(treeUri, name, mime, temp)
        } finally {
            temp.delete()
        }
    }

    /** Creates a document under [treeUri] with an unused name and fills it from [source]. */
    private fun createSafDocument(treeUri: Uri, name: String, mime: String, source: File): Uri {
        val resolver = context.contentResolver
        val parent = DocumentsContract.getTreeDocumentId(treeUri)
        val taken = listDocumentNames(treeUri, parent)
        var candidate = name
        var counter = 2
        while (candidate in taken) {
            candidate = withSuffix(name, " ($counter)")
            counter++
        }
        val document = DocumentsContract.createDocument(
            resolver,
            DocumentsContract.buildDocumentUriUsingTree(treeUri, parent),
            mime,
            candidate,
        ) ?: throw java.io.IOException("无法在所选目录创建文件")
        try {
            val out = resolver.openOutputStream(document) ?: throw java.io.IOException("无法写入所选目录")
            out.use { target ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        target.write(buffer, 0, read)
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw t
        }
        return document
    }

    /** Display names directly under [parentId] in [treeUri]; empty when unreadable. */
    private fun listDocumentNames(treeUri: Uri, parentId: String): Set<String> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val names = HashSet<String>()
        runCatching {
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { names += it }
                }
            }
        }
        return names
    }

    /** Inserts [suffix] before the extension: `clip.mp4` → `clip (2).mp4`. */
    private fun withSuffix(name: String, suffix: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) + suffix + name.substring(dot) else name + suffix
    }

    /** Shreds one trashed blob for good. */
    suspend fun purgeEntry(entry: VaultEntry) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val remaining = index.entries.filterNot { it.blobName == entry.blobName }
            writeIndex(master, kek, index.copy(entries = remaining))
            blobFor(entry).delete()
        }
        Unit
    }

    /** Shreds everything in the recycle bin. */
    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val trashed = index.entries.filter { it.trashedAt != null }
            if (trashed.isEmpty()) return@withLock
            writeIndex(master, kek, index.copy(entries = index.entries.filter { it.trashedAt == null }))
            trashed.forEach { runCatching { blobFor(it).delete() } }
        }
        Unit
    }

    /**
     * Legacy call kept for the UI: deleting moves the entry to the recycle bin,
     * never shreds immediately.
     */
    suspend fun deleteEntry(entry: VaultEntry) = trashEntry(entry)

    /**
     * Decrypts [entry] into memory. Used by the photo viewer; refuses blobs
     * larger than [maxBytes] so a wrong tap cannot OOM the app.
     */
    suspend fun decryptBytes(entry: VaultEntry, maxBytes: Long = 160L * 1024 * 1024): ByteArray =
        withContext(Dispatchers.IO) {
            val kek = sessionState?.kek ?: throw IllegalStateException("vault is locked")
            val blob = blobFor(entry)
            VaultReader(blob, kek.copyOf()).use { reader ->
                val size = reader.plainSize
                if (size <= 0L || size > maxBytes) throw IllegalStateException("文件过大")
                val out = ByteArray(size.toInt())
                var pos = 0
                while (pos < out.size) {
                    val n = reader.read(pos.toLong(), out, pos, out.size - pos)
                    if (n < 0) break
                    pos += n
                }
                if (pos != out.size) throw IllegalStateException("文件不完整")
                out
            }
        }

    /**
     * Decrypts [entry] into [target] without touching the index. The caller
     * owns [target] and must delete it; a failed decrypt removes it here.
     * Requires an unlocked session.
     */
    suspend fun decryptTo(
        entry: VaultEntry,
        target: File,
        onProgress: ((Float) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        val currentSession = sessionState ?: throw IllegalStateException("vault is locked")
        AppDirs.ensure()
        target.parentFile?.mkdirs()
        val reader = VaultReader(blobFor(entry), currentSession.kek.copyOf())
        var complete = false
        try {
            val total = reader.plainSize.coerceAtLeast(1L)
            FileOutputStream(target).buffered().use { out ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var position = 0L
                while (position < reader.plainSize) {
                    val wanted = minOf(COPY_BUFFER_SIZE.toLong(), reader.plainSize - position).toInt()
                    val read = reader.read(position, buffer, 0, wanted)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    position += read
                    onProgress?.invoke((position.toFloat() / total).coerceIn(0f, 1f))
                }
                out.flush()
            }
            complete = true
            onProgress?.invoke(1f)
        } finally {
            reader.close()
            if (!complete) target.delete()
        }
        Unit
    }

    /**
     * Decrypts [entry] back into `media/videos` or `media/photos` under its
     * original (sanitized, de-duplicated) name, then removes the blob and the
     * index entry. On any failure the blob is kept and the partial plaintext
     * file is deleted. Returns the restored file.
     *
     * Superseded by [restoreEntry] for the entry menu; kept for callers that
     * only know the media kind.
     */
    suspend fun moveOut(entry: VaultEntry): File = withContext(Dispatchers.IO) {
        val meta = readMeta(entry)
        val dir = when {
            entry.isVideo -> AppDirs.videos
            entry.isAudio -> AppDirs.audio
            else -> AppDirs.photos
        }
        AppDirs.ensure()
        val target = uniqueFile(dir, safeExportName(meta.name, entry.isVideo, entry.isAudio))
        try {
            decryptTo(entry, target)
            deleteEntry(entry)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        target
    }

    // ---- folders ---------------------------------------------------------

    /** Creates [name] unless a folder with that name already exists. */
    suspend fun createFolder(name: String): VaultFolder = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "folder name must not be empty" }
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            index.folders.firstOrNull { it.name == trimmed }?.let { return@withLock it }
            val folder = VaultFolder(newFolderId(index.folders), trimmed)
            writeIndex(master, kek, index.copy(folders = index.folders + folder))
            folder
        }
    }

    suspend fun renameFolder(id: String, name: String) = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "folder name must not be empty" }
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val position = index.folders.indexOfFirst { it.id == id }
            if (position < 0) return@withLock
            val folders = index.folders.toMutableList()
            folders[position] = folders[position].copy(name = trimmed)
            writeIndex(master, kek, index.copy(folders = folders))
        }
        Unit
    }

    /**
     * Removes a folder. [deleteContents] shreds its blobs; otherwise the
     * entries move back to the root.
     */
    suspend fun deleteFolder(id: String, deleteContents: Boolean) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            if (index.folders.none { it.id == id }) return@withLock
            val contained = index.entries.filter { it.folderId == id }
            val entries = if (deleteContents) {
                index.entries.filterNot { it.folderId == id }
            } else {
                index.entries.map { if (it.folderId == id) it.copy(folderId = null) else it }
            }
            writeIndex(
                master,
                kek,
                IndexData(index.folders.filterNot { it.id == id }, entries),
            )
            if (deleteContents) {
                val now = System.currentTimeMillis()
                val trashedBlobs = index.entries.filter { it.folderId == id }.map { it.blobName }.toSet()
                writeIndex(
                    master,
                    kek,
                    IndexData(
                        index.folders.filterNot { it.id == id },
                        index.entries.map {
                            if (it.blobName in trashedBlobs) it.copy(folderId = null, trashedAt = now) else it
                        },
                    ),
                )
            }
        }
        Unit
    }

    /** Moves [entry] into [folderId], or to the root when null. */
    suspend fun moveEntry(entry: VaultEntry, folderId: String?) = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val (master, kek) = requireKeys()
            val index = readIndexFromDisk(master, kek)
            val target = folderId?.takeIf { id -> index.folders.any { it.id == id } }
            val entries = index.entries.map {
                if (it.blobName == entry.blobName) it.copy(folderId = target) else it
            }
            if (entries != index.entries) {
                writeIndex(master, kek, index.copy(entries = entries))
            }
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

    // ---- backup support --------------------------------------------------

    /** Throws when no session is active. */
    internal fun requireUnlocked() {
        if (sessionState == null || masterState == null) {
            throw IllegalStateException("vault is locked")
        }
    }

    /** Opaque on-disk names for the current master, for validating backups. */
    internal fun vaultNames(): VaultNames {
        val master = masterState ?: throw IllegalStateException("vault is locked")
        return VaultNames(
            canary = canaryNameFor(master),
            index = indexNameFor(master),
        )
    }

    /** Serializes with index writes so a backup sees a consistent blob set. */
    internal suspend fun <T> withIndexLock(block: () -> T): T = indexLock.withLock { block() }

    /**
     * Validates the backup extracted at [dir] against the current KEK, then
     * merges its folders and entries into the live index. Returns how many
     * entries were added. Folder names dedupe by name; colliding blob names
     * get fresh random names; existing blobs are never overwritten.
     */
    internal suspend fun mergeBackupDir(dir: File, onProgress: (Float) -> Unit): Int =
        withContext(Dispatchers.IO) {
            val (master, kek) = requireKeys()
            val names = vaultNames()

            val canary = File(dir, names.canary)
            if (!canary.isFile) throw CorruptVaultException(MSG_INVALID_BACKUP)
            try {
                VaultReader(canary, kek.copyOf()).use { reader ->
                    if (reader.plainSize != CANARY_PLAIN_SIZE.toLong()) {
                        throw CorruptVaultException(MSG_INVALID_BACKUP)
                    }
                }
            } catch (e: WrongCredentialsException) {
                throw WrongCredentialsException(MSG_BACKUP_KEY_MISMATCH)
            } catch (e: CorruptVaultException) {
                throw CorruptVaultException(MSG_INVALID_BACKUP)
            }

            val indexFile = File(dir, names.index)
            if (!indexFile.isFile) throw CorruptVaultException(MSG_INVALID_BACKUP)
            val imported = try {
                val sealed = indexFile.readBytes()
                val plain = VaultCrypto.openBytes(sealed, kek, INDEX_AAD)
                try {
                    decodeIndex(String(plain, Charsets.UTF_8))
                } finally {
                    Arrays.fill(plain, 0)
                }
            } catch (e: WrongCredentialsException) {
                throw WrongCredentialsException(MSG_BACKUP_KEY_MISMATCH)
            } catch (e: CorruptVaultException) {
                throw CorruptVaultException(MSG_INVALID_BACKUP)
            } catch (e: Exception) {
                throw CorruptVaultException(MSG_INVALID_BACKUP)
            }

            indexLock.withLock {
                val current = readIndexFromDisk(master, kek)
                val folders = current.folders.toMutableList()
                val entries = current.entries.toMutableList()
                val folderIdMap = HashMap<String, String>()
                for (folder in imported.folders) {
                    val existing = folders.firstOrNull { it.name == folder.name }
                    if (existing != null) {
                        folderIdMap[folder.id] = existing.id
                    } else {
                        val created = VaultFolder(newFolderId(folders), folder.name)
                        folders += created
                        folderIdMap[folder.id] = created.id
                    }
                }

                var added = 0
                for (entry in imported.entries) {
                    val safeName = entry.blobName.takeIf { name ->
                        name.isNotEmpty() && name != "." && name != ".." &&
                            name.indexOf('/') < 0 && name.indexOf('\\') < 0 &&
                            File(name).name == name
                    } ?: continue
                    val source = File(dir, safeName)
                    if (!source.isFile) continue
                    val targetName = if (File(AppDirs.vault, safeName).exists()) {
                        newBlobFile(master).name
                    } else {
                        safeName
                    }
                    val target = File(AppDirs.vault, targetName)
                    if (!source.renameTo(target)) {
                        try {
                            source.copyTo(target, overwrite = false)
                        } catch (e: Exception) {
                            target.delete()
                            continue
                        }
                    }
                    val alias = if (entry.alias.isBlank() || entries.any { it.alias == entry.alias }) {
                        nextAlias(entries, entry.isVideo)
                    } else {
                        entry.alias
                    }
                    entries += entry.copy(
                        blobName = targetName,
                        alias = alias,
                        folderId = entry.folderId?.let { folderIdMap[it] },
                    )
                    added++
                    onProgress(added.toFloat() / imported.entries.size.coerceAtLeast(1))
                }

                if (added > 0 || folders.size != current.folders.size) {
                    writeIndex(master, kek, IndexData(folders, entries))
                }
                onProgress(1f)
                added
            }
        }

    // ---- internals -------------------------------------------------------

    private fun indexNameFor(master: ByteArray): String = VaultCrypto.derivedName(master, INDEX_TAG)

    private fun canaryNameFor(master: ByteArray): String = VaultCrypto.derivedName(master, CANARY_TAG)

    /** Stable opaque name for a pre-migration `blob_<hex>` file. */
    private fun migratedBlobName(master: ByteArray, legacyName: String): String =
        VaultCrypto.derivedName(master, "$MIGRATED_BLOB_TAG$legacyName")

    private fun indexFileFor(master: ByteArray): File = File(AppDirs.vault, indexNameFor(master))

    private fun canaryFileFor(master: ByteArray): File = File(AppDirs.vault, canaryNameFor(master))

    private fun legacyCanaryFile(): File = File(AppDirs.vault, LEGACY_CANARY_NAME)

    /** Runs [block] with the live master or a temporarily unwrapped copy. */
    private fun <T> withMaster(block: (ByteArray) -> T): T? {
        masterState?.let { return block(it) }
        val master = masterKeyFromPrefs() ?: return null
        return try {
            block(master)
        } finally {
            Arrays.fill(master, 0)
        }
    }

    private fun requireKeys(): Pair<ByteArray, ByteArray> {
        val session = sessionState ?: throw IllegalStateException("vault is locked")
        val master = masterState ?: throw IllegalStateException("vault is locked")
        return master to session.kek
    }

    private fun writeCanary(master: ByteArray, kek: ByteArray) {
        val plain = ByteArray(CANARY_PLAIN_SIZE)
        secureRandom.nextBytes(plain)
        try {
            VaultCrypto.seal(
                input = plain.inputStream(),
                plainSize = plain.size.toLong(),
                target = canaryFileFor(master),
                kek = kek,
                meta = VaultMeta(CANARY_TAG, "application/octet-stream", System.currentTimeMillis()),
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

    /** Derives the KEK from [master], verifies the canary, migrates, then unlocks. */
    private fun unlockWithMaster(master: ByteArray, password: CharArray) {
        val kek = VaultCrypto.deriveKek(master, password)
        try {
            val canary = canaryFileFor(master)
            if (canary.isFile) {
                verifyCanary(canary, kek)
            } else {
                val legacy = legacyCanaryFile()
                if (!legacy.isFile) throw WrongCredentialsException()
                verifyCanary(legacy, kek)
            }
            migrate(master, kek)
            setSession(kek, master)
        } catch (t: Throwable) {
            Arrays.fill(kek, 0)
            throw t
        }
    }

    private fun verifyCanary(canary: File, kek: ByteArray) {
        // VaultReader verifies wrappedKey + meta and zeroes the copy it owns.
        VaultReader(canary, kek.copyOf()).use { reader ->
            if (reader.plainSize != CANARY_PLAIN_SIZE.toLong()) {
                throw WrongCredentialsException()
            }
        }
    }

    /**
     * One-time, idempotent migration from the readable layout:
     * - legacy `canary` renamed to its derived name,
     * - `blob_<hex>` files renamed to opaque random hex names,
     * - plaintext `index.json` encrypted into the derived index, then deleted.
     */
    private fun migrate(master: ByteArray, kek: ByteArray) {
        val vaultDir = AppDirs.vault
        if (!vaultDir.isDirectory) return

        val derivedCanary = canaryFileFor(master)
        val legacyCanary = legacyCanaryFile()
        if (legacyCanary.isFile) {
            if (!derivedCanary.isFile) {
                if (!legacyCanary.renameTo(derivedCanary)) {
                    legacyCanary.copyTo(derivedCanary, overwrite = true)
                    legacyCanary.delete()
                }
            } else {
                legacyCanary.delete()
            }
        }

        val legacyIndex = File(vaultDir, LEGACY_INDEX_NAME)
        // Each legacy name maps to a fixed opaque name derived from the master,
        // so a migration interrupted mid-way can be re-run without losing the
        // link between an old blob and its entry.
        vaultDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            if (name == LEGACY_INDEX_NAME || name == LEGACY_INDEX_TMP) return@forEach
            if (!LEGACY_BLOB.matches(name)) return@forEach
            val target = File(vaultDir, migratedBlobName(master, name))
            if (!target.exists()) file.renameTo(target)
        }

        if (legacyIndex.isFile) {
            val legacyEntries = try {
                decodeLegacyIndex(legacyIndex.readText())
            } catch (e: Exception) {
                emptyList()
            }
            val migrated = legacyEntries.mapNotNull { entry ->
                val blobName = migratedBlobName(master, entry.blobName)
                if (!File(vaultDir, blobName).isFile) return@mapNotNull null
                entry.copy(blobName = blobName, folderId = null)
            }
            val existing = readIndexFromDisk(master, kek)
            val known = existing.entries.map { it.blobName }.toSet()
            val merged = existing.entries + migrated.filterNot { it.blobName in known }
            if (merged.size != existing.entries.size || !indexFileFor(master).isFile) {
                writeIndex(master, kek, IndexData(existing.folders, merged))
            }
            legacyIndex.delete()
            File(vaultDir, LEGACY_INDEX_TMP).delete()
        }
    }

    // ---- key ring (multiple vault keys) --------------------------------

    /** All locally stored keys, newest last. */
    fun keys(): List<VaultKey> = ring().map { VaultKey(it.id, it.label, it.createdAt) }

    fun activeKeyId(): String? = activeId()

    fun activeKey(): VaultKey? {
        val id = activeId() ?: return null
        return keys().firstOrNull { it.id == id }
    }

    /** Switches which key the vault opens with; locks the current session. */
    fun selectKey(id: String): Boolean {
        val record = ring().firstOrNull { it.id == id } ?: return false
        prefs.edit().putString(KEY_ACTIVE, record.id).commit()
        clearBiometric()
        lock()
        return true
    }

    fun renameKey(id: String, label: String): Boolean {
        val trimmed = label.trim().ifEmpty { return false }
        val records = ring().toMutableList()
        val index = records.indexOfFirst { it.id == id }
        if (index < 0) return false
        records[index] = records[index].copy(label = trimmed)
        return writeRing(records)
    }

    /**
     * Drops a key from this device only. Encrypted blobs stay on disk, so the
     * key file can be re-imported later to see them again.
     */
    fun removeKey(id: String): Boolean {
        val records = ring().toMutableList()
        if (records.size <= 1) return false
        if (records.none { it.id == id }) return false
        records.removeAll { it.id == id }
        clearBiometric()
        if (activeId() == id) prefs.edit().putString(KEY_ACTIVE, records.first().id).commit()
        lock()
        return writeRing(records)
    }

    /** Exports the text form of [id] (defaults to the active key). */
    fun exportKeyTextById(id: String? = null): String? {
        val target = id ?: activeId() ?: return null
        val record = ring().firstOrNull { it.id == target } ?: return null
        val master = LocalKeyVault.unwrap(record.wrapped) ?: return null
        return try {
            VaultCrypto.encodeKeyText(master)
        } finally {
            Arrays.fill(master, 0)
        }
    }

    /** Adds an imported key as its own vault and makes it active. */
    fun addKeyFromText(text: String, label: String): VaultKey? {
        val master = decodeKeyText(text) ?: return null
        val wrapped = LocalKeyVault.wrap(master) ?: return null
        val record = KeyRecord(
            id = java.util.UUID.randomUUID().toString().replace("-", "").take(12),
            label = label.trim().ifEmpty { "密钥 " + (ring().size + 1) },
            wrapped = wrapped,
            createdAt = System.currentTimeMillis(),
        )
        val records = ring().toMutableList()
        // Same key imported twice: keep one record and just select it.
        val existing = records.firstOrNull {
            val m = LocalKeyVault.unwrap(it.wrapped)
            val same = m != null && m.contentEquals(master)
            m?.let { m2 -> Arrays.fill(m2, 0) }
            same
        }
        if (existing != null) {
            prefs.edit().putString(KEY_ACTIVE, existing.id).commit()
            clearBiometric()
            lock()
            Arrays.fill(master, 0)
            return VaultKey(existing.id, existing.label, existing.createdAt)
        }
        records += record
        if (!writeRing(records)) {
            Arrays.fill(master, 0)
            return null
        }
        prefs.edit().putString(KEY_ACTIVE, record.id).commit()
        clearBiometric()
        lock()
        Arrays.fill(master, 0)
        return VaultKey(record.id, record.label, record.createdAt)
    }

    private data class KeyRecord(val id: String, val label: String, val wrapped: String, val createdAt: Long)

    private fun ring(): List<KeyRecord> {
        migrateSingleKeyIfNeeded()
        val raw = prefs.getString(KEY_RING, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val wrapped = o.optString("wrapped")
                if (id.isEmpty() || wrapped.isEmpty()) return@mapNotNull null
                KeyRecord(
                    id = id,
                    label = o.optString("label").ifEmpty { "密钥" },
                    wrapped = wrapped,
                    createdAt = o.optLong("createdAt", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeRing(records: List<KeyRecord>): Boolean {
        val array = JSONArray()
        records.forEach { r ->
            array.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("label", r.label)
                    put("wrapped", r.wrapped)
                    put("createdAt", r.createdAt)
                },
            )
        }
        return prefs.edit().putString(KEY_RING, array.toString()).commit()
    }

    private fun activeId(): String? {
        migrateSingleKeyIfNeeded()
        prefs.getString(KEY_ACTIVE, null)?.let { if (ring().any { r -> r.id == it }) return it }
        return ring().firstOrNull()?.id
    }

    /** Moves a pre-keyring install onto the new storage exactly once. */
    private fun migrateSingleKeyIfNeeded() {
        if (prefs.getString(KEY_RING, null) != null) return
        val legacyWrapped = prefs.getString(KEY_MASTER_WRAPPED, null) ?: return
        val record = KeyRecord(
            id = java.util.UUID.randomUUID().toString().replace("-", "").take(12),
            label = "默认保险箱",
            wrapped = legacyWrapped,
            createdAt = System.currentTimeMillis(),
        )
        writeRing(listOf(record))
        prefs.edit().putString(KEY_ACTIVE, record.id).commit()
    }

    /**
     * Wraps [master] with the keystore key and commits it into the active ring
     * record (creating one on first use). Returns false when the keystore is
     * unavailable or the commit fails.
     */
    private fun storeMaster(master: ByteArray): Boolean {
        val wrapped = LocalKeyVault.wrap(master) ?: return false
        migrateSingleKeyIfNeeded()
        val records = ring().toMutableList()
        val active = prefs.getString(KEY_ACTIVE, null)
        val position = records.indexOfFirst { it.id == active }
        if (position >= 0) {
            records[position] = records[position].copy(wrapped = wrapped)
        } else {
            val record = KeyRecord(
                id = java.util.UUID.randomUUID().toString().replace("-", "").take(12),
                label = "默认保险箱",
                wrapped = wrapped,
                createdAt = System.currentTimeMillis(),
            )
            records += record
            prefs.edit().putString(KEY_ACTIVE, record.id).commit()
        }
        if (!writeRing(records)) return false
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
        val id = activeId()
        if (id != null) {
            ring().firstOrNull { it.id == id }?.let { record ->
                return LocalKeyVault.unwrap(record.wrapped)?.takeIf { it.size == MASTER_SIZE }
            }
        }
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

    /** Decrypted index, or an empty one when locked/unreadable (never throws). */
    private fun readIndexLocked(): IndexData {
        val session = sessionState ?: return IndexData()
        val master = masterState ?: return IndexData()
        return readIndexFromDisk(master, session.kek)
    }

    private fun readIndexFromDisk(master: ByteArray, kek: ByteArray): IndexData {
        val file = indexFileFor(master)
        if (!file.isFile) return IndexData()
        return try {
            openIndex(file, kek)
        } catch (e: Exception) {
            IndexData()
        }
    }

    /**
     * Encrypts and atomically replaces the index: synced temp file, then a
     * rename. The plaintext JSON is zeroed before returning.
     */
    private fun writeIndex(master: ByteArray, kek: ByteArray, data: IndexData) {
        AppDirs.ensure()
        sealIndexTo(indexFileFor(master), kek, data)
    }

    /** Old plaintext index: a JSON array of entries with `blobName`. */
    private fun decodeLegacyIndex(json: String): List<VaultEntry> {
        val array = JSONArray(json)
        val entries = ArrayList<VaultEntry>(array.length())
        for (i in 0 until array.length()) {
            val objectValue = array.optJSONObject(i) ?: continue
            val blobName = objectValue.optString("blobName", "")
            if (blobName.isEmpty()) continue
            entries += VaultEntry(
                blobName = blobName,
                alias = objectValue.optString("alias", blobName),
                sizeBytes = objectValue.optLong("sizeBytes", 0L),
                durationMs = objectValue.optLong("durationMs", 0L),
                isVideo = objectValue.optBoolean("isVideo", false),
                addedAt = objectValue.optLong("addedAt", 0L),
            )
        }
        return entries
    }

    /** Fresh opaque blob path: 32 random hex chars, no prefix, no extension. */
    private fun newBlobFile(master: ByteArray): File {
        val reserved = setOf(
            canaryNameFor(master),
            indexNameFor(master),
            LEGACY_CANARY_NAME,
            LEGACY_INDEX_NAME,
        )
        while (true) {
            val name = randomHex(16)
            if (name in reserved) continue
            val file = File(AppDirs.vault, name)
            if (!file.exists()) return file
        }
    }

    private fun newFolderId(folders: List<VaultFolder>): String {
        val taken = folders.map { it.id }.toSet()
        while (true) {
            val id = "f_" + randomHex(4)
            if (id !in taken) return id
        }
    }

    /**
     * Original name from the encrypted metadata, sanitized for the media
     * directory. Falls back to a generic name when the metadata is empty or
     * has no usable extension.
     */
    private fun safeExportName(rawName: String, isVideo: Boolean, isAudio: Boolean = false): String {
        val fallbackExt = when {
            isVideo -> "mp4"
            isAudio -> "m4a"
            else -> "jpg"
        }
        val cleaned = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""[\u0000-\u001F<>:"/\\|?*]"""), "_")
            .trim()
            .trimStart('.')
        // Audio aliases come from nextAlias ("保险箱音频 01") and have no
        // extension; give them the fallback rather than inventing ".jpg".
        if (isAudio && cleaned.lastIndexOf('.') <= 0) return "$cleaned.$fallbackExt"
        val base = cleaned.ifEmpty { "MyMD-${System.currentTimeMillis()}.$fallbackExt" }
        val dot = base.lastIndexOf('.')
        val extension = if (dot > 0) base.substring(dot + 1) else ""
        return if (extension.isNotEmpty() && extension.length <= 8) {
            base
        } else {
            "$base.$fallbackExt"
        }
    }

    /** First free name in [dir], deduping as `stem (1).ext`, `stem (2).ext`, ... */
    private fun uniqueFile(dir: File, name: String): File {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var candidate = File(dir, name)
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($counter)$extension")
            counter++
        }
        return candidate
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

    /** `保险箱视频 01` / `保险箱照片 02` / `保险箱音频 03`: count of that kind + 1. */
    private fun nextAlias(index: List<VaultEntry>, isVideo: Boolean, isAudio: Boolean = false): String {
        val prefix = when {
            isVideo -> "保险箱视频 "
            isAudio -> "保险箱音频 "
            else -> "保险箱照片 "
        }
        fun sameKind(entry: VaultEntry) =
            entry.isVideo == isVideo && entry.isAudio == isAudio
        val taken = index.asSequence()
            .filter(::sameKind)
            .map { it.alias }
            .toSet()
        var number = index.count(::sameKind) + 1
        while (true) {
            val alias = prefix + String.format(Locale.ROOT, "%02d", number)
            if (alias !in taken) return alias
            number++
        }
    }

    private fun mimeFor(name: String, isVideo: Boolean, isAudio: Boolean = false): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)?.let { return it }
        }
        return when {
            isVideo -> "video/*"
            isAudio -> "audio/*"
            else -> "image/*"
        }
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
}
