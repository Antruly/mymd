plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mymd.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mymd.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 15
        versionName = "0.4.3"

        buildConfigField("String", "REPO_OWNER", "\"Antruly\"")
        buildConfigField("String", "REPO_NAME", "\"mymd\"")
        buildConfigField("String", "REPO_URL", "\"https://github.com/Antruly/mymd\"")
        buildConfigField("String", "RELEASES_API", "\"https://api.github.com/repos/Antruly/mymd/releases/latest\"")
        buildConfigField("String", "RELEASES_PAGE", "\"https://github.com/Antruly/mymd/releases\"")

        // arm64 for phones, x86_64 for the local emulator. ffmpeg-kit ships both.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // Issue #76 spike only: throwaway native compositor prototype used by the
    // hidden DebugNativeCompare screen. Nothing in the preview/export path
    // links against it; delete this block and src/main/cpp to remove it.
    ndkVersion = "26.1.10909125"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The release keystore is git-ignored; CI builds without it and falls back to
    // the standard debug signing so unit tests and debug APKs still build.
    val mymdKeystore = file(System.getenv("MYMD_KEYSTORE") ?: "keystore/mymd-release.jks")

    signingConfigs {
        if (mymdKeystore.exists()) create("mymd") {
            // CI writes app/keystore/mymd-release.jks from a secret and passes the
            // passwords through env vars; local builds fall back to the checked-out
            // (git-ignored) keystore so every release keeps the same signature.
            storeFile = mymdKeystore
            storePassword = System.getenv("MYMD_STORE_PASSWORD") ?: "mymd-release"
            keyAlias = System.getenv("MYMD_KEY_ALIAS") ?: "mymd"
            keyPassword = System.getenv("MYMD_KEY_PASSWORD") ?: "mymd-release"
        }
    }

    buildTypes {
        debug {
            // Keep AGP's default debug signing when the release key is absent (CI).
            signingConfigs.findByName("mymd")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("mymd")?.let { signingConfig = it }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE",
            "META-INF/LICENSE.txt",
            "META-INF/NOTICE",
            "META-INF/NOTICE.txt",
        )
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Vault biometric unlock: BiometricPrompt + CryptoObject over the
    // Keystore-gated copy of the master key. The prompt host must be a
    // FragmentActivity.
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment:1.7.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Playback: ExoPlayer handles play/pause/seek/loop and reads through the
    // vault DataSource for encrypted files.
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // Thumbnails for video and photos.
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")

    // Trim / mosaic export. Maintained FFmpegKit drop-in (same com.arthenica.ffmpegkit API).
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json stub at unit-test runtime is not implemented; the
    // real artifact lets index tests encode/decode without an emulator.
    testImplementation("org.json:json:20240303")
}
