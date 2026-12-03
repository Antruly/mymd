package com.mymd.app.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class KeyTextTest {

    @Test
    fun key_text_roundtrip() {
        val master = VaultCrypto.newMasterKey()
        assertEquals(32, master.size)

        val text = VaultCrypto.encodeKeyText(master)
        assertTrue(text.startsWith("MYMD-KEY-1:"))
        assertTrue(text.endsWith("\n"))
        assertArrayEquals(master, VaultCrypto.decodeKeyText(text))
    }

    @Test
    fun key_text_roundtrip_tolerates_surrounding_whitespace() {
        val master = ByteArray(32) { it.toByte() }
        val text = VaultCrypto.encodeKeyText(master)
        assertArrayEquals(master, VaultCrypto.decodeKeyText("  \n$text\t "))
    }

    @Test
    fun malformed_key_text_returns_null() {
        val master = ByteArray(32) { (255 - it).toByte() }
        val valid = VaultCrypto.encodeKeyText(master).trim()
        val body = valid.removePrefix("MYMD-KEY-1:")

        val malformed = listOf(
            "",
            "   ",
            "\n\n",
            "MYMD-KEY-1:",
            "MYMD-KEY-1:!!!",
            "MYMD-KEY-1:" + body.substring(0, body.length / 2),
            "MYMD-KEY-1:" + body.dropLast(4),
            "MYMD-KEY-1:" + Base64.getEncoder().encodeToString(ByteArray(16)),
            "MYMD-KEY-1:" + Base64.getEncoder().encodeToString(ByteArray(31)),
            "MYMD-KEY-2:" + body,
            "WRONG-PREFIX:" + body,
            body,
        )
        for (input in malformed) {
            assertNull("expected null for <$input>", VaultCrypto.decodeKeyText(input))
        }
    }

    @Test
    fun hkdf_matches_known_vector() {
        val ikm = ByteArray(32) { it.toByte() }
        val password = "pässwörd".toCharArray()
        val expected = hex("89f7944daf0d5ec18982d6ad8ed23ee759d4cba4ad89501c057ba55c505e0638")
        assertArrayEquals(expected, VaultCrypto.deriveKek(ikm, password))
    }

    @Test
    fun hkdf_password_changes_kek() {
        val master = ByteArray(32) { it.toByte() }
        val a = VaultCrypto.deriveKek(master, "one".toCharArray())
        val b = VaultCrypto.deriveKek(master, "two".toCharArray())
        val a2 = VaultCrypto.deriveKek(master, "one".toCharArray())
        assertEquals(32, a.size)
        assertArrayEquals(a, a2)
        assertTrue(!a.contentEquals(b))
    }

    @Test
    fun key_text_is_ascii_base64_of_master() {
        val master = ByteArray(32) { 0x7B }
        val text = VaultCrypto.encodeKeyText(master)
        assertEquals(
            "MYMD-KEY-1:e3t7e3t7e3t7e3t7e3t7e3t7e3t7e3t7e3t7e3t7e3s=",
            text.trim(),
        )
        assertTrue(text.all { it == '\n' || (it.code in 0x20..0x7E) })
        assertArrayEquals(master, VaultCrypto.decodeKeyText(text))
    }

    private fun hex(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
