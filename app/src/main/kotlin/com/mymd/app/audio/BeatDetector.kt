package com.mymd.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Result of one tempo analysis (EDITOR-SPEC §11).
 *
 * [beatsMs] are beat positions relative to the start of the analysed PCM, in
 * milliseconds. [confidence] is the peak regularity score: below
 * [BeatDetector.MIN_CONFIDENCE] the UI warns that the beat is unclear.
 */
data class BeatResult(
    val bpm: Double,
    val confidence: Float,
    val beatsMs: List<Long>,
)

/**
 * Beat detection for the multitrack editor (EDITOR-SPEC §11, issue #20).
 *
 * Pure Kotlin with no Android imports, so the detector runs on the JVM in
 * unit tests. The pipeline is:
 *
 * 1. short-time RMS energy, 20 ms frames with a 10 ms hop;
 * 2. onset strength as the positive first derivative, normalised to 0..1;
 * 3. adaptive peak picking — a peak must clear `mean + 1.2 × std` over a 1 s
 *    window and peaks closer than 120 ms collapse into the strongest one;
 * 4. tempo by normalised autocorrelation over 60–200 BPM, refined with the
 *    inter-onset interval histogram and a least-squares fit of the peak grid;
 * 5. confidence from how well the picked peaks and the generated beat grid
 *    agree, plus interval regularity.
 */
object BeatDetector {

    /** Analysis rate; [PcmReader] resamples everything to this. */
    const val TARGET_SAMPLE_RATE = 44_100

    /** RMS frame length. */
    const val FRAME_MS = 20.0

    /** RMS frame hop (10 ms overlap between consecutive frames). */
    const val HOP_MS = 10.0

    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0

    /** Shortest gap between two accepted onsets. */
    const val MIN_BEAT_GAP_MS = 120.0

    /** Below this the UI shows `节拍不明显，建议手动调整`. */
    const val MIN_CONFIDENCE = 0.5f

    private const val SILENCE_EPSILON = 1e-6
    private const val MAX_BEATS = 10_000
    private const val PEAK_THRESHOLD_STD = 1.2

    fun detect(pcm: FloatArray, sampleRate: Int): BeatResult {
        val sr = sampleRate.takeIf { it > 0 } ?: TARGET_SAMPLE_RATE
        if (pcm.size < sr / 10) return BeatResult(0.0, 0f, emptyList())

        val hop = max(1, (sr * HOP_MS / 1000.0).roundToInt())
        val frame = max(hop, (sr * FRAME_MS / 1000.0).roundToInt())
        val halfFrame = frame / 2
        // Frame centres sit exactly on i * hop, which keeps beat times on the
        // 10 ms hop grid instead of drifting by half a frame.
        val frameCount = (pcm.size - 1) / hop + 1
        if (frameCount < 8) return BeatResult(0.0, 0f, emptyList())

        // Prefix sums of squared samples make each RMS frame O(1).
        val prefix = DoubleArray(pcm.size + 1)
        for (i in pcm.indices) {
            val value = pcm[i].toDouble()
            prefix[i + 1] = prefix[i] + value * value
        }
        val rms = DoubleArray(frameCount)
        for (i in 0 until frameCount) {
            val centre = i.toLong() * hop
            val start = max(0L, centre - halfFrame).toInt()
            val end = min(pcm.size.toLong(), centre + frame - halfFrame).toInt()
            if (end > start) {
                rms[i] = sqrt((prefix[end] - prefix[start]) / (end - start).toDouble())
            }
        }

        // Onset strength: positive first derivative of RMS, globally normalised.
        val onset = DoubleArray(frameCount)
        var maxOnset = 0.0
        for (i in 0 until frameCount) {
            val previous = if (i == 0) 0.0 else rms[i - 1]
            val value = max(0.0, rms[i] - previous)
            onset[i] = value
            if (value > maxOnset) maxOnset = value
        }
        if (maxOnset <= SILENCE_EPSILON) return BeatResult(0.0, 0f, emptyList())
        for (i in onset.indices) onset[i] /= maxOnset

        val peaks = pickPeaks(onset, hop)
        if (peaks.size < 2) {
            val confidence = if (peaks.isEmpty()) 0f else 0.25f
            return BeatResult(0.0, confidence, emptyList())
        }
        val peakTimesMs = peaks.map { it * HOP_MS }

        var periodMs = estimatePeriod(onset, hop) ?: return BeatResult(0.0, 0f, emptyList())
        periodMs = refinePeriod(peakTimesMs, periodMs)
        if (!periodMs.isFinite() || periodMs <= 0.0) {
            return BeatResult(0.0, 0f, emptyList())
        }
        val (phaseMs, fittedPeriodMs) = fitBeatGrid(peakTimesMs, periodMs)
        periodMs = fittedPeriodMs

        val durationMs = pcm.size * 1000.0 / sr
        // A grid extended past the last onset would invent beats in trailing
        // silence; a quarter-period tolerance absorbs frame quantisation.
        val cutoffMs = min(durationMs, peakTimesMs.last() + periodMs * 0.25)
        val beats = buildBeats(phaseMs, periodMs, cutoffMs)
        if (beats.isEmpty()) return BeatResult(0.0, 0f, emptyList())

        val confidence = confidenceOf(peakTimesMs, beats, periodMs)
        val bpm = (60_000.0 / periodMs).coerceIn(MIN_BPM, MAX_BPM)
        return BeatResult(bpm, confidence, beats)
    }

