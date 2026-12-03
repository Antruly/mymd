package com.mymd.app.crypto

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.BufferedOutputStream
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class VaultMeta(val name: String, val mime: String, val addedAt: Long)

class WrongCredentialsException(message: String = "wrong key or password") : Exception(message)

class CorruptVaultException(message: String = "vault blob is corrupt") : Exception(message)

/**
 * Header of a vault blob, see SPEC §4.2.
 *
 * Layout (little-endian):
 *  0  magic "MYMD"
 *  4  version (1)
 *  5  flags
 *  6  chunkSize u16 in KiB (0 = 1 MiB default)
 *  8  plainSize u64
 * 16  metaLen u32
 * 20  nonceBase (8 bytes)
 * 28  wrappedKey (32-byte fileKey + 16-byte GCM tag = 48)
 * 76  metaNonce (12 bytes, nonceBase + 0xFFFFFFFE, stored for sanity checks)
 * 88  metaCipher (metaLen bytes, includes 16-byte tag)
 * 88+metaLen data chunks
 */
data class BlobHeader(
    val version: Int,
    val chunkSize: Int,
    val plainSize: Long,
    val metaLen: Int,
    val nonceBase: ByteArray,
    val wrappedKey: ByteArray,
    val metaCipher: ByteArray,
    val dataOffset: Long,
) {
    val chunkCount: Int
        get() {
            if (plainSize <= 0L) return 0
            if (chunkSize <= 0) return 0
            return ((plainSize + chunkSize - 1L) / chunkSize).toInt()
        }
}

object VaultCrypto {

    const val DEFAULT_CHUNK_SIZE = 1 * 1024 * 1024

    private const val MAGIC_SIZE = 4
    private const val VERSION = 0x01
    private const val FIXED_PREFIX = 88
    private const val WRAPPED_KEY_FIELD = 48
    private const val FILE_KEY_SIZE = 32
    private const val TAG_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val NONCE_BASE_SIZE = 8
    private const val META_NONCE_INDEX = 0xFFFFFFFE.toInt()
    private const val KEY_NONCE_INDEX = 0xFFFFFFFF.toInt()
    private const val MAX_META_LEN = 1 shl 20
    private const val MAX_CHUNK_KB = 0xFFFF
    private const val NAME_HEX_LENGTH = 32

    private val HEX = "0123456789abcdef".toCharArray()

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val KEY_TEXT_PREFIX = "MYMD-KEY-1:"
    private const val HKDF_SALT = "MyMD|vault|v1"
    private const val HKDF_INFO_PREFIX = "wrap|"

    private val MAGIC = byteArrayOf('M'.code.toByte(), 'Y'.code.toByte(), 'M'.code.toByte(), 'D'.code.toByte())
    private val AAD_KEY = MAGIC + "KEY".toByteArray(StandardCharsets.US_ASCII)
    private val AAD_META = MAGIC + "META".toByteArray(StandardCharsets.US_ASCII)

    private val secureRandom = SecureRandom()

    fun newMasterKey(): ByteArray = ByteArray(FILE_KEY_SIZE).also { secureRandom.nextBytes(it) }

    fun encodeKeyText(master: ByteArray): String =
        KEY_TEXT_PREFIX + Base64.getEncoder().encodeToString(master) + "\n"

