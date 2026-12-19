package com.mymd.app.model

import java.util.UUID
import kotlin.math.roundToLong

/**
 * The kind of media a template slot asks the user to fill (issue #108).
 * [VIDEO] accepts videos and photos, [AUDIO] accepts audio, [STICKER] accepts
 * an image used as an imported sticker overlay.
 */
enum class TemplateSlotKind(val label: String, val hint: String) {
    VIDEO("画面", "视频或照片"),
    AUDIO("音频", "音乐或录音"),
    STICKER("贴纸图", "图片素材"),
}

/**
 * One media placeholder inside a template. [clipId] points at the sanitized
 * clip in [ProjectTemplate.tracks] whose source is replaced when the template
 * is applied; [durationMs] is the clip's timeline duration, which the filled
 * clip is trimmed to (or the available source length when the media is
 * shorter). No source path is stored here.
 */
data class TemplateSlot(
    val id: String,
    val index: Int,
    val clipId: String,
    val kind: TemplateSlotKind,
    val durationMs: Long,
    val label: String = "",
) {
    val title: String get() = if (label.isNotBlank()) label else "槽 $index"
}

/** A user-selected media file for one [TemplateSlot]. */
data class TemplatePick(
    val sourcePath: String,
    /** Probed source length in ms; ignored for photos (they use the slot length). */
    val sourceDurationMs: Long,
    val isPhoto: Boolean = false,
)

/**
 * A reusable project recipe (issue #108): tracks, clips, text styles, effects,
 * colour/canvas settings and the timeline structure, with every media file
 * reference stripped and replaced by [slots]. Pure JVM data; preview and
 * export still interpret the resulting project through RenderPlan only.
 */
