package com.mymd.app.edit

import com.mymd.app.model.Project
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Output short side; `null` means "keep the project size" (SPEC §13.1).
 *
 * 2160p/1440p are the CapCut `4K`/`2K` tiers (issue #72). A preset above the
 * project's own size is allowed — the sheet warns about it through
 * [upscaleWarning] instead of silently capping the choice.
 */
enum class ExportResolution(val label: String, val shortSide: Int?) {
    ORIGINAL("原始", null),
    P2160("4K", 2160),
    P1440("2K", 1440),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480),
}

/** Encoder family. [mime] is what `MediaCodecList` advertises for support checks. */
enum class ExportCodec(val mime: String) {
    H264("video/avc"),
    HEVC("video/hevc"),
}

/**
 * Which pipeline draws the export (issue #12b). [GL] composites through the
 * same [com.mymd.app.render.GlCompositor] as the preview, so exported frames
 * cannot drift from what the editor shows; [FFMPEG] is the compatibility path
 * for devices whose MediaCodec encoder cannot open a surface.
 */
enum class ExportEncoder(val label: String) {
    GL("GL（与预览一致）"),
    FFMPEG("兼容（ffmpeg）"),
}

/** Frame rates offered by the export sheet; `0` keeps the project frame rate. */
val EXPORT_FPS_OPTIONS = listOf(0, 24, 30, 60)

/**
 * Video bitrates in Mbps; `0` lets [ExportSettings.videoBitrateKbps] pick one.
 * 24/40 Mbps are the 2K/4K presets (issue #72): the auto estimate asks for
 * roughly 12/30 Mbps at 30 fps, so an explicit high tier needs headroom.
 */
val EXPORT_BITRATE_OPTIONS = listOf(0, 4, 8, 16, 24, 40)

/** Audio bitrates in kbps (SPEC §13.1). */
val EXPORT_AUDIO_OPTIONS = listOf(128, 192, 256)

/**
 * One export configuration, persisted on the project and reused as the
 * default for new projects. `fps == 0` (the default, 原始) follows the
 * project frame rate and `bitrateMbps == 0` means 自动; an explicit 24/30/60
 * or bitrate is only written when the user picks it.
 */
data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.P1080,
    val fps: Int = 0,
    val codec: ExportCodec = ExportCodec.H264,
    val bitrateMbps: Int = 8,
    val audioKbps: Int = 192,
    val name: String = "",
    /** Rendering pipeline; GL is the default so preview and export agree. */
    val encoder: ExportEncoder = ExportEncoder.GL,
)

/** Clamps loaded values to the options the sheet actually offers. */
fun ExportSettings.normalized(): ExportSettings = copy(
    // 0 is 原始: the default follows the project instead of a stale stored rate.
    fps = if (fps in EXPORT_FPS_OPTIONS) fps else 0,
    bitrateMbps = if (bitrateMbps in EXPORT_BITRATE_OPTIONS) bitrateMbps else 8,
    audioKbps = if (audioKbps in EXPORT_AUDIO_OPTIONS) audioKbps else 192,
)

/** Frame rate written to `-r`; the project fps when [fps] is `0`. */
fun ExportSettings.effectiveFps(project: Project): Int =
    if (fps > 0) fps else project.fps.coerceIn(1, 120)

/**
 * Output size for [projectWidth] x [projectHeight]. The requested preset sets
 * the *short* side so portrait and landscape projects both scale the same way,
 * and the long side follows the project aspect ratio.
 *
 * The preset is honoured even above the project size (issue #72): choosing 4K
 * for a 1080p project renders 2160p and [upscaleWarning] tells the user the
 * picture cannot gain detail. Only invalid project dimensions are clamped.
 */
fun ExportSettings.targetSize(projectWidth: Int, projectHeight: Int): Pair<Int, Int> {
    val width = projectWidth.coerceAtLeast(2)
    val height = projectHeight.coerceAtLeast(2)
    val shortSide = minOf(width, height)
    val requested = resolution.shortSide ?: return width to height
    val scale = requested.toDouble() / shortSide
    return evenRound(width * scale) to evenRound(height * scale)
}

/**
 * How much the preset enlarges the project's short side; 1.0 or below means
 * no upscaling. Used by the sheet to warn before a soft 4K export (issue #72).
 */
fun ExportSettings.upscaleFactor(projectWidth: Int, projectHeight: Int): Float {
    val shortSide = minOf(projectWidth, projectHeight).coerceAtLeast(1)
    val requested = resolution.shortSide ?: return 1f
    return requested.toFloat() / shortSide
}

/** True when the preset asks for more pixels than the project itself has. */
fun ExportSettings.wouldUpscale(projectWidth: Int, projectHeight: Int): Boolean =
    upscaleFactor(projectWidth, projectHeight) > 1.001f

