package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerRulesTest {

    @Test
    fun supportedFormatsAndBoundarySizePass() {
        listOf("png", "jpg", "jpeg", "webp", "gif").forEach { extension ->
            assertNull(extension, StickerImportRules.rejection(extension, 1024L))
        }
        // Exactly 8 MB is allowed; the limit is exclusive above it.
        assertEquals(8L * 1024L * 1024L, StickerImportRules.MAX_BYTES)
        assertNull(StickerImportRules.rejection("png", StickerImportRules.MAX_BYTES))
    }

    @Test
    fun unsupportedFormatIsReportedFirst() {
        assertEquals(
            StickerImportRules.REASON_FORMAT,
            StickerImportRules.rejection("bmp", 1L),
        )
        assertEquals(
            StickerImportRules.REASON_FORMAT,
            StickerImportRules.rejection(null, 1L),
        )
        // Format wins over size for an unsupported 10 MB file.
        assertEquals(
            StickerImportRules.REASON_FORMAT,
            StickerImportRules.rejection("tiff", StickerImportRules.MAX_BYTES + 1),
        )
    }

    @Test
    fun oversizedImageIsRejectedWithTheExactMessage() {
        assertEquals(
            "超过 8 MB",
            StickerImportRules.rejection("png", StickerImportRules.MAX_BYTES + 1),
        )
        assertEquals(
            "超过 8 MB",
            StickerImportRules.rejection("webp", 9L * 1024L * 1024L),
        )
    }

    @Test
    fun extensionParsingIsCaseInsensitiveAndMimeFallbackWorks() {
        assertEquals("png", StickerImportRules.extensionOf("图片.PNG"))
        assertEquals("jpeg", StickerImportRules.extensionOf("/sdcard/a.b/photo.JPEG"))
        assertNull(StickerImportRules.extensionOf("no-extension"))
        assertEquals("webp", StickerImportRules.extensionForMime("image/webp"))
        assertEquals("jpg", StickerImportRules.extensionForMime("image/jpeg"))
        assertNull(StickerImportRules.extensionForMime("application/pdf"))
    }

    @Test
    fun twelveBuiltinIdsAreUniqueAndRecognised() {
        assertEquals(12, BUILTIN_STICKERS.size)
        assertEquals(12, BUILTIN_STICKERS.map { it.id }.toSet().size)
        BUILTIN_STICKERS.forEach { sticker ->
            assertTrue(sticker.id.startsWith(BUILTIN_STICKER_PREFIX))
            assertTrue(isBuiltinSticker(sticker.id))
            assertEquals(sticker.label, builtinStickerLabel(sticker.id))
        }
        assertTrue(!isBuiltinSticker("builtin:nope"))
        assertTrue(!isBuiltinSticker(null))
        assertTrue(!isBuiltinSticker("/tmp/star.png"))
    }

    @Test
    fun defaultPlacementIsCentredTopAtQuarterWidth() {
        val transform = defaultStickerTransform(width = 1080, height = 1920)
        assertEquals(0f, transform.x, 0.0001f)
        assertEquals(1f, transform.scale, 0.0001f)
        // 25 % of 1080 = 270 px; top margin 6 % of 1920 = 115.2 px.
        val side = stickerSidePx(1080f, transform.scale)
        assertEquals(270f, side, 0.001f)
        val centerY = (0.5f + transform.y) * 1920f
        assertEquals(115.2f + 135f, centerY, 0.01f)
    }

    @Test
    fun stickerSideFollowsFrameWidthAndClampsScale() {
        assertEquals(250f, stickerSidePx(1000f, 1f), 0.001f)
        assertEquals(250f * MIN_STICKER_SCALE, stickerSidePx(1000f, 0.01f), 0.001f)
        assertEquals(250f * MAX_STICKER_SCALE, stickerSidePx(1000f, 99f), 0.001f)
    }
}