data class ProjectTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val builtin: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val width: Int = 1080,
    val height: Int = 1920,
    val fps: Int = 30,
    val colorAdjust: ColorAdjust = ColorAdjust(),
    val canvasBackground: CanvasBackground = CanvasBackground(),
    val markers: List<Marker> = emptyList(),
    val beatPulse: Boolean = false,
    val originalAudio: Boolean = true,
    val tracks: List<Track> = emptyList(),
    val slots: List<TemplateSlot> = emptyList(),
) {
    val orderedSlots: List<TemplateSlot> get() = slots.sortedBy { it.index }

    /** Timeline length of the template with its slot durations. */
    val durationMs: Long
        get() = tracks.flatMap { it.clips }.maxOfOrNull { it.endMs() } ?: 0L

    /** Number of text / sticker clips kept as design (not media slots). */
    val overlayCount: Int
        get() = tracks.filter { it.kind == TrackKind.TEXT || it.kind == TrackKind.STICKER }
            .sumOf { it.clips.size }

    fun slotFor(clipId: String): TemplateSlot? = slots.firstOrNull { it.clipId == clipId }

    /**
     * Builds a new project from this template and the chosen media. Slot
     * clips keep their timeline position, speed, transform, transitions,
     * keyframes, effects and filters; only the source path/source length are
     * filled in. A visual/audio clip longer than its slot is trimmed to the
     * slot's source span, so its timeline duration equals the slot duration
     * (including retained speed curves). A shorter clip uses its available
     * length. Photos use the slot duration exactly.
     *
     * @throws IllegalArgumentException when a slot has no pick.
     */
    fun instantiate(
        projectId: String,
        name: String,
        picks: Map<String, TemplatePick>,
        now: Long,
    ): Project {
        val newTracks = tracks.map { track ->
            track.copy(
                clips = track.clips.map { clip ->
                    val slot = slotFor(clip.id)
                    if (slot == null) {
                        clip.copy(id = UUID.randomUUID().toString())
                    } else {
                        val pick = picks[slot.id]
                            ?: throw IllegalArgumentException("请先为「${slot.title}」选择素材")
                        fillSlotClip(clip, slot, pick)
                    }
                },
            )
        }
        return Project(
            id = projectId,
            name = name.ifBlank { "未命名工程" },
            createdAt = now,
            updatedAt = now,
            width = width,
            height = height,
            originalWidth = width,
            originalHeight = height,
            fps = fps,
            tracks = newTracks,
            colorAdjust = colorAdjust,
            canvasBackground = canvasBackground,
            markers = markers,
            beatPulse = beatPulse,
            originalAudio = originalAudio,
        )
    }

    private fun fillSlotClip(clip: Clip, slot: TemplateSlot, pick: TemplatePick): Clip {
        val desiredSpan = (clip.outMs - clip.inMs).coerceAtLeast(1L)
        val chosenSpan = if (pick.isPhoto) {
            desiredSpan
        } else {
            val available = pick.sourceDurationMs.takeIf { it > 0L } ?: desiredSpan
            minOf(desiredSpan, available).coerceAtLeast(1L)
        }
        val sourceDuration = if (pick.isPhoto) {
            chosenSpan
        } else {
            maxOf(pick.sourceDurationMs, chosenSpan)
        }
        val freshId = UUID.randomUUID().toString()
        return if (slot.kind == TemplateSlotKind.STICKER) {
            clip.copy(
                id = freshId,
                sourcePath = "",
                sourceDurationMs = chosenSpan,
                inMs = 0L,
                outMs = chosenSpan,
                stickerPath = pick.sourcePath,
                stickerAsset = null,
                stickerAnimated = false,
                vaultOrigin = null,
            )
        } else {
            clip.copy(
                id = freshId,
                sourcePath = pick.sourcePath,
                sourceDurationMs = sourceDuration,
                inMs = 0L,
                outMs = chosenSpan,
                stickerPath = null,
                vaultOrigin = null,
            )
        }
    }

    companion object {
        /**
         * Saves [project] as a template recipe: media clips become slots and
         * all file references (`sourcePath`, imported `stickerPath`,
         * `vaultOrigin`) are cleared. Track order, clip timing, text, styles,
         * animations, keyframes, effects/filters, colour adjust and canvas
         * background are kept.
         */
        fun fromProject(project: Project, name: String = project.name): ProjectTemplate {
            data class Candidate(
                val trackIndex: Int,
                val clipIndex: Int,
                val clip: Clip,
                val kind: TemplateSlotKind,
            )

            val candidates = mutableListOf<Candidate>()
            project.tracks.forEachIndexed { trackIndex, track ->
                track.clips.forEachIndexed clipLoop@{ clipIndex, clip ->
                    val kind = slotKindOf(track, clip) ?: return@clipLoop
                    candidates += Candidate(trackIndex, clipIndex, clip, kind)
                }
            }
            val ordered = candidates.sortedWith(
                compareBy<Candidate> { it.clip.timelineStartMs }
                    .thenBy { it.trackIndex }
                    .thenBy { it.clipIndex },
            )
            val perKind = mutableMapOf<TemplateSlotKind, Int>()
            val slots = ordered.mapIndexed { index, candidate ->
                val n = (perKind[candidate.kind] ?: 0) + 1
                perKind[candidate.kind] = n
                TemplateSlot(
                    id = "slot-${index + 1}",
                    index = index + 1,
                    clipId = candidate.clip.id,
                    kind = candidate.kind,
                    durationMs = candidate.clip.durationMs().coerceAtLeast(1L),
                    label = "${candidate.kind.label} $n",
                )
            }
            val slotAt = ordered.mapIndexed { index, candidate ->
                (candidate.trackIndex to candidate.clipIndex) to slots[index]
            }.toMap()
            val tracks = project.tracks.mapIndexed { trackIndex, track ->
                track.copy(
                    clips = track.clips.mapIndexed { clipIndex, clip ->
                        val slot = slotAt[trackIndex to clipIndex]
                        if (slot != null) sanitizeSlotClip(clip) else sanitizePlainClip(clip)
                    },
                )
            }
            return ProjectTemplate(
                id = project.id,
                name = name,
                description = "来自工程 · ${project.name}",
                builtin = false,
                createdAt = project.createdAt,
                updatedAt = project.updatedAt,
                width = project.width,
                height = project.height,
                fps = project.fps,
                colorAdjust = project.colorAdjust,
                canvasBackground = project.canvasBackground,
                markers = project.markers,
                beatPulse = project.beatPulse,
                originalAudio = project.originalAudio,
                tracks = tracks,
                slots = slots,
            )
        }

        private fun slotKindOf(track: Track, clip: Clip): TemplateSlotKind? = when (track.kind) {
            TrackKind.VIDEO -> TemplateSlotKind.VIDEO
            TrackKind.AUDIO -> TemplateSlotKind.AUDIO
            TrackKind.STICKER ->
                if (clip.stickerAsset.isNullOrBlank() && !clip.stickerPath.isNullOrBlank()) {
                    TemplateSlotKind.STICKER
                } else {
                    null
                }
            TrackKind.TEXT, TrackKind.EFFECT, TrackKind.FILTER -> null
        }

        /** Keeps the source span (so speed/curve still yields the same duration) but drops the path. */
        private fun sanitizeSlotClip(clip: Clip): Clip {
            val span = (clip.outMs - clip.inMs).let { if (it > 0L) it else clip.durationMs() }
                .coerceAtLeast(1L)
            return clip.copy(
                sourcePath = "",
                sourceDurationMs = 0L,
                inMs = 0L,
                outMs = span,
                vaultOrigin = null,
                stickerPath = null,
            )
        }

        private fun sanitizePlainClip(clip: Clip): Clip = clip.copy(
            sourcePath = "",
            sourceDurationMs = 0L,
            stickerPath = null,
            vaultOrigin = null,
        )
    }
}

