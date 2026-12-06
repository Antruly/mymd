package com.mymd.app.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process bridge between [VoiceRecordService] and the editor (issue #86).
 *
 * The capture runs in a foreground service so a long take survives screen-off;
 * the activity can be recreated while it runs. Progress, the rolling waveform
 * envelope and the finished file therefore live here rather than in Compose
 * state. Values are in-memory only: a process death ends the take.
 *
 * The recording is captured from the microphone only (`AudioSource.MIC`).
 * Android does not route application playback into a microphone capture, so
 * the playhead can keep rolling while the user speaks without the sound track
 * landing in the file. Monitoring (playing the mic back through the speaker)
 * is never enabled — that is what causes feedback/啸叫.
 */
object VoiceRecorder {

    const val SAMPLE_RATE = 44_100
    const val CHANNEL_COUNT = 1

    /** Number of RMS buckets kept for the live waveform. */
    const val MAX_LEVELS = 120

    enum class Phase { IDLE, RECORDING, PAUSED, FINALIZING, FINISHED, CANCELLED, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        /** Recorded length so far, pause time excluded (ms). */
        val elapsedMs: Long = 0L,
        /** Rolling RMS envelope, oldest first, each value 0..1. */
        val levels: List<Float> = emptyList(),
        /** Timeline position the take belongs to, captured when it started. */
        val trackStartMs: Long = 0L,
        /** Finished `.m4a` in the app cache (FINISHED only). */
        val path: String? = null,
        val durationMs: Long = 0L,
        val error: String? = null,
    ) {
        /** True while the service is recording, paused or muxing. */
        val active: Boolean
            get() = phase == Phase.RECORDING || phase == Phase.PAUSED ||
                phase == Phase.FINALIZING
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val current: State get() = _state.value

    internal fun starting(trackStartMs: Long) {
        _state.value = State(
            phase = Phase.RECORDING,
            trackStartMs = trackStartMs.coerceAtLeast(0L),
        )
    }

    internal fun progress(elapsedMs: Long, levels: List<Float>) {
        val previous = _state.value
        if (previous.phase != Phase.RECORDING && previous.phase != Phase.PAUSED) return
        _state.value = previous.copy(elapsedMs = elapsedMs, levels = levels)
    }

    internal fun setPaused(paused: Boolean) {
        val previous = _state.value
        if (previous.phase != Phase.RECORDING && previous.phase != Phase.PAUSED) return
        _state.value = previous.copy(
            phase = if (paused) Phase.PAUSED else Phase.RECORDING,
        )
    }

    internal fun finalizing() {
        val previous = _state.value
        if (!previous.active) return
        _state.value = previous.copy(phase = Phase.FINALIZING)
    }

    internal fun finish(path: String, durationMs: Long) {
        _state.value = _state.value.copy(
            phase = Phase.FINISHED,
            path = path,
            durationMs = durationMs.coerceAtLeast(0L),
            elapsedMs = durationMs.coerceAtLeast(0L),
        )
    }

    internal fun cancel() {
        _state.value = _state.value.copy(phase = Phase.CANCELLED)
    }

    internal fun fail(message: String) {
        _state.value = _state.value.copy(phase = Phase.ERROR, error = message)
    }

    /** Drops the last result; the editor calls this once it handled it. */
    fun reset() {
        _state.value = State()
    }
}
