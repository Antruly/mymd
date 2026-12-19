package com.mymd.app.ui.editor

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import android.util.Log
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FilterVintage
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.mymd.app.data.AppDirs
import com.mymd.app.data.ExportStateStore
import com.mymd.app.data.MediaRepository
import com.mymd.app.data.LutEntry
import com.mymd.app.data.LutImportResult
import com.mymd.app.data.LutStore
import com.mymd.app.data.DraftCover
import com.mymd.app.data.ProjectLoad
import com.mymd.app.data.ProjectStore
import com.mymd.app.data.VaultStore
import com.mymd.app.debug.PerfEntry
import com.mymd.app.debug.PerfLog
import com.mymd.app.audio.AudioAnalyzer
import com.mymd.app.audio.BeatAnalysis
import com.mymd.app.audio.BeatDetector
import com.mymd.app.audio.VoiceRecorder
import com.mymd.app.audio.VoiceRecordService
import com.mymd.app.edit.EditPlan
import com.mymd.app.edit.AudioMix
import com.mymd.app.edit.CoverSelection
import com.mymd.app.edit.CoverSource
import com.mymd.app.edit.EXPORT_AUDIO_OPTIONS
import com.mymd.app.edit.EXPORT_BITRATE_OPTIONS
import com.mymd.app.edit.EXPORT_FPS_OPTIONS
import com.mymd.app.edit.ExportCodec
import com.mymd.app.edit.ExportCover
import com.mymd.app.edit.ExportEncoder
import com.mymd.app.edit.ExportResolution
import com.mymd.app.edit.ExportSettings
import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.ExportState as PersistedExportState
import com.mymd.app.edit.FfmpegEditor
import com.mymd.app.edit.TimelineExportResult
import com.mymd.app.edit.TimelineExporter
import com.mymd.app.edit.estimateBytes
import com.mymd.app.edit.normalized
import com.mymd.app.edit.targetSize
import com.mymd.app.edit.upscaleWarning
import com.mymd.app.model.Beauty
import com.mymd.app.model.BeautyPreset
import com.mymd.app.model.BeatSliceOptions
import com.mymd.app.model.BlendMode
import com.mymd.app.model.CanvasBackground
import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.ChromaKey
import com.mymd.app.model.Clip
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.DenoisePreset
import com.mymd.app.model.EffectPreset
import com.mymd.app.model.FilterPreset
import com.mymd.app.model.LutRef
import com.mymd.app.model.clipEffectLabel
import com.mymd.app.model.isEffectItem
import com.mymd.app.model.EditorTool
import com.mymd.app.model.EditorToolRow
import com.mymd.app.model.EditorToolRows
import com.mymd.app.model.Keyframe
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MIN_CLIP_MS
import com.mymd.app.model.MAX_CLIP_SPEED
import com.mymd.app.model.MAX_FADE_MS
import com.mymd.app.model.MAX_TRACK_VOLUME
import com.mymd.app.model.MAX_TEXT_ANIM_MS
import com.mymd.app.model.MAX_ZOOM_PX_PER_SEC
import com.mymd.app.model.MIN_CLIP_SPEED
import com.mymd.app.model.Marker
import com.mymd.app.model.MaskShape
import com.mymd.app.model.MaskSpec
import com.mymd.app.model.MIN_TEXT_ANIM_MS
import com.mymd.app.model.MIN_ZOOM_PX_PER_SEC
import com.mymd.app.model.MAX_CURVE_SPEED
import com.mymd.app.model.REGULAR_MIN_SPEED
import com.mymd.app.model.REGULAR_MAX_SPEED
import com.mymd.app.model.MIN_CURVE_SPEED
import com.mymd.app.model.SpeedCurve
import com.mymd.app.model.SpeedPoint
import com.mymd.app.model.respeedCurveClip
import com.mymd.app.model.PIP_MAX_SCALE
import com.mymd.app.model.PIP_MIN_SCALE
import com.mymd.app.model.MediaItem
import com.mymd.app.model.MediaKind
import com.mymd.app.model.Project
import com.mymd.app.model.ProjectAspect
import com.mymd.app.model.StickerImportRules
import com.mymd.app.model.TextAnim
import com.mymd.app.model.TextEasing
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.currentAspect
import com.mymd.app.model.withAspect
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.DEFAULT_TRANSITION_MS
import com.mymd.app.model.MIN_TRANSITION_MS
import com.mymd.app.model.Transition
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionWindow
import com.mymd.app.model.VaultClipSupport
import com.mymd.app.model.VaultEntry
import com.mymd.app.model.VoicePreset
import com.mymd.app.model.addClip
import com.mymd.app.model.addClipToTrack
import com.mymd.app.model.addEffectItem
import com.mymd.app.model.addTrack
import com.mymd.app.model.addVideoClip
import com.mymd.app.model.applyBeatEdit
import com.mymd.app.model.beatBpmOf
import com.mymd.app.model.beatTimesForClip
import com.mymd.app.model.builtinStickerLabel
import com.mymd.app.model.clampPipAlpha
import com.mymd.app.model.clampPipTransform
import com.mymd.app.model.clearBeatMarkers
import com.mymd.app.model.defaultPipTransform
import com.mymd.app.model.defaultStickerTransform
import com.mymd.app.model.defaultTrackName
import com.mymd.app.model.deleteClip
import com.mymd.app.model.durationMs
import com.mymd.app.model.effectiveClipWindow
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.duplicateClip
import com.mymd.app.model.endMs
import com.mymd.app.model.isEffectTrack
import com.mymd.app.model.isStickerClip
import com.mymd.app.service.ExportJobs
import com.mymd.app.service.ExportService
import com.mymd.app.model.moveTrack
import com.mymd.app.model.moveVideoTrack
import com.mymd.app.model.reflowTracks
import com.mymd.app.model.respeedClip
import com.mymd.app.model.sourceSpanMs
import com.mymd.app.model.splitClipDetailed
import com.mymd.app.model.trackOf
import com.mymd.app.model.withBeatMarkersForClip
import com.mymd.app.model.batchAddTransitions
import com.mymd.app.model.batchDelete
import com.mymd.app.model.batchDuplicate
import com.mymd.app.model.batchSetMuted
import com.mymd.app.model.batchSetSpeed
import com.mymd.app.model.moveClipsBy
import com.mymd.app.model.moveClipToTrack
import com.mymd.app.model.selectedAdjacentPairs
import com.mymd.app.model.updateClip
import com.mymd.app.model.updateTrack
import com.mymd.app.model.videoClips
import com.mymd.app.media.WaveformCache
import com.mymd.app.ui.LocalAppState
import com.mymd.app.ui.Screen
import com.mymd.app.ui.components.AccentFab
import com.mymd.app.ui.components.AuroraBackground
import com.mymd.app.ui.components.BuiltinStickerPicker
import com.mymd.app.ui.components.ExportDialog
import com.mymd.app.ui.components.ExportState
import com.mymd.app.ui.components.GlassCard
import com.mymd.app.ui.components.GlassIconButton
import com.mymd.app.ui.components.GlassSlider
import com.mymd.app.ui.components.ImportedSticker
import com.mymd.app.ui.components.TextControls
import com.mymd.app.ui.components.TextPresetPanel
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.components.a11yNode
import com.mymd.app.ui.components.minTouchTarget
import com.mymd.app.ui.components.TextState
import com.mymd.app.ui.theme.ControlHeight
import com.mymd.app.ui.theme.FontSize
import com.mymd.app.ui.theme.IconSize
import com.mymd.app.ui.theme.Motion
import com.mymd.app.ui.theme.Palette
import com.mymd.app.ui.theme.Radii
import com.mymd.app.ui.theme.Spacing
import com.mymd.app.ui.util.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import com.mymd.app.render.ProxyInfo
import com.mymd.app.render.ProxyState
import com.mymd.app.render.ProxyStore
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import java.io.File
import java.util.Locale
import java.util.UUID

/** 20 minutes: longer projects get the once-per-session proxy warning (#22). */
private const val LONG_PROJECT_WARN_MS = 20L * 60L * 1000L

/** Image extensions: 色度抠图 only applies to video / PIP layers (#101). */
private val CHROMA_IMAGE_EXTENSIONS =
    setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")

/**
 * Secondary panels of the contextual tool row (issue #68). One enum drives
 * both the tool row and the panel host, so no screen hard-codes buttons.
 */
internal enum class EditorPanelKind(val title: String) {
    TEXT("文字"),
    STICKER("贴纸"),
    ADJUST("调节"),
    BLEND("混合"),
    MASK("蒙版"),
    AUDIO("音频"),
    RATIO("比例"),
    ANIMATION("动画"),
    /** 特效 / 滤镜 pickers (issue #84). */
    EFFECT("特效"),
    FILTER("滤镜"),
    /** 色度抠图 of a video / PIP clip (issue #101). */
    CHROMA("抠图"),
    /** 美颜 of a visual clip (issue #103). */
    BEAUTY("美颜"),
}

/** The pages of the 文字 / 贴纸 panel (issue #68; 花字 in issue #97). */
internal enum class TextPanelTab(val label: String) {
    STYLE("样式"),
    PRESET("花字"),
    ANIMATION("动画"),
    POSITION("位置"),
}

/** The pages of the 音频 panel (issues #104/#105/#106): 音量 / 变声 / 降噪 / 踩点 / 混音. */
internal enum class AudioPanelTab(val label: String) {
    VOLUME("音量"),
    VOICE("变声"),
    DENOISE("降噪"),
    BEAT("踩点"),
    MIXER("混音"),
}

