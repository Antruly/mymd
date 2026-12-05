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

    /** Timeline exports (SPEC §13); the GL pipeline writes here. */
    val exports: File get() = File(root(), "media/导出")

    /** Parent of the typed media dirs; origin folders are relative to this. */
    val mediaRoot: File get() = File(root(), "media")

    /**
     * Folder of [file] relative to [mediaRoot] (`""` = the media root), or
     * null when the file does not live inside it (e.g. a SAF-import scratch).
     */
    fun originDirOf(file: File): String? {
        val root = mediaRoot.absoluteFile.toPath().normalize()
        val parent = file.absoluteFile.parentFile?.toPath()?.normalize() ?: return null
        if (!parent.startsWith(root)) return null
        return root.relativize(parent).toString().replace(File.separatorChar, '/')
    }
    val vault: File get() = File(root(), "vault")
    val work: File get() = File(root(), "work")

    /** Last playback positions for the workbench cards (issue #45). */
    val progressFile: File get() = File(root(), "progress.json")

    fun ensure() {
        for (dir in listOf(videos, photos, audio, vault, work)) {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("could not create directory: $dir")
            }
        }
    }
}
