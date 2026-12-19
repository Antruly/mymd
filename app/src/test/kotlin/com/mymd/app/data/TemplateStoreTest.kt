package com.mymd.app.data

import com.mymd.app.model.Beauty
import com.mymd.app.model.BuiltinTemplates
import com.mymd.app.model.CanvasBackground
import com.mymd.app.model.CanvasBackgroundMode
import com.mymd.app.model.ChromaKey
import com.mymd.app.model.Clip
import com.mymd.app.model.ColorAdjust
import com.mymd.app.model.DenoisePreset
import com.mymd.app.model.Keyframe
import com.mymd.app.model.Marker
import com.mymd.app.model.Project
import com.mymd.app.model.TemplatePick
import com.mymd.app.model.TemplateSlotKind
import com.mymd.app.model.TextAnim
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import com.mymd.app.model.Transition
import com.mymd.app.model.TransitionKind
import com.mymd.app.model.durationMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TemplateStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store(): TemplateStore {
        var clock = 2_000L
        return TemplateStore(File(temp.root, "templates")) { clock++ }
    }

    private fun richProject(): Project {
        val videoClip = Clip(
            id = "v1",
            sourcePath = "/tmp/secret/clip-a.mp4",
            sourceDurationMs = 10_000L,
            inMs = 1_000L,
            outMs = 5_000L,
            timelineStartMs = 0L,
            speed = 2f,
            volume = 0.8f,
            transform = Transform(scale = 1.1f, x = 0.05f, y = -0.04f, rotation = 3f, alpha = 0.9f),
            keyframes = listOf(
                Keyframe(0L, "scale", 1f, "EASE_OUT"),
                Keyframe(1_000L, "scale", 1.2f, "EASE_IN_OUT"),
            ),
            chromaKey = ChromaKey(keyColor = 0x00FF00, strength = 60, shadow = 20, spill = 70),
            beauty = Beauty(smooth = 30, whiten = 20, rosy = 10),
            blend = com.mymd.app.model.BlendMode.SCREEN,
        )
        val videoClip2 = Clip(
            id = "v2",
            sourcePath = "/tmp/secret/clip-b.mp4",
            sourceDurationMs = 8_000L,
            inMs = 0L,
            outMs = 3_000L,
            timelineStartMs = 2_000L,
            transitionIn = Transition(TransitionKind.WHITE_FLASH, 300),
            vaultOrigin = "secret-blob-name",
        )
        val audioClip = Clip(
            id = "a1",
            sourcePath = "/tmp/secret/bgm.mp3",
            sourceDurationMs = 20_000L,
            inMs = 0L,
            outMs = 5_000L,
            timelineStartMs = 0L,
            volume = 0.7f,
            fadeInMs = 120,
            fadeOutMs = 240,
            denoise = DenoisePreset.STRONG,
        )
        val textClip = Clip(
            id = "t1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 2_000L,
            timelineStartMs = 200L,
            text = TextOverlay(
                text = "标题",
                sizePx = 64,
                presetId = "gradient",
                colorHex = "#4FE3FF",
                colorHex2 = "#8C5CFF",
                enterAnim = TextAnim.FADE_IN,
                exitAnim = TextAnim.FADE,
                animMs = 450,
            ),
        )
        val builtinSticker = Clip(
            id = "s1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 1_500L,
            timelineStartMs = 0L,
            stickerAsset = "builtin:arrow",
            loopAnim = TextAnim.FLOAT,
        )
        val importedSticker = Clip(
            id = "s2",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 1_000L,
            timelineStartMs = 2_000L,
            stickerPath = "/tmp/secret/sticker.png",
            enterAnim = TextAnim.POP,
        )
        val effect = Clip(
            id = "e1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 5_000L,
            timelineStartMs = 0L,
            effectId = "GLOW",
            strength = 0.4f,
        )
        val filter = Clip(
            id = "f1",
            sourcePath = "",
            sourceDurationMs = 0L,
            inMs = 0L,
            outMs = 5_000L,
            timelineStartMs = 0L,
            filterId = "WARM",
            strength = 0.6f,
        )
        return Project(
            id = "proj-1",
            name = "旅行工程",
            createdAt = 100L,
            updatedAt = 200L,
            width = 1080,
            height = 1920,
            fps = 30,
            colorAdjust = ColorAdjust(brightness = 4, contrast = 6, saturation = 10, warmth = 14, sharpen = 6),
            canvasBackground = CanvasBackground(
                mode = CanvasBackgroundMode.GRADIENT,
                gradientStart = 0xFF0F2027.toInt(),
                gradientEnd = 0xFF2C5364.toInt(),
            ),
            markers = listOf(Marker(atMs = 500L, beat = true, label = "拍点")),
            beatPulse = true,
            tracks = listOf(
                Track("fx-filter", TrackKind.FILTER, listOf(filter), name = "滤镜 1"),
                Track("fx-effect", TrackKind.EFFECT, listOf(effect), name = "特效 1"),
                Track("v-track", TrackKind.VIDEO, listOf(videoClip, videoClip2), name = "V1"),
                Track("a-track", TrackKind.AUDIO, listOf(audioClip), name = "A1"),
                Track("t-track", TrackKind.TEXT, listOf(textClip), name = "文字 1"),
                Track("s-track", TrackKind.STICKER, listOf(builtinSticker, importedSticker), name = "贴纸 1"),
            ),
        )
    }

    @Test
    fun builtinsAreSixNamedLocalTemplatesWithSlotsAndRoundTrip() {
        val all = BuiltinTemplates.all()
        assertEquals(
            listOf("旅行 Vlog", "开箱", "口播", "卡点", "美食", "日常"),
            all.map { it.name },
        )
        assertEquals(6, all.map { it.id }.toSet().size)
        all.forEach { template ->
            assertTrue("${template.name} builtin", template.builtin)
            assertTrue("${template.name} slots", template.slots.isNotEmpty())
            assertEquals(
                template.slots.size,
                template.slots.map { it.index }.sorted().let { indexes ->
                    indexes.indices.map { indexes[it] == it + 1 }.count { it }
                },
            )
            val clipIds = template.tracks.flatMap { it.clips }.map { it.id }.toSet()
            template.slots.forEach { slot ->
                assertTrue("${template.name} slot clip ${slot.clipId}", slot.clipId in clipIds)
                assertTrue(slot.durationMs > 0L)
            }
            assertTrue(template.durationMs > 0L)
            assertTrue(template.slots.all { it.id.isNotBlank() })
            val text = TemplateStore.encode(template)
            assertFalse(text.contains("/tmp/"))
            assertFalse(text.contains("sourcePath\":\"/"))
            val decoded = TemplateStore.decode(text)
            assertNotNull("${template.name} decode", decoded)
            assertEquals(template, decoded)
        }
        val travel = BuiltinTemplates.find(BuiltinTemplates.TRAVEL_ID)!!
        assertTrue(travel.tracks.any { it.kind == TrackKind.TEXT })
        assertTrue(travel.tracks.any { it.kind == TrackKind.FILTER })
        assertTrue(travel.tracks.any { it.kind == TrackKind.EFFECT })
        assertFalse(travel.colorAdjust.isNeutral)
        val beat = BuiltinTemplates.find(BuiltinTemplates.BEAT_ID)!!
        assertTrue(beat.beatPulse)
        assertTrue(beat.markers.isNotEmpty())
        assertTrue(beat.slots.any { it.kind == TemplateSlotKind.AUDIO })
        assertTrue(beat.tracks.any { it.kind == TrackKind.AUDIO })
    }

    @Test
    fun fromProjectStripsMediaReferencesAndKeepsStructureStyleAndEffects() {
        val source = richProject()
        val template = com.mymd.app.model.ProjectTemplate.fromProject(source, "我的模板")

        assertEquals("我的模板", template.name)
        assertEquals("proj-1", template.id)
        assertFalse(template.builtin)
        assertEquals(source.tracks.size, template.tracks.size)
        source.tracks.zip(template.tracks).forEach { (before, after) ->
            assertEquals(before.id, after.id)
            assertEquals(before.kind, after.kind)
            assertEquals(before.clips.size, after.clips.size)
        }
        val allAfter = template.tracks.flatMap { it.clips }
        assertTrue(allAfter.all { it.sourcePath.isEmpty() })
        assertTrue(allAfter.all { it.vaultOrigin == null })
        assertTrue(allAfter.all { it.stickerPath == null })
        assertEquals(0L, allAfter.first { it.id == "v1" }.sourceDurationMs)

        // Slots: 2 visual clips + 1 audio clip + 1 imported sticker = 4.
        assertEquals(4, template.slots.size)
        assertEquals(
            mapOf(
                TemplateSlotKind.VIDEO to 2,
                TemplateSlotKind.AUDIO to 1,
                TemplateSlotKind.STICKER to 1,
            ),
            template.slots.groupingBy { it.kind }.eachCount(),
        )
        assertEquals(listOf(1, 2, 3, 4), template.orderedSlots.map { it.index })
        val slotById = template.slots.associateBy { it.clipId }
        val sourceV1 = source.tracks.first { it.id == "v-track" }.clips.first { it.id == "v1" }
        assertEquals(sourceV1.durationMs(), slotById.getValue("v1").durationMs)
        assertEquals(2_000L, slotById.getValue("v1").durationMs)
        assertEquals(5_000L, slotById.getValue("a1").durationMs)
        assertEquals(1_000L, slotById.getValue("s2").durationMs)
        assertNull(slotById["s1"]) // built-in sticker needs no media
        assertNull(slotById["t1"])
        assertNull(slotById["f1"])
        assertNull(slotById["e1"])

        // Structure / styles / effects retained.
        val video1 = template.tracks.first { it.id == "v-track" }.clips.first { it.id == "v1" }
        assertEquals(2f, video1.speed)
        assertEquals(0L, video1.inMs)
        assertEquals(4_000L, video1.outMs)
        assertEquals(sourceV1.transform, video1.transform)
        assertEquals(sourceV1.keyframes, video1.keyframes)
        assertEquals(sourceV1.chromaKey, video1.chromaKey)
        assertEquals(sourceV1.beauty, video1.beauty)
        assertEquals(sourceV1.blend, video1.blend)
        val video2 = template.tracks.first { it.id == "v-track" }.clips.first { it.id == "v2" }
        assertEquals(Transition(TransitionKind.WHITE_FLASH, 300), video2.transitionIn)
        assertEquals(2_000L, video2.timelineStartMs)
        val text = template.tracks.first { it.id == "t-track" }.clips.single()
        assertEquals("标题", text.text?.text)
        assertEquals("gradient", text.text?.presetId)
        assertEquals(TextAnim.FADE_IN, text.text?.enterAnim)
        assertEquals(450, text.text?.animMs)
        val sticker = template.tracks.first { it.id == "s-track" }.clips
        assertEquals("builtin:arrow", sticker.first { it.id == "s1" }.stickerAsset)
        assertEquals(TextAnim.FLOAT, sticker.first { it.id == "s1" }.loopAnim)
        val effect = template.tracks.first { it.kind == TrackKind.EFFECT }.clips.single()
        assertEquals("GLOW", effect.effectId)
        assertEquals(0.4f, effect.strength)
        val filter = template.tracks.first { it.kind == TrackKind.FILTER }.clips.single()
        assertEquals("WARM", filter.filterId)
        assertEquals(0.6f, filter.strength)
        assertEquals(source.colorAdjust, template.colorAdjust)
        assertEquals(source.canvasBackground, template.canvasBackground)
        assertEquals(source.markers, template.markers)
        assertEquals(source.beatPulse, template.beatPulse)

        // Serialized template contains no media path or vault marker.
        val encoded = TemplateStore.encode(template)
        assertFalse(encoded.contains("/tmp/secret"))
        assertFalse(encoded.contains("secret-blob-name"))
        assertFalse(encoded.contains("sticker.png"))
        val decoded = TemplateStore.decode(encoded)!!
        assertEquals(template, decoded)
    }

    @Test
    fun instantiateFillsSlotsByDurationAndKeepsStructure() {
        val travel = BuiltinTemplates.find(BuiltinTemplates.TRAVEL_ID)!!
        val picks = travel.orderedSlots.associate { slot ->
            slot.id to TemplatePick(
                sourcePath = "/media/${slot.id}.mp4",
                sourceDurationMs = 20_000L,
            )
        }
        val project = travel.instantiate(
            projectId = "new-1",
            name = "我的旅行",
            picks = picks,
            now = 12_345L,
        )
        assertEquals("new-1", project.id)
        assertEquals("我的旅行", project.name)
        assertEquals(12_345L, project.createdAt)
        assertEquals(12_345L, project.updatedAt)
        assertEquals(1080, project.width)
        assertEquals(1920, project.height)
        assertEquals(travel.colorAdjust, project.colorAdjust)
        assertEquals(travel.canvasBackground, project.canvasBackground)
        assertEquals(travel.tracks.size, project.tracks.size)
        travel.orderedSlots.forEach { slot ->
            val clip = project.tracks.flatMap { it.clips }.first { it.sourcePath == "/media/${slot.id}.mp4" }
            assertEquals(slot.durationMs, clip.durationMs())
            assertEquals(0L, clip.inMs)
            assertEquals(20_000L, clip.sourceDurationMs)
        }
        val text = project.tracks.first { it.kind == TrackKind.TEXT }.clips
        assertEquals(3, text.size)
        assertEquals("去远方", text.first().text?.text)
        assertTrue(project.tracks.any { it.kind == TrackKind.FILTER && it.clips.single().filterId == "WARM" })
        val freshIds = project.tracks.flatMap { it.clips }.map { it.id }.toSet()
        val templateIds = travel.tracks.flatMap { it.clips }.map { it.id }.toSet()
        assertTrue(freshIds.intersect(templateIds).isEmpty())

        // A photo uses the full slot duration even though it has no probe length.
        val firstSlot = travel.orderedSlots.first()
        val photoPicks = picks.toMutableMap()
        photoPicks[firstSlot.id] = TemplatePick("/media/photo.jpg", 0L, isPhoto = true)
        val withPhoto = travel.instantiate("new-2", "照片", photoPicks, 99L)
        val photoClip = withPhoto.tracks.first { it.kind == TrackKind.VIDEO }.clips
            .first { it.sourcePath == "/media/photo.jpg" }
        assertEquals(firstSlot.durationMs, photoClip.durationMs())
        assertEquals(firstSlot.durationMs, photoClip.sourceDurationMs)

        // A shorter video is clamped to its available length.
        val shortPicks = picks.toMutableMap()
        shortPicks[firstSlot.id] = TemplatePick("/media/short.mp4", 1_500L)
        val withShort = travel.instantiate("new-3", "短素材", shortPicks, 99L)
        val shortClip = withShort.tracks.first { it.kind == TrackKind.VIDEO }.clips
            .first { it.sourcePath == "/media/short.mp4" }
        assertEquals(1_500L, shortClip.durationMs())
    }

    @Test
    fun instantiateSupportsStickerAudioSpeedAndRejectsMissingPick() {
        val source = richProject()
        val template = com.mymd.app.model.ProjectTemplate.fromProject(source, "自定义")
        val picks = template.slots.associate { slot ->
            slot.id to when (slot.kind) {
                TemplateSlotKind.VIDEO -> TemplatePick("/media/${slot.id}.mp4", 9_000L)
                TemplateSlotKind.AUDIO -> TemplatePick("/media/${slot.id}.mp3", 9_000L)
                TemplateSlotKind.STICKER -> TemplatePick("/media/${slot.id}.png", 0L, isPhoto = true)
            }
        }
        val project = template.instantiate("p-new", "自定义工程", picks, 555L)
        val clips = project.tracks.flatMap { it.clips }.associateBy { it.sourcePath.ifEmpty { it.stickerPath ?: "" } }

        // Speed 2 with a 4 s source span => 2 s timeline duration (slot duration).
        val video1 = clips.getValue("/media/${template.slots.first { it.clipId == "v1" }.id}.mp4")
        assertEquals(2_000L, video1.durationMs())
        assertEquals(2f, video1.speed)
        assertEquals(1.1f, video1.transform.scale)
        assertEquals(2, video1.keyframes.size)
        assertNotNull(video1.chromaKey)
        assertNotNull(video1.beauty)

        val audio = clips.getValue("/media/${template.slots.first { it.clipId == "a1" }.id}.mp3")
        assertEquals(5_000L, audio.durationMs())
        assertEquals(0.7f, audio.volume)
        assertEquals(120, audio.fadeInMs)
        assertEquals(DenoisePreset.STRONG, audio.denoise)

        val sticker = clips.getValue("/media/${template.slots.first { it.clipId == "s2" }.id}.png")
        assertEquals("", sticker.sourcePath)
        assertEquals("/media/${template.slots.first { it.clipId == "s2" }.id}.png", sticker.stickerPath)
        assertEquals(1_000L, sticker.durationMs())

        try {
            template.instantiate("p-fail", "缺槽", picks - template.slots.first().id, 1L)
            fail("missing pick should throw")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("选择素材"))
        }

        // Built-in 卡点 keeps its retained speed on slot 2 and maps the audio slot.
        val beat = BuiltinTemplates.find(BuiltinTemplates.BEAT_ID)!!
        val beatPicks = beat.orderedSlots.associate { slot ->
            slot.id to TemplatePick(
                sourcePath = "/media/beat-${slot.id}.${if (slot.kind == TemplateSlotKind.AUDIO) "mp3" else "mp4"}",
                sourceDurationMs = 30_000L,
            )
        }
        val beatProject = beat.instantiate("p-beat", "卡点工程", beatPicks, 7L)
        val beatClips = beatProject.tracks.flatMap { it.clips }
        beat.orderedSlots.filter { it.kind == TemplateSlotKind.VIDEO }.forEach { slot ->
            val clip = beatClips.first { it.sourcePath.endsWith("beat-${slot.id}.mp4") }
            assertEquals(slot.durationMs, clip.durationMs())
        }
        assertTrue(beatClips.any { it.speed == 1.5f && it.durationMs() == 800L })
        assertTrue(beatClips.any { it.sourcePath.endsWith("beat-slot-5.mp3") && it.durationMs() == 3_200L })
        assertEquals(beat.markers, beatProject.markers)
        assertTrue(beatProject.beatPulse)
    }

    @Test
    fun storePersistsCustomTemplatesAndHidesMediaPaths() {
        val store = store()
        val builtins = store.list()
        assertEquals(6, builtins.size)
        assertTrue(builtins.all { it.builtin })

        val saved = store.saveFromProject(richProject(), "  我的 / 模板  ")!!
        assertFalse(saved.builtin)
        assertEquals("我的 模板", saved.name)
        assertEquals(4, saved.slots.size)
        assertNotNull(store.load(saved.id))
        assertEquals(7, store.list().size)
        assertTrue(store.list().first().builtin)

        val file = File(temp.root, "templates/${saved.id}.json")
        assertTrue(file.isFile)
        val text = file.readText()
        assertFalse(text.contains("/tmp/secret"))
        assertFalse(text.contains("secret-blob-name"))

        // Built-ins cannot be overwritten or deleted.
        val overridden = store.save(BuiltinTemplates.find(BuiltinTemplates.TRAVEL_ID)!!)
        assertNotEquals(BuiltinTemplates.TRAVEL_ID, overridden.id)
        assertFalse(overridden.builtin)
        assertNotNull(BuiltinTemplates.find(BuiltinTemplates.TRAVEL_ID))
        assertFalse(store.delete(BuiltinTemplates.TRAVEL_ID))
        assertFalse(store.delete("../escape"))

        assertTrue(store.delete(saved.id))
        assertEquals(7, store.list().size)
        assertNull(store.load(saved.id))
        assertTrue(store.delete(overridden.id))
        assertEquals(6, store.list().size)
    }

    @Test
    fun corruptTemplateFilesAndJsonAreIgnored() {
        val store = store()
        val dir = File(temp.root, "templates").apply { mkdirs() }
        File(dir, "broken.json").writeText("{ not json")
        File(dir, "wrong-format.json").writeText("""{"templateFormat":99,"version":1,"id":"x"}""")
        assertEquals(6, store.list().size)
        assertNull(TemplateStore.decode("not json"))
        assertNull(TemplateStore.decode(TimelineJson.encode(richProject().copy(id = "x"))))

        val parsed = TemplateStore.decode(TemplateStore.encode(BuiltinTemplates.all().last()))!!
        assertEquals("日常", parsed.name)
    }
}
