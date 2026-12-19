package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.DenoisePreset
import com.mymd.app.model.KeyframeEval
import com.mymd.app.model.MAX_FADE_MS
import com.mymd.app.model.MAX_TRACK_VOLUME
import com.mymd.app.model.Project
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.VoicePreset
import com.mymd.app.model.durationMs
import com.mymd.app.model.effectiveClips
import com.mymd.app.model.effectiveDurationMs
import com.mymd.app.model.endMs
import com.mymd.app.model.videoTrack
import java.util.Locale
import kotlin.math.log10
import kotlin.math.sqrt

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

    /** Fallback source RMS for the offline loudness estimate (≈ −18 dBFS). */
    const val DEFAULT_SOURCE_RMS = 0.125f

    /** Sampling step of the loudness estimate; finer than a UI frame. */
    private const val LOUDNESS_STEP_MS = 100L

    /**
     * Sanitised per-track fader gain (0..2). A muted track contributes 0;
     * solo is a monitoring flag and is intentionally absent here so export
     * and loudness never depend on it (#106).
     */
    fun trackGain(track: Track): Float {
        if (track.muted) return 0f
        val value = track.volume
        return if (value.isFinite()) value.coerceIn(0f, MAX_TRACK_VOLUME) else 1f
    }

    private fun sanitizeTrackVolume(volume: Float): Float =
        if (volume.isFinite()) volume.coerceIn(0f, MAX_TRACK_VOLUME) else 1f

    /**
     * Clip gain at [timelineMs], combining [Clip.volume], the fade-in/out
     * ramps and the project-level `原声` switch.
     *
     * Returns 0 outside the clip. For a clip on an AUDIO track the caller must
     * pass `originalAudio = true`, because the switch only mutes video clips'
     * own sound (the track kind is not stored on [Clip] itself).
     */
    fun clipGainAt(
        clip: Clip,
        timelineMs: Long,
        originalAudio: Boolean,
        trackVolume: Float = 1f,
    ): Float {
        val start = clip.timelineStartMs
        val end = clip.endMs()
        if (timelineMs < start || timelineMs >= end) return 0f
        val duration = (end - start).coerceAtLeast(1L)
        return gainAtLocal(clip, timelineMs - start, duration, originalAudio, trackVolume)
    }

    /**
     * Clip gain at [localMs] from the clip's effective start after [durationMs].
     * The per-track fader multiplies the clip envelope; fades are evaluated in
     * timeline time like [clipGainAt].
     */
    private fun gainAtLocal(
        clip: Clip,
        localMs: Long,
        durationMs: Long,
        originalAudio: Boolean,
        trackVolume: Float,
    ): Float {
        if (clip.muted) return 0f
        if (!originalAudio) return 0f
        val trackGain = sanitizeTrackVolume(trackVolume)
        if (trackGain <= 0f) return 0f
        if (localMs < 0L || localMs >= durationMs || durationMs <= 0L) return 0f

        val base = volumeAtOffset(clip, localMs)
        if (base <= 0f) return 0f

        val fadeIn = clip.fadeInMs.coerceIn(0, MAX_FADE_MS)
        val fadeOut = clip.fadeOutMs.coerceIn(0, MAX_FADE_MS)
        var gain = base
        if (fadeIn > 0) {
            gain *= (localMs.toFloat() / fadeIn).coerceIn(0f, 1f)
        }
        if (fadeOut > 0) {
            gain *= ((durationMs - localMs).toFloat() / fadeOut).coerceIn(0f, 1f)
        }
        return gain * trackGain
    }

    /**
     * Volume keyframe value of [clip] at [timelineMs] (issue #70). The keyframe
     * list is the same one the timeline envelope editor writes; with no keys
     * the static [Clip.volume] is returned, so this is the single gain source
     * for preview, GL audio export and ffmpeg.
     */
    fun volumeAt(clip: Clip, timelineMs: Long): Float =
        volumeAtOffset(clip, timelineMs - clip.timelineStartMs)

    private fun volumeAtOffset(clip: Clip, rawOffsetMs: Long): Float {
        val span = (clip.outMs - clip.inMs).coerceAtLeast(0L)
        val offset = rawOffsetMs.coerceAtLeast(0L)
        val local = clip.speedCurve?.sourceOffsetMs(span, offset)
            ?: (offset * (clip.speed.takeIf { it.isFinite() && it > 0f } ?: 1f).toDouble()).toLong()
                .coerceIn(0L, span)
        val value = KeyframeEval.valueAt(
            keyframes = clip.keyframes,
            property = KeyframeEval.VOLUME,
            fallback = clip.volume,
            localMs = local,
        )
        return value.takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 1f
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
         * A per-frame gain expression (issue #70), e.g.
         * `volume='if(...)':eval=frame`. Replaces the constant [volume] stage
         * when present; the keyframe values already include the base gain.
         */
        val volumeExpr: String? = null,
        /**
         * The stream is already timeline-aligned and trimmed (the video-sound
         * concat bed), so it gets only a volume stage and no delay.
         */
        val timed: Boolean = false,
        /** 变声 preset applied on export (issue #104); preview stays dry. */
        val voice: VoicePreset? = null,
        /** 降噪 preset applied on export (issue #104); preview stays dry. */
        val denoise: DenoisePreset? = null,
        /** Per-track mixer fader (issue #106), applied after the clip envelope. */
        val trackVolume: Float = 1f,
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
            val trackGain = sanitizeTrackVolume(input.trackVolume)
            val gainStage = if (input.volumeExpr == null) {
                "volume=${decimal(gain * trackGain)}"
            } else {
                input.volumeExpr + if (trackGain != 1f) {
                    ",volume=${decimal(trackGain)}"
                } else {
                    ""
                }
            }
            graph.append("[${input.label}]")
            if (!input.timed) {
                val speed = input.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
                graph.append("asetpts=PTS-STARTPTS,")
                // The envelope is in source time (issue #70), so it runs
                // before `atempo` changes the stream's time base.
                graph.append(gainStage)
                val effects = effectChain(input.voice, input.denoise)
                if (effects.isNotEmpty()) {
                    graph.append(",aresample=48000,").append(effects)
                }
                if (speed != 1f) graph.append(",${TimelineExportPlan.atempoChain(speed)}")
            } else {
                graph.append(gainStage)
            }
            if (!input.timed) {
                val duration = input.durationMs.coerceAtLeast(1L)
                val effects = effectChain(input.voice, input.denoise)
                if (effects.isNotEmpty()) {
                    // 变速 changes the stream length; pad/trim back to the
                    // timeline slot before fades and the mixer (issue #104).
                    val d = seconds(duration)
                    graph.append(",apad=whole_dur=$d,atrim=start=0:end=$d")
                }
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

    // ---- 变声 / 降噪 (issue #104) ------------------------------------------

    /**
     * ffmpeg filter stages for [voice] (one of the six presets) and [denoise]
     * (afftdn 弱/中/强). Denoise runs first so the voice effect works on the
     * cleaned signal. These are offline approximations built from the local
     * ffmpeg-kit filters; no neural model or network asset is used, and the
     * preview plays the dry source.
     */
    fun effectChain(voice: VoicePreset?, denoise: DenoisePreset?): String {
        val stages = ArrayList<String>(2)
        if (denoise != null) stages += denoiseFilter(denoise)
        if (voice != null) stages += voiceFilter(voice)
        return stages.joinToString(",")
    }

    /** True when [voice] or [denoise] asks the exporter for a filter pass. */
    fun hasEffect(voice: VoicePreset?, denoise: DenoisePreset?): Boolean =
        voice != null || denoise != null

    /** One `afftdn` stage: stronger presets raise both reduction and floor. */
    fun denoiseFilter(denoise: DenoisePreset): String =
        "afftdn=nr=${denoise.nr}:nf=${denoise.nf}:nt=w"

    /** One voice preset's ffmpeg filter chain at 48 kHz stereo. */
    fun voiceFilter(voice: VoicePreset): String = when (voice) {
        // Pitch down with asetrate, then restore the original duration.
        VoicePreset.UNCLE ->
            "asetrate=48000*0.78,aresample=48000,atempo=1.2820513"
        // Pitch up for a brighter, child-like voice.
        VoicePreset.LOLI ->
            "asetrate=48000*1.28,aresample=48000,atempo=0.78125"
        // Flatten the FFT phase (all bins phase 0) for a metallic robot.
        VoicePreset.ROBOT ->
            "afftfilt=real='hypot(re\\,im)*sin(0)':imag='hypot(re\\,im)*cos(0)'" +
                ":win_size=1024:overlap=0.8"
        // Short multi-tap reflections: dense, room-like.
        VoicePreset.REVERB ->
            "aecho=0.8:0.85:40|55|70:0.35|0.25|0.15"
        // Two long, clearly separated echoes.
        VoicePreset.ECHO ->
            "aecho=0.8:0.9:400|800:0.45|0.25"
        // Pitch-preserving tempo change; the exporter pads the slot back.
        VoicePreset.SPEED -> "atempo=1.3"
    }

    /**
     * [effectChain] followed by a pad/trim to exactly [durationMs], used by
     * the GL audio exporter after its timeline resample so segments stay the
     * same length as their clips (issue #104). Empty without an effect.
     */
    fun effectChainTrimmed(
        voice: VoicePreset?,
        denoise: DenoisePreset?,
        durationMs: Long,
    ): String {
        val chain = effectChain(voice, denoise)
        if (chain.isEmpty()) return ""
        val d = seconds(durationMs.coerceAtLeast(1L))
        return "$chain,apad=whole_dur=$d,atrim=start=0:end=$d"
    }

    // ---- 多轨混音面板 / 响度估计 (issue #106) ---------------------------------

    /** Tracks listed in the 混音 panel: every AUDIO track plus the base video 原声. */
    fun mixerTracks(project: Project): List<Track> {
        val baseVideo = project.videoTrack()?.takeIf { it.clips.isNotEmpty() }
        return project.tracks.filter { track ->
            track.kind == TrackKind.AUDIO ||
                (baseVideo != null && track.id == baseVideo.id)
        }
    }

    /** Clips on [mixerTracks] that may contribute sound (skips images/blank). */
    fun mixerClips(project: Project): List<Clip> =
        mixerTracks(project).flatMap { it.clips }.filter { clip ->
            clip.sourcePath.isNotBlank() && !isImageSource(clip.sourcePath)
        }

    /** Per-track and master loudness estimate from cached waveform RMS. */
    data class TrackLoudness(
        val trackId: String,
        val isVideo: Boolean,
        val rms: Float,
        val peak: Float,
        val db: Float,
        val activeMs: Long,
    ) {
        val silent: Boolean get() = rms <= 1e-6f
    }

    data class MixLoudness(
        val tracks: List<TrackLoudness>,
        val masterRms: Float,
        val masterPeak: Float,
        val masterDb: Float,
        val clipping: Boolean,
    )

    /**
     * Offline loudness approximation: samples the shared gain envelope
     * ([clipGainAt], including track fader, mute, clip volume, fades and
     * volume keyframes) every 100 ms against each clip's source RMS. Missing
     * envelopes fall back to [DEFAULT_SOURCE_RMS]. It reports RMS dBFS, not
     * EBU R128 LUFS, and sums track peak estimates; solo is ignored.
     */
    fun loudness(
        project: Project,
        sourceRmsByClip: Map<String, Float> = emptyMap(),
    ): MixLoudness {
        val tracks = mixerTracks(project)
        val totalMs = project.effectiveDurationMs().coerceAtLeast(1L)
        val bucketCount = ((totalMs + LOUDNESS_STEP_MS - 1) / LOUDNESS_STEP_MS)
            .toInt()
            .coerceAtLeast(1)
        val masterPower = DoubleArray(bucketCount)
        val masterPeak = FloatArray(bucketCount)
        val results = ArrayList<TrackLoudness>(tracks.size)
        tracks.forEach { track ->
            val isVideo = track.kind == TrackKind.VIDEO
            val originalAudio = if (isVideo) project.originalAudio else true
            val trackVolume = trackGain(track)
            var sumPower = 0.0
            var samples = 0L
            var peak = 0f
            var activeMs = 0L
            track.effectiveClips().forEach placedLoop@{ placed ->
                val clip = placed.clip
                if (clip.sourcePath.isBlank() || isImageSource(clip.sourcePath)) {
                    return@placedLoop
                }
                val duration = (placed.endMs - placed.startMs).coerceAtLeast(0L)
                if (duration <= 0L) return@placedLoop
                activeMs += duration
                val sourceRms = (sourceRmsByClip[clip.id] ?: DEFAULT_SOURCE_RMS)
                    .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                val sourcePeak = (sourceRms * 1.4142135f).coerceAtMost(1f)
                val n = ((duration + LOUDNESS_STEP_MS - 1) / LOUDNESS_STEP_MS)
                    .toInt()
                    .coerceAtLeast(1)
                for (i in 0 until n) {
                    val local = ((i + 0.5f) * duration / n).toLong()
                    val gain = gainAtLocal(
                        clip,
                        local,
                        duration,
                        originalAudio,
                        trackVolume,
                    )
                    val rms = sourceRms * gain
                    val power = rms.toDouble() * rms
                    sumPower += power
                    samples++
                    val peakSample = sourcePeak * gain
                    if (peakSample > peak) peak = peakSample
                    val timelineMs = placed.startMs + local
                    val bucket = (timelineMs / LOUDNESS_STEP_MS)
                        .toInt()
                        .coerceIn(0, bucketCount - 1)
                    masterPower[bucket] += power
                    masterPeak[bucket] += peakSample
                }
            }
            val rms = if (samples > 0L) sqrt(sumPower / samples).toFloat() else 0f
            results += TrackLoudness(
                trackId = track.id,
                isVideo = isVideo,
                rms = rms,
                peak = peak,
                db = dbOf(rms),
                activeMs = activeMs,
            )
        }
        val masterRms = sqrt(masterPower.sum() / bucketCount).toFloat()
        val masterPeakValue = masterPeak.maxOrNull() ?: 0f
        return MixLoudness(
            tracks = results,
            masterRms = masterRms,
            masterPeak = masterPeakValue,
            masterDb = dbOf(masterRms),
            clipping = masterPeakValue > LIMITER_LIMIT,
        )
    }

    /** RMS of a cached normalised waveform envelope (0..1 points). */
    fun rmsOfEnvelope(points: FloatArray): Float {
        if (points.isEmpty()) return 0f
        var sum = 0.0
        for (point in points) {
            val value = point.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            sum += value.toDouble() * value
        }
        return sqrt(sum / points.size).toFloat()
    }

    /** Linear amplitude to dBFS; silence is -Infinity. */
    fun dbOf(value: Float): Float =
        if (value > 0f && value.isFinite()) {
            (20.0 * log10(value.toDouble())).toFloat()
        } else {
            Float.NEGATIVE_INFINITY
        }

    private fun isImageSource(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.US) in IMAGE_EXTENSIONS

    private val IMAGE_EXTENSIONS =
        setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")

    /** Milliseconds as seconds for ffmpeg, e.g. 3500 -> `3.500`. */
    private fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun decimal(value: Float): String =
        java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
}

/** Convenience: gain list for a set of clips at one timeline position. */
fun List<Clip>.gainsAt(timelineMs: Long, originalAudio: Boolean = true): List<Float> =
    map { AudioMix.clipGainAt(it, timelineMs, originalAudio) }
