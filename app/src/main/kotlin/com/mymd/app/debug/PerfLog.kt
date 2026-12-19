package com.mymd.app.debug

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** One local performance sample (issue #23b §4). Never uploaded. */
data class PerfEntry(
    /** Epoch millis when the sample was written. */
    val ts: Long,
    /** Project name, truncated so one line cannot bloat the file. */
    val project: String,
    /** `GL` or `ExoPlayer`. */
    val previewBackend: String,
    /** Average preview frame rate over the session, 0 when unknown. */
    val fpsAvg: Int,
    /**
     * Frames the preview clock skipped. GL previews do not expose this yet,
     * so it stays 0 there; the field exists so the log shape is stable.
     */
    val droppedFrames: Long,
    /** Wall-clock export duration, 0 when this sample is preview-only. */
    val exportMs: Long,
    /** `GL` / `FFMPEG`, empty when this sample is preview-only. */
    val exportEncoder: String,
    /** JVM heap in use, MB. */
    val memoryMb: Int,
    /** Whole-process PSS (`dumpsys meminfo` total PSS equivalent), MB. */
    val pssMb: Int = 0,
) {
    fun toJsonLine(): String = JSONObject().apply {
        put("ts", ts)
        put("project", project.take(MAX_PROJECT_CHARS))
        put("previewBackend", previewBackend)
        put("fps_avg", fpsAvg)
        put("dropped_frames", droppedFrames)
        put("export_ms", exportMs)
        put("export_encoder", exportEncoder)
        put("memory_mb", memoryMb)
        put("pss_mb", pssMb)
    }.toString()

    companion object {
        const val MAX_PROJECT_CHARS = 80

        /** Parses one line; null for anything malformed or non-object. */
        fun fromJsonLine(line: String): PerfEntry? = runCatching {
            val json = JSONObject(line)
            PerfEntry(
                ts = json.optLong("ts", 0L),
                project = json.optString("project", ""),
                previewBackend = json.optString("previewBackend", ""),
                fpsAvg = json.optInt("fps_avg", 0),
                droppedFrames = json.optLong("dropped_frames", 0L),
                exportMs = json.optLong("export_ms", 0L),
                exportEncoder = json.optString("export_encoder", ""),
                memoryMb = json.optInt("memory_mb", 0),
                pssMb = json.optInt("pss_mb", 0),
            )
        }.getOrNull()
    }
}

/**
 * Append-only `filesDir/perf.log`, rotated at [MAX_BYTES] by renaming the old
 * file to `perf.log.1`. The file is private to the app and nothing here ever
 * touches the network. Writes are synchronous; call from a background thread.
 */
class PerfLog(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxBytes: Long = MAX_BYTES,
) {

    /** Appends [entry], rotating first when the current file is full. */
    @Synchronized
    fun append(entry: PerfEntry) {
        val line = entry.copy(ts = if (entry.ts > 0L) entry.ts else now()).toJsonLine()
        runCatching {
            file.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
            rotateIfNeeded(line.length.toLong() + 1L)
            file.appendText(line + "\n", Charsets.UTF_8)
        }
    }

    /**
     * The newest [limit] parseable entries, oldest first. Reading only the
     * file's tail keeps a rotated log cheap to show in 诊断信息.
     */
    fun tail(limit: Int = DEFAULT_TAIL): List<PerfEntry> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
        return lines.asSequence()
            .mapNotNull(PerfEntry::fromJsonLine)
            .toList()
            .takeLast(limit)
    }

    /** Deletes both the live and the rotated file. */
    @Synchronized
    fun clear() {
        runCatching { file.delete() }
        runCatching { rotated().delete() }
    }

    private fun rotateIfNeeded(incomingBytes: Long) {
        if (!file.isFile) return
        if (file.length() + incomingBytes <= maxBytes) return
        val rotated = rotated()
        runCatching { if (rotated.exists()) rotated.delete() }
        runCatching { file.renameTo(rotated) }
        // If the rename failed the live file would keep growing; truncate it
        // rather than lose the ability to rotate next time.
        if (file.isFile && file.length() > maxBytes) runCatching { file.delete() }
    }

    private fun rotated(): File = File(file.parentFile, file.name + ".1")

    companion object {
        const val FILE_NAME = "perf.log"
        const val MAX_BYTES = 256L * 1024L
        const val DEFAULT_TAIL = 20

        /** `filesDir/perf.log` for [context]. */
        fun forContext(context: Context): PerfLog =
            PerfLog(File(context.applicationContext.filesDir, FILE_NAME))

        /** JVM heap currently in use, MB. */
        fun memoryMb(): Int {
            val runtime = Runtime.getRuntime()
            val used = runtime.totalMemory() - runtime.freeMemory()
            return (used / (1024.0 * 1024.0)).roundToInt()
        }

        /**
         * Whole-process PSS, MB, using the same figure `dumpsys meminfo`
         * reports as "TOTAL PSS". Falls back to JVM heap if the platform
         * refuses the query (issue #22 measurement).
         */
        fun processPssMb(): Int = runCatching {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            (info.totalPss / 1024.0).roundToInt()
        }.getOrDefault(memoryMb())
    }
}

/**
 * Measures the timeline scroll session's draw cadence without touching the
 * production path (issue #109). Every time the timeline offset changes in
 * [com.mymd.app.ui.editor.TimelineStrip]'s draw pass, the frame interval and
 * draw duration are collected; once scroll has been idle for [idleMs] the
 * p50/p95 are written to logcat under the `PerfBench` tag for the benchmark
 * script to read. Never uploaded.
 */
class ScrollFrameMeter(
    private val tag: String = "PerfBench",
    private val idleMs: Long = 350L,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val intervals = ArrayList<Double>()
    private val draws = ArrayList<Double>()
    private var lastOffset = Float.NaN
    private var lastFrameNs = 0L
    private val finish = Runnable { finishSession() }

    fun onDraw(offsetSec: Float, drawNs: Long) {
        val now = System.nanoTime()
        val offsetChanged = lastOffset.isNaN() || offsetSec != lastOffset
        if (!offsetChanged) return
        if (!lastOffset.isNaN()) {
            val dt = (now - lastFrameNs) / 1_000_000.0
            if (dt > 0.0 && dt < 2_000.0) intervals.add(dt)
        }
        draws.add(drawNs / 1_000_000.0)
        lastOffset = offsetSec
        lastFrameNs = now
        handler.removeCallbacks(finish)
        handler.postDelayed(finish, idleMs)
    }

    private fun finishSession() {
        if (intervals.size >= 2) {
            val sorted = intervals.sorted()
            val drawSorted = draws.sorted()
            Log.i(
                tag,
                String.format(
                    Locale.US,
                    "scroll frames=%d p50_ms=%.1f p95_ms=%.1f draw_p50_ms=%.1f draw_p95_ms=%.1f",
                    sorted.size,
                    percentile(sorted, 0.50),
                    percentile(sorted, 0.95),
                    percentile(drawSorted, 0.50),
                    percentile(drawSorted, 0.95),
                ),
            )
        }
        intervals.clear()
        draws.clear()
        lastOffset = Float.NaN
        lastFrameNs = 0L
    }

    /** Stops the pending idle callback when the strip leaves composition. */
    fun cancel() {
        handler.removeCallbacks(finish)
        intervals.clear()
        draws.clear()
        lastOffset = Float.NaN
        lastFrameNs = 0L
    }

    private fun percentile(sorted: List<Double>, fraction: Double): Double {
        if (sorted.isEmpty()) return 0.0
        return sorted[((sorted.size - 1) * fraction).toInt().coerceIn(0, sorted.size - 1)]
    }
}
