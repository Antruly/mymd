package com.mymd.app.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.mymd.app.MainActivity
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground capture service behind the editor's 录音/配音 tool (issue #86).
 *
 * Why a service and a hand-written capture loop:
 *  - A five-minute take must survive screen-off. A `microphone` foreground
 *    service plus a partial wake lock keeps the capture thread running.
 *  - The live waveform needs the raw samples, so [AudioRecord] writes 16-bit
 *    PCM to a cache scratch file while the editor draws the RMS envelope. On
 *    stop the take is encoded once to 44.1 kHz mono AAC in an `.m4a` container
 *    with ffmpeg-kit, then the scratch is deleted.
 *  - Playback keeps rolling during a take (the user is narrating over it).
 *    `AudioSource.MIC` captures the microphone only; Android does not mix app
 *    playback into a recording, and we never monitor the input through the
 *    speaker, so the recording cannot contain the timeline and cannot feedback.
 *
 * Pause simply stops reading and restarts `AudioRecord` on resume; the next
 * sample continues at the previous position, so paused time is not in the file.
 */
class VoiceRecordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var captureJob: Job? = null

    @Volatile
    private var paused = false

    @Volatile
    private var stopping = false

    @Volatile
    private var finalizing = false

    @Volatile
    private var record: AudioRecord? = null

    private var wakeLock: PowerManager.WakeLock? = null

    private lateinit var recordingsDir: File
    private lateinit var pcmFile: File

    private var totalFrames = 0L

    @Volatile
    private var trackStartMs = 0L

    override fun onCreate() {
        super.onCreate()
        recordingsDir = File(cacheDir, "recordings").apply { if (!isDirectory) mkdirs() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                if (VoiceRecorder.current.active) {
                    paused = true
                    VoiceRecorder.setPaused(true)
                }
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                if (VoiceRecorder.current.active) {
                    paused = false
                    VoiceRecorder.setPaused(false)
                }
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                requestStop()
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                requestStop(cancel = true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (VoiceRecorder.current.active || captureJob != null) return START_NOT_STICKY
                trackStartMs = intent.getLongExtra(EXTRA_TRACK_START_MS, 0L).coerceAtLeast(0L)
                if (ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    VoiceRecorder.fail("未授予麦克风权限")
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    startForegroundCompat(buildNotification(0L, paused = false, writing = false))
                } catch (t: Throwable) {
                    Log.e(TAG, "microphone foreground start failed: ${t.message}", t)
                    VoiceRecorder.fail("无法启动录音服务")
                    stopSelf()
                    return START_NOT_STICKY
                }
                acquireWakeLock()
                VoiceRecorder.starting(trackStartMs)
                startCapture()
                startNotificationTicker()
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        pcmFile = File(recordingsDir, ".take-${System.currentTimeMillis()}.pcm")
        captureJob = scope.launch { captureLoop() }
    }

    private suspend fun captureLoop() {
        val minBuffer = AudioRecord.getMinBufferSize(
            VoiceRecorder.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val framesPerChunk = 2_048
        val bufferBytes = maxOf(minBuffer, framesPerChunk * 2 * 2)
        val audio = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                VoiceRecorder.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord create failed: ${t.message}", t)
            VoiceRecorder.fail("无法打开麦克风")
            stopSelf()
            return
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { audio.release() }
            VoiceRecorder.fail("无法打开麦克风")
            stopSelf()
            return
        }
        record = audio

        val samples = ShortArray(framesPerChunk)
        val pcmBytes = ByteArray(framesPerChunk * 2)
        val levels = ArrayDeque<Float>()
        var capturing = false
        try {
            BufferedOutputStream(FileOutputStream(pcmFile)).use { out ->
                while (scope.isActive && !stopping) {
                    if (paused) {
                        if (capturing) {
                            runCatching { audio.stop() }
                            capturing = false
                        }
                        delay(30L)
                        continue
                    }
                    if (!capturing) {
                        audio.startRecording()
                        capturing = true
                    }
                    val read = runCatching { audio.read(samples, 0, samples.size) }
                        .getOrDefault(AudioRecord.ERROR_INVALID_OPERATION)
                    if (read <= 0) {
                        if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_DEAD_OBJECT
                        ) {
                            // A transient device hiccup; yield and try again.
                            delay(20L)
                            continue
                        }
                        continue
                    }
                    var sum = 0.0
                    for (i in 0 until read) {
                        val sample = samples[i].toInt()
                        sum += sample.toDouble() * sample
                        pcmBytes[i * 2] = (sample and 0xFF).toByte()
                        pcmBytes[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
                    }
                    out.write(pcmBytes, 0, read * 2)
                    totalFrames += read
                    val rms = sqrt(sum / read) / 32_768.0
                    levels.addLast((rms * 4.0).coerceIn(0.0, 1.0).toFloat())
                    while (levels.size > VoiceRecorder.MAX_LEVELS) levels.removeFirst()
                    val elapsed = totalFrames * 1000L / VoiceRecorder.SAMPLE_RATE
                    VoiceRecorder.progress(elapsed, levels.toList())
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "capture failed: ${t.message}", t)
            VoiceRecorder.fail("录音失败")
        } finally {
            runCatching { if (capturing) audio.stop() }
            runCatching { audio.release() }
            record = null
        }
        if (!stopping) {
            // Left the loop without a stop request: device lost the mic.
            runCatching { pcmFile.delete() }
            VoiceRecorder.fail("录音意外中断")
            stopSelf()
        }
    }

    private fun requestStop(cancel: Boolean = false) {
        if (stopping || finalizing) return
        if (captureJob == null && VoiceRecorder.current.phase == VoiceRecorder.Phase.IDLE) {
            stopSelf()
            return
        }
        stopping = true
        if (cancel) {
            VoiceRecorder.cancel()
            releaseWakeLock()
            scope.launch {
                captureJob?.join()
                runCatching { pcmFile.delete() }
                stopForegroundCompat(remove = true)
                stopSelf()
            }
            return
        }
        VoiceRecorder.finalizing()
        finalizing = true
        updateNotification("正在写入录音…", writing = true)
        scope.launch {
            captureJob?.join()
            val durationMs = totalFrames * 1000L / VoiceRecorder.SAMPLE_RATE
            if (totalFrames <= 0L) {
                runCatching { pcmFile.delete() }
                VoiceRecorder.fail("没有录到声音")
                stopForegroundCompat(remove = true)
                stopSelf()
                return@launch
            }
            val out = File(recordingsDir, "配音-${System.currentTimeMillis()}.m4a")
            val ok = encode(pcmFile, out)
            runCatching { pcmFile.delete() }
            if (ok && out.isFile && out.length() > 0L) {
                val encodedMs = probeDurationMs(out) ?: durationMs
                VoiceRecorder.finish(out.absolutePath, encodedMs)
            } else {
                runCatching { out.delete() }
                VoiceRecorder.fail("录音写入失败")
            }
            stopForegroundCompat(remove = true)
            stopSelf()
        }
    }

    /** Encodes the scratch PCM as 44.1 kHz mono AAC in an `.m4a` container. */
    private fun encode(pcm: File, out: File): Boolean {
        val command = buildString {
            append("-y -hide_banner -loglevel error ")
            append("-f s16le -ar ${VoiceRecorder.SAMPLE_RATE} -ac ${VoiceRecorder.CHANNEL_COUNT} ")
            append("-i \"${pcm.absolutePath}\" ")
            append("-c:a aac -b:a 96k -movflags +faststart ")
            append("\"${out.absolutePath}\"")
        }
        val session = FFmpegKit.execute(command)
        val code = session.returnCode
        if (code == null || !ReturnCode.isSuccess(code)) {
            Log.e(TAG, "encode failed: ${session.output.orEmpty().takeLast(600)}")
            return false
        }
        return true
    }

    /**
     * Duration of the encoded file in ms, so the clip's `sourceDurationMs`
     * matches the container rather than the frame count (AAC output gets
     * priming padding). Null falls back to the counted frames.
     */
    private fun probeDurationMs(file: File): Long? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        } finally {
            retriever.release()
        }
    }.getOrNull()

    private fun startNotificationTicker() {
        scope.launch {
            while (captureJob != null && (VoiceRecorder.current.phase == VoiceRecorder.Phase.RECORDING ||
                    VoiceRecorder.current.phase == VoiceRecorder.Phase.PAUSED)
            ) {
                val state = VoiceRecorder.current
                if (state.phase == VoiceRecorder.Phase.RECORDING ||
                    state.phase == VoiceRecorder.Phase.PAUSED
                ) {
                    val text = formatElapsed(state.elapsedMs) +
                        if (state.phase == VoiceRecorder.Phase.PAUSED) " · 已暂停" else ""
                    updateNotification(text, writing = false)
                }
                delay(1_000L)
            }
        }
    }

    override fun onDestroy() {
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        releaseWakeLock()
        // Killed from outside (task removed, process trimmed): the UI must not
        // keep showing a live take that no longer exists.
        if (VoiceRecorder.current.active) VoiceRecorder.fail("录音已中断")
        scope.cancel()
        super.onDestroy()
    }

    // ---- permission / foreground plumbing ------------------------------------

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val power = getSystemService(PowerManager::class.java) ?: return
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyMD:voiceRecord").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "录音", NotificationManager.IMPORTANCE_LOW).apply {
                description = "正在录音或配音"
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(
        elapsedMs: Long,
        paused: Boolean,
        writing: Boolean,
        textOverride: String? = null,
    ): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        ensureChannel(manager)
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceRecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val title = when {
            writing -> "正在写入录音"
            paused -> "录音已暂停"
            else -> "正在录音"
        }
        val text = textOverride ?: if (writing) "正在生成 M4A…" else formatElapsed(elapsedMs)
        builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (!writing) {
            builder.addAction(
                Notification.Action.Builder(0, "停止", stop).build(),
            )
        }
        return builder.build()
    }

    private fun updateNotification(text: String?, writing: Boolean) {
        runCatching {
            val notification = buildNotification(
                VoiceRecorder.current.elapsedMs,
                VoiceRecorder.current.phase == VoiceRecorder.Phase.PAUSED,
                writing,
                textOverride = text,
            )
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat(remove: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(
                if (remove) Service.STOP_FOREGROUND_REMOVE else Service.STOP_FOREGROUND_DETACH,
            )
        } else {
            @Suppress("DEPRECATION")
            stopForeground(remove)
        }
        if (remove) {
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        private const val TAG = "VoiceRecordService"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1203
        private const val ACTION_START = "com.mymd.app.action.VOICE_RECORD_START"
        private const val ACTION_PAUSE = "com.mymd.app.action.VOICE_RECORD_PAUSE"
        private const val ACTION_RESUME = "com.mymd.app.action.VOICE_RECORD_RESUME"
        private const val ACTION_STOP = "com.mymd.app.action.VOICE_RECORD_STOP"
        private const val ACTION_CANCEL = "com.mymd.app.action.VOICE_RECORD_CANCEL"
        private const val EXTRA_TRACK_START_MS = "trackStartMs"

        /** Starts a take that will be placed at [trackStartMs] on the timeline. */
        fun start(context: Context, trackStartMs: Long) {
            if (VoiceRecorder.current.active) return
            val intent = Intent(context, VoiceRecordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TRACK_START_MS, trackStartMs)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                Log.e(TAG, "start failed: ${it.message}", it)
                VoiceRecorder.fail("无法启动录音服务")
            }
        }

        fun pause(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, VoiceRecordService::class.java).setAction(ACTION_PAUSE),
                )
            }
        }

        fun resume(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, VoiceRecordService::class.java).setAction(ACTION_RESUME),
                )
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, VoiceRecordService::class.java).setAction(ACTION_STOP),
                )
            }
        }

        fun cancel(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, VoiceRecordService::class.java).setAction(ACTION_CANCEL),
                )
            }
        }

        private fun formatElapsed(ms: Long): String {
            val seconds = (ms.coerceAtLeast(0L) / 1000L)
            return "%02d:%02d".format(seconds / 60L, seconds % 60L)
        }
    }
}
