package com.mymd.app.audio

import com.mymd.app.model.Clip
import com.mymd.app.model.endMs
import kotlin.math.roundToLong

/**
 * Beat analysis of one clip, in both source and timeline coordinates.
 *
 * [sourceBeatsMs] are relative to the analysed window (the clip's `inMs`), so
 * the first beat is usually near 0. [timelineBeatsMs] are the same beats after
 * the clip's speed and timeline start are applied; only points strictly inside
 * the clip are kept, which is what the strip ruler and cut-to-beat use.
 */
data class BeatAnalysis(
    val bpm: Double,
    val confidence: Float,
    val sourceBeatsMs: List<Long>,
    val timelineBeatsMs: List<Long>,
    val truncated: Boolean,
    /** How many milliseconds of audio were examined (≤ 3 minutes). */
    val analysedMs: Long,
)

/**
 * Glue between [PcmReader] and [BeatDetector] for the editor (EDITOR-SPEC §11,
 * issue #20). Android-facing because the reader uses [android.media]; the
 * detection itself stays pure in [BeatDetector].
 */
object AudioAnalyzer {

    /** Decodes and analyses the clip's own source window. */
    fun analyse(clip: Clip): BeatAnalysis {
        require(clip.sourcePath.isNotBlank()) { "片段没有音频" }
        val pcm = PcmReader.readMono(clip.sourcePath, clip.inMs, clip.outMs)
        val result = BeatDetector.detect(pcm.samples, pcm.sampleRate)
        val speed = clip.speed.coerceAtLeast(0.25f)
        val start = clip.timelineStartMs
        val end = clip.endMs()
        val timelineBeats = result.beatsMs
            .map { beat -> start + (beat / speed).roundToLong() }
            .filter { it > start && it < end }
            .distinct()
        val analysedMs = (pcm.samples.size * 1000L / pcm.sampleRate.coerceAtLeast(1))
        return BeatAnalysis(
            bpm = result.bpm,
            confidence = result.confidence,
            sourceBeatsMs = result.beatsMs,
            timelineBeatsMs = timelineBeats,
            truncated = pcm.truncated,
            analysedMs = analysedMs,
        )
    }
}
