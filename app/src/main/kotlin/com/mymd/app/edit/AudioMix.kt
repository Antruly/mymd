package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.MAX_FADE_MS
import com.mymd.app.model.durationMs
import com.mymd.app.model.endMs
import java.util.Locale

/**
 * Audio mixing math for EDITOR-SPEC §10 (issue #19).
 *
 * Pure Kotlin, no Android imports: the same gain envelope can be unit-tested
 * on the JVM and the ffmpeg graph strings are assembled here so the exporter
 * stays a thin wrapper.
 */
object AudioMix {

    /** Output label of the mixed, limited audio stream. */
    const val OUTPUT_LABEL = "aout"

    /** Limiter ceiling ≈ −1 dBFS (spec §10 clipping protection). */
    const val LIMITER_LIMIT = 0.89f

    /**
     * Clip gain at [timelineMs], combining [Clip.volume], the fade-in/out
     * ramps and the project-level `原声` switch.
     *
     * Returns 0 outside the clip. For a clip on an AUDIO track the caller must
     * pass `originalAudio = true`, because the switch only mutes video clips'
     * own sound (the track kind is not stored on [Clip] itself).
     */
    fun clipGainAt(clip: Clip, timelineMs: Long, originalAudio: Boolean): Float {
        if (clip.muted) return 0f
        val start = clip.timelineStartMs
        val end = clip.endMs()
        if (timelineMs < start || timelineMs >= end) return 0f
        if (!originalAudio) return 0f

        val base = clip.volume.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 1f
        if (base <= 0f) return 0f

        val local = (timelineMs - start).coerceAtLeast(0L)
        val duration = (end - start).coerceAtLeast(1L)
        val fadeIn = clip.fadeInMs.coerceIn(0, MAX_FADE_MS)
        val fadeOut = clip.fadeOutMs.coerceIn(0, MAX_FADE_MS)

        var gain = base
        if (fadeIn > 0) {
            gain *= (local.toFloat() / fadeIn).coerceIn(0f, 1f)
        }
        if (fadeOut > 0) {
            gain *= ((duration - local).toFloat() / fadeOut).coerceIn(0f, 1f)
        }
        return gain
    }

    /**
     * True when the theoretical sum of [gains] exceeds full scale, i.e. the
     * mix may clip before the limiter is applied. Negative gains are ignored.
     */
    fun peakWarning(gains: List<Float>): Boolean =
        gains.filter { it.isFinite() && it > 0f }.sum() > 1f

    /**
     * One source feeding the mixer. [label] is a filtergraph input pad such as
     * `2:a` (audio clip input) or `acat` (the concatenated video-sound bed).
     */
    data class Input(
        val label: String,
        val startMs: Long = 0L,
        val durationMs: Long = 0L,
        val volume: Float = 1f,
        val fadeInMs: Int = 0,
        val fadeOutMs: Int = 0,
        /** Speed applied with `atempo`; 1 leaves the tempo alone. */
        val speed: Float = 1f,
        /**
         * The stream is already timeline-aligned and trimmed (the video-sound
         * concat bed), so it gets only a volume stage and no delay.
         */
        val timed: Boolean = false,
    )

    /**
     * Filter chain mixing [inputs] into `[aout]`:
     * per source `volume` → `afade` → `adelay`, then
     * `amix=inputs=N:normalize=0` and `alimiter=limit=0.89`.
     */
    fun mixGraph(inputs: List<Input>, outputLabel: String = OUTPUT_LABEL): String {
        require(inputs.isNotEmpty()) { "audio mix needs at least one input" }
        val graph = StringBuilder()
        inputs.forEachIndexed { index, input ->
            val gain = input.volume.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 1f
            graph.append("[${input.label}]")
            if (!input.timed) {
                val speed = input.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
                if (speed != 1f) graph.append("${TimelineExportPlan.atempoChain(speed)},")
                graph.append("asetpts=PTS-STARTPTS,")
            }
            graph.append("volume=${decimal(gain)}")
            if (!input.timed) {
                val duration = input.durationMs.coerceAtLeast(1L)
                val fadeIn = input.fadeInMs.coerceIn(0, MAX_FADE_MS)
                val fadeOut = input.fadeOutMs.coerceIn(0, MAX_FADE_MS)
                if (fadeIn > 0) {
                    graph.append(",afade=t=in:st=0:d=${seconds(fadeIn.toLong())}")
                }
                if (fadeOut > 0) {
                    val st = (duration - fadeOut).coerceAtLeast(0L)
                    graph.append(",afade=t=out:st=${seconds(st)}:d=${seconds(fadeOut.toLong())}")
                }
                graph.append(",aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo")
                val delay = input.startMs.coerceAtLeast(0L)
                // `all=1` delays every channel; the explicit pair keeps the
                // generated graph readable in logs.
                graph.append(",adelay=${delay}|${delay}")
            }
            graph.append("[am$index];")
        }
        val labels = inputs.indices.joinToString("") { "[am$it]" }
        graph.append(labels)
        graph.append("amix=inputs=${inputs.size}:normalize=0:duration=longest:dropout_transition=0")
        // `level=false` keeps alimiter's gain measurement transparent: with
        // its default auto-level it raises a quiet mix by ~1 dB at the limit
        // and would break the "only attenuate, never boost" promise of the
        // clipping guard (measured on device, issue #19b).
        graph.append(
            ",alimiter=limit=${decimal(LIMITER_LIMIT)}:level=false[$outputLabel];",
        )
        return graph.toString()
    }

    /** Milliseconds as seconds for ffmpeg, e.g. 3500 -> `3.500`. */
    private fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun decimal(value: Float): String =
        java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
}

/** Convenience: gain list for a set of clips at one timeline position. */
fun List<Clip>.gainsAt(timelineMs: Long, originalAudio: Boolean = true): List<Float> =
    map { AudioMix.clipGainAt(it, timelineMs, originalAudio) }
