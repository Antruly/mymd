package com.mymd.app.ui.editor

import android.content.Context

/**
 * Which backend draws the editor preview (issue #12a).
 *
 * 渲染测试 switches it so a regression can be bisected between the GL
 * compositor and the old ExoPlayer path. GL is the default.
 */
enum class PreviewBackend(val label: String) {
    GL("GL"),
    EXOPLAYER("ExoPlayer"),
}

/**
 * Persists the chosen preview backend in shared preferences, so the debug
 * switch survives leaving the editor (and process restarts).
 */
object PreviewBackendPrefs {

    private const val PREFS = "preview_prefs"
    private const val KEY = "preview_backend"

    fun read(context: Context): PreviewBackend {
        val name = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return runCatching { PreviewBackend.valueOf(name.orEmpty()) }
            .getOrDefault(PreviewBackend.GL)
    }

    fun write(context: Context, backend: PreviewBackend) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, backend.name)
            .apply()
    }
}
