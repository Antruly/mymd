package com.mymd.app.model

import kotlin.math.min

/** Shortest and longest transition the editor accepts (EDITOR-SPEC §9). */
const val MIN_TRANSITION_MS = 200
const val MAX_TRANSITION_MS = 2_000
const val DEFAULT_TRANSITION_MS = 500

/** The transition kinds offered at a clip join (issues #16 and #100). */
object TransitionKind {
    const val DISSOLVE = "DISSOLVE"
    const val FADE = "FADE"
    const val WHITE_FLASH = "WHITE_FLASH"
    const val SLIDE_LEFT = "SLIDE_LEFT"
    const val SLIDE_RIGHT = "SLIDE_RIGHT"
    const val SLIDE_UP = "SLIDE_UP"
    const val SLIDE_DOWN = "SLIDE_DOWN"
    const val ZOOM = "ZOOM"
    const val ZOOM_OUT = "ZOOM_OUT"
    const val ROTATE = "ROTATE"
    const val BLUR = "BLUR"
    const val GLITCH = "GLITCH"
    const val FLASH_CUT = "FLASH_CUT"
    const val ERASE = "ERASE"
    const val CIRCLE = "CIRCLE"
    const val DIAMOND = "DIAMOND"
    const val PAGE_FLIP = "PAGE_FLIP"
    const val PIXEL_DISSOLVE = "PIXEL_DISSOLVE"
    const val SHAKE = "SHAKE"
    const val STRETCH = "STRETCH"

    /** Picker order: the 20 local GL transitions of issue #100. */
    val ALL = listOf(
        DISSOLVE,
        FADE,
        WHITE_FLASH,
        SLIDE_LEFT,
        SLIDE_RIGHT,
        SLIDE_UP,
        SLIDE_DOWN,
        ZOOM,
        ZOOM_OUT,
        ROTATE,
        BLUR,
        GLITCH,
        FLASH_CUT,
        ERASE,
        CIRCLE,
        DIAMOND,
        PAGE_FLIP,
        PIXEL_DISSOLVE,
        SHAKE,
        STRETCH,
    )

    fun isValid(kind: String): Boolean = kind in ALL

    /** Chinese label for the picker and the join badge. */
    fun label(kind: String): String = when (kind) {
        DISSOLVE -> "叠化"
        FADE -> "黑场"
        WHITE_FLASH -> "白闪"
        SLIDE_LEFT -> "左推移"
        SLIDE_RIGHT -> "右推移"
        SLIDE_UP -> "上推移"
        SLIDE_DOWN -> "下推移"
        ZOOM -> "放大"
        ZOOM_OUT -> "缩小"
        ROTATE -> "旋转"
        BLUR -> "模糊"
        GLITCH -> "故障"
        FLASH_CUT -> "闪切"
        ERASE -> "擦除"
        CIRCLE -> "圆形"
        DIAMOND -> "菱形"
        PAGE_FLIP -> "翻页"
        PIXEL_DISSOLVE -> "溶解"
        SHAKE -> "抖动"
        STRETCH -> "拉伸"
        else -> "叠化"
    }

    /** Short label used on the small join badge. */
    fun shortLabel(kind: String): String = when (kind) {
        DISSOLVE -> "叠"
        FADE -> "黑"
        WHITE_FLASH -> "白"
        SLIDE_LEFT -> "左"
        SLIDE_RIGHT -> "右"
        SLIDE_UP -> "上"
        SLIDE_DOWN -> "下"
        ZOOM -> "大"
        ZOOM_OUT -> "小"
        ROTATE -> "旋"
        BLUR -> "模"
        GLITCH -> "障"
        FLASH_CUT -> "闪"
        ERASE -> "擦"
        CIRCLE -> "圆"
        DIAMOND -> "菱"
        PAGE_FLIP -> "翻"
        PIXEL_DISSOLVE -> "溶"
        SHAKE -> "抖"
        STRETCH -> "拉"
        else -> "叠"
    }