    /**
     * Adaptive peak picking: local maxima above `mean + 1.2 × std` in a 1 s
     * window, then greedy strongest-first selection so one transient cannot
     * produce two peaks inside [MIN_BEAT_GAP_MS].
     */
    private fun pickPeaks(onset: DoubleArray, hop: Int): List<Int> {
        val windowFrames = max(2, (1000.0 / HOP_MS).roundToInt())
        val halfWindow = windowFrames / 2
        val prefix = DoubleArray(onset.size + 1)
        val prefixSquares = DoubleArray(onset.size + 1)
        for (i in onset.indices) {
            prefix[i + 1] = prefix[i] + onset[i]
            prefixSquares[i + 1] = prefixSquares[i] + onset[i] * onset[i]
        }
        val minGapFrames = max(1, (MIN_BEAT_GAP_MS / HOP_MS).roundToInt())
        val candidates = ArrayList<Int>()
        for (i in onset.indices) {
            val lo = max(0, i - halfWindow)
            val hi = min(onset.size, i + halfWindow + 1)
            val count = (hi - lo).toDouble()
            val sum = prefix[hi] - prefix[lo]
            val mean = sum / count
            val variance = max(0.0, (prefixSquares[hi] - prefixSquares[lo]) / count - mean * mean)
            val threshold = mean + PEAK_THRESHOLD_STD * sqrt(variance)
            val leftOk = i == 0 || onset[i] >= onset[i - 1]
            val rightOk = i == onset.size - 1 || onset[i] > onset[i + 1]
            if (onset[i] > 1e-4 && onset[i] > threshold && leftOk && rightOk) {
                candidates += i
            }
        }
        val accepted = ArrayList<Int>()
        candidates.sortedByDescending { onset[it] }.forEach { candidate ->
            if (accepted.none { abs(it - candidate) < minGapFrames }) accepted += candidate
        }
        accepted.sort()
        return accepted
    }

    /**
     * Normalised autocorrelation over the legal tempo range. The fastest local
     * maximum close to the global one wins, so a 120 BPM click track is not
     * reported as 60 BPM just because every second beat also lines up.
     */
    private fun estimatePeriod(onset: DoubleArray, hop: Int): Double? {
        val minLag = max(1, (60_000.0 / (MAX_BPM * HOP_MS)).roundToInt())
        val maxLag = min(onset.size - 1, (60_000.0 / (MIN_BPM * HOP_MS)).roundToInt())
        if (maxLag <= minLag) return null

        val correlation = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag) {
            var dot = 0.0
            var energyA = 0.0
            var energyB = 0.0
            val limit = onset.size - lag
            for (i in 0 until limit) {
                val a = onset[i]
                val b = onset[i + lag]
                dot += a * b
                energyA += a * a
                energyB += b * b
            }
            correlation[lag] = if (energyA <= 0.0 || energyB <= 0.0) {
                0.0
            } else {
                dot / sqrt(energyA * energyB)
            }
        }

        var bestLag = minLag
        var bestScore = correlation[minLag]
        for (lag in minLag..maxLag) {
            if (correlation[lag] > bestScore) {
                bestScore = correlation[lag]
                bestLag = lag
            }
        }
        if (bestScore <= 0.0) return null

        // Prefer the shortest local maximum that is nearly as strong.
        for (lag in minLag + 1 until maxLag) {
            if (correlation[lag] >= bestScore * 0.92 &&
                correlation[lag] >= correlation[lag - 1] &&
                correlation[lag] >= correlation[lag + 1]
            ) {
                bestLag = lag
                bestScore = correlation[lag]
                break
            }
        }