/**
 * P1 multitrack editor: preview plays the video clips sequentially, the strip
 * edits their timing, text and stickers are overlaid live, and export produces
 * one ffmpeg pass that mirrors the preview. Autosaves after edits settle.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(projectId: String, repository: MediaRepository, vaultStore: VaultStore) {
    val context = LocalContext.current
    val appState = LocalAppState.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val store = remember { ProjectStore(File(context.filesDir, "projects")) }
    val playback = remember {
        TimelinePlayback(
            ExoPlayer.Builder(context).build().apply { repeatMode = ExoPlayer.REPEAT_MODE_OFF },
        )
    }
    // Second player for the PIP video track (issue #11); follows the same clock.
    val pipPlayback = remember { PipPlayback(context) }
    // GL is the default preview; 渲染测试 can switch back to ExoPlayer (#12a).
    var previewBackend by remember { mutableStateOf(PreviewBackendPrefs.read(context)) }
    var previewFps by remember { mutableIntStateOf(0) }
    // Missed vsyncs in the current GL play session (issue #22 stress run).
    var previewDroppedFrames by remember { mutableLongStateOf(0L) }
    // True while the GL preview decodes a generated proxy (issue #22).
    var proxyActive by remember { mutableStateOf(false) }
    // Warn once per editor session when a long project may use proxies.
    var longProjectWarned by remember { mutableStateOf(false) }
    // 掉帧提示 (SPEC §12): shown at most once per session when the preview
    // falls well below the project frame rate.
    var slowPreviewWarned by remember { mutableStateOf(false) }
    val exporter = remember { TimelineExporter() }
    val lutStore = remember { LutStore(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    var project by remember { mutableStateOf<Project?>(null) }
    // Benchmark timestamps for `PerfBench load_ms` (issue #109); read by the
    // perf script, never shown in the UI.
    val loadBenchStartNs = remember { longArrayOf(0L) }
    val loadBenchStoreMs = remember { doubleArrayOf(0.0) }
    // Staged unsaved version found on open; the user chooses 恢复上次编辑 (#107).
    var pendingRecovery by remember { mutableStateOf<Project?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }
    // Multi-select (issue #46): `multiSelect` turns on after a long press and
    // stays on until 取消/back/application. The id set mirrors the highlighted
    // clips; `selectedClipId` remains the anchor for the inspector and header.
    var multiSelect by remember { mutableStateOf(false) }
    var selectedClipIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchSpeedDialog by remember { mutableStateOf(false) }
    var batchSpeedValue by remember { mutableFloatStateOf(1f) }
    var addSheet by remember { mutableStateOf(false) }
    // 更多 on the primary tool row: 调节 / 比例 / 蒙版 / 混合 live here (#94).
    var moreSheet by remember { mutableStateOf(false) }
    var stickerSheetFor by remember { mutableStateOf<String?>(null) }
    var pendingStickerClipId by remember { mutableStateOf<String?>(null) }
    var longPressClip by remember { mutableStateOf<Clip?>(null) }
    var export by remember { mutableStateOf<ExportState?>(null) }
    var exportResult by remember { mutableStateOf<TimelineExportResult?>(null) }
    // Finished export offered in a snackbar with 打开 / 分享 (issue #48).
    var exportSaved by remember { mutableStateOf<File?>(null) }
    var exportSheet by remember { mutableStateOf(false) }
    // True while the GL pipeline owns the export (runs in ExportService).
    var glExport by remember { mutableStateOf(ExportJobs.active) }
    // Vault media pulled into this project (issue #24). Aliases are kept in
    // memory only so the inspector can still name an entry after it locks.
    val vaultUnlocked by vaultStore.unlocked.collectAsState()
    var vaultAliases by remember { mutableStateOf<Map<String, VaultEntry>>(emptyMap()) }
    var vaultNoticeShown by remember { mutableStateOf(false) }
    var cleanupDialogCount by remember { mutableIntStateOf(0) }
    val jobState by ExportJobs.state.collectAsState()
    val jobOutcome by ExportJobs.outcome.collectAsState()
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    // Immutable capability probe; drives the HEVC option and its fallback.
    val hevcSupported = remember { isHevcEncodingSupported() }
    var extracting by remember { mutableStateOf(false) }
    val trimShake = remember { Animatable(0f) }
    val history = remember { TimelineHistory(limit = 50) }
    // Bumped to recompose the toolbar's undo/redo enabled states.
    var historyVersion by remember { mutableIntStateOf(0) }
    // Snapshot taken when a continuous gesture (drag, typing) starts; the
    // finished state is recorded against it so the whole drag is one undo step.
    var editBaseline by remember { mutableStateOf<Project?>(null) }
    var trimDialog by remember { mutableStateOf<TrimDialogState?>(null) }
    var renameOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var showPlaybackStats by remember { mutableStateOf(false) }
    // `压测数据` overlay (issue #22b): latest local perf sample while the
    // diagnostics overlay is on. Never uploaded.
    var latestPerf by remember { mutableStateOf<PerfEntry?>(null) }
    // Keyframe interaction state (issue #14): the diamond under the inspector
    // and the property its curve panel edits.
    var keyframeSelection by remember { mutableStateOf<KeyframeSelection?>(null) }
    var keyframeProperty by remember { mutableStateOf<String?>(null) }
    var curvePanelOpen by remember { mutableStateOf(false) }
    // Clip-local time whose diamond dialog is open; the clip is looked up live
    // so the dialog always shows the current keys.
    var keyframeSheetAt by remember { mutableStateOf<Long?>(null) }
    // RMS envelopes for AUDIO clips, cached in `projects/<id>/waveform/`.
    var waveforms by remember { mutableStateOf<Map<String, FloatArray>>(emptyMap()) }
    // Per-clip source RMS for the 混音 panel / export loudness preflight (#106).
    var mixerRms by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var mixerRmsLoading by remember { mutableStateOf(false) }
    // 录音/配音 (issue #86). The take runs in a microphone foreground service;
    // its progress and result arrive through this in-process flow.
    val recorderState by VoiceRecorder.state.collectAsState()
    var recordSheetOpen by remember { mutableStateOf(false) }
    // Runtime microphone grant, refreshed when the editor resumes so a return
    // from system settings re-enables 录音 without restarting the app.
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    // True after the user declined the request: the 录音 entry stays disabled
    // and shows a 去设置 hint instead of asking again.
    var recordDenied by remember { mutableStateOf(false) }
    // Rationale dialog shown before the first system permission prompt.
    var recordRationale by remember { mutableStateOf(false) }
    // Transition picker for the join before one clip (issue #16), and the
    // action sheet opened by long-pressing an existing badge.
    var transitionSheetFor by remember { mutableStateOf<String?>(null) }
    var transitionActionsFor by remember { mutableStateOf<String?>(null) }
    // 踩点 2.0 (issues #20/#105): analysis results for this session; beat
    // markers themselves are persisted in Project.markers. `beatTransitionKind`
    // is the optional transition selected for the next one-click slice.
    var beatAnalyses by remember { mutableStateOf<Map<String, BeatAnalysis>>(emptyMap()) }
    var beatTransitionKind by remember { mutableStateOf<String?>(null) }
    var analysingBeats by remember { mutableStateOf(false) }
    // 大触控模式 (EDITOR-SPEC §16, issue #23b): larger clip minimums and
    // lanes; read from shared prefs so the 设置 switch takes effect on return.
    var largeTouch by remember { mutableStateOf(EditorPrefs.largeTouch(context)) }
    // Missing-source detection by clip id (issue #23b §1). A clip is missing
    // only when it has a source path that no longer resolves to a file.
    var missingClipIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Clip whose 重新定位 sheet is open.
    var relinkClipId by remember { mutableStateOf<String?>(null) }
    // Wall-clock start of the running export, for the local perf log.
    var exportStartedAt by remember { mutableStateOf(0L) }
    // Contextual tool row + secondary panel (issue #68). `panelKind` null
    // means closed; `lastPanelKind` keeps the exiting panel's content alive
    // during its 220 ms slide-out.
    var panelKind by remember { mutableStateOf<EditorPanelKind?>(null) }
    var lastPanelKind by remember { mutableStateOf(EditorPanelKind.ADJUST) }
    // 吸管取色 active in the 抠图 panel (issue #101).
    var chromaPicking by remember { mutableStateOf(false) }
    var panelFraction by remember { mutableFloatStateOf(0.5f) }
    var textPanelTab by remember { mutableStateOf(TextPanelTab.STYLE) }
    // 音频 panel page (issue #104): 音量 / 变声 / 降噪.
    var audioPanelTab by remember { mutableStateOf(AudioPanelTab.VOLUME) }
    // Imported LUTs shown in the 滤镜 picker; refreshed after an import (issue #84).
    var importedLuts by remember { mutableStateOf<List<LutEntry>>(emptyList()) }
    var lutImporting by remember { mutableStateOf(false) }
    // SAF uri delivered to [lutImportLauncher]; the callback closes over
    // `importLut`, which is defined later in the composition.
    // A picked `.cube` uri; cleared once the import has read it.
    var pendingLutUri by remember { mutableStateOf<Uri?>(null) }
    // Loaded once so an existing library shows without opening the picker.
    LaunchedEffect(Unit) {
        importedLuts = withContext(Dispatchers.IO) { lutStore.list() }
    }
    // Single-clip 变速 dialog opened from the clip tool row. Issue #70 adds a
    // 曲线 tab with its own draft curve; the dialog only commits on 应用.
    var clipSpeedTarget by remember { mutableStateOf<String?>(null) }
    var clipSpeedValue by remember { mutableFloatStateOf(1f) }
    var clipSpeedCurve by remember { mutableStateOf(SpeedCurve.DEFAULT) }
    var clipSpeedCurveTab by remember { mutableStateOf(false) }
    var speedCurveLive by remember { mutableStateOf("1.0x") }

    suspend fun loadProject() {
        val benchStarted = System.nanoTime()
        loading = true
        beatAnalyses = emptyMap()
        beatTransitionKind = null
        pendingRecovery = null
        val saved = withContext(Dispatchers.IO) { store.load(projectId) }
        val staged = if (saved != null) {
            withContext(Dispatchers.IO) { store.pendingRecovery(projectId) }
        } else {
            null
        }
        if (staged != null) pendingRecovery = staged
        val loaded = if (saved != null) {
            ProjectLoad(saved, false)
        } else {
            withContext(Dispatchers.IO) { store.loadWithRecovery(projectId) }
        }
        project = loaded?.project
        loadBenchStoreMs[0] = (System.nanoTime() - benchStarted) / 1_000_000.0
        loading = false
        if (loaded != null) {
            history.reset(loaded.project)
            historyVersion++
            // Restore the zoom first so the strip's own restore is a no-op,
            // then seek the playhead to where the project was left.
            playback.seek(loaded.project, loaded.project.playheadMs)
            if (loaded.recovered) {
                scope.launch { snackbarHostState.showSnackbar("已恢复上次编辑") }
            }
            // A failed run that left its partial file behind survives a
            // process death (issue #47); offer `从断点重试` on reopening.
            val persisted = withContext(Dispatchers.IO) {
                ExportStateStore(store).load(loaded.project.id)
            }
            if (persisted != null && !ExportJobs.active) {
                val stateStore = ExportStateStore(store)
                val interrupted = if (persisted.error == null) {
                    // No error means the process died mid-run: record the stage
                    // it reached so the sheet can name it and offer a retry.
                    stateStore.markFailed(
                        persisted,
                        persisted.stage,
                        "导出被中断（应用进程结束），可从未完成的文件重试",
                    ).also { state -> runCatching { stateStore.save(state) } }
                } else {
                    persisted
                }
                if (interrupted.canResume()) {
                    export = ExportState(
                        running = false,
                        fraction = 0f,
                        label = "",
                        error = interrupted.error,
                        stage = interrupted.failedStage ?: interrupted.stage,
                        canRetry = true,
                        segmented = interrupted.segmentsTotal > 1,
                        lastCompletedAt = interrupted.lastCompletedAt,
                    )
                } else {
                    // Nothing worth resuming (interrupted before muxing, or the
                    // partial file is gone): drop the stale bookkeeping.
                    withContext(Dispatchers.IO) {
                        interrupted.outputPath.takeIf { it.isNotBlank() }
                            ?.let { runCatching { File(it).delete() } }
                        interrupted.audioPath?.let { path ->
                            runCatching { File(path).deleteRecursively() }
                        }
                        stateStore.clear(loaded.project.id)
                    }
                }
            }
        }
    }

    LaunchedEffect(projectId) {
        loadBenchStartNs[0] = System.nanoTime()
        loadProject()
    }

    // Once the project and its first UI frame are on screen, log the load
    // timing for the 30-minute benchmark script (issue #109).
    LaunchedEffect(loading, project?.id) {
        val loaded = project
        if (loading || loaded == null || loadBenchStartNs[0] <= 0L) return@LaunchedEffect
        withFrameNanos { }
        val totalMs = (System.nanoTime() - loadBenchStartNs[0]) / 1_000_000.0
        Log.i(
            "PerfBench",
            String.format(
                Locale.US,
                "load_ms=%.1f store_ms=%.1f project=%s clips=%d",
                totalMs,
                loadBenchStoreMs[0],
                loaded.id,
                loaded.tracks.sumOf { it.clips.size },
            ),
        )
        loadBenchStartNs[0] = 0L
    }

    // Referenced sources can disappear between sessions (moved, or the SAF
    // copy was cleaned). Re-check off the main thread whenever the set of
    // paths changes; text and sticker clips have no source and are skipped.
    val sourcePathsKey = project?.tracks
        ?.flatMap { it.clips }
        ?.filter { it.sourcePath.isNotBlank() }
        ?.joinToString("|") { "${it.id}:${it.sourcePath}" }
        .orEmpty()
    LaunchedEffect(project?.id, sourcePathsKey) {
        val loaded = project ?: return@LaunchedEffect
        val paths = loaded.tracks.flatMap { it.clips }
            .filter { it.sourcePath.isNotBlank() }
            .associate { it.id to it.sourcePath }
        missingClipIds = withContext(Dispatchers.IO) {
            paths.filterValues { path -> !File(path).isFile }.keys.toSet()
        }
    }

    // Waveforms are re-decoded only when an AUDIO clip's source window moves;
    // the cache in `waveform/<clipId>.json` then wins on later recompositions.
    val waveformKey = project?.tracks
        ?.filter { it.kind == TrackKind.AUDIO }
        ?.flatMap { it.clips }
        ?.joinToString("|") { "${it.id}:${it.sourcePath}:${it.inMs}:${it.outMs}" }
        .orEmpty()
    LaunchedEffect(project?.id, waveformKey) {
        val loaded = project ?: return@LaunchedEffect
        val clips = loaded.tracks.filter { it.kind == TrackKind.AUDIO }.flatMap { it.clips }
        if (clips.isEmpty()) {
            waveforms = emptyMap()
            return@LaunchedEffect
        }
        val cache = WaveformCache(store.projectDir(loaded.id))
        waveforms = withContext(Dispatchers.IO) {
            clips.mapNotNull { clip ->
                runCatching { cache.get(clip) }.getOrNull()?.let { clip.id to it }
            }.toMap()
        }
    }

    // Loudness estimate (#106) is loaded lazily only while the 混音 panel or
    // export sheet is visible. Same WaveformCache envelopes as the strip.
    val mixerOpen = panelKind == EditorPanelKind.AUDIO && audioPanelTab == AudioPanelTab.MIXER
    val mixerSourceKey = project?.let { p ->
        AudioMix.mixerClips(p).joinToString("|") {
            "${it.id}:${it.sourcePath}:${it.inMs}:${it.outMs}"
        }
    }.orEmpty()
    LaunchedEffect(project?.id, mixerSourceKey, mixerOpen, exportSheet) {
        if (!mixerOpen && !exportSheet) return@LaunchedEffect
        val loaded = project ?: return@LaunchedEffect
        val clips = AudioMix.mixerClips(loaded)
        if (clips.isEmpty()) {
            mixerRms = emptyMap()
            mixerRmsLoading = false
            return@LaunchedEffect
        }
        mixerRmsLoading = true
        val cache = WaveformCache(store.projectDir(loaded.id))
        mixerRms = withContext(Dispatchers.IO) {
            clips.mapNotNull { clip ->
                runCatching { cache.get(clip) }.getOrNull()?.let { points ->
                    clip.id to AudioMix.rmsOfEnvelope(points)
                }
            }.toMap()
        }
        mixerRmsLoading = false
    }

    // Persist the playhead without putting it in the project state: that would
    // re-identify the project every frame and re-sync playback needlessly.
    // Structural autosave attaches the live playhead, and a 2 s tick keeps
    // long playback sessions recoverable (spec §14).
    val playheadSnapshot = project
    LaunchedEffect(playheadSnapshot?.id, playback.playing) {
        if (playheadSnapshot == null) return@LaunchedEffect
        while (true) {
            delay(2_000L)
            val snap = project ?: continue
            val position = playback.playheadMs
            if (pendingRecovery != null) continue
            withContext(Dispatchers.IO) {
                runCatching { store.savePlayhead(snap.id, position) }
            }
        }
    }

    fun refreshPlayback() {
        project?.let { playback.resync(it) }
    }

    fun showToast(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    /**
     * Registers a finished export with the system scanner and surfaces the
     * 打开 / 分享 snackbar (issue #48). Called only after the exporter has
     * completed its final rename/faststart pass, so the scan sees the file the
     * user will actually keep.
     */
    fun publishExport(file: File?) {
        if (file == null || !file.isFile) return
        repository.registerExport(file)
        exportSaved = file
    }

    /** Opens a finished export in the normal player. */
    fun openExport(file: File) {
        exportSaved = null
        scope.launch {
            val item = withContext(Dispatchers.IO) {
                MediaItem(
                    file = file,
                    name = file.name,
                    sizeBytes = file.length(),
                    durationMs = repository.durationMs(file),
                    isVideo = true,
                    addedAt = file.lastModified(),
                    kind = MediaKind.VIDEO,
                )
            }
            appState.go(Screen.Player(item))
        }
    }

    /** Shares a finished export through the app's FileProvider. */
    fun shareExport(file: File) {
        exportSaved = null
        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        }.getOrNull()
        if (uri == null) {
            showToast("分享失败")
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(chooser) }
            .onFailure { showToast("没有可用的分享应用") }
    }

    /** Appends one local perf sample; filesDir only, never uploaded. */
    fun logPerf(exportMs: Long = 0L, encoder: String = "") {
        val current = project ?: return
        val entry = PerfEntry(
            ts = System.currentTimeMillis(),
            project = current.name,
            previewBackend = previewBackend.name,
            fpsAvg = if (previewBackend == PreviewBackend.GL) previewFps else 0,
            droppedFrames = previewDroppedFrames,
            exportMs = exportMs,
            exportEncoder = encoder,
            memoryMb = PerfLog.memoryMb(),
            pssMb = PerfLog.processPssMb(),
        )
        scope.launch(Dispatchers.IO) {
            runCatching { PerfLog.forContext(context).append(entry) }
        }
    }

    // One preview sample per editor session, once the backend is known.
    LaunchedEffect(project?.id) {
        if (project == null) return@LaunchedEffect
        delay(2_500L)
        logPerf()
    }

    // While the `压测数据` overlay is on, append a local sample every 10 s and
    // show the newest one. This is the same perf.log the 诊断信息 screen reads.
    LaunchedEffect(playback.debugDiagnostics, project?.id) {
        if (!playback.debugDiagnostics || project == null) {
            latestPerf = null
            return@LaunchedEffect
        }
        logPerf()
        latestPerf = withContext(Dispatchers.IO) {
            PerfLog.forContext(context).tail(1).lastOrNull()
        }
        while (true) {
            delay(10_000L)
            if (project == null) break
            logPerf()
            latestPerf = withContext(Dispatchers.IO) {
                PerfLog.forContext(context).tail(1).lastOrNull()
            }
        }
    }

    /** Opens the rename dialog from the header title. */
    fun beginRename() {
        val current = project ?: return
        renameText = current.name
        renameOpen = true
    }

    fun commitRename() {
        val base = project ?: return
        val name = ProjectStore.sanitiseName(renameText)
        renameOpen = false
        if (name == base.name) return
        val next = base.copy(name = name)
        project = next
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { store.save(next) } }
        }
    }

    /**
     * Applies a one-shot edit and pushes it onto the undo stack. Use
     * [beginEdit]/[finishEdit] around continuous changes instead.
     */
    fun commitEdit(change: (Project) -> Project) {
        val base = project ?: return
        val next = change(base)
        if (next == base) return
        project = next
        // Playhead/zoom/ratio-only changes are UI state and never undoable
        // (issue #23b §3). Selection lives outside Project already.
        if (EditorChecks.isUndoableChange(base, next)) {
            history.record(next, previous = base)
            historyVersion++
        }
        refreshPlayback()
    }

    /** Remembers the pre-gesture project; the drag itself edits state freely. */
    fun beginEdit() {
        if (editBaseline == null) editBaseline = project
    }

    /** Records everything since [beginEdit] as one undo step. */
    fun finishEdit() {
        val base = editBaseline ?: return
        editBaseline = null
        val now = project ?: return
        if (now != base && EditorChecks.isUndoableChange(base, now)) {
            history.record(now, previous = base)
            historyVersion++
        }
    }

    /** Applies an undo/redo result, keeping playback and selection consistent. */
    fun restore(next: Project) {
        project = next
        if (next.tracks.none { track -> track.clips.any { it.id == selectedClipId } }) {
            selectedClipId = null
        }
        // Undo/redo may drop clips that were selected; drop their ids too (#46).
        if (multiSelect) {
            val live = next.tracks.flatMap { track -> track.clips }.map { it.id }.toSet()
            selectedClipIds = selectedClipIds intersect live
            if (selectedClipIds.isEmpty()) multiSelect = false
        }
        historyVersion++
        refreshPlayback()
    }

    fun undo(showToast: Boolean = true) {
        val previous = history.undo() ?: return
        restore(previous)
        if (showToast) showToast("已撤销")
    }

    fun redo(showToast: Boolean = true) {
        val next = history.redo() ?: return
        restore(next)
        if (showToast) showToast("已重做")
    }

    /** Destructive edits offer a 5 s `撤销` snackbar action (spec §5.4). */
    fun showUndoable(message: String) {
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "撤销",
                withDismissAction = true,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) undo(showToast = false)
        }
    }

    /** Leaves multi-select, dropping every highlight (issue #46). */
    fun clearMultiSelect() {
        multiSelect = false
        selectedClipIds = emptySet()
    }

    /** Long-press entry point: the pressed clip becomes the first selection. */
    fun enterMultiSelect(clip: Clip) {
        playback.pause()
        multiSelect = true
        selectedClipIds = setOf(clip.id)
        selectedClipId = clip.id
    }

    /** Tap in multi-select mode: add or remove one clip; empty exits. */
    fun toggleMultiSelection(clip: Clip) {
        val next = if (clip.id in selectedClipIds) {
            selectedClipIds - clip.id
        } else {
            selectedClipIds + clip.id
        }
        selectedClipIds = next
        if (next.isEmpty()) {
            multiSelect = false
        } else {
            selectedClipId = clip.id
        }
    }

    /** `全选(当前轨)`: adds every clip on the anchor clip's track. */
    fun selectAllOnCurrentTrack() {
        val base = project ?: return
        if (!multiSelect) return
        val track = selectedClipIds.firstNotNullOfOrNull { base.trackOf(it) }
            ?: selectedClipId?.let { base.trackOf(it) }
            ?: return
        if (track.clips.isEmpty()) return
        selectedClipIds = selectedClipIds + track.clips.map { it.id }
        selectedClipId = track.clips.last().id
    }

    /**
     * Applies one batch as a single project value, so [commitEdit] records one
     * undo entry for the whole selection, then leaves multi-select.
     */
    fun applyBatch(message: String, undoable: Boolean = false, change: (Project) -> Project) {
        val base = project ?: return
        val next = change(base)
        if (next == base) {
            showToast("没有可应用的变化")
            return
        }
        commitEdit { next }
        clearMultiSelect()
        refreshPlayback()
        if (undoable) showUndoable(message) else showToast(message)
    }

    /** Drag of any selected clip moves the whole selection by the same delta. */
    fun moveSelectionBy(deltaMs: Long) {
        val base = project ?: return
        if (selectedClipIds.isEmpty()) return
        project = base.moveClipsBy(selectedClipIds, deltaMs)
        refreshPlayback()
    }

    /** Back: multi-select exits first, otherwise the editor saves and leaves. */
    fun handleBack() {
        if (multiSelect) {
            clearMultiSelect()
            refreshPlayback()
            return
        }
        playback.pause()
        val snapshot = project
        val position = playback.playheadMs
        if (snapshot != null && pendingRecovery == null) {
            scope.launch(Dispatchers.IO) {
                runCatching { store.save(snapshot.copy(playheadMs = position)) }
                runCatching { DraftCover.ensureCover(snapshot, store.projectDir(snapshot.id)) }
            }
        }
        appState.back()
    }

    // System back leaves multi-select first (issue #46), never the editor.
    BackHandler(enabled = multiSelect) { clearMultiSelect() }
    // Back closes the secondary panel before leaving the screen (issue #68).
    // Declared after the multi-select handler so it wins while both apply.
    BackHandler(enabled = panelKind != null) {
        panelKind = null
        chromaPicking = false
    }

    /** Splits [clip] at the playhead, or toasts when the position is invalid. */
    fun splitClip(clip: Clip) {
        val base = project ?: return
        val atMs = playback.playheadMs
        val (next, rightId, dropped) = base.splitClipDetailed(
            clip.id,
            atMs,
            UUID.randomUUID().toString(),
        )
        if (rightId == null) {
            showToast("播放头不在可分割的位置")
            return
        }
        commitEdit { next }
        selectedClipId = rightId
        refreshPlayback()
        if (dropped > 0) showUndoable("已裁剪 $dropped 个关键帧") else showUndoable("已分割")
    }

    /** Toolbar `分割`: the selected clip, else every clip crossing the playhead. */
    fun splitAtPlayhead() {
        val base = project ?: return
        val atMs = playback.playheadMs
        val selected = base.tracks.flatMap { it.clips }.firstOrNull { it.id == selectedClipId }
        if (selected != null) {
            splitClip(selected)
            return
        }
        // No selection: split every clip crossing the playhead, on the track
        // holding the playhead clip when there is one, else across tracks.
        val crossing = base.tracks.flatMap { track ->
            track.clips.filter { atMs > it.timelineStartMs && atMs < it.endMs() }
        }
        if (crossing.isEmpty()) {
            showToast("播放头不在可分割的位置")
            return
        }
        var next = base
        var lastRight: String? = null
        var dropped = 0
        crossing.forEach { clip ->
            val (after, rightId, lost) = next.splitClipDetailed(
                clip.id,
                atMs,
                UUID.randomUUID().toString(),
            )
            if (rightId != null) {
                next = after
                lastRight = rightId
                dropped += lost
            }
        }
        if (next == base) {
            showToast("播放头不在可分割的位置")
            return
        }
        commitEdit { next }
        selectedClipId = lastRight
        refreshPlayback()
        showUndoable(if (dropped > 0) "已裁剪 $dropped 个关键帧" else "已分割")
    }

    fun deleteClip(clip: Clip) {
        val base = project ?: return
        val next = base.deleteClip(clip.id, ripple = base.rippleDelete)
        if (next == base) return
        commitEdit { next }
        if (selectedClipId == clip.id) selectedClipId = null
        refreshPlayback()
        showUndoable(if (base.rippleDelete) "已删除并闭合空隙" else "已删除片段")
    }

    fun duplicateClip(clip: Clip) {
        val base = project ?: return
        val id = UUID.randomUUID().toString()
        val (next, newId) = base.duplicateClip(clip.id, id)
        if (newId == null) return
        commitEdit { next.reflowTracks() }
        selectedClipId = id
        refreshPlayback()
        showToast("已复制片段")
    }

    /**
     * `分析节拍`: decodes the clip's audio off the main thread and persists
     * the detected beat points as project markers (issue #105). Video clips
     * are analysed through their own audio track; silent media surfaces the
     * decoder error as a toast.
     */
    fun analyseBeats(clip: Clip) {
        if (analysingBeats) return
        analysingBeats = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { AudioAnalyzer.analyse(clip) }
            }
            analysingBeats = false
            val analysis = outcome.getOrNull()
            if (analysis == null) {
                showToast("无法读取该片段的音频")
                return@launch
            }
            beatAnalyses = beatAnalyses + (clip.id to analysis)
            val base = project ?: return@launch
            val live = base.tracks.flatMap { it.clips }.firstOrNull { it.id == clip.id } ?: clip
            val next = base.withBeatMarkersForClip(live.id, analysis.timelineBeatsMs)
            if (next != base) commitEdit { _ -> next }
            if (analysis.timelineBeatsMs.isEmpty()) {
                showToast("未检测到节拍")
            } else {
                showToast("已生成 ${analysis.timelineBeatsMs.size} 个节拍标记并保存到工程")
            }
        }
    }

    /**
     * `一键按节拍切片` (issue #105): one commit, so one undo entry. Slices the
     * selected clip's range at the detected beats, persists its markers, and
     * optionally adds beat transitions (0.2 s, clamped/skipped per join) and
     * the RenderPlan zoom pulse. Low-confidence tracks are not auto-sliced
     * (EDITOR-SPEC §11).
     */
    fun sliceAtBeats(clip: Clip, analysis: BeatAnalysis?) {
        val base = project ?: return
        val live = base.tracks.flatMap { it.clips }.firstOrNull { it.id == clip.id } ?: clip
        if (analysis != null && analysis.confidence < BeatDetector.MIN_CONFIDENCE) {
            showToast("节拍不明显，建议手动调整")
            return
        }
        val (startMs, endMs) = base.effectiveClipWindow(live.id)
            ?: (live.timelineStartMs to live.endMs())
        val persisted = base.beatTimesForClip(live.id)
        val effectiveAnalysis = analysis?.let { result ->
            val offset = startMs - live.timelineStartMs
            result.timelineBeatsMs
                .filter { it > live.timelineStartMs && it < live.endMs() }
                .map { it + offset }
        }.orEmpty()
        val beats = persisted.ifEmpty { effectiveAnalysis }
        val cuts = beats.filter { atMs ->
            atMs - startMs >= MIN_CLIP_MS && endMs - atMs >= MIN_CLIP_MS
        }
        if (cuts.isEmpty()) {
            showToast("没有可用的切分点")
            return
        }
        val trackKind = base.trackOf(live.id)?.kind
        val options = BeatSliceOptions(
            transitionKind = beatTransitionKind?.takeIf { trackKind == TrackKind.VIDEO },
            transitionMs = BeatSliceOptions.DEFAULT_BEAT_TRANSITION_MS,
            pulse = base.beatPulse,
        )
        val next = base.applyBeatEdit(live.id, beats, options)
        if (next == base) {
            showToast("没有可应用的节拍编辑")
            return
        }
        commitEdit { _ -> next }
        refreshPlayback()
        val transitioned = next.trackOf(live.id)?.clips?.count { piece ->
            piece.timelineStartMs >= live.timelineStartMs &&
                piece.timelineStartMs < live.endMs() &&
                piece.transitionIn != null
        } ?: 0
        val message = buildString {
            append("已按节拍切分为 ${cuts.size + 1} 段")
            if (transitioned > 0) append(" · 节拍转场 $transitioned 处")
            if (next.beatPulse) append(" · 缩放脉冲")
        }
        showUndoable(message)
    }

    /** Clears all persisted beat markers and turns the zoom pulse off (#105). */
    fun clearAllBeatMarkers() {
        val base = project ?: return
        val next = base.clearBeatMarkers()
        if (next == base) {
            showToast("没有节拍标记")
            return
        }
        commitEdit { _ -> next }
        refreshPlayback()
        showToast("已清除节拍标记")
    }

    /**
     * `◆` on an inspector row: adds the property's value at the playhead or
     * removes the key already there (EDITOR-SPEC §8.2).
     */
    fun toggleKeyframe(clip: Clip, property: String) {
        val localMs = KeyframeEval.keyframeMsAt(clip, playback.playheadMs)
        val result = KeyframeEval.toggleKeyframe(clip, property, localMs)
        commitEdit { p -> p.updateClip(clip.id) { it.copy(keyframes = result.keyframes) } }
        if (result.added) {
            keyframeSelection = KeyframeSelection(clip.id, localMs)
            keyframeProperty = property
            keyframeSheetAt = null
        } else if (keyframeSelection?.clipId == clip.id &&
            keyframeSelection?.atMs == localMs &&
            KeyframeEval.keyframesAt(clip.copy(keyframes = result.keyframes), localMs).isEmpty()
        ) {
            keyframeSelection = null
            keyframeSheetAt = null
        }
        showToast(if (result.added) "已添加关键帧" else "已删除")
    }

    /** Drags one control point of the curve panel; one undo step per drag. */
    fun dragCurvePoint(
        clip: Clip,
        property: String,
        fromMs: Long,
        toMs: Long,
        value: Float,
    ) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        project = base.updateClip(clip.id) { c ->
            c.copy(
                keyframes = KeyframeEval.updateKey(c, property, fromMs, toMs, value),
            )
        }
        val moved = KeyframeEval.snapKeyframeMs(toMs)
            .coerceIn(0L, KeyframeEval.clipSpanMs(clip))
        if (keyframeSelection?.clipId == clip.id && keyframeSelection?.atMs == fromMs) {
            keyframeSelection = keyframeSelection?.copy(atMs = moved)
        }
        refreshPlayback()
    }

    /** The pair at the join before [clipId], previous first, or null. */
    fun joinPair(clipId: String): Pair<Clip, Clip>? {
        val base = project ?: return null
        val track = base.trackOf(clipId) ?: return null
        val sorted = track.clips.sortedBy { it.timelineStartMs }
        val index = sorted.indexOfFirst { it.id == clipId }
        if (index <= 0) return null
        val prev = sorted[index - 1]
        val incoming = sorted[index]
        return if (TransitionWindow.isAdjacent(prev, incoming)) prev to incoming else null
    }

    /**
     * Writes the transition before [incoming], clamping the duration to the
     * 0.2–2 s range and half the shorter neighbour (spec §9). Invalid values
     * are adjusted with a toast rather than rejected silently.
     */
    fun applyTransition(incoming: Clip, kind: String, durationMs: Int) {
        val pair = joinPair(incoming.id)
        if (pair == null) {
            showToast("两段片段需要相邻")
            return
        }
        val (prev, next) = pair
        val requested = Transition(kind, durationMs)
        val clamped = TransitionWindow.clamp(prev, next, requested)
        if (clamped == null) {
            showToast("两段太短，各至少需要 0.4 秒")
            return
        }
        if (clamped.durationMs != requested.durationMs) {
            showToast("时长已调整为 ${formatTransitionSeconds(clamped.durationMs)} 秒")
        }
        commitEdit { p -> p.updateClip(next.id) { it.copy(transitionIn = clamped) } }
        transitionSheetFor = null
        refreshPlayback()
    }

    /**
     * 「应用到全部」 (issue #100): writes the chosen kind and duration at every
     * adjacent join of every video track, clamping per pair. One undo entry.
     */
    fun applyTransitionToAll(kind: String, durationMs: Int) {
        val base = project ?: return
        val requested = Transition(kind, durationMs)
        var next = base
        var count = 0
        base.tracks.filter { it.kind == TrackKind.VIDEO }.forEach { track ->
            val sorted = track.clips.sortedBy { it.timelineStartMs }
            for (index in 1 until sorted.size) {
                val prev = sorted[index - 1]
                val incoming = sorted[index]
                if (!TransitionWindow.isAdjacent(prev, incoming)) continue
                val clamped = TransitionWindow.clamp(prev, incoming, requested) ?: continue
                val currentId = incoming.id
                next = next.updateClip(currentId) { it.copy(transitionIn = clamped) }
                count++
            }
        }
        if (count == 0) {
            showToast("没有可添加转场的相邻片段")
            return
        }
        commitEdit { _ -> next }
        transitionSheetFor = null
        refreshPlayback()
        showToast("已应用到 $count 处")
    }

    /** Removes the transition before [clipId] (long-press → 删除). */
    fun removeTransition(clipId: String) {
        commitEdit { p -> p.updateClip(clipId) { it.copy(transitionIn = null) } }
        transitionActionsFor = null
        transitionSheetFor = null
        refreshPlayback()
        showToast("已删除转场")
    }

    val pickStickerImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pendingStickerClipId
        pendingStickerClipId = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                repository.importSticker(uri, store.assetsDir(projectId))
            }
            val path = result.path
            if (path == null) {
                snackbarHostState.showSnackbar(
                    result.reason ?: StickerImportRules.REASON_READ,
                )
                return@launch
            }
            if (result.animated) {
                // The file on disk is now a still PNG; say so explicitly.
                snackbarHostState.showSnackbar(StickerImportRules.ANIMATED_NOTE)
            }
            if (target != null) {
                commitEdit { p ->
                    p.updateClip(target) {
                        it.copy(
                            stickerPath = path,
                            stickerAsset = null,
                            stickerAnimated = result.animated,
                        )
                    }
                }
            } else {
                val base = project ?: return@launch
                val clip = newStickerClip(
                    base,
                    playback.playheadMs,
                    stickerPath = path,
                    animated = result.animated,
                )
                commitEdit { p -> p.addClip(TrackKind.STICKER, clip) }
                selectedClipId = clip.id
                refreshPlayback()
            }
        }
    }

    // Mirrors the foreground export service into the blocking dialog. Locking
    // the screen or recreating the activity does not lose progress (#12b).
    LaunchedEffect(jobState, glExport) {
        if (!glExport) return@LaunchedEffect
        val job = jobState ?: return@LaunchedEffect
        export = ExportState(
            running = job.running,
            fraction = job.fraction,
            label = job.label,
            stage = job.stage,
        )
    }
    LaunchedEffect(jobOutcome, glExport) {
        if (!glExport) return@LaunchedEffect
        val result = jobOutcome ?: return@LaunchedEffect
        glExport = false
        ExportJobs.consumeOutcome()
        when {
            result.ok -> {
                export = null
                publishExport(result.file)
                exportResult = result
                // The service stamped `exportedAt` on disk (issue #32); adopt
                // it so a later autosave does not drag the project back to 草稿.
                project?.let { current ->
                    if (current.exportedAt == null) {
                        project = current.copy(exportedAt = System.currentTimeMillis())
                    }
                }
                val exportMs = if (exportStartedAt > 0L) {
                    System.currentTimeMillis() - exportStartedAt
                } else {
                    0L
                }
                exportStartedAt = 0L
                logPerf(
                    exportMs = exportMs,
                    encoder = project?.exportSettings?.encoder?.name.orEmpty(),
                )
            }
            result.error == "已取消" -> export = null
            else -> export = ExportState(
                running = false,
                fraction = 0f,
                label = "",
                error = result.error ?: "导出失败，请重试",
                stage = result.failedStage,
                canRetry = result.resumable,
                segmented = result.segmented,
            )
        }
    }

    // The 打开 / 分享 bar dismisses itself once the result dialog is gone.
    LaunchedEffect(exportSaved, exportResult) {
        if (exportSaved != null && exportResult == null) {
            delay(10_000L)
            exportSaved = null
        }
    }

    // Debounced autosave (issue #107): a short 300 ms stage writes a crash-
    // recovery copy, then the structural save lands at 3 s after the last
    // edit, stamping the live playhead so reopening resumes where it stopped.
    LaunchedEffect(project, pendingRecovery) {
        val snapshot = project ?: return@LaunchedEffect
        if (pendingRecovery != null) return@LaunchedEffect
        delay(300L)
        withContext(Dispatchers.IO) {
            runCatching { store.stageRecovery(snapshot.copy(playheadMs = playback.playheadMs)) }
        }
        delay(ProjectStore.AUTOSAVE_DEBOUNCE_MS - 300L)
        val position = playback.playheadMs
        withContext(Dispatchers.IO) {
            runCatching { store.save(snapshot.copy(playheadMs = position)) }
            runCatching { DraftCover.ensureCover(snapshot, store.projectDir(snapshot.id)) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    playback.pause()
                    pipPlayback.pause()
                    val snapshot = project
                    if (snapshot != null && pendingRecovery == null) {
                        val position = playback.playheadMs
                        scope.launch(Dispatchers.IO) {
                            runCatching { store.save(snapshot.copy(playheadMs = position)) }
                            runCatching { DraftCover.ensureCover(snapshot, store.projectDir(snapshot.id)) }
                        }
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    // Pick up a backend change made in 设置 → 渲染测试.
                    previewBackend = PreviewBackendPrefs.read(context)
                    // 大触控模式 lives in 设置 and applies on return (issue #23b).
                    largeTouch = EditorPrefs.largeTouch(context)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            playback.release()
            pipPlayback.release()
        }
    }

    /** Opens the preset sheet, checking exportability first. */
    fun openExportSheet() {
        val current = project ?: return
        if (export?.running == true) return
        if (current.videoClips().isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar("先添加至少一个视频片段") }
            return
        }
        exportSheet = true
    }

    /** Bytes free on the volume holding the export output. */
    fun freeExportBytes(): Long = runCatching {
        val target = AppDirs.exports
        if (!target.isDirectory) target.mkdirs()
        StatFs(target.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    /**
     * Blocks the export when the volume cannot hold the estimate plus its
     * 50 % margin (EDITOR-SPEC §15, issue #23b). Returns true when it may run.
     */
    fun hasSpaceForExport(settings: ExportSettings): Boolean {
        val current = project ?: return false
        val durationMs = current.effectiveDurationMs()
        val hasAudio = AudioMix.mixerTracks(current).any { track ->
            AudioMix.trackGain(track) > 0f &&
                (track.kind != TrackKind.VIDEO || current.originalAudio) &&
                track.clips.any { it.sourcePath.isNotBlank() && !it.muted }
        }
        val estimate = settings.estimateBytes(current, durationMs, hasAudio)
        if (!EditorChecks.isSpaceBlocked(freeExportBytes(), estimate)) return true
        exportSheet = false
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = EditorChecks.spaceMessage(estimate),
                actionLabel = "去清理",
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                openMediaFolder(context)
            }
        }
        return false
    }

    /**
     * Runs the export with [settings]. The default GL pipeline is the same
     * renderer as the preview and runs in a dataSync foreground service
     * (issue #12b); the `兼容（ffmpeg）` encoder keeps the old single-pass path
     * for devices whose MediaCodec encoder cannot open a surface.
     */
    fun startExport(
        settings: ExportSettings,
        resume: Boolean = false,
        cover: CoverSelection = CoverSelection.NONE,
    ) {
        val current = project ?: return
        if (export?.running == true) return
        if (current.videoClips().isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar("先添加至少一个视频片段") }
            return
        }
        val actual = if (settings.codec == ExportCodec.HEVC && !hevcSupported) {
            settings.copy(codec = ExportCodec.H264)
        } else {
            settings.normalized()
        }
        // Issue #100: transitions are a GL shader pass; ffmpeg is not allowed
        // to approximate them with xfade, so the compatibility encoder refuses
        // a project that has any transition.
        if (actual.encoder != ExportEncoder.GL &&
            current.tracks.any { track -> track.clips.any { it.transitionIn != null } }
        ) {
            scope.launch {
                snackbarHostState.showSnackbar("转场仅支持 GL 导出，兼容（ffmpeg）不做近似")
            }
            return
        }
        if (actual.encoder != ExportEncoder.GL &&
            current.tracks.any { track ->
                track.clips.any { it.chromaKey?.normalized()?.isActive == true }
            }
        ) {
            scope.launch {
                snackbarHostState.showSnackbar("抠图仅支持 GL 导出，兼容（ffmpeg）不做近似")
            }
            return
        }
        if (actual.encoder != ExportEncoder.GL &&
            current.tracks.any { track ->
                track.clips.any { it.beauty?.normalized()?.isNeutral == false }
            }
        ) {
            scope.launch {
                snackbarHostState.showSnackbar("美颜仅支持 GL 导出，兼容（ffmpeg）不做近似")
            }
            return
        }
        if (actual.encoder != ExportEncoder.GL &&
            current.beatPulse && current.markers.any { it.beat }
        ) {
            scope.launch {
                snackbarHostState.showSnackbar("缩放脉冲仅支持 GL 导出，兼容（ffmpeg）不做近似")
            }
            return
        }
        if (!hasSpaceForExport(actual)) return
        exportSheet = false
        saveExportPrefs(context, actual)
        exportStartedAt = System.currentTimeMillis()
        // Autosave already watches the project, so the preset persists with it.
        project = current.copy(exportSettings = actual)
        playback.pause()
        // The GL export needs the whole decoder budget; stop the hidden
        // ExoPlayer decoders before the exporter claims it (issue #12c).
        playback.player.stop()
        pipPlayback.pause()
        // The service owns GL exports (issue #12b) and every retry, because a
        // `从断点重试` must resume from the persisted state instead of the
        // in-process coroutine (issue #72).
        val useService = actual.encoder == ExportEncoder.GL || resume
        if (useService) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            glExport = true
            export = ExportState(running = true, fraction = 0f, label = "正在导出", stage = ExportStage.PREPARING)
            // A resume reuses the cover recorded in the state file, so the
            // retry's poster is the one the user chose for that run (#72).
            ExportService.start(
                context,
                current.id,
                actual,
                resume = resume,
                cover = cover,
            )
            return
        }
        export = ExportState(running = true, fraction = 0f, label = "正在导出")
        scope.launch {
            val stateStore = ExportStateStore(store)
            val durationMs = current.effectiveDurationMs()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    exporter.export(
                        current,
                        actual,
                        onProgress = { fraction ->
                            export = ExportState(true, fraction, "正在导出")
                        },
                        outputDir = AppDirs.exports,
                        // Persist each finished segment so a killed process (or
                        // a retry) continues instead of re-encoding (#72).
                        onSegment = { output, dir, done, total ->
                            runCatching {
                                stateStore.save(
                                    PersistedExportState(
                                        projectId = current.id,
                                        stage = ExportStage.ENCODING,
                                        outputPath = output.absolutePath,
                                        audioPath = null,
                                        settings = actual,
                                        durationMs = durationMs,
                                        cover = cover,
                                        segmentDir = dir.absolutePath,
                                        segmentsDone = done,
                                        segmentsTotal = total,
                                        lastCompletedAt = System.currentTimeMillis(),
                                    ),
                                )
                            }
                        },
                    )
                }.getOrElse {
                    TimelineExportResult(false, null, "导出失败，请重试")
                }
            }
            // State is only worth keeping when the retry can resume it; a
            // cancelled or clean failure drops it and the gallery cover copy.
            val keepState = withContext(Dispatchers.IO) {
                if (!result.ok && result.resumable) {
                    true
                } else {
                    stateStore.clear(current.id)
                    false
                }
            }
            if (!keepState) ExportCover.discard(cover)
            val exportMs = if (exportStartedAt > 0L) {
                System.currentTimeMillis() - exportStartedAt
            } else {
                0L
            }
            exportStartedAt = 0L
            if (result.ok) {
                logPerf(exportMs = exportMs, encoder = actual.encoder.name)
                // Mark the draft exported in-process too: this path never goes
                // through ExportService, which owns the stamp for GL (#32).
                val stamped = project?.let { current ->
                    val marked = current.copy(exportedAt = System.currentTimeMillis())
                    withContext(Dispatchers.IO) { runCatching { store.save(marked) } }
                    marked
                }
                if (stamped != null) project = stamped
                export = null
                // The in-process ffmpeg path owns its own result, so the
                // cover is attached here instead of in ExportService (#72).
                val covered = if (cover.active && result.file != null) {
                    val written = withContext(Dispatchers.IO) {
                        ExportCover.attach(result.file, cover)
                    }
                    result.copy(
                        coverPath = written.sidecar?.absolutePath,
                        coverEmbedded = written.embedded,
                    )
                } else {
                    result
                }
                publishExport(covered.file)
                exportResult = covered
            } else if (result.error == "已取消") {
                export = null
            } else {
                export = ExportState(
                    running = false,
                    fraction = 0f,
                    label = "",
                    error = result.error ?: "导出失败，请重试",
                    stage = result.failedStage,
                    canRetry = result.resumable,
                    segmented = result.segmented,
                )
            }
        }
    }

    /**
     * `+ 视频轨` / `+ 文字轨` / `+ 贴纸轨` / `+ 音频轨` (issue #52). There is no
     * per-kind limit; the new track is named within its kind and inserted
     * above its siblings, so it composites in front of them.
     */
    fun addTrackOfKind(kind: TrackKind) {
        val base = project ?: return
        val next = base.addTrack(kind, newTrackId = UUID.randomUUID().toString())
        commitEdit { next }
        refreshPlayback()
        showToast("已添加${trackKindLabel(kind)}")
    }

    /**
     * Material panel `添加`: every selected item becomes a clip on the first
     * track of [kind], starting at the playhead and packed back to back.
     * `reflowTracks` keeps the track non-overlapping if something already sits
     * under the playhead (SPEC §3).
     */
    fun addMediaClips(kind: TrackKind, items: List<MediaItem>) {
        val base = project ?: return
        if (items.isEmpty()) return
        var next = base
        var cursor = playback.playheadMs.coerceAtLeast(0L)
        var firstId: String? = null
        items.forEach { item ->
            val duration = when {
                kind == TrackKind.AUDIO -> item.durationMs.coerceAtLeast(500L)
                item.kind == MediaKind.PHOTO -> 3_000L
                else -> item.durationMs.coerceAtLeast(500L)
            }
            val clip = Clip(
                id = UUID.randomUUID().toString(),
                sourcePath = item.file.absolutePath,
                sourceDurationMs = if (item.kind == MediaKind.PHOTO) duration else item.durationMs,
                inMs = 0L,
                outMs = duration,
                timelineStartMs = cursor,
            )
            if (firstId == null) firstId = clip.id
            // A second video clip opens the PIP track V2 (issue #11, SPEC §1.3).
            next = if (kind == TrackKind.VIDEO) {
                next.addVideoClip(clip, newTrackId = UUID.randomUUID().toString())
            } else {
                next.addClip(kind, clip)
            }
            cursor += duration
        }
        if (next == base) return
        commitEdit { next.reflowTracks() }
        selectedClipId = firstId
        refreshPlayback()
    }

    val current = project
    // One shared proxy store per project (issue #109): the preview requests
    // proxies through it, the strip badges clips from its state flow, and the
    // export sheet / screen dispose can cancel background generation.
    val proxyStore = remember(current?.id) {
        current?.let { ProxyStore(store.projectDir(it.id)) }
    }
    DisposableEffect(proxyStore) { onDispose { proxyStore?.close() } }
    val emptyProxyStates = remember { MutableStateFlow<Map<String, ProxyInfo>>(emptyMap()) }
    val proxyStates by (proxyStore?.states ?: emptyProxyStates).collectAsState()
    // Selection-derived values shared by the contextual tool row and the
    // secondary panel host (issue #68).
    val selectedClip = current?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == selectedClipId }
    val selectedClipKind = selectedClip?.let { current?.trackOf(it.id)?.kind }

    /** 色度抠图 is only offered for video / PIP layers (issue #101). */
    fun chromaEligible(clip: Clip?, kind: TrackKind?): Boolean =
        clip != null && kind == TrackKind.VIDEO && clip.sourcePath.isNotBlank() &&
            clip.sourcePath.substringAfterLast('.', "").lowercase(Locale.US) !in
            CHROMA_IMAGE_EXTENSIONS

    /** 美颜 applies to visual clips on a VIDEO track; audio/text/sticker skip. */
    fun beautyEligible(clip: Clip?, kind: TrackKind?): Boolean =
        clip != null && kind == TrackKind.VIDEO && clip.sourcePath.isNotBlank()

    /** 变声 / 降噪 apply to audible clips on VIDEO or AUDIO tracks (#104). */
    fun audioEffectEligible(clip: Clip?, kind: TrackKind?): Boolean =
        clip != null && (kind == TrackKind.AUDIO || kind == TrackKind.VIDEO) &&
            clip.sourcePath.isNotBlank()

    /** Opens one secondary panel; never stacks two panels. */
    fun openPanel(kind: EditorPanelKind, tab: TextPanelTab? = null) {
        playback.pause()
        lastPanelKind = kind
        panelKind = kind
        panelFraction = 0.5f
        chromaPicking = false
        if (tab != null) textPanelTab = tab
        if (kind == EditorPanelKind.AUDIO) audioPanelTab = AudioPanelTab.VOLUME
    }

    /** `比例` applies a preset frame to the project (#68). */
    fun applyAspect(aspect: ProjectAspect) {
        val base = project ?: return
        val next = base.withAspect(aspect)
        if (next.width == base.width && next.height == base.height) {
            showToast("已是「${aspect.label}」比例")
            return
        }
        commitEdit { next }
        showToast("已切换为 ${aspect.label} · ${next.width}×${next.height}")
    }

    /** Live 画布背景 edit while the blur slider is dragged (issue #102). */
    fun updateCanvasBackgroundLive(next: CanvasBackground) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        project = base.copy(canvasBackground = next.normalized())
    }

    /** One-shot 画布背景 edit (mode / colour / gradient), undoable. */
    fun commitCanvasBackground(next: CanvasBackground) {
        commitEdit { it.copy(canvasBackground = next.normalized()) }
    }

    /** `调节` slider updates: live values, one undo step per drag. */
    fun updateColorAdjust(next: ColorAdjust) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        project = base.copy(colorAdjust = next.normalized())
    }

    /** 混合 mode of the selected clip (issue #71), one undoable step. */
    fun setClipBlend(clip: Clip, mode: BlendMode) {
        if (clip.blend == mode) return
        commitEdit { p -> p.updateClip(clip.id) { it.copy(blend = mode) } }
    }

    /** Live 蒙版 edit while the feather slider is dragged (issue #71). */
    fun setClipMaskLive(clip: Clip, mask: MaskSpec?) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        val value = mask?.normalized()?.takeIf { it.isActive }
        project = base.updateClip(clip.id) { it.copy(mask = value) }
        refreshPlayback()
    }

    /** Live 抠图 edit while sliders are dragged (issue #101). */
    fun setClipChromaLive(clip: Clip, key: ChromaKey?) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        val value = key?.normalized()
        project = base.updateClip(clip.id) { it.copy(chromaKey = value) }
        refreshPlayback()
    }

    /** Live 美颜 edit while sliders are dragged (issue #103). */
    fun setClipBeautyLive(clip: Clip, beauty: Beauty?) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        val value = beauty?.normalized()?.takeIf { !it.isNeutral }
        project = base.updateClip(clip.id) { it.copy(beauty = value) }
        refreshPlayback()
    }

    /** Applies a colour sampled from the preview and leaves pick mode (#101). */
    fun setClipChromaColor(clip: Clip, color: Int) {
        val existing = clip.chromaKey ?: ChromaKey()
        val next = existing.copy(keyColor = color and 0x00FFFFFF).normalized()
        chromaPicking = false
        commitEdit { p -> p.updateClip(clip.id) { it.copy(chromaKey = next) } }
        showToast(String.format(Locale.US, "已取色 #%06X", next.keyColor))
    }

    /** A live inspector edit that [beginEdit]/[finishEdit] wrap into one step. */
    fun applyClipLive(updated: Clip) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        project = base.updateClip(updated.id) { updated }
        refreshPlayback()
    }

    /** A live mixer fader drag (#106), wrapped in one undo step by begin/finish. */
    fun applyTrackVolumeLive(track: Track, value: Float) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        val volume = if (value.isFinite()) value.coerceIn(0f, MAX_TRACK_VOLUME) else 1f
        project = base.updateTrack(track.id) { it.copy(volume = volume) }
        refreshPlayback()
    }

    // ---- 特效 / 滤镜 tracks (issue #84) --------------------------------------

    /**
     * Range the next effect item covers: the selected media clip, or 3 s from
     * the playhead when nothing (or an effect item) is selected. Clamped into
     * the project so an item never extends the timeline on its own.
     */
    fun effectRange(): Pair<Long, Long> {
        val proj = project ?: return 0L to MIN_EFFECT_MS
        val selected = selectedClip
        val duration = proj.effectiveDurationMs().coerceAtLeast(MIN_EFFECT_MS)
        if (selected != null && !selected.isEffectItem) {
            val start = selected.timelineStartMs.coerceIn(0L, (duration - MIN_CLIP_MS).coerceAtLeast(0L))
            val end = selected.endMs().coerceAtMost(duration)
            if (end - start >= MIN_EFFECT_MS) return start to end
        }
        val start = playback.playheadMs.coerceIn(0L, (duration - MIN_EFFECT_MS).coerceAtLeast(0L))
        val end = (start + DEFAULT_EFFECT_MS).coerceAtMost(duration).coerceAtLeast(start + MIN_EFFECT_MS)
        return start to end
    }

    /**
     * Adds one effect or filter item at [effectRange] on its own track. The
     * track is created on first use above every other track, so the item
     * applies to the whole picture below it; later items join the same track.
     */
    fun addEffectItemOf(kind: TrackKind, effectId: String?, filterId: String?, lut: LutRef?) {
        val base = project ?: return
        val (start, end) = effectRange()
        val item = Clip(
            id = UUID.randomUUID().toString(),
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = end - start,
            timelineStartMs = start,
            effectId = effectId,
            filterId = filterId,
            lut = lut,
        )
        val next = base.addEffectItem(kind, item, newTrackId = UUID.randomUUID().toString())
        commitEdit { next }
        selectedClipId = item.id
        // Move the playhead into the new item so the preview shows it at once.
        playback.seek(project ?: next, start)
        val label = if (kind == TrackKind.FILTER) {
            FilterPreset.labelOf(filterId, lut?.name)
        } else {
            EffectPreset.from(effectId)?.label ?: "特效"
        }
        showToast("已添加「$label」，覆盖 ${formatTimelineTime(end - start)}")
        refreshPlayback()
    }

    /** Strength slider on an effect/filter item, one undo step per drag. */
    fun setEffectStrength(clip: Clip, strength: Float) {
        val base = project ?: return
        if (editBaseline == null) editBaseline = base
        project = base.updateClip(clip.id) {
            it.copy(strength = strength.coerceIn(0f, 1f))
        }
        refreshPlayback()
    }

    /** Imports a picked `.cube` into the cache and refreshes the picker. */
    fun importLut(uri: Uri) {
        if (lutImporting) return
        lutImporting = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(context, uri) ?: "LUT.cube"
                    val bytes = context.contentResolver.openInputStream(uri)
                        ?.use { it.readBytes() }
                        ?: error("无法读取文件")
                    lutStore.import(name, bytes)
                }.getOrElse { LutImportResult(null, it.message ?: "LUT 导入失败") }
            }
            lutImporting = false
            pendingLutUri = null
            if (result.entry != null) {
                importedLuts = withContext(Dispatchers.IO) { lutStore.list() }
                showToast("已导入 LUT「${result.entry.name}」")
            } else {
                showToast(result.error ?: "LUT 导入失败")
            }
        }
    }

    // A picked `.cube` is imported once the composition's callback exists.
    LaunchedEffect(pendingLutUri) {
        pendingLutUri?.let { importLut(it) }
    }
    val lutPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? -> pendingLutUri = uri }

    /**
     * `分离音频`: extracts the video clip's audio and places it as its own
     * AUDIO clip at the same timeline position, muting the video's own sound
     * so it is not heard twice (issue #68).
     */
    fun separateAudio(clip: Clip) {
        if (extracting) return
        val kind = project?.trackOf(clip.id)?.kind
        if (kind != TrackKind.VIDEO || clip.sourcePath.isBlank()) {
            showToast("只有视频片段可以分离音频")
            return
        }
        extracting = true
        val startMs = clip.timelineStartMs
        val duration = (clip.outMs - clip.inMs).coerceAtLeast(500L)
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                extractAudio(clip.sourcePath, clip.inMs, clip.outMs)
            }
            extracting = false
            if (path == null) {
                showToast("分离音频失败")
                return@launch
            }
            val audio = Clip(
                id = UUID.randomUUID().toString(),
                sourcePath = path,
                sourceDurationMs = duration,
                inMs = 0L,
                outMs = duration,
                timelineStartMs = startMs,
            )
            commitEdit { p ->
                p.updateClip(clip.id) { it.copy(muted = true) }
                    .addClip(TrackKind.AUDIO, audio)
                    .reflowTracks()
            }
            selectedClipId = audio.id
            refreshPlayback()
            showToast("已分离音频到音频轨")
        }
    }

    /**
     * Starts a 录音/配音 take at the playhead (issue #86). Playback keeps
     * rolling so the user narrates over the video; the microphone capture
     * never contains the timeline audio (see [VoiceRecordService]).
     */
    fun startVoiceTake() {
        val base = project ?: return
        if (!playback.playing) playback.play(base)
        recordSheetOpen = true
        VoiceRecorder.reset()
        VoiceRecordService.start(context, playback.playheadMs)
    }

    /**
     * Places a finished take at [startMs]. The first AUDIO track with a free
     * slot at that position is used; when every track is occupied a new one is
     * created above them, so the take always sits exactly at the playhead
     * instead of being reflowed to the next gap.
     */
    fun addVoiceTake(path: String, durationMs: Long, startMs: Long) {
        val duration = durationMs.coerceAtLeast(500L)
        val start = startMs.coerceAtLeast(0L)
        val clip = Clip(
            id = UUID.randomUUID().toString(),
            sourcePath = path,
            sourceDurationMs = duration,
            inMs = 0L,
            outMs = duration,
            timelineStartMs = start,
        )
        val base = project ?: return
        val freeTrack = base.tracks
            .filter { it.kind == TrackKind.AUDIO && !it.locked }
            .firstOrNull { track ->
                track.clips.none { other ->
                    start < other.endMs() && other.timelineStartMs < start + duration
                }
            }
        val newTrackId = "track-audio-${UUID.randomUUID()}"
        commitEdit { p ->
            if (freeTrack != null) {
                p.addClipToTrack(freeTrack.id, clip)
            } else {
                p.addTrack(TrackKind.AUDIO, newTrackId).addClipToTrack(newTrackId, clip)
            }
        }
        selectedClipId = clip.id
        refreshPlayback()
        showToast("录音已添加到时间轴")
    }

    /** Clears the finished/denied take so the sheet closes exactly once. */
    fun consumeVoiceTake() {
        recordSheetOpen = false
        VoiceRecorder.reset()
    }

    // Runtime microphone permission (issue #86). The rationale is shown first;
    // a decline leaves 录音 disabled with a 去设置 hint.
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (granted) {
            recordDenied = false
            startVoiceTake()
        } else {
            recordDenied = true
            showToast("未授予麦克风权限，录音已禁用")
        }
    }

    LaunchedEffect(recorderState.phase, recorderState.path) {
        when (recorderState.phase) {
            VoiceRecorder.Phase.FINISHED -> {
                recorderState.path?.let { path ->
                    addVoiceTake(path, recorderState.durationMs, recorderState.trackStartMs)
                }
                consumeVoiceTake()
            }
            VoiceRecorder.Phase.CANCELLED -> consumeVoiceTake()
            VoiceRecorder.Phase.ERROR -> {
                showToast(recorderState.error ?: "录音失败")
                consumeVoiceTake()
            }
            else -> Unit
        }
    }

    // An activity recreation can happen mid-take; reopen the live sheet.
    LaunchedEffect(recorderState.active) {
        if (recorderState.active) recordSheetOpen = true
    }

    // Returning from system settings must re-enable 录音 without a restart.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    micGranted = true
                    recordDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // A panel open on a text/sticker clip follows the selection: picking the
    // other kind swaps its content, clearing the selection closes it (#68).
    LaunchedEffect(panelKind, selectedClipId, selectedClipKind) {
        if (panelKind != EditorPanelKind.CHROMA) chromaPicking = false
        when (panelKind) {
            EditorPanelKind.CHROMA -> if (!chromaEligible(selectedClip, selectedClipKind)) {
                chromaPicking = false
                panelKind = null
            }
            EditorPanelKind.BEAUTY -> if (!beautyEligible(selectedClip, selectedClipKind)) {
                panelKind = null
            }
            EditorPanelKind.TEXT -> if (selectedClipKind != TrackKind.TEXT) {
                panelKind = if (selectedClipKind == TrackKind.STICKER) {
                    EditorPanelKind.STICKER
                } else {
                    null
                }
            }
            EditorPanelKind.STICKER -> if (selectedClipKind != TrackKind.STICKER) {
                panelKind = if (selectedClipKind == TrackKind.TEXT) {
                    EditorPanelKind.TEXT
                } else {
                    null
                }
            }
            EditorPanelKind.ANIMATION -> if (selectedClip == null) panelKind = null
            else -> Unit
        }
    }

    // The editor never keeps the vault unlocked in the background or after
    // leaving; decrypted copies are already app-private (issue #24).
    DisposableEffect(Unit) {
        onDispose { vaultStore.lock() }
    }
    val vaultLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(vaultLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vaultStore.lock()
        }
        vaultLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { vaultLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /** Alias lookup for the lock badge and inspector; retained after locking. */
    LaunchedEffect(vaultUnlocked) {
        if (vaultUnlocked) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { vaultStore.entries() }.getOrDefault(emptyList())
            }
            vaultAliases = loaded.associateBy { it.blobName }
        }
    }

    // §15: after the session expires, say once that the project still holds
    // decrypted copies in the app-private directory.
    var wasVaultUnlocked by remember { mutableStateOf(vaultUnlocked) }
    LaunchedEffect(vaultUnlocked) {
        val was = wasVaultUnlocked
        wasVaultUnlocked = vaultUnlocked
        if (was && !vaultUnlocked && !vaultNoticeShown) {
            val count = project?.let { VaultClipSupport.files(it).size } ?: 0
            if (count > 0) {
                vaultNoticeShown = true
                snackbarHostState.showSnackbar(
                    "工程中已解密 $count 个保险箱素材（仅存在于应用私有目录）",
                )
            }
        }
    }

    /**
     * Decrypts selected vault entries straight into `projects/<id>/media/`
     * (issue #24). Videos become regular clips; photos become sticker clips
     * because the photo path in this editor is the sticker overlay. The
     * ciphertext blob is only read, never copied.
     */
    suspend fun importVaultEntries(entries: List<VaultEntry>) {
        val base = project ?: return
        if (entries.isEmpty()) return
        var next = base
        var cursor = playback.playheadMs.coerceAtLeast(0L)
        var firstId: String? = null
        val projectDir = store.projectDir(base.id)
        val created = mutableListOf<File>()
        try {
            entries.forEach { entry ->
                val mime = runCatching { vaultStore.readMeta(entry).mime }.getOrNull()
                val ext = VaultClipSupport.extensionFor(entry.alias, mime, entry.isVideo)
                val target = VaultClipSupport.importTarget(
                    projectDir,
                    UUID.randomUUID().toString(),
                    ext,
                ) ?: throw IllegalStateException("无法创建保险箱素材路径")
                vaultStore.decryptTo(entry, target)
                created += target
                if (entry.isVideo) {
                    val duration = entry.durationMs.coerceAtLeast(500L)
                    val clip = Clip(
                        id = UUID.randomUUID().toString(),
                        sourcePath = target.absolutePath,
                        sourceDurationMs = entry.durationMs,
                        inMs = 0L,
                        outMs = duration,
                        timelineStartMs = cursor,
                        vaultOrigin = entry.blobName,
                    )
                    if (firstId == null) firstId = clip.id
                    next = next.addVideoClip(clip, newTrackId = UUID.randomUUID().toString())
                    cursor += duration
                } else {
                    val clip = newStickerClip(
                        base,
                        cursor,
                        stickerPath = target.absolutePath,
                    ).copy(vaultOrigin = entry.blobName)
                    if (firstId == null) firstId = clip.id
                    next = next.addClip(TrackKind.STICKER, clip)
                    cursor += 3_000L
                }
                vaultAliases = vaultAliases + (entry.blobName to entry)
            }
        } catch (t: Throwable) {
            created.forEach { runCatching { it.delete() } }
            throw t
        }
        if (next == base) return
        commitEdit { next.reflowTracks() }
        selectedClipId = firstId
        refreshPlayback()
    }

    /** Confirmation before [cleanupVaultMedia] removes clips and plaintext. */
    fun requestVaultCleanup() {
        val base = project ?: return
        cleanupDialogCount = VaultClipSupport.clips(base).size
    }

    fun cleanupVaultMedia() {
        val base = project ?: return
        cleanupDialogCount = 0
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { store.cleanupVaultMedia(base) }
            }
            result.onSuccess { cleaned ->
                project = cleaned.project
                history.reset(cleaned.project)
                historyVersion++
                if (project?.tracks?.any { track ->
                        track.clips.any { it.id == selectedClipId }
                    } != true
                ) {
                    selectedClipId = null
                }
                refreshPlayback()
                showToast("已清理 ${cleaned.removedClips} 个保险箱片段")
            }.onFailure {
                showToast("清理失败，请重试")
            }
        }
    }

    // EDITOR-SPEC §1.3: a project over 20 minutes gets one session warning;
    // preview will fall back to 540p proxies for long/high-resolution sources.
    LaunchedEffect(current?.id, current?.effectiveDurationMs()) {
        val duration = current?.effectiveDurationMs() ?: 0L
        if (!longProjectWarned && duration > LONG_PROJECT_WARN_MS) {
            longProjectWarned = true
            snackbarHostState.showSnackbar("工程较长，预览将使用代理")
        }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current.density

    /** Persists a UI-only change (zoom, ratio, toggles, playhead). */
    fun updateProject(change: (Project) -> Project) {
        val base = project ?: return
        project = change(base)
    }

    val previewSlot: @Composable (Modifier) -> Unit = { slotModifier ->
        if (current != null) {
            // Named preview surface: the picture itself has no text for TalkBack
            // (SPEC §16, issue #23c).
            Box(
                modifier = slotModifier.a11yNode(
                    description = if (current.tracks.all { it.clips.isEmpty() }) {
                        "预览区，时间轴为空"
                    } else {
                        "预览区，播放头 " + formatTimelineTime(playback.playheadMs)
                    },
                ),
            ) {
            // Direct manipulation from the picture: drags edit live and open a
            // single undo step, inline edits commit as one text change.
            fun commitInlineText(clip: Clip, raw: String) {
                val base = project ?: return
                val next = base.updateClip(clip.id) { c -> c.copy(text = c.text?.copy(text = raw)) }
                val start = editBaseline
                editBaseline = null
                if (next == base) return
                project = next
                if (start != null && start != next &&
                    EditorChecks.isUndoableChange(start, next)
                ) {
                    history.record(next, previous = start)
                    historyVersion++
                }
                refreshPlayback()
            }
            TimelinePreview(
                project = current,
                playback = playback,
                onPictureSize = { },
                emptyHint = if (current.tracks.all { it.clips.isEmpty() }) {
                    { addSheet = true }
                } else {
                    null
                },
                selectedTextClipId = selectedClipId,
                onSelectText = { id -> selectedClipId = id },
                onTextLiveChange = { updated ->
                    val base = project ?: return@TimelinePreview
                    if (editBaseline == null) editBaseline = base
                    project = base.updateClip(updated.id) { updated }
                },
                onTextCommit = { clip, raw -> commitInlineText(clip, raw) },
                onTextEditStart = { beginEdit() },
                onTextEditEnd = { finishEdit() },
                pipPlayback = pipPlayback,
                onPipLiveChange = { updated ->
                    val base = project ?: return@TimelinePreview
                    if (editBaseline == null) editBaseline = base
                    project = base.updateClip(updated.id) { updated }
                },
                onPipEditStart = { beginEdit() },
                onPipEditEnd = { finishEdit() },
                previewBackend = previewBackend,
                onGlFallback = {
                    showToast("预览已降级")
                    playback.resync(current)
                },
                onFps = { previewFps = it },
                onDroppedFrames = { previewDroppedFrames = it },
                proxyStore = proxyStore,
                proxyEnabled = current.proxyPreview,
                lutLoader = lutStore::loadCube,
                onUsingProxy = { proxyActive = it },
                onSlowFrameRate = { slowPreviewWarned = true },
                pickingColor = chromaPicking && panelKind == EditorPanelKind.CHROMA &&
                    chromaEligible(selectedClip, selectedClipKind),
                onPickColor = { color ->
                    selectedClip?.takeIf { chromaEligible(it, selectedClipKind) }?.let { target ->
                        setClipChromaColor(target, color)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (playback.debugDiagnostics) {
                val perf = latestPerf
                // Overlay entry named 压测数据: live GL fps plus the PSS/JVM
                // fields the last perf.log sample recorded (issue #22b).
                Text(
                    text = buildString {
                        append("压测数据 · ")
                        append(
                            if (previewBackend == PreviewBackend.GL) {
                                "$previewFps fps"
                            } else {
                                "ExoPlayer"
                            },
                        )
                        append(" · PSS ")
                        append(perf?.pssMb?.takeIf { it > 0 }?.let { "$it MB" } ?: "—")
                        append(" · 掉帧 ")
                        append(previewDroppedFrames.toString())
                        if (perf != null) append(" · 堆 ${perf.memoryMb} MB")
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Accent2,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Palette.Canvas.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            }
        }
    }
    val transportSlot: @Composable () -> Unit = {
        if (current != null) {
            Transport(
                playing = playback.playing,
                playheadMs = playback.playheadMs,
                totalMs = TimelineMap(current).endMs,
                frameMs = (1000f / current.fps.coerceAtLeast(1)).roundToLong(),
                loop = playback.loop,
                onToggle = { playback.toggle(current) },
                onStep = { delta ->
                    playback.pause()
                    playback.seek(current, playback.playheadMs + delta)
                },
                onToggleLoop = { playback.loop = !playback.loop },
                onLongPressTime = {
                    playback.debugDiagnostics = true
                    showPlaybackStats = true
                },
                fps = if (previewBackend == PreviewBackend.GL) previewFps else null,
                showFps = playback.debugDiagnostics && previewBackend == PreviewBackend.GL,
                proxyActive = proxyActive,
                slowHint = slowPreviewWarned,
                compact = landscape,
            )
        }
    }
    // The trailing Dp is the height the one-screen layout budgets for the
    // strip's own band (#90); the strip caps its lanes to fit.
    val stripSlot: @Composable (Modifier, Dp, @Composable RowScope.() -> Unit) -> Unit =
        { slotModifier, bandHeight, optionsLeading ->
        if (current != null) {
            // Persisted beat markers drive the ruler, snap engine and pulse
            // (issue #105), so they survive reopening the project.
            val beatTicks = current.markers
                .filter { it.beat }
                .map { it.atMs }
                .distinct()
                .sorted()
            // Filmstrip cache lives with the project: decoded frames go to
            // projects/<id>/thumbs/ and the worker stops when the screen leaves.
            val filmstrip = remember(current.id) {
                FilmstripState(
                    FilmstripStore(File(store.projectDir(current.id), "thumbs")),
                )
            }
            DisposableEffect(filmstrip) {
                onDispose { filmstrip.close() }
            }
            TimelineStrip(
                project = current,
                playheadMs = playback.playheadMs,
                selectedClipId = selectedClipId,
                selectedClipIds = selectedClipIds,
                onSelect = { clip ->
                    if (multiSelect) {
                        // Tap toggles; blank taps keep the selection intact.
                        if (clip != null) toggleMultiSelection(clip)
                    } else {
                        selectedClipId = clip?.id
                        val hit = clip ?: return@TimelineStrip
                        // A moved source cannot be played; tapping opens 重新定位
                        // instead of seeking into a blank picture (issue #23b).
                        if (hit.id in missingClipIds) {
                            relinkClipId = hit.id
                            return@TimelineStrip
                        }
                        // Select without yanking the playhead: it stays where the user scrubbed.
                        if (playback.playheadMs !in hit.timelineStartMs until hit.endMs()) {
                            playback.seek(current, hit.timelineStartMs)
                        }
                    }
                },
                onMoveSelection = { delta -> moveSelectionBy(delta) },
                onMoveClipToTrack = { clip, trackId, startMs ->
                    val base = project ?: return@TimelineStrip
                    if (editBaseline == null) editBaseline = base
                    project = base.moveClipToTrack(clip.id, trackId, startMs)
                    selectedClipId = clip.id
                    refreshPlayback()
                },
                onMoveRejected = {
                    // The finger left the clip on a row that cannot take it
                    // (another kind, or locked): put the whole drag back the
                    // way it started and record no undo step (#51).
                    val base = editBaseline
                    editBaseline = null
                    if (base != null) {
                        project = base
                        refreshPlayback()
                    }
                    showToast("只能移动到同类轨道")
                },
                onSeek = { playback.scrubTo(current, it) },
                onSeekStart = { playback.beginScrub(current, current.pauseOnScrub) },
                onSeekEnd = { playback.endScrub(current) },
                onEditClip = { updated ->
                    val base = project ?: return@TimelineStrip
                    if (editBaseline == null) editBaseline = base
                    project = base.updateClip(updated.id) { updated }
                    refreshPlayback()
                },
                onEditStart = { beginEdit() },
                onEditEnd = { finishEdit() },
                onVolumePointDrag = { clip, fromMs, toMs, gain ->
                    // Direct envelope drag (issue #70): one undo step per drag,
                    // the same keyframe list the 音频 panel reads.
                    val base = project ?: return@TimelineStrip
                    if (editBaseline == null) editBaseline = base
                    project = base.updateClip(clip.id) {
                        it.copy(
                            keyframes = KeyframeEval.updateKey(
                                it,
                                KeyframeEval.VOLUME,
                                fromMs,
                                toMs,
                                gain,
                            ),
                        )
                    }
                    refreshPlayback()
                },
                onVolumePointToggle = { clip, localMs ->
                    val base = project ?: return@TimelineStrip
                    val result = KeyframeEval.toggleKeyframe(clip, KeyframeEval.VOLUME, localMs)
                    commitEdit { p ->
                        p.updateClip(clip.id) { it.copy(keyframes = result.keyframes) }
                    }
                    showToast(if (result.added) "已添加音量关键帧" else "已删除音量关键帧")
                    refreshPlayback()
                },
                onVolumePointReset = { clip, localMs ->
                    commitEdit { p ->
                        p.updateClip(clip.id) {
                            it.copy(
                                keyframes = KeyframeEval.setKeyframeValue(
                                    it,
                                    KeyframeEval.VOLUME,
                                    localMs,
                                    1f,
                                ),
                            )
                        }
                    }
                    showToast("音量已重置为 100%")
                    refreshPlayback()
                },
                onTrimRejected = {
                    showToast("至少保留 0.1 秒")
                    scope.launch {
                        // Quick left-right bounce to signal the rejected trim.
                        trimShake.snapTo(0f)
                        trimShake.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 70),
                        )
                        trimShake.animateTo(0f, tween(durationMillis = 120))
                    }
                },
                onEdgeDoubleTap = { clip, handle ->
                    trimDialog = TrimDialogState(
                        clipId = clip.id,
                        handle = handle,
                        value = formatTrimTime(
                            if (handle == TrimHandle.LEFT) clip.timelineStartMs else clip.endMs(),
                        ),
                    )
                },
                onLongPressClip = { clip ->
                    // A long press that never moves enters multi-select; a
                    // long-press drag is handled inside the strip (#46/#51)
                    // and never reaches this idle callback.
                    if (!multiSelect) enterMultiSelect(clip)
                },
                onToggleMute = { track ->
                    commitEdit { p -> p.updateTrack(track.id) { it.copy(muted = !it.muted) } }
                },
                onToggleVisible = { track ->
                    commitEdit { p -> p.updateTrack(track.id) { it.copy(visible = !it.visible) } }
                },
                onToggleLock = { track ->
                    commitEdit { p -> p.updateTrack(track.id) { it.copy(locked = !it.locked) } }
                },
                onTrackReorder = { ids ->
                    commitEdit { p ->
                        ids.fold(p) { acc, id -> acc.moveTrack(id, ids.indexOf(id)) }
                    }
                },
                onToggleSnap = {
                    updateProject { p -> p.copy(snapEnabled = !p.snapEnabled) }
                },
                onZoomChange = { zoom ->
                    updateProject { p ->
                        p.copy(
                            zoomPxPerSec = zoom.coerceIn(MIN_ZOOM_PX_PER_SEC, MAX_ZOOM_PX_PER_SEC),
                        )
                    }
                },
                originalAudio = current.originalAudio,
                onToggleOriginalAudio = {
                    commitEdit { p -> p.copy(originalAudio = !p.originalAudio) }
                },
                beats = beatTicks,
                showBeats = current.showBeats,
                onToggleBeats = {
                    updateProject { p -> p.copy(showBeats = !p.showBeats) }
                },
                waveforms = waveforms,
                missingClipIds = missingClipIds,
                largeTouch = largeTouch,
                centerPlayheadOnPan = landscape,
                selectedKeyframe = keyframeSelection,
                onKeyframeTap = { clip, atMs ->
                    keyframeSelection = KeyframeSelection(clip.id, atMs)
                    keyframeSheetAt = atMs
                    keyframeProperty = KeyframeEval.keyframesAt(clip, atMs).firstOrNull()?.property
                    playback.pause()
                },
                onKeyframeDrag = { clip, fromMs, toMs ->
                    val base = project ?: return@TimelineStrip
                    val currentClip = base.tracks.flatMap { it.clips }
                        .firstOrNull { it.id == clip.id } ?: return@TimelineStrip
                    if (editBaseline == null) editBaseline = base
                    project = base.updateClip(currentClip.id) {
                        it.copy(keyframes = KeyframeEval.moveKeyframesAt(it, fromMs, toMs))
                    }
                    if (keyframeSelection?.clipId == clip.id &&
                        keyframeSelection?.atMs == fromMs
                    ) {
                        keyframeSelection = keyframeSelection?.copy(atMs = toMs)
                    }
                    refreshPlayback()
                },
                thumbnailLoader = { path, atMs -> extractFrame(path, atMs) },
                filmstrip = filmstrip,
                proxyStates = proxyStates,
                maxBandHeight = bandHeight,
                optionsLeading = optionsLeading,
                onTransitionTap = { clip -> transitionSheetFor = clip.id },
                onTransitionLongPress = { clip -> transitionActionsFor = clip.id },
                modifier = slotModifier,
            )
        }
    }
    // Contextual tool row (issue #68): project actions with nothing selected,
    // clip actions once a clip is picked, text/sticker actions for those kinds.
    // Portrait keeps it under the strip; landscape pins it to the sheet bottom.
    val toolbarSlot: @Composable () -> Unit = {
        if (current != null) {
            if (multiSelect) {
                val multiset = current.tracks.flatMap { it.clips }
                    .filter { it.id in selectedClipIds }
                val allMuted = multiset.isNotEmpty() && multiset.all { it.muted }
                val transitionPairs = current.selectedAdjacentPairs(selectedClipIds).size
                BatchToolbar(
                    allMuted = allMuted,
                    transitionEnabled = transitionPairs > 0,
                    onDelete = {
                        val count = selectedClipIds.size
                        applyBatch("已删除 $count 段", undoable = true) { p ->
                            p.batchDelete(selectedClipIds, ripple = p.rippleDelete)
                        }
                    },
                    onDuplicate = {
                        val count = selectedClipIds.size
                        applyBatch("已复制 $count 段") { p -> p.batchDuplicate(selectedClipIds) }
                    },
                    onToggleMute = {
                        val mute = !allMuted
                        applyBatch(if (mute) "已静音 ${selectedClipIds.size} 段" else "已取消静音") { p ->
                            p.batchSetMuted(selectedClipIds, mute)
                        }
                    },
                    onSpeed = {
                        batchSpeedValue = multiset.firstOrNull()?.speed ?: 1f
                        batchSpeedDialog = true
                    },
                    onTransition = {
                        if (transitionPairs == 0) {
                            showToast("所选片段没有相邻对，无法添加转场")
                        } else {
                            applyBatch("已为 $transitionPairs 对相邻片段添加转场") { p ->
                                p.batchAddTransitions(selectedClipIds)
                            }
                        }
                    },
                    onCancel = {
                        clearMultiSelect()
                        refreshPlayback()
                    },
                )
            } else {
                // historyVersion is the recomposition trigger; the history
                // itself is plain Kotlin and not observable.
                val canUndo = remember(historyVersion) { history.canUndo }
                val canRedo = remember(historyVersion) { history.canRedo }
                val clip = selectedClip
                val kind = selectedClipKind
                val extras = listOfNotNull(
                    if (beautyEligible(clip, kind)) {
                        ExtraToolSlot(
                            label = "美颜",
                            icon = Icons.Outlined.Face,
                            active = panelKind == EditorPanelKind.BEAUTY,
                            onClick = { openPanel(EditorPanelKind.BEAUTY) },
                        )
                    } else {
                        null
                    },
                    if (chromaEligible(clip, kind)) {
                        ExtraToolSlot(
                            label = "抠图",
                            icon = Icons.Outlined.Colorize,
                            active = panelKind == EditorPanelKind.CHROMA,
                            onClick = { openPanel(EditorPanelKind.CHROMA) },
                        )
                    } else {
                        null
                    },
                )
                ContextualToolRow(
                    tools = EditorToolRows.toolsFor(kind),
                    extras = extras,
                    enabled = { tool ->
                        when (tool) {
                            EditorTool.UNDO -> canUndo
                            EditorTool.REDO -> canRedo
                            // 分割 needs a clip straddling the playhead (rule §3).
                            EditorTool.SPLIT -> current.hasSplittableClipAt(playback.playheadMs)
                            EditorTool.EXPORT -> export?.running != true
                            EditorTool.SPEED, EditorTool.VOLUME, EditorTool.ANIMATION,
                            EditorTool.COPY, EditorTool.DELETE,
                            EditorTool.STYLE, EditorTool.POSITION -> clip != null
                            // 更多 is project-row (opens the sheet) or clip-row
                            // (clip actions dialog); only the latter needs a clip.
                            EditorTool.MORE -> EditorToolRows.rowFor(kind) ==
                                EditorToolRow.PROJECT || clip != null
                            else -> true
                        }
                    },
                    active = { tool ->
                        when (tool) {
                            EditorTool.ADJUST -> panelKind == EditorPanelKind.ADJUST
                            EditorTool.BLEND -> panelKind == EditorPanelKind.BLEND
                            EditorTool.MASK -> panelKind == EditorPanelKind.MASK
                            EditorTool.EFFECT -> panelKind == EditorPanelKind.EFFECT
                            EditorTool.FILTER -> panelKind == EditorPanelKind.FILTER
                            EditorTool.RATIO -> panelKind == EditorPanelKind.RATIO
                            EditorTool.AUDIO -> panelKind == EditorPanelKind.AUDIO
                            EditorTool.STYLE -> clipPanelOpen(kind, panelKind) &&
                                textPanelTab == TextPanelTab.STYLE
                            EditorTool.POSITION -> clipPanelOpen(kind, panelKind) &&
                                textPanelTab == TextPanelTab.POSITION
                            EditorTool.ANIMATION -> if (kind == TrackKind.TEXT ||
                                kind == TrackKind.STICKER
                            ) {
                                clipPanelOpen(kind, panelKind) &&
                                    textPanelTab == TextPanelTab.ANIMATION
                            } else {
                                panelKind == EditorPanelKind.ANIMATION
                            }
                            else -> false
                        }
                    },
                    onTool = { tool ->
                        when (tool) {
                            // Project row.
                            EditorTool.EDIT -> addSheet = true
                            EditorTool.AUDIO, EditorTool.VOLUME ->
                                openPanel(EditorPanelKind.AUDIO)
                            EditorTool.TEXT -> project?.let { base ->
                                val created = newTextClip(base, playback.playheadMs)
                                commitEdit { p -> p.addClip(TrackKind.TEXT, created) }
                                selectedClipId = created.id
                                refreshPlayback()
                                openPanel(EditorPanelKind.TEXT, TextPanelTab.STYLE)
                            }
                            EditorTool.STICKER -> stickerSheetFor = ""
                            EditorTool.PIP -> {
                                showToast("选择一个视频，将放入画中画轨")
                                addSheet = true
                            }
                            EditorTool.ADJUST -> openPanel(EditorPanelKind.ADJUST)
                            EditorTool.BLEND -> openPanel(EditorPanelKind.BLEND)
                            EditorTool.MASK -> openPanel(EditorPanelKind.MASK)
                            EditorTool.EFFECT -> openPanel(EditorPanelKind.EFFECT)
                            EditorTool.FILTER -> openPanel(EditorPanelKind.FILTER)
                            EditorTool.RATIO -> openPanel(EditorPanelKind.RATIO)
                            EditorTool.EXPORT -> openExportSheet()

                            // Clip row.
                            EditorTool.SPLIT -> splitAtPlayhead()
                            EditorTool.SPEED -> clip?.let {
                                clipSpeedValue = it.speed
                                clipSpeedCurve = it.speedCurve
                                    ?: SpeedCurve.flat(it.speed)
                                clipSpeedCurveTab = it.speedCurve != null
                                speedCurveLive = clipSpeedCurve.summary()
                                clipSpeedTarget = it.id
                            }
                            EditorTool.ANIMATION -> when (kind) {
                                TrackKind.TEXT -> openPanel(
                                    EditorPanelKind.TEXT,
                                    TextPanelTab.ANIMATION,
                                )
                                TrackKind.STICKER -> openPanel(
                                    EditorPanelKind.STICKER,
                                    TextPanelTab.ANIMATION,
                                )
                                else -> openPanel(EditorPanelKind.ANIMATION)
                            }
                            EditorTool.COPY -> clip?.let { duplicateClip(it) }
                            EditorTool.DELETE -> clip?.let { deleteClip(it) }
                            EditorTool.MORE -> if (EditorToolRows.rowFor(kind) ==
                                EditorToolRow.PROJECT
                            ) {
                                moreSheet = true
                            } else {
                                clip?.let { longPressClip = it }
                            }

                            // Text / sticker row.
                            EditorTool.STYLE -> openPanel(
                                if (kind == TrackKind.STICKER) {
                                    EditorPanelKind.STICKER
                                } else {
                                    EditorPanelKind.TEXT
                                },
                                TextPanelTab.STYLE,
                            )
                            EditorTool.POSITION -> openPanel(
                                if (kind == TrackKind.STICKER) {
                                    EditorPanelKind.STICKER
                                } else {
                                    EditorPanelKind.TEXT
                                },
                                TextPanelTab.POSITION,
                            )

                            EditorTool.UNDO -> undo()
                            EditorTool.REDO -> redo()
                        }
                    },
                )
            }
        }
    }
    val headerSlot: @Composable () -> Unit = {
        if (current != null) {
            // History moved from the tool row to the header (#94), so eight
            // primary tools fit without scrolling.
            val canUndo = remember(historyVersion) { history.canUndo }
            val canRedo = remember(historyVersion) { history.canRedo }
            EditorHeader(
                title = current.name,
                onBack = ::handleBack,
                onExport = { openExportSheet() },
                exportEnabled = export?.running != true,
                onTitleClick = ::beginRename,
                onCleanupVault = ::requestVaultCleanup,
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = { undo() },
                onRedo = { redo() },
                selectionCount = if (multiSelect) selectedClipIds.size else null,
                onSelectAll = ::selectAllOnCurrentTrack,
                onCancelSelection = {
                    clearMultiSelect()
                    refreshPlayback()
                },
                compact = true,
            )
        }
    }
    // One-screen layout (#90): a fixed vertical stack. Only the timeline's
    // lane area scrolls; the header, preview, transport and the pinned tool
    // row never leave the window, so every tool is one tap away.
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Transparent,
        ) {
            EditorChrome(
                project = current,
                loading = loading,
                landscape = landscape,
                onBack = { appState.back() },
                onCreateProject = {
                    scope.launch {
                        val created = withContext(Dispatchers.IO) { store.create("新工程") }
                        appState.go(Screen.ProjectEditor(created.id))
                    }
                },
                header = headerSlot,
                preview = previewSlot,
                transport = transportSlot,
                strip = stripSlot,
                // `+ 轨道` chips head the strip's option row so they stay one
                // tap away without a separate band of their own (#90).
                optionsLeading = { TrackAddRow(onAdd = ::addTrackOfKind) },
                toolbar = toolbarSlot,
            )
        }

        // Issue #68: the secondary panel slides over the editor. One host
        // chooses the content from the current selection, so switching the
        // selection while open swaps the pages instead of stacking panels.
        AnimatedVisibility(
            visible = panelKind != null,
            enter = fadeIn(tween(Motion.sheetMs, easing = Motion.easeOut)) +
                slideInVertically(tween(Motion.sheetMs, easing = Motion.easeOut)) { it },
            exit = fadeOut(tween(Motion.sheetMs, easing = Motion.easeOut)) +
                slideOutVertically(tween(Motion.sheetMs, easing = Motion.easeOut)) { it },
            modifier = Modifier.fillMaxSize(),
        ) {
            val kind = panelKind ?: lastPanelKind
            val clip = selectedClip
            val textTabs = when (kind) {
                EditorPanelKind.TEXT -> TextPanelTab.entries
                EditorPanelKind.STICKER -> TextPanelTab.entries.filter {
                    it != TextPanelTab.PRESET
                }
                else -> emptyList()
            }
            val activeTab = textPanelTab.takeIf { it in textTabs } ?: TextPanelTab.STYLE
            val audioTabs = if (kind == EditorPanelKind.AUDIO) {
                AudioPanelTab.entries
            } else {
                emptyList()
            }
            val tabs = when (kind) {
                EditorPanelKind.TEXT, EditorPanelKind.STICKER -> textTabs.map { it.label }
                EditorPanelKind.AUDIO -> audioTabs.map { it.label }
                else -> emptyList()
            }
            val selectedTab = when (kind) {
                EditorPanelKind.TEXT, EditorPanelKind.STICKER -> tabs.indexOf(activeTab.label)
                EditorPanelKind.AUDIO -> audioTabs.indexOf(audioPanelTab).coerceAtLeast(0)
                else -> 0
            }
            SecondaryPanel(
                title = kind.title,
                subtitle = when (kind) {
                    EditorPanelKind.TEXT, EditorPanelKind.STICKER ->
                        clip?.text?.text?.takeIf { it.isNotBlank() }
                            ?: clip?.stickerPath?.substringAfterLast('/')
                    EditorPanelKind.ANIMATION -> "关键帧与动画"
                    EditorPanelKind.AUDIO -> "音量 · 变声 · 降噪 · 踩点 · 多轨混音"
                    EditorPanelKind.ADJUST -> "亮度 · 对比 · 饱和 · 色温 · 锐化"
                    EditorPanelKind.BLEND -> "当前片段的混合模式"
                    EditorPanelKind.MASK -> "线性 · 矩形 · 圆形 · 爱心"
                    EditorPanelKind.RATIO -> "工程画面比例 · 画布背景"
                    EditorPanelKind.EFFECT -> "叠加在画面上的动态特效"
                    EditorPanelKind.FILTER -> "调色滤镜与导入 LUT"
                    EditorPanelKind.CHROMA -> "色度抠图 · 仅视频 / 画中画层"
                    EditorPanelKind.BEAUTY -> "磨皮 · 美白 · 红润 · 无人脸检测，全局应用"
                },
                fraction = panelFraction,
                onFractionChange = { panelFraction = it },
                onDismiss = {
                    panelKind = null
                    chromaPicking = false
                },
                scrimClickable = !(kind == EditorPanelKind.CHROMA && chromaPicking),
                tabs = tabs,
                selectedTab = selectedTab,
                onSelectTab = { index ->
                    when (kind) {
                        EditorPanelKind.AUDIO ->
                            audioTabs.getOrNull(index)?.let { audioPanelTab = it }
                        else ->
                            textTabs.getOrNull(index)?.let { textPanelTab = it }
                    }
                },
            ) {
                when (kind) {
                    EditorPanelKind.TEXT -> {
                        val textClip = clip?.takeIf { selectedClipKind == TrackKind.TEXT }
                        if (textClip == null) {
                            PanelHint("选择一个文字片段")
                        } else {
                            when (activeTab) {
                                TextPanelTab.STYLE -> TextInspector(
                                    clip = textClip,
                                    onEditStart = { beginEdit() },
                                    onEditEnd = { finishEdit() },
                                    onClipChange = { updated ->
                                        commitEdit { p -> p.updateClip(updated.id) { updated } }
                                    },
                                    playing = playback.playing,
                                    onPreviewAnim = { target ->
                                        current?.let { proj ->
                                            playback.pause()
                                            playback.seek(proj, target.timelineStartMs)
                                            playback.play(proj)
                                        }
                                    },
                                )
                                TextPanelTab.PRESET -> TextPresetPanel(
                                    overlay = textClip.text ?: TextOverlay(""),
                                    onApply = { next ->
                                        commitEdit { p ->
                                            p.updateClip(textClip.id) { it.copy(text = next) }
                                        }
                                    },
                                )
                                TextPanelTab.ANIMATION -> TextAnimationPanel(
                                    text = textClip.text ?: TextOverlay(""),
                                    onLiveChange = { next ->
                                        applyClipLive(textClip.copy(text = next))
                                    },
                                    onCommit = { next ->
                                        commitEdit { p ->
                                            p.updateClip(textClip.id) { it.copy(text = next) }
                                        }
                                    },
                                    onEditStart = { beginEdit() },
                                    onEditEnd = { finishEdit() },
                                    onPreview = {
                                        current?.let { proj ->
                                            playback.pause()
                                            playback.seek(proj, textClip.timelineStartMs)
                                            playback.play(proj)
                                        }
                                    },
                                )
                                TextPanelTab.POSITION -> ClipPositionPanel(
                                    clip = textClip,
                                    onLiveChange = { applyClipLive(it) },
                                    onEditStart = { beginEdit() },
                                    onEditEnd = { finishEdit() },
                                    minScale = 0.1f,
                                    maxScale = 3f,
                                    alphaRange = 0.3f..1f,
                                )
                            }
                        }
                    }

                    EditorPanelKind.STICKER -> {
                        val stickerClip = clip?.takeIf { selectedClipKind == TrackKind.STICKER }
                        if (stickerClip == null) {
                            PanelHint("选择一个贴纸片段")
                        } else {
                            when (activeTab) {
                                TextPanelTab.STYLE, TextPanelTab.PRESET -> StickerInspector(
                                    clip = stickerClip,
                                    onPickSticker = { stickerSheetFor = stickerClip.id },
                                    onEditTime = { handle ->
                                        trimDialog = TrimDialogState(
                                            clipId = stickerClip.id,
                                            handle = handle,
                                            value = formatTrimTime(
                                                if (handle == TrimHandle.LEFT) {
                                                    stickerClip.timelineStartMs
                                                } else {
                                                    stickerClip.endMs()
                                                },
                                            ),
                                        )
                                    },
                                    onClipChange = { updated ->
                                        commitEdit { p -> p.updateClip(updated.id) { updated } }
                                    },
                                )
                                TextPanelTab.ANIMATION -> Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    // Stickers reuse the text animation catalogue
                                    // and evaluator (#99): enter/exit/loop frames
                                    // are resolved by RenderPlan for preview and
                                    // export alike.
                                    TextAnimationPanel(
                                        text = stickerClip.stickerAnimationOverlay(),
                                        onLiveChange = { next ->
                                            applyClipLive(
                                                stickerClip.withStickerAnimationFrom(next),
                                            )
                                        },
                                        onCommit = { next ->
                                            commitEdit { p ->
                                                p.updateClip(stickerClip.id) {
                                                    it.withStickerAnimationFrom(next)
                                                }
                                            }
                                        },
                                        onEditStart = { beginEdit() },
                                        onEditEnd = { finishEdit() },
                                        onPreview = {
                                            current?.let { proj ->
                                                playback.pause()
                                                playback.seek(proj, stickerClip.timelineStartMs)
                                                playback.play(proj)
                                            }
                                        },
                                    )
                                    PanelHint("关键帧（可与入场/出场/循环动画叠加）")
                                    ClipAnimationPanel(
                                        clip = stickerClip,
                                        playheadMs = playback.playheadMs,
                                        keyframeProperty = keyframeProperty,
                                        onToggleKeyframe = { prop -> toggleKeyframe(stickerClip, prop) },
                                        onSelectKeyframe = { prop -> keyframeProperty = prop },
                                        onPreview = {
                                            current?.let { proj ->
                                                playback.pause()
                                                playback.seek(proj, stickerClip.timelineStartMs)
                                                playback.play(proj)
                                            }
                                        },
                                    )
                                }
                                TextPanelTab.POSITION -> ClipPositionPanel(
                                    clip = stickerClip,
                                    onLiveChange = { applyClipLive(it) },
                                    onEditStart = { beginEdit() },
                                    onEditEnd = { finishEdit() },
                                    minScale = 0.1f,
                                    maxScale = 3f,
                                    alphaRange = 0f..1f,
                                )
                            }
                        }
                    }

                    EditorPanelKind.ANIMATION -> {
                        if (clip == null) {
                            PanelHint("选择一个片段")
                        } else {
                            ClipAnimationPanel(
                                clip = clip,
                                playheadMs = playback.playheadMs,
                                keyframeProperty = keyframeProperty,
                                onToggleKeyframe = { prop -> toggleKeyframe(clip, prop) },
                                onSelectKeyframe = { prop -> keyframeProperty = prop },
                                onPreview = {
                                    current?.let { proj ->
                                        playback.pause()
                                        playback.seek(proj, clip.timelineStartMs)
                                        playback.play(proj)
                                    }
                                },
                            )
                        }
                    }

                    EditorPanelKind.AUDIO -> when (audioPanelTab) {
                        AudioPanelTab.VOLUME -> AudioPanel(
                            clip = clip,
                            clipKind = selectedClipKind,
                            playheadMs = playback.playheadMs,
                            originalAudio = current?.originalAudio ?: true,
                            extracting = extracting,
                            recordEnabled = micGranted || !recordDenied,
                            recordHint = when {
                                recordDenied -> "麦克风权限未授予，录音已禁用。"
                                !micGranted -> "首次录音需要授权麦克风。"
                                else -> null
                            },
                            onRecord = {
                                if (micGranted) startVoiceTake() else recordRationale = true
                            },
                            onOpenRecordSettings = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }
                            },
                            onClipChange = { updated ->
                                commitEdit { p -> p.updateClip(updated.id) { updated } }
                            },
                            onClipLive = { applyClipLive(it) },
                            onEditStart = { beginEdit() },
                            onEditEnd = { finishEdit() },
                            onToggleOriginalAudio = {
                                commitEdit { p -> p.copy(originalAudio = !p.originalAudio) }
                            },
                            onSeparate = { target -> separateAudio(target) },
                        )

                        AudioPanelTab.VOICE -> {
                            val target = clip?.takeIf {
                                audioEffectEligible(it, selectedClipKind)
                            }
                            if (target == null) {
                                PanelHint("选择一个视频或音频片段以设置变声")
                            } else {
                                VoicePanel(
                                    voice = target.voice,
                                    onPick = { next ->
                                        commitEdit { p ->
                                            p.updateClip(target.id) { it.copy(voice = next) }
                                        }
                                    },
                                )
                            }
                        }

                        AudioPanelTab.DENOISE -> {
                            val target = clip?.takeIf {
                                audioEffectEligible(it, selectedClipKind)
                            }
                            if (target == null) {
                                PanelHint("选择一个视频或音频片段以设置降噪")
                            } else {
                                DenoisePanel(
                                    denoise = target.denoise,
                                    onPick = { next ->
                                        commitEdit { p ->
                                            p.updateClip(target.id) { it.copy(denoise = next) }
                                        }
                                    },
                                )
                            }
                        }

                        AudioPanelTab.BEAT -> BeatPanel(
                            clip = clip,
                            clipKind = selectedClipKind,
                            project = current,
                            analysis = clip?.let { beatAnalyses[it.id] },
                            analysing = analysingBeats,
                            transitionKind = beatTransitionKind,
                            onTransitionKind = { beatTransitionKind = it },
                            onAnalyse = { clip?.let { analyseBeats(it) } },
                            onSlice = { clip?.let { sliceAtBeats(it, beatAnalyses[it.id]) } },
                            onToggleBeats = {
                                updateProject { p -> p.copy(showBeats = !p.showBeats) }
                            },
                            onTogglePulse = {
                                commitEdit { p -> p.copy(beatPulse = !p.beatPulse) }
                            },
                            onClearMarkers = { clearAllBeatMarkers() },
                        )

                        AudioPanelTab.MIXER -> {
                            val proj = current
                            if (proj == null) {
                                PanelHint("工程尚未加载")
                            } else {
                                val mix = remember(proj, mixerRms) {
                                    AudioMix.loudness(proj, mixerRms)
                                }
                                MixerPanel(
                                    project = proj,
                                    loudness = mix,
                                    loading = mixerRmsLoading,
                                    onTrackVolumeLive = { track, value ->
                                        applyTrackVolumeLive(track, value)
                                    },
                                    onToggleMute = { track ->
                                        commitEdit { p ->
                                            p.updateTrack(track.id) {
                                                it.copy(muted = !it.muted)
                                            }
                                        }
                                    },
                                    onToggleSolo = { track ->
                                        // Monitoring-only UI state: persisted with
                                        // the project but never read by export (#106).
                                        updateProject { p ->
                                            p.updateTrack(track.id) {
                                                it.copy(solo = !it.solo)
                                            }
                                        }
                                    },
                                    onEditStart = { beginEdit() },
                                    onEditEnd = { finishEdit() },
                                )
                            }
                        }
                    }

                    EditorPanelKind.ADJUST -> ColorAdjustPanel(
                        adjust = current?.colorAdjust ?: ColorAdjust(),
                        onLiveChange = { updateColorAdjust(it) },
                        onEditStart = { beginEdit() },
                        onEditEnd = { finishEdit() },
                        onReset = {
                            commitEdit { p -> p.copy(colorAdjust = ColorAdjust()) }
                            showToast("已重置调节")
                        },
                    )

                    EditorPanelKind.BLEND -> {
                        val target = clip
                        if (target == null) {
                            PanelHint("选择一个视频或贴纸片段")
                        } else {
                            BlendPanel(
                                current = target.blend,
                                onPick = { mode -> setClipBlend(target, mode) },
                            )
                        }
                    }

                    EditorPanelKind.MASK -> {
                        val target = clip
                        if (target == null) {
                            PanelHint("选择一个片段")
                        } else {
                            MaskPanel(
                                mask = target.mask,
                                onShapeChange = { shape ->
                                    val next = (target.mask ?: MaskSpec())
                                        .copy(shape = shape)
                                        .normalized()
                                        .takeIf { it.isActive }
                                    commitEdit { p -> p.updateClip(target.id) { it.copy(mask = next) } }
                                },
                                onLiveChange = { next -> setClipMaskLive(target, next) },
                                onEditStart = { beginEdit() },
                                onEditEnd = { finishEdit() },
                            )
                        }
                    }

                    EditorPanelKind.CHROMA -> {
                        val target = clip?.takeIf { chromaEligible(it, selectedClipKind) }
                        if (target == null) {
                            PanelHint("抠图仅支持视频或画中画层")
                        } else {
                            ChromaKeyPanel(
                                chroma = target.chromaKey,
                                picking = chromaPicking,
                                onTogglePicking = { chromaPicking = !chromaPicking },
                                onLiveChange = { next -> setClipChromaLive(target, next) },
                                onEditStart = { beginEdit() },
                                onEditEnd = { finishEdit() },
                                onDisable = {
                                    chromaPicking = false
                                    commitEdit { p ->
                                        p.updateClip(target.id) { it.copy(chromaKey = null) }
                                    }
                                },
                            )
                        }
                    }

                    EditorPanelKind.BEAUTY -> {
                        val target = clip?.takeIf { beautyEligible(it, selectedClipKind) }
                        if (target == null) {
                            PanelHint("美颜仅支持视频 / 图片片段")
                        } else {
                            BeautyPanel(
                                beauty = target.beauty,
                                onLiveChange = { next -> setClipBeautyLive(target, next) },
                                onPickPreset = { preset ->
                                    val next = preset?.levels
                                        ?.normalized()
                                        ?.takeIf { !it.isNeutral }
                                    commitEdit { p ->
                                        p.updateClip(target.id) { it.copy(beauty = next) }
                                    }
                                },
                                onEditStart = { beginEdit() },
                                onEditEnd = { finishEdit() },
                            )
                        }
                    }

                    EditorPanelKind.RATIO -> {
                        val proj = current
                        if (proj == null) {
                            PanelHint("先创建一个工程")
                        } else {
                            RatioPanel(
                                project = proj,
                                onPick = { aspect -> applyAspect(aspect) },
                                onBackgroundChange = { next -> commitCanvasBackground(next) },
                                onBackgroundLive = { next -> updateCanvasBackgroundLive(next) },
                                onEditStart = { beginEdit() },
                                onEditEnd = { finishEdit() },
                            )
                        }
                    }

                    EditorPanelKind.EFFECT -> EffectPickerPanel(
                        onPick = { preset ->
                            addEffectItemOf(TrackKind.EFFECT, preset.name, null, null)
                            panelKind = null
                        },
                    )

                    EditorPanelKind.FILTER -> {
                        // The strength of the picked filter item stays editable
                        // from the timeline header; the panel adds new ones.
                        val target = clip?.takeIf {
                            selectedClipKind == TrackKind.FILTER && it.isEffectItem
                        }
                        FilterPickerPanel(
                            selectedFilterId = target?.filterId,
                            luts = importedLuts,
                            importing = lutImporting,
                            onPick = { preset ->
                                addEffectItemOf(TrackKind.FILTER, null, preset.name, null)
                                panelKind = null
                            },
                            onPickLut = { entry ->
                                val lut = LutRef(entry.name, entry.hash, entry.size)
                                addEffectItemOf(TrackKind.FILTER, null, FilterPreset.LUT_ID, lut)
                                panelKind = null
                            },
                            onImport = {
                                lutPicker.launch(arrayOf("*/*"))
                            },
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
            )
        }

        // Issue #48: a successful export stays reachable after the result
        // dialog closes — one tap opens the player, one shares the file.
        val saved = exportSaved
        if (saved != null) {
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(16.dp),
                containerColor = Palette.SurfaceHi,
                contentColor = Palette.Ink,
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { openExport(saved) }) {
                            Text("打开", color = Palette.Accent)
                        }
                        TextButton(onClick = { shareExport(saved) }) {
                            Text("分享", color = Palette.Accent)
                        }
                    }
                },
            ) {
                Text(
                    text = "已保存到导出 · ${saved.name}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // Single-clip 变速, opened from the clip tool row. Works for a recorded
    // take exactly like any imported audio clip (issue #86).
    val speedClip = clipSpeedTarget?.let { id ->
        project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
    }
    if (speedClip != null) {
        AlertDialog(
            onDismissRequest = { clipSpeedTarget = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("变速") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TimeChip(
                            label = "常规",
                            active = !clipSpeedCurveTab,
                            onClick = { clipSpeedCurveTab = false },
                        )
                        TimeChip(
                            label = "曲线",
                            active = clipSpeedCurveTab,
                            onClick = { clipSpeedCurveTab = true },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (!clipSpeedCurveTab) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.2f× · %.2f 秒",
                                clipSpeedValue,
                                1f / clipSpeedValue,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = Palette.Accent,
                        )
                        Spacer(Modifier.height(8.dp))
                        GlassSlider(
                            value = clipSpeedValue,
                            onValueChange = { clipSpeedValue = it },
                            onValueChangeFinished = {},
                            valueRange = REGULAR_MIN_SPEED..REGULAR_MAX_SPEED,
                            modifier = Modifier.fillMaxWidth(),
                            description = "速度",
                        )
                        Text(
                            text = "片段时长随速度变化，后面的片段保持原位置。",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    } else {
                        Text(
                            text = "当前 ${speedCurveLive} · 时长 " +
                                String.format(
                                    Locale.US,
                                    "%.2f 秒",
                                    SpeedCurve.of(clipSpeedCurve.points)
                                        .durationMs(speedClip.sourceSpanMs()) / 1000f,
                                ),
                            style = MaterialTheme.typography.titleMedium,
                            color = Palette.Accent,
                        )
                        Spacer(Modifier.height(8.dp))
                        SpeedCurveEditor(
                            curve = clipSpeedCurve,
                            onCurveChange = { next ->
                                clipSpeedCurve = next
                                speedCurveLive = next.summary()
                            },
                            onLiveSpeed = { speed ->
                                speedCurveLive = String.format(Locale.US, "%.1fx", speed)
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "拖动圆点调速度，点空白处加一个点，长按圆点删除。",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {
                                clipSpeedCurve = SpeedCurve.DEFAULT
                                speedCurveLive = SpeedCurve.DEFAULT.summary()
                            }) {
                                Text("重置", color = Palette.Accent2)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (clipSpeedCurveTab) {
                        val curve = clipSpeedCurve
                        commitEdit { p -> p.respeedCurveClip(speedClip.id, curve) }
                        showToast("曲线变速 ${curve.summary()}")
                    } else {
                        val speed = clipSpeedValue.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED)
                        commitEdit { p -> p.respeedClip(speedClip.id, speed) }
                        showToast(String.format(Locale.US, "速度 %.2f×", speed))
                    }
                    clipSpeedTarget = null
                    refreshPlayback()
                }) {
                    Text("应用", color = Palette.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { clipSpeedTarget = null }) {
                    Text("取消", color = Palette.Muted)
                }
            },
        )
    }

    if (recordRationale) {
        AlertDialog(
            onDismissRequest = { recordRationale = false },
            title = { Text("需要麦克风权限") },
            text = {
                Text(
                    "录音和配音需要访问麦克风。录音时画面会继续播放，" +
                        "但只会录入麦克风声音，不会录入视频原声；监听保持关闭以避免啸叫。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        recordRationale = false
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                ) { Text("去授权") }
            },
            dismissButton = {
                TextButton(onClick = { recordRationale = false }) { Text("取消") }
            },
        )
    }

    if (recordSheetOpen || recorderState.active) {
        RecordingSheet(
            state = recorderState,
            onPause = { VoiceRecordService.pause(context) },
            onResume = { VoiceRecordService.resume(context) },
            onStop = { VoiceRecordService.stop(context) },
            onCancel = { VoiceRecordService.cancel(context) },
        )
    }

    if (addSheet) {
        MaterialSheet(
            repository = repository,
            vaultStore = vaultStore,
            onDismiss = { addSheet = false },
            onAdd = { kind, items ->
                addSheet = false
                addMediaClips(kind, items)
            },
            onAddVault = { entries ->
                runCatching { importVaultEntries(entries) }.onFailure {
                    showToast("导入保险箱素材失败")
                }
            },
            onAddText = {
                addSheet = false
                val base = project ?: return@MaterialSheet
                val clip = newTextClip(base, playback.playheadMs)
                commitEdit { p -> p.addClip(TrackKind.TEXT, clip) }
                selectedClipId = clip.id
                refreshPlayback()
            },
            onAddSticker = {
                addSheet = false
                stickerSheetFor = ""
            },
        )
    }

    if (moreSheet) {
        MoreToolsSheet(
            active = { tool ->
                when (tool) {
                    EditorTool.ADJUST -> panelKind == EditorPanelKind.ADJUST
                    EditorTool.RATIO -> panelKind == EditorPanelKind.RATIO
                    EditorTool.MASK -> panelKind == EditorPanelKind.MASK
                    EditorTool.BLEND -> panelKind == EditorPanelKind.BLEND
                    else -> false
                }
            },
            onDismiss = { moreSheet = false },
            onPick = { tool ->
                moreSheet = false
                when (tool) {
                    EditorTool.ADJUST -> openPanel(EditorPanelKind.ADJUST)
                    EditorTool.RATIO -> openPanel(EditorPanelKind.RATIO)
                    EditorTool.MASK -> openPanel(EditorPanelKind.MASK)
                    EditorTool.BLEND -> openPanel(EditorPanelKind.BLEND)
                    else -> Unit
                }
            },
        )
    }

    val pickerTarget = stickerSheetFor
    if (pickerTarget != null) {
        val target = pickerTarget.takeIf { it.isNotBlank() }
        val targetClip = target?.let { id ->
            project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
        }
        val importedStickers = project?.tracks.orEmpty()
            .flatMap { it.clips }
            .mapNotNull { it.stickerPath }
            .distinct()
            .mapIndexed { index, path ->
                ImportedSticker(path, "已导入 ${index + 1}")
            }
        StickerPickerDialog(
            selected = targetClip?.stickerAsset ?: targetClip?.stickerPath,
            imported = importedStickers,
            onDismiss = { stickerSheetFor = null },
            onPickBuiltin = { assetId ->
                stickerSheetFor = null
                if (target != null) {
                    commitEdit { p ->
                        p.updateClip(target) {
                            it.copy(
                                stickerAsset = assetId,
                                stickerPath = null,
                                stickerAnimated = false,
                            )
                        }
                    }
                } else {
                    val base = project ?: return@StickerPickerDialog
                    val clip = newStickerClip(base, playback.playheadMs, stickerAsset = assetId)
                    commitEdit { p -> p.addClip(TrackKind.STICKER, clip) }
                    selectedClipId = clip.id
                    refreshPlayback()
                }
            },
            onPickImported = { path ->
                stickerSheetFor = null
                val animated = project?.tracks.orEmpty()
                    .flatMap { it.clips }
                    .firstOrNull { it.stickerPath == path }
                    ?.stickerAnimated ?: false
                if (target != null) {
                    commitEdit { p ->
                        p.updateClip(target) {
                            it.copy(
                                stickerAsset = null,
                                stickerPath = path,
                                stickerAnimated = animated,
                            )
                        }
                    }
                } else {
                    val base = project ?: return@StickerPickerDialog
                    val clip = newStickerClip(
                        base,
                        playback.playheadMs,
                        stickerPath = path,
                        animated = animated,
                    )
                    commitEdit { p -> p.addClip(TrackKind.STICKER, clip) }
                    selectedClipId = clip.id
                    refreshPlayback()
                }
            },
            onPickImage = {
                pendingStickerClipId = target
                stickerSheetFor = null
                pickStickerImage.launch(
                    arrayOf("image/png", "image/jpeg", "image/webp", "image/gif"),
                )
            },
        )
    }

    // Transition picker (issue #16, #100): 20 local GL transitions and a
    // 0.2–2 s slider for the join before the chosen clip, plus 应用到全部.
    val transitionTarget = transitionSheetFor?.let { id ->
        project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
    }
    if (transitionTarget != null) {
        val pair = joinPair(transitionTarget.id)
        if (pair == null) {
            transitionSheetFor = null
        } else {
            TransitionPickerSheet(
                incoming = transitionTarget,
                prev = pair.first,
                onDismiss = { transitionSheetFor = null },
                onApply = { kind, durationMs -> applyTransition(transitionTarget, kind, durationMs) },
                onApplyAll = { kind, durationMs -> applyTransitionToAll(kind, durationMs) },
            )
        }
    }

    // Long-press on an existing badge: 修改 / 删除.
    val transitionActionTarget = transitionActionsFor?.let { id ->
        project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
    }
    if (transitionActionTarget != null) {
        val current = transitionActionTarget.transitionIn
        if (current == null) {
            transitionActionsFor = null
        } else {
            AlertDialog(
                onDismissRequest = { transitionActionsFor = null },
                containerColor = Palette.SurfaceHi,
                titleContentColor = Palette.Ink,
                textContentColor = Palette.Muted,
                title = { Text("转场") },
                text = { Text(transitionSummary(current)) },
                confirmButton = {
                    TextButton(onClick = {
                        transitionActionsFor = null
                        transitionSheetFor = transitionActionTarget.id
                    }) {
                        Text("修改", color = Palette.Accent)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { removeTransition(transitionActionTarget.id) }) {
                            Text("删除", color = Palette.Danger)
                        }
                        TextButton(onClick = { transitionActionsFor = null }) {
                            Text("取消", color = Palette.Muted)
                        }
                    }
                },
            )
        }
    }

    longPressClip?.let { clip ->        val base = project
        val kind = base?.trackOf(clip.id)?.kind ?: trackKindOf(clip)
        val canCopySplitDelete = true
        val canMute = kind == TrackKind.VIDEO || kind == TrackKind.AUDIO
        val canExtractAudio = kind == TrackKind.VIDEO && clip.sourcePath.isNotBlank()
        val canSplit = base != null && playback.playheadMs - clip.timelineStartMs >= MIN_CLIP_MS &&
            clip.endMs() - playback.playheadMs >= MIN_CLIP_MS
        fun withEdit(change: (Project) -> Project) {
            val p = project ?: return
            project = change(p)
            longPressClip = null
            refreshPlayback()
        }
        AlertDialog(
            onDismissRequest = { longPressClip = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("片段操作") },
            text = {
                Text(
                    clip.text?.text?.takeIf { it.isNotBlank() }
                        ?: clip.sourcePath.substringAfterLast('/')
                            .ifBlank { if (clip.isStickerClip()) "贴纸" else "片段" },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteClip(clip)
                    longPressClip = null
                }) {
                    Text("删除", color = Palette.Danger)
                }
            },
            dismissButton = {
                Row {
                    if (canCopySplitDelete) {
                        TextButton(onClick = {
                            longPressClip = null
                            duplicateClip(clip)
                        }) {
                            Text("复制", color = Palette.Accent)
                        }
                        TextButton(
                            enabled = canSplit,
                            onClick = {
                                longPressClip = null
                                splitClip(clip)
                            },
                        ) {
                            Text(
                                "分割",
                                color = if (canSplit) Palette.Accent else Palette.Muted,
                            )
                        }
                        if (canMute) {
                            val muted = base?.trackOf(clip.id)?.muted == true
                            TextButton(onClick = {
                                withEdit { p ->
                                    p.trackOf(clip.id)?.let { t ->
                                        p.updateTrack(t.id) { it.copy(muted = !it.muted) }
                                    } ?: p
                                }
                            }) {
                                Text(if (muted) "取消静音" else "静音", color = Palette.Accent)
                            }
                        }
                        if (canExtractAudio) {
                            TextButton(
                                enabled = !extracting,
                                onClick = {
                                    longPressClip = null
                                    extracting = true
                                    val source = clip.sourcePath
                                    val startMs = clip.inMs
                                    val endMs = clip.outMs
                                    scope.launch {
                                        val saved = withContext(Dispatchers.IO) {
                                            extractAudio(source, startMs, endMs)
                                        }
                                        extracting = false
                                        showToast(
                                            if (saved != null) "已提取音频：${File(saved).name}"
                                            else "提取音频失败",
                                        )
                                    }
                                },
                            ) {
                                Text("提取音频", color = Palette.Accent)
                            }
                        }
                    }
                }
            },
        )
    }

    // 素材已移动 → 重新定位 (EDITOR-SPEC §15, issue #23b): candidates ranked by
    // name similarity; retargeting keeps the clip's timing and effects.
    val relinkTarget = relinkClipId?.let { id ->
        project?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
    }
    if (relinkTarget != null) {
        RelinkSheet(
            clip = relinkTarget,
            repository = repository,
            onDismiss = { relinkClipId = null },
            onPick = { item ->
                val base = project ?: return@RelinkSheet
                commitEdit { p ->
                    p.updateClip(relinkTarget.id) { clip ->
                        clip.copy(sourcePath = item.file.absolutePath)
                    }
                }
                missingClipIds = missingClipIds - relinkTarget.id
                relinkClipId = null
                refreshPlayback()
                showToast("已重新定位「${item.name}」")
            },
        )
    }

    if (showPlaybackStats) {
        AlertDialog(
            onDismissRequest = { showPlaybackStats = false },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("播放诊断") },
            text = { Text(playback.stats.summary()) },
            confirmButton = {
                TextButton(onClick = { showPlaybackStats = false }) {
                    Text("关闭", color = Palette.Accent)
                }
            },
        )
    }

    trimDialog?.let { dialog ->
        TrimTimeDialog(
            state = dialog,
            onValueChange = { trimDialog = dialog.copy(value = it, error = false) },
            onDismiss = { trimDialog = null },
            onConfirm = {
                val target = parseTrimTimeMs(dialog.value)
                val base = project
                val clip = base?.tracks?.flatMap { it.clips }
                    ?.firstOrNull { it.id == dialog.clipId }
                if (target == null || base == null || clip == null) {
                    trimDialog = dialog.copy(error = true)
                    return@TrimTimeDialog
                }
                val updated = trimClipTo(clip, dialog.handle, target)
                if (updated == clip) {
                    trimDialog = dialog.copy(error = true)
                } else {
                    commitEdit { p -> p.updateClip(updated.id) { updated } }
                    trimDialog = null
                }
            },
        )
    }

    if (exportSheet && current != null) {
        // A project that never chose a preset (old file or fresh) starts from
        // the last settings used anywhere in the app (issue #21).
        val stored = current.exportSettings
        val remembered = if (stored == ExportSettings()) {
            // Reuse the last preset, but never carry a stored frame rate: the
            // sheet defaults to 原始 so a 30 fps project is not exported at a
            // remembered 60 (issue #21b). 60 stays available as an explicit
            // choice and is then saved on this project.
            loadExportPrefs(context)?.copy(fps = 0) ?: stored
        } else {
            stored
        }
        val initial = if (!hevcSupported && remembered.codec == ExportCodec.HEVC) {
            remembered.copy(codec = ExportCodec.H264)
        } else {
            remembered
        }
        ExportSheet(
            project = current,
            initial = initial,
            hevcSupported = hevcSupported,
            playheadMs = playback.playheadMs,
            mixerRms = mixerRms,
            onDismiss = { exportSheet = false },
            onStart = { settings, cover -> startExport(settings, cover = cover) },
            proxyActiveCount = proxyStates.values.count {
                it.state == ProxyState.QUEUED || it.state == ProxyState.GENERATING
            },
            onCancelProxies = { proxyStore?.cancelAll() },
            onProxyPreviewChange = { enabled ->
                if (!enabled) proxyStore?.cancelAll()
                updateProject { it.copy(proxyPreview = enabled) }
            },
        )
    }

    export?.let { state ->
        ExportDialog(
            state = state,
            onCancel = {
                if (state.running) {
                    if (glExport) ExportService.cancel(context) else exporter.cancel()
                } else {
                    export = null
                    // Dropping a failed run's offer also drops its partial file,
                    // prepared audio, finished segments and cover temp (#47, #72).
                    scope.launch(Dispatchers.IO) {
                        val stateStore = ExportStateStore(store)
                        stateStore.load(projectId)?.let { persisted ->
                            runCatching { File(persisted.outputPath).delete() }
                            persisted.audioPath?.let { path ->
                                runCatching { File(path).deleteRecursively() }
                            }
                            persisted.segmentDir?.let { path ->
                                runCatching { File(path).deleteRecursively() }
                            }
                            ExportCover.discard(persisted.cover)
                            stateStore.clear(projectId)
                        }
                    }
                }
            },
            onRetry = if (state.canRetry) {
                {
                    export = null
                    val current = project
                    if (current != null) {
                        startExport(current.exportSettings, resume = true)
                    }
                }
            } else {
                null
            },
        )
    }

    pendingRecovery?.let { staged ->
        AlertDialog(
            onDismissRequest = { pendingRecovery = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text("检测到未保存的编辑") },
            text = { Text("「${staged.name}」上次编辑在保存前中断，可恢复上次编辑。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRecovery = null
                    scope.launch {
                        val accepted = withContext(Dispatchers.IO) {
                            runCatching { store.acceptRecovery(projectId) }.getOrNull()
                        } ?: staged
                        project = accepted
                        history.reset(accepted)
                        historyVersion++
                        playback.seek(accepted, accepted.playheadMs)
                        showToast("已恢复上次编辑")
                    }
                }) { Text("恢复上次编辑", color = Palette.Accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingRecovery = null
                    scope.launch {
                        withContext(Dispatchers.IO) { store.discardRecovery(projectId) }
                        showToast("已放弃未保存的编辑")
                    }
                }) { Text("放弃", color = Palette.Muted) }
            },
        )
    }

    exportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            containerColor = Palette.SurfaceHi,
            titleContentColor = Palette.Ink,
            textContentColor = Palette.Muted,
            title = { Text(if (result.ok) "导出完成" else "导出失败") },
            text = {
                Text(
                    if (result.ok) {
                        exportResultText(result)
                    } else {
                        result.error ?: "导出失败，请重试"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { exportResult = null }) {
                    Text("好", color = Palette.Accent)
                }
            },
        )
    }
}