    /**
     * Shader selector for the single GL transition pass (issue #100). Every
     * kind has its own branch driven by progress 0..1; preview and GL export
     * bind the same id from the RenderPlan.
     */
    fun shaderId(kind: String): Int = when (kind) {
        DISSOLVE -> 0
        FADE -> 1
        WHITE_FLASH -> 2
        SLIDE_LEFT -> 3
        SLIDE_RIGHT -> 4
        SLIDE_UP -> 5
        SLIDE_DOWN -> 6
        ZOOM -> 7
        ZOOM_OUT -> 8
        ROTATE -> 9
        BLUR -> 10
        GLITCH -> 11
        FLASH_CUT -> 12
        ERASE -> 13
        CIRCLE -> 14
        DIAMOND -> 15
        PAGE_FLIP -> 16
        PIXEL_DISSOLVE -> 17
        SHAKE -> 18
        STRETCH -> 19
        else -> 0
    }

    /**
     * Legacy ffmpeg `xfade` name kept for the pure compatibility plan builder.
     * The compatibility exporter refuses transition projects instead of
     * approximating the GL transitions (issue #100: ffmpeg 无权近似).
     */
    fun xfadeName(kind: String): String = when (kind) {
        FADE -> "fade"
        DISSOLVE -> "dissolve"
        SLIDE_LEFT -> "slideleft"
        SLIDE_RIGHT -> "slideright"
        SLIDE_UP -> "slideup"
        SLIDE_DOWN -> "slidedown"
        ZOOM -> "zoomin"
        else -> "dissolve"
    }
}

/** A transition into a clip: it blends the previous clip with this one. */
data class Transition(
    val kind: String = TransitionKind.DISSOLVE,
    val durationMs: Int = DEFAULT_TRANSITION_MS,
)

/**
 * The overlap of one transition between [prev] and [next], in **effective**
 * timeline milliseconds. The overlap consumes the last [durationMs] of
 * [prev]'s effective placement and starts at the effective start of [next],
 * so a project with transitions is shorter than the sum of its clips by
 * exactly the overlap durations (issue #16).
 */
data class TransitionOverlap(
    val prev: Clip,
    val next: Clip,
    val transition: Transition,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = endMs - startMs

    /** 0 at the first blended frame, 1 at the last one. */
    fun progressAt(timelineMs: Long): Float {
        if (durationMs <= 0L) return 1f
        return ((timelineMs - startMs).toFloat() / durationMs).coerceIn(0f, 1f)
    }
}

