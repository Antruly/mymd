package com.mymd.app.crypto

import android.os.Build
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

    /**
     * Second keystore key, gated by `setUserAuthenticationRequired(true)`.
     * Every use needs a fresh biometric prompt (`BiometricPrompt.CryptoObject`)
     * and the key is destroyed when the enrolled fingerprints change
     * (`setInvalidatedByBiometricEnrollment`). It only ever wraps the vault
     * master + KEK; it never touches the user password.
     */
    private const val BIO_ALIAS = "mymd-vault-bio-key"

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

    // ---- biometric-gated key --------------------------------------------

    fun biometricKeyExists(): Boolean = runCatching {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.containsAlias(BIO_ALIAS)
    }.getOrDefault(false)

    /** Deletes the biometric key; any payload sealed with it becomes useless. */
    fun deleteBiometricKey() {
        runCatching {
            val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
            if (store.containsAlias(BIO_ALIAS)) store.deleteEntry(BIO_ALIAS)
        }
    }

    /**
     * Cipher for sealing the master copy. Initializes fine before the user
     * authenticates; [sealWithCipher] only succeeds after `BiometricPrompt`
     * authorizes the operation with this cipher as its `CryptoObject`.
     */
    fun biometricEncryptCipher(): Cipher? = runCatching {
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, biometricKey())
        }
    }.getOrNull()

    /**
     * Cipher for opening [payload]; null when the key is gone, invalidated by
     * a fingerprint change, or the payload is malformed. The returned cipher
     * is only authorized after a successful prompt.
     */
    fun biometricDecryptCipher(payload: String): Cipher? = runCatching {
        // Never create a fresh key while unwrapping: a missing key means the
        // enrollment was invalidated, not that it can be started here.
        if (!biometricKeyExists()) return@runCatching null
        val raw = Base64.getDecoder().decode(payload.trim())
        if (raw.size <= IV_BYTES) return@runCatching null
        Cipher.getInstance(TRANSFORMATION).apply {
            init(
                Cipher.DECRYPT_MODE,
                biometricKey(),
                GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES),
            )
        }
    }.getOrNull()

    /** base64(iv ‖ ciphertext+tag) under an authenticated cipher. */
    fun sealWithCipher(cipher: Cipher, plain: ByteArray): String? = runCatching {
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        val out = ByteArray(iv.size + body.size)
        iv.copyInto(out, 0)
        body.copyInto(out, iv.size)
        Base64.getEncoder().encodeToString(out)
    }.getOrNull()

    /** Inverse of [sealWithCipher]; null means the payload could not be opened. */
    fun openWithCipher(cipher: Cipher, payload: String): ByteArray? = runCatching {
        val raw = Base64.getDecoder().decode(payload.trim())
        if (raw.size <= IV_BYTES) return@runCatching null
        cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
    }.getOrNull()

    private fun biometricKey(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getEntry(BIO_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val builder = KeyGenParameterSpec.Builder(
            BIO_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            // A fresh prompt per use: no time window where the key can be
            // used without the user present.
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(builder.build()) }
            .generateKey()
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
