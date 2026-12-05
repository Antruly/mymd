package com.mymd.app.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Biometric enable/disable state machine and the "prompt did not pass →
 * password fallback" branch, driven through fakes for availability,
 * enrollment and the keystore forget callback.
 */
class BiometricUnlockTest {

    private class Fakes(
        var available: Boolean = true,
        var enrolled: Boolean = false,
    ) {
        var forgetCount = 0
        var persistCount = 0
        var persistResult = true

        val state = BiometricUnlockState(
            available = { available },
            enrolled = { enrolled },
            forget = {
                forgetCount++
                enrolled = false
            },
        )

        fun persist(): Boolean {
            persistCount++
            return persistResult
        }
    }

    // ---- button visibility ----------------------------------------------

    @Test
    fun buttonHiddenWhenBiometricsUnavailable() {
        val f = Fakes(available = false, enrolled = true)
        assertFalse(f.state.buttonVisible())
    }

    @Test
    fun buttonHiddenUntilTheUserEnrolls() {
        val f = Fakes(available = true, enrolled = false)
        assertFalse(f.state.buttonVisible())
        f.enrolled = true
        assertTrue(f.state.buttonVisible())
    }

    // ---- enabling --------------------------------------------------------

    @Test
    fun enablingWhileLockedAsksForPasswordFirst() {
        val f = Fakes(enrolled = false)
        assertEquals(BiometricToggle.NEEDS_UNLOCK, f.state.setEnabled(true, unlocked = false))
        assertEquals(0, f.persistCount)
    }

    @Test
    fun enablingWithoutHardwareIsRejected() {
        val f = Fakes(available = false)
        assertEquals(BiometricToggle.UNAVAILABLE, f.state.setEnabled(true, unlocked = true))
    }

    @Test
    fun enablingWithNoEnrollmentRequestsAPrompt() {
        val f = Fakes(enrolled = false)
        assertEquals(BiometricToggle.NEEDS_PROMPT, f.state.setEnabled(true, unlocked = true))
    }

    @Test
    fun enablingWhenAlreadyEnrolledIsANoOp() {
        val f = Fakes(enrolled = true)
        assertEquals(BiometricToggle.ENABLED, f.state.setEnabled(true, unlocked = true))
        assertEquals(0, f.persistCount)
    }

    @Test
    fun successfulPromptPersistsTheSealedMaster() {
        val f = Fakes(enrolled = false)
        val outcome = f.state.onEnablePrompt(BiometricPromptResult.SUCCESS) { f.persist() }
        assertEquals(BiometricToggle.ENABLED, outcome)
        assertEquals(1, f.persistCount)
        assertEquals(0, f.forgetCount)
    }

    @Test
    fun successfulPromptButFailedSealDeletesTheKey() {
        val f = Fakes(enrolled = false).apply { persistResult = false }
        val outcome = f.state.onEnablePrompt(BiometricPromptResult.SUCCESS) { f.persist() }
        assertEquals(BiometricToggle.FAILED, outcome)
        assertEquals(1, f.persistCount)
        assertEquals(1, f.forgetCount)
    }

    @Test
    fun failedPromptNeverPersistsAndDeletesTheKey() {
        for (result in listOf(
            BiometricPromptResult.FAILED,
            BiometricPromptResult.CANCELLED,
            BiometricPromptResult.UNAVAILABLE,
            BiometricPromptResult.INVALIDATED,
        )) {
            val f = Fakes(enrolled = false)
            val outcome = f.state.onEnablePrompt(result) { f.persist() }
            assertEquals(BiometricToggle.FAILED, outcome)
            assertEquals("persisted after $result", 0, f.persistCount)
            assertEquals("kept key after $result", 1, f.forgetCount)
        }
    }

    // ---- disabling -------------------------------------------------------

    @Test
    fun disablingDeletesTheCopyAndForcesPassword() {
        val f = Fakes(enrolled = true)
        assertEquals(BiometricToggle.DISABLED, f.state.setEnabled(false, unlocked = true))
        assertEquals(1, f.forgetCount)
        assertFalse(f.state.buttonVisible())
    }

