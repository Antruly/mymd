package com.mymd.app.data

import android.content.Context

/** Workbench-only preferences (issue #45); currently the sort order. */
class WorkbenchPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sort(): MediaSort {
        val name = prefs.getString(KEY_SORT, null) ?: return MediaSort.DATE_DESC
        return runCatching { MediaSort.valueOf(name) }.getOrDefault(MediaSort.DATE_DESC)
    }

    fun setSort(sort: MediaSort) {
        prefs.edit().putString(KEY_SORT, sort.name).apply()
    }

    private companion object {
        const val PREFS = "workbench_prefs"
        const val KEY_SORT = "sort"
    }
}
