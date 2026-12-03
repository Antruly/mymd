package com.mymd.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun newerPatchAndMinorCompareNumerically() {
        assertTrue(UpdateChecker.isNewer("0.2.0", "0.1.9"))
        assertTrue(UpdateChecker.isNewer("0.1.10", "0.1.9"))
        assertTrue(UpdateChecker.isNewer("1.0.0", "0.9.9"))
        assertTrue(UpdateChecker.isNewer("v1.2.0", "1.1.9"))
    }

    @Test
    fun sameVersionWithMissingSegmentsIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.0"))
    }

    @Test
    fun suffixesAreIgnored() {
        assertTrue(UpdateChecker.isNewer("1.2.3-beta", "1.2.2"))
        assertFalse(UpdateChecker.isNewer("1.2.3-beta", "1.2.3"))
    }

    @Test
    fun garbageInputIsNeverNewer() {
        assertFalse(UpdateChecker.isNewer("garbage", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "not-a-version"))
        assertFalse(UpdateChecker.isNewer("latest", "1.0.0"))
    }
}
