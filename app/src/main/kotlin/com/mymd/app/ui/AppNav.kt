package com.mymd.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import coil.ImageLoader
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.VaultEntry

/** Editor to open for a vault entry; the result is sealed into a new entry. */
enum class VaultEditMode { TRIM, MOSAIC, PHOTO }

sealed interface Screen {
    data object Home : Screen
    data class Folder(val kind: MediaKind) : Screen
    data class PhotoViewer(val items: List<MediaItem>, val startIndex: Int) : Screen
    data class Player(
        val item: MediaItem,
        /** Resume offset for workbench cards (issue #45); 0 starts over. */
        val startPositionMs: Long = 0L,
    ) : Screen
    data class VaultPlayer(val entry: VaultEntry) : Screen
    data class VaultPhoto(val entry: VaultEntry) : Screen
    data class VaultMedia(val entries: List<VaultEntry>, val startIndex: Int) : Screen
    data object VaultTrash : Screen
    data class VaultEdit(val entry: VaultEntry, val mode: VaultEditMode) : Screen
    data class Trim(val item: MediaItem) : Screen
    data class Mosaic(val item: MediaItem) : Screen
    data class PhotoEditor(val item: MediaItem) : Screen
    data class ProjectEditor(val projectId: String) : Screen
    /** Local template library and slot-filling flow (issue #108). */
    data object Templates : Screen
    data object Vault : Screen
    data object Settings : Screen
    /** Cache accounting and explicit cleanup (issue #74). */
    data object Storage : Screen
    /** Full plaintext file manager: tabs, list/grid, move/rename/delete (#50). */
    data object FileManager : Screen
    /** Plaintext media recycle bin (issue #33). */
    data object MediaTrash : Screen
    data object About : Screen
    /** Hidden GPU-compositor test page (issue #8); no user-facing entry. */
    data object DebugRender : Screen
    /** Issue #76 spike: Kotlin vs native GL compositing, hidden like DebugRender. */
    data object DebugNativeCompare : Screen
}

/** Screens that live inside the vault and must keep its session alive. */
fun Screen.keepsVaultUnlocked(): Boolean = when (this) {
    is Screen.VaultPlayer, is Screen.VaultPhoto, is Screen.VaultMedia, Screen.VaultTrash,
    is Screen.VaultEdit,
    -> true
    else -> false
}

/**
 * Every screen that renders vault content, plus the vault's own create /
 * unlock page. `MainActivity` holds `FLAG_SECURE` while one of these is
 * visible (issue #44), so any new `Screen.Vault*` inherits it automatically.
 *
 * [Screen.ProjectEditor] is intentionally *not* included even when the
 * project references vault media: it is an ordinary timeline editor, and that
 * screen stays unsecured so screenshots keep working there.
 */
fun Screen.isVaultScreen(): Boolean = this is Screen.Vault || keepsVaultUnlocked()

/** Minimal hand-rolled back stack; no navigation library needed for this app. */
class AppState {
    var screen by mutableStateOf<Screen>(Screen.Home)
    val stack = ArrayDeque<Screen>()

    fun go(s: Screen) {
        if (screen == s) return
        if (!(screen == Screen.Home && s == Screen.Home)) stack.addLast(screen)
        screen = s
    }

    fun back() {
        val previous = stack.removeLastOrNull()
        screen = previous ?: Screen.Home
    }

    /** Breadcrumb root: drops the stack so Home is the only place left to go. */
    fun home() {
        stack.clear()
        screen = Screen.Home
    }
}

val LocalAppState = staticCompositionLocalOf<AppState> {
    error("AppState was not provided")
}

/** Coil loader with the video-frame decoder registered. */
val LocalMediaImageLoader = staticCompositionLocalOf<ImageLoader> {
    error("Coil ImageLoader was not provided")
}