        val left = correlation[bestLag - 1]
        val centre = correlation[bestLag]
        val right = correlation[bestLag + 1]
        val denominator = left - 2.0 * centre + right
        var refinedLag = bestLag.toDouble()
        if (abs(denominator) > 1e-9) {
            val delta = 0.5 * (left - right) / denominator
            if (abs(delta) <= 0.5) refinedLag += delta
        }
        return (refinedLag * HOP_MS).takeIf { it > 0.0 }
    }

    /**
     * Onset histogram refinement: every inter-onset interval is folded to the
     * nearest multiple of the autocorrelation period; plausible single-beat
     * estimates are averaged. This pulls a quantised lag (e.g. 67 frames) back
     * onto the true 666.7 ms period.
     */
    private fun refinePeriod(peakTimesMs: List<Double>, initialPeriodMs: Double): Double {
        if (peakTimesMs.size < 2) return initialPeriodMs
        val estimates = ArrayList<Double>()
        for (i in 1 until peakTimesMs.size) {
            val interval = peakTimesMs[i] - peakTimesMs[i - 1]
            if (interval <= 0.0) continue
            val multiple = max(1L, (interval / initialPeriodMs).roundToLong())
            val perBeat = interval / multiple
            if (perBeat >= 60_000.0 / MAX_BPM && perBeat <= 60_000.0 / MIN_BPM &&
                abs(perBeat - initialPeriodMs) <= initialPeriodMs * 0.25
            ) {
                estimates += perBeat
            }
        }
        val refined = if (estimates.size >= 2) estimates.average() else initialPeriodMs
        return refined.coerceIn(60_000.0 / MAX_BPM, 60_000.0 / MIN_BPM)
    }

    /**
     * Circular-mean phase, then a small least-squares fit of peak time against
     * beat index. Returns the phase in [0, period) and the fitted period.
     */
    private fun fitBeatGrid(peakTimesMs: List<Double>, initialPeriodMs: Double): Pair<Double, Double> {
        var period = initialPeriodMs
        var phase = circularPhase(peakTimesMs, period)
        repeat(2) {
            val inliers = ArrayList<Pair<Double, Double>>()
            for (time in peakTimesMs) {
                val index = ((time - phase) / period).roundToLong().toDouble()
                val residual = time - (phase + index * period)
                if (abs(residual) <= period * 0.2) inliers += index to time
            }
            if (inliers.size >= 2) {
                val count = inliers.size.toDouble()
                val meanIndex = inliers.sumOf { it.first } / count
                val meanTime = inliers.sumOf { it.second } / count
                var covariance = 0.0
                var indexVariance = 0.0
                inliers.forEach { (index, time) ->
                    covariance += (index - meanIndex) * (time - meanTime)
                    indexVariance += (index - meanIndex) * (index - meanIndex)
                }
                if (indexVariance > 1e-9) {
                    val fitted = covariance / indexVariance
                    if (fitted >= 60_000.0 / MAX_BPM && fitted <= 60_000.0 / MIN_BPM) {
                        period = fitted
                        phase = meanTime - period * meanIndex
                    }
                }
            }
            phase = ((phase % period) + period) % period
        }
        return phase to period
    }

    private fun circularPhase(times: List<Double>, period: Double): Double {
        var cosSum = 0.0
        var sinSum = 0.0
        for (time in times) {
            val angle = 2.0 * PI * time / period
            cosSum += cos(angle)
            sinSum += sin(angle)
        }
        var phase = atan2(sinSum, cosSum) / (2.0 * PI) * period
        if (phase < 0.0) phase += period
        return phase
    }

    private fun buildBeats(phaseMs: Double, periodMs: Double, cutoffMs: Double): List<Long> {
        val firstIndex = ceil(-phaseMs / periodMs).toLong()
        val beats = ArrayList<Long>()
        var index = firstIndex
        while (beats.size < MAX_BEATS) {
            val time = phaseMs + index * periodMs
            if (time > cutoffMs) break
            if (time >= 0.0) beats += time.roundToLong()
            index++
        }
        return beats
    }

    /**
     * Peak regularity: how many picked peaks sit on the beat grid, how many
     * grid beats have a peak, and how regularly the peaks are spaced.
     */
    private fun confidenceOf(
        peakTimesMs: List<Double>,
        beatsMs: List<Long>,
        periodMs: Double,
    ): Float {
        val toleranceMs = min(periodMs * 0.25, 50.0).coerceAtLeast(15.0)
        val beatFit = beatsMs.count { beat ->
            peakTimesMs.any { abs(it - beat) <= toleranceMs }
        }.toDouble() / beatsMs.size
        val peakFit = peakTimesMs.count { peak ->
            beatsMs.any { abs(it - peak) <= toleranceMs }
        }.toDouble() / peakTimesMs.size
        val intervals = ArrayList<Double>()
        for (i in 1 until peakTimesMs.size) {
            intervals += peakTimesMs[i] - peakTimesMs[i - 1]
        }
        val regular = if (intervals.isEmpty()) {
            0.0
        } else {
            intervals.count { interval ->
                val multiple = max(1L, (interval / periodMs).roundToLong())
                abs(interval - multiple * periodMs) <= periodMs * 0.2
            }.toDouble() / intervals.size
        }
        return (0.4 * beatFit + 0.4 * peakFit + 0.2 * regular)
            .toFloat()
            .coerceIn(0f, 1f)
    }
}
