package com.mymd.app.data

import android.content.Context
import android.content.SharedPreferences
import com.mymd.app.model.isBuiltinSticker
import com.mymd.app.model.mergeStickerRecent
import com.mymd.app.model.toggleStickerFavorite

/**
 * Persistent `最近使用` and `收藏` lists for the sticker library (issue #18).
 *
 * Only bundled ids are stored: an imported sticker belongs to one project's
 * `assets/`, so its absolute path must never become a global preference.
 * Recents are newest-first, deduplicated and capped by [mergeStickerRecent].
 */
class StickerPreferences(
    context: Context,
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE),
) {

    /** Most recently picked built-ins, newest first. */
    fun recents(): List<String> = prefs.getString(KEY_RECENTS, null)
        ?.split(',')
        ?.filter { isBuiltinSticker(it) }
        ?.distinct()
        .orEmpty()

    /** Starred built-ins; order follows the catalogue's pick order. */
    fun favorites(): Set<String> = prefs.getStringSet(KEY_FAVORITES, null)
        ?.filterTo(linkedSetOf()) { isBuiltinSticker(it) }
        .orEmpty()

    /** Records [id] as the newest recent and returns the resulting list. */
    fun recordRecent(id: String): List<String> {
        val next = mergeStickerRecent(recents(), id)
        prefs.edit().putString(KEY_RECENTS, next.joinToString(",")).apply()
        return next
    }

    /** Flips [id]'s star state and returns the new favourite set. */
    fun toggleFavorite(id: String): Set<String> {
        val next = toggleStickerFavorite(favorites(), id)
        prefs.edit().putStringSet(KEY_FAVORITES, next).apply()
        return next
    }

    companion object {
        const val PREF_NAME = "sticker_library"
        const val KEY_RECENTS = "recents"
        const val KEY_FAVORITES = "favorites"
    }
}