/**
 * Warning shown under the preset row when [wouldUpscale]; null when the
 * export does not enlarge the frame.
 */
fun ExportSettings.upscaleWarning(projectWidth: Int, projectHeight: Int): String? {
    if (!wouldUpscale(projectWidth, projectHeight)) return null
    val (outWidth, outHeight) = targetSize(projectWidth, projectHeight)
    return "工程画面为 ${projectWidth}×${projectHeight}，导出 $outWidth×$outHeight 会放大画面；" +
        "清晰度不会提升，文件也会更大。"
}

/** Rounds to the nearest even value (yuv420p needs even dimensions). */
private fun evenRound(value: Double): Int =
    ((value / 2.0).roundToInt() * 2).coerceAtLeast(2)

/**
 * Encoder bitrate in kbps. An explicit [ExportSettings.bitrateMbps] wins;
 * `0` (自动) estimates from pixels x fps x 0.12 bits, clamped to 2–50 Mbps.
 * The ceiling leaves room for 4K (≈30 Mbps at 30 fps) and 4K60 (≈60 Mbps is
 * capped at 50), while 1080p keeps its familiar ≈7.5 Mbps estimate (issue #72).
 * HEVC gets 70% of the H.264 estimate because it compresses better.
 */
fun ExportSettings.videoBitrateKbps(project: Project): Int {
    if (bitrateMbps > 0) return bitrateMbps * 1000
    val (width, height) = targetSize(project.width, project.height)
    val rate = effectiveFps(project)
    val bitsPerSecond = width.toLong() * height * rate * 0.12
    // Clamp the H.264 baseline first, then take HEVC's share, so the codec
    // ratio (~70%) holds even for 4K projects that hit the 20 Mbps ceiling.
    val baseMbps = (bitsPerSecond / 1_000_000.0).coerceIn(MIN_AUTO_MBPS, MAX_AUTO_MBPS)
    val codecFactor = if (codec == ExportCodec.HEVC) 0.70 else 1.0
    return (baseMbps * codecFactor * 1000).roundToInt()
}

/**
 * The same rate in bits per second, which is the unit
 * `MediaFormat.KEY_BIT_RATE` expects (issue #12c). Feeding it kbps makes an
 * 8 Mbps request look like 8 kbps, and encoders clamp that up to their own
 * floor, so the file lands wherever the codec likes.
 */
fun ExportSettings.videoBitrateBps(project: Project): Int =
    videoBitrateKbps(project) * 1000

/** Total encoder bitrate (video + audio) the settings ask the file to hit. */
fun ExportSettings.expectedBitrateKbps(project: Project, hasAudio: Boolean): Int =
    videoBitrateKbps(project) + if (hasAudio) audioKbps else 0

/**
 * Rough output size in bytes at the *effective* bitrate: an explicit preset
 * or the auto estimate [videoBitrateKbps] resolves for this project, plus the
 * audio track. This is the number the sheet shows and the result page
 * compares with the finished file.
 */
fun ExportSettings.estimateBytes(
    project: Project,
    durationMs: Long,
    hasAudio: Boolean,
): Long {
    if (durationMs <= 0L) return 0L
    val totalKbps = expectedBitrateKbps(project, hasAudio).toLong()
    // kbps * ms / 8 == bytes.
    return totalKbps * durationMs / 8L
}

/** Deviation between an actual average kbps and [target] that warrants a warning. */
const val BITRATE_WARN_FRACTION = 0.30

/**
 * Deviation at which the encoder counts as having honoured the preset (issue
 * #12c). Below this the file is delivered as-is; above it the export is
 * re-encoded through the compatibility pipeline, which can pad a CBR stream.
 */
const val EXPORT_BITRATE_TOLERANCE_FRACTION = 0.15

/**
 * True when the requested rate was missed by more than
 * [EXPORT_BITRATE_TOLERANCE_FRACTION]. Both explicit presets and 自动
 * (`bitrateMbps == 0`) are checked: the auto value is the rate the sheet
 * promises and the result page reports, so a file far below it is just as
 * wrong as one that misses an explicit 8 Mbps.
 *
 * Needed because a MediaCodec encoder can silently be VBR-only: the emulator's
 * software H.264 encoder advertises VBR and undershoots static pictures no
 * matter what `KEY_BIT_RATE` says, so the measured file — not the codec format
 * — decides whether the preset was met.
 */
fun ExportSettings.missedBitrate(expectedKbps: Int, actualKbps: Int): Boolean =
    expectedKbps > 0 && actualKbps > 0 &&
        abs(actualKbps - expectedKbps) > expectedKbps * EXPORT_BITRATE_TOLERANCE_FRACTION

private const val MIN_AUTO_MBPS = 2.0
private const val MAX_AUTO_MBPS = 50.0