/** One clip placed with its transitions applied, in effective timeline time. */
data class EffectiveClip(val clip: Clip, val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/** Effective placement of a whole track: clips, overlaps and the total end. */
data class TransitionLayout(
    val clips: List<EffectiveClip>,
    val overlaps: List<TransitionOverlap>,
) {
    val endMs: Long = clips.maxOfOrNull { it.endMs } ?: 0L

    /** Effective placement of [clipId], if present. */
    fun clipOf(clipId: String): EffectiveClip? = clips.firstOrNull { it.clip.id == clipId }

    /** The first effective clip covering [timelineMs], half-open on the end. */
    fun clipAt(timelineMs: Long): EffectiveClip? =
        // Inside an overlap both clips cover the moment; the incoming one is
        // the picture being blended in, so it is reported as current.
        overlapAt(timelineMs)?.nextEffective
            ?: clips.firstOrNull { timelineMs >= it.startMs && timelineMs < it.endMs }

    /**
     * The effective clip that is "current" at [timelineMs]: during an overlap
     * the incoming clip wins, because the compositor shows it blending in.
     */
    fun currentAt(timelineMs: Long): EffectiveClip? =
        overlapAt(timelineMs)?.nextEffective ?: clipAt(timelineMs)

    /** The overlap containing [timelineMs], or null outside every window. */
    fun overlapAt(timelineMs: Long): TransitionOverlapView? {
        val overlap = overlaps.firstOrNull {
            timelineMs >= it.startMs && timelineMs < it.endMs
        } ?: return null
        val prevEnd = clipOf(overlap.prev.id) ?: return null
        val next = clipOf(overlap.next.id) ?: return null
        return TransitionOverlapView(overlap, prevEnd, next)
    }
}

/** An overlap joined with the effective placements of both clips. */
data class TransitionOverlapView(
    val overlap: TransitionOverlap,
    val prevEffective: EffectiveClip,
    val nextEffective: EffectiveClip,
) {
    val prev: Clip get() = overlap.prev
    val next: Clip get() = overlap.next
    val transition: Transition get() = overlap.transition
    val startMs: Long get() = overlap.startMs
    val endMs: Long get() = overlap.endMs
    fun progressAt(timelineMs: Long): Float = overlap.progressAt(timelineMs)
}

/**
 * Pure timing rules for clip transitions (EDITOR-SPEC §9, issue #16).
 *
 * A transition lives on the *incoming* clip and only applies when the two
 * clips touch: `next.timelineStartMs == prev.endMs()`. Its duration is
 * 200–2000 ms and at most half of the shorter neighbour. When it applies, the
 * incoming clip starts [durationMs] earlier than its nominal position, so the
 * project length shrinks by that amount; preview and export both read the same
 * [layout] so they stay in step.
 */
object TransitionWindow {

    /** Longest transition the two neighbours can support, 0 when impossible. */
    fun maxDurationMs(prev: Clip, next: Clip): Int {
        val shorter = min(prev.durationMs(), next.durationMs())
        return min(MAX_TRANSITION_MS.toLong(), shorter / 2L).toInt().coerceAtLeast(0)
    }

    /** Clamps [requestedMs] into the legal range, or null when it cannot fit. */
    fun clampDurationMs(prev: Clip, next: Clip, requestedMs: Int): Int? {
        val max = maxDurationMs(prev, next)
        if (max < MIN_TRANSITION_MS) return null
        return requestedMs.coerceIn(MIN_TRANSITION_MS, max)
    }

    /**
     * Clamps both the kind and the duration. Returns null when the neighbours
     * are too short for any transition (the caller toasts that).
     */
    fun clamp(prev: Clip, next: Clip, transition: Transition): Transition? {
        val duration = clampDurationMs(prev, next, transition.durationMs) ?: return null
        val kind = if (TransitionKind.isValid(transition.kind)) {
            transition.kind
        } else {
            TransitionKind.DISSOLVE
        }
        return Transition(kind, duration)
    }

    /** The two clips touch on the timeline (a real join, not a gap). */
    fun isAdjacent(prev: Clip, next: Clip): Boolean =
        next.timelineStartMs == prev.endMs()

    /**
     * The overlap this transition occupies, or null when it is not applicable:
     * the clips do not touch, the kind is unknown, or the duration falls
     * outside `[MIN_TRANSITION_MS, MAX_TRANSITION_MS]` or above half of the
     * shorter clip (spec §9).
     *
     * The window ends at `prev.endMs()`, which is also where the incoming clip
     * effectively starts once transitions are applied.
     */
    fun overlapFor(prev: Clip, next: Clip, transition: Transition?): TransitionOverlap? {
        if (transition == null || !TransitionKind.isValid(transition.kind)) return null
        if (!isAdjacent(prev, next)) return null
        val duration = transition.durationMs
        if (duration < MIN_TRANSITION_MS || duration > MAX_TRANSITION_MS) return null
        if (duration > maxDurationMs(prev, next)) return null
        val end = next.timelineStartMs
        val start = end - duration
        if (start < prev.timelineStartMs) return null
        return TransitionOverlap(prev, next, transition, start, end)
    }

    /** Valid overlap duration for the incoming clip, 0 when none applies. */
    fun validOverlapMs(prev: Clip, next: Clip, transition: Transition?): Long =
        overlapFor(prev, next, transition)?.durationMs ?: 0L

    /** Every applicable overlap in nominal timeline order. */
    fun overlapsOf(clips: List<Clip>): List<TransitionOverlap> {
        val sorted = clips.sortedBy { it.timelineStartMs }
        val result = mutableListOf<TransitionOverlap>()
        for (index in 1 until sorted.size) {
            val prev = sorted[index - 1]
            val next = sorted[index]
            overlapFor(prev, next, next.transitionIn)?.let { result += it }
        }
        return result
    }

    /**
     * Places [clips] after applying every transition: each incoming clip (and
     * everything after it) moves left by the overlap size. Returns the
     * effective placements plus the overlap windows in effective time.
     */
    fun layout(clips: List<Clip>): TransitionLayout {
        val sorted = clips.sortedBy { it.timelineStartMs }
        val placed = mutableListOf<EffectiveClip>()
        val overlaps = mutableListOf<TransitionOverlap>()
        var shift = 0L
        sorted.forEachIndexed { index, clip ->
            val prev = if (index > 0) sorted[index - 1] else null
            val overlap = if (prev != null) {
                overlapFor(prev, clip, clip.transitionIn)
            } else {
                null
            }
            if (overlap != null) shift += overlap.durationMs
            val start = (clip.timelineStartMs - shift).coerceAtLeast(0L)
            val end = start + clip.durationMs()
            placed += EffectiveClip(clip, start, end)
            if (overlap != null) {
                overlaps += overlap.copy(
                    startMs = start,
                    endMs = start + overlap.durationMs,
                )
            }
        }
        return TransitionLayout(placed, overlaps)
    }

    /** Effective start of the [index]-th clip after transitions. */
    fun effectiveStartMs(clips: List<Clip>, index: Int): Long =
        layout(clips).clips.getOrNull(index)?.startMs ?: 0L

    /**
     * The project length after transitions: the clip sum minus every overlap.
     * With chained transitions each one removes its own duration, so two 500 ms
     * dissolves over 9 s of clips leave 8 s.
     */
    fun totalDurationMs(clips: List<Clip>): Long {
        val sorted = clips.sortedBy { it.timelineStartMs }
        val summed = sorted.sumOf { it.durationMs() }
        val overlaps = layout(sorted).overlaps.sumOf { it.endMs - it.startMs }
        return (summed - overlaps).coerceAtLeast(0L)
    }
}

/** Project length with every track's transitions applied. */
fun Project.effectiveDurationMs(): Long = tracks.maxOfOrNull { track ->
    val sorted = track.clips.sortedBy { it.timelineStartMs }
    if (sorted.isEmpty()) {
        0L
    } else {
        val layout = TransitionWindow.layout(sorted)
        (layout.endMs).coerceAtLeast(0L)
    }
} ?: 0L

/** Base video track's transition layout (transitions only apply to VIDEO). */
fun Project.videoTransitionLayout(): TransitionLayout =
    TransitionWindow.layout(videoClips())

/**
 * The transition of the base video track containing [positionMs], if any.
 * The preview's ExoPlayer fallback uses this to approximate the blend
 * (issue #16).
 */
fun Project.videoTransitionAt(positionMs: Long): TransitionOverlapView? =
    videoTransitionLayout().overlapAt(positionMs)

/** Effective start of [clipId] on its track after transitions, or null. */
fun Project.effectiveStartOf(clipId: String): Long? {
    val track = trackOf(clipId) ?: return null
    val layout = TransitionWindow.layout(track.clips)
    return layout.clipOf(clipId)?.startMs
}

/** A track's clips placed after transitions, in effective timeline time. */
fun Track.effectiveClips(): List<EffectiveClip> = TransitionWindow.layout(clips).clips

/** Effective placement of [clipId] on this track, or null. */
fun Track.effectiveClipOf(clipId: String): EffectiveClip? =
    if (clips.isEmpty()) null else TransitionWindow.layout(clips).clipOf(clipId)