    @Test
    fun disablingWhileLockedAlsoDeletesTheCopy() {
        val f = Fakes(enrolled = true)
        assertEquals(BiometricToggle.DISABLED, f.state.setEnabled(false, unlocked = false))
        assertEquals(1, f.forgetCount)
    }

    // ---- unlock fallback -------------------------------------------------

    @Test
    fun failedPromptFallsBackToThePasswordField() {
        val f = Fakes(enrolled = true)
        assertEquals(
            "指纹未通过，请输入密码",
            f.state.unlockMessage(BiometricPromptResult.FAILED),
        )
        assertEquals(
            "指纹未通过，请输入密码",
            f.state.unlockMessage(BiometricPromptResult.CANCELLED),
        )
        // A failed attempt must not delete a working enrollment.
        assertEquals(0, f.forgetCount)
        assertTrue(f.state.buttonVisible())
    }

    @Test
    fun successfulPromptHasNoMessage() {
        val f = Fakes(enrolled = true)
        assertNull(f.state.unlockMessage(BiometricPromptResult.SUCCESS))
    }

    @Test
    fun unavailableAndInvalidatedKeepThePasswordPath() {
        val f = Fakes(enrolled = true)
        assertEquals("指纹不可用，请输入密码", f.state.unlockMessage(BiometricPromptResult.UNAVAILABLE))
        assertEquals(0, f.forgetCount)

        assertEquals("指纹已失效，请输入密码", f.state.unlockMessage(BiometricPromptResult.INVALIDATED))
        // Invalidated payloads are dropped so the button does not come back.
        assertEquals(1, f.forgetCount)
        assertFalse(f.state.buttonVisible())
    }

    @Test
    fun storageFailureAfterPromptIsTreatedAsFallback() {
        val f = Fakes(enrolled = true)
        assertEquals("指纹未通过，请输入密码", f.state.unlockStorageFailure())
        assertEquals(1, f.forgetCount)
        assertFalse(f.state.buttonVisible())
    }

    // ---- sealed payload --------------------------------------------------

    @Test
    fun payloadRoundTripsMasterAndKek() {
        val master = ByteArray(BiometricPayload.MASTER_SIZE) { it.toByte() }
        val kek = ByteArray(BiometricPayload.KEK_SIZE) { (255 - it).toByte() }
        val sealed = BiometricPayload.encode(master, kek)!!
        assertEquals(BiometricPayload.SIZE, sealed.size)
        // Layout: version byte, then master, then KEK. This buffer is only
        // ever handed to the Keystore cipher and zeroed right after.
        assertArrayEquals(master, sealed.copyOfRange(1, 1 + BiometricPayload.MASTER_SIZE))
        assertArrayEquals(
            kek,
            sealed.copyOfRange(1 + BiometricPayload.MASTER_SIZE, BiometricPayload.SIZE),
        )

        val (outMaster, outKek) = BiometricPayload.decode(sealed)!!
        assertArrayEquals(master, outMaster)
        assertArrayEquals(kek, outKek)
        // decode consumes and zeroes the sealed copy.
        assertTrue(sealed.all { it == 0.toByte() })
    }

    @Test
    fun decodeRejectsWrongShape() {
        assertNull(BiometricPayload.decode(ByteArray(BiometricPayload.SIZE - 1)))
        val wrongVersion = ByteArray(BiometricPayload.SIZE) { 9 }
        wrongVersion[0] = 2
        assertNull(BiometricPayload.decode(wrongVersion))
    }

    @Test
    fun encodeRejectsWrongSizedKeys() {
        assertNull(BiometricPayload.encode(ByteArray(16), ByteArray(BiometricPayload.KEK_SIZE)))
        assertNull(BiometricPayload.encode(ByteArray(BiometricPayload.MASTER_SIZE), ByteArray(16)))
    }
}
