package com.mymd.app.data

import com.mymd.app.edit.ExportStage
import com.mymd.app.edit.ExportState
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Reads and writes `<project>.export.state` beside `project.json` (issue #47).
 *
 * Kept outside [ProjectStore] because it is export-run bookkeeping, not
 * project content; the project list never sees it. Writes are atomic (temp
 * file + rename) so a process killed mid-write cannot hide a resumable run.
 */
class ExportStateStore(
    private val store: ProjectStore,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Where [projectId]'s export state lives. */
    fun file(projectId: String): File =
        File(store.projectFile(projectId).parentFile, FILE_NAME)

    fun load(projectId: String): ExportState? {
        val file = file(projectId)
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return ExportState.decode(text, projectId)
    }

    fun save(state: ExportState) {
        val file = file(state.projectId)
        val temp = File(file.parentFile, "$FILE_NAME.tmp")
        try {
            temp.writeText(state.encode(), Charsets.UTF_8)
            if (temp.renameTo(file)) return
            Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }

    /**
     * Records that [stage] started: this is the latest completed-or-current
     * step, and [ExportState.lastCompletedAt] names when it was reached.
     */
    fun markStage(state: ExportState, stage: ExportStage): ExportState = state.copy(
        stage = stage,
        muxingStarted = state.muxingStarted || stage == ExportStage.MUXING,
        lastCompletedAt = now(),
    )

    /** Records a failure without forgetting where the partial file is. */
    fun markFailed(
        state: ExportState,
        stage: ExportStage,
        message: String,
    ): ExportState = state.copy(
        stage = stage,
        failedStage = stage,
        error = message,
    )

    fun clear(projectId: String) {
        file(projectId).delete()
    }

    companion object {
        /**
         * Named after the `project.json` it sits beside, so several exports of
         * the same project can never share one state file.
         */
        const val FILE_NAME = "project.json.export.state"
    }
}
