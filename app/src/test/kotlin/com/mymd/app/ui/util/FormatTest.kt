package com.mymd.app.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    private val now = 1_700_000_000_000L

    @Test
    fun relativeMinutes() {
        assertEquals("刚刚", formatRelative(now - 30_000L, now))
        assertEquals("3 分钟前", formatRelative(now - 3 * 60_000L, now))
    }

    @Test
    fun relativeHoursAndDays() {
        assertEquals("1 小时前", formatRelative(now - 3_600_000L, now))
        assertEquals("昨天", formatRelative(now - 30 * 3_600_000L, now))
        assertEquals("3 天前", formatRelative(now - 3 * 86_400_000L, now))
    }

    @Test
    fun futureIsClampedToJustNow() {
        assertEquals("刚刚", formatRelative(now + 60_000L, now))
    }
}