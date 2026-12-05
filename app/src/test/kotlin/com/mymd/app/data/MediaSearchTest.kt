package com.mymd.app.data

import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

/**
 * Workbench search, filter and sort rules (issue #45): Chinese substrings,
 * emoji, mixed case and the two date formats.
 */
class MediaSearchTest {

    private fun item(
        name: String,
        addedAt: Long = DAY,
        sizeBytes: Long = 1_000L,
        durationMs: Long = 0L,
        kind: MediaKind = MediaKind.VIDEO,
    ) = MediaItem(
        file = File("/tmp/$name"),
        name = name,
        sizeBytes = sizeBytes,
        durationMs = durationMs,
        isVideo = kind == MediaKind.VIDEO,
        addedAt = addedAt,
        kind = kind,
    )

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    private fun names(items: List<MediaItem>) = items.map { it.name }

    @Test
    fun chineseSubstringMatchesName() {
        val items = listOf(item("假期旅行.mp4"), item("会议记录.m4a"), item("holiday.mp4"))
        val hits = MediaSearch.filter(items, MediaFilter(text = "假期"), MediaSort.DATE_DESC)
        assertEquals(listOf("假期旅行.mp4"), names(hits))
    }

    @Test
    fun emojiAndMixedCaseMatch() {
        val items = listOf(item("Vlog 🏖️ 夏日.MP4"), item("other.mp4"))
        assertEquals(
            listOf("Vlog 🏖️ 夏日.MP4"),
            names(MediaSearch.filter(items, MediaFilter(text = "🏖️"), MediaSort.DATE_DESC)),
        )
        assertEquals(
            listOf("Vlog 🏖️ 夏日.MP4"),
            names(MediaSearch.filter(items, MediaFilter(text = "vLOG"), MediaSort.DATE_DESC)),
        )
    }

    @Test
    fun fullDateMatchesTheDay() {
        val day = at(2026, 12, 4)
        val other = at(2026, 12, 5)
        val items = listOf(item("a.mp4", addedAt = day), item("b.mp4", addedAt = other))
        assertEquals(
            listOf("a.mp4"),
            names(MediaSearch.filter(items, MediaFilter(text = "20261204"), MediaSort.DATE_DESC)),
        )
        assertEquals(
            listOf("a.mp4"),
            names(MediaSearch.filter(items, MediaFilter(text = "2026-12-04"), MediaSort.DATE_DESC)),
        )
    }

    @Test
    fun monthDayMatchesAnyYear() {
        val items = listOf(
            item("in.mp4", addedAt = at(2025, 12, 4)),
            item("out.mp4", addedAt = at(2025, 4, 12)),
        )
        assertEquals(
            listOf("in.mp4"),
            names(MediaSearch.filter(items, MediaFilter(text = "12-04"), MediaSort.DATE_DESC)),
        )
        assertEquals(
            listOf("in.mp4"),
            names(MediaSearch.filter(items, MediaFilter(text = "1204"), MediaSort.DATE_DESC)),
        )
    }

    @Test
    fun everyWhitespaceTokenMustMatch() {
        val items = listOf(item("假期 vlog.mp4"), item("假期 photo.jpg"))
        assertEquals(
            listOf("假期 vlog.mp4"),
            names(MediaSearch.filter(items, MediaFilter(text = "假期 vlog"), MediaSort.DATE_DESC)),
        )
    }

    @Test
    fun kindAndDurationChipsFilter() {
        val items = listOf(
            item("short.mp4", durationMs = 30_000L),
            item("long.mp4", durationMs = 61_000L),
            item("photo.jpg", kind = MediaKind.PHOTO),
        )
        val long = MediaSearch.filter(
            items,
            MediaFilter(kind = MediaKind.VIDEO, minDurationMs = MediaSearch.ONE_MINUTE_MS),
            MediaSort.DATE_DESC,
        )
        assertEquals(listOf("long.mp4"), names(long))
    }

    @Test
    fun todayAndThisWeekRanges() {
        val now = at(2026, 12, 4, hour = 15)
        val today = at(2026, 12, 4, hour = 9)
        val thisWeek = at(2026, 12, 1, hour = 9)
        val lastWeek = at(2026, 11, 20, hour = 9)
        val items = listOf(
            item("today.mp4", addedAt = today),
            item("week.mp4", addedAt = thisWeek),
            item("old.mp4", addedAt = lastWeek),
        )
        assertEquals(
            listOf("today.mp4"),
            names(
                MediaSearch.filter(
                    items,
                    MediaFilter(dateRange = MediaDateRange.TODAY),
                    MediaSort.DATE_DESC,
                    now = now,
                ),
            ),
        )
        assertTrue(
            "this week includes today and earlier this week",
            names(
                MediaSearch.filter(
                    items,
                    MediaFilter(dateRange = MediaDateRange.THIS_WEEK),
                    MediaSort.DATE_DESC,
                    now = now,
                ),
            ).containsAll(listOf("today.mp4", "week.mp4")),
        )
        assertFalse(
            names(
                MediaSearch.filter(
                    items,
                    MediaFilter(dateRange = MediaDateRange.THIS_WEEK),
                    MediaSort.DATE_DESC,
                    now = now,
                ),
            ).contains("old.mp4"),
        )
    }

    @Test
    fun sortsByDateNameSizeAndDuration() {
        val older = item("zeta.mp4", addedAt = at(2025, 1, 1), sizeBytes = 50L, durationMs = 90_000L)
        val newer = item("alpha.mp4", addedAt = at(2026, 1, 1), sizeBytes = 900L, durationMs = 10_000L)
        val items = listOf(older, newer)

        assertEquals(listOf("alpha.mp4", "zeta.mp4"), names(MediaSearch.filter(items, MediaFilter(), MediaSort.DATE_DESC)))
        assertEquals(listOf("zeta.mp4", "alpha.mp4"), names(MediaSearch.filter(items, MediaFilter(), MediaSort.DATE_ASC)))
        assertEquals(listOf("alpha.mp4", "zeta.mp4"), names(MediaSearch.filter(items, MediaFilter(), MediaSort.NAME)))
        assertEquals(listOf("alpha.mp4", "zeta.mp4"), names(MediaSearch.filter(items, MediaFilter(), MediaSort.SIZE_DESC)))
        assertEquals(listOf("zeta.mp4", "alpha.mp4"), names(MediaSearch.filter(items, MediaFilter(), MediaSort.DURATION_DESC)))
    }

    @Test
    fun emptyQueryKeepsEverything() {
        val items = listOf(item("a.mp4"), item("b.mp4"))
        assertEquals(2, MediaSearch.filter(items, MediaFilter(), MediaSort.DATE_DESC).size)
    }

    @Test
    fun blankTextIsNotAnActiveFilter() {
        assertFalse(MediaFilter(text = "  ").active)
        assertTrue(MediaFilter(text = "x").active)
        assertTrue(MediaFilter(kind = MediaKind.PHOTO).active)
        assertTrue(MediaFilter(minDurationMs = 1L).active)
        assertTrue(MediaFilter(dateRange = MediaDateRange.TODAY).active)
    }

    private companion object {
        val DAY = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 12, 0, 0)
        }.timeInMillis
    }
}