    fun decodeKeyText(text: String): ByteArray? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(KEY_TEXT_PREFIX)) return null
        val body = trimmed.substring(KEY_TEXT_PREFIX.length)
        if (body.isEmpty()) return null
        val decoded = try {
            Base64.getDecoder().decode(body)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (decoded.size != FILE_KEY_SIZE) return null
        // Re-encoding must give exactly the body: rejects unpadded/truncated variants
        // that the lenient decoder would otherwise accept.
        if (Base64.getEncoder().encodeToString(decoded) != body) return null
        return decoded
    }

    /**
     * hex(HMAC-SHA256(master, tag))[0..31] — deterministic lookup name, reveals nothing.
     */
    fun derivedName(master: ByteArray, tag: String): String {
        require(master.size == FILE_KEY_SIZE) { "master key must be 32 bytes" }
        val digest = hmac(master, tag.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(NAME_HEX_LENGTH)
        for (i in 0 until NAME_HEX_LENGTH / 2) {
            val v = digest[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Encrypt/decrypt a small in-memory payload (index JSON, folder names) with
     * the KEK. Output layout: nonce (12) || ciphertext || tag (16).
     */
    fun sealBytes(plain: ByteArray, kek: ByteArray, aad: String): ByteArray {
        require(kek.size == FILE_KEY_SIZE) { "kek must be 32 bytes" }
        val nonce = ByteArray(NONCE_SIZE).also { secureRandom.nextBytes(it) }
        val cipher = gcmEncrypt(kek, nonce, aad.toByteArray(StandardCharsets.UTF_8), plain)
        val out = ByteArray(NONCE_SIZE + cipher.size)
        nonce.copyInto(out, 0)
        cipher.copyInto(out, NONCE_SIZE)
        Arrays.fill(cipher, 0)
        return out
    }

    /** Throws [CorruptVaultException] on a short, tampered or wrong-key payload. */
    fun openBytes(sealed: ByteArray, kek: ByteArray, aad: String): ByteArray {
        require(kek.size == FILE_KEY_SIZE) { "kek must be 32 bytes" }
        if (sealed.size < NONCE_SIZE + TAG_SIZE) throw CorruptVaultException()
        val nonce = sealed.copyOfRange(0, NONCE_SIZE)
        val cipherLen = sealed.size - NONCE_SIZE
        val plain = try {
            gcmDecrypt(
                kek,
                nonce,
                aad.toByteArray(StandardCharsets.UTF_8),
                sealed,
                cipherLen,
                NONCE_SIZE,
            )
        } catch (e: CorruptVaultException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw CorruptVaultException()
        }
        return plain
    }

    fun deriveKek(master: ByteArray, password: CharArray): ByteArray {
        require(master.size == FILE_KEY_SIZE) { "master key must be 32 bytes" }
        val passwordBytes = encodeUtf8(password)
        val info = ByteArray(HKDF_INFO_PREFIX.length + passwordBytes.size)
        HKDF_INFO_PREFIX.toByteArray(StandardCharsets.US_ASCII).copyInto(info, 0)
        passwordBytes.copyInto(info, HKDF_INFO_PREFIX.length)
        Arrays.fill(passwordBytes, 0)
        try {
            val prk = hmac(HKDF_SALT.toByteArray(StandardCharsets.UTF_8), master)
            try {
                // L = 32 <= HashLen, so a single expand block is enough.
                val mac = Mac.getInstance(HMAC_ALGORITHM)
                mac.init(SecretKeySpec(prk, HMAC_ALGORITHM))
                mac.update(info)
                mac.update(0x01.toByte())
                return mac.doFinal()
            } finally {
                Arrays.fill(prk, 0)
            }
        } finally {
            Arrays.fill(info, 0)
        }
    }

    fun seal(
        input: InputStream,
        plainSize: Long,
        target: File,
        kek: ByteArray,
        meta: VaultMeta,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ) {
        require(plainSize >= 0L) { "plainSize must not be negative" }
        require(kek.size == FILE_KEY_SIZE) { "kek must be 32 bytes" }
        val effectiveChunk = normalizeChunkSize(chunkSize)
        val chunkField = if (effectiveChunk == DEFAULT_CHUNK_SIZE) 0 else effectiveChunk / 1024

        val fileKey = newMasterKey()
        val nonceBase = ByteArray(NONCE_BASE_SIZE).also { secureRandom.nextBytes(it) }
        val metaPlain = encodeMeta(meta)
        val metaCipher = try {
            gcmEncrypt(fileKey, nonce(nonceBase, META_NONCE_INDEX), AAD_META, metaPlain)
        } finally {
            Arrays.fill(metaPlain, 0)
        }
        val wrappedKey = gcmEncrypt(kek, nonce(nonceBase, KEY_NONCE_INDEX), AAD_KEY, fileKey)
        check(wrappedKey.size == FILE_KEY_SIZE + TAG_SIZE)

        val header = ByteArray(FIXED_PREFIX)
        MAGIC.copyInto(header, 0)
        header[4] = VERSION.toByte()
        header[5] = 0
        putU16(header, 6, chunkField)
        putU64(header, 8, plainSize)
        putU32(header, 16, metaCipher.size)
        nonceBase.copyInto(header, 20)
        wrappedKey.copyInto(header, 28)
        nonce(nonceBase, META_NONCE_INDEX).copyInto(header, 76)

        var out: OutputStream? = null
        try {
            out = BufferedOutputStream(FileOutputStream(target))
            out.write(header)
            out.write(metaCipher)

            val chunkCount = if (plainSize == 0L) 0 else ((plainSize + effectiveChunk - 1) / effectiveChunk).toInt()
            var remaining = plainSize
            var index = 0
            while (remaining > 0L) {
                val want = minOf(remaining, effectiveChunk.toLong()).toInt()
                val plain = ByteArray(want)
                readFully(input, plain)
                try {
                    val ct = gcmEncrypt(fileKey, nonce(nonceBase, index), chunkAad(index), plain)
                    out.write(ct)
                } finally {
                    Arrays.fill(plain, 0)
                }
                remaining -= want
                index++
            }
            check(index == chunkCount)
            out.flush()
        } catch (t: Throwable) {
            runCatching { out?.close() }
            target.delete()
            throw t
        } finally {
            runCatching { out?.close() }
            Arrays.fill(fileKey, 0)
        }
        Arrays.fill(wrappedKey, 0)
    }

    fun readHeader(file: File): BlobHeader {
        val length = file.length()
        if (length < FIXED_PREFIX) throw CorruptVaultException()
        val head = ByteArray(FIXED_PREFIX)
        file.inputStream().use { input ->
            try {
                readFully(input, head)
            } catch (e: CorruptVaultException) {
                throw CorruptVaultException()
            }
        }
        for (i in 0 until MAGIC_SIZE) {
            if (head[i] != MAGIC[i]) throw CorruptVaultException()
        }
        val version = head[4].toInt() and 0xFF
        if (version != VERSION) throw CorruptVaultException()
        val chunkField = getU16(head, 6)
        val chunkSize = if (chunkField == 0) DEFAULT_CHUNK_SIZE else chunkField * 1024
        if (chunkSize <= 0) throw CorruptVaultException()
        val plainSize = getU64(head, 8)
        if (plainSize < 0L) throw CorruptVaultException()
        val metaLen = getU32(head, 16)
        if (metaLen < TAG_SIZE || metaLen > MAX_META_LEN) throw CorruptVaultException()

        val nonceBase = head.copyOfRange(20, 28)
        val wrappedKey = head.copyOfRange(28, 76)
        if (wrappedKey.size != WRAPPED_KEY_FIELD) throw CorruptVaultException()
        val storedMetaNonce = head.copyOfRange(76, 88)
        if (!nonceMatches(storedMetaNonce, nonce(nonceBase, META_NONCE_INDEX))) throw CorruptVaultException()

        val dataOffset = FIXED_PREFIX.toLong() + metaLen
        if (length < dataOffset) throw CorruptVaultException()
        val chunkCount = if (plainSize == 0L) 0 else ((plainSize + chunkSize - 1) / chunkSize).toInt()
        val dataBytes = plainSize + chunkCount.toLong() * TAG_SIZE
        if (dataBytes < 0L || length - dataOffset < dataBytes) throw CorruptVaultException()

        val metaCipher = ByteArray(metaLen)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(FIXED_PREFIX.toLong())
            raf.readFully(metaCipher)
        }
        return BlobHeader(
            version = version,
            chunkSize = chunkSize,
            plainSize = plainSize,
            metaLen = metaLen,
            nonceBase = nonceBase,
            wrappedKey = wrappedKey,
            metaCipher = metaCipher,
            dataOffset = dataOffset,
        )
    }

    fun unwrapFileKey(header: BlobHeader, kek: ByteArray): ByteArray {
        val cipherLen = FILE_KEY_SIZE + TAG_SIZE
        if (header.wrappedKey.size < cipherLen) throw WrongCredentialsException()
        val key = try {
            gcmDecrypt(kek, nonce(header.nonceBase, KEY_NONCE_INDEX), AAD_KEY, header.wrappedKey, cipherLen)
        } catch (e: CorruptVaultException) {
            throw WrongCredentialsException()
        } catch (e: GeneralSecurityException) {
            throw WrongCredentialsException()
        }
        if (key.size != FILE_KEY_SIZE) {
            Arrays.fill(key, 0)
            throw WrongCredentialsException()
        }
        return key
    }

    fun openMeta(header: BlobHeader, fileKey: ByteArray): VaultMeta {
        val plain = try {
            gcmDecrypt(fileKey, nonce(header.nonceBase, META_NONCE_INDEX), AAD_META, header.metaCipher, header.metaCipher.size)
        } catch (e: GeneralSecurityException) {
            throw CorruptVaultException()
        }
        return try {
            decodeMeta(plain)
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    fun decryptChunk(
        header: BlobHeader,
        fileKey: ByteArray,
        index: Int,
        cipher: ByteArray,
        len: Int,
    ): ByteArray {
        if (index < 0 || index >= header.chunkCount) throw CorruptVaultException()
        if (len < 0 || len > cipher.size) throw CorruptVaultException()
        val expected = plainChunkLength(header, index) + TAG_SIZE
        if (len != expected) throw CorruptVaultException()
        return try {
            gcmDecrypt(fileKey, nonce(header.nonceBase, index), chunkAad(index), cipher, len)
        } catch (e: GeneralSecurityException) {
            throw CorruptVaultException()
        }
    }

    // ---- internals -------------------------------------------------------

    private fun plainChunkLength(header: BlobHeader, index: Int): Int {
        val start = index.toLong() * header.chunkSize
        return minOf(header.chunkSize.toLong(), header.plainSize - start).toInt()
    }

    private fun chunkAad(index: Int): ByteArray {
        val aad = ByteArray(MAGIC_SIZE + 1 + 4)
        MAGIC.copyInto(aad, 0)
        aad[MAGIC_SIZE] = VERSION.toByte()
        putU32BE(aad, MAGIC_SIZE + 1, index)
        return aad
    }

    private fun nonce(nonceBase: ByteArray, index: Int): ByteArray {
        val n = ByteArray(NONCE_SIZE)
        nonceBase.copyInto(n, 0)
        putU32BE(n, NONCE_BASE_SIZE, index)
        return n
    }

    private fun nonceMatches(a: ByteArray, b: ByteArray): Boolean = a.contentEquals(b)

    private fun normalizeChunkSize(chunkSize: Int): Int {
        if (chunkSize <= 0) return DEFAULT_CHUNK_SIZE
        val kb = ((chunkSize + 1023) / 1024).coerceIn(1, MAX_CHUNK_KB)
        return kb * 1024
    }

    private fun gcmEncrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain)
    }

    /** Throws [CorruptVaultException] on any tag/auth failure. */
    private fun gcmDecrypt(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        cipherText: ByteArray,
        len: Int,
        offset: Int = 0,
    ): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(cipherText, offset, len)
        } catch (e: AEADBadTagException) {
            throw CorruptVaultException()
        }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
        return mac.doFinal(data)
    }

    private fun encodeUtf8(password: CharArray): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val buffer = encoder.encode(CharBuffer.wrap(password))
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        if (buffer.hasArray()) Arrays.fill(buffer.array(), 0)
        return bytes
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val n = input.read(target, offset, target.size - offset)
            if (n < 0) throw CorruptVaultException("input ended before plainSize")
            offset += n
        }
    }

    private fun putU16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
    }

    private fun putU32(target: ByteArray, offset: Int, value: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
        target[offset + 2] = (value ushr 16).toByte()
        target[offset + 3] = (value ushr 24).toByte()
    }

    private fun putU32BE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun putU64(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) target[offset + i] = (value ushr (8 * i)).toByte()
    }

    private fun getU16(source: ByteArray, offset: Int): Int =
        (source[offset].toInt() and 0xFF) or ((source[offset + 1].toInt() and 0xFF) shl 8)

    private fun getU32(source: ByteArray, offset: Int): Int =
        (source[offset].toInt() and 0xFF) or
            ((source[offset + 1].toInt() and 0xFF) shl 8) or
            ((source[offset + 2].toInt() and 0xFF) shl 16) or
            ((source[offset + 3].toInt() and 0xFF) shl 24)

    private fun getU64(source: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = v or ((source[offset + i].toLong() and 0xFFL) shl (8 * i))
        return v
    }

    // ---- meta JSON -------------------------------------------------------
    // org.json is only a stub in JVM unit tests, so meta is encoded/decoded here.

    private fun encodeMeta(meta: VaultMeta): ByteArray {
        val sb = StringBuilder(96)
        sb.append("{\"name\":\"").append(escapeJson(meta.name))
            .append("\",\"mime\":\"").append(escapeJson(meta.mime))
            .append("\",\"addedAt\":").append(meta.addedAt)
            .append('}')
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }

    private fun decodeMeta(plain: ByteArray): VaultMeta {
        val reader = MetaJsonReader(String(plain, StandardCharsets.UTF_8))
        return try {
            reader.parse()
        } catch (e: RuntimeException) {
            throw CorruptVaultException()
        }
    }

    private class MetaJsonReader(private val s: String) {
        private var i = 0

        fun parse(): VaultMeta {
            skipWs()
            expect('{')
            skipWs()
            var name: String? = null
            var mime: String? = null
            var addedAt: Long? = null
            if (peek() == '}') {
                i++
            } else {
                while (true) {
                    skipWs()
                    val key = parseString()
                    skipWs()
                    expect(':')
                    skipWs()
                    val c = peek()
                    when {
                        c == '"' -> {
                            val value = parseString()
                            when (key) {
                                "name" -> name = value
                                "mime" -> mime = value
                            }
                        }
                        c == '-' || c in '0'..'9' -> {
                            val value = parseLong()
                            if (key == "addedAt") addedAt = value
                        }
                        else -> throw CorruptVaultException()
                    }
                    skipWs()
                    if (peek() == ',') {
                        i++
                        continue
                    }
                    expect('}')
                    break
                }
            }
            skipWs()
            if (i != s.length) throw CorruptVaultException()
            return VaultMeta(
                name = name ?: throw CorruptVaultException(),
                mime = mime ?: throw CorruptVaultException(),
                addedAt = addedAt ?: throw CorruptVaultException(),
            )
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw CorruptVaultException()
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw CorruptVaultException()
                        val e = s[i++]
                        when (e) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw CorruptVaultException()
                                val hex = s.substring(i, i + 4)
                                val code = hex.toIntOrNull(16) ?: throw CorruptVaultException()
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> throw CorruptVaultException()
                        }
                    }
                    c.code < 0x20 -> throw CorruptVaultException()
                    else -> sb.append(c)
                }
            }
        }

        private fun parseLong(): Long {
            val start = i
            if (peek() == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            if (i == start) throw CorruptVaultException()
            return s.substring(start, i).toLongOrNull() ?: throw CorruptVaultException()
        }

        private fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        private fun peek(): Char {
            if (i >= s.length) throw CorruptVaultException()
            return s[i]
        }

        private fun expect(c: Char) {
            if (i >= s.length || s[i] != c) throw CorruptVaultException()
            i++
        }
    }
}
