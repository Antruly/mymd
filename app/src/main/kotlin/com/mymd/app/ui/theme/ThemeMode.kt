package com.mymd.app.ui.theme

import android.content.Context

enum class ThemeMode { FOLLOW, LIGHT, DARK }

/** Persists the user's theme choice; the default is [ThemeMode.FOLLOW]. */
object ThemePrefs {
    private const val PREFS = "ui"
    private const val KEY = "theme_mode"

    fun read(context: Context): ThemeMode =
        when (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.FOLLOW
        }

    fun write(context: Context, mode: ThemeMode) {
        val value = when (mode) {
            ThemeMode.FOLLOW -> "follow"
            ThemeMode.LIGHT -> "light"
            ThemeMode.DARK -> "dark"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, value)
            .apply()
    }
}

/** Resolves the effective light/dark setting for [mode] and the current system setting. */
fun resolveTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.FOLLOW -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

val ThemeMode.label: String
    get() = when (this) {
        ThemeMode.FOLLOW -> "跟随系统"
        ThemeMode.LIGHT -> "亮色"
        ThemeMode.DARK -> "暗色"
    }
