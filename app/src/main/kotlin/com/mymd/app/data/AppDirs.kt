package com.mymd.app.data

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * App-private directories, all under `getExternalFilesDir(null)` (no storage
 * permission needed). Fall back to the internal files dir when external media
 * is unavailable, e.g. while the volume is being checked.
 *
 * Call [init] once from the Application/Activity before touching the dirs.
 */
object AppDirs {

    @Volatile
    private var rootDir: File? = null

    @Synchronized
    fun init(context: Context) {
        if (rootDir != null) return
        val appContext = context.applicationContext ?: context
        rootDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
    }

    private fun root(): File =
        rootDir ?: throw IllegalStateException("AppDirs.init(context) must be called first")

    val videos: File get() = File(root(), "media/videos")
    val photos: File get() = File(root(), "media/photos")
    val audio: File get() = File(root(), "media/audio")
    val vault: File get() = File(root(), "vault")
    val work: File get() = File(root(), "work")

    fun ensure() {
        for (dir in listOf(videos, photos, audio, vault, work)) {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("could not create directory: $dir")
            }
        }
    }
}
