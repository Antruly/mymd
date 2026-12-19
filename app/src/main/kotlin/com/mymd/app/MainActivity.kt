package com.mymd.app

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.mymd.app.data.AppDirs
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.VaultStore
import com.mymd.app.ui.AppState
import com.mymd.app.ui.AboutScreen
import com.mymd.app.ui.FolderScreen
import com.mymd.app.ui.FileManagerScreen
import com.mymd.app.ui.HomeScreen
import com.mymd.app.ui.LocalAppState
import com.mymd.app.ui.LocalMediaImageLoader
import com.mymd.app.ui.MediaTrashScreen
import com.mymd.app.ui.MosaicScreen
import com.mymd.app.ui.PhotoEditorScreen
import com.mymd.app.ui.PhotoViewer
import com.mymd.app.ui.PlayerScreen
import com.mymd.app.ui.Screen
import com.mymd.app.ui.SettingsScreen
import com.mymd.app.ui.StorageScreen
import com.mymd.app.ui.TemplateScreen
import com.mymd.app.ui.TrimScreen
import com.mymd.app.ui.VaultEditScreen
import com.mymd.app.ui.VaultMediaScreen
import com.mymd.app.ui.VaultPhotoScreen
import com.mymd.app.ui.VaultPlayerScreen
import com.mymd.app.ui.VaultTrashScreen
import com.mymd.app.ui.VaultScreen
import com.mymd.app.ui.isVaultScreen
import com.mymd.app.ui.theme.MyMDTheme
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.ThemeMode
import com.mymd.app.ui.theme.ThemePrefs
import com.mymd.app.ui.theme.resolveTheme

/**
 * `FragmentActivity` (not `ComponentActivity`) so the vault can host
 * `androidx.biometric.BiometricPrompt`, whose constructors require one.
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDirs.init(applicationContext)

        val storedMode = ThemePrefs.read(this)
        val systemDark = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialDark = resolveTheme(storedMode, systemDark)
        Palette.dark = initialDark
        applySystemBars(initialDark)
        setContent {
            val context = LocalContext.current.applicationContext
            var themeMode by remember { mutableStateOf(storedMode) }
            val dark = resolveTheme(themeMode, isSystemInDarkTheme())
            Palette.dark = dark
            LaunchedEffect(dark) { applySystemBars(dark) }

            MyMDTheme(dark = dark) {
                val repository = remember { MediaRepository(context) }
                val vaultStore = remember { VaultStore(context) }
                val state = remember { AppState() }
                val imageLoader = remember {
                    ImageLoader.Builder(context)
                        .components { add(VideoFrameDecoder.Factory()) }
                        .build()
                }

                // Issue #44: boot the vault from screenshots and from the
                // recents thumbnail. The flag lives on the activity window and
                // follows exactly the screens in Screen.isVaultScreen(), so a
                // new vault screen is covered without touching this file.
                // Non-vault screens clear it again; the project editor is
                // deliberately left unsecured (see isVaultScreen).
                val vaultActive = state.screen.isVaultScreen()
                LaunchedEffect(vaultActive) {
                    if (vaultActive) {
                        this@MainActivity.window.addFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                        )
                    } else {
                        this@MainActivity.window.clearFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                        )
                    }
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
                            is Screen.Player -> PlayerScreen(screen.item, screen.startPositionMs)
                            is Screen.VaultPlayer -> VaultPlayerScreen(screen.entry, vaultStore)
                            is Screen.VaultPhoto -> VaultPhotoScreen(screen.entry, vaultStore)
                            is Screen.VaultMedia ->
                                VaultMediaScreen(screen.entries, screen.startIndex, vaultStore)
                            Screen.VaultTrash -> VaultTrashScreen(vaultStore)
                            is Screen.VaultEdit ->
                                VaultEditScreen(screen, vaultStore, repository)
                            is Screen.Trim -> TrimScreen(screen.item, repository)
                            is Screen.Mosaic -> MosaicScreen(screen.item, repository)
                            is Screen.PhotoEditor -> PhotoEditorScreen(screen.item, repository)
                            is Screen.ProjectEditor ->
                                com.mymd.app.ui.editor.TimelineScreen(
                                    screen.projectId,
                                    repository,
                                    vaultStore,
                                )
                            Screen.Templates -> TemplateScreen(repository)
                            Screen.Vault -> VaultScreen(vaultStore, repository)
                            Screen.Settings -> SettingsScreen(
                                repository = repository,
                                store = vaultStore,
                                themeMode = themeMode,
                                onThemeChange = { themeMode = it },
                            )
                            Screen.FileManager -> FileManagerScreen(repository)
                            Screen.Storage -> StorageScreen()
                            Screen.MediaTrash -> MediaTrashScreen(repository)
                            Screen.About -> AboutScreen()
                            Screen.DebugRender -> com.mymd.app.ui.DebugRenderScreen()
                            Screen.DebugNativeCompare ->
                                com.mymd.app.ui.DebugNativeCompareScreen()
                        }
                    }
                }
            }
        }
    }

    /** Status/navigation bar icons follow the resolved theme instead of the OS mode. */
    private fun applySystemBars(dark: Boolean) {
        enableEdgeToEdge(
            statusBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
        )
    }
}
