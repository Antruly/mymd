package com.mymd.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.VaultEntry
import com.mymd.app.ui.theme.Palette

sealed interface Screen {
    data object Home : Screen
    data class Folder(val kind: MediaKind) : Screen
    data class PhotoViewer(val items: List<MediaItem>, val startIndex: Int) : Screen
    data class Player(val item: MediaItem) : Screen
    data class VaultPlayer(val entry: VaultEntry) : Screen
    data class Trim(val item: MediaItem) : Screen
    data class Mosaic(val item: MediaItem) : Screen
    data object Vault : Screen
    data object Settings : Screen
}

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

/** Placeholder for pages that are not built yet; keeps the top bar + back arrow. */
@Composable
fun ScreenStub(title: String) {
    val state = LocalAppState.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { state.back() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Palette.Ink,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Filled.Construction,
                    contentDescription = null,
                    tint = Palette.Line,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "功能即将上线",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
            }
        }
    }
}
