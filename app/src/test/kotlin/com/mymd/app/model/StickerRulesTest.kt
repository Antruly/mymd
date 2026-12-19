package com.mymd.app.model

import com.mymd.app.render.RenderPlanBuilder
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
    fun fortyBuiltinIdsAreUniqueAndResolveToVectors() {
        assertEquals(40, BUILTIN_STICKERS.size)
        assertEquals(40, BUILTIN_STICKERS.map { it.id }.toSet().size)
        assertEquals(40, BUILTIN_STICKER_SHAPES.size)
        BUILTIN_STICKERS.forEach { sticker ->
            assertTrue(sticker.id.startsWith(BUILTIN_STICKER_PREFIX))
            assertTrue(isBuiltinSticker(sticker.id))
            assertEquals(sticker.label, builtinStickerLabel(sticker.id))
            // Every catalogue id has a drawable/vector implementation.
            assertTrue(sticker.id, builtinStickerShape(sticker.id) != null)
            assertEquals(sticker.category, builtinStickerCategory(sticker.id))
        }
        assertTrue(!isBuiltinSticker("builtin:nope"))
        assertTrue(!isBuiltinSticker(null))
        assertTrue(!isBuiltinSticker("/tmp/star.png"))
    }

    @Test
    fun categoryCountsMatchTheLibrarySpec() {
        assertEquals(
            listOf("表情", "箭头", "标签", "边框", "节日", "导入", "最近", "收藏"),
            STICKER_CATEGORIES.map { it.label },
        )
        val expected = mapOf(
            StickerCategory.FACE to 6,
            StickerCategory.ARROW to 8,
            StickerCategory.TAG to 10,
            StickerCategory.FRAME to 6,
            StickerCategory.FESTIVAL to 10,
        )
        expected.forEach { (category, count) ->
            assertEquals(category.name, count, builtinStickersIn(category).size)
            assertEquals(count, BUILTIN_STICKERS.count { it.category == category })
        }
        assertEquals(40, expected.values.sum())
        assertEquals(8, STICKER_CATEGORIES.size)
        STICKER_CATEGORIES.filterNot { it.hasBuiltins }.forEach { dynamic ->
            assertTrue(dynamic.name, builtinStickersIn(dynamic).isEmpty())
        }
    }

    @Test
    fun libraryManifestParsesAndRoundTrips() {
        val parsed = StickerManifest.decode(StickerManifest.encode())
        assertEquals(BUILTIN_STICKERS, parsed)
        assertNull(StickerManifest.decode("not json"))
        assertNull(StickerManifest.decode("""{"version":99,"stickers":[]}"""))
    }

    @Test
    fun recentListDedupesAndCapsAtTwenty() {
        assertEquals(20, STICKER_RECENT_LIMIT)
        var recents = emptyList<String>()
        BUILTIN_STICKERS.forEach { recents = mergeStickerRecent(recents, it.id) }
        assertEquals(STICKER_RECENT_LIMIT, recents.size)
        // Newest first: the last twenty catalogue ids survive.
        assertEquals(BUILTIN_STICKERS.last().id, recents.first())
        assertEquals(BUILTIN_STICKERS[20].id, recents.last())

        // Re-picking an existing id moves it to the front without duplicating.
        val moved = mergeStickerRecent(recents, recents.last())
        assertEquals(STICKER_RECENT_LIMIT, moved.size)
        assertEquals(recents.last(), moved.first())
        assertEquals(moved.size, moved.toSet().size)

        // Imported file paths never enter recents.
        assertEquals(recents, mergeStickerRecent(recents, "/tmp/sticker.png"))
        assertTrue(mergeStickerRecent(emptyList(), "builtin:arrow").contains("builtin:arrow"))
    }

    @Test
    fun favouritesToggleOnlyKnownIds() {
        var favorites = emptySet<String>()
        val star = "builtin:star"
        favorites = toggleStickerFavorite(favorites, star)
        assertEquals(setOf(star), favorites)
        favorites = toggleStickerFavorite(favorites, star)
        assertTrue(favorites.isEmpty())
        assertEquals(emptySet<String>(), toggleStickerFavorite(emptySet(), "/tmp/a.png"))
    }

    @Test
    fun animatedStickerFlagRoundTripsThroughJson() {
        val project = Project(
            id = "p", name = "动图", createdAt = 1L, updatedAt = 2L,
            tracks = listOf(
                Track(
                    id = "s", kind = TrackKind.STICKER,
                    clips = listOf(
                        Clip(
                            id = "c", sourcePath = "", sourceDurationMs = 0L,
                            inMs = 0L, outMs = 3_000L, timelineStartMs = 0L,
                            stickerPath = "/tmp/s/assets/a.png",
                            stickerAnimated = true,
                        ),
                    ),
                ),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(project))!!
        val clip = decoded.tracks.single().clips.single()
        assertTrue(clip.stickerAnimated)
        // Old projects without the key load as static.
        val legacy = TimelineJson.encode(project).replace(",\"stickerAnimated\":true", "")
        assertTrue(!TimelineJson.decode(legacy)!!.tracks.single().clips.single().stickerAnimated)
    }

    @Test
    fun animatedContainerFrameCountsAreDetected() {
        // Minimal GIF89a: 1x1, no global colour table, N image blocks.
        fun gif(frames: Int): ByteArray {
            val header = "GIF89a".toByteArray(Charsets.US_ASCII)
            val screen = byteArrayOf(1, 0, 1, 0, 0.toByte(), 0, 0)
            val image = byteArrayOf(
                0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0.toByte(), 2, 1, 0, 0,
            )
            val trailer = byteArrayOf(0x3B)
            return header + screen + (1..frames).flatMap { image.toList() }.toByteArray() + trailer
        }
        assertEquals(1, StickerImportRules.frameCount(gif(1), "gif"))
        assertEquals(3, StickerImportRules.frameCount(gif(3), "gif"))
        assertEquals(0, StickerImportRules.frameCount(gif(3), "png"))

        // A RIFF/WebP container whose ANMF chunks each carry a zero-length
        // ANMF payload: only the 8-byte chunk headers are needed to count.
        fun webp(frames: Int): ByteArray {
            val out = ArrayList<Byte>()
            fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII).forEach { out += it }
            ascii("RIFF")
            repeat(4) { out += 0 } // RIFF size, unused by the parser
            ascii("WEBP")
            repeat(frames) {
                ascii("ANMF")
                repeat(4) { out += 0 } // chunk size 0
            }
            return out.toByteArray()
        }
        assertEquals(2, StickerImportRules.frameCount(webp(2), "webp"))
        assertEquals(0, StickerImportRules.frameCount(webp(2), "gif"))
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

    @Test
    fun stickerAnimationRoundTripsAndResolvesInRenderPlan() {
        val sticker = Clip(
            id = "s",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 2_000L,
            timelineStartMs = 0L,
            stickerAsset = "builtin:star",
            enterAnim = TextAnim.SLIDE_LEFT,
            exitAnim = TextAnim.FADE,
            loopAnim = TextAnim.NONE,
            animMs = 400,
            enterEasing = TextEasing.LINEAR,
            exitEasing = TextEasing.LINEAR,
        )
        val project = Project(
            id = "p", name = "贴纸动画", createdAt = 0L, updatedAt = 0L,
            width = 1080, height = 1920,
            tracks = listOf(
                Track(id = "st", kind = TrackKind.STICKER, clips = listOf(sticker)),
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(project))!!
            .tracks.single().clips.single()
        assertEquals(TextAnim.SLIDE_LEFT, decoded.enterAnim)
        assertEquals(TextAnim.FADE, decoded.exitAnim)
        assertEquals(400, decoded.animMs)

        val halfEnter = RenderPlanBuilder.from(project, atMs = 200L)
            .composeAt(200L).single()
        assertEquals(0.5f, halfEnter.textAnim!!.alpha, 1e-4f)
        assertEquals(0.5f, halfEnter.alpha, 1e-4f)
        // 25 % of 1080 = 270 px; SLIDE_LEFT at 50 % moves -28 px.
        assertEquals(270f, halfEnter.destRect.width, 1e-3f)
        assertEquals(540f - 28f, halfEnter.destRect.centerX, 1e-2f)

        val halfExit = RenderPlanBuilder.from(project, atMs = 1_800L)
            .composeAt(1_800L).single()
        assertEquals(0.5f, halfExit.textAnim!!.alpha, 1e-4f)
        assertEquals(0.5f, halfExit.alpha, 1e-4f)

        val wipe = sticker.copy(enterAnim = TextAnim.WIPE, animMs = 1_000)
        val wipeProject = project.copy(
            tracks = listOf(Track(id = "st", kind = TrackKind.STICKER, clips = listOf(wipe))),
        )
        val midWipe = RenderPlanBuilder.from(wipeProject, atMs = 500L)
            .composeAt(500L).single()
        assertEquals(0.5f, midWipe.textAnim!!.clipRight, 1e-4f)
        assertEquals(midWipe.destRect.centerX, midWipe.clip!!.right, 1e-3f)
    }
}
