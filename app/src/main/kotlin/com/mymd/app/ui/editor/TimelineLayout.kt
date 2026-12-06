package com.mymd.app.ui.editor

import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import kotlin.math.abs

/**
 * One fixed vertical band of the one-screen editor layout (#90). Heights are
 * dp at the default font scale; the doc's plan is header 48, preview 300
 * (elastic), transport 44, timeline 280 (elastic) and tool row 56 inside
 * [EDITOR_BOTTOM_INSET_DP] of gesture-bar clearance.
 *
 * Kept free of Android and Compose imports so `testDebugUnitTest` checks the
 * clamping rules on the JVM.
 */
object EditorLayout {
    const val HEADER_DP = 48
    const val PREVIEW_MIN_DP = 240
    const val PREVIEW_MAX_DP = 340
    const val PREVIEW_PREFERRED_DP = 300
    const val TRANSPORT_DP = 44
    const val TIMELINE_MIN_DP = 220
    const val TIMELINE_PREFERRED_DP = 280
    const val TIMELINE_MAX_DP = 380
    const val TOOL_ROW_DP = 56
    const val BOTTOM_INSET_DP = 24
    const val RULER_DP = 24

    /** Portrait track header column: three 24 dp icons plus the kind and name. */
    const val TRACK_HEADER_DP = 72

    // Landscape column split (doc rule 4: preview ~60 % on the left).
    private const val LANDSCAPE_PREVIEW_SHARE = 0.62f
    private const val LANDSCAPE_TOOL_RAIL_MIN_DP = 64
    private const val LANDSCAPE_TOOL_RAIL_MAX_DP = 80
    private const val LANDSCAPE_PREVIEW_MIN_DP = 280

    /** Rows a 280 dp timeline shows: ruler + four 56 dp lanes + gaps. */
    const val VISIBLE_TRACK_ROWS = 4

    /** Letterbox height for a [contentAspect] (w/h) inside [availableDp] high, [widthDp] wide. */
    fun letterboxHeightDp(widthDp: Float, heightDp: Float, contentAspect: Float): Float {
        if (widthDp <= 0f || heightDp <= 0f || contentAspect <= 0f) return 0f
        return (widthDp / contentAspect).coerceAtMost(heightDp)
    }

    /**
     * Resting preview height. The picture is letterboxed into the band, so a
     * tall band with a 16:9 project still shows a 16:9 picture; the band only
     * has to be big enough for the picture. Clamped to the doc's 240–340 dp.
     */
    fun previewHeightDp(
        widthDp: Float,
        contentAspect: Float,
        preferredDp: Float = PREVIEW_PREFERRED_DP.toFloat(),
    ): Float =
        letterboxHeightDp(widthDp, Float.MAX_VALUE, contentAspect)
            .coerceIn(PREVIEW_MIN_DP.toFloat(), PREVIEW_MAX_DP.toFloat())
            .coerceAtMost(preferredDp.coerceAtLeast(PREVIEW_MIN_DP.toFloat()))

    /**
     * Timeline height for the window. It is fixed at the preferred 280 dp
     * only while every band plus its own minimum still fit above it; the
     * stretch range is spent on extra window height, never on pushing the
     * tool row out of the window.
     */
    fun timelineHeightDp(
        windowHeightDp: Float,
        chromeDp: Float,
        preferredDp: Float = TIMELINE_PREFERRED_DP.toFloat(),
        minDp: Float = TIMELINE_MIN_DP.toFloat(),
    ): Float {
        val slack = windowHeightDp - chromeDp - preferredDp
        val stretch = (slack * 0.5f).coerceIn(0f, (TIMELINE_MAX_DP.toFloat() - preferredDp))
        val shrink = (chromeDp + preferredDp - windowHeightDp).coerceAtLeast(0f)
        return (preferredDp + stretch - shrink)
            .coerceIn(minDp, TIMELINE_MAX_DP.toFloat())
    }

    /** Width of the landscape tool rail; the preview takes the remaining [widthDp] share. */
    fun landscapeSplitDp(widthDp: Float): Pair<Float, Float> {
        val preview = (widthDp * LANDSCAPE_PREVIEW_SHARE)
            .coerceAtMost(widthDp - LANDSCAPE_TOOL_RAIL_MIN_DP.toFloat())
            .coerceAtLeast(LANDSCAPE_PREVIEW_MIN_DP.toFloat().coerceAtMost(widthDp))
        val rail = (widthDp - preview).coerceIn(
            LANDSCAPE_TOOL_RAIL_MIN_DP.toFloat(),
            LANDSCAPE_TOOL_RAIL_MAX_DP.toFloat(),
        )
        return preview to rail
    }

