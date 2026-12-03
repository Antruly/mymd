package com.mymd.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.ui.AppState
import com.mymd.app.ui.FolderScreen
import com.mymd.app.ui.HomeScreen
import com.mymd.app.ui.LocalAppState
import com.mymd.app.ui.LocalMediaImageLoader
import com.mymd.app.ui.PhotoViewer
import com.mymd.app.ui.PlayerScreen
import com.mymd.app.ui.VaultPlayerScreen
import com.mymd.app.ui.Screen
import com.mymd.app.ui.TrimScreen
import com.mymd.app.ui.MosaicScreen
import com.mymd.app.ui.SettingsScreen
import com.mymd.app.ui.VaultScreen
import com.mymd.app.ui.theme.MyMDTheme
import com.mymd.app.ui.theme.Palette
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDirs.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            MyMDTheme {
                val context = LocalContext.current.applicationContext
                val repository = remember { MediaRepository(context) }
                val vaultStore = remember { VaultStore(context) }
                val state = remember { AppState() }
                val imageLoader = remember {
                    ImageLoader.Builder(context)
                        .components { add(VideoFrameDecoder.Factory()) }
                        .build()
                }

                BackHandler { state.back() }

                CompositionLocalProvider(
                    LocalAppState provides state,
                    LocalMediaImageLoader provides imageLoader,
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .fillMaxSize()
                            .background(Palette.Canvas),
                    ) {
                        when (val screen = state.screen) {
                            Screen.Home -> HomeScreen(repository, vaultStore)
                            is Screen.Folder -> FolderScreen(repository, screen.kind)
                            is Screen.PhotoViewer -> PhotoViewer(screen.items, screen.startIndex)
                            is Screen.Player -> PlayerScreen(screen.item)
                            is Screen.VaultPlayer -> VaultPlayerScreen(screen.entry, vaultStore)
                            is Screen.Trim -> TrimScreen(screen.item, repository)
                            is Screen.Mosaic -> MosaicScreen(screen.item, repository)
                            Screen.Vault -> VaultScreen(vaultStore, repository)
                            Screen.Settings -> SettingsScreen(vaultStore)
                        }
                    }
                }
            }
        }
    }
}
