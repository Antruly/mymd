package com.mymd.app.render

import com.mymd.app.model.TransitionKind
import com.mymd.app.model.TransitionOverlap

/**
 * One frame of a transition, expressed as GL state rather than pixels
 * (EDITOR-SPEC §9, issue #16).
 *
 * [progress] runs 0..1 over the overlap. [incomingAlpha] is the alpha of the
 * incoming clip when the outgoing one is drawn first; [outgoingAlpha] takes
 * the complementary role for slide/zoom, where the outgoing picture stays
 * fully opaque and is pushed or scaled out of frame. [incomingOffset] /
 * [outgoingOffset] are UV offsets in 0..1 of the frame (positive x = right),
 * [outgoingScale] scales the outgoing quad about the frame centre, and
 * [blackAlpha] is the fade-through-black overlay for [TransitionKind.FADE].
 *
 * Pure Kotlin so the blend curve is unit-tested on the JVM and used by the GL
 * preview for both the incoming and outgoing layers.
 */
data class TransitionFrame(
    val kind: String,
    val progress: Float,
    val outgoingAlpha: Float,
    val incomingAlpha: Float,
    val outgoingOffsetX: Float,
    val outgoingOffsetY: Float,
    val incomingOffsetX: Float,
    val incomingOffsetY: Float,
    val outgoingScale: Float,
    val incomingScale: Float,
    val blackAlpha: Float,
) {
    val isFade: Boolean get() = kind == TransitionKind.FADE
}

object TransitionBlend {

    /**
     * The GL state at [timelineMs] inside [overlap]. Outside the window the
     * incoming clip is fully visible and the outgoing one hidden.
     */
    fun frameAt(overlap: TransitionOverlap, timelineMs: Long): TransitionFrame {
        val progress = overlap.progressAt(timelineMs)
        return frame(overlap.transition.kind, progress)
    }

    /** [frameAt] for an already-computed [progress] in 0..1. */
    fun frame(kind: String, progress: Float): TransitionFrame {
        val p = progress.coerceIn(0f, 1f)
        return when (kind) {
            // Fade through black: a black quad ramps up over the outgoing
            // picture and back down over the incoming one. Both textures stay
            // opaque; the black overlay (drawn last) does the fading.
            TransitionKind.FADE -> TransitionFrame(
                kind = kind,
                progress = p,
                outgoingAlpha = 1f,
                incomingAlpha = 1f,
                outgoingOffsetX = 0f,
                outgoingOffsetY = 0f,
                incomingOffsetX = 0f,
                incomingOffsetY = 0f,
                outgoingScale = 1f,
                incomingScale = 1f,
                blackAlpha = 1f - kotlin.math.abs(2f * p - 1f),
            )
            TransitionKind.DISSOLVE -> TransitionFrame(
                kind = kind,
                progress = p,
                outgoingAlpha = 1f,
                incomingAlpha = p,
                outgoingOffsetX = 0f,
                outgoingOffsetY = 0f,
                incomingOffsetX = 0f,
                incomingOffsetY = 0f,
                outgoingScale = 1f,
                incomingScale = 1f,
                blackAlpha = 0f,
            )
            // Slides: both pictures stay opaque and travel together. The
            // incoming one enters from the named edge while the outgoing one
            // leaves through the opposite edge.
            TransitionKind.SLIDE_LEFT -> slide(kind, p, dx = -1f, dy = 0f)
            TransitionKind.SLIDE_RIGHT -> slide(kind, p, dx = 1f, dy = 0f)
            // NDC y grows upwards, so "up" is +y and "down" is −y here.
            TransitionKind.SLIDE_UP -> slide(kind, p, dx = 0f, dy = 1f)
            TransitionKind.SLIDE_DOWN -> slide(kind, p, dx = 0f, dy = -1f)
            // Zoom: the outgoing picture scales up and fades out while the
            // incoming one settles from a slightly larger scale.
            TransitionKind.ZOOM -> TransitionFrame(
                kind = kind,
                progress = p,
                outgoingAlpha = 1f - p,
                incomingAlpha = p,
                outgoingOffsetX = 0f,
                outgoingOffsetY = 0f,
                incomingOffsetX = 0f,
                incomingOffsetY = 0f,
                outgoingScale = 1f + 0.35f * p,
                incomingScale = 1.15f - 0.15f * p,
                blackAlpha = 0f,
            )
            else -> frame(TransitionKind.DISSOLVE, p)
        }
    }

    /**
     * Slide geometry. `(dx, dy)` is the direction the *outgoing* picture
     * travels while it leaves the frame; the incoming one comes in from the
     * opposite edge. Offsets are in frame units where 1.0 is one picture width
     * (NDC 1.0, i.e. half the frame), which puts a full-frame picture exactly
     * just off the edge.
     */
    private fun slide(kind: String, p: Float, dx: Float, dy: Float): TransitionFrame {
        val incoming = -(1f - p) * dx
        val outgoing = p * dx
        val incomingY = -(1f - p) * dy
        val outgoingY = p * dy
        return TransitionFrame(
            kind = kind,
            progress = p,
            outgoingAlpha = 1f,
            incomingAlpha = 1f,
            outgoingOffsetX = outgoing,
            outgoingOffsetY = outgoingY,
            incomingOffsetX = incoming,
            incomingOffsetY = incomingY,
            outgoingScale = 1f,
            incomingScale = 1f,
            blackAlpha = 0f,
        )
    }

    /**
     * ExoPlayer fallback approximation: only a cross-fade of the whole surface
     * is possible there, so every kind degrades to the dissolve curve. The
     * caller documents this as degraded (EDITOR-SPEC §9 has one renderer).
     */
    fun fallbackOpacity(overlap: TransitionOverlap, timelineMs: Long): Float =
        overlap.progressAt(timelineMs).coerceIn(0f, 1f)
}
