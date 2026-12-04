package com.mymd.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.mymd.app.MainActivity
import com.mymd.app.data.AppDirs
import com.mymd.app.data.ProjectStore
import com.mymd.app.edit.ExportCodec
import com.mymd.app.edit.ExportEncoder
import com.mymd.app.edit.ExportResolution
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.edit.normalized
import com.mymd.app.render.ExportCancelledException
import com.mymd.app.render.GlExporter
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that owns a [GlExporter] run (issue #12b): keeps the
 * pipeline alive when the screen locks and shows progress plus a 取消 action
 * in a `dataSync` notification.
 *
 * The project is reloaded by id from [ProjectStore]; settings travel in intent
 * extras because [ExportSettings] is not `Parcelable`. Progress and the final
 * result go through [ExportJobs].
 */
class ExportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var exporter: GlExporter? = null

    /** Project this run exports; stamped as exported once it succeeds (#32). */
    @Volatile
    private var activeProjectId: String? = null

    override fun onCreate() {
        super.onCreate()
        // The acceptance matrix starts this service from adb with no activity
        // in front, so the media/videos/导出 dirs must exist on their own.
        AppDirs.init(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                ExportJobs.requestCancel()
                exporter?.cancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (!ExportJobs.active) {
                    val projectId = intent.getStringExtra(EXTRA_PROJECT_ID)
                    if (projectId.isNullOrBlank()) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    val settings = settingsFrom(intent)
                    activeProjectId = projectId
                    ExportJobs.begin()
                    startForegroundCompat(buildNotification(0f, "正在准备", running = true))
                    if (settings.encoder == ExportEncoder.FFMPEG) {
                        launchCompatibilityExport(projectId, settings)
                    } else {
                        launchExport(projectId, settings)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun launchExport(projectId: String, settings: ExportSettings) {
        scope.launch {
            val store = ProjectStore(File(applicationContext.filesDir, "projects"))
            val project = store.load(projectId)
            if (project == null) {
                finish(TimelineExportResult(false, null, "工程不存在"))
                return@launch
            }
            val runner = GlExporter()
            exporter = runner
            val label = "正在导出"
            ExportJobs.progress(0f, label)
            val result = try {
                runner.export(
                    project = project,
                    settings = settings,
                    onProgress = GlExporter.ProgressCallback { fraction, text ->
                        ExportJobs.progress(fraction, text)
                        notify(buildNotification(fraction, text, running = true))
                    },
                )
            } catch (cancelled: ExportCancelledException) {
                TimelineExportResult(false, null, "已取消")
            } catch (t: Throwable) {
                Log.e(TAG, "export crashed: ${t.message}", t)
                TimelineExportResult(false, null, "导出失败，请重试")
            }
            exporter = null
            if (result.ok && result.file != null) {
                notifyMediaStore(result.file)
            }
            finish(result)
        }
    }

    private fun launchCompatibilityExport(projectId: String, settings: ExportSettings) {
        scope.launch {
            val result = runCompatibilityExport(projectId, settings)
            if (result.ok && result.file != null) {
                notifyMediaStore(result.file)
            }
            finish(result)
        }
    }

    /**
     * The `兼容（ffmpeg）` pipeline for preset exports. The editor runs it in
     * process (it needs live project state for the sheet), but the acceptance
     * matrix drives exports through this service and must be able to pick it
     * too. Uses the same result mapping as [launchExport].
     */
    private suspend fun runCompatibilityExport(
        projectId: String,
        settings: ExportSettings,
    ): TimelineExportResult {
        val store = ProjectStore(File(applicationContext.filesDir, "projects"))
        val project = store.load(projectId)
            ?: return TimelineExportResult(false, null, "工程不存在")
        ExportJobs.progress(0f, "正在导出")
        Log.i(TAG, "export pipeline=ffmpeg (requested)")
        return try {
            TimelineExporter().export(
                project = project,
                settings = settings,
                onProgress = { fraction ->
                    ExportJobs.progress(fraction, "正在导出")
                },
                outputDir = AppDirs.exports,
            )
        } catch (cancelled: ExportCancelledException) {
            TimelineExportResult(false, null, "已取消")
        } catch (t: Throwable) {
            Log.e(TAG, "compatibility export crashed: ${t.message}", t)
            TimelineExportResult(false, null, "导出失败，请重试")
        }
    }

    private fun finish(result: TimelineExportResult) {
        Log.i(
            TAG,
            "export finished ok=${result.ok} file=${result.file?.name.orEmpty()} " +
                "error=${result.error.orEmpty()}",
        )
        ExportJobs.finish(result)
        val cancelled = result.error == "已取消"
        if (result.ok) {
            // A successful export clears the 草稿 state (issue #32).
            activeProjectId?.let { id ->
                runCatching {
                    ProjectStore(File(applicationContext.filesDir, "projects")).markExported(id)
                }.onFailure { Log.w(TAG, "export stamp failed: ${it.message}") }
            }
        }
        activeProjectId = null
        if (cancelled) {
            // A cancelled export leaves nothing behind; no result notification.
            stopForegroundCompat(remove = true)
            stopSelf()
            return
        }
        val text = if (result.ok) {
            "已保存到 ${result.file?.name.orEmpty()}"
        } else {
            result.error ?: "导出失败，请重试"
        }
        val notification = buildNotification(
            if (result.ok) 1f else 0f,
            text,
            running = false,
        )
        notify(notification)
        stopForegroundCompat(remove = false)
        stopSelf()
    }

    override fun onDestroy() {
        exporter?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun notifyMediaStore(file: File) {
        runCatching {
            MediaScannerConnection.scanFile(
                applicationContext,
                arrayOf(file.absolutePath),
                arrayOf("video/mp4"),
                null,
            )
        }.onFailure { Log.w(TAG, "media scan failed: ${it.message}") }
    }

    // ---- notification --------------------------------------------------------

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "视频导出", NotificationManager.IMPORTANCE_LOW).apply {
                description = "编辑器导出进度"
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(fraction: Float, text: String, running: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        ensureChannel(manager)
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setContentTitle(if (running) "正在导出" else "导出完成")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(running)
        if (running) {
            val percent = (fraction * 100f).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
            val cancel = PendingIntent.getService(
                this,
                1,
                Intent(this, ExportService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(
                Notification.Action.Builder(0, "取消", cancel).build(),
            )
        } else {
            builder.setProgress(0, 0, false)
        }
        return builder.build()
    }

    private fun notify(notification: Notification) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            notification,
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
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

    // ---- intent plumbing -----------------------------------------------------

    private fun settingsFrom(intent: Intent): ExportSettings {
        fun <T : Enum<T>> enumOf(name: String?, values: Array<T>, default: T): T =
            values.firstOrNull { it.name == name } ?: default
        return ExportSettings(
            resolution = enumOf(
                intent.getStringExtra(EXTRA_RESOLUTION),
                ExportResolution.entries.toTypedArray(),
                ExportResolution.P1080,
            ),
            fps = intent.getIntExtra(EXTRA_FPS, 0),
            codec = enumOf(
                intent.getStringExtra(EXTRA_CODEC),
                ExportCodec.entries.toTypedArray(),
                ExportCodec.H264,
            ),
            bitrateMbps = intent.getIntExtra(EXTRA_BITRATE, 8),
            audioKbps = intent.getIntExtra(EXTRA_AUDIO, 192),
            name = intent.getStringExtra(EXTRA_NAME).orEmpty(),
            encoder = enumOf(
                intent.getStringExtra(EXTRA_ENCODER),
                ExportEncoder.entries.toTypedArray(),
                ExportEncoder.GL,
            ),
        ).normalized()
    }

    companion object {
        private const val TAG = "ExportService"
        private const val CHANNEL_ID = "export"
        private const val NOTIFICATION_ID = 1202
        private const val ACTION_START = "com.mymd.app.action.EXPORT_START"
        private const val ACTION_CANCEL = "com.mymd.app.action.EXPORT_CANCEL"
        private const val EXTRA_PROJECT_ID = "projectId"
        private const val EXTRA_RESOLUTION = "resolution"
        private const val EXTRA_FPS = "fps"
        private const val EXTRA_CODEC = "codec"
        private const val EXTRA_BITRATE = "bitrateMbps"
        private const val EXTRA_AUDIO = "audioKbps"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_ENCODER = "encoder"

        /** Starts a GL export for [projectId]; no-op when one is already running. */
        fun start(context: Context, projectId: String, settings: ExportSettings) {
            if (ExportJobs.active) return
            val intent = Intent(context, ExportService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROJECT_ID, projectId)
                putExtra(EXTRA_RESOLUTION, settings.resolution.name)
                putExtra(EXTRA_FPS, settings.fps)
                putExtra(EXTRA_CODEC, settings.codec.name)
                putExtra(EXTRA_BITRATE, settings.bitrateMbps)
                putExtra(EXTRA_AUDIO, settings.audioKbps)
                putExtra(EXTRA_NAME, settings.name)
                putExtra(EXTRA_ENCODER, settings.encoder.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            ExportJobs.requestCancel()
            val intent = Intent(context, ExportService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }
    }
}
