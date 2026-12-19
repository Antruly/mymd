package com.mymd.app.data

import com.mymd.app.model.BuiltinTemplates
import com.mymd.app.model.Project
import com.mymd.app.model.ProjectTemplate
import com.mymd.app.model.TemplateSlot
import com.mymd.app.model.TemplateSlotKind
import com.mymd.app.model.TimelineJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Local template library (issue #108): six built-in recipes from
 * [BuiltinTemplates] plus user templates saved under `templates/<id>.json`.
 * Templates store no media paths (see [ProjectTemplate.fromProject]); applying
 * one fills slots with freshly chosen local media.
 *
 * Pure JVM so serialization and storage are covered by `testDebugUnitTest`.
 */
class TemplateStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** Built-ins first in catalog order, then saved templates newest first. */
    fun list(): List<ProjectTemplate> {
        val builtins = BuiltinTemplates.all()
        val custom = if (!dir.isDirectory) {
            emptyList()
        } else {
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.extension == "json" }
                .mapNotNull { file ->
                    val id = file.nameWithoutExtension
                    if (!ProjectStore.isSafeId(id)) return@mapNotNull null
                    decode(runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null)
                        ?.takeIf { !it.builtin }
                }
                .sortedByDescending { it.updatedAt }
        }
        return builtins + custom
    }

    /** Looks a template up in the built-ins first, then the custom folder. */
    fun load(id: String): ProjectTemplate? {
        BuiltinTemplates.find(id)?.let { return it }
        if (!ProjectStore.isSafeId(id)) return null
        val file = File(dir, "$id.json")
        if (!file.isFile) return null
        return decode(runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null)
            ?.takeIf { !it.builtin }
    }

    /**
     * Converts [project] into a recipe with media references stripped and
     * saves it as a new user template. Returns the stored template, or null
     * when the file could not be written.
     */
    fun saveFromProject(project: Project, name: String = project.name): ProjectTemplate? {
        val recipe = ProjectTemplate.fromProject(project, name)
        return runCatching {
            save(
                recipe.copy(
                    id = UUID.randomUUID().toString(),
                    builtin = false,
                    createdAt = 0L,
                    updatedAt = 0L,
                ),
            )
        }.getOrNull()
    }

    /**
     * Writes a user template atomically. Built-ins are never overwritten:
     * a builtin id or unsafe id gets a fresh UUID and `builtin = false`.
     */
    @Synchronized
    fun save(template: ProjectTemplate): ProjectTemplate {
        val stamp = now()
        val id = if (!template.builtin && ProjectStore.isSafeId(template.id)) {
            template.id
        } else {
            UUID.randomUUID().toString()
        }
        val record = template.copy(
            id = id,
            name = ProjectStore.sanitiseName(template.name),
            builtin = false,
            createdAt = template.createdAt.takeIf { it > 0L } ?: stamp,
            updatedAt = stamp,
        )
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("could not create ${dir.absolutePath}")
        }
        val target = File(dir, "$id.json")
        val temp = File(dir, "$id.json.part")
        temp.writeText(encode(record), Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            val moved = runCatching {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                true
            }.recoverCatching {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                true
            }.getOrDefault(false)
            if (!moved) {
                temp.delete()
                throw IOException("could not save ${target.absolutePath}")
            }
        }
        return record
    }

    /** Deletes a user template. Built-ins cannot be deleted. */
    @Synchronized
    fun delete(id: String): Boolean {
        if (!ProjectStore.isSafeId(id)) return false
        if (BuiltinTemplates.find(id) != null) return false
        val file = File(dir, "$id.json")
        return file.isFile && file.delete()
    }

    companion object {
        const val VERSION = 1
        const val TEMPLATE_FORMAT = "templateFormat"
        private const val SLOTS = "slots"

        /**
         * Serializes [template] as project JSON plus a `slots` table and
         * template metadata, so every clip style/effect shares the project
         * codec exactly.
         */
        fun encode(template: ProjectTemplate): String {
            val synthetic = Project(
                id = template.id,
                name = template.name,
                createdAt = template.createdAt,
                updatedAt = template.updatedAt,
                width = template.width,
                height = template.height,
                originalWidth = template.width,
                originalHeight = template.height,
                fps = template.fps,
                tracks = template.tracks,
                colorAdjust = template.colorAdjust,
                canvasBackground = template.canvasBackground,
                markers = template.markers,
                beatPulse = template.beatPulse,
                originalAudio = template.originalAudio,
            )
            val root = JSONObject(TimelineJson.encode(synthetic)).apply {
                put(TEMPLATE_FORMAT, VERSION)
                put("description", template.description)
                put("builtin", template.builtin)
                put("templateCreatedAt", template.createdAt)
                put("templateUpdatedAt", template.updatedAt)
                put(
                    SLOTS,
                    JSONArray().apply {
                        template.orderedSlots.forEach { slot ->
                            put(
                                JSONObject().apply {
                                    put("id", slot.id)
                                    put("index", slot.index)
                                    put("clipId", slot.clipId)
                                    put("kind", slot.kind.name)
                                    put("durationMs", slot.durationMs)
                                    put("label", slot.label)
                                },
                            )
                        }
                    },
                )
            }
            return root.toString()
        }

        /** Returns null for malformed / unknown-format template JSON. */
        fun decode(text: String): ProjectTemplate? = runCatching {
            val root = JSONObject(text)
            if (root.optInt(TEMPLATE_FORMAT, 0) != VERSION) return null
            val project = TimelineJson.decode(text) ?: return null
            val slotsJson = root.optJSONArray(SLOTS) ?: JSONArray()
            val slots = (0 until slotsJson.length()).mapNotNull { i ->
                val item = slotsJson.optJSONObject(i) ?: return@mapNotNull null
                val id = item.optString("id")
                val clipId = item.optString("clipId")
                if (id.isBlank() || clipId.isBlank()) return@mapNotNull null
                val kind = TemplateSlotKind.entries
                    .firstOrNull { it.name == item.optString("kind") }
                    ?: return@mapNotNull null
                TemplateSlot(
                    id = id,
                    index = item.optInt("index", i + 1).coerceAtLeast(1),
                    clipId = clipId,
                    kind = kind,
                    durationMs = item.optLong("durationMs", 0L).coerceAtLeast(1L),
                    label = item.optString("label", ""),
                )
            }.sortedBy { it.index }
            ProjectTemplate(
                id = project.id,
                name = project.name,
                description = root.optString("description", ""),
                builtin = root.optBoolean("builtin", false),
                createdAt = root.optLong("templateCreatedAt", project.createdAt),
                updatedAt = root.optLong("templateUpdatedAt", project.updatedAt),
                width = project.width,
                height = project.height,
                fps = project.fps,
                colorAdjust = project.colorAdjust,
                canvasBackground = project.canvasBackground,
                markers = project.markers.toList(),
                beatPulse = project.beatPulse,
                originalAudio = project.originalAudio,
                tracks = project.tracks,
                slots = slots,
            )
        }.getOrNull()
    }
}
