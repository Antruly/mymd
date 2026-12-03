package com.mymd.app.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the vault master key with a hardware-backed AES-256 key that lives in
 * the Android keystore, so a copy of the app's SharedPreferences is not enough
 * to open the vault. Nothing here is user-password derived: the password is
 * only ever mixed into the per-file KEK by [VaultCrypto].
 *
 * Returns null when the keystore is unavailable (emulator images without a
 * working keystore, restored backups after the keystore was reset); callers
 * then treat the key as "not loaded" and require an import.
 */
object LocalKeyVault {

    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "mymd-vault-key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /** Returns base64(iv ‖ ciphertext+tag) or null on any keystore failure. */
    fun wrap(plain: ByteArray): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        val out = ByteArray(iv.size + body.size)
        iv.copyInto(out, 0)
        body.copyInto(out, iv.size)
        Base64.getEncoder().encodeToString(out)
    }.getOrNull()

    /** Inverse of [wrap]; null means the stored key cannot be recovered. */
    fun unwrap(payload: String): ByteArray? = runCatching {
        val raw = Base64.getDecoder().decode(payload.trim())
        if (raw.size <= IV_BYTES) return@runCatching null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES),
        )
        cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
    }.getOrNull()

    fun reset() {
        runCatching { KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}