/** Chinese label of a track kind used by the add-track actions (issue #52). */
private fun trackKindLabel(kind: TrackKind): String = when (kind) {
    TrackKind.VIDEO -> "视频轨"
    TrackKind.AUDIO -> "音频轨"
    TrackKind.TEXT -> "文字轨"
    TrackKind.STICKER -> "贴纸轨"
    TrackKind.EFFECT -> "特效轨"
    TrackKind.FILTER -> "滤镜轨"
}

/**
 * `+ 视频轨 / + 文字轨 / + 贴纸轨 / + 音频轨` under the strip (issue #52).
 * Each action inserts one more track of that kind; horizontal scrolling keeps
 * all four reachable on narrow screens and at large font scales.
 */
@Composable
private fun TrackAddRow(onAdd: (TrackKind) -> Unit) {
    Row(
        // Hosted by the strip's option row (#90), so it does not scroll or
        // fill the width on its own.
        modifier = Modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(TrackKind.VIDEO, TrackKind.TEXT, TrackKind.STICKER, TrackKind.AUDIO)
            .forEach { kind ->
                val label = "+ " + trackKindLabel(kind)
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clickable(onClickLabel = label) { onAdd(kind) }
                        .a11yButton(label, onTap = { onAdd(kind) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .height(ControlHeight.sm)
                            .clip(Radii.controlShape)
                            .background(Palette.SurfaceHi)
                            .border(1.dp, Palette.Line, Radii.controlShape)
                            .padding(horizontal = Spacing.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Muted,
                        )
                    }
                }
            }
    }
}

