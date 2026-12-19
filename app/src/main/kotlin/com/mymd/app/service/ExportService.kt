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
import com.mymd.app.data.ExportStateStore
import com.mymd.app.data.LutStore
import com.mymd.app.data.ProjectStore
import com.mymd.app.edit.CoverSelection
import com.mymd.app.edit.ExportCodec
import com.mymd.app.edit.ExportCover
import com.mymd.app.edit.ExportEncoder
import com.mymd.app.edit.ExportResolution
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.ExportState
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.edit.normalized
import com.mymd.app.model.Project
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.requiresGlBitmapText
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
 * Issue #47 adds stage tracking: every stage change is persisted to
 * `<project>.export.state` through [ExportStateStore], so the failure sheet can
 * name the stage that broke and a retry can reuse the prepared audio. The
 * project is reloaded by id from [ProjectStore]; settings travel in intent
 * extras because [ExportSettings] is not `Parcelable`.
 */
class ExportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var exporter: GlExporter? = null

    /** ffmpeg pipeline of the `兼容（ffmpeg）` path, so cancel can reach it. */
    @Volatile
    private var timelineExporter: TimelineExporter? = null

    /** Project this run exports; stamped as exported once it succeeds (#32). */
    @Volatile
    private var activeProjectId: String? = null

    /** `正在导出 <工程>`; empty falls back to the generic title. */
    @Volatile
    private var activeTitle: String = ""

    /** Latest stage, mirrored in the notification subtitle (issue #47). */
    @Volatile
    private var activeStage: ExportStage = ExportStage.PREPARING

    /** Poster frame for this run (issue #72); attached after success. */
    @Volatile
    private var activeCover: CoverSelection = CoverSelection.NONE

    /**
     * Set synchronously in [onStartCommand] before the coroutine starts, so two
     * near-simultaneous starts cannot both pass the `ExportJobs.active` check
     * and open two encoders — the exact conflict that used to kill the codec
     * (issue #47).
     */
    @Volatile
    private var starting = false

    private val projectStore: ProjectStore
        get() = ProjectStore(File(applicationContext.filesDir, "projects"))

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
                timelineExporter?.cancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (!ExportJobs.active && !starting) {
                    val projectId = intent.getStringExtra(EXTRA_PROJECT_ID)
                    if (projectId.isNullOrBlank()) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    starting = true
                    val resuming = intent.getBooleanExtra(EXTRA_RESUME, false)
                    val settings = settingsFrom(intent)
                    val pending = if (resuming) {
                        ExportStateStore(projectStore).load(projectId)?.let { state ->
                            // No error means the process was killed mid-run.
                            // Record that before deciding whether it resumes,
                            // so `canResume` can accept the finished segments.
                            if (state.error == null) {
                                val store = ExportStateStore(projectStore)
                                store.markFailed(
                                    state,
                                    state.stage,
                                    "导出被中断（应用进程结束），可从未完成的文件重试",
                                ).also { runCatching { store.save(it) } }
                            } else {
                                state
                            }
                        }
                    } else {
                        null
                    }
                    runCatching { startForegroundCompat(buildNotification(0f, "正在准备", true)) }
                    startZip(
                        projectId = projectId,
                        settings = if (pending != null) pending.settings else settings,
                        resume = pending,
                        cover = if (pending != null) pending.cover else coverFrom(intent),
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startZip(
        projectId: String,
        settings: ExportSettings,
        resume: ExportState?,
        cover: CoverSelection,
    ) {
        activeProjectId = projectId
        activeCover = cover
        scope.launch {
            val project = projectStore.load(projectId)
            if (project == null) {
                finish(TimelineExportResult(false, null, "工程不存在", failedStage = ExportStage.PREPARING))
                return@launch
            }
            activeTitle = "正在导出 ${project.name}"
            ExportJobs.begin(activeTitle)
            activeStage = resume?.stage ?: ExportStage.PREPARING
            val stateStore = ExportStateStore(projectStore)
            val initial = resume ?: ExportState(
                projectId = projectId,
                stage = ExportStage.PREPARING,
                outputPath = "",
                audioPath = null,
                settings = settings,
                cover = cover,
            )
            runCatching { stateStore.save(initial) }
                .onFailure { Log.w(TAG, "state write failed: ${it.message}") }
            runCatching { notify(buildNotification(0f, "正在准备", running = true)) }
            if (settings.encoder == ExportEncoder.FFMPEG && !project.requiresGlBitmapText()) {
                launchCompatibilityExport(project, settings, resume)
            } else {
                if (settings.encoder == ExportEncoder.FFMPEG) {
                    // 字间距 / 气泡 / 导入字体 / 阴影偏移 cannot be expressed by
                    // ffmpeg drawtext (#96): use the GL bitmap text exporter.
                    Log.i(TAG, "text styles need GL bitmap export; switching pipeline=GL")
                    ExportJobs.progress(0f, "文字样式改用 GL 位图导出")
                }
                launchExport(
                    project,
                    if (settings.encoder == ExportEncoder.FFMPEG) {
                        settings.copy(encoder = ExportEncoder.GL)
                    } else {
                        settings
                    },
                    resume,
                )
            }
        }
    }

    private fun launchExport(project: Project, settings: ExportSettings, resume: ExportState?) {
        val store = ExportStateStore(projectStore)
        // Imported LUTs live in the app cache; the exporter decodes one per
        // content hash on first use (issue #84).
        val luts = LutStore(this)
        val runner = GlExporter(lutLoader = luts::loadCube)
        exporter = runner
        val stageListener = GlExporter.StageListener { stage, output, audioDir, resumed ->
            activeStage = stage
            ExportJobs.stage(stage)
            persistStage(store, project, settings, stage, output, audioDir)
            runCatching {
                notify(
                    buildNotification(
                        ExportJobs.state.value?.fraction ?: 0f,
                        "${stage.label}…",
                        running = true,
                    ),
                )
            }
            if (resumed) Log.i(TAG, "stage ${stage.name} (resumed)")
        }
        val result = try {
            runner.export(
                project = project,
                settings = settings,
                onProgress = GlExporter.ProgressCallback { fraction, text ->
                    ExportJobs.progress(fraction, text)
                    runCatching {
                        notify(buildNotification(fraction, "${activeStage.label} · $text", true))
                    }
                },
                resume = resume,
                onStage = stageListener,
                onSegment = { output, dir, done, total ->
                    activeStage = ExportStage.ENCODING
                    ExportJobs.stage(ExportStage.ENCODING)
                    ExportJobs.progress(
                        (done.toFloat() / total).coerceIn(0f, 1f),
                        "已完成 $done/$total 段",
                    )
                    persistSegment(store, project, settings, output, dir, done, total)
                },
            )
        } catch (cancelled: ExportCancelledException) {
            TimelineExportResult(false, null, "已取消")
        } catch (t: Throwable) {
            Log.e(TAG, "export crashed: ${t.message}", t)
            TimelineExportResult(
                false,
                null,
                "导出失败，请重试",
                failedStage = activeStage,
            )
        }
        exporter = null
        if (result.ok && result.file != null) {
            notifyMediaStore(result.file)
        }
        finish(result)
    }

    /**
     * Persists the current stage, output path and prepared-audio directory.
     * The audio directory is only recorded once it exists, so a resume cannot
     * claim to reuse preparation that was never staged (issue #47).
     */
    private fun persistStage(
        store: ExportStateStore,
        project: Project,
        settings: ExportSettings,
        stage: ExportStage,
        output: File,
        audioDir: File,
    ) {
        val previous = store.load(project.id)
        val next = ExportState(
            projectId = project.id,
            stage = stage,
            outputPath = output.absolutePath,
            audioPath = if (audioDir.isDirectory) audioDir.absolutePath else previous?.audioPath,
            settings = settings,
            durationMs = project.effectiveDurationMs(),
            cover = activeCover,
            segmentDir = previous?.segmentDir,
            segmentsDone = previous?.segmentsDone ?: 0,
            segmentsTotal = previous?.segmentsTotal ?: 0,
            // Keep the failure marker until the run finishes; a resume must
            // not look like a clean state (issue #72).
            error = previous?.error,
            failedStage = previous?.failedStage,
        )
        runCatching { store.save(next) }
            .onFailure { Log.w(TAG, "state write failed: ${it.message}") }
    }

    /**
     * Persists one finished segment (issue #72). The segment directory is the
     * resume point, so it is recorded before the next segment starts.
     */
    private fun persistSegment(
        store: ExportStateStore,
        project: Project,
        settings: ExportSettings,
        output: File,
        dir: File,
        done: Int,
        total: Int,
    ) {
        val previous = store.load(project.id)
        val next = ExportState(
            projectId = project.id,
            stage = ExportStage.ENCODING,
            outputPath = output.absolutePath,
            audioPath = previous?.audioPath,
            settings = settings,
            durationMs = project.effectiveDurationMs(),
            cover = activeCover,
            segmentDir = dir.absolutePath,
            segmentsDone = done,
            segmentsTotal = total,
            lastCompletedAt = System.currentTimeMillis(),
        )
        runCatching { store.save(next) }
            .onFailure { Log.w(TAG, "segment state write failed: ${it.message}") }
        Log.i(TAG, "segment $done/$total written ${dir.name}")
    }

    private fun launchCompatibilityExport(
        project: Project,
        settings: ExportSettings,
        resume: ExportState?,
    ) {
        scope.launch {
            val result = runCompatibilityExport(project, settings, resume)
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
     *
     * Since issue #72 this path splits long timelines into segments and
     * persists each finished segment, so a killed process resumes instead of
     * restarting from frame 0.
     */
    private suspend fun runCompatibilityExport(
        project: Project,
        settings: ExportSettings,
        resume: ExportState?,
    ): TimelineExportResult {
        val store = ExportStateStore(projectStore)
        activeStage = ExportStage.PREPARING
        ExportJobs.progress(0f, "正在导出")
        Log.i(TAG, "export pipeline=ffmpeg (requested)")
        activeStage = ExportStage.ENCODING
        ExportJobs.stage(ExportStage.ENCODING)
        val runner = TimelineExporter()
        timelineExporter = runner
        return try {
            runner.export(
                project = project,
                settings = settings,
                onProgress = { fraction ->
                    ExportJobs.progress(fraction, "正在导出")
                },
                outputDir = AppDirs.exports,
                resume = resume,
                onSegment = { output, dir, done, total ->
                    ExportJobs.stage(ExportStage.ENCODING)
                    ExportJobs.progress(
                        (done.toFloat() / total).coerceIn(0f, 1f),
                        "已完成 $done/$total 段",
                    )
                    persistSegment(
                        store,
                        project,
                        settings,
                        output,
                        dir,
                        done,
                        total,
                    )
                },
            )
        } catch (cancelled: ExportCancelledException) {
            TimelineExportResult(false, null, "已取消")
        } catch (t: Throwable) {
            Log.e(TAG, "compatibility export crashed: ${t.message}", t)
            TimelineExportResult(
                false,
                null,
                "导出失败，请重试",
                failedStage = ExportStage.ENCODING,
            )
        }.let { result ->
            timelineExporter = null
            // A resumable failure keeps its segment progress; everything else
            // (cancel, unrecoverable error) drops the bookkeeping.
            if (!result.ok && !result.resumable && result.error != "已取消") {
                store.clear(project.id)
            }
            result
        }
    }

    private fun finish(result: TimelineExportResult) {
        // The cover frame (issue #72) is written beside the finished MP4 and,
        // when the muxer supports it, embedded as the poster track. Doing it
        // here means both the GL and the ffmpeg path get it.
        val covered = if (result.ok && result.file != null && activeCover.active) {
            val cover = ExportCover.attach(result.file, activeCover)
            result.copy(
                coverPath = cover.sidecar?.absolutePath,
                coverEmbedded = cover.embedded,
            )
        } else {
            result
        }
        starting = false
        val projectId = activeProjectId
        activeProjectId = null
        Log.i(
            TAG,
            "export finished ok=${covered.ok} stage=${covered.failedStage?.name.orEmpty()} " +
                "resumable=${covered.resumable} file=${covered.file?.name.orEmpty()} " +
                "cover=${covered.coverPath.orEmpty()} embedded=${covered.coverEmbedded} " +
                "error=${covered.error.orEmpty()}",
        )
        val store = ExportStateStore(projectStore)
        val cancelled = covered.error == "已取消"
        if (projectId != null) {
            when {
                covered.ok -> store.clear(projectId)
                cancelled -> {
                    // A cancelled export leaves nothing behind (issue #47).
                    cleanupPartial(store, projectId)
                    store.clear(projectId)
                }
                // Keep the partial MP4 / finished segments and prepared audio
                // only when the retry can actually reuse them (#47, #72).
                covered.resumable -> persistFailure(store, projectId, covered)
                else -> {
                    cleanupPartial(store, projectId)
                    persistFailure(store, projectId, covered)
                }
            }
        }
        ExportJobs.finish(covered)
        if (covered.ok) {
            // A successful export clears the 草稿 state (issue #32).
            projectId?.let { id ->
                runCatching { projectStore.markExported(id) }
                    .onFailure { Log.w(TAG, "export stamp failed: ${it.message}") }
            }
        }
        if (cancelled) {
            // A cancelled export leaves nothing behind; no result notification.
            stopForegroundCompat(remove = true)
            stopSelf()
            return
        }
        val text = if (covered.ok) {
            buildString {
                append("已保存到 ${covered.file?.name.orEmpty()}")
                covered.coverPath?.let { path ->
                    append(" · 封面 ${File(path).name}")
                    append(if (covered.coverEmbedded) "（已嵌入）" else "（未嵌入，容器不支持）")
                }
            }
        } else {
            val stage = covered.failedStage?.label
            if (stage == null) covered.error ?: "导出失败，请重试" else "$stage：${covered.error ?: "导出失败"}"
        }
        val notification = buildNotification(
            if (covered.ok) 1f else 0f,
            text,
            running = false,
        )
        notify(notification)
        stopForegroundCompat(remove = false)
        stopSelf()
    }

    /** Records the failure without forgetting where the partial file is. */
    private fun persistFailure(
        store: ExportStateStore,
        projectId: String,
        result: TimelineExportResult,
    ) {
        val previous = store.load(projectId) ?: return
        val failed = store.markFailed(
            previous,
            result.failedStage ?: previous.stage,
            result.error ?: "导出失败，请重试",
        )
        runCatching { store.save(failed) }
            .onFailure { Log.w(TAG, "state write failed: ${it.message}") }
    }

    /** Deletes the partial MP4, prepared audio and segment temp files the state names. */
    private fun cleanupPartial(store: ExportStateStore, projectId: String) {
        val state = store.load(projectId) ?: return
        runCatching { if (state.outputPath.isNotBlank()) File(state.outputPath).delete() }
        runCatching {
            if (!state.audioPath.isNullOrBlank()) File(state.audioPath).deleteRecursively()
        }
        runCatching {
            // Finished segments are only kept for a resume; cancel and a
            // non-resumable failure clean them up (issue #72).
            if (!state.segmentDir.isNullOrBlank()) File(state.segmentDir).deleteRecursively()
        }
        runCatching { ExportCover.discard(state.cover) }
    }

    override fun onDestroy() {
        exporter?.cancel()
        timelineExporter?.cancel()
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
        val title = when {
            running && activeTitle.isNotEmpty() -> activeTitle
            running -> "正在导出"
            else -> "导出完成"
        }
        builder
            .setContentTitle(title)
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

    /** Poster frame request travelling with the start intent (issue #72). */
    private fun coverFrom(intent: Intent): CoverSelection = CoverSelection(
        timeMs = intent.getLongExtra(EXTRA_COVER_MS, -1L),
        imagePath = intent.getStringExtra(EXTRA_COVER_IMAGE).orEmpty(),
    )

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
        private const val EXTRA_RESUME = "resume"
        private const val EXTRA_COVER_MS = "coverMs"
        private const val EXTRA_COVER_IMAGE = "coverImage"

        /**
         * Starts a GL export for [projectId]; no-op when one is already running.
         * [resume] picks up the persisted state of a failed run (`从断点重试`);
         * [cover] asks for a poster frame / `cover.jpg` (issue #72).
         */
        fun start(
            context: Context,
            projectId: String,
            settings: ExportSettings,
            resume: Boolean = false,
            cover: CoverSelection = CoverSelection.NONE,
        ) {
            if (ExportJobs.active) return
            val intent = Intent(context, ExportService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROJECT_ID, projectId)
                putExtra(EXTRA_RESUME, resume)
                putExtra(EXTRA_RESOLUTION, settings.resolution.name)
                putExtra(EXTRA_FPS, settings.fps)
                putExtra(EXTRA_CODEC, settings.codec.name)
                putExtra(EXTRA_BITRATE, settings.bitrateMbps)
                putExtra(EXTRA_AUDIO, settings.audioKbps)
                putExtra(EXTRA_NAME, settings.name)
                putExtra(EXTRA_ENCODER, settings.encoder.name)
                putExtra(EXTRA_COVER_MS, cover.timeMs)
                putExtra(EXTRA_COVER_IMAGE, cover.imagePath)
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
