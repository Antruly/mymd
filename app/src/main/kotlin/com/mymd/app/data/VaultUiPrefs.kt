package com.mymd.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * UI-only preferences about the vault: by default the settings page shows a
 * "保险箱" row; the user can hide that entry from inside the vault, after which
 * the only way in is the 7-tap / pull-down gesture on the version row.
 */
class VaultUiPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vault_ui", Context.MODE_PRIVATE)
    private val _hidden = MutableStateFlow(prefs.getBoolean(KEY_HIDDEN, false))
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    val isHidden: Boolean get() = _hidden.value

    fun setHidden(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_HIDDEN, hidden).commit()
        _hidden.value = hidden
    }

    private companion object {
        const val KEY_HIDDEN = "hidden_entry"
    }
}
