package com.mymd.app.data

import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import java.util.Calendar
import java.util.Locale

/** Workbench ordering; the label is the Chinese menu copy (issue #45). */
enum class MediaSort(val label: String) {
    DATE_DESC("时间（新→旧）"),
    DATE_ASC("时间（旧→新）"),
    NAME("名称"),
    SIZE_DESC("大小"),
    DURATION_DESC("时长"),
}

/** Date buckets offered by the workbench filter chips. */
enum class MediaDateRange {
    ANY,
    TODAY,
    THIS_WEEK,
}

/** One workbench query: free text plus the chips. */
data class MediaFilter(
    val text: String = "",
    val kind: MediaKind? = null,
    val minDurationMs: Long = 0L,
    val dateRange: MediaDateRange = MediaDateRange.ANY,
) {
    val active: Boolean
        get() = text.isNotBlank() ||
            kind != null ||
            minDurationMs > 0L ||
            dateRange != MediaDateRange.ANY
}

/**
 * Pure search / filter / sort for the workbench (issue #45). No Android
 * imports so the rules run under `testDebugUnitTest`.
 *
 * Free text is split on whitespace and every token must match either the file
 * name (case-insensitive substring, so Chinese and emoji work as-is) or the
 * file date. Dates may be written `20261204` (whole day), `2026-12-04`,
 * `12-04` / `1204` (month + day, any year) or `2026/12/04`.
 */
object MediaSearch {

    /** Sentinel used by the "时长 > 1 分钟" chip. */
    const val ONE_MINUTE_MS = 60_000L

    fun filter(
        items: List<MediaItem>,
        filter: MediaFilter,
        sort: MediaSort,
        now: Long = System.currentTimeMillis(),
    ): List<MediaItem> {
        if (items.isEmpty()) return emptyList()
        val tokens = tokensOf(filter.text)
        val dayStart = startOfDay(now)
        val weekStart = startOfWeek(now)
        return items.asSequence()
            .filter { item ->
                filter.kind == null || item.kind == filter.kind
            }
            .filter { item ->
                filter.minDurationMs <= 0L || item.durationMs > filter.minDurationMs
            }
            .filter { item -> dateRangeMatches(item.addedAt, filter.dateRange, dayStart) }
            .filter { item -> tokens.all { token -> tokenMatches(item, token) } }
            .sortedWith(comparator(sort))
            .toList()
    }

    /** Single-item predicate, useful for tests and incremental lists. */
    fun matches(
        item: MediaItem,
        filter: MediaFilter,
        now: Long = System.currentTimeMillis(),
    ): Boolean = filter(listOf(item), filter, MediaSort.DATE_DESC, now).isNotEmpty()

    /** True when [token] hits the name or encodes the item's date. */
    fun tokenMatches(item: MediaItem, token: String): Boolean {
        if (token.isEmpty()) return true
        if (item.name.lowercase(Locale.ROOT).contains(token.lowercase(Locale.ROOT))) {
            return true
        }
        val digits = dateDigits(token) ?: return false
        val key = dateKey(item.addedAt)
        return when (digits.length) {
            8 -> key == digits
            4 -> {
                val month = digits.substring(0, 2).toIntOrNull() ?: return false
                month in 1..12 && key.endsWith(digits)
            }
            else -> false
        }
    }

    fun dateKey(epochMs: Long): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = epochMs }
        return String.format(
            Locale.ROOT,
            "%04d%02d%02d",
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
        )
    }

    private fun tokensOf(text: String): List<String> =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /**
     * `20261204` / `2026-12-04` → "20261204", `12-04` → "1204".
     * Anything with letters is not a date token.
     */
    private fun dateDigits(token: String): String? {
        var digits = StringBuilder()
        for (ch in token) {
            when {
                ch.isDigit() -> digits.append(ch)
                ch == '-' || ch == '/' || ch == '.' -> Unit
                else -> return null
            }
        }
        return when (digits.length) {
            4, 8 -> digits.toString()
            else -> null
        }
    }

    private fun dateRangeMatches(addedAt: Long, range: MediaDateRange, dayStart: Long): Boolean =
        when (range) {
            MediaDateRange.ANY -> true
            MediaDateRange.TODAY -> addedAt >= dayStart
            MediaDateRange.THIS_WEEK -> addedAt >= startOfWeek(dayStart)
        }

    private fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun startOfWeek(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = startOfDay(now)
        val offset = (get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        add(Calendar.DAY_OF_YEAR, -offset)
    }.timeInMillis

    private fun comparator(sort: MediaSort): Comparator<MediaItem> {
        val byName = compareBy<MediaItem> { it.name.lowercase(Locale.ROOT) }
        return when (sort) {
            MediaSort.DATE_DESC -> compareByDescending<MediaItem> { it.addedAt }.then(byName)
            MediaSort.DATE_ASC -> compareBy<MediaItem> { it.addedAt }.then(byName)
            MediaSort.NAME -> byName.thenByDescending { it.addedAt }
            MediaSort.SIZE_DESC -> compareByDescending<MediaItem> { it.sizeBytes }.then(byName)
            MediaSort.DURATION_DESC -> compareByDescending<MediaItem> { it.durationMs }.then(byName)
        }
    }
}
