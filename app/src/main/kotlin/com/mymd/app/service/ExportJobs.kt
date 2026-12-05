package com.mymd.app.service

import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.TimelineExportResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process state shared by [ExportService] and the editor UI (issue #12b).
 *
 * The export runs in a foreground service so locking the screen does not kill
 * it; the activity may also be recreated, so progress and the final result
 * live here rather than in Compose state. Values are in-memory only.
 */
object ExportJobs {

    data class State(
        val running: Boolean,
        val fraction: Float,
        val label: String,
        /** Pipeline stage driving the notification subtitle (issue #47). */
        val stage: ExportStage? = null,
        /** `正在导出 <工程>` (issue #47). */
        val title: String? = null,
    )

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    private val _outcome = MutableStateFlow<TimelineExportResult?>(null)
    val outcome: StateFlow<TimelineExportResult?> = _outcome.asStateFlow()

    /** Set by the notification's 取消 action; the exporter polls it. */
    @Volatile
    var cancelRequested: Boolean = false
        private set

    /** True while an export service owns the pipeline. */
    @Volatile
    var active: Boolean = false
        private set

    fun begin(title: String? = null) {
        cancelRequested = false
        active = true
        _outcome.value = null
        _state.value = State(
            running = true,
            fraction = 0f,
            label = "正在导出",
            stage = ExportStage.PREPARING,
            title = title,
        )
    }

    fun stage(stage: ExportStage, label: String? = null) {
        _state.value = _state.value?.copy(stage = stage, label = label ?: stage.label)
    }

    fun progress(fraction: Float, label: String) {
        _state.value = State(
            running = true,
            fraction = fraction.coerceIn(0f, 1f),
            label = label,
            stage = _state.value?.stage,
            title = _state.value?.title,
        )
    }

    fun requestCancel() {
        cancelRequested = true
        _state.value = _state.value?.copy(label = "正在取消…")
    }

    fun finish(result: TimelineExportResult) {
        active = false
        _state.value = null
        _outcome.value = result
    }

    /** Clears the result after the UI has shown it. */
    fun consumeOutcome() {
        _outcome.value = null
    }

    /** Drops a stale state when the screen reopens with no running export. */
    fun clearIfIdle() {
        if (!active) _state.value = null
    }
}