/**
 * One extra slot appended to a contextual row (issue #101): 抠图 is shown only
 * for video / PIP clips, so it is not part of the kind-derived tool list.
 */
private data class ExtraToolSlot(
    val label: String,
    val icon: ImageVector,
    val active: Boolean,
    val onClick: () -> Unit,
)

/**
 * Contextual tool row (issue #68). [tools] comes from [EditorToolRows], so the
 * row is replaced — not appended — when the selection changes.
 *
 * Portrait: one equal-width slot per tool (issue #94). Eight slots at 1f
 * weight share the full width, so the row never scrolls sideways and the last
 * slot is never clipped. Landscape keeps the vertical 56×40 rail.
 */
@Composable
private fun ContextualToolRow(
    tools: List<EditorTool>,
    enabled: (EditorTool) -> Boolean,
    active: (EditorTool) -> Boolean,
    onTool: (EditorTool) -> Unit,
    extras: List<ExtraToolSlot> = emptyList(),
) {
    // Fills the 56 dp bottom bar. Portrait gives every slot an equal share;
    // the landscape rail is narrower than its column, so the row turns into a
    // scrolling column instead (doc rule 4, #90).
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val vertical = maxWidth < maxHeight
        if (vertical) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                tools.forEach { tool ->
                    EditorToolButton(
                        tool = tool,
                        enabled = enabled(tool),
                        active = active(tool),
                        onClick = { onTool(tool) },
                        compact = true,
                    )
                }
                extras.forEach { extra ->
                    ToolRailAction(
                        icon = extra.icon,
                        label = extra.label,
                        enabled = true,
                        active = extra.active,
                        onClick = extra.onClick,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EditorLayout.TOOL_ROW_DP.dp)
                    .padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tools.forEach { tool ->
                    ToolRowSlot(
                        tool = tool,
                        enabled = enabled(tool),
                        active = active(tool),
                        onClick = { onTool(tool) },
                        modifier = Modifier.weight(1f),
                    )
                }
                extras.forEach { extra ->
                    ExtraToolRowSlot(
                        label = extra.label,
                        icon = extra.icon,
                        active = extra.active,
                        onClick = extra.onClick,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Equal-width slot matching [ToolRowSlot] for the 抠图 extra action (#101). */
@Composable
private fun ExtraToolRowSlot(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) Palette.Accent else Palette.Ink
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClickLabel = label, onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .width(24.dp)
                .height(2.dp)
                .background(if (active) Palette.Accent else Color.Transparent),
        )
    }
}

/**
 * One primary-row slot (issue #94): equal width, 56 dp high, a 20 dp icon over
 * a 10 sp label, and a 2 dp accent underline while its panel is open. There is
 * no pill background, so eight slots fit a 360 dp wide screen at ≥ 44 dp each.
 */
@Composable
private fun ToolRowSlot(
    tool: EditorTool,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = when {
        !enabled -> Palette.Muted.copy(alpha = 0.4f)
        active -> Palette.Accent
        else -> Palette.Ink
    }
    Column(
        modifier = modifier
            .fillMaxHeight()
            .then(
                if (enabled) Modifier.clickable(onClickLabel = tool.label, onClick = onClick) else Modifier,
            )
            .a11yButton(
                tool.label,
                selected = active,
                enabled = enabled,
                onTap = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = toolIcon(tool),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = tool.label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .width(24.dp)
                .height(2.dp)
                .background(if (active) Palette.Accent else Color.Transparent),
        )
    }
}

/**
 * 更多 sheet of the primary tool row (issue #94): keeps 调节 / 比例 / 蒙版 /
 * 混合 one tap away without spending four of the row's eight slots. Picking an
 * entry closes the sheet and opens the same secondary panel the row used to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreToolsSheet(
    active: (EditorTool) -> Boolean,
    onDismiss: () -> Unit,
    onPick: (EditorTool) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "更多",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
            Text(
                "调节 · 比例 · 蒙版 · 混合",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    EditorTool.ADJUST,
                    EditorTool.RATIO,
                    EditorTool.MASK,
                    EditorTool.BLEND,
                ).forEach { tool ->
                    val selected = active(tool)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp)
                            .clip(Radii.controlShape)
                            .background(
                                if (selected) Palette.Accent.copy(alpha = 0.16f)
                                else Palette.Surface.copy(alpha = 0.6f),
                            )
                            .border(
                                1.dp,
                                if (selected) Palette.Accent else Palette.Line,
                                Radii.controlShape,
                            )
                            .clickable(
                                onClickLabel = tool.label,
                                onClick = { onPick(tool) },
                            )
                            .a11yButton(tool.label, selected = selected) {
                                onPick(tool)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = toolIcon(tool),
                            contentDescription = null,
                            tint = if (selected) Palette.Accent else Palette.Ink,
                            modifier = Modifier.size(IconSize.md),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = tool.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Palette.Accent else Palette.Ink,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** One 56×40 rail cell: 20 dp icon over an 11 sp label (landscape, #90). */
@Composable
private fun ToolRailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    active: Boolean = false,
    activeIcon: androidx.compose.ui.graphics.vector.ImageVector = icon,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> Palette.Muted.copy(alpha = 0.4f)
        active -> Palette.Accent
        else -> Palette.Ink
    }
    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 44.dp)
            .clip(Radii.controlShape)
            .background(if (active) Palette.Accent.copy(alpha = 0.16f) else Color.Transparent)
            .then(
                if (enabled) Modifier.clickable(onClickLabel = label, onClick = onClick) else Modifier,
            )
            .a11yButton(label, selected = active, enabled = enabled, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = if (active) activeIcon else icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(IconSize.md),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = tint,
                maxLines = 1,
            )
        }
    }
}

