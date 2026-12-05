package com.mymd.app.crypto

import java.util.Arrays

/**
 * Vault biometric unlock: the pure half. [BiometricUnlockState] decides when
 * the `指纹解锁` switch may be turned on and what the unlock screen shows
 * after a prompt, with no Android imports so it runs in `testDebugUnitTest`.
 * The Android side ([LocalKeyVault] + `BiometricPrompt`) only supplies the
 * `available` / `enrolled` / `persist` / `forget` callbacks.
 *
 * The Keystore-gated key wraps the master key, never plaintext: the payload
 * is sealed with AES-GCM under [LocalKeyVault]'s biometric key and exists
 * only as base64 ciphertext in SharedPreferences.
 */
enum class BiometricPromptResult {
    /** Authentication succeeded; the cipher is now authorized for one use. */
    SUCCESS,

    /** Too many failed attempts or a negative-button dismissal. */
    FAILED,

    /** User dismissed the sheet. */
    CANCELLED,

    /** No usable sensor, hardware missing, lockout or no enrolled biometric. */
    UNAVAILABLE,

    /** The stored payload no longer opens with the current Keystore key. */
    INVALIDATED,
}

/** Outcome of flipping the `指纹解锁` switch. */
enum class BiometricToggle {
    ENABLED,
    DISABLED,
    NEEDS_UNLOCK,
    NEEDS_PROMPT,
    UNAVAILABLE,
    FAILED,
}

/**
 * Enabling needs an unlocked session (the master and KEK are only in memory
 * then) and a successful prompt; the payload is written only after that
 * prompt, and any failure deletes the keystore key again. Disabling always
 * deletes the payload and the key, so the next unlock needs the password.
 */
class BiometricUnlockState(
    private val available: () -> Boolean,
    private val enrolled: () -> Boolean,
    private val forget: () -> Unit,
) {

    /** The unlock screen shows the fingerprint button only in this state. */
    fun buttonVisible(): Boolean = available() && enrolled()

    /** First half of the switch: decide whether a prompt is needed at all. */
    fun setEnabled(wanted: Boolean, unlocked: Boolean): BiometricToggle = when {
        !wanted -> {
            if (enrolled()) forget()
            BiometricToggle.DISABLED
        }
        !available() -> BiometricToggle.UNAVAILABLE
        enrolled() -> BiometricToggle.ENABLED
        // The master key only exists in memory while unlocked.
        !unlocked -> BiometricToggle.NEEDS_UNLOCK
        else -> BiometricToggle.NEEDS_PROMPT
    }

    /**
     * Second half of enabling. [persist] seals the in-memory master with the
     * authenticated cipher; if the prompt did not succeed or sealing failed
     * the keystore key is deleted so no half-enabled state survives.
     */
    fun onEnablePrompt(result: BiometricPromptResult, persist: () -> Boolean): BiometricToggle {
        if (result == BiometricPromptResult.SUCCESS && persist()) {
            return BiometricToggle.ENABLED
        }
        forget()
        return BiometricToggle.FAILED
    }

    /**
     * Message for the unlock screen after a prompt; null means the vault is
     * open. Every non-success path leaves the user on the password field.
     */
    fun unlockMessage(result: BiometricPromptResult): String? = when (result) {
        BiometricPromptResult.SUCCESS -> null
        BiometricPromptResult.FAILED,
        BiometricPromptResult.CANCELLED,
        -> FALLBACK_MESSAGE
        BiometricPromptResult.UNAVAILABLE -> UNAVAILABLE_MESSAGE
        BiometricPromptResult.INVALIDATED -> {
            forget()
            INVALIDATED_MESSAGE
        }
    }

    /** The prompt passed but the sealed payload could not be opened. */
    fun unlockStorageFailure(): String {
        forget()
        return FALLBACK_MESSAGE
    }

    companion object {
        const val FALLBACK_MESSAGE = "指纹未通过，请输入密码"
        const val UNAVAILABLE_MESSAGE = "指纹不可用，请输入密码"
        const val INVALIDATED_MESSAGE = "指纹已失效，请输入密码"
        const val NEEDS_UNLOCK_MESSAGE = "请先用密码解锁后再开启指纹"
        const val ENABLED_MESSAGE = "已开启指纹解锁"
        const val DISABLED_MESSAGE = "已关闭指纹解锁，下次需要输入密码"
        const val FAILED_MESSAGE = "指纹设置失败，请用密码解锁"
        const val UNAVAILABLE_TOGGLE_MESSAGE = "此设备暂不可用指纹解锁"

        /** Switch feedback for a finished toggle. */
        fun toggleMessage(outcome: BiometricToggle): String = when (outcome) {
            BiometricToggle.ENABLED -> ENABLED_MESSAGE
            BiometricToggle.DISABLED -> DISABLED_MESSAGE
            BiometricToggle.NEEDS_UNLOCK -> NEEDS_UNLOCK_MESSAGE
            BiometricToggle.UNAVAILABLE -> UNAVAILABLE_TOGGLE_MESSAGE
            BiometricToggle.NEEDS_PROMPT, BiometricToggle.FAILED -> FAILED_MESSAGE
        }
    }
}

/**
 * Plaintext copied into the Keystore-sealed payload: the 32-byte master key
 * followed by the 32-byte content-encryption KEK that was derived from the
 * password at unlock. Both are as sensitive as the vault itself; the result
 * is only ever handed to a cipher and never written to disk in the clear.
 *
 * The KEK has to travel with the master: unlocking needs it to open the
 * password-independent canary, so wrapping the master alone would unlock
 * nothing without the password.
 */
object BiometricPayload {

    const val MASTER_SIZE = 32
    const val KEK_SIZE = 32
    private const val VERSION: Byte = 1
    const val SIZE = 1 + MASTER_SIZE + KEK_SIZE

    /** Fresh buffer for [cipher.doFinal]; caller must zero it. */
    fun encode(master: ByteArray, kek: ByteArray): ByteArray? {
        if (master.size != MASTER_SIZE || kek.size != KEK_SIZE) return null
        val out = ByteArray(SIZE)
        out[0] = VERSION
        master.copyInto(out, 1)
        kek.copyInto(out, 1 + MASTER_SIZE)
        return out
    }

    /** Copies the two keys out; caller must zero both. Null when malformed. */
    fun decode(payload: ByteArray): Pair<ByteArray, ByteArray>? {
        try {
            if (payload.size != SIZE || payload[0] != VERSION) return null
            val master = payload.copyOfRange(1, 1 + MASTER_SIZE)
            val kek = payload.copyOfRange(1 + MASTER_SIZE, SIZE)
            return master to kek
        } finally {
            Arrays.fill(payload, 0)
        }
    }
}
