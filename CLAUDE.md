# MyMD — agent notes

Android app, Kotlin + Compose, single `:app` module. Read `docs/SPEC.md` before writing code; it is the source of truth for the crypto layout, ffmpeg command shapes, palette and acceptance tests.

## Build / test (always use these exact env vars, no sudo)

```bash
export JAVA_HOME=$HOME/.local/jdk
export ANDROID_HOME=$HOME/.local/android-sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # JVM tests (crypto, command builder)
```

Gradle 8.7 + AGP 8.5.2 + Kotlin 1.9.24 + compose compiler 1.5.14 are fixed; do not bump toolchain versions.
Repositories are mirrored through Aliyun in `settings.gradle.kts`; keep them.

Emulator (already running, booted, x86_64 API 34):

```bash
adb devices                      # emulator-5554
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.mymd.app/.MainActivity
adb exec-out screencap -p > /tmp/shot.png
```

## Layout

```
app/src/main/kotlin/com/mymd/app/
  MainActivity.kt            single activity, NavHost + theme
  ui/theme/Theme.kt          colors + shapes from SPEC §6
  ui/HomeScreen.kt           file-manager overview: videos/photos/audio rows
  ui/FolderScreen.kt         list/grid of one media kind, per-item menu
  ui/PhotoViewer.kt          full-screen photo pager
  ui/PlayerScreen.kt         ExoPlayer (video + audio), loop modes, extract menu
  ui/TrimScreen.kt           trim range UI + export
  ui/MosaicScreen.kt         draggable mosaic rect + export
  ui/VaultScreen.kt          hidden-entry vault: unlock (key+password), encrypted grid
  crypto/LocalKeyVault.kt    AndroidKeystore wrap/unwrap of the master key
  ui/SettingsScreen.kt       paths, key state, key export/import
  data/MediaRepository.kt    scan media dirs, copy from SAF URIs, delete
  data/VaultStore.kt         index.json, blob files, encrypt / list / delete
  crypto/VaultCrypto.kt      HKDF, key text, blob seal/open, chunk reader (pure JVM)
  crypto/VaultReader.kt      RandomAccessFile + chunk cache, read(position, ...)
  media/VaultDataSource.kt   media3 DataSource over VaultReader (seekable)
  edit/EditPlan.kt           pure functions: buildTrimCommand / buildMosaicCommand
  edit/FfmpegEditor.kt       FFmpegKit execution, progress, cancel, error summary
  model/Models.kt            MediaItem, VaultEntry, EditProgress
```

## Rules

- Keep crypto + EditPlan free of Android imports so they run in `testDebugUnitTest`.
- `VaultCrypto` is the only place that touches master keys; never log key/password bytes.
- No plaintext of a vault entry ever hits disk except the app's own `work/` export temp, which is deleted after success/failure.
- UI: dark theme only, colors from SPEC §6, Chinese copy, no purple Material defaults, no placeholder TODOs in shipped screens.
- Every step must compile: run `assembleDebug` before committing. Conventional commit messages, `git config user.name zhuweiye`, `user.email 61441059+Antruly@users.noreply.github.com` (already set in this repo).
- Do not edit `scripts/make_icon.py`, `app/src/main/res/mipmap-*`, `docs/icon-1024.png`, `app/keystore/**`, `app/build.gradle.kts` signing block.