/** One 36 dp icon+label action; the icon comes from [toolIcon]. */
@Composable
private fun EditorToolButton(
    tool: EditorTool,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    /** Landscape rail: 56×40 icon-over-label cell instead of icon beside label. */
    compact: Boolean = false,
) {
    if (compact) {
        ToolRailAction(
            icon = toolIcon(tool),
            activeIcon = toolIcon(tool, filled = true),
            label = tool.label,
            enabled = enabled,
            active = active,
            onClick = onClick,
        )
    } else {
        ToolbarAction(
            icon = toolIcon(tool),
            activeIcon = toolIcon(tool, filled = true),
            label = tool.label,
            enabled = enabled,
            active = active,
            onClick = onClick,
        )
    }
}

/** Icon of one tool; the filled variant marks the active project panel. */
private fun toolIcon(tool: EditorTool, filled: Boolean = false): ImageVector = when (tool) {
    EditorTool.EDIT -> if (filled) Icons.Filled.Movie else Icons.Outlined.Movie
    EditorTool.AUDIO -> if (filled) {
        Icons.Filled.VolumeUp
    } else {
        Icons.AutoMirrored.Outlined.VolumeUp
    }
    EditorTool.TEXT -> if (filled) Icons.Filled.TextFields else Icons.Outlined.TextFields
    EditorTool.STICKER -> if (filled) {
        Icons.Filled.EmojiEmotions
    } else {
        Icons.Outlined.EmojiEmotions
    }
    EditorTool.PIP -> Icons.Outlined.PictureInPictureAlt
    EditorTool.ADJUST -> Icons.Outlined.Tune
    EditorTool.BLEND -> Icons.Outlined.Tune
    EditorTool.MASK -> Icons.Outlined.CropSquare
    EditorTool.EFFECT -> Icons.Outlined.AutoAwesome
    EditorTool.FILTER -> Icons.Outlined.FilterVintage
    EditorTool.RATIO -> Icons.Outlined.AspectRatio
    EditorTool.EXPORT -> if (filled) Icons.Filled.IosShare else Icons.Outlined.IosShare
    EditorTool.SPLIT -> if (filled) Icons.Filled.ContentCut else Icons.Outlined.ContentCut
    EditorTool.SPEED -> if (filled) Icons.Filled.Speed else Icons.Outlined.Speed
    EditorTool.VOLUME -> if (filled) {
        Icons.Filled.VolumeUp
    } else {
        Icons.AutoMirrored.Outlined.VolumeUp
    }
    EditorTool.ANIMATION -> Icons.Outlined.Animation
    EditorTool.COPY -> if (filled) Icons.Filled.ContentCopy else Icons.Outlined.ContentCopy
    EditorTool.DELETE -> if (filled) Icons.Filled.Delete else Icons.Outlined.Delete
    EditorTool.MORE -> if (filled) Icons.Filled.MoreVert else Icons.Outlined.MoreVert
    EditorTool.STYLE -> Icons.Outlined.Style
    EditorTool.POSITION -> Icons.Outlined.OpenWith
    EditorTool.UNDO -> if (filled) {
        Icons.AutoMirrored.Filled.Undo
    } else {
        Icons.AutoMirrored.Outlined.Undo
    }
    EditorTool.REDO -> if (filled) {
        Icons.AutoMirrored.Filled.Redo
    } else {
        Icons.AutoMirrored.Outlined.Redo
    }
}

/** True while the panel belongs to the selected text/sticker clip's kind. */
private fun clipPanelOpen(kind: TrackKind?, panel: EditorPanelKind?): Boolean =
    (kind == TrackKind.TEXT && panel == EditorPanelKind.TEXT) ||
        (kind == TrackKind.STICKER && panel == EditorPanelKind.STICKER)

/** `分割` is available only while a clip straddles the playhead. */
private fun Project.hasSplittableClipAt(atMs: Long): Boolean = tracks.any { track ->
    track.clips.any { clip ->
        atMs - clip.timelineStartMs >= MIN_CLIP_MS && clip.endMs() - atMs >= MIN_CLIP_MS
    }
}

/**
 * Toolbar shown while multi-select is active (issue #46): batch 删除 / 复制 /
 * 静音 / 变速 / 加转场 / 取消. Every action goes through [TimelineScreen]'s
 * `applyBatch`, so the whole batch records one undo entry.
 */
@Composable
private fun BatchToolbar(
    allMuted: Boolean,
    transitionEnabled: Boolean,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onToggleMute: () -> Unit,
    onSpeed: () -> Unit,
    onTransition: () -> Unit,
    onCancel: () -> Unit,
) {
    // Same 56 dp pinned bar as the normal tool row (#90).
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val vertical = maxWidth < maxHeight
        val gap = Spacing.xs
        if (vertical) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                listOf(
                    Triple(Icons.Outlined.Delete, "删除", onDelete),
                    Triple(Icons.Outlined.ContentCopy, "复制", onDuplicate),
                    Triple(
                        if (allMuted) Icons.AutoMirrored.Outlined.VolumeUp
                        else Icons.AutoMirrored.Outlined.VolumeOff,
                        if (allMuted) "取消静音" else "静音",
                        onToggleMute,
                    ),
                    Triple(Icons.Outlined.Speed, "变速", onSpeed),
                    Triple(Icons.Outlined.Movie, "加转场", onTransition),
                    Triple(Icons.Outlined.Close, "取消", onCancel),
                ).forEach { (icon, label, action) ->
                    ToolRailAction(
                        icon = icon,
                        label = label,
                        enabled = label != "加转场" || transitionEnabled,
                        active = label == "静音" && allMuted,
                        onClick = action,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EditorLayout.TOOL_ROW_DP.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            ToolbarAction(
                icon = Icons.Outlined.Delete,
                label = "删除",
                enabled = true,
                onClick = onDelete,
            )
            ToolbarAction(
                icon = Icons.Outlined.ContentCopy,
                label = "复制",
                enabled = true,
                onClick = onDuplicate,
            )
            ToolbarAction(
                icon = if (allMuted) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff,
                activeIcon = if (allMuted) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff,
                label = if (allMuted) "取消静音" else "静音",
                enabled = true,
                active = allMuted,
                onClick = onToggleMute,
            )
            ToolbarAction(
                icon = Icons.Outlined.Speed,
                label = "变速",
                enabled = true,
                onClick = onSpeed,
            )
            ToolbarAction(
                icon = Icons.Outlined.Movie,
                label = "加转场",
                enabled = transitionEnabled,
                onClick = onTransition,
            )
            ToolbarAction(
                icon = Icons.Outlined.Close,
                label = "取消",
                enabled = true,
                onClick = onCancel,
            )
            }
        }
    }
}

/**
 * One compact 36 dp rounded-rect action: 18 dp icon, 8 dp gap, 11 sp label.
 * The icon is outlined while idle and filled while active (#55 icon rule).
 */
@Composable
private fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    active: Boolean = false,
    activeIcon: androidx.compose.ui.graphics.vector.ImageVector = icon,
    /** Rail mode: a 56×40 icon-over-label cell instead of a 36 dp chip. */
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    if (compact) {
        ToolRailAction(
            icon = icon,
            activeIcon = activeIcon,
            label = label,
            enabled = enabled,
            active = active,
            onClick = onClick,
        )
        return
    }
    val tint = when {
        !enabled -> Palette.Muted.copy(alpha = 0.4f)
        active -> Palette.Accent
        else -> Palette.Ink
    }
    // 48 dp hit area around the 36 dp visual (SPEC §16).
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) Modifier.clickable(onClickLabel = label, onClick = onClick) else Modifier,
            )
            .a11yButton(
                label,
                selected = active,
                enabled = enabled,
                onTap = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(ControlHeight.md)
                .clip(Radii.controlShape)
                .background(
                    if (active) Palette.Accent.copy(alpha = 0.16f) else Palette.Surface.copy(alpha = 0.6f),
                )
                .border(
                    1.dp,
                    if (active) Palette.Accent else Palette.Line,
                    Radii.controlShape,
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (active) activeIcon else icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(IconSize.sm),
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = FontSize.xs),
                color = tint,
                maxLines = 1,
            )
        }
    }
}

/** Compact outlined chip used by inspector steppers (32 dp, 12 dp radius). */
@Composable
private fun ToolbarChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) Modifier.clickable(onClickLabel = label, onClick = onClick) else Modifier,
            )
            .a11yButton(
                label,
                selected = active,
                enabled = enabled,
                onTap = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(
                    when {
                        !enabled -> Palette.SurfaceHi.copy(alpha = 0.4f)
                        active -> Palette.Accent.copy(alpha = 0.2f)
                        else -> Palette.SurfaceHi
                    },
                )
                // Selection/active state carries a 2 dp outline (SPEC §16).
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    !enabled -> Palette.Muted.copy(alpha = 0.5f)
                    active -> Palette.Accent
                    else -> Palette.Ink
                },
            )
        }
    }
}

/** Small list of the properties sharing one keyframe time, with 删除 /
 * 复制上一帧值 / 缓动 (EDITOR-SPEC §8.2).
 */
@Composable
internal fun KeyframeActionsDialog(
    clip: Clip,
    atMs: Long,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onCopyPrevious: () -> Unit,
    onEasing: (String) -> Unit,
) {
    val keys = KeyframeEval.keyframesAt(clip, atMs)
    var easingMenu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = {
            Text("关键帧 · ${formatTimelineTime(KeyframeEval.timelineMsAt(clip, atMs))}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("这一时刻的属性", style = MaterialTheme.typography.labelMedium)
                keys.forEach { key ->
                    Text(
                        text = "${keyframePropertyLabel(key.property)} = " +
                            formatKeyframeValue(key.property, key.value),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Ink,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeChip(
                        label = "缓动",
                        active = easingMenu,
                        onClick = { easingMenu = !easingMenu },
                    )
                    Text(
                        text = keys.firstOrNull()?.easing?.let(::easingLabel) ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Accent2,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                if (easingMenu) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EASING_PRESETS.forEach { (label, name) ->
                            TimeChip(
                                label = label,
                                active = keys.all { it.easing == name },
                                onClick = { onEasing(name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDelete) { Text("删除", color = Palette.Danger) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onCopyPrevious) {
                    Text("复制上一帧值", color = Palette.Accent)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = Palette.Muted)
                }
            }
        },
    )
}

/** Chinese label of a stored easing name. */
private fun easingLabel(name: String): String =
    EASING_PRESETS.firstOrNull { it.second == name }?.first ?: "线性"

/** Display value of a key, matching the inspector's units. */
private fun formatKeyframeValue(property: String, value: Float): String = when (property) {
    KeyframeEval.X, KeyframeEval.Y -> String.format(Locale.US, "%.2f", value)
    KeyframeEval.SCALE, KeyframeEval.ALPHA, KeyframeEval.VOLUME ->
        String.format(Locale.US, "%.0f%%", value * 100f)
    KeyframeEval.ROTATION -> String.format(Locale.US, "%.0f°", value)
    else -> String.format(Locale.US, "%.2f", value)
}

/**
 * Transition picker (issues #16, #100): a horizontal row of the 20 local GL
 * transitions, a duration slider bounded by the neighbours, and 添加/修改 +
 * 应用到全部 + 取消. The duration is clamped as the slider moves, so the chip
 * text always shows the value that will be stored.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransitionPickerSheet(
    incoming: Clip,
    prev: Clip,
    onDismiss: () -> Unit,
    onApply: (kind: String, durationMs: Int) -> Unit,
    onApplyAll: (kind: String, durationMs: Int) -> Unit,
) {
    val maxMs = TransitionWindow.maxDurationMs(prev, incoming)
    val existing = TransitionWindow.overlapFor(prev, incoming, incoming.transitionIn)
    var kind by remember(incoming.id, incoming.transitionIn) {
        mutableStateOf(incoming.transitionIn?.kind ?: TransitionKind.DISSOLVE)
    }
    var durationMs by remember(incoming.id, incoming.transitionIn) {
        mutableIntStateOf(
            existing?.transition?.durationMs ?: DEFAULT_TRANSITION_MS,
        )
    }
    if (maxMs < MIN_TRANSITION_MS) {
        // The join shrank below 0.2 s: nothing to edit here.
        LaunchedEffect(incoming.id) { onDismiss() }
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "转场",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
            Text(
                "20 种转场 · 两段之间的过渡 · 最长 ${formatTransitionSeconds(maxMs)} 秒",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TransitionKind.ALL.forEach { candidate ->
                    val active = candidate == kind
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable { kind = candidate }
                            .a11yButton(
                                TransitionKind.label(candidate),
                                selected = active,
                                onTap = { kind = candidate },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .height(ControlHeight.sm)
                                .clip(Radii.controlShape)
                                .background(if (active) Palette.Accent else Palette.Surface)
                                .border(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) Palette.Accent else Palette.Line,
                                    shape = Radii.controlShape,
                                )
                                .padding(horizontal = Spacing.md),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = TransitionKind.label(candidate),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (active) Palette.OnAccent else Palette.Ink,
                            )
                        }
                    }
                }
            }
            Text(
                "时长 ${formatTransitionSeconds(durationMs)} 秒",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
            )
            GlassSlider(
                value = durationMs.toFloat().coerceIn(
                    MIN_TRANSITION_MS.toFloat(),
                    maxMs.toFloat(),
                ),
                onValueChange = { next ->
                    // 50 ms steps keep the chip readable and the stored value
                    // inside the legal window at both ends.
                    val stepped = (next / 50f).roundToInt() * 50
                    durationMs = stepped.coerceIn(
                        MIN_TRANSITION_MS,
                        maxMs,
                    )
                },
                onValueChangeFinished = {},
                valueRange = MIN_TRANSITION_MS.toFloat()..maxMs.toFloat(),
                modifier = Modifier.fillMaxWidth(),
                description = "转场时长",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onApply(kind, durationMs) },
                    shape = Radii.controlShape,
                    contentPadding = PaddingValues(horizontal = Spacing.lg),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Accent,
                        contentColor = Palette.OnAccent,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(ControlHeight.md),
                ) {
                    Text(if (existing != null) "保存" else "添加")
                }
                TextButton(onClick = { onApplyAll(kind, durationMs) }) {
                    Text("应用到全部", color = Palette.Accent)
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", color = Palette.Muted)
                }
            }
            Text(
                text = "${TransitionKind.label(kind)} · 本地 GL 着色器 · 预览与导出一致；兼容（ffmpeg）不支持转场",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

/** `0.5` or `1.2`; whole seconds keep one decimal like the spec's `0.5 s`. */
internal fun formatTransitionSeconds(ms: Int): String =
    String.format(Locale.US, "%.1f", ms / 1000f)

/** State of the numeric trim dialog opened by double-tapping a handle. */
private data class TrimDialogState(
    val clipId: String,
    val handle: TrimHandle,
    val value: String,
    val error: Boolean = false,
    /** Overrides the `精确入点/出点` title for sticker start/end edits. */
    val title: String? = null,
)

@Composable
private fun TrimTimeDialog(
    state: TrimDialogState,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = {
            Text(
                state.title
                    ?: if (state.handle == TrimHandle.LEFT) "精确入点" else "精确出点",
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = state.value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    isError = state.error,
                    label = { Text("mm:ss.S") },
                    supportingText = {
                        Text(
                            if (state.error) "请输入 mm:ss.S，且至少保留 0.1 秒"
                            else "例如 12.5、0:12.5、00:12.5",
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Palette.Ink,
                        unfocusedTextColor = Palette.Ink,
                        focusedBorderColor = Palette.Accent,
                        unfocusedBorderColor = Palette.Line,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("确定", color = Palette.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = Palette.Muted) }
        },
    )
}

@Composable
private fun EditorHeader(
    title: String,
    onBack: () -> Unit,
    onExport: () -> Unit,
    exportEnabled: Boolean,
    onTitleClick: (() -> Unit)? = null,
    onCleanupVault: (() -> Unit)? = null,
    /** Non-null switches the header into the multi-select bar (issue #46). */
    selectionCount: Int? = null,
    onSelectAll: () -> Unit = {},
    onCancelSelection: () -> Unit = {},
    /**
     * One-screen band (#90): the row is inserted inside the fixed 48 dp header
     * band, so it drops its own status-bar inset and vertical padding.
     */
    compact: Boolean = false,
    /**
     * History pair (issue #94). The primary tool row is capped at eight slots,
     * so 撤销/重做 sit beside the title instead of taking two row slots.
     */
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: (() -> Unit)? = null,
    onRedo: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (compact) Modifier else Modifier.statusBarsPadding())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = if (compact) 0.dp else 8.dp,
                bottom = if (compact) 0.dp else 10.dp,
            )
            .height(if (compact) EditorLayout.HEADER_DP.dp else androidx.compose.ui.unit.Dp.Unspecified),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            description = if (selectionCount != null) "退出多选" else "返回",
            onClick = onBack,
        )
        Spacer(Modifier.width(12.dp))
        if (selectionCount != null) {
            // Multi-select header: count, 全选(当前轨) and 取消 replace the
            // title/menu/export cluster (issue #46).
            Text(
                text = "已选 $selectionCount 段",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Ink,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSelectAll) {
                Text("全选(当前轨)", color = Palette.Accent)
            }
            TextButton(onClick = onCancelSelection) {
                Text("取消", color = Palette.Muted)
            }
        } else {
            Text(
            text = title,
            style = if (compact) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.titleLarge
            },
            color = Palette.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .then(if (compact) Modifier else Modifier.minTouchTarget())
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = onTitleClick != null,
                    onClick = { onTitleClick?.invoke() },
                )
                .a11yButton(
                    "工程名称 " + title + "，点按重命名",
                    enabled = onTitleClick != null,
                    onTap = { onTitleClick?.invoke() },
                )
                .padding(vertical = 4.dp),
        )
        Spacer(Modifier.width(8.dp))
        if (onUndo != null && onRedo != null && (canUndo || canRedo)) {
            GlassIconButton(
                icon = Icons.AutoMirrored.Outlined.Undo,
                description = "撤销",
                onClick = { if (canUndo) onUndo() },
            )
            Spacer(Modifier.width(4.dp))
            GlassIconButton(
                icon = Icons.AutoMirrored.Outlined.Redo,
                description = "重做",
                onClick = { if (canRedo) onRedo() },
            )
            Spacer(Modifier.width(4.dp))
        }
        if (onCleanupVault != null) {
            Box {
                GlassIconButton(
                    icon = Icons.Outlined.MoreVert,
                    description = "工程菜单",
                    onClick = { menuOpen = true },
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("清理保险箱素材") },
                        onClick = {
                            menuOpen = false
                            onCleanupVault()
                        },
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        ExportPill(enabled = exportEnabled, onClick = onExport)
        }
    }
}

@Composable
private fun ExportPill(enabled: Boolean, onClick: () -> Unit) {
    // Primary CTA: 40 dp rounded rect (12 dp), never a pill.
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .a11yButton("导出", enabled = enabled, onTap = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(Radii.controlShape)
                .background(
                    if (enabled) Palette.AccentBrush
                    else androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Palette.SurfaceHi, Palette.SurfaceHi),
                    ),
                )
                .padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                imageVector = Icons.Filled.IosShare,
                contentDescription = null,
                tint = if (enabled) Palette.OnAccent else Palette.Muted,
                modifier = Modifier.size(IconSize.sm),
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = "导出",
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) Palette.OnAccent else Palette.Muted,
            )
        }
    }
}

