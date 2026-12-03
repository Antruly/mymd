package com.mymd.app.data

import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TimelineJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectBundleTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store(name: String): ProjectStore {
        var clock = 1_000L
        return ProjectStore(File(temp.root, name)) { clock++ }
    }

    private fun clip(sourcePath: String) = Clip(
        id = "c1",
        sourcePath = sourcePath,
        sourceDurationMs = 5_000L,
        inMs = 0L,
        outMs = 5_000L,
        timelineStartMs = 0L,
    )

    private fun withClip(store: ProjectStore, name: String, sourcePath: String): Project {
        val created = store.create(name)
        return store.save(
            created.copy(
                tracks = created.tracks.map { track ->
                    if (track.kind.name == "VIDEO") track.copy(clips = listOf(clip(sourcePath))) else track
                },
            ),
        )
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    @Test
    fun exportImportRoundTripKeepsTracksButUsesANewId() {
        val source = store("source")
        val mediaDir = File(temp.root, "source/seed/media").apply { mkdirs() }
        val media = File(mediaDir, "clip.mp4").apply { writeText("video-bytes") }
        val project = withClip(source, "迁移工程", media.absolutePath)
        val zip = File(temp.root, "export.mymdproj")
        ProjectBundle.export(project, source, zip)
        assertTrue(zip.length() > 0L)

        val target = store("target")
        val imported = ProjectBundle.importZip(zip, target)
        assertNotEquals(project.id, imported.project.id)
        assertEquals(project.tracks, imported.project.tracks)
        assertEquals(project.name, imported.project.name)
        assertEquals(imported.project, target.load(imported.projectId))
        val bundled = File(temp.root, "target/${imported.projectId}/media/clip.mp4")
        assertTrue(bundled.isFile)
        assertEquals("video-bytes", bundled.readText())
        val leftovers = File(temp.root, "target").listFiles()!!.filter { it.name.startsWith(".import-") }
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun importRelinksMediaWhenTheOriginalPathIsGone() {
        val source = store("source")
        val mediaDir = File(temp.root, "source/seed/media").apply { mkdirs() }
        val media = File(mediaDir, "clip.mp4").apply { writeText("payload") }
        val project = withClip(source, "搬家", media.absolutePath)
        val zip = File(temp.root, "move.mymdproj")
        ProjectBundle.export(project, source, zip)
        // Simulate importing on another device: the absolute path no longer exists.
        assertTrue(media.delete())

        val target = store("target")
        val imported = ProjectBundle.importZip(zip, target)
        val path = imported.project.tracks.first { it.kind.name == "VIDEO" }.clips.single().sourcePath
        assertTrue(path, path.startsWith(File(temp.root, "target/${imported.projectId}").absolutePath))
        assertEquals("payload", File(path).readText())
    }

    @Test
    fun importingTheSameBundleTwiceRenamesTheSecondCopy() {
        val source = store("source")
        val project = source.create("同名工程")
        val zip = File(temp.root, "twice.mymdproj")
        ProjectBundle.export(project, source, zip)

        val target = store("target")
        val first = ProjectBundle.importZip(zip, target)
        val second = ProjectBundle.importZip(zip, target)
        assertNotEquals(first.project.id, second.project.id)
        assertEquals("同名工程", first.project.name)
        assertEquals("同名工程 (2)", second.project.name)
        assertEquals(2, target.list().size)
    }

    @Test
    fun manifestChecksRejectWithClearMessages() {
        val store = store("projects")
        val validProject = TimelineJson.encode(
            store.create("可读").copy(tracks = emptyList()),
        )

        val missing = File(temp.root, "missing.mymdproj")
        writeZip(missing, mapOf("project.json" to validProject))
        val missingError = assertThrows(ProjectBundleException::class.java) {
            ProjectBundle.importZip(missing, store)
        }
        assertEquals(ProjectBundle.MESSAGE_MISSING_MANIFEST, missingError.message)

        val broken = File(temp.root, "broken.mymdproj")
        writeZip(broken, mapOf("manifest.json" to "{not json"))
        assertEquals(
            ProjectBundle.MESSAGE_BAD_MANIFEST,
            assertThrows(ProjectBundleException::class.java) {
                ProjectBundle.importZip(broken, store)
            }.message,
        )

        val foreign = File(temp.root, "foreign.mymdproj")
        writeZip(
            foreign,
            mapOf(
                "manifest.json" to """{"app":"Other","format":1,"version":1}""",
                "project.json" to validProject,
            ),
        )
        assertEquals(
            ProjectBundle.MESSAGE_NOT_MYMD,
            assertThrows(ProjectBundleException::class.java) {
                ProjectBundle.importZip(foreign, store)
            }.message,
        )

        val newer = File(temp.root, "newer.mymdproj")
        writeZip(
            newer,
            mapOf(
                "manifest.json" to """{"app":"MyMD","format":99,"version":1}""",
                "project.json" to validProject,
            ),
        )
        assertEquals(
            ProjectBundle.MESSAGE_NEWER,
            assertThrows(ProjectBundleException::class.java) {
                ProjectBundle.importZip(newer, store)
            }.message,
        )

        val newerProject = File(temp.root, "newer-project.mymdproj")
        writeZip(
            newerProject,
            mapOf(
                "manifest.json" to """{"app":"MyMD","format":1,"version":1}""",
                "project.json" to """{"version":99,"id":"p","tracks":[]}""",
            ),
        )
        assertEquals(
            ProjectBundle.MESSAGE_NEWER,
            assertThrows(ProjectBundleException::class.java) {
                ProjectBundle.importZip(newerProject, store)
            }.message,
        )

        val noProject = File(temp.root, "noproject.mymdproj")
        writeZip(noProject, mapOf("manifest.json" to """{"app":"MyMD","format":1,"version":1}"""))
        assertEquals(
            ProjectBundle.MESSAGE_BAD_PROJECT,
            assertThrows(ProjectBundleException::class.java) {
                ProjectBundle.importZip(noProject, store)
            }.message,
        )

        // Rejections leave no half-imported directory behind.
        assertTrue(File(temp.root, "projects").listFiles().orEmpty().none { it.name.startsWith(".import-") })
    }
}