/**
 * The six built-in local templates (issue #108): 旅行 Vlog / 开箱 / 口播 /
 * 卡点 / 美食 / 日常. Every visual is produced by the existing RenderPlan
 * pipeline from ordinary text/effect/filter/transition/keyframe fields — this
 * catalog only supplies project data, never a second renderer.
 */
object BuiltinTemplates {

    const val TRAVEL_ID = "builtin-travel"
    const val UNBOXING_ID = "builtin-unboxing"
    const val TALK_ID = "builtin-talk"
    const val BEAT_ID = "builtin-beat"
    const val FOOD_ID = "builtin-food"
    const val DAILY_ID = "builtin-daily"

    fun all(): List<ProjectTemplate> = listOf(travel(), unboxing(), talk(), beat(), food(), daily())

    fun find(id: String): ProjectTemplate? = all().firstOrNull { it.id == id }

    private fun template(
        id: String,
        name: String,
        description: String,
        tracks: List<Track>,
        slots: List<TemplateSlot>,
        colorAdjust: ColorAdjust = ColorAdjust(),
        canvasBackground: CanvasBackground = CanvasBackground(),
        markers: List<Marker> = emptyList(),
        beatPulse: Boolean = false,
    ) = ProjectTemplate(
        id = id,
        name = name,
        description = description,
        builtin = true,
        width = 1080,
        height = 1920,
        fps = 30,
        colorAdjust = colorAdjust,
        canvasBackground = canvasBackground,
        markers = markers,
        beatPulse = beatPulse,
        tracks = tracks,
        slots = slots,
    )

    private fun slot(
        id: String,
        index: Int,
        clipId: String,
        kind: TemplateSlotKind,
        durationMs: Long,
        label: String,
    ) = TemplateSlot(id, index, clipId, kind, durationMs, label)

    /**
     * A sanitized visual/audio clip. [timelineDurationMs] is the on-timeline
     * length; [speed] stretches the source span so `durationMs()` still
     * matches the slot duration.
     */
    private fun mediaClip(
        id: String,
        startMs: Long,
        timelineDurationMs: Long,
        speed: Float = 1f,
        transition: Transition? = null,
        transform: Transform = Transform(),
        keyframes: List<Keyframe> = emptyList(),
        volume: Float = 1f,
        fadeInMs: Int = 0,
        fadeOutMs: Int = 0,
        denoise: DenoisePreset? = null,
        voice: VoicePreset? = null,
        beauty: Beauty? = null,
        chromaKey: ChromaKey? = null,
    ): Clip {
        val span = if (speed == 1f) {
            timelineDurationMs
        } else {
            (timelineDurationMs * speed.toDouble()).roundToLong().coerceAtLeast(1L)
        }
        return Clip(
            id = id,
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = span,
            timelineStartMs = startMs,
            speed = speed,
            volume = volume,
            fadeInMs = fadeInMs,
            fadeOutMs = fadeOutMs,
            transform = transform,
            keyframes = keyframes,
            transitionIn = transition,
            denoise = denoise,
            voice = voice,
            beauty = beauty,
            chromaKey = chromaKey,
        )
    }

    private fun textClip(
        id: String,
        text: String,
        startMs: Long,
        durationMs: Long,
        sizePx: Int,
        presetId: String,
        enterAnim: String = TextAnim.NONE,
        exitAnim: String = TextAnim.NONE,
        loopAnim: String = TextAnim.NONE,
        animMs: Int = 450,
        enterEasing: String = TextEasing.EASE_OUT,
        exitEasing: String = TextEasing.EASE_IN,
        transform: Transform = Transform(),
        align: String = "center",
        maxWidthFrac: Float = 0.9f,
    ): Clip {
        val preset = TextPresets.find(presetId)
        val base = TextOverlay(
            text = text,
            sizePx = sizePx,
            enterAnim = TextAnim.enter(enterAnim),
            exitAnim = TextAnim.exit(exitAnim),
            loopAnim = TextAnim.loop(loopAnim),
            animMs = animMs.coerceIn(MIN_TEXT_ANIM_MS, MAX_TEXT_ANIM_MS),
            enterEasing = TextEasing.normalize(enterEasing),
            exitEasing = TextEasing.normalize(exitEasing),
            align = align,
            maxWidthFrac = maxWidthFrac,
        )
        val styled = if (preset != null) TextPresets.apply(preset, base) else base
        return Clip(
            id = id,
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = durationMs,
            timelineStartMs = startMs,
            transform = transform,
            text = styled,
        )
    }

