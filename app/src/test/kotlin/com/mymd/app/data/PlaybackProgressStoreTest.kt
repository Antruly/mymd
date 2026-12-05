package com.mymd.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** `progress.json` LRU rules for workbench resume (issue #45). */
class PlaybackProgressStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store(capacity: Int = PlaybackProgressStore.DEFAULT_CAPACITY) =
        PlaybackProgressStore(File(temp.root, "progress.json"), capacity, clock = { 1_000L })

    @Test
    fun saveAndReadBack() {
        val store = store()
        store.save("/media/a.mp4", positionMs = 12_000L, durationMs = 60_000L)
        val entry = store.progress("/media/a.mp4")
        assertEquals(12_000L, entry?.positionMs)
        assertEquals(60_000L, entry?.durationMs)
        assertEquals(12_000L, store.resumePosition("/media/a.mp4", 0L))
    }

    @Test
    fun entriesBeyondCapacityEvictTheOldest() {
        val store = store(capacity = 3)
        store.save("/a", 5_000L, 60_000L)
        store.save("/b", 5_000L, 60_000L)
        store.save("/c", 5_000L, 60_000L)
        store.save("/d", 5_000L, 60_000L)
        assertNull(store.progress("/a"))
        assertEquals(5_000L, store.progress("/b")?.positionMs)
        assertEquals(5_000L, store.progress("/d")?.positionMs)
    }

    @Test
    fun savingAgainRefreshesLruOrder() {
        val store = store(capacity = 2)
        store.save("/a", 5_000L, 60_000L)
        store.save("/b", 5_000L, 60_000L)
        store.save("/a", 6_000L, 60_000L)
        store.save("/c", 5_000L, 60_000L)
        assertEquals(6_000L, store.progress("/a")?.positionMs)
        assertNull(store.progress("/b"))
    }

    @Test
    fun defaultCapacityIsTwoHundred() {
        val store = store()
        for (index in 0 until 250) {
            store.save("/item-$index", 5_000L, 60_000L)
        }
        val all = store.all()
        assertEquals(200, all.size)
        assertNull(all["/item-0"])
        assertEquals(5_000L, all["/item-249"]?.positionMs)
    }

    @Test
    fun nearStartOrEndDoesNotResume() {
        val store = store()
        store.save("/start", 1_000L, 60_000L)
        assertNull(store.progress("/start"))
        store.save("/end", 58_000L, 60_000L)
        assertNull(store.progress("/end"))
        assertFalse(store.progress("/end")?.resumable() == true)
    }

    @Test
    fun stateSurvivesReload() {
        val file = File(temp.root, "progress.json")
        PlaybackProgressStore(file).save("/kept", 12_000L, 60_000L)
        val reopened = PlaybackProgressStore(file)
        assertEquals(12_000L, reopened.progress("/kept")?.positionMs)
        assertEquals(1, JSONObject(file.readText()).getJSONArray("entries").length())
    }

    @Test
    fun renameCarriesTheEntry() {
        val store = store()
        store.save("/old.mp4", 12_000L, 60_000L)
        store.rename("/old.mp4", "/new.mp4")
        assertNull(store.progress("/old.mp4"))
        assertEquals(12_000L, store.progress("/new.mp4")?.positionMs)
    }

    @Test
    fun fractionUsesEntryOrItemDuration() {
        val entry = PlaybackProgress("/a", 15_000L, 60_000L, 0L)
        assertEquals(0.25f, entry.fraction(), 0.0001f)
        // An entry without a duration falls back to the item's own hint.
        val unknown = PlaybackProgress("/a", 15_000L, 0L, 0L)
        assertEquals(0.5f, unknown.fraction(itemDurationMs = 30_000L), 0.0001f)
        assertEquals(0f, PlaybackProgress("/a", 0L, 0L, 0L).fraction(), 0.0001f)
    }

    @Test
    fun clearRemovesTheEntry() {
        val store = store()
        store.save("/a", 12_000L, 60_000L)
        store.clear("/a")
        assertNull(store.progress("/a"))
        assertTrue(store.all().isEmpty())
    }
}
