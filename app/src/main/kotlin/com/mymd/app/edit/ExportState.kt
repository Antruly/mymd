package com.mymd.app.edit

import java.io.File
import org.json.JSONObject

/**
 * Where an export run currently is (issue #47). Persisted with the run so a
 * failure sheet can name the stage that broke and a retry can explain what it
 * will redo.
 */
enum class ExportStage(val label: String) {
    PREPARING("准备中"),
    DECODING("解码中"),
    ENCODING("编码中"),
    MUXING("封装中"),
}

/**
 * Persisted snapshot of one export attempt (`<project>.export.state`).
 *
 * [outputPath] and [audioPath] are what make a retry possible: the partial
 * MP4 is kept after an ENCODING/MUXING failure and the prepared AAC stream in
 * [audioPath] (a `work/` directory) lets the retry skip decode/mix/encode.
 *
 * Honest limitation: `MediaMuxer` cannot append to an existing file, so a
 * retry restarts the video encode from frame 0. Only the decoded/prepared
 * audio is reused; this is *not* a frame-exact resume.
 */
data class ExportState(
    val projectId: String,
    val stage: ExportStage,
    val outputPath: String,
    val audioPath: String?,
    val settings: ExportSettings,
    /** Duration of the export in ms; informational for the sheet. */
    val durationMs: Long = 0L,
    /** Poster frame choice for this run (issue #72). */
    val cover: CoverSelection = CoverSelection.NONE,
    /**
     * `work/` directory holding the finished segment files when the run was
     * split (issue #72). Null for a single-pass export.
     */
    val segmentDir: String? = null,
    /** Segments already encoded and still on disk; 0 when not segmented. */
    val segmentsDone: Int = 0,
    /** Total segments the timeline was split into; 0 when not segmented. */
    val segmentsTotal: Int = 0,
    /** True once [ExportStage.MUXING] started and a partial MP4 may exist. */
    val muxingStarted: Boolean = false,
    /** Wall clock of the last stage change, 0 before any stage ran. */
    val lastCompletedAt: Long = 0L,
    /** Why the last attempt stopped; null while running or after success. */
    val error: String? = null,
    /** Stage the failure happened in; null on success. */
    val failedStage: ExportStage? = null,
) {

    /**
     * Whether `从断点重试` can do better than a fresh run.
     *
     * Segmented runs (issue #72) resume from the last finished segment: any
     * segment directory with at least one completed file is enough. A
     * single-pass run still needs the partial MP4 and the prepared audio.
     */
    fun canResume(): Boolean {
        if (error == null) return false
        if (failedStage != ExportStage.ENCODING && failedStage != ExportStage.MUXING) return false
        if (segmentsTotal > 1 && segmentsDone > 0) {
            val dir = segmentDir?.let(::File)
            if (dir != null && dir.isDirectory) {
                val present = (0 until segmentsDone).count { index ->
                    File(dir, ExportSegments.fileName(index)).let {
                        it.isFile && it.length() > 0L
                    }
                }
                if (present > 0) return true
            }
        }
        if (!File(outputPath).isFile || File(outputPath).length() <= 0L) return false
        if (!audioPath.isNullOrBlank() && !File(audioPath).isDirectory) return false
        return true
    }

    fun encode(): String = JSONObject().apply {
        put("version", VERSION)
        put("projectId", projectId)
        put("stage", stage.name)
        put("outputPath", outputPath)
        audioPath?.let { put("audioPath", it) }
        put("settings", JSONObject().apply {
            put("resolution", settings.resolution.name)
            put("fps", settings.fps)
            put("codec", settings.codec.name)
            put("bitrateMbps", settings.bitrateMbps)
            put("audioKbps", settings.audioKbps)
            put("name", settings.name)
            put("encoder", settings.encoder.name)
        })
        put("durationMs", durationMs)
        put("cover", JSONObject().apply {
            put("timeMs", cover.timeMs)
            put("imagePath", cover.imagePath)
        })
        segmentDir?.let { put("segmentDir", it) }
        put("segmentsDone", segmentsDone)
        put("segmentsTotal", segmentsTotal)
        put("muxingStarted", muxingStarted)
        put("lastCompletedAt", lastCompletedAt)
        error?.let { put("error", it) }
        failedStage?.let { put("failedStage", it.name) }
    }.toString()

    companion object {
        private const val VERSION = 1

        /** Decodes a state file; null when the JSON is corrupt or incomplete. */
        fun decode(text: String, fallbackProjectId: String): ExportState? = runCatching {
            val root = JSONObject(text)
            val settingsJson = root.optJSONObject("settings") ?: JSONObject()
            fun <T : Enum<T>> enumOf(name: String?, values: Array<T>, default: T): T =
                values.firstOrNull { it.name == name } ?: default
            ExportState(
                projectId = root.optString("projectId").ifBlank { fallbackProjectId },
                stage = enumOf(
                    root.optString("stage"),
                    ExportStage.entries.toTypedArray(),
                    ExportStage.PREPARING,
                ),
                outputPath = root.optString("outputPath"),
                audioPath = root.optString("audioPath").ifBlank { null },
                settings = ExportSettings(
                    resolution = enumOf(
                        settingsJson.optString("resolution"),
                        ExportResolution.entries.toTypedArray(),
                        ExportResolution.P1080,
                    ),
                    fps = settingsJson.optInt("fps", 0),
                    codec = enumOf(
                        settingsJson.optString("codec"),
                        ExportCodec.entries.toTypedArray(),
                        ExportCodec.H264,
                    ),
                    bitrateMbps = settingsJson.optInt("bitrateMbps", 8),
                    audioKbps = settingsJson.optInt("audioKbps", 192),
                    name = settingsJson.optString("name"),
                    encoder = enumOf(
                        settingsJson.optString("encoder"),
                        ExportEncoder.entries.toTypedArray(),
                        ExportEncoder.GL,
                    ),
                ),
                durationMs = root.optLong("durationMs", 0L),
                cover = root.optJSONObject("cover")?.let { cover ->
                    CoverSelection(
                        timeMs = cover.optLong("timeMs", -1L),
                        imagePath = cover.optString("imagePath"),
                    )
                } ?: CoverSelection.NONE,
                segmentDir = root.optString("segmentDir").ifBlank { null },
                segmentsDone = root.optInt("segmentsDone", 0),
                segmentsTotal = root.optInt("segmentsTotal", 0),
                muxingStarted = root.optBoolean("muxingStarted", false),
                lastCompletedAt = root.optLong("lastCompletedAt", 0L),
                error = root.optString("error").ifBlank { null },
                failedStage = root.optString("failedStage").ifBlank { null }?.let { name ->
                    ExportStage.entries.firstOrNull { it.name == name }
                },
            )
        }.getOrNull()
    }
}
