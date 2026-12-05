package com.mymd.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Rename rules for media files (issue #36): sanitising, validation, extension
 * preservation, length caps and collision suffixing.
 */
class MediaNamingTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun extensionIsSplitFromTheEditableStem() {
        assertEquals(".mp4", MediaNaming.extensionOf("clip.mp4"))
        assertEquals("clip", MediaNaming.stemOf("clip.mp4"))
        assertEquals("", MediaNaming.extensionOf("clip"))
        assertEquals("clip", MediaNaming.stemOf("clip"))
        assertEquals(".mp4", MediaNaming.extensionOf("a.b.mp4"))
        assertEquals("a.b", MediaNaming.stemOf("a.b.mp4"))
    }

    @Test
    fun spacesAndEmojiArePreserved() {
        assertEquals("假期 2024 🎬", MediaNaming.sanitiseStem(" 假期 2024 🎬 "))
        assertEquals("假日 vlog 🏖️", MediaNaming.sanitiseStem("假日 vlog 🏖️"))
        assertNull(MediaNaming.validationError("假日 vlog 🏖️", ".mp4"))
    }

    @Test
    fun illegalCharactersAreReplaced() {
        assertEquals("a_b_c_d_e_f_g_h_i", MediaNaming.sanitiseStem("a\\b/c:d*e?f\"g<h>i"))
        assertEquals(listOf('\\', '/', ':'), MediaNaming.illegalCharacters("a\\b/c:d"))
        assertNotNull(MediaNaming.validationError("a/b", ".mp4"))
    }

    @Test
    fun controlCharactersAreDropped() {
        assertEquals("ab", MediaNaming.sanitiseStem("a\u0000b"))
    }

    @Test
    fun emptyNamesAreRejected() {
        assertNotNull(MediaNaming.validationError("", ".mp4"))
        assertNotNull(MediaNaming.validationError("   ", ".mp4"))
        assertNull(MediaNaming.validationError("clip", ".mp4"))
    }

    @Test
    fun maxLengthCountsTheExtension() {
        val stem = "x".repeat(76)
        assertNull(MediaNaming.validationError(stem, ".mp4"))
        assertNotNull(MediaNaming.validationError(stem + "x", ".mp4"))
        assertEquals(76, MediaNaming.maxStemLength(".mp4"))
        // Emoji count as one code point, never split in half.
        val limited = MediaNaming.limitStem("🎬".repeat(100), ".mp4")
        assertEquals(76, limited.codePointCount(0, limited.length))
        val full = limited + ".mp4"
        assertEquals(80, full.codePointCount(0, full.length))
    }

    @Test
    fun emojiIsNotSplitWhenLimited() {
        val limited = MediaNaming.limitStem("a" + "🎬".repeat(76), ".mp4")
        assertEquals(76, limited.codePointCount(0, limited.length))
        assertTrue(limited.endsWith("🎬"))
        assertEquals("ab🎬", MediaNaming.limitStem("ab🎬", ".mp4"))
    }

    @Test
    fun collisionGetsNumberedSuffixes() {
        val dir = temp.newFolder("videos")
        MediaNaming.uniqueName(dir, "clip", ".mp4").createNewFile()

        val second = MediaNaming.uniqueName(dir, "clip", ".mp4")
        assertEquals("clip (2).mp4", second.name)
        second.createNewFile()

        val third = MediaNaming.uniqueName(dir, "clip", ".mp4")
        assertEquals("clip (3).mp4", third.name)
    }

    @Test
    fun collisionSuffixRespectsTheLengthCap() {
        val dir = temp.newFolder("videos")
        val stem = "y".repeat(MediaNaming.maxStemLength(".mp4"))
        File(dir, "$stem.mp4").createNewFile()
        val second = MediaNaming.uniqueName(dir, stem, ".mp4")
        assertTrue(second.name.endsWith(" (2).mp4"))
        assertTrue(second.name.length <= MediaNaming.MAX_NAME_LENGTH)
        assertFalse(second.exists())
    }
}
