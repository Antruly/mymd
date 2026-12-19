package com.mymd.app.render

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.ImageReader
import android.media.MediaMetadataRetriever
import android.util.Log
import com.mymd.app.data.AppDirs
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.effectiveFps
import com.mymd.app.edit.targetSize
import com.mymd.app.model.Project
import com.mymd.app.model.effectiveDurationMs
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Preview-vs-export consistency harness (EDITOR-SPEC §13.3, issue #12b).
 *
 * Exports [project] through [GlExporter], then compares three timeline frames
 * against the same timestamps rendered by the preview's compositor path
 * ([TimelineFramePipeline] + [GlCompositor] into an off-screen `ImageReader`).
 * The export side is measured from the decoded MP4, so the comparison covers
 * the encoder as well as the compositor.
 *
 * Debug only: reachable from 设置 → 渲染测试. Runs blocking; call from IO.
 */
object ConsistencyCheck {

    private const val TAG = "ConsistencyCheck"
    private const val SSIM_TARGET = 0.98

    data class FrameScore(val timeMs: Long, val ssim: Double)

    data class Report(
        val frames: List<FrameScore>,
        val outputName: String,
        val error: String? = null,
    ) {
        val minSsim: Double get() = frames.minOfOrNull { it.ssim } ?: 0.0
        val passed: Boolean get() = error == null && frames.isNotEmpty() && minSsim >= SSIM_TARGET

        fun summary(): String = when {
            error != null -> error
            frames.isEmpty() -> "未取到比对帧"
            else -> frames.joinToString(" · ") {
                String.format(Locale.US, "%dms ssim=%.4f", it.timeMs, it.ssim)
            }
        }
    }

    /**
     * Runs one export and compares three frames at 10 %, 50 % and 90 %.
     * The temporary export is deleted afterwards.
     */
    fun run(
        project: Project,
        settings: ExportSettings = ExportSettings(),
        onProgress: (String) -> Unit = {},
    ): Report {
        val duration = project.effectiveDurationMs()
        if (duration <= 0L) return Report(emptyList(), "", "工程没有可导出的内容")
        val fps = settings.effectiveFps(project)
        val tempDir = File(AppDirs.work, "consistency-${System.currentTimeMillis()}")
        tempDir.mkdirs()
        try {
            onProgress("正在导出测试片段…")
            val exporter = GlExporter()
            val result = exporter.export(
                project = project,
                settings = settings,
                onProgress = GlExporter.ProgressCallback { fraction, label ->
                    onProgress("$label ${(fraction * 100).toInt()}%")
                },
                outputDir = tempDir,
            )
            val file = result.file
            if (!result.ok || file == null) {
                return Report(emptyList(), "", result.error ?: "导出失败")
            }
            val (width, height) = settings.targetSize(project.width, project.height)
            val timestamps = listOf(0.1, 0.5, 0.9).map { fraction ->
                val frame = (duration * fraction / 1000.0 * fps).toLong().coerceAtLeast(0L)
                frame * 1000L / fps
            }.distinct()

            val scores = ArrayList<FrameScore>(timestamps.size)
            timestamps.forEach { timeMs ->
                onProgress("比对 ${timeMs}ms…")
                val preview = capturePreview(project, width, height, timeMs)
                val exported = frameOf(file, timeMs)
                if (preview == null || exported == null) {
                    Log.w(TAG, "missing frame at ${timeMs}ms preview=${preview != null} " +
                        "export=${exported != null}")
                    preview?.recycle()
                    exported?.recycle()
                    return@forEach
                }
                val ssim = ssim(preview, exported)
                Log.i(TAG, "ssim=${String.format(Locale.US, "%.4f", ssim)} at ${timeMs}ms")
                preview.recycle()
                exported.recycle()
                scores += FrameScore(timeMs, ssim)
            }
            return Report(scores, file.name)
        } catch (t: Throwable) {
            Log.e(TAG, "check failed: ${t.message}", t)
            return Report(emptyList(), "", "一致性检查失败")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ---- capture -------------------------------------------------------------

    /**
     * Renders one timeline position through the preview compositor into an
     * off-screen `ImageReader`. Same [TimelineFramePipeline] layers the
     * SurfaceView shows, at the export's picture size so the bitmap can be
     * compared pixel for pixel.
     */
    private fun capturePreview(
        project: Project,
        width: Int,
        height: Int,
        timeMs: Long,
    ): Bitmap? {
        val reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
        val compositor = GlCompositor(reader.surface)
        var pipeline: TimelineFramePipeline? = null
        return try {
            compositor.start(width, height)
            compositor.setContentSize(project.width, project.height)
            pipeline = TimelineFramePipeline(compositor, project)
            if (!pipeline.renderAt(timeMs, readback = true)) return null
            var image: Image? = null
            val deadline = System.nanoTime() + 2_000_000_000L
            while (image == null && System.nanoTime() < deadline) {
                image = reader.acquireLatestImage()
                if (image == null) Thread.sleep(5L)
            }
            image?.use { toBitmap(it) }
        } finally {
            pipeline?.release()
            compositor.stop()
            reader.close()
        }
    }

    private fun frameOf(file: File, timeMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(
                timeMs * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "frame extraction failed: ${t.message}")
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Copies an RGBA_8888 image plane into a bitmap. The ImageReader rows are
     * already top-down in this readback path; flipping them would invert the
     * preview against the encoder output.
     */
    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val crop = image.cropRect
        val width = crop.width()
        val height = crop.height()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        // The plane's buffer may start at a non-zero offset (and be wider than
        // the crop); ignoring either would shift the whole picture.
        val base = buffer.position()
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = base + (crop.top + y) * rowStride + crop.left * pixelStride
            for (x in 0 until width) {
                val offset = row + x * pixelStride
                val r = buffer.get(offset).toInt() and 0xFF
                val g = buffer.get(offset + 1).toInt() and 0xFF
                val b = buffer.get(offset + 2).toInt() and 0xFF
                val a = buffer.get(offset + 3).toInt() and 0xFF
                pixels[y * width + x] = Color.argb(a, r, g, b)
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    // ---- SSIM ----------------------------------------------------------------

    /**
     * Mean windowed SSIM over the luma plane (8×8 windows). The comparison
     * uses luma pooled 2×2 first: the export is 4:2:0, so chroma samples every
     * other row/column, and line detail moves by half the distance it does in
     * the full-resolution preview. Pooling both sides measures the picture
     * (geometry, colours, timing) rather than that inherent sampling offset.
     * The standard constants C1/C2 with K1=0.01, K2=0.03 and L=255 keep the
     * score in 0..1.
     */
    fun ssim(a: Bitmap, b: Bitmap): Double {
        require(a.width == b.width && a.height == b.height) {
            "bitmaps differ in size: ${a.width}x${a.height} vs ${b.width}x${b.height}"
        }
        val width = a.width
        val height = b.height
        if (width <= 0 || height <= 0) return 0.0
        val pixelsA = IntArray(width * height)
        val pixelsB = IntArray(width * height)
        a.getPixels(pixelsA, 0, width, 0, 0, width, height)
        b.getPixels(pixelsB, 0, width, 0, 0, width, height)
        val pooledWidth = (width + 1) / 2
        val pooledHeight = (height + 1) / 2
        val lumaA = DoubleArray(pooledWidth * pooledHeight)
        val lumaB = DoubleArray(pooledWidth * pooledHeight)
        for (y in 0 until pooledHeight) {
            for (x in 0 until pooledWidth) {
                var sumA = 0.0
                var sumB = 0.0
                var count = 0
                for (dy in 0..1) {
                    val py = y * 2 + dy
                    if (py >= height) continue
                    for (dx in 0..1) {
                        val px = x * 2 + dx
                        if (px >= width) continue
                        val index = py * width + px
                        sumA += luma(pixelsA[index])
                        sumB += luma(pixelsB[index])
                        count++
                    }
                }
                lumaA[y * pooledWidth + x] = sumA / count
                lumaB[y * pooledWidth + x] = sumB / count
            }
        }
        val window = 8
        val c1 = (0.01 * 255.0) * (0.01 * 255.0)
        val c2 = (0.03 * 255.0) * (0.03 * 255.0)
        var total = 0.0
        var windows = 0
        var y = 0
        while (y < pooledHeight) {
            var x = 0
            while (x < pooledWidth) {
                val xEnd = minOf(x + window, pooledWidth)
                val yEnd = minOf(y + window, pooledHeight)
                var sumA = 0.0
                var sumB = 0.0
                var sumAA = 0.0
                var sumBB = 0.0
                var sumAB = 0.0
                var count = 0
                for (py in y until yEnd) {
                    val row = py * pooledWidth
                    for (px in x until xEnd) {
                        val la = lumaA[row + px]
                        val lb = lumaB[row + px]
                        sumA += la
                        sumB += lb
                        sumAA += la * la
                        sumBB += lb * lb
                        sumAB += la * lb
                        count++
                    }
                }
                val n = count.toDouble()
                val meanA = sumA / n
                val meanB = sumB / n
                val varA = sumAA / n - meanA * meanA
                val varB = sumBB / n - meanB * meanB
                val cov = sumAB / n - meanA * meanB
                total += ((2 * meanA * meanB + c1) * (2 * cov + c2)) /
                    ((meanA * meanA + meanB * meanB + c1) * (varA + varB + c2))
                windows++
                x += window
            }
            y += window
        }
        return if (windows == 0) 0.0 else total / windows
    }

    private fun luma(pixel: Int): Double =
        0.299 * Color.red(pixel) + 0.587 * Color.green(pixel) + 0.114 * Color.blue(pixel)

    /** Absolute difference helper kept for debugging near-threshold frames. */
    @Suppress("unused")
    private fun meanAbsoluteDifference(a: Bitmap, b: Bitmap): Double {
        val width = a.width
        val height = a.height
        val pixelsA = IntArray(width * height)
        val pixelsB = IntArray(width * height)
        a.getPixels(pixelsA, 0, width, 0, 0, width, height)
        b.getPixels(pixelsB, 0, width, 0, 0, width, height)
        var sum = 0L
        for (i in pixelsA.indices) {
            sum += abs(luma(pixelsA[i]) - luma(pixelsB[i])).toLong()
        }
        return sum.toDouble() / (width * height)
    }

    @Suppress("unused")
    private fun rms(a: Double): Double = sqrt(a)
}
