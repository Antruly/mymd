package com.mymd.app.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Compatibility lock for the frozen on-disk format (docs/FORMAT.md v1).
 *
 * The fixtures in `src/test/resources/golden/` were produced by an independent
 * Python implementation of the format. If this test ever fails, the crypto or
 * container layout changed in a way that would break existing users' vaults.
 */
class GoldenVaultTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/golden/$name")!!.use { it.readBytes() }

    private fun tempCopy(name: String): File {
        val f = Files.createTempFile("golden-", ".bin").toFile()
        f.writeBytes(resource(name))
        f.deleteOnExit()
        return f
    }

    private fun kek(): ByteArray {
        val master = java.util.Base64.getDecoder().decode(
            "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
        )
        return VaultCrypto.deriveKek(master, "mymd1234".toCharArray())
    }

    @Test
    fun v1_blob_opens_with_the_documented_keystream() {
        val blob = tempCopy("v1.blob")
        VaultReader(blob, kek()).use { reader ->
            assertEquals(10000L, reader.plainSize)
            assertEquals("golden.mp4", reader.meta.name)
            assertEquals("video/mp4", reader.meta.mime)
            assertEquals(1700000000L, reader.meta.addedAt)
            assertEquals(4096, VaultCrypto.readHeader(blob).chunkSize)

            val out = ByteArray(10000)
            var pos = 0
            while (pos < out.size) {
                val n = reader.read(pos.toLong(), out, pos, out.size - pos)
                if (n < 0) break
                pos += n
            }
            assertEquals(10000, pos)
            val digest = MessageDigest.getInstance("SHA-256").digest(out)
            assertEquals(
                "fd5bacc87777cccb482e36adf750a5ada25fcd22b6516c053868a1f8399c435e",
                digest.joinToString("") { "%02x".format(it) },
            )
        }
    }

    @Test
    fun v1_blob_supports_random_seek() {
        val blob = tempCopy("v1.blob")
        VaultReader(blob, kek()).use { reader ->
            val buf = ByteArray(9)
            assertEquals(9, reader.read(5000L, buf, 0, 9))
            for (i in 0 until 9) {
                val expected = ((5000 + i) * 37 + 11) and 0xFF
                assertEquals(expected, buf[i].toInt() and 0xFF)
            }
        }
    }

    @Test
    fun v1_blob_rejects_a_wrong_password() {
        val blob = tempCopy("v1.blob")
        val bad = VaultCrypto.deriveKek(VaultCrypto.newMasterKey(), "mymd1234".toCharArray())
        try {
            VaultReader(blob, bad)
            throw AssertionError("wrong key must not open the blob")
        } catch (expected: WrongCredentialsException) {
            // ok
        }
    }

    @Test
    fun v1_index_decrypts_to_the_documented_json() {
        val sealed = resource("v1.index")
        val json = String(VaultCrypto.openBytes(sealed, kek(), "MYMD-INDEX"), Charsets.UTF_8)
        assertTrue(json.startsWith("{\"version\":1"))
        assertTrue(json.contains("\"name\":\"旅行\""))
        assertTrue(json.contains("\"origName\":\"golden.mp4\""))
        val digest = MessageDigest.getInstance("SHA-256").digest(json.toByteArray())
        assertEquals(
            "2b34c7abe465b455a3249012dfdb6b8bcc1a8834936ed5d4a0e27317c32fc097",
            digest.joinToString("") { "%02x".format(it) },
        )
    }
}