@Composable
private fun Transport(
    playing: Boolean,
    playheadMs: Long,
    totalMs: Long,
    frameMs: Long,
    loop: Boolean,
    onToggle: () -> Unit,
    onStep: (Long) -> Unit,
    onToggleLoop: () -> Unit,
    onLongPressTime: () -> Unit,
    fps: Int? = null,
    showFps: Boolean = false,
    proxyActive: Boolean = false,
    slowHint: Boolean = false,
    /** Landscape: one 48 dp row between preview and sheet, no vertical padding. */
    compact: Boolean = false,
) {
    // The one-screen layout gives the transport a fixed 44 dp band (#90):
    // 40 dp controls, 4 dp gaps, no vertical padding.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(Radii.controlShape)
                .background(Palette.Accent.copy(alpha = 0.16f))
                .clickable(
                    onClickLabel = if (playing) "暂停" else "播放",
                    onClick = onToggle,
                )
                .a11yButton(
                    if (playing) "暂停" else "播放",
                    selected = playing,
                    onTap = onToggle,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Palette.Accent,
                modifier = Modifier.size(IconSize.md),
            )
        }
        StepButton(label = "−1 帧", description = "后退一帧", compact = compact) { onStep(-frameMs) }
        Text(
            text = "${formatTimelineTime(playheadMs)} / ${formatTimelineTime(totalMs)}",
            style = MaterialTheme.typography.bodySmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Ink,
            modifier = Modifier
                .padding(horizontal = 2.dp)
                // TalkBack reads the playhead; it updates only when the value
                // changes, so scrubbing does not flood announcements.
                .a11yNode(
                    description = "播放头 " + formatTimelineTime(playheadMs) +
                        "，共 " + formatTimelineTime(totalMs),
                )
                .pointerInput(Unit) {
                    detectTapGestures(onLongPress = { onLongPressTime() })
                },
        )
        StepButton(label = "+1 帧", description = "前进一帧", compact = compact) { onStep(frameMs) }
        StepButton(
            label = "循环",
            description = if (loop) "关闭循环播放" else "开启循环播放",
            active = loop,
            compact = compact,
        ) { onToggleLoop() }
        Spacer(Modifier.weight(1f))
        // Debug-only GL frame rate, toggled with the long-press diagnostics.
        if (showFps && fps != null) {
            Text(
                text = "$fps fps",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
            )
        }
        if (proxyActive) {
            Text(
                text = "代理 540p",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Audio,
            )
        }
        // 掉帧 > 20% (SPEC §12): a one-session hint, playback is not interrupted.
        if (slowHint) {
            Text(
                text = "预览降级",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Audio,
            )
        }
        Text(
            text = if (playing) "预览播放中" else "已暂停",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
            maxLines = 1,
        )
    }
}

/** 32 dp chip (12 dp radius) used by the transport bar and inspector chips. */
@Composable
private fun StepButton(
    label: String,
    description: String,
    active: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(44.dp)
            .clickable(onClickLabel = description, onClick = onClick)
            .a11yButton(description, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(if (active) Palette.Accent.copy(alpha = 0.20f) else Palette.SurfaceHi)
                // 2 dp outline marks the active loop state (SPEC §16).
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = if (compact) Spacing.sm else Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) Palette.Accent else Palette.Muted,
            )
        }
    }
}

/**
 * One-screen editor chrome (#90). The root is a fixed vertical stack, never a
 * scroll container: header 48 dp, preview (letterboxed, 240–340 dp), transport
 * 44 dp, the timeline band and the tool row as the Scaffold bottom bar. Only
 * the timeline's lane area scrolls internally, so the tool row is always on
 * screen and always one tap away.
 *
 * Landscape turns the stack sideways: preview on the left, timeline on the
 * right and the tool row as a vertical rail on the right edge.
 */
@Composable
private fun EditorChrome(
    project: Project?,
    loading: Boolean,
    landscape: Boolean,
    onBack: () -> Unit,
    onCreateProject: () -> Unit,
    header: @Composable () -> Unit,
    preview: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
    strip: @Composable (Modifier, androidx.compose.ui.unit.Dp, @Composable RowScope.() -> Unit) -> Unit,
    optionsLeading: @Composable RowScope.() -> Unit,
    toolbar: @Composable () -> Unit,
) {
    if (project == null) {
        // Loading and empty states share the fixed header band.
        Column(Modifier.fillMaxSize()) {
            if (loading) {
                EditorHeader(
                    title = "多轨编辑",
                    onBack = onBack,
                    onExport = {},
                    exportEnabled = false,
                    compact = true,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("正在打开工程…", color = Palette.Muted)
                }
            } else {
                EditorHeader(
                    title = "多轨编辑",
                    onBack = onBack,
                    onExport = {},
                    exportEnabled = false,
                    compact = true,
                )
                MissingProject(onCreate = onCreateProject)
            }
        }
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            // Landscape uses the vertical rail instead, so the bottom bar is
            // only present in portrait (#90).
            if (!landscape) ToolBarChrome(toolbar)
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (landscape) {
                LandscapeChrome(
                    header = header,
                    preview = preview,
                    transport = transport,
                    strip = strip,
                    optionsLeading = optionsLeading,
                    toolbar = toolbar,
                    widthDp = maxWidth.value,
                    heightDp = maxHeight.value,
                    modifier = Modifier.padding(padding),
                )
            } else {
                PortraitChrome(
                    header = header,
                    preview = preview,
                    transport = transport,
                    strip = strip,
                    optionsLeading = optionsLeading,
                    projectAspect = projectAspectOf(project),
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }
}

/** Header band: exactly 48 dp below the status bar (doc band 1). */
@Composable
private fun ChromeHeaderBand(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(EditorLayout.HEADER_DP.dp),
    ) {
        content()
    }
}

/** Tool row as a bottom bar: 56 dp of tools above the gesture-bar inset. */
@Composable
private fun ToolBarChrome(toolbar: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Palette.CanvasDeep.copy(alpha = 0.94f))
            // The gesture bar is never covered: its height is added below the
            // 56 dp row instead of shrinking it (doc rule 8).
            .navigationBarsPadding(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(EditorLayout.TOOL_ROW_DP.dp),
        ) {
            toolbar()
            // Hairline separates the pinned row from the content it covers.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .align(Alignment.TopCenter)
                    .background(Palette.Line.copy(alpha = 0.6f)),
            )
        }
    }
}

@Composable
private fun PortraitChrome(
    header: @Composable () -> Unit,
    preview: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
    strip: @Composable (Modifier, androidx.compose.ui.unit.Dp, @Composable RowScope.() -> Unit) -> Unit,
    optionsLeading: @Composable RowScope.() -> Unit,
    projectAspect: Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        ChromeHeaderBand(header)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val widthDp = maxWidth.value
            val heightDp = maxHeight.value
            // Width of the preview band's content area (gutters excluded).
            val contentWidth = (widthDp - 2 * Spacing.editorGutter.value).coerceAtLeast(1f)
            val previewHeight = EditorLayout.previewHeightDp(contentWidth, projectAspect)
            // The Scaffold's bottom bar already reserves the gesture bar, so
            // this column excludes it; the budget still counts it so the
            // timeline never claims space the tool row needs (#90).
            val chrome = EditorLayout.TRANSPORT_DP + EditorLayout.TOOL_ROW_DP
            val timelineHeight = EditorLayout.timelineHeightDp(heightDp, chrome.toFloat())
            Column(Modifier.fillMaxSize()) {
                PreviewBand(preview, previewHeight.dp)
                TransportBand(transport)
                StripBand(
                    strip = strip,
                    optionsLeading = optionsLeading,
                    heightDp = timelineHeight.dp,
                    // Any height the bands did not consume stays under the
                    // timeline instead of leaving a gap inside its card.
                    fill = true,
                )
            }
        }
    }
}

/** Preview band: black surface, content letterboxed by the project aspect. */
@Composable
private fun PreviewBand(
    preview: @Composable (Modifier) -> Unit,
    heightDp: androidx.compose.ui.unit.Dp,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.editorGutter)
            .height(heightDp)
            .clip(Radii.cardShape)
            .background(Color.Black),
    ) {
        preview(Modifier.fillMaxSize())
    }
}

/** Transport band: fixed 44 dp between preview and timeline (doc band 3). */
@Composable
private fun TransportBand(transport: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(EditorLayout.TRANSPORT_DP.dp),
        contentAlignment = Alignment.Center,
    ) {
        transport()
    }
}

/**
 * Timeline band: the strip fills a fixed height and scrolls its own lanes
 * internally; this band itself never scrolls (#90).
 */
@Composable
private fun ColumnScope.StripBand(
    strip: @Composable (Modifier, androidx.compose.ui.unit.Dp, @Composable RowScope.() -> Unit) -> Unit,
    optionsLeading: @Composable RowScope.() -> Unit,
    heightDp: androidx.compose.ui.unit.Dp,
    fill: Boolean = false,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (fill) Modifier.weight(1f) else Modifier.height(heightDp))
            .padding(horizontal = Spacing.editorGutter)
            .clip(Radii.cardShape)
            .background(Palette.SurfaceHi.copy(alpha = 0.3f)),
    ) {
        strip(Modifier.fillMaxSize(), heightDp, optionsLeading)
    }
}

@Composable
private fun LandscapeChrome(
    header: @Composable () -> Unit,
    preview: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
    strip: @Composable (Modifier, androidx.compose.ui.unit.Dp, @Composable RowScope.() -> Unit) -> Unit,
    optionsLeading: @Composable RowScope.() -> Unit,
    toolbar: @Composable () -> Unit,
    widthDp: Float,
    heightDp: Float,
    modifier: Modifier = Modifier,
) {
    val (previewWidth, railWidth) = EditorLayout.landscapeSplitDp(widthDp)
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        ChromeHeaderBand(header)
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(Modifier.width(previewWidth.dp).fillMaxHeight()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = Spacing.editorGutter)
                        .clip(Radii.cardShape)
                        .background(Color.Black),
                ) {
                    preview(Modifier.fillMaxSize())
                }
                TransportBand(transport)
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp),
            ) {
                val band = (heightDp - EditorLayout.HEADER_DP).coerceAtLeast(120f).dp
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(Radii.cardShape)
                        .background(Palette.SurfaceHi.copy(alpha = 0.45f)),
                ) {
                    strip(Modifier.fillMaxSize(), band, optionsLeading)
                }
            }
            ToolRail(toolbar, railWidth.dp)
        }
    }
}

/** Landscape tool rail: vertical, right edge, scrolls if the tools outgrow it. */
@Composable
private fun ToolRail(toolbar: @Composable () -> Unit, width: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(Palette.CanvasDeep.copy(alpha = 0.6f))
            .padding(vertical = 4.dp),
    ) {
        toolbar()
    }
}

/** Project aspect (w/h) read from the preview; 16:9 until a project loads. */
private fun projectAspectOf(project: Project?): Float =
    project?.let { it.width.toFloat() / it.height.coerceAtLeast(1).toFloat() }
        ?.takeIf { it > 0f } ?: (16f / 9f)

/** Grabs one frame from [path] at [atMs] for the trim preview; null on failure. */
private suspend fun extractFrame(path: String, atMs: Long): Bitmap? = withContext(Dispatchers.IO) {
    if (path.isBlank() || !File(path).isFile) return@withContext null
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(path)
        retriever.getFrameAtTime(atMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/** Extracts the clip's audio range to a new file; returns its path or null. */
private suspend fun extractAudio(sourcePath: String, inMs: Long, outMs: Long): String? =
    withContext(Dispatchers.IO) {
        val input = File(sourcePath)
        if (!input.isFile) return@withContext null
        val stamp = System.currentTimeMillis()
        val output = File(
            AppDirs.audio,
            "${input.nameWithoutExtension}-${stamp}.m4a",
        )
        if (!AppDirs.audio.isDirectory && !AppDirs.audio.mkdirs()) return@withContext null
        val args = mutableListOf("-y", "-ss", EditPlan.seconds(inMs), "-to", EditPlan.seconds(outMs))
        args += listOf("-i", input.absolutePath)
        args += listOf("-map", "0:a:0?", "-vn", "-c:a", "aac", "-b:a", "192k")
        args += output.absolutePath
        val result = FfmpegEditor().run(args, expectedDurationMs = (outMs - inMs).coerceAtLeast(1L)) { }
        if (result.ok && output.isFile) output.absolutePath
        else {
            output.delete()
            null
        }
    }

@Composable
private fun ClipInspector(
    clip: Clip,
    vaultAlias: String? = null,
    /** V1/V2/A1/文字 1… of the clip's current track (issue #51). */
    trackLabel: String? = null,
    /** Opens 片段操作; the long-press menu moved to this ⋮ button (#51). */
    onMore: () -> Unit = {},
    originalAudio: Boolean,
    playing: Boolean = false,
    repository: MediaRepository,
    videoLayerIndex: Int,
    videoLayerCount: Int,
    onMoveVideoLayer: (Int) -> Unit,
    onClipChange: (Clip) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    playheadMs: Long = 0L,
    /** `◆` on an inspector row adds, removes or selects a key. */
    keyframeSelection: KeyframeSelection? = null,    keyframeProperty: String? = null,
    curveOpen: Boolean = false,
    onToggleCurve: () -> Unit = {},
    onKeyframeToggle: (String) -> Unit = {},
    onKeyframeSelect: (String) -> Unit = {},
    onCurveKeyframeDrag: (String, Long, Long, Float) -> Unit = { _, _, _, _ -> },
    onCurveEditStart: () -> Unit = {},
    onCurveEditEnd: () -> Unit = {},
    onCurveEasing: (String, Long, String) -> Unit = { _, _, _ -> },
    onPickSticker: () -> Unit,
    onEditTime: (TrimHandle) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onSeekTo: (Long) -> Unit = {},
    /** `▶ 预览动画`: seeks to the clip start and plays its animations (#17). */
    onPreviewAnim: (Clip) -> Unit = {},
) {
    val kind = trackKindOf(clip)
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.editorGutter, vertical = 10.dp),
        corner = Radii.card,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (kind) {
                        TrackKind.TEXT -> "文字片段"
                        TrackKind.STICKER -> "贴纸片段"
                        TrackKind.AUDIO -> "音频片段"
                        TrackKind.EFFECT -> "特效片段"
                        TrackKind.FILTER -> "滤镜片段"
                        TrackKind.VIDEO -> "视频片段"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                )
                if (trackLabel != null) {
                    Text(
                        text = trackLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Accent2,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                // Long-press used to open 片段操作; the clip drag now owns that
                // gesture, so the menu lives here (issue #51).
                GlassIconButton(
                    icon = Icons.Outlined.MoreVert,
                    description = "更多片段操作",
                    onClick = onMore,
                )
                TextButton(onClick = onDuplicate) {
                    Text("复制", color = Palette.Muted)
                }
                TextButton(onClick = onDelete) {
                    Text("删除", color = Palette.Danger)
                }
            }
            if (clip.vaultOrigin != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = Palette.Vault,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "来自保险箱" + (vaultAlias?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Vault,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when (kind) {
                TrackKind.TEXT -> TextInspector(
                    clip = clip,
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                    onClipChange = onClipChange,
                    playing = playing,
                    onPreviewAnim = onPreviewAnim,
                )
                TrackKind.STICKER -> StickerInspector(
                    clip = clip,
                    onPickSticker = onPickSticker,
                    onEditTime = onEditTime,
                    onClipChange = onClipChange,
                )
                TrackKind.AUDIO -> AudioClipInspector(
                    clip = clip,
                    originalAudio = originalAudio,
                    onClipChange = onClipChange,
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                    playheadMs = playheadMs,
                    keyframeProperty = keyframeProperty,
                    onToggleKeyframe = onKeyframeToggle,
                    onSelectKeyframe = onKeyframeSelect,
                )
                TrackKind.EFFECT, TrackKind.FILTER -> EffectItemInspector(
                    clip = clip,
                    onClipChange = onClipChange,
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                )
                else -> Column {
                    if (videoLayerCount > 1) {
                        VideoLayerToolbar(
                            layerIndex = videoLayerIndex,
                            layerCount = videoLayerCount,
                            onMoveLayer = onMoveVideoLayer,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    VideoInspector(
                        clip = clip,
                        repository = repository,
                        onSpeedChange = onSpeedChange,
                        onEditTime = onEditTime,
                    )
                    // Transform rows for any video clip: the compositor applies
                    // them to the base picture as well as to PIP layers, and
                    // they carry the 位置/缩放/旋转/透明度 keyframe toggles.
                    Spacer(Modifier.height(6.dp))
                    PipTransformInspector(
                        clip = clip,
                        onClipChange = onClipChange,
                        playheadMs = playheadMs,
                        keyframeProperty = keyframeProperty,
                        onToggleKeyframe = onKeyframeToggle,
                        onSelectKeyframe = onKeyframeSelect,
                        heading = if (videoLayerIndex in 0 until videoLayerCount - 1) {
                            "画中画变换"
                        } else {
                            "画面变换"
                        },
                        showResetHint = videoLayerIndex in 0 until videoLayerCount - 1,
                    )
                    AudioClipInspector(
                        clip = clip,
                        originalAudio = originalAudio,
                        onClipChange = onClipChange,
                        onEditStart = onEditStart,
                        onEditEnd = onEditEnd,
                        playheadMs = playheadMs,
                        keyframeProperty = keyframeProperty,
                        onToggleKeyframe = onKeyframeToggle,
                        onSelectKeyframe = onKeyframeSelect,
                    )
                }
            }
            KeyframeCurveSection(
                clip = clip,
                playheadMs = playheadMs,
                property = keyframeProperty,
                selection = keyframeSelection,
                open = curveOpen,
                onToggleOpen = onToggleCurve,
                onSelectProperty = onKeyframeSelect,
                onKeyframeDrag = onCurveKeyframeDrag,
                onEditStart = onCurveEditStart,
                onEditEnd = onCurveEditEnd,
                onEasing = onCurveEasing,
                onSeek = onSeekTo,
            )
            val keys = KeyframeEval.times(clip)
            if (keys.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "关键帧",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                    keys.forEach { atMs ->
                        val selected = keyframeSelection?.clipId == clip.id &&
                            keyframeSelection.atMs == atMs
                        Text(
                            text = "◆",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Palette.Accent else Palette.Audio,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) Palette.Accent else Palette.Line,
                                    shape = RoundedCornerShape(6.dp),
                                )
                                .clickable(
                                    onClickLabel = "跳到关键帧",
                                ) {
                                    onSeekTo(KeyframeEval.timelineMsAt(clip, atMs))
                                }
                                .a11yButton(
                                    "关键帧 " + formatTimelineTime(
                                        KeyframeEval.timelineMsAt(clip, atMs),
                                    ),
                                    selected = selected,
                                    onTap = { onSeekTo(KeyframeEval.timelineMsAt(clip, atMs)) },
                                )
                                .padding(vertical = 15.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Expandable curve panel (EDITOR-SPEC §8.3): a 64 dp polyline of the active
 * property over the clip with draggable control points and a per-segment
 * easing preset. No free bezier handles.
 */
@Composable
private fun KeyframeCurveSection(
    clip: Clip,
    playheadMs: Long,
    property: String?,
    selection: KeyframeSelection?,
    open: Boolean,
    onToggleOpen: () -> Unit,
    onSelectProperty: (String) -> Unit,
    onKeyframeDrag: (String, Long, Long, Float) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onEasing: (String, Long, String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val properties = KEYFRAME_PROPERTIES.filter { prop ->
        KeyframeEval.has(clip, prop) || prop == property
    }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "关键帧曲线",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.weight(1f),
        )
        properties.forEach { prop ->
            TimeChip(
                label = keyframePropertyLabel(prop),
                active = prop == property,
                onClick = { onSelectProperty(prop) },
            )
        }
        TimeChip(
            label = if (open) "收起" else "展开",
            active = open,
            onClick = onToggleOpen,
        )
    }
    AnimatedVisibility(visible = open && property != null) {
        val active = property
        if (active != null) {
            Column(Modifier.padding(top = 6.dp)) {
                val selectedMs = selection
                    ?.takeIf { it.clipId == clip.id }
                    ?.atMs
                KeyframeCurve(
                    clip = clip,
                    property = active,
                    playheadMs = playheadMs,
                    selectedMs = selectedMs,
                    onKeyframeDrag = { fromMs, toMs, value ->
                        onKeyframeDrag(active, fromMs, toMs, value)
                    },
                    onKeyframeTap = { atMs ->
                        onSeek(KeyframeEval.timelineMsAt(clip, atMs))
                    },
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "缓动",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                    val selectedKey = selectedMs
                        ?.let { atMs ->
                            clip.keyframes.firstOrNull {
                                it.property == active && it.atMs == atMs
                            }
                        }
                    EASING_PRESETS.forEach { (label, name) ->
                        TimeChip(
                            label = label,
                            active = selectedKey?.easing == name,
                            onClick = {
                                if (selectedMs != null) {
                                    onEasing(active, selectedMs, name)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** `位置 X` etc. for the inspector rows and the curve chips. */
internal fun keyframePropertyLabel(property: String): String = when (property) {
    KeyframeEval.X -> "位置 X"
    KeyframeEval.Y -> "位置 Y"
    KeyframeEval.SCALE -> "缩放"
    KeyframeEval.ROTATION -> "旋转"
    KeyframeEval.ALPHA -> "透明度"
    KeyframeEval.VOLUME -> "音量"
    else -> property
}

/** Properties the `◆` button supports, in inspector order. */
private val KEYFRAME_PROPERTIES = listOf(
    KeyframeEval.X,
    KeyframeEval.Y,
    KeyframeEval.SCALE,
    KeyframeEval.ROTATION,
    KeyframeEval.ALPHA,
    KeyframeEval.VOLUME,
)

/** Easing presets offered per key (EDITOR-SPEC §8.2): label to stored name. */
private val EASING_PRESETS = listOf(
    "线性" to "LINEAR",
    "缓入" to "EASE_IN",
    "缓出" to "EASE_OUT",
    "缓入缓出" to "EASE_IN_OUT",
)

/**
 * `◆` toggle beside one property row: filled when the property has a key at
 * the playhead, hollow when it has keys elsewhere, outlined otherwise.
 */
@Composable
private fun KeyframeToggle(
    property: String,
    clip: Clip,
    playheadMs: Long,
    activeProperty: String?,
    onToggle: (String) -> Unit,
) {
    val localMs = KeyframeEval.keyframeMsAt(clip, playheadMs)
    val onKey = KeyframeEval.hasKeyAt(clip, property, localMs)
    val animated = KeyframeEval.has(clip, property)
    Box(
        modifier = Modifier
            // 48 dp touch target (EDITOR-SPEC §16); the diamond stays small.
            .size(48.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    onKey -> Palette.Accent.copy(alpha = 0.22f)
                    property == activeProperty -> Palette.SurfaceHi
                    else -> Color.Transparent
                },
            )
            .clickable(
                onClickLabel = if (onKey) "删除关键帧" else "添加关键帧",
            ) { onToggle(property) }
            .a11yButton(
                keyframePropertyLabel(property) +
                    if (onKey) "，删除关键帧" else if (animated) "，跳转到关键帧" else "，添加关键帧",
                selected = onKey,
                onTap = { onToggle(property) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "◆",
            style = MaterialTheme.typography.labelMedium,
            color = when {
                onKey -> Palette.Accent
                animated -> Palette.Accent2
                else -> Palette.Muted.copy(alpha = 0.7f)
            },
        )
    }
}

/** `位置 X` etc. for the inspector rows and the curve chips. */

@Composable
private fun TextInspector(
    clip: Clip,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onClipChange: (Clip) -> Unit,
    playing: Boolean = false,
    onPreviewAnim: (Clip) -> Unit = {},
) {
    val text = clip.text ?: TextOverlay("")
    val state = TextState(
        text = text.text,
        centerX = 0.5f + clip.transform.x,
        centerY = 0.5f + clip.transform.y,
        sizePx = text.sizePx,
        colorHex = text.colorHex,
        alpha = clip.transform.alpha,
    )
    // Typing settles after a short pause: close the undo step so the next edit
    // starts a fresh one. The key names the inspector instance so switching
    // clips also closes the step. Sliders close their own step on release.
    LaunchedEffect(clip.id, text.text, text.sizePx, text.colorHex, clip.transform.alpha) {
        onEditStart()
        delay(700L)
        onEditEnd()
    }
    TextControls(
        state = state,
        onStateChange = { next ->
            onClipChange(
                clip.copy(
                    text = text.copy(
                        text = next.text,
                        sizePx = next.sizePx,
                        colorHex = next.colorHex,
                    ),
                    transform = clip.transform.copy(alpha = next.alpha),
                ),
            )
        },
        overlay = text,
        onOverlayChange = { next ->
            onClipChange(clip.copy(text = next))
        },
        onEditStart = onEditStart,
        onEditEnd = onEditEnd,
        extra = {
            // Preview is the only place the animations are visible live, so
            // the panel offers a shortcut that starts playback at the clip
            // head and lets the enter/exit play while the row is open (#17).
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillButton(
                    label = if (playing) "▶ 预览中" else "▶ 预览动画",
                    onClick = { onPreviewAnim(clip) },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "从片段开头播放入场/出场/循环效果",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
        },
    )
}

/** Maps a sticker clip's animation fields to the shared text animation panel. */
private fun Clip.stickerAnimationOverlay(): TextOverlay = TextOverlay(
    text = "",
    enterAnim = enterAnim,
    exitAnim = exitAnim,
    loopAnim = loopAnim,
    animMs = animMs,
    enterEasing = enterEasing,
    exitEasing = exitEasing,
    loopEasing = loopEasing,
)

/** Writes animation fields back from the shared text animation panel. */
private fun Clip.withStickerAnimationFrom(overlay: TextOverlay): Clip = copy(
    enterAnim = overlay.enterAnim,
    exitAnim = overlay.exitAnim,
    loopAnim = overlay.loopAnim,
    animMs = overlay.animMs,
    enterEasing = overlay.enterEasing,
    exitEasing = overlay.exitEasing,
    loopEasing = overlay.loopEasing,
)

@Composable
private fun StickerInspector(
    clip: Clip,
    onPickSticker: () -> Unit,
    onEditTime: (TrimHandle) -> Unit,
    onClipChange: (Clip) -> Unit,
) {
    val assetLabel = builtinStickerLabel(clip.stickerAsset)
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = when {
                    assetLabel != null -> "内置贴纸 · $assetLabel"
                    clip.stickerPath != null -> clip.stickerPath.substringAfterLast('/')
                    else -> "还没有贴纸"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (clip.stickerAnimated) {
                AnimatedStickerBadge()
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("选择贴纸", onClick = onPickSticker)
            PillButton("放大", onClick = {
                onClipChange(
                    clip.copy(
                        transform = clip.transform.copy(
                            scale = (clip.transform.scale * 1.2f).coerceAtMost(3f),
                        ),
                    ),
                )
            })
            PillButton("缩小", onClick = {
                onClipChange(
                    clip.copy(
                        transform = clip.transform.copy(
                            scale = (clip.transform.scale / 1.2f).coerceAtLeast(0.15f),
                        ),
                    ),
                )
            })
        }
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("时间区间", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            PillButton(
                label = "开始 ${formatTrimTime(clip.timelineStartMs)}",
                onClick = { onEditTime(TrimHandle.LEFT) },
            )
            PillButton(
                label = "结束 ${formatTrimTime(clip.endMs())}",
                onClick = { onEditTime(TrimHandle.RIGHT) },
            )
        }
    }
}

@Composable
private fun VideoInspector(
    clip: Clip,
    repository: MediaRepository,
    onSpeedChange: (Float) -> Unit,
    onEditTime: (TrimHandle) -> Unit = {},
) {
    var sizeLabel by remember(clip.sourcePath) { mutableStateOf("") }
    LaunchedEffect(clip.sourcePath) {
        val path = clip.sourcePath
        if (path.isBlank()) return@LaunchedEffect
        val file = File(path)
        val pair = withContext(Dispatchers.IO) { repository.videoSize(file) }
        sizeLabel = pair?.let { (w, h) -> "$w×$h" }.orEmpty()
    }
    Column {
        Text(
            text = "${clip.sourcePath.substringAfterLast('/')}  $sizeLabel",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("变速", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Spacer(Modifier.weight(1f))
            Text(
                text = "${formatDuration(clip.inMs)} – ${formatDuration(clip.outMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Spacer(Modifier.height(4.dp))
        // Where the clip sits on the timeline: the long-press drag moves this
        // (issue #51), and both edges are editable here like a sticker's.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("时间区间", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            PillButton(
                label = "开始 ${formatTrimTime(clip.timelineStartMs)}",
                onClick = { onEditTime(TrimHandle.LEFT) },
            )
            PillButton(
                label = "结束 ${formatTrimTime(clip.endMs())}",
                onClick = { onEditTime(TrimHandle.RIGHT) },
            )
        }
        Spacer(Modifier.height(4.dp))
        // Six presets do not fit a phone width, so the row scrolls sideways.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SPEED_PRESETS.forEach { preset ->
                TimeChip(
                    label = formatSpeedChip(preset),
                    active = kotlin.math.abs(clip.speed - preset) < 0.01f,
                    onClick = { onSpeedChange(preset) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        GlassSlider(
            value = clip.speed.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED),
            onValueChange = { next ->
                // Snap to the 0.05 step from the spec on every drag frame;
                // (4 − 0.25) / 0.05 = 75 intervals so the ends stay exact.
                val stepped = kotlin.math.round(next / 0.05f) * 0.05f
                onSpeedChange(stepped.coerceIn(MIN_CLIP_SPEED, MAX_CLIP_SPEED))
            },
            onValueChangeFinished = {},
            valueRange = MIN_CLIP_SPEED..MAX_CLIP_SPEED,
            steps = SPEED_SLIDER_STEPS,
            modifier = Modifier.fillMaxWidth(),
            description = "变速",
        )
        Text(
            text = formatSpeedSummary(clip),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = Palette.Accent2,
        )
    }
}

/** Presets offered by the 变速 row (EDITOR-SPEC §5.3). */
private val SPEED_PRESETS = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f)

/** (4 − 0.25) / 0.05 = 75 intervals, i.e. 74 interior steps. */
private const val SPEED_SLIDER_STEPS = 74

/** `1×`, `1.5×`, `0.25×` — no trailing `.0`. */
private fun formatSpeedChip(speed: Float): String =
    "${java.math.BigDecimal(speed.toString()).stripTrailingZeros().toPlainString()}×"

/**
 * `2.0× · 4.0s → 2.0s`: the rate, the source span at 1×, and the resulting
 * timeline length, so the effect of the change is obvious (EDITOR-SPEC §5.3).
 */
private fun formatSpeedSummary(clip: Clip): String = String.format(
    Locale.US,
    "%.1f× · %.1fs → %.1fs",
    clip.speed,
    clip.sourceSpanMs() / 1000f,
    clip.durationMs() / 1000f,
)

/** 置顶/置底/上移/下移 for a video clip's track (issue #11, SPEC §4.4). */
@Composable
private fun VideoLayerToolbar(
    layerIndex: Int,
    layerCount: Int,
    onMoveLayer: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "层级",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
        ToolbarChip(
            label = "置顶",
            enabled = layerIndex > 0,
            onClick = { onMoveLayer(0) },
        )
        ToolbarChip(
            label = "上移",
            enabled = layerIndex > 0,
            onClick = { onMoveLayer(layerIndex - 1) },
        )
        ToolbarChip(
            label = "下移",
            enabled = layerIndex < layerCount - 1,
            onClick = { onMoveLayer(layerIndex + 1) },
        )
        ToolbarChip(
            label = "置底",
            enabled = layerIndex < layerCount - 1,
            onClick = { onMoveLayer(layerCount - 1) },
        )
    }
}

/**
 * Numeric X/Y/缩放/旋转/不透明度 fields with steppers for the PIP clip
 * (SPEC §5.5). The value is tappable for direct entry as well; 重置 returns
 * to the 40 % top-right default inset rather than a full-frame identity.
 */
@Composable
private fun PipTransformInspector(
    clip: Clip,
    onClipChange: (Clip) -> Unit,
    playheadMs: Long = 0L,
    keyframeProperty: String? = null,
    onToggleKeyframe: (String) -> Unit = {},
    onSelectKeyframe: (String) -> Unit = {},
    heading: String = "画中画变换",
    showResetHint: Boolean = true,
) {
    val transform = clip.transform
    fun update(value: com.mymd.app.model.Transform) {
        onClipChange(clip.copy(transform = com.mymd.app.model.clampPipTransform(value)))
    }
    // The ◆ cell of one property row; tapping it also makes the curve panel
    // follow that property.
    val toggleFor: (String) -> @Composable () -> Unit = { property ->
        {
            KeyframeToggle(
                property = property,
                clip = clip,
                playheadMs = playheadMs,
                activeProperty = keyframeProperty,
                onToggle = { prop ->
                    onSelectKeyframe(prop)
                    onToggleKeyframe(prop)
                },
            )
        }
    }
    Column {
        Text(
            text = heading,
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Ink,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        StepperRow(
            label = "位置 X",
            value = String.format(Locale.US, "%.2f", transform.x),
            editText = String.format(Locale.US, "%.2f", transform.x),
            minusEnabled = transform.x > -1f,
            plusEnabled = transform.x < 1f,
            onMinus = { update(transform.copy(x = transform.x - 0.05f)) },
            onPlus = { update(transform.copy(x = transform.x + 0.05f)) },
            onInput = { update(transform.copy(x = it)) },
            keyframe = toggleFor(KeyframeEval.X),
        )
        StepperRow(
            label = "位置 Y",
            value = String.format(Locale.US, "%.2f", transform.y),
            editText = String.format(Locale.US, "%.2f", transform.y),
            minusEnabled = transform.y > -1f,
            plusEnabled = transform.y < 1f,
            onMinus = { update(transform.copy(y = transform.y - 0.05f)) },
            onPlus = { update(transform.copy(y = transform.y + 0.05f)) },
            onInput = { update(transform.copy(y = it)) },
            keyframe = toggleFor(KeyframeEval.Y),
        )
        StepperRow(
            label = "缩放",
            value = String.format(Locale.US, "%.0f%%", transform.scale * 100f),
            editText = String.format(Locale.US, "%.0f", transform.scale * 100f),
            minusEnabled = transform.scale > PIP_MIN_SCALE,
            plusEnabled = transform.scale < PIP_MAX_SCALE,
            onMinus = { update(transform.copy(scale = transform.scale - 0.05f)) },
            onPlus = { update(transform.copy(scale = transform.scale + 0.05f)) },
            onInput = { update(transform.copy(scale = it / 100f)) },
            keyframe = toggleFor(KeyframeEval.SCALE),
        )
        StepperRow(
            label = "旋转",
            value = String.format(Locale.US, "%.0f°", transform.rotation),
            editText = String.format(Locale.US, "%.0f", transform.rotation),
            minusEnabled = true,
            plusEnabled = true,
            onMinus = { update(transform.copy(rotation = transform.rotation - 5f)) },
            onPlus = { update(transform.copy(rotation = transform.rotation + 5f)) },
            onInput = { update(transform.copy(rotation = it)) },
            keyframe = toggleFor(KeyframeEval.ROTATION),
        )
        StepperRow(
            label = "透明度",
            value = String.format(Locale.US, "%.0f%%", clampPipAlpha(transform.alpha) * 100f),
            editText = String.format(Locale.US, "%.0f", clampPipAlpha(transform.alpha) * 100f),
            minusEnabled = transform.alpha > 0f,
            plusEnabled = transform.alpha < 1f,
            onMinus = { update(transform.copy(alpha = transform.alpha - 0.05f)) },
            onPlus = { update(transform.copy(alpha = transform.alpha + 0.05f)) },
            onInput = { update(transform.copy(alpha = it / 100f)) },
            keyframe = toggleFor(KeyframeEval.ALPHA),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("重置", onClick = {
                onClipChange(clip.copy(transform = defaultPipTransform()))
            })
            if (showResetHint) {
                Text(
                    text = "复位到右上角 40%",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
        }
    }
}

/**
 * One `− value +` numeric field row for the PIP inspector. Tapping the value
 * starts inline entry; the steppers cover the common case. [keyframe] adds the
 * `◆` toggle on the right (issue #14).
 */
@Composable
private fun StepperRow(
    label: String,
    value: String,
    minusEnabled: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    plusEnabled: Boolean = true,
    editText: String = value,
    onInput: ((Float) -> Unit)? = null,
    keyframe: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
            modifier = Modifier.width(60.dp),
        )
        ToolbarChip(label = "−", enabled = minusEnabled, onClick = onMinus)
        if (onInput == null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Ink,
                modifier = Modifier.weight(1f),
            )
        } else {
            NumericField(
                value = editText,
                onCommit = onInput,
                modifier = Modifier.weight(1f),
            )
        }
        ToolbarChip(label = "+", enabled = plusEnabled, onClick = onPlus)
        if (keyframe != null) keyframe()
    }
}

/**
 * Inline numeric entry. The field keeps its own draft text while focused so a
 * half-typed `0.` is not clamped into a different value mid-edit; the parsed
 * number is committed on every keystroke that parses.
 */
@Composable
private fun NumericField(
    value: String,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!focused) draft = value
    }
    BasicTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            raw.trim().toFloatOrNull()?.let(onCommit)
        },
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .padding(vertical = 4.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(
            color = Palette.Ink,
            fontFeatureSettings = "tnum",
        ),
        cursorBrush = SolidColor(Palette.Accent2),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
private fun AudioClipInspector(
    clip: Clip,
    originalAudio: Boolean = true,
    onClipChange: (Clip) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    playheadMs: Long = 0L,
    keyframeProperty: String? = null,
    onToggleKeyframe: (String) -> Unit = {},
    onSelectKeyframe: (String) -> Unit = {},
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "音量 ${(clip.volume.coerceIn(0f, 2f) * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            KeyframeToggle(
                property = KeyframeEval.VOLUME,
                clip = clip,
                playheadMs = playheadMs,
                activeProperty = keyframeProperty,
                onToggle = { prop ->
                    onSelectKeyframe(prop)
                    onToggleKeyframe(prop)
                },
            )
            TimeChip(
                label = if (clip.muted) "取消静音" else "静音",
                active = clip.muted,
                onClick = { onClipChange(clip.copy(muted = !clip.muted)) },
            )
        }
        val localAtPlayhead = KeyframeEval.localMsAt(clip, playheadMs)
        val shownVolume = KeyframeEval.valueAt(clip, KeyframeEval.VOLUME, localAtPlayhead)
            .coerceIn(0f, 2f)
        val onVolumeKey = KeyframeEval.hasKeyAt(clip, KeyframeEval.VOLUME, localAtPlayhead)
        if (onVolumeKey) {
            Text(
                text = "播放头在音量关键帧上，拖动会修改该点",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Audio,
            )
        }
        AudioSlider(
            description = "音量",
            value = shownVolume,
            range = 0f..2f,
            onValueChange = {
                onClipChange(
                    KeyframeEval.mergeEdit(clip, clip.copy(volume = it), playheadMs),
                )
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Text(
            text = "淡入 ${formatFade(clip.fadeInMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        AudioSlider(
            description = "淡入",
            value = (clip.fadeInMs / 1000f).coerceIn(0f, 5f),
            range = 0f..5f,
            onValueChange = {
                onClipChange(clip.copy(fadeInMs = (it * 1000).roundToInt().coerceIn(0, MAX_FADE_MS)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Text(
            text = "淡出 ${formatFade(clip.fadeOutMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        AudioSlider(
            description = "淡出",
            value = (clip.fadeOutMs / 1000f).coerceIn(0f, 5f),
            range = 0f..5f,
            onValueChange = {
                onClipChange(clip.copy(fadeOutMs = (it * 1000).roundToInt().coerceIn(0, MAX_FADE_MS)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        if (!originalAudio && clip.text == null && !clip.isStickerClip()) {
            Text(
                text = "工程「原声」已关闭，片段声音不导出",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

/** One 0..n slider with a single undo step per drag. */
@Composable
private fun AudioSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    description: String,
) {
    var adjusting by remember { mutableStateOf(false) }
    GlassSlider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = { next ->
            if (!adjusting) {
                adjusting = true
                onEditStart()
            }
            onValueChange(next)
        },
        onValueChangeFinished = {
            if (adjusting) {
                adjusting = false
                onEditEnd()
            }
        },
        valueRange = range,
        modifier = Modifier.fillMaxWidth(),
        description = description,
    )
}

private fun formatFade(ms: Int): String =
    String.format(Locale.US, "%.1f s", ms.coerceIn(0, MAX_FADE_MS) / 1000f)

/** 32 dp chip (12 dp radius) for inspector toggles, keyframes and presets. */
@Composable
private fun TimeChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = label, onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
                // 2 dp outline on the active chip, not colour alone (SPEC §16).
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                )
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) Palette.Accent else Palette.Muted,
            )
        }
    }
}

/** 32 dp secondary button (12 dp radius). */
@Composable
private fun PillButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = label, onClick = onClick)
            .a11yButton(label, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ControlHeight.sm)
                .clip(Radii.controlShape)
                .background(Palette.SurfaceHi)
                .border(1.dp, Palette.Line, Radii.controlShape)
                .padding(horizontal = Spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.Ink)
        }
    }
}

@Composable
private fun MissingProject(onCreate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "还没有工程，从一个视频开始",
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Ink,
        )
        Spacer(Modifier.height(14.dp))
        AccentFab(text = "新建工程", icon = Icons.Filled.Add, onClick = onCreate)
    }
}


@Composable
private fun StickerPickerDialog(
    selected: String?,
    imported: List<ImportedSticker>,
    onDismiss: () -> Unit,
    onPickBuiltin: (String) -> Unit,
    onPickImported: (String) -> Unit,
    onPickImage: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHi,
        titleContentColor = Palette.Ink,
        textContentColor = Palette.Muted,
        title = { Text("选择贴纸") },
        text = {
            BuiltinStickerPicker(
                selected = selected,
                onPick = onPickBuiltin,
                onPickImage = onPickImage,
                imported = imported,
                onPickImported = onPickImported,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = Palette.Muted) }
        },
    )
}

/** A sticker clip at [startMs]: either a bundled id or an imported file. */
private fun newStickerClip(
    project: Project,
    startMs: Long,
    stickerAsset: String? = null,
    stickerPath: String? = null,
    animated: Boolean = false,
): Clip = Clip(
    id = UUID.randomUUID().toString(),
    sourcePath = "",
    sourceDurationMs = 0L,
    inMs = 0L,
    outMs = 3_000L,
    timelineStartMs = startMs.coerceAtLeast(0L),
    stickerAsset = stickerAsset,
    stickerPath = stickerPath,
    stickerAnimated = animated,
    transform = defaultStickerTransform(project.width, project.height),
)

/** `动图·首帧` badge on an imported animated sticker (issue #18). */
@Composable
private fun AnimatedStickerBadge() {
    // Single-word badge: one of the few places a pill is allowed (#55).
    val shape = Radii.pillShape
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Palette.Accent.copy(alpha = 0.16f))
            .border(1.dp, Palette.Accent.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = StickerImportRules.ANIMATED_BADGE,
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Accent,
            maxLines = 1,
        )
    }
}

private fun newTextClip(project: Project, startMs: Long): Clip {
    val start = startMs.coerceAtLeast(project.videoClips().firstOrNull()?.timelineStartMs ?: 0L)
    return Clip(
        id = UUID.randomUUID().toString(),
        sourcePath = "",
        sourceDurationMs = 0L,
        inMs = 0L,
        outMs = 3_000L,
        timelineStartMs = start,
        text = TextOverlay("双击编辑文字"),
    )
}

private fun trackKindOf(clip: Clip): TrackKind = when {
    clip.filterId != null -> TrackKind.FILTER
    clip.effectId != null -> TrackKind.EFFECT
    clip.text != null -> TrackKind.TEXT
    clip.isStickerClip() -> TrackKind.STICKER
    else -> TrackKind.VIDEO
}

/** Shortest effect/filter item the picker creates; strap trimming keeps it. */
private const val MIN_EFFECT_MS = 300L

/** Length of a picked effect/filter item when no media clip is selected. */
private const val DEFAULT_EFFECT_MS = 3_000L

/** Display name of a picked document, for a LUT's library entry. */
private fun queryDisplayName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(
                android.provider.OpenableColumns.DISPLAY_NAME,
            )
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: uri.lastPathSegment
    }.getOrNull()

/** Last export preset used anywhere; new projects open the sheet with it. */
private const val EXPORT_PREFS = "export_prefs"

private fun loadExportPrefs(context: Context): ExportSettings? {
    val prefs = context.applicationContext
        .getSharedPreferences(EXPORT_PREFS, Context.MODE_PRIVATE)
    if (!prefs.contains("resolution")) return null
    return ExportSettings(
        resolution = runCatching {
            ExportResolution.valueOf(prefs.getString("resolution", "")!!)
        }.getOrDefault(ExportResolution.P1080),
        fps = prefs.getInt("fps", 0),
        codec = runCatching {
            ExportCodec.valueOf(prefs.getString("codec", "")!!)
        }.getOrDefault(ExportCodec.H264),
        bitrateMbps = prefs.getInt("bitrateMbps", 8),
        audioKbps = prefs.getInt("audioKbps", 192),
        encoder = runCatching {
            ExportEncoder.valueOf(prefs.getString("encoder", "")!!)
        }.getOrDefault(ExportEncoder.GL),
    ).normalized()
}

private fun saveExportPrefs(context: Context, settings: ExportSettings) {
    context.applicationContext
        .getSharedPreferences(EXPORT_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString("resolution", settings.resolution.name)
        .putInt("fps", settings.fps)
        .putString("codec", settings.codec.name)
        .putInt("bitrateMbps", settings.bitrateMbps)
        .putInt("audioKbps", settings.audioKbps)
        .putString("encoder", settings.encoder.name)
        .apply()
}

/** True when the device exposes an HEVC encoder; otherwise HEVC falls back. */
private fun isHevcEncodingSupported(): Boolean = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder &&
            info.supportedTypes.any { it.equals(ExportCodec.HEVC.mime, ignoreCase = true) }
    }
}.getOrDefault(false)

/**
 * `去清理` target for the low-space export block (issue #23b): the app's own
 * media folder in the system file manager, falling back to app settings when
 * no document browser is installed.
 */
private fun openMediaFolder(context: Context) {
    val dir = AppDirs.mediaRoot
    if (!dir.isDirectory) dir.mkdirs()
    val uri = runCatching {
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            dir,
        )
    }.getOrNull()
    val opened = uri != null && runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "resource/folder")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)
    if (opened) return
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** Result-page copy: predicted size next to what the file actually reports. */
private fun exportResultText(result: TimelineExportResult): String {
    val actualMb = (result.file?.length() ?: 0L) / (1024.0 * 1024.0)
    val estimatedMb = result.estimatedBytes / (1024.0 * 1024.0)
    return buildString {
        append("已保存到导出文件夹\n")
        append(result.file?.name.orEmpty())
        if (result.estimatedBytes > 0L) {
            append(String.format(Locale.US, "\n预计 ≈ %.1f MB（按码率）", estimatedMb))
            if ((result.file?.length() ?: 0L) > 0L) {
                append(String.format(Locale.US, " · 实际 %.1f MB", actualMb))
            }
        }
        if (result.actualKbps > 0) {
            append(String.format(Locale.US, "\n实际 %.1f Mbps", result.actualKbps / 1000.0))
            if (result.expectedKbps > 0) {
                append(
                    String.format(
                        Locale.US,
                        "（目标 %.1f Mbps）",
                        result.expectedKbps / 1000.0,
                    ),
                )
            }
            if (result.bitrateWarning) append("，偏差较大")
        }
        result.coverPath?.let { path ->
            append("\n封面：${File(path).name}（")
            append(if (result.coverEmbedded) "已嵌入 MP4" else "容器不支持嵌入，仅保留文件")
            append("）")
        }
    }
}

/**
 * Bottom sheet of the contextual tool row (issue #68): 45–55 % of the editor
 * height, draggable between 45 % and 95 % through the handle, 220 ms slide
 * with the shared ease-out motion token.
 */
@Composable
private fun SecondaryPanel(
    title: String,
    subtitle: String?,
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    onDismiss: () -> Unit,
    tabs: List<String>,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    /** False while the 抠图 eyedropper is active so preview taps pass through. */
    scrimClickable: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val latestOnFraction by rememberUpdatedState(onFractionChange)
    var dragBase by remember { mutableFloatStateOf(fraction) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxPx = with(density) { maxHeight.toPx() }
        // The panel covers the preview and timeline but stops above the
        // pinned tool row (doc rule 3): 45–55 % of the height, measured
        // inside that remaining area (#90).
        //
        // The bottom bar is 56 dp of tools *plus* the gesture-bar inset, so
        // the clearance must count both: padding by 56 dp alone buried the
        // row's top 24 dp under the sheet, swallowing taps on the icons (#94).
        val gestureBottom = with(density) {
            WindowInsets.navigationBars.getBottom(this).toDp()
        }
        val barDp = EditorLayout.TOOL_ROW_DP.dp + gestureBottom
        val available = (maxHeight - barDp).coerceAtLeast(1.dp)
        val panelHeight = available * fraction
        // Scrim over everything above the tool row; the row itself is part
        // of the Scaffold bottom bar and stays clear and clickable.
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(bottom = barDp)
                .background(Palette.Canvas.copy(alpha = 0.55f))
                .then(
                    if (scrimClickable) {
                        Modifier.clickable(onClickLabel = "关闭面板", onClick = onDismiss)
                    } else {
                        Modifier
                    },
                ),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = barDp)
                .height(panelHeight)
                .clip(
                    RoundedCornerShape(
                        topStart = Radii.sheet,
                        topEnd = Radii.sheet,
                    ),
                ),
            color = Palette.SurfaceHi,
            shape = RoundedCornerShape(topStart = Radii.sheet, topEnd = Radii.sheet),
            shadowElevation = 12.dp,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxSize()) {
                // Drag handle: pulls the panel between 45 % and 95 % height.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .pointerInput(maxPx) {
                            detectVerticalDragGestures(
                                onDragStart = { dragBase = fraction },
                                onDragEnd = {},
                                onDragCancel = {},
                            ) { _, dy ->
                                latestOnFraction(
                                    (dragBase - dy / maxPx).coerceIn(0.45f, 0.95f),
                                )
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(Radii.pillShape)
                            .background(Palette.Line),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Palette.Ink,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Palette.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("完成", color = Palette.Accent)
                    }
                }
                if (tabs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEachIndexed { index, label ->
                            TimeChip(
                                label = label,
                                active = index == selectedTab,
                                onClick = { onSelectTab(index) },
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 6.dp, bottom = 12.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    content()
                }
            }
        }
    }
}

/** Placeholder copy for a panel whose kind has nothing to show yet. */
@Composable
private fun PanelHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Palette.Muted,
        modifier = Modifier.padding(vertical = 12.dp),
    )
}

/**
 * One labelled panel slider: value on the right, 48 dp touch track, and one
 * undo step per drag through [onEditStart]/[onEditEnd].
 */
@Composable
private fun PanelSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
) {
    var adjusting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Ink,
            )
        }
        GlassSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = { next ->
                if (!adjusting) {
                    adjusting = true
                    onEditStart()
                }
                onValueChange(next)
            },
            onValueChangeFinished = {
                if (adjusting) {
                    adjusting = false
                    onEditEnd()
                }
            },
            valueRange = range,
            modifier = Modifier.fillMaxWidth(),
            description = label,
        )
    }
}

