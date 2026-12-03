package com.mymd.app.edit

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import java.util.Locale
import java.util.concurrent.CountDownLatch

/**
 * Runs an ffmpeg-kit session built by [EditPlan]. Blocking, so call it from
 * Dispatchers.IO. Cancelling is safe from any thread.
 */
class FfmpegEditor {

    data class Result(val ok: Boolean, val error: String?)

    @Volatile
    private var sessionId: Long = 0L

    @Volatile
    private var cancelled = false

    /** Last 20 stderr log lines of the most recent run. */
    @Volatile
    var lastLogTail: String? = null
        private set

    /**
     * Blocking. Reports 0..1 progress (statistics time over the expected
     * duration) and returns the tail of the log on failure.
     */
    fun run(
        args: List<String>,
        expectedDurationMs: Long,
        onProgress: (Float) -> Unit,
    ): Result {
        cancelled = false
        lastLogTail = null
        sessionId = 0L

        val latch = CountDownLatch(1)
        val outcome = arrayOfNulls<Result>(1)

        val session = try {
            FFmpegKit.executeAsync(
                EditPlan.toCommandLine(args),
                { s: FFmpegSession ->
                    // Publish the result before releasing the latch: the run()
                    // caller reads it immediately after await() returns.
                    outcome[0] = complete(s)
                    latch.countDown()
                },
                null,
                { statistics ->
                    val time = statistics.time
                    if (time >= 0.0 && expectedDurationMs > 0L) {
                        onProgress((time / expectedDurationMs).toFloat().coerceIn(0f, 1f))
                    }
                },
            )
        } catch (e: Exception) {
            return Result(false, summary(e.message.orEmpty()))
        }

        session?.let {
            sessionId = it.sessionId
            if (cancelled) FFmpegKit.cancel(it.sessionId)
        }

        latch.await()
        sessionId = 0L
        return outcome[0] ?: Result(false, "导出失败，请重试")
    }

    fun cancel() {
        cancelled = true
        val id = sessionId
        if (id != 0L) {
            FFmpegKit.cancel(id)
        }
    }

    private fun complete(session: FFmpegSession): Result {
        val code = session.returnCode
        val tail = session.logs.takeLast(20).joinToString("\n") { it.message }
        lastLogTail = tail
        return when {
            cancelled || (code != null && ReturnCode.isCancel(code)) ->
                Result(false, "已取消")
            code != null && ReturnCode.isSuccess(code) ->
                Result(true, null)
            else ->
                Result(false, summary(tail))
        }
    }

    private fun summary(log: String): String {
        val text = log.lowercase(Locale.US)
        return when {
            "does not contain any stream" in text ||
                "stream map '0:a:0' matches no streams" in text ||
                "matches no streams" in text -> "这个视频没有音轨"
            "no such filter" in text -> "当前 ffmpeg 不支持该滤镜"
            else -> "导出失败，请重试"
        }
    }
}