    private fun effectClip(id: String, startMs: Long, durationMs: Long, effectId: String, strength: Float) =
        Clip(
            id = id,
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = durationMs,
            timelineStartMs = startMs,
            effectId = effectId,
            strength = strength.coerceIn(0f, 1f),
        )

    private fun filterClip(id: String, startMs: Long, durationMs: Long, filterId: String, strength: Float) =
        Clip(
            id = id,
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = durationMs,
            timelineStartMs = startMs,
            filterId = filterId,
            strength = strength.coerceIn(0f, 1f),
        )

    private fun travel(): ProjectTemplate {
        val total = 13_500L
        val slots = listOf(
            slot("slot-1", 1, "travel-v1", TemplateSlotKind.VIDEO, 3_000L, "开场远景"),
            slot("slot-2", 2, "travel-v2", TemplateSlotKind.VIDEO, 3_500L, "旅途细节"),
            slot("slot-3", 3, "travel-v3", TemplateSlotKind.VIDEO, 3_000L, "人物/合影"),
            slot("slot-4", 4, "travel-v4", TemplateSlotKind.VIDEO, 4_000L, "收尾空镜"),
        )
        val video = Track(
            id = "travel-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip(
                    id = "travel-v1",
                    startMs = 0L,
                    timelineDurationMs = 3_000L,
                    transform = Transform(scale = 1f),
                    keyframes = listOf(
                        Keyframe(0L, KeyframeEval.SCALE, 1f, TextEasing.EASE_IN_OUT),
                        Keyframe(3_000L, KeyframeEval.SCALE, 1.06f, TextEasing.EASE_IN_OUT),
                    ),
                ),
                mediaClip(
                    id = "travel-v2",
                    startMs = 3_000L,
                    timelineDurationMs = 3_500L,
                    transition = Transition(TransitionKind.DISSOLVE, 400),
                ),
                mediaClip(
                    id = "travel-v3",
                    startMs = 6_500L,
                    timelineDurationMs = 3_000L,
                    transition = Transition(TransitionKind.SLIDE_LEFT, 300),
                ),
                mediaClip(
                    id = "travel-v4",
                    startMs = 9_500L,
                    timelineDurationMs = 4_000L,
                    transition = Transition(TransitionKind.WHITE_FLASH, 400),
                ),
            ),
        )
        val text = Track(
            id = "travel-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "travel-t1",
                    text = "去远方",
                    startMs = 200L,
                    durationMs = 2_400L,
                    sizePx = 84,
                    presetId = "gradient",
                    enterAnim = TextAnim.FADE_IN,
                    exitAnim = TextAnim.FADE,
                    animMs = 500,
                    transform = Transform(y = -0.28f),
                ),
                textClip(
                    id = "travel-t2",
                    text = "DAY 1 · 在路上",
                    startMs = 3_200L,
                    durationMs = 2_600L,
                    sizePx = 42,
                    presetId = "highlight",
                    enterAnim = TextAnim.SLIDE_LEFT,
                    exitAnim = TextAnim.FADE,
                    animMs = 420,
                    transform = Transform(y = 0.30f),
                ),
                textClip(
                    id = "travel-t3",
                    text = "下一站，继续出发",
                    startMs = 9_800L,
                    durationMs = 3_200L,
                    sizePx = 48,
                    presetId = "outline",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.SHRINK,
                    loopAnim = TextAnim.BREATH,
                    animMs = 450,
                    transform = Transform(y = 0.30f),
                ),
            ),
        )
        val filter = Track(
            id = "travel-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("travel-f1", 0L, total, FilterPreset.WARM.name, 0.55f)),
        )
        val effect = Track(
            id = "travel-effect",
            kind = TrackKind.EFFECT,
            name = "特效 1",
            clips = listOf(effectClip("travel-e1", 0L, total, EffectPreset.GRAIN.name, 0.22f)),
        )
        return template(
            id = TRAVEL_ID,
            name = "旅行 Vlog",
            description = "路上风景 · 暖调滤镜、旅行字幕与缓慢推镜",
            tracks = listOf(effect, filter, video, text),
            slots = slots,
            colorAdjust = ColorAdjust(brightness = 4, contrast = 6, saturation = 10, warmth = 14, sharpen = 6),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.GRADIENT,
                gradientStart = 0xFF0F2027.toInt(),
                gradientEnd = 0xFF2C5364.toInt(),
            ),
        )
    }

    private fun unboxing(): ProjectTemplate {
        val total = 10_000L
        val slots = listOf(
            slot("slot-1", 1, "unbox-v1", TemplateSlotKind.VIDEO, 2_000L, "外包装"),
            slot("slot-2", 2, "unbox-v2", TemplateSlotKind.VIDEO, 3_000L, "开箱过程"),
            slot("slot-3", 3, "unbox-v3", TemplateSlotKind.VIDEO, 2_500L, "产品特写"),
            slot("slot-4", 4, "unbox-v4", TemplateSlotKind.VIDEO, 2_500L, "上手体验"),
        )
        val video = Track(
            id = "unbox-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip("unbox-v1", 0L, 2_000L),
                mediaClip(
                    "unbox-v2",
                    2_000L,
                    3_000L,
                    transition = Transition(TransitionKind.FLASH_CUT, 200),
                ),
                mediaClip(
                    "unbox-v3",
                    5_000L,
                    2_500L,
                    transition = Transition(TransitionKind.ZOOM, 350),
                    beauty = Beauty(smooth = 20, whiten = 15, rosy = 10),
                ),
                mediaClip(
                    "unbox-v4",
                    7_500L,
                    2_500L,
                    transition = Transition(TransitionKind.SLIDE_UP, 300),
                ),
            ),
        )
        val text = Track(
            id = "unbox-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "unbox-t1",
                    text = "开箱!",
                    startMs = 100L,
                    durationMs = 1_800L,
                    sizePx = 96,
                    presetId = "comic",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.SHRINK,
                    animMs = 350,
                    transform = Transform(y = -0.28f),
                ),
                textClip(
                    id = "unbox-t2",
                    text = "① 外观细节",
                    startMs = 2_300L,
                    durationMs = 2_400L,
                    sizePx = 44,
                    presetId = "label",
                    enterAnim = TextAnim.SLIDE_RIGHT,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(y = 0.31f),
                ),
                textClip(
                    id = "unbox-t3",
                    text = "② 上手体验",
                    startMs = 5_300L,
                    durationMs = 2_200L,
                    sizePx = 44,
                    presetId = "label",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(y = 0.31f),
                ),
                textClip(
                    id = "unbox-t4",
                    text = "入手价 ¥——",
                    startMs = 7_800L,
                    durationMs = 1_900L,
                    sizePx = 52,
                    presetId = "stamp",
                    enterAnim = TextAnim.BOUNCE,
                    exitAnim = TextAnim.FADE,
                    animMs = 400,
                    transform = Transform(y = 0.28f),
                ),
            ),
        )
        val filter = Track(
            id = "unbox-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("unbox-f1", 0L, total, FilterPreset.VIVID.name, 0.60f)),
        )
        val effect = Track(
            id = "unbox-effect",
            kind = TrackKind.EFFECT,
            name = "特效 1",
            clips = listOf(effectClip("unbox-e1", 2_000L, 3_000L, EffectPreset.SHARPEN.name, 0.45f)),
        )
        return template(
            id = UNBOXING_ID,
            name = "开箱",
            description = "新品开箱 · 快切、特写与卖点标签",
            tracks = listOf(effect, filter, video, text),
            slots = slots,
            colorAdjust = ColorAdjust(brightness = 2, contrast = 8, saturation = 12, sharpen = 10),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.BLUR,
                blurRadius = 32,
            ),
        )
    }

    private fun talk(): ProjectTemplate {
        val total = 13_000L
        val slots = listOf(
            slot("slot-1", 1, "talk-v1", TemplateSlotKind.VIDEO, 4_000L, "开场"),
            slot("slot-2", 2, "talk-v2", TemplateSlotKind.VIDEO, 5_000L, "观点"),
            slot("slot-3", 3, "talk-v3", TemplateSlotKind.VIDEO, 4_000L, "结尾"),
        )
        val video = Track(
            id = "talk-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip(
                    "talk-v1",
                    0L,
                    4_000L,
                    denoise = DenoisePreset.MEDIUM,
                    beauty = Beauty(smooth = 25, whiten = 20, rosy = 15),
                ),
                mediaClip(
                    "talk-v2",
                    4_000L,
                    5_000L,
                    transition = Transition(TransitionKind.DISSOLVE, 300),
                    denoise = DenoisePreset.MEDIUM,
                    beauty = Beauty(smooth = 25, whiten = 20, rosy = 15),
                ),
                mediaClip(
                    "talk-v3",
                    9_000L,
                    4_000L,
                    transition = Transition(TransitionKind.FADE, 400),
                    denoise = DenoisePreset.MEDIUM,
                    beauty = Beauty(smooth = 25, whiten = 20, rosy = 15),
                ),
            ),
        )
        val text = Track(
            id = "talk-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "talk-t1",
                    text = "口播标题",
                    startMs = 200L,
                    durationMs = 1_800L,
                    sizePx = 72,
                    presetId = "outline",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 400,
                    transform = Transform(y = -0.28f),
                ),
                textClip(
                    id = "talk-t2",
                    text = "第一句：先说结论",
                    startMs = 500L,
                    durationMs = 3_000L,
                    sizePx = 46,
                    presetId = "highlight",
                    enterAnim = TextAnim.FADE_IN,
                    exitAnim = TextAnim.FADE,
                    animMs = 300,
                    transform = Transform(y = 0.32f),
                    maxWidthFrac = 0.82f,
                ),
                textClip(
                    id = "talk-t3",
                    text = "第二句：展开原因",
                    startMs = 4_300L,
                    durationMs = 4_200L,
                    sizePx = 46,
                    presetId = "highlight",
                    enterAnim = TextAnim.FADE_IN,
                    exitAnim = TextAnim.FADE,
                    animMs = 300,
                    transform = Transform(y = 0.32f),
                    maxWidthFrac = 0.82f,
                ),
                textClip(
                    id = "talk-t4",
                    text = "记得点赞收藏",
                    startMs = 9_400L,
                    durationMs = 3_000L,
                    sizePx = 50,
                    presetId = "neon",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.SHRINK,
                    loopAnim = TextAnim.BREATH,
                    animMs = 400,
                    transform = Transform(y = 0.30f),
                ),
            ),
        )
        val filter = Track(
            id = "talk-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("talk-f1", 0L, total, FilterPreset.SOFT.name, 0.35f)),
        )
        return template(
            id = TALK_ID,
            name = "口播",
            description = "对镜头说话 · 大字幕条、柔和美颜与降噪",
            tracks = listOf(filter, video, text),
            slots = slots,
            colorAdjust = ColorAdjust(brightness = 3, contrast = 4, saturation = 2),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.SOLID,
                color = 0xFF101418.toInt(),
            ),
        )
    }

    private fun beat(): ProjectTemplate {
        val step = 800L
        val total = step * 4
        val slots = listOf(
            slot("slot-1", 1, "beat-v1", TemplateSlotKind.VIDEO, step, "节拍 1"),
            slot("slot-2", 2, "beat-v2", TemplateSlotKind.VIDEO, step, "节拍 2"),
            slot("slot-3", 3, "beat-v3", TemplateSlotKind.VIDEO, step, "节拍 3"),
            slot("slot-4", 4, "beat-v4", TemplateSlotKind.VIDEO, step, "节拍 4"),
            slot("slot-5", 5, "beat-a1", TemplateSlotKind.AUDIO, total, "BGM"),
        )
        val pulseKeys = listOf(
            Keyframe(0L, KeyframeEval.SCALE, 1f, TextEasing.EASE_OUT),
            Keyframe(600L, KeyframeEval.SCALE, 1.08f, TextEasing.EASE_IN_OUT),
            Keyframe(1_200L, KeyframeEval.SCALE, 1f, TextEasing.EASE_IN),
        )
        val video = Track(
            id = "beat-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip("beat-v1", 0L, step, keyframes = pulseKeys),
                mediaClip(
                    "beat-v2",
                    step,
                    step,
                    speed = 1.5f,
                    transition = Transition(TransitionKind.FLASH_CUT, 200),
                    keyframes = pulseKeys,
                ),
                mediaClip(
                    "beat-v3",
                    step * 2,
                    step,
                    speed = 1.25f,
                    transition = Transition(TransitionKind.WHITE_FLASH, 200),
                    keyframes = pulseKeys,
                ),
                mediaClip(
                    "beat-v4",
                    step * 3,
                    step,
                    transition = Transition(TransitionKind.GLITCH, 200),
                    keyframes = pulseKeys,
                ),
            ),
        )
        val audio = Track(
            id = "beat-audio",
            kind = TrackKind.AUDIO,
            name = "A1",
            clips = listOf(
                mediaClip(
                    id = "beat-a1",
                    startMs = 0L,
                    timelineDurationMs = total,
                    volume = 0.8f,
                    fadeInMs = 100,
                    fadeOutMs = 200,
                ),
            ),
        )
        val text = Track(
            id = "beat-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "beat-t1",
                    text = "跟着节拍",
                    startMs = 0L,
                    durationMs = step,
                    sizePx = 78,
                    presetId = "gradient",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.SHRINK,
                    animMs = 250,
                    transform = Transform(y = -0.25f),
                ),
                textClip(
                    id = "beat-t2",
                    text = "GO!",
                    startMs = step,
                    durationMs = step,
                    sizePx = 92,
                    presetId = "comic",
                    enterAnim = TextAnim.ZOOM,
                    exitAnim = TextAnim.FADE,
                    animMs = 250,
                    transform = Transform(y = 0f),
                ),
                textClip(
                    id = "beat-t3",
                    text = "燃",
                    startMs = step * 3,
                    durationMs = step,
                    sizePx = 110,
                    presetId = "neon",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.SHRINK,
                    loopAnim = TextAnim.SHAKE,
                    animMs = 250,
                    transform = Transform(y = 0f),
                ),
            ),
        )
        val filter = Track(
            id = "beat-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("beat-f1", 0L, total, FilterPreset.COOL.name, 0.55f)),
        )
        val markers = (0 until 4).map { Marker(atMs = it * step, beat = true) }
        return template(
            id = BEAT_ID,
            name = "卡点",
            description = "节奏快切 · 节拍脉冲、闪切转场与 BGM 槽",
            tracks = listOf(filter, video, text, audio),
            slots = slots,
            colorAdjust = ColorAdjust(contrast = 6, saturation = 8),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.SOLID,
                color = 0xFF0B0D12.toInt(),
            ),
            markers = markers,
            beatPulse = true,
        )
    }

    private fun food(): ProjectTemplate {
        val total = 11_000L
        val slots = listOf(
            slot("slot-1", 1, "food-v1", TemplateSlotKind.VIDEO, 2_500L, "食材"),
            slot("slot-2", 2, "food-v2", TemplateSlotKind.VIDEO, 3_000L, "下锅"),
            slot("slot-3", 3, "food-v3", TemplateSlotKind.VIDEO, 3_000L, "特写"),
            slot("slot-4", 4, "food-v4", TemplateSlotKind.VIDEO, 2_500L, "成品"),
        )
        val video = Track(
            id = "food-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip("food-v1", 0L, 2_500L),
                mediaClip(
                    "food-v2",
                    2_500L,
                    3_000L,
                    transition = Transition(TransitionKind.DISSOLVE, 400),
                ),
                mediaClip(
                    "food-v3",
                    5_500L,
                    3_000L,
                    transition = Transition(TransitionKind.CIRCLE, 300),
                    keyframes = listOf(
                        Keyframe(0L, KeyframeEval.SCALE, 1f, TextEasing.EASE_IN_OUT),
                        Keyframe(3_000L, KeyframeEval.SCALE, 1.08f, TextEasing.EASE_IN_OUT),
                    ),
                ),
                mediaClip(
                    "food-v4",
                    8_500L,
                    2_500L,
                    transition = Transition(TransitionKind.ZOOM, 350),
                ),
            ),
        )
        val text = Track(
            id = "food-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "food-t1",
                    text = "今日食谱",
                    startMs = 150L,
                    durationMs = 2_100L,
                    sizePx = 76,
                    presetId = "gold",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 400,
                    transform = Transform(y = -0.28f),
                ),
                textClip(
                    id = "food-t2",
                    text = "① 准备食材",
                    startMs = 2_700L,
                    durationMs = 2_600L,
                    sizePx = 44,
                    presetId = "highlight",
                    enterAnim = TextAnim.SLIDE_RIGHT,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(y = 0.31f),
                ),
                textClip(
                    id = "food-t3",
                    text = "② 下锅翻炒",
                    startMs = 5_700L,
                    durationMs = 2_600L,
                    sizePx = 44,
                    presetId = "highlight",
                    enterAnim = TextAnim.SLIDE_RIGHT,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(y = 0.31f),
                ),
                textClip(
                    id = "food-t4",
                    text = "③ 出锅摆盘",
                    startMs = 8_700L,
                    durationMs = 2_100L,
                    sizePx = 44,
                    presetId = "highlight",
                    enterAnim = TextAnim.SLIDE_RIGHT,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(y = 0.31f),
                ),
            ),
        )
        val filter = Track(
            id = "food-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("food-f1", 0L, total, FilterPreset.WARM.name, 0.70f)),
        )
        val effect = Track(
            id = "food-effect",
            kind = TrackKind.EFFECT,
            name = "特效 1",
            clips = listOf(effectClip("food-e1", 2_500L, 6_000L, EffectPreset.GLOW.name, 0.30f)),
        )
        return template(
            id = FOOD_ID,
            name = "美食",
            description = "美食记录 · 暖色调、近景慢推与步骤字幕",
            tracks = listOf(effect, filter, video, text),
            slots = slots,
            colorAdjust = ColorAdjust(brightness = 3, contrast = 5, saturation = 15, warmth = 18, sharpen = 8),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.GRADIENT,
                gradientStart = 0xFF3A1C0F.toInt(),
                gradientEnd = 0xFF7A3E1D.toInt(),
            ),
        )
    }

    private fun daily(): ProjectTemplate {
        val total = 10_000L
        val slots = listOf(
            slot("slot-1", 1, "daily-v1", TemplateSlotKind.VIDEO, 2_500L, "清晨"),
            slot("slot-2", 2, "daily-v2", TemplateSlotKind.VIDEO, 2_500L, "午后"),
            slot("slot-3", 3, "daily-v3", TemplateSlotKind.VIDEO, 2_500L, "傍晚"),
            slot("slot-4", 4, "daily-v4", TemplateSlotKind.VIDEO, 2_500L, "夜晚"),
        )
        val video = Track(
            id = "daily-video",
            kind = TrackKind.VIDEO,
            name = "V1",
            clips = listOf(
                mediaClip("daily-v1", 0L, 2_500L),
                mediaClip(
                    "daily-v2",
                    2_500L,
                    2_500L,
                    transition = Transition(TransitionKind.DISSOLVE, 300),
                ),
                mediaClip(
                    "daily-v3",
                    5_000L,
                    2_500L,
                    transition = Transition(TransitionKind.SLIDE_UP, 250),
                ),
                mediaClip(
                    "daily-v4",
                    7_500L,
                    2_500L,
                    transition = Transition(TransitionKind.FADE, 300),
                ),
            ),
        )
        val text = Track(
            id = "daily-text",
            kind = TrackKind.TEXT,
            name = "文字 1",
            clips = listOf(
                textClip(
                    id = "daily-t1",
                    text = "平凡的一天",
                    startMs = 150L,
                    durationMs = 2_000L,
                    sizePx = 72,
                    presetId = "film",
                    enterAnim = TextAnim.POP,
                    exitAnim = TextAnim.FADE,
                    animMs = 400,
                    transform = Transform(y = -0.27f),
                ),
                textClip(
                    id = "daily-t2",
                    text = "08:00 清晨",
                    startMs = 400L,
                    durationMs = 1_900L,
                    sizePx = 38,
                    presetId = "label",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(x = -0.22f, y = 0.32f),
                    align = "left",
                    maxWidthFrac = 0.72f,
                ),
                textClip(
                    id = "daily-t3",
                    text = "14:00 午后",
                    startMs = 2_900L,
                    durationMs = 1_900L,
                    sizePx = 38,
                    presetId = "label",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(x = -0.22f, y = 0.32f),
                    align = "left",
                    maxWidthFrac = 0.72f,
                ),
                textClip(
                    id = "daily-t4",
                    text = "18:30 傍晚",
                    startMs = 5_400L,
                    durationMs = 1_900L,
                    sizePx = 38,
                    presetId = "label",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(x = -0.22f, y = 0.32f),
                    align = "left",
                    maxWidthFrac = 0.72f,
                ),
                textClip(
                    id = "daily-t5",
                    text = "22:00 夜晚",
                    startMs = 7_900L,
                    durationMs = 1_900L,
                    sizePx = 38,
                    presetId = "label",
                    enterAnim = TextAnim.RISE,
                    exitAnim = TextAnim.FADE,
                    animMs = 350,
                    transform = Transform(x = -0.22f, y = 0.32f),
                    align = "left",
                    maxWidthFrac = 0.72f,
                ),
            ),
        )
        val filter = Track(
            id = "daily-filter",
            kind = TrackKind.FILTER,
            name = "滤镜 1",
            clips = listOf(filterClip("daily-f1", 0L, total, FilterPreset.FILM.name, 0.45f)),
        )
        val effect = Track(
            id = "daily-effect",
            kind = TrackKind.EFFECT,
            name = "特效 1",
            clips = listOf(effectClip("daily-e1", 0L, total, EffectPreset.GRAIN.name, 0.20f)),
        )
        return template(
            id = DAILY_ID,
            name = "日常",
            description = "生活碎片 · 轻快拼接、柔和文字与轻胶片感",
            tracks = listOf(effect, filter, video, text),
            slots = slots,
            colorAdjust = ColorAdjust(brightness = 5, contrast = 3, saturation = -4, warmth = 6),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.BLUR,
                blurRadius = 24,
            ),
        )
    }
}