/**
 * 调节 panel (issue #68/#71): five sliders applied by the GL compositor in the
 * same pass as the mask, so the preview and the export share one
 * implementation. Values live on the project and round-trip through JSON.
 */
@Composable
private fun ColorAdjustPanel(
    adjust: ColorAdjust,
    onLiveChange: (ColorAdjust) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onReset: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "预览与导出使用同一段 GL 着色器，所见即所得。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        PanelSlider(
            label = "亮度",
            valueText = adjust.brightness.toString(),
            value = adjust.brightness.toFloat(),
            range = ColorAdjust.RANGE,
            onValueChange = { onLiveChange(adjust.copy(brightness = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "对比度",
            valueText = adjust.contrast.toString(),
            value = adjust.contrast.toFloat(),
            range = ColorAdjust.RANGE,
            onValueChange = { onLiveChange(adjust.copy(contrast = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "饱和度",
            valueText = adjust.saturation.toString(),
            value = adjust.saturation.toFloat(),
            range = ColorAdjust.RANGE,
            onValueChange = { onLiveChange(adjust.copy(saturation = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "色温",
            valueText = adjust.warmth.toString(),
            value = adjust.warmth.toFloat(),
            range = ColorAdjust.RANGE,
            onValueChange = { onLiveChange(adjust.copy(warmth = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "锐化",
            valueText = adjust.sharpen.toString(),
            value = adjust.sharpen.toFloat(),
            range = 0f..ColorAdjust.MAX_VALUE.toFloat(),
            onValueChange = { onLiveChange(adjust.copy(sharpen = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeChip(
                label = "重置",
                active = adjust.isNeutral,
                onClick = onReset,
            )
            Text(
                text = if (adjust.isNeutral) "当前无调节" else "已应用调节",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

/**
 * 特效 picker (issue #84): one row of the six shader effects. Picking one
 * drops a 3 s (or selected-clip-length) item on the 特效 track at the
 * playhead, covering everything drawn below it.
 */
@Composable
private fun EffectPickerPanel(onPick: (EffectPreset) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "特效作为独立轨道叠加在画面上，覆盖其下方所有轨道；可在时间轴上拖动两端改变作用范围。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        EffectPreset.entries.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { preset ->
                    Box(modifier = Modifier.weight(1f)) {
                        PickerCell(
                            label = preset.label,
                            subtitle = preset.hint,
                            active = false,
                            onClick = { onPick(preset) },
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * 滤镜 picker (issue #84): the eight built-in presets, the imported LUT
 * library and an 导入 .cube action. A LUT over 4 MB or of an unsupported size
 * is refused with a toast from the import path.
 */
@Composable
private fun FilterPickerPanel(
    selectedFilterId: String?,
    luts: List<LutEntry>,
    importing: Boolean,
    onPick: (FilterPreset) -> Unit,
    onPickLut: (LutEntry) -> Unit,
    onImport: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "滤镜同样作为轨道叠加，可在时间轴上调整覆盖范围。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        FilterPreset.entries.chunked(4).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { preset ->
                    Box(modifier = Modifier.weight(1f)) {
                        PickerCell(
                            label = preset.label,
                            subtitle = null,
                            active = preset.name == selectedFilterId,
                            onClick = { onPick(preset) },
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "导入的 LUT",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            TimeChip(
                label = if (importing) "导入中…" else "导入 .cube",
                active = importing,
                onClick = { if (!importing) onImport() },
            )
        }
        if (luts.isEmpty()) {
            PanelHint("还没有导入 LUT。支持 1D/3D .cube（17/33/64），单个文件不超过 4 MB。")
        } else {
            luts.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(Radii.controlShape)
                        .background(Palette.SurfaceHi)
                        .border(1.dp, Palette.Line, Radii.controlShape)
                        .clickable(onClickLabel = "使用 LUT ${entry.name}") {
                            onPickLut(entry)
                        }
                        .a11yButton("使用 LUT ${entry.name}", onTap = { onPickLut(entry) })
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${entry.size}³",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                    )
                }
            }
        }
    }
}

/** One picker tile: label, optional 10 sp subtitle, 2 dp outline when active. */
@Composable
private fun PickerCell(
    label: String,
    subtitle: String?,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(Radii.controlShape)
            .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
            .border(
                width = if (active) 2.dp else 1.dp,
                color = if (active) Palette.Accent else Palette.Line,
                shape = Radii.controlShape,
            )
            .clickable(onClickLabel = label, onClick = onClick)
            .a11yButton(label, selected = active, onTap = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Palette.Accent else Palette.Ink,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                maxLines = 1,
            )
        }
    }
}

/**
 * 特效 / 滤镜 item inspector (issue #84): the strength slider plus a summary
 * of what the item covers. The item itself carries no media, so the normal
 * clip inspector would show empty video fields.
 */
@Composable
private fun EffectItemInspector(
    clip: Clip,
    onClipChange: (Clip) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "「${clipEffectLabel(clip)}」覆盖 ${formatTimelineTime(clip.durationMs())}，" +
                "作用于此轨道下方的全部画面。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Ink,
        )
        PanelSlider(
            label = "强度",
            valueText = "${(clip.strength.coerceIn(0f, 1f) * 100).roundToInt()}%",
            value = clip.strength,
            range = 0f..1f,
            onValueChange = { onClipChange(clip.copy(strength = it)) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Text(
            text = "拖动时间轴上片段的左右边缘可调整作用范围。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

/**
 * 混合 panel (issue #71): the twelve CapCut modes in a 3 × 4 grid. The mode is
 * stored on the clip and composited by the GL shader for preview and export.
 */
@Composable
private fun BlendPanel(
    current: BlendMode,
    onPick: (BlendMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "混合模式作用于当前片段与其下方轨道的画面。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        BlendMode.entries.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { mode ->
                    Box(modifier = Modifier.weight(1f)) {
                        BlendCell(
                            mode = mode,
                            active = mode == current,
                            onClick = { onPick(mode) },
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text(
            text = "当前：${current.label}",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun BlendCell(mode: BlendMode, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(Radii.controlShape)
            .background(if (active) Palette.Accent.copy(alpha = 0.18f) else Palette.SurfaceHi)
            // 2 dp outline on the active cell, not colour alone (SPEC §16).
            .border(
                width = if (active) 2.dp else 1.dp,
                color = if (active) Palette.Accent else Palette.Line,
                shape = Radii.controlShape,
            )
            .clickable(onClickLabel = mode.label, onClick = onClick)
            .a11yButton(mode.label, selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = mode.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Palette.Accent else Palette.Ink,
        )
    }
}

/**
 * 蒙版 panel (issue #71): four shapes, feather 0–100 px and invert. The mask
 * is per clip and resolved in the layer's own quad by the GL shader, so the
 * preview and the export mask identically.
 */
@Composable
private fun MaskPanel(
    mask: MaskSpec?,
    onShapeChange: (MaskShape) -> Unit,
    onLiveChange: (MaskSpec) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val current = mask ?: MaskSpec()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "蒙版随片段一起移动、缩放和旋转。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MaskShape.entries.filter { it != MaskShape.NONE }.forEach { shape ->
                TimeChip(
                    label = shape.label,
                    active = current.shape == shape,
                    onClick = { onShapeChange(shape) },
                )
            }
            TimeChip(
                label = "无",
                active = current.shape == MaskShape.NONE,
                onClick = { onShapeChange(MaskShape.NONE) },
            )
        }
        PanelSlider(
            label = "羽化",
            valueText = "${current.feather.roundToInt()} px",
            value = current.feather,
            range = 0f..MaskSpec.MAX_FEATHER_PX,
            onValueChange = { onLiveChange(current.copy(feather = it)) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TimeChip(
                label = if (current.invert) "反选 开" else "反选 关",
                active = current.invert,
                onClick = { onLiveChange(current.copy(invert = !current.invert)) },
            )
            Text(
                text = if (current.isActive) "已应用蒙版" else "当前无蒙版",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/**
 * 抠图 panel (issue #101): 色度抠图 with eyedropper colour picking and the
 * three 0–100 sliders. The YUV-distance keying runs in the layer shader shared
 * by preview and GL export.
 */
@Composable
private fun ChromaKeyPanel(
    chroma: ChromaKey?,
    picking: Boolean,
    onTogglePicking: () -> Unit,
    onLiveChange: (ChromaKey) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onDisable: () -> Unit,
) {
    val current = (chroma ?: ChromaKey()).normalized()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "YUV 距离抠像 + 平滑阈值 + 去溢色；预览与导出使用同一段 GL 着色器。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(Radii.controlShape)
                    .background(Color(0xFF000000.toInt() or (current.keyColor and 0xFFFFFF)))
                    .border(1.dp, Palette.Line, Radii.controlShape),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = String.format(
                        Locale.US,
                        "抠像颜色 #%06X",
                        current.keyColor and 0xFFFFFF,
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Ink,
                )
                Text(
                    text = if (chroma == null) "未开启 · 取色或拖动滑块开启" else "已开启",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
            TimeChip(
                label = if (picking) "取色中…" else "吸管取色",
                active = picking,
                onClick = onTogglePicking,
            )
        }
        if (picking) {
            Text(
                text = "点击上方预览画面取色；取色期间预览临时显示抠图前的原始颜色。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Accent,
            )
        }
        PanelSlider(
            label = "强度",
            valueText = current.strength.toString(),
            value = current.strength.toFloat(),
            range = ChromaKey.RANGE,
            onValueChange = { onLiveChange(current.copy(strength = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "阴影",
            valueText = current.shadow.toString(),
            value = current.shadow.toFloat(),
            range = ChromaKey.RANGE,
            onValueChange = { onLiveChange(current.copy(shadow = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "去溢色",
            valueText = current.spill.toString(),
            value = current.spill.toFloat(),
            range = ChromaKey.RANGE,
            onValueChange = { onLiveChange(current.copy(spill = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (chroma != null) {
                TimeChip(label = "关闭抠图", active = false, onClick = onDisable)
            }
            Text(
                text = if (chroma?.isActive == true) "已应用抠图" else "当前无抠图",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

/**
 * 美颜 panel (issue #103): 磨皮 / 美白 / 红润 sliders (0–100) and the four
 * 关/低/中/高 presets. There is no face-detection model in the app, so the
 * shader applies the values globally; the note says so and states the offline
 * approximation. Preview and GL export share the same shader pass.
 */
@Composable
private fun BeautyPanel(
    beauty: Beauty?,
    onLiveChange: (Beauty) -> Unit,
    onPickPreset: (BeautyPreset?) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val current = (beauty ?: Beauty()).normalized()
    val matched = BeautyPreset.match(beauty)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "未内置人脸检测模型，美颜参数全局作用于整个画面；磨皮为本地边缘保留近似（离线，无模型/网络素材）。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BeautyPreset.entries.forEach { preset ->
                TimeChip(
                    label = preset.label,
                    active = matched == preset,
                    onClick = { onPickPreset(preset) },
                )
            }
            Text(
                text = if (beauty?.isNeutral == false) "已开启" else "未开启",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        PanelSlider(
            label = "磨皮",
            valueText = current.smooth.toString(),
            value = current.smooth.toFloat(),
            range = Beauty.RANGE,
            onValueChange = { onLiveChange(current.copy(smooth = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "美白",
            valueText = current.whiten.toString(),
            value = current.whiten.toFloat(),
            range = Beauty.RANGE,
            onValueChange = { onLiveChange(current.copy(whiten = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "红润",
            valueText = current.rosy.toString(),
            value = current.rosy.toFloat(),
            range = Beauty.RANGE,
            onValueChange = { onLiveChange(current.copy(rosy = it.roundToInt())) },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        Text(
            text = if (beauty?.isNeutral == false) "已应用美颜 · 预览与导出同一着色器" else "当前无美颜 · 选择预设或拖动滑块开启",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

/**
 * 比例 → 背景 panel (issues #68, #102): the first tab applies a frame to the
 * whole project, the second edits the canvas background that fills the
 * letterbox bars whenever the material's aspect ratio differs from the frame.
 */
@Composable
private fun RatioPanel(
    project: Project,
    onPick: (ProjectAspect) -> Unit,
    onBackgroundChange: (CanvasBackground) -> Unit,
    onBackgroundLive: (CanvasBackground) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val active = project.currentAspect()
    var tab by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeChip(label = "比例", active = tab == 0, onClick = { tab = 0 })
            TimeChip(label = "背景", active = tab == 1, onClick = { tab = 1 })
        }
        if (tab == 0) {
            Text(
                text = "当前 ${project.width} × ${project.height}",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = Palette.Muted,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProjectAspect.entries.forEach { aspect ->
                    TimeChip(
                        label = aspect.label,
                        active = aspect == active,
                        onClick = { onPick(aspect) },
                    )
                }
            }
            Text(
                text = if (active == ProjectAspect.ORIGINAL) {
                    "原始 = 创建工程时的 ${project.originalWidth} × ${project.originalHeight}"
                } else {
                    "预览与导出都使用新比例，画面按比例重新适配。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        } else {
            CanvasBackgroundPanel(
                background = project.canvasBackground,
                onLiveChange = onBackgroundLive,
                onChange = onBackgroundChange,
                onEditStart = onEditStart,
                onEditEnd = onEditEnd,
            )
        }
    }
}

private val BACKGROUND_SOLID_COLORS: List<Pair<String, Int>> = listOf(
    "黑" to 0xFF000000.toInt(),
    "白" to 0xFFFFFFFF.toInt(),
    "深灰" to 0xFF2B2B2F.toInt(),
    "浅灰" to 0xFFE5E7EB.toInt(),
    "红" to 0xFFE5484D.toInt(),
    "橙" to 0xFFF97316.toInt(),
    "黄" to 0xFFFACC15.toInt(),
    "绿" to 0xFF22C55E.toInt(),
    "青" to 0xFF06B6D4.toInt(),
    "蓝" to 0xFF3B82F6.toInt(),
    "紫" to 0xFF8B5CF6.toInt(),
    "粉" to 0xFFEC4899.toInt(),
)

private data class BackgroundGradient(
    val label: String,
    val start: Int,
    val end: Int,
)

private val BACKGROUND_GRADIENTS = listOf(
    BackgroundGradient("夜空", 0xFF0F2027.toInt(), 0xFF2C5364.toInt()),
    BackgroundGradient("暮光", 0xFF42275A.toInt(), 0xFF734B6D.toInt()),
    BackgroundGradient("暖阳", 0xFFF2994A.toInt(), 0xFFF2C94C.toInt()),
    BackgroundGradient("深海", 0xFF141E30.toInt(), 0xFF243B55.toInt()),
    BackgroundGradient("薄荷", 0xFF11998E.toInt(), 0xFF38EF7D.toInt()),
    BackgroundGradient("玫瑰", 0xFF8E2DE2.toInt(), 0xFFDB6AD0.toInt()),
)

/** 画布背景 controls (issue #102): 纯色 / 模糊滑杆 / 渐变. */
@Composable
private fun CanvasBackgroundPanel(
    background: CanvasBackground,
    onLiveChange: (CanvasBackground) -> Unit,
    onChange: (CanvasBackground) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val bg = background.normalized()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CanvasBackgroundMode.entries.forEach { mode ->
                TimeChip(
                    label = mode.label,
                    active = bg.mode == mode,
                    onClick = { if (mode != bg.mode) onChange(bg.copy(mode = mode)) },
                )
            }
        }
        when (bg.mode) {
            CanvasBackgroundMode.SOLID -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BACKGROUND_SOLID_COLORS.forEach { (label, argb) ->
                        BackgroundColorSwatch(
                            label = label,
                            argb = argb,
                            active = bg.color == (argb or CanvasBackground.OPAQUE),
                            onClick = { onChange(bg.copy(color = argb)) },
                        )
                    }
                }
            }
            CanvasBackgroundMode.BLUR -> {
                PanelSlider(
                    label = "模糊半径",
                    valueText = bg.blurRadius.toString(),
                    value = bg.blurRadius.toFloat(),
                    range = CanvasBackground.BLUR_RANGE,
                    onValueChange = {
                        onLiveChange(bg.copy(blurRadius = it.roundToInt()))
                    },
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                )
                Text(
                    text = "取当前帧按比例铺满画布后做 13 点高斯近似模糊；本地 GL 着色器，无联网素材。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
            CanvasBackgroundMode.GRADIENT -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BACKGROUND_GRADIENTS.forEach { preset ->
                        BackgroundGradientSwatch(
                            preset = preset,
                            active = bg.gradientStart == preset.start &&
                                bg.gradientEnd == preset.end,
                            onClick = {
                                onChange(
                                    bg.copy(
                                        gradientStart = preset.start,
                                        gradientEnd = preset.end,
                                    ),
                                )
                            },
                        )
                    }
                }
                Text(
                    text = "从上到下的线性渐变，颜色随工程保存。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
        }
        Text(
            text = "仅当素材比例与工程比例不同（出现黑边）时显示；先画背景再按比例放置画面，预览与导出同源。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

@Composable
private fun BackgroundColorSwatch(
    label: String,
    argb: Int,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClickLabel = "背景色 $label", onClick = onClick)
            .a11yButton("背景色 $label", selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(Radii.controlShape)
                .background(Color(argb))
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                ),
        )
    }
}

@Composable
private fun BackgroundGradientSwatch(
    preset: BackgroundGradient,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(64.dp)
            .clickable(onClickLabel = "${preset.label}渐变", onClick = onClick)
            .a11yButton("${preset.label}渐变", selected = active, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(36.dp)
                .clip(Radii.controlShape)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(preset.start), Color(preset.end)),
                    ),
                )
                .border(
                    width = if (active) 2.dp else 1.dp,
                    color = if (active) Palette.Accent else Palette.Line,
                    shape = Radii.controlShape,
                ),
        )
    }
}

/**
 * 音频 panel (issue #68): clip volume and fades when a clip is selected, the
 * project 原声 switch, and `分离音频` for video clips.
 */
@Composable
private fun AudioPanel(
    clip: Clip?,
    clipKind: TrackKind?,
    originalAudio: Boolean,
    extracting: Boolean,
    recordEnabled: Boolean,
    recordHint: String?,
    onRecord: () -> Unit,
    onOpenRecordSettings: () -> Unit,
    onClipChange: (Clip) -> Unit,
    onClipLive: (Clip) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onToggleOriginalAudio: () -> Unit,
    onSeparate: (Clip) -> Unit,
    playheadMs: Long = 0L,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "录音 / 配音",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onRecord,
                enabled = recordEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Audio,
                    contentColor = Color(0xFF201306),
                ),
            ) { Text("开始录音") }
            if (recordHint != null) {
                Text(
                    text = recordHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (recordEnabled) Palette.Muted else Palette.Danger,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (recordHint != null && !recordEnabled) {
            TextButton(onClick = onOpenRecordSettings) { Text("去系统设置授权") }
        }
        Text(
            text = "录音从播放头开始，画面继续播放；只录入麦克风声音。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        Spacer(Modifier.height(2.dp))
        val hasSound = clipKind == TrackKind.VIDEO || clipKind == TrackKind.AUDIO
        if (clip == null || !hasSound) {
            PanelHint(
                if (clip == null) "选择一个视频或音频片段以调整音量" else "该片段没有声音",
            )
        } else {
            Text(
                text = when (clipKind) {
                    TrackKind.VIDEO -> "视频片段 · 原声"
                    else -> "音频片段"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            val local = KeyframeEval.localMsAt(clip, playheadMs)
            val shown = KeyframeEval.valueAt(clip, KeyframeEval.VOLUME, local)
                .coerceIn(0f, 2f)
            val onKey = KeyframeEval.hasKeyAt(clip, KeyframeEval.VOLUME, local)
            Text(
                text = "播放头音量为 ${(shown * 100f).roundToInt()}%" +
                    if (onKey) " · 关键帧" else "",
                style = MaterialTheme.typography.labelSmall,
                color = if (onKey) Palette.Audio else Palette.Muted,
            )
            PanelSlider(
                label = "音量",
                valueText = "${(shown * 100f).roundToInt()}%",
                value = shown,
                range = 0f..2f,
                onValueChange = { value ->
                    // The slider and the timeline envelope are the same
                    // keyframe list: on a key it edits the key, elsewhere the
                    // clip's base volume (issue #70).
                    onClipLive(
                        KeyframeEval.mergeEdit(
                            clip,
                            clip.copy(volume = value),
                            playheadMs,
                        ),
                    )
                },
                onEditStart = onEditStart,
                onEditEnd = onEditEnd,
            )
            PanelSlider(
                label = "淡入",
                valueText = formatFade(clip.fadeInMs),
                value = (clip.fadeInMs / 1000f).coerceIn(0f, 5f),
                range = 0f..5f,
                onValueChange = {
                    onClipLive(
                        clip.copy(
                            fadeInMs = (it * 1000).roundToInt().coerceIn(0, MAX_FADE_MS),
                        ),
                    )
                },
                onEditStart = onEditStart,
                onEditEnd = onEditEnd,
            )
            PanelSlider(
                label = "淡出",
                valueText = formatFade(clip.fadeOutMs),
                value = (clip.fadeOutMs / 1000f).coerceIn(0f, 5f),
                range = 0f..5f,
                onValueChange = {
                    onClipLive(
                        clip.copy(
                            fadeOutMs = (it * 1000).roundToInt().coerceIn(0, MAX_FADE_MS),
                        ),
                    )
                },
                onEditStart = onEditStart,
                onEditEnd = onEditEnd,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimeChip(
                    label = if (clip.muted) "取消静音" else "静音",
                    active = clip.muted,
                    onClick = { onClipChange(clip.copy(muted = !clip.muted)) },
                )
                if (clipKind == TrackKind.VIDEO) {
                    TimeChip(
                        label = if (extracting) "正在分离…" else "分离音频",
                        active = false,
                        onClick = { if (!extracting) onSeparate(clip) },
                    )
                }
            }
            if (clipKind == TrackKind.VIDEO) {
                Text(
                    text = "分离后会生成独立音频轨，视频片段自动静音。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
            Spacer(Modifier.height(2.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "工程原声",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                modifier = Modifier.weight(1f),
            )
            TimeChip(
                label = if (originalAudio) "开启" else "关闭",
                active = originalAudio,
                onClick = onToggleOriginalAudio,
            )
        }
        if (!originalAudio) {
            Text(
                text = "视频片段的声音不导出，音频轨不受影响。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Audio,
            )
        }
    }
}

/**
 * 多轨混音 panel (issue #106): every audio-producing track (AUDIO tracks plus
 * the base video 原声) with per-track fader, mute, monitoring-only solo and a
 * loudness estimate, followed by the master estimate / clipping check.
 */
@Composable
private fun MixerPanel(
    project: Project,
    loudness: AudioMix.MixLoudness,
    loading: Boolean,
    onTrackVolumeLive: (Track, Float) -> Unit,
    onToggleMute: (Track) -> Unit,
    onToggleSolo: (Track) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    val tracks = AudioMix.mixerTracks(project)
    val levels = loudness.tracks.associateBy { it.trackId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelHint(
            "每轨音量/静音会写入导出；Solo 仅监听态，不影响导出。" +
                "响度估计来自本地波形 RMS（缺波形时按 -18 dBFS 估算），" +
                "未做 LUFS 加权或门限，属离线近似，仅供导出前参考。",
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Surface.copy(alpha = 0.55f))
                .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "总响度估计",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatLoudnessDb(loudness.masterDb),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = Palette.Accent2,
                )
            }
            Text(
                "峰值估计 ${formatLoudnessDb(AudioMix.dbOf(loudness.masterPeak))} · " +
                    if (loudness.clipping) "超过 -1 dBFS，导出将整体限幅" else "未超过 -1 dBFS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = if (loudness.clipping) Palette.Audio else Palette.Muted,
            )
            if (loading) {
                Text(
                    "正在统计响度…",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
            }
        }
        if (tracks.isEmpty()) {
            PanelHint("当前工程没有可混音的音轨（音频轨或视频原声）")
            return@Column
        }
        tracks.forEach { track ->
            val index = project.tracks.indexOfFirst { it.id == track.id }
            val perKind = project.tracks.drop(index.coerceAtLeast(0))
                .count { it.kind == track.kind } - 1
            val label = track.name ?: defaultTrackName(track.kind, perKind.coerceAtLeast(0))
            val role = if (track.kind == TrackKind.VIDEO) "原声" else "音频"
            val level = levels[track.id]
            val shownGain = if (track.volume.isFinite()) {
                track.volume.coerceIn(0f, MAX_TRACK_VOLUME)
            } else {
                1f
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Surface.copy(alpha = 0.45f))
                    .border(1.dp, Palette.Line, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "$label · $role",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Ink,
                        )
                        Text(
                            when {
                                track.muted -> "已静音 · 导出无声"
                                track.solo -> "Solo 监听（不影响导出）"
                                else -> "参与导出"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (track.solo && !track.muted) {
                                Palette.Audio
                            } else {
                                Palette.Muted
                            },
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            formatLoudnessDb(level?.db ?: Float.NEGATIVE_INFINITY),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (level?.silent != false) Palette.Muted else Palette.Accent2,
                        )
                        Text(
                            "响度估计",
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Muted,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TimeChip(
                        label = if (track.muted) "取消静音" else "静音",
                        active = track.muted,
                        onClick = { onToggleMute(track) },
                    )
                    TimeChip(
                        label = "Solo",
                        active = track.solo,
                        onClick = { onToggleSolo(track) },
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${(shownGain * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = Palette.Ink,
                    )
                }
                PanelSlider(
                    label = "轨道音量",
                    valueText = "${(shownGain * 100f).roundToInt()}%",
                    value = shownGain,
                    range = 0f..MAX_TRACK_VOLUME,
                    onValueChange = { onTrackVolumeLive(track, it) },
                    onEditStart = onEditStart,
                    onEditEnd = onEditEnd,
                )
            }
        }
    }
}

/** Loudness dBFS for the 混音 panel / export sheet; silence shows -∞. */
private fun formatLoudnessDb(db: Float): String =
    if (db.isFinite()) String.format(Locale.US, "%.1f dBFS", db) else "-∞ dBFS"

/**
 * 踩点 page of the 音频 panel (issue #105): offline beat analysis, persisted
 * ruler markers, one-click beat slicing of the selected clip, optional beat
 * transitions and the RenderPlan zoom pulse.
 */
@Composable
private fun BeatPanel(
    clip: Clip?,
    clipKind: TrackKind?,
    project: Project?,
    analysis: BeatAnalysis?,
    analysing: Boolean,
    transitionKind: String?,
    onTransitionKind: (String?) -> Unit,
    onAnalyse: () -> Unit,
    onSlice: () -> Unit,
    onToggleBeats: () -> Unit,
    onTogglePulse: () -> Unit,
    onClearMarkers: () -> Unit,
) {
    val eligible = clip != null &&
        (clipKind == TrackKind.VIDEO || clipKind == TrackKind.AUDIO) &&
        clip.sourcePath.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelHint(
            "离线节拍检测：短时能量 / 起音峰值 + 自相关估计 BPM，不使用神经网络模型或" +
                "网络素材；仅分析所选片段的前 3 分钟。节拍点作为标记持久化到工程。",
        )
        if (!eligible || clip == null || project == null) {
            PanelHint("选择一个视频或音频片段以检测节拍")
            return@Column
        }
        val (rangeStart, rangeEnd) = project.effectiveClipWindow(clip.id)
            ?: (clip.timelineStartMs to clip.endMs())
        val persistedBeats = project.beatTimesForClip(clip.id)
        val offset = rangeStart - clip.timelineStartMs
        val analysisBeats = analysis?.timelineBeatsMs
            ?.filter { it > clip.timelineStartMs && it < clip.endMs() }
            ?.map { it + offset }
            .orEmpty()
        val beats = persistedBeats.ifEmpty { analysisBeats }
        val cuts = beats.filter { atMs ->
            atMs - rangeStart >= MIN_CLIP_MS && rangeEnd - atMs >= MIN_CLIP_MS
        }
        val bpm = analysis?.bpm ?: beatBpmOf(beats)
        val allBeatMarkers = project.markers.count { it.beat }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onAnalyse,
                enabled = !analysing,
                shape = Radii.controlShape,
                contentPadding = PaddingValues(horizontal = Spacing.lg),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Audio,
                    contentColor = Color(0xFF201306),
                ),
                modifier = Modifier.height(ControlHeight.md),
            ) {
                Text(
                    when {
                        analysing -> "正在分析…"
                        analysis != null || persistedBeats.isNotEmpty() -> "重新分析节拍"
                        else -> "分析节拍"
                    },
                )
            }
            TimeChip(
                label = if (project.showBeats) "隐藏标尺节拍" else "显示标尺节拍",
                active = project.showBeats,
                onClick = onToggleBeats,
            )
        }
        if (bpm != null) {
            val summary = if (analysis != null) {
                String.format(
                    Locale.US,
                    "BPM %d · 置信度 %.2f · 节拍点 %d 个",
                    bpm.roundToInt(),
                    analysis.confidence,
                    beats.size,
                )
            } else {
                String.format(Locale.US, "BPM ≈ %d · 已保存节拍点 %d 个", bpm.roundToInt(), beats.size)
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = Palette.Accent2,
            )
        } else {
            Text(
                text = if (allBeatMarkers > 0) "已保存节拍点 $allBeatMarkers 个" else "尚未分析节拍",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
        if (analysis != null && analysis.confidence < BeatDetector.MIN_CONFIDENCE) {
            Text(
                "节拍不明显，建议手动调整",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Audio,
            )
        }
        if (analysis?.truncated == true) {
            Text(
                "片段较长，仅分析前 3 分钟",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        if (allBeatMarkers > 0) {
            Text(
                "节拍标记已持久化进工程（$allBeatMarkers 个），重新打开仍显示在标尺上。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }

        Text(
            "可选：节拍转场与缩放脉冲",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Ink,
        )
        if (clipKind == TrackKind.VIDEO) {
            Text(
                "节拍转场（仅所选视频片段切点，0.2 s；相邻片段过短时自动跳过）",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimeChip(
                    label = "无转场",
                    active = transitionKind == null,
                    onClick = { onTransitionKind(null) },
                )
                TransitionKind.ALL.forEach { kind ->
                    TimeChip(
                        label = TransitionKind.label(kind),
                        active = transitionKind == kind,
                        onClick = { onTransitionKind(kind) },
                    )
                }
            }
        } else {
            Text(
                "音频轨不支持转场，仅切片与缩放脉冲。",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TimeChip(
                label = if (project.beatPulse) "缩放脉冲 开" else "缩放脉冲 关",
                active = project.beatPulse,
                onClick = onTogglePulse,
            )
            Text(
                "+6% · 180 ms 衰减",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Text(
            "脉冲在 RenderPlan 中统一计算（预览与 GL 导出同源）；兼容（ffmpeg）导出不做近似。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        Button(
            onClick = onSlice,
            enabled = cuts.isNotEmpty() && !analysing,
            shape = Radii.controlShape,
            contentPadding = PaddingValues(horizontal = Spacing.lg),
            colors = ButtonDefaults.buttonColors(
                containerColor = Palette.Accent,
                contentColor = Palette.OnAccent,
            ),
            modifier = Modifier.height(ControlHeight.md),
        ) {
            Text("一键按节拍切片（所选片段范围）")
        }
        Text(
            if (cuts.isNotEmpty()) {
                "切片范围 ${formatTimelineTime(rangeStart)}–${formatTimelineTime(rangeEnd)} · " +
                    "将切为 ${cuts.size + 1} 段，可撤销"
            } else {
                "该片段范围内没有可切分节拍（每段至少保留 0.1 秒）"
            },
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        if (allBeatMarkers > 0) {
            TimeChip(label = "清除节拍标记", active = false, onClick = onClearMarkers)
        }
    }
}

/**
 * 变声 page of the 音频 panel (issue #104): six export-only ffmpeg presets.
 * The preview plays the dry source, which the hint and panel subtitle state.
 */
@Composable
private fun VoicePanel(
    voice: VoicePreset?,
    onPick: (VoicePreset?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelHint(
            "变声仅在导出时由本机 ffmpeg 滤镜处理，预览播放为干声（原始声音）；" +
                "6 种预设均为离线滤波近似，不使用云端变声模型或网络素材。",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeChip(label = "关闭", active = voice == null, onClick = { onPick(null) })
            VoicePreset.entries.forEach { preset ->
                TimeChip(
                    label = preset.label,
                    active = voice == preset,
                    onClick = { onPick(preset) },
                )
            }
        }
        Text(
            text = if (voice == null) "当前：关闭（干声）" else "当前：${voice.label}",
            style = MaterialTheme.typography.bodySmall,
            color = if (voice != null) Palette.Audio else Palette.Muted,
        )
        if (voice != null) {
            Text(
                text = "导出滤镜：${AudioMix.voiceFilter(voice)}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Text(
            text = "可在「降噪」页叠加降噪；导出时先降噪再变声。",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
    }
}

/**
 * 降噪 page of the 音频 panel (issue #104): afftdn 弱/中/强, export-only.
 */
@Composable
private fun DenoisePanel(
    denoise: DenoisePreset?,
    onPick: (DenoisePreset?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelHint(
            "降噪仅在导出时由本机 ffmpeg afftdn 频谱门限滤镜处理，预览播放为干声（原始声音）；" +
                "弱/中/强为离线参数近似，不内置神经网络降噪模型。",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeChip(label = "关闭", active = denoise == null, onClick = { onPick(null) })
            DenoisePreset.entries.forEach { preset ->
                TimeChip(
                    label = preset.label,
                    active = denoise == preset,
                    onClick = { onPick(preset) },
                )
            }
        }
        Text(
            text = if (denoise == null) "当前：关闭（干声）" else "当前：${denoise.label}",
            style = MaterialTheme.typography.bodySmall,
            color = if (denoise != null) Palette.Audio else Palette.Muted,
        )
        if (denoise != null) {
            Text(
                text = "导出滤镜：${AudioMix.denoiseFilter(denoise)}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
    }
}

/** 文字动画 page of the 文字 panel (#68): enter/exit/loop presets and length. */
@Composable
private fun TextAnimationPanel(
    text: TextOverlay,
    onLiveChange: (TextOverlay) -> Unit,
    onCommit: (TextOverlay) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    onPreview: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelHint(
            "入场 ${TextAnim.ENTER.size} / 出场 ${TextAnim.EXIT.size} / " +
                "循环 ${TextAnim.LOOP.size} 项（首项「无」）。全部为本机 2D " +
                "变换/透明度/裁切近似，无 3D 透视、模糊或网络素材。",
        )
        AnimPresetRow(
            label = "入场",
            presets = TextAnim.ENTER,
            selected = text.enterAnim,
            onPick = { onCommit(text.copy(enterAnim = it)) },
        )
        AnimPresetRow(
            label = "出场",
            presets = TextAnim.EXIT,
            selected = text.exitAnim,
            onPick = { onCommit(text.copy(exitAnim = it)) },
        )
        AnimPresetRow(
            label = "循环",
            presets = TextAnim.LOOP,
            selected = text.loopAnim,
            onPick = { onCommit(text.copy(loopAnim = it)) },
        )
        AnimPresetRow(
            label = "缓动",
            presets = TextEasing.ALL,
            selected = TextEasing.normalize(text.enterEasing),
            labelOf = { TextEasing.label(it) },
            onPick = {
                val eased = TextEasing.normalize(it)
                onCommit(
                    text.copy(
                        enterEasing = eased,
                        exitEasing = eased,
                        loopEasing = eased,
                    ),
                )
            },
        )
        PanelSlider(
            label = "动画时长（0.2–2.0 s）",
            valueText = String.format(java.util.Locale.US, "%.2f s", text.animMs / 1000f),
            value = text.animMs.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS).toFloat(),
            range = MIN_TEXT_ANIM_MS.toFloat()..MAX_TEXT_ANIM_MS.toFloat(),
            onValueChange = {
                onLiveChange(
                    text.copy(
                        animMs = it.roundToInt().coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS),
                    ),
                )
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        TimeChip(label = "▶ 预览动画", active = false, onClick = onPreview)
    }
}

@Composable
private fun AnimPresetRow(
    label: String,
    presets: List<String>,
    selected: String,
    onPick: (String) -> Unit,
    labelOf: (String) -> String = { TextAnim.label(it) },
) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { preset ->
            TimeChip(
                label = labelOf(preset),
                active = preset == selected,
                onClick = { onPick(preset) },
            )
        }
    }
}

/** 动画 page for video/audio/sticker: keyframe toggles at the playhead. */
@Composable
private fun ClipAnimationPanel(
    clip: Clip,
    playheadMs: Long,
    keyframeProperty: String?,
    onToggleKeyframe: (String) -> Unit,
    onSelectKeyframe: (String) -> Unit,
    onPreview: () -> Unit,
) {
    val localMs = KeyframeEval.keyframeMsAt(clip, playheadMs)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelHint("在播放头位置为属性打点；曲线与缓动在下方检查器中编辑。")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KEYFRAME_PROPERTIES.forEach { property ->
                val onKey = KeyframeEval.hasKeyAt(clip, property, localMs)
                TimeChip(
                    label = keyframePropertyLabel(property) + if (onKey) " ◆" else " ◇",
                    active = onKey || property == keyframeProperty,
                    onClick = {
                        onSelectKeyframe(property)
                        onToggleKeyframe(property)
                    },
                )
            }
        }
        Text(
            text = "已有 ${KeyframeEval.times(clip).size} 个关键帧时刻",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.Muted,
        )
        TimeChip(label = "▶ 从片段开头预览", active = false, onClick = onPreview)
    }
}

/** 位置 page: normalised x/y, scale, rotation and opacity of one clip. */
@Composable
private fun ClipPositionPanel(
    clip: Clip,
    onLiveChange: (Clip) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
    minScale: Float,
    maxScale: Float,
    alphaRange: ClosedFloatingPointRange<Float>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelSlider(
            label = "水平位置",
            valueText = String.format(Locale.US, "%+.2f", clip.transform.x),
            value = clip.transform.x.coerceIn(-0.5f, 0.5f),
            range = -0.5f..0.5f,
            onValueChange = {
                onLiveChange(clip.copy(transform = clip.transform.copy(x = it)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "垂直位置",
            valueText = String.format(Locale.US, "%+.2f", clip.transform.y),
            value = clip.transform.y.coerceIn(-0.5f, 0.5f),
            range = -0.5f..0.5f,
            onValueChange = {
                onLiveChange(clip.copy(transform = clip.transform.copy(y = it)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "缩放",
            valueText = "${(clip.transform.scale * 100f).roundToInt()}%",
            value = clip.transform.scale.coerceIn(minScale, maxScale),
            range = minScale..maxScale,
            onValueChange = {
                onLiveChange(clip.copy(transform = clip.transform.copy(scale = it)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "旋转",
            valueText = "${clip.transform.rotation.roundToInt()}°",
            value = clip.transform.rotation.coerceIn(-180f, 180f),
            range = -180f..180f,
            onValueChange = {
                onLiveChange(clip.copy(transform = clip.transform.copy(rotation = it)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
        PanelSlider(
            label = "不透明度",
            valueText = "${(clip.transform.alpha * 100f).roundToInt()}%",
            value = clip.transform.alpha.coerceIn(alphaRange.start, alphaRange.endInclusive),
            range = alphaRange,
            onValueChange = {
                onLiveChange(clip.copy(transform = clip.transform.copy(alpha = it)))
            },
            onEditStart = onEditStart,
            onEditEnd = onEditEnd,
        )
    }
}


/**
 * Export preset sheet (SPEC §13.1): resolution, frame rate, codec, video
 * bitrate and audio bitrate capsules plus an editable file name and a size
 * estimate. Everything is written back to `Project.exportSettings` on start.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(
    project: Project,
    initial: ExportSettings,
    hevcSupported: Boolean,
    playheadMs: Long,
    mixerRms: Map<String, Float> = emptyMap(),
    onDismiss: () -> Unit,
    onStart: (ExportSettings, CoverSelection) -> Unit,
    proxyActiveCount: Int = 0,
    onCancelProxies: () -> Unit = {},
    onProxyPreviewChange: (Boolean) -> Unit = {},
) {
    var settings by remember(project.id) { mutableStateOf(initial.normalized()) }
    // Poster frame (issue #72): none, the frame under the playhead, or an
    // image picked from the gallery. The gallery copy lives in work/ and is
    // removed once the cover has been written.
    var cover by remember(project.id) { mutableStateOf(CoverSelection.NONE) }
    var coverSource by remember(project.id) { mutableStateOf(CoverSource.NONE) }
    var coverError by remember(project.id) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickCover = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val picked = withContext(Dispatchers.IO) { ExportCover.copyFromUri(context, uri) }
            if (picked != null) {
                cover = picked
                coverSource = CoverSource.GALLERY
                coverError = null
            } else {
                coverError = "无法读取所选图片"
            }
        }
    }
    var proxyPreview by remember(project.id, project.proxyPreview) {
        mutableStateOf(project.proxyPreview)
    }
    val durationMs = project.effectiveDurationMs()
    val mixerTracks = AudioMix.mixerTracks(project)
    val hasAudio = mixerTracks.any { track ->
        AudioMix.trackGain(track) > 0f &&
            (track.kind != TrackKind.VIDEO || project.originalAudio) &&
            track.clips.any { it.sourcePath.isNotBlank() && !it.muted }
    }
    val mixGains = buildList {
        mixerTracks.forEach { track ->
            val gain = AudioMix.trackGain(track)
            if (gain <= 0f) return@forEach
            if (track.kind == TrackKind.VIDEO && !project.originalAudio) return@forEach
            track.clips.filter { !it.muted }.forEach { add(it.volume * gain) }
        }
    }
    val peakWarning = AudioMix.peakWarning(mixGains)
    val sheetLoudness = remember(project, mixerRms) {
        AudioMix.loudness(project, mixerRms)
    }
    // Both auto and explicit presets resolve through the exporter's own
    // helper, so the sheet never estimates with a different bitrate than the
    // encoder is asked for (issue #21b).
    val estimateBytes = settings.estimateBytes(project, durationMs, hasAudio)
    val (outWidth, outHeight) = settings.targetSize(project.width, project.height)
    val estimateMb = estimateBytes / (1024.0 * 1024.0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.SurfaceHi,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // A small screen cannot fit every preset row plus the button;
                // scroll instead of clipping 开始导出 below the screen edge.
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "导出",
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Ink,
            )
            Text(
                "$outWidth×$outHeight · ${formatDuration(durationMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )

            ExportOptionRow(
                label = "分辨率",
                options = ExportResolution.entries.map { it.label to it },
                selected = settings.resolution,
                onSelect = { settings = settings.copy(resolution = it) },
            )
            settings.upscaleWarning(project.width, project.height)?.let { warning ->
                Text(
                    warning,
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Audio,
                )
            }
            ExportOptionRow(
                label = "封面",
                options = CoverSource.entries.map { source ->
                    source.label to source
                },
                selected = coverSource,
                onSelect = { source ->
                    coverError = null
                    when (source) {
                        CoverSource.NONE -> {
                            cover = CoverSelection.NONE
                            coverSource = CoverSource.NONE
                        }
                        CoverSource.PLAYHEAD -> {
                            cover = CoverSelection(timeMs = playheadMs.coerceAtLeast(0L))
                            coverSource = CoverSource.PLAYHEAD
                        }
                        CoverSource.GALLERY -> pickCover.launch(arrayOf("image/*"))
                    }
                },
            )
            when (coverSource) {
                CoverSource.PLAYHEAD -> Text(
                    "封面取自播放头 ${formatTimelineTime(playheadMs)}，" +
                        "导出后写到 ${ExportCover.FILE_NAME}，并尽量嵌入为封面",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
                CoverSource.GALLERY -> Text(
                    "封面取自图库图片，导出后写到 ${ExportCover.FILE_NAME}，并尽量嵌入为封面",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted,
                )
                CoverSource.NONE -> Unit
            }
            coverError?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Danger,
                )
            }
            ExportOptionRow(
                label = "帧率",
                options = EXPORT_FPS_OPTIONS.map { value ->
                    (if (value == 0) "原始" else value.toString()) to value
                },
                selected = settings.fps,
                onSelect = { settings = settings.copy(fps = it) },
            )
            ExportOptionRow(
                label = "编码器",
                options = ExportEncoder.entries.map { it.label to it },
                selected = settings.encoder,
                onSelect = { settings = settings.copy(encoder = it) },
            )
            ExportOptionRow(
                label = "编码",
                options = listOf(
                    "H.264" to ExportCodec.H264,
                    (if (hevcSupported) "HEVC" else "HEVC（不支持）") to ExportCodec.HEVC,
                ),
                selected = settings.codec,
                enabled = { it != ExportCodec.HEVC || hevcSupported },
                onSelect = { settings = settings.copy(codec = it) },
            )
            ExportOptionRow(
                label = "码率",
                options = EXPORT_BITRATE_OPTIONS.map { value ->
                    (if (value == 0) "自动" else "$value Mbps") to value
                },
                selected = settings.bitrateMbps,
                onSelect = { settings = settings.copy(bitrateMbps = it) },
            )
            ExportOptionRow(
                label = "音频",
                options = EXPORT_AUDIO_OPTIONS.map { "$it kbps" to it },
                selected = settings.audioKbps,
                onSelect = { settings = settings.copy(audioKbps = it) },
            )
            ExportOptionRow(
                label = "代理预览",
                options = listOf("自动" to true, "关闭" to false),
                selected = proxyPreview,
                onSelect = {
                    proxyPreview = it
                    onProxyPreviewChange(it)
                },
            )
            if (proxyActiveCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "正在后台生成 $proxyActiveCount 个 540p 代理 · 仅预览，导出始终用原片",
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancelProxies) {
                        Text("取消生成", color = Palette.Accent)
                    }
                }
            }

            OutlinedTextField(
                value = settings.name,
                onValueChange = { settings = settings.copy(name = it) },
                singleLine = true,
                label = { Text("文件名") },
                placeholder = { Text(project.name) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Palette.Ink,
                    unfocusedTextColor = Palette.Ink,
                    focusedBorderColor = Palette.Accent,
                    unfocusedBorderColor = Palette.Line,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                "预计 ≈ ${String.format(Locale.US, "%.1f", estimateMb)} MB（按码率）",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Accent2,
            )
            Text(
                "响度估计 ${formatLoudnessDb(sheetLoudness.masterDb)} · " +
                    "峰值 ${formatLoudnessDb(AudioMix.dbOf(sheetLoudness.masterPeak))}" +
                    if (sheetLoudness.clipping) " · 超过 -1 dBFS" else " · 未超 -1 dBFS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = if (sheetLoudness.clipping) Palette.Audio else Palette.Muted,
            )
            if (peakWarning || sheetLoudness.clipping) {
                Text(
                    "音量叠加可能削波，导出时会自动限幅到 -1 dB",
                    style = MaterialTheme.typography.labelSmall,
                    color = Palette.Audio,
                )
            }

            Button(
                onClick = { onStart(settings, cover) },
                shape = Radii.controlShape,
                contentPadding = PaddingValues(horizontal = Spacing.lg),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Accent,
                    contentColor = Palette.OnAccent,
                ),
                // The primary export CTA is the one 48 dp button (#55).
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ControlHeight.export),
            ) {
                Text("开始导出")
            }
        }
    }
}

/** One `label` + horizontally scrollable capsule choices. */
@Composable
private fun <T> ExportOptionRow(
    label: String,
    options: List<Pair<String, T>>,
    selected: T,
    enabled: (T) -> Boolean = { true },
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = Palette.Muted,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (text, value) ->
                val active = value == selected
                val clickable = enabled(value)
                Box(
                    modifier = Modifier
                        // 48 dp hit area around the 32 dp chip (SPEC §16).
                        .heightIn(min = 48.dp)
                        .clickable(enabled = clickable) { onSelect(value) }
                        .a11yButton(
                            "$label $text",
                            selected = active,
                            enabled = clickable,
                            onTap = { onSelect(value) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .height(ControlHeight.sm)
                            .clip(Radii.controlShape)
                            .background(if (active) Palette.Accent else Palette.Surface)
                            .border(
                                width = if (active) 2.dp else 1.dp,
                                color = if (active) Palette.Accent else Palette.Line,
                                shape = Radii.controlShape,
                            )
                            .padding(horizontal = Spacing.md),
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                !clickable -> Palette.Muted.copy(alpha = 0.5f)
                                active -> Palette.OnAccent
                                else -> Palette.Ink
                            },
                        )
                    }
                }
            }
        }
    }
}
