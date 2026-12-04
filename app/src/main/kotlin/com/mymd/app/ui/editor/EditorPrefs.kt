package com.mymd.app.ui.editor

import android.content.Context

/**
 * UI-only editor preferences that apply to every project (issue #23b):
 * the `大触控模式` switch used by the timeline strip.
 */
object EditorPrefs {

    private const val PREFS = "editor_prefs"
    private const val LARGE_TOUCH = "large_touch"

    fun largeTouch(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(LARGE_TOUCH, false)

    fun setLargeTouch(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(LARGE_TOUCH, enabled)
            .apply()
    }
}
