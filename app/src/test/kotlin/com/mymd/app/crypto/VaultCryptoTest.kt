package com.mymd.app.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

class VaultCryptoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val master = ByteArray(32) { (it * 7 + 3).toByte() }
    private val password = "correct horse".toCharArray()
    private val meta = VaultMeta(name = "secret-trip.mp4", mime = "video/mp4", addedAt = 1733000000L)

    private fun kekFor(m: ByteArray = master, p: CharArray = password): ByteArray =
        VaultCrypto.deriveKek(m, p)

    private fun seal(bytes: ByteArray, kek: ByteArray, chunkSize: Int = VaultCrypto.DEFAULT_CHUNK_SIZE): File {
        val blob = File(tmp.root, "blob-${System.nanoTime()}.mymd")
        VaultCrypto.seal(ByteArrayInputStream(bytes), bytes.size.toLong(), blob, kek, meta, chunkSize)
        return blob
    }

    private fun readAll(reader: VaultReader, expectedSize: Int): ByteArray {
        val out = ByteArray(expectedSize)
        var pos = 0
        while (pos < expectedSize) {
            val n = reader.read(pos.toLong(), out, pos, expectedSize - pos)
            if (n < 0) break
            pos += n
        }
        assertEquals(expectedSize, pos)
        return out
    }

    private fun readRange(reader: VaultReader, position: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        var got = 0
        while (got < length) {
            val n = reader.read(position + got, buf, got, length - got)
            if (n < 0) break
            got += n
        }
        assertEquals(length, got)
        return buf
    }

    @Test
    fun roundtrip_2_5_mib_is_byte_identical() {
        val plain = ByteArray(2 * 1024 * 1024 + 512 * 1024).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())

        val header = VaultCrypto.readHeader(blob)
        assertEquals(0x01, header.version)
        assertEquals(VaultCrypto.DEFAULT_CHUNK_SIZE, header.chunkSize)
        assertEquals(plain.size.toLong(), header.plainSize)
        assertEquals(88L + header.metaLen, header.dataOffset)
        assertEquals(3, header.chunkCount)
        assertEquals(88L + header.metaLen + plain.size + 3L * 16L, blob.length())

        VaultReader(blob, kekFor()).use { reader ->
            assertEquals(meta, reader.meta)
            assertEquals(plain.size.toLong(), reader.plainSize)
            assertEquals(32, reader.fileKey.size)
            assertArrayEquals(plain, readAll(reader, plain.size))
            assertEquals(-1, reader.read(plain.size.toLong(), ByteArray(8), 0, 8))
        }
    }

    @Test
    fun random_position_reads_match_plaintext() {
        val plain = ByteArray(2 * 1024 * 1024 + 512 * 1024).also { SecureRandom().nextBytes(it) }
        val chunk = VaultCrypto.DEFAULT_CHUNK_SIZE
        val blob = seal(plain, kekFor())

        VaultReader(blob, kekFor()).use { reader ->
            val positions = listOf(
                0L,
                1L,
                (chunk - 1).toLong(),
                chunk.toLong(),
                chunk + 12345L,
                plain.size - 1L,
            )
            for (p in positions) {
                val buf = ByteArray(1)
                assertEquals(1, reader.read(p, buf, 0, 1))
                assertEquals(plain[p.toInt()], buf[0])
            }

            // Multi-chunk span crossing two boundaries.
            val start = (chunk - 100).toLong()
            val length = chunk + 200
            val got = readRange(reader, start, length)
            assertArrayEquals(plain.copyOfRange(start.toInt(), start.toInt() + length), got)

            // Reads are truncated at EOF rather than overrunning.
            val tail = ByteArray(64)
            assertEquals(1, reader.read(plain.size - 1L, tail, 0, tail.size))
            assertEquals(plain.last(), tail[0])
        }
    }

    @Test
    fun header_layout_matches_spec_fixed_offsets() {
        val plain = ByteArray(4096).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())
        val header = VaultCrypto.readHeader(blob)
        val bytes = blob.readBytes()

        // Magic + version + reserved flags.
        assertArrayEquals("MYMD".toByteArray(StandardCharsets.US_ASCII), bytes.copyOfRange(0, 4))
        assertEquals(0x01, bytes[4].toInt())
        assertEquals(0, bytes[5].toInt())

        // chunkSize u16 LE at 6: zero means the 1 MiB default.
        assertEquals(0, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        // plainSize u64 LE at 8.
        var size = 0L
        for (i in 0 until 8) size = size or ((bytes[8 + i].toLong() and 0xFFL) shl (8 * i))
        assertEquals(plain.size.toLong(), size)
        // metaLen u32 LE at 16.
        var metaLen = 0
        for (i in 0 until 4) metaLen = metaLen or ((bytes[16 + i].toInt() and 0xFF) shl (8 * i))
        assertEquals(header.metaLen, metaLen)

        // nonceBase at 20; meta nonce at 76 is nonceBase + 0xFFFFFFFE (big-endian).
        assertArrayEquals(header.nonceBase, bytes.copyOfRange(20, 28))
        assertArrayEquals(header.nonceBase, bytes.copyOfRange(76, 84))
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFE.toByte()), bytes.copyOfRange(84, 88))
        assertEquals(88L + metaLen, header.dataOffset)
        assertEquals(88 + metaLen + plain.size + 16, bytes.size)
    }

    @Test
    fun flipped_data_byte_throws_corrupt() {
        val plain = ByteArray(2 * 1024 * 1024 + 100).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())
        val header = VaultCrypto.readHeader(blob)

        RandomAccessFile(blob, "rw").use { raf ->
            raf.seek(header.dataOffset + 7)
            val original = raf.readByte()
            raf.seek(header.dataOffset + 7)
            raf.writeByte(original.toInt() xor 0x01)
        }

        VaultReader(blob, kekFor()).use { reader ->
            try {
                reader.read(0, ByteArray(16), 0, 16)
                fail("expected CorruptVaultException")
            } catch (expected: CorruptVaultException) {
                // ok
            }
            // The next chunk is untouched and still readable.
            val buf = ByteArray(16)
            reader.read(VaultCrypto.DEFAULT_CHUNK_SIZE.toLong(), buf, 0, 16)
        }
    }

    @Test
    fun wrong_password_throws_wrong_credentials() {
        val plain = ByteArray(1024).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())
        try {
            VaultReader(blob, kekFor(p = "bad password".toCharArray()))
            fail("expected WrongCredentialsException")
        } catch (expected: WrongCredentialsException) {
            // ok
        }
    }

    @Test
    fun wrong_master_key_throws_wrong_credentials() {
        val plain = ByteArray(1024).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())
        val otherMaster = ByteArray(32) { 0x5A }
        try {
            VaultReader(blob, kekFor(m = otherMaster))
            fail("expected WrongCredentialsException")
        } catch (expected: WrongCredentialsException) {
            // ok
        }
        try {
            VaultCrypto.unwrapFileKey(VaultCrypto.readHeader(blob), kekFor(m = otherMaster))
            fail("expected WrongCredentialsException")
        } catch (expected: WrongCredentialsException) {
            // ok
        }
    }

    @Test
    fun blob_does_not_leak_filename_or_meta_keys() {
        val plain = ByteArray(4096).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor())
        val bytes = blob.readBytes()

        val needle = meta.name.toByteArray(StandardCharsets.UTF_8)
        assertFalse("filename leaked into blob", bytes.containsSubsequence(needle))
        assertFalse("meta key leaked into blob", bytes.containsSubsequence("name".toByteArray(StandardCharsets.UTF_8)))
        assertFalse("meta mime leaked into blob", bytes.containsSubsequence("video/mp4".toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun header_meta_is_decryptable_and_not_plaintext() {
        val blob = seal(ByteArray(128) { it.toByte() }, kekFor())
        val header = VaultCrypto.readHeader(blob)
        val fileKey = VaultCrypto.unwrapFileKey(header, kekFor())
        val opened = VaultCrypto.openMeta(header, fileKey)
        assertEquals(meta, opened)
        val fileBytes = blob.readBytes()
        assertFalse(fileBytes.containsSubsequence(meta.name.toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun corrupt_meta_throws_corrupt() {
        val blob = seal(ByteArray(128) { it.toByte() }, kekFor())
        val header = VaultCrypto.readHeader(blob)
        val fileKey = VaultCrypto.unwrapFileKey(header, kekFor())
        val tampered = header.copy(metaCipher = header.metaCipher.copyOf().also { it[3] = (it[3].toInt() xor 0x40).toByte() })
        try {
            VaultCrypto.openMeta(tampered, fileKey)
            fail("expected CorruptVaultException")
        } catch (expected: CorruptVaultException) {
            // ok
        }
    }

    @Test
    fun custom_chunk_size_roundtrips() {
        val chunk = 64 * 1024
        val plain = ByteArray(chunk * 2 + 777).also { SecureRandom().nextBytes(it) }
        val blob = seal(plain, kekFor(), chunkSize = chunk)
        val header = VaultCrypto.readHeader(blob)
        assertEquals(chunk, header.chunkSize)
        assertEquals(3, header.chunkCount)
        VaultReader(blob, kekFor()).use { reader ->
            assertArrayEquals(plain, readAll(reader, plain.size))
            assertNotNull(reader.meta)
        }
    }

    @Test
    fun wrong_credentials_does_not_corrupt_reader_state() {
        val blob = seal(ByteArray(64), kekFor())
        val kek = kekFor(p = "nope".toCharArray())
        try {
            VaultReader(blob, kek)
            fail("expected WrongCredentialsException")
        } catch (expected: WrongCredentialsException) {
            assertTrue(kek.all { it == 0.toByte() })
        }
    }

    @Test
    fun derived_name_is_deterministic_and_tag_bound() {
        val a = VaultCrypto.derivedName(master, "index")
        val b = VaultCrypto.derivedName(master.copyOf(), "index")
        val otherTag = VaultCrypto.derivedName(master, "canary")
        val otherKey = VaultCrypto.derivedName(ByteArray(32) { 0x11 }, "index")

        assertEquals(a, b)
        assertTrue(a != otherTag)
        assertTrue(a != otherKey)
        assertEquals(32, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun seal_bytes_roundtrips_and_rejects_tampering() {
        val kek = kekFor()
        val plain = """{"version":1,"folders":[],"entries":[]}""".toByteArray(StandardCharsets.UTF_8)
        val sealed = VaultCrypto.sealBytes(plain, kek, "MYMD-INDEX")
        assertFalse("plaintext leaked", sealed.containsSubsequence(plain))
        assertArrayEquals(plain, VaultCrypto.openBytes(sealed, kek, "MYMD-INDEX"))

        val tampered = sealed.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x01).toByte() }
        try {
            VaultCrypto.openBytes(tampered, kek, "MYMD-INDEX")
            fail("expected CorruptVaultException")
        } catch (expected: CorruptVaultException) {
            // ok
        }

        try {
            VaultCrypto.openBytes(sealed, kek, "MYMD-OTHER")
            fail("expected CorruptVaultException for wrong AAD")
        } catch (expected: CorruptVaultException) {
            // ok
        }

        try {
            VaultCrypto.openBytes(sealed, kekFor(p = "other".toCharArray()), "MYMD-INDEX")
            fail("expected CorruptVaultException for wrong key")
        } catch (expected: CorruptVaultException) {
            // ok
        }

        try {
            VaultCrypto.openBytes(ByteArray(8), kek, "MYMD-INDEX")
            fail("expected CorruptVaultException for short payload")
        } catch (expected: CorruptVaultException) {
            // ok
        }
    }

    private fun ByteArray.containsSubsequence(needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > size) return false
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
