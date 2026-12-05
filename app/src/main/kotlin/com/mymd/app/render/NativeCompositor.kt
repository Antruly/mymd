package com.mymd.app.render

import android.graphics.Bitmap

/**
 * JNI binding for the issue #76 prototype only (`app/src/main/cpp/`).
 *
 * Nothing in the shipping preview or export path uses this: the spike's debug
 * screen renders a [RenderPlan] twice, once through [GlCompositor] and once
 * through [nativeRenderFrame], to measure what a native compositor would cost
 * versus the Kotlin one.
 *
 * All calls must be serialised on one thread; the native side rebinds its EGL
 * context per call, so it tolerates different callers but not concurrency.
 */
object NativeCompositor {

    init {
        System.loadLibrary("nativecompositor")
    }

    /** Creates the ES3 context and the offscreen FBO. */
    external fun nativeInit(width: Int, height: Int): Boolean

    /** Uploads an RGBA_8888 bitmap, returns a GL texture name or -1. */
    external fun nativeUploadBitmap(bitmap: Bitmap): Int

    /**
     * Draws [textures].length quads into the FBO and calls `glFinish`.
     * [ops] is 16 floats per quad, see [encodeOp]; [textures] holds one GL
     * texture name per quad, in draw order.
     */
    external fun nativeRenderFrame(
        width: Int,
        height: Int,
        ops: FloatArray,
        textures: IntArray,
    ): Boolean

    /** Reads the FBO as row-major ARGB ints, top row first. */
    external fun nativeReadPixels(): IntArray?

    /** An empty JNI call, to measure the boundary cost alone. */
    external fun nativeEmpty(): Int

    /** Frees the GL objects and the EGL context. */
    external fun nativeRelease()
}