    /**
     * Laned rows for a track list. Height follows the kind: 56 dp for video
     * (the filmstrip needs the height) and 40 dp for text, sticker and audio.
     * `大触控模式` adds 8 dp to every lane (EDITOR-SPEC §16).
     *
     * Offsets are the lane tops in strip-local content coordinates (below the
     * ruler). The gap is the 4 dp separation the strip draws between lanes.
     */
    fun laneLayout(
        kinds: List<TrackKindLike>,
        largeTouch: Boolean = false,
        gapDp: Float = 4f,
    ): LaneLayout {
        val heights = kinds.map { kindHeightDp(it, largeTouch) }
        val tops = FloatArray(heights.size)
        var cursor = 0f
        heights.forEachIndexed { index, height ->
            tops[index] = cursor
            cursor += height + gapDp
        }
        return LaneLayout(
            topsDp = tops,
            heightsDp = heights.toFloatArray(),
            totalDp = (cursor - if (heights.isEmpty()) 0f else gapDp).coerceAtLeast(0f),
            gapDp = gapDp,
        )
    }

    fun kindHeightDp(kind: TrackKindLike, largeTouch: Boolean = false): Float {
        val base = if (kind == TrackKindLike.VIDEO) 56f else 40f
        return if (largeTouch) base + 8f else base
    }

    /** Lane index whose bounds contain [yDp] in content space, or null in a gap. */
    fun rowAt(layout: LaneLayout?, yDp: Float): Int? {
        if (layout == null || yDp < 0f) return null
        var low = 0
        var high = layout.topsDp.size - 1
        var found: Int? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            val top = layout.topsDp[mid]
            val bottom = top + layout.heightsDp[mid]
            when {
                yDp < top -> high = mid - 1
                yDp >= bottom -> low = mid + 1
                else -> {
                    found = mid
                    break
                }
            }
        }
        return found
    }

    /** Top of lane [row] in content space, clamped into the track list. */
    fun laneTopDp(layout: LaneLayout, row: Int): Float {
        if (layout.topsDp.isEmpty()) return 0f
        return layout.topsDp[row.coerceIn(0, layout.topsDp.lastIndex)]
    }

    /** Nearest row edge (0..n) to [yDp] when dragging a header to reorder. */
    fun nearestRowBoundary(layout: LaneLayout, yDp: Float): Int {
        if (layout.topsDp.isEmpty()) return 0
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (row in layout.topsDp.indices) {
            val distance = abs(yDp - layout.topsDp[row])
            if (distance < bestDistance) {
                bestDistance = distance
                best = row
            }
        }
        val afterLast = abs(yDp - layout.totalDp)
        return if (afterLast < bestDistance) layout.topsDp.size else best
    }
}

/** Track kinds the layout needs to size, mirrored without depending on the model. */
enum class TrackKindLike { VIDEO, TEXT, STICKER, AUDIO, EFFECT, FILTER }

/** Sizes the lanes of a real project track list. */
internal fun laneLayoutOf(tracks: List<Track>, largeTouch: Boolean = false): LaneLayout =
    EditorLayout.laneLayout(
        kinds = tracks.map { track ->
            when (track.kind) {
                TrackKind.VIDEO -> TrackKindLike.VIDEO
                TrackKind.TEXT -> TrackKindLike.TEXT
                TrackKind.STICKER -> TrackKindLike.STICKER
                TrackKind.AUDIO -> TrackKindLike.AUDIO
                TrackKind.EFFECT -> TrackKindLike.EFFECT
                TrackKind.FILTER -> TrackKindLike.FILTER
            }
        },
        largeTouch = largeTouch,
    )

/** Immutable lane geometry for one project track list. */
data class LaneLayout(
    val topsDp: FloatArray,
    val heightsDp: FloatArray,
    val totalDp: Float,
    val gapDp: Float,
) {
    val count: Int get() = topsDp.size

    fun bottomDp(row: Int): Float = topsDp[row] + heightsDp[row]

    /** Visible height consumed by rows fully or partly inside [scrollDp]..[scrollDp]+[viewportDp]. */
    fun visibleRows(scrollDp: Float, viewportDp: Float): Int =
        (0 until count).count { row ->
            bottomDp(row) > scrollDp && topsDp[row] < scrollDp + viewportDp
        }

    /** Pixel offset of the last row that still keeps [viewportDp] filled. */
    fun maxScrollDp(viewportDp: Float): Float = (totalDp - viewportDp).coerceAtLeast(0f)

    override fun equals(other: Any?): Boolean =
        other is LaneLayout &&
            topsDp.contentEquals(other.topsDp) &&
            heightsDp.contentEquals(other.heightsDp) &&
            totalDp == other.totalDp &&
            gapDp == other.gapDp

    override fun hashCode(): Int {
        var result = topsDp.contentHashCode()
        result = 31 * result + heightsDp.contentHashCode()
        result = 31 * result + totalDp.hashCode()
        result = 31 * result + gapDp.hashCode()
        return result
    }
}