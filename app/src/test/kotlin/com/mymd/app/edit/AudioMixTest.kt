package com.mymd.app.edit

import com.mymd.app.model.Clip
import com.mymd.app.model.DenoisePreset
import com.mymd.app.model.TimelineJson
import com.mymd.app.model.VoicePreset
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Project
import com.mymd.app.render.RenderPlanBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioMixTest {

    private fun clip(
        id: String = "a",
        start: Long = 1_000L,
        inMs: Long = 0L,
        outMs: Long = 4_000L,
        volume: Float = 1f,
        muted: Boolean = false,
        fadeInMs: Int = 0,
        fadeOutMs: Int = 0,
    ) = Clip(
        id = id,
        sourcePath = "/audio/$id.m4a",
        sourceDurationMs = 10_000L,
        inMs = inMs,
        outMs = outMs,
        timelineStartMs = start,
        volume = volume,
        muted = muted,
        fadeInMs = fadeInMs,
        fadeOutMs = fadeOutMs,
    )

    private fun project(vararg tracks: Track) = Project(
        id = "p",
        name = "音频测试",
        createdAt = 1L,
        updatedAt = 2L,
        tracks = tracks.toList(),
    )

    private fun videoTrack(id: String = "v") = Track(
        id = id,
        kind = TrackKind.VIDEO,
        clips = listOf(
            Clip(
                id = "$id-clip",
                sourcePath = "/video/$id.mp4",
                sourceDurationMs = 4_000L,
                inMs = 0L,
                outMs = 4_000L,
                timelineStartMs = 0L,
            ),
        ),
    )

    @Test
    fun fadeInRampsFromZeroAndFadeOutRampsBackToZero() {
        val c = clip(volume = 0.8f, fadeInMs = 1_000, fadeOutMs = 1_000)

        assertEquals(0f, AudioMix.clipGainAt(c, 1_000L, true), 0.0001f)
        assertEquals(0.4f, AudioMix.clipGainAt(c, 1_500L, true), 0.0001f)
        assertEquals(0.8f, AudioMix.clipGainAt(c, 2_500L, true), 0.0001f)
        assertEquals(0.4f, AudioMix.clipGainAt(c, 4_500L, true), 0.0001f)
        assertEquals(0f, AudioMix.clipGainAt(c, 4_999L, true), 0.001f)
        // Half-open range: the end position belongs to nothing.
        assertEquals(0f, AudioMix.clipGainAt(c, 5_000L, true), 0f)
        assertEquals(0f, AudioMix.clipGainAt(c, 999L, true), 0f)
    }

    @Test
    fun volumeAboveFullScaleIsKept() {
        val c = clip(volume = 1.5f)
        assertEquals(1.5f, AudioMix.clipGainAt(c, 2_000L, true), 0.0001f)
    }

    @Test
    fun mutedOriginalAudioSilencesVideoClips() {
        val c = clip(volume = 1f)
        assertEquals(0f, AudioMix.clipGainAt(c, 2_000L, originalAudio = false), 0f)
    }

    @Test
    fun clipMuteWinsOverItsVolume() {
        val c = clip(volume = 1.4f, muted = true)
        assertEquals(0f, AudioMix.clipGainAt(c, 2_000L, true), 0f)
    }

    @Test
    fun peakWarningFiresOnlyAboveFullScale() {
        assertTrue(AudioMix.peakWarning(listOf(1f, 1f, 1f)))
        assertTrue(AudioMix.peakWarning(listOf(0.8f, 0.4f)))
        assertFalse(AudioMix.peakWarning(listOf(0.8f, 0.2f)))
        assertFalse(AudioMix.peakWarning(listOf(0f, 0f)))
    }

    @Test
    fun mixChainOrdersVolumeFadeDelayMixAndLimiter() {
        val graph = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "0:a",
                    startMs = 500L,
                    durationMs = 2_000L,
                    volume = 1.2f,
                    fadeInMs = 500,
                    fadeOutMs = 500,
                ),
                AudioMix.Input(label = "1:a", startMs = 0L, durationMs = 1_000L),
                AudioMix.Input(label = "acat", timed = true),
            ),
        )

        val volumeAt = graph.indexOf("volume=")
        val fadeAt = graph.indexOf("afade=t=in")
        val fadeOutAt = graph.indexOf("afade=t=out")
        val delayAt = graph.indexOf("adelay=500|500")
        val mixAt = graph.indexOf("amix=inputs=3:normalize=0")
        val limitAt = graph.indexOf("alimiter=limit=0.89:level=false")
        assertTrue(volumeAt in 0 until fadeAt)
        assertTrue(fadeAt in 0 until fadeOutAt)
        assertTrue(fadeOutAt in 0 until delayAt)
        assertTrue(delayAt in 0 until mixAt)
        assertTrue(mixAt in 0 until limitAt)
        assertTrue(graph.trimEnd(';').endsWith("[aout]"))
        // The already-timed concat bed must not be delayed a second time.
        assertTrue(graph.contains("[acat]volume=1[am2]"))
    }

    @Test
    fun deviceChainUsesMillisecondDelaySecondsAndTransparentLimiter() {
        // Values verified against a real export (issue #19b): adelay takes
        // milliseconds, afade takes seconds, and alimiter must not auto-level
        // a quiet mix upward.
        val graph = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "1:a",
                    startMs = 1_000L,
                    durationMs = 4_000L,
                    volume = 0.8f,
                    fadeInMs = 500,
                ),
            ),
        )
        assertTrue(graph.contains("volume=0.8,afade=t=in:st=0:d=0.500"))
        assertTrue(graph.contains("adelay=1000|1000"))
        assertTrue(graph.contains("alimiter=limit=0.89:level=false"))
        // Only one gain stage per source: the clip volume appears once.
        assertEquals(1, Regex("volume=").findAll(graph).count())
    }

    @Test
    fun sixVoicePresetsMapToDistinctFfmpegFilters() {
        assertEquals(6, VoicePreset.entries.size)
        assertEquals(
            listOf("大叔", "萝莉", "机器人", "混响", "回声", "变速"),
            VoicePreset.entries.map { it.label },
        )
        assertTrue(AudioMix.voiceFilter(VoicePreset.UNCLE).contains("asetrate=48000*0.78"))
        assertTrue(AudioMix.voiceFilter(VoicePreset.UNCLE).contains("atempo=1.2820513"))
        assertTrue(AudioMix.voiceFilter(VoicePreset.LOLI).contains("asetrate=48000*1.28"))
        assertTrue(AudioMix.voiceFilter(VoicePreset.LOLI).contains("atempo=0.78125"))
        assertTrue(AudioMix.voiceFilter(VoicePreset.ROBOT).contains("afftfilt="))
        assertTrue(AudioMix.voiceFilter(VoicePreset.REVERB).contains("aecho=0.8:0.85:40|55|70"))
        assertTrue(AudioMix.voiceFilter(VoicePreset.ECHO).contains("aecho=0.8:0.9:400|800"))
        assertEquals("atempo=1.3", AudioMix.voiceFilter(VoicePreset.SPEED))
        assertEquals(6, VoicePreset.entries.map { AudioMix.voiceFilter(it) }.toSet().size)
    }

    @Test
    fun denoisePresetsUseAfftdnWithIncreasingStrength() {
        assertEquals(listOf("弱", "中", "强"), DenoisePreset.entries.map { it.label })
        assertEquals("afftdn=nr=6:nf=-35:nt=w", AudioMix.denoiseFilter(DenoisePreset.WEAK))
        assertEquals("afftdn=nr=12:nf=-28:nt=w", AudioMix.denoiseFilter(DenoisePreset.MEDIUM))
        assertEquals("afftdn=nr=18:nf=-22:nt=w", AudioMix.denoiseFilter(DenoisePreset.STRONG))
        val levels = DenoisePreset.entries
        assertTrue(levels[0].nr < levels[1].nr && levels[1].nr < levels[2].nr)
        assertTrue(levels[0].nf < levels[1].nf && levels[1].nf < levels[2].nf)
    }

    @Test
    fun effectChainOrdersDenoiseBeforeVoiceAndTrimsToClipSlot() {
        val chain = AudioMix.effectChain(VoicePreset.ECHO, DenoisePreset.MEDIUM)
        val denoiseAt = chain.indexOf("afftdn=")
        val voiceAt = chain.indexOf("aecho=")
        assertTrue(denoiseAt >= 0 && denoiseAt < voiceAt)
        assertTrue(AudioMix.hasEffect(null, DenoisePreset.WEAK))
        assertTrue(AudioMix.hasEffect(VoicePreset.SPEED, null))
        assertFalse(AudioMix.hasEffect(null, null))
        assertEquals("", AudioMix.effectChain(null, null))
        assertEquals("", AudioMix.effectChainTrimmed(null, null, 2_000L))
        val trimmed = AudioMix.effectChainTrimmed(VoicePreset.SPEED, null, 2_000L)
        assertEquals(
            "atempo=1.3,apad=whole_dur=2.000,atrim=start=0:end=2.000",
            trimmed,
        )
    }

    @Test
    fun mixGraphAppliesEffectsBetweenVolumeAndSpeedWithSlotPadding() {
        val graph = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "0:a",
                    startMs = 500L,
                    durationMs = 2_000L,
                    volume = 0.8f,
                    fadeInMs = 200,
                    speed = 1.5f,
                    voice = VoicePreset.UNCLE,
                    denoise = DenoisePreset.WEAK,
                ),
            ),
        )
        val volumeAt = graph.indexOf("volume=0.8")
        val denoiseAt = graph.indexOf("afftdn=nr=6:nf=-35:nt=w")
        val voiceAt = graph.indexOf("asetrate=48000*0.78")
        val speedAt = graph.indexOf("atempo=1.5")
        val padAt = graph.indexOf("apad=whole_dur=2.000,atrim=start=0:end=2.000")
        val fadeAt = graph.indexOf("afade=t=in")
        assertTrue(volumeAt in 0 until denoiseAt)
        assertTrue(denoiseAt in 0 until voiceAt)
        assertTrue(voiceAt in 0 until speedAt)
        assertTrue(speedAt in 0 until padAt)
        assertTrue(padAt in 0 until fadeAt)
        // Pre-effect resample to 48 kHz so asetrate's base matches the preset.
        assertTrue(graph.contains("aresample=48000,afftdn="))
    }

    @Test
    fun videoClipEffectsLandInVideoAudioChainOfExportPlan() {
        val video = Clip(
            id = "v1",
            sourcePath = "/video/v.mp4",
            sourceDurationMs = 4_000L,
            inMs = 0L,
            outMs = 4_000L,
            timelineStartMs = 0L,
            voice = VoicePreset.ECHO,
            denoise = DenoisePreset.STRONG,
        )
        val p = project(Track("v", TrackKind.VIDEO, listOf(video)))
        val args = TimelineExportPlan.build(
            project = p,
            output = "/tmp/out.mp4",
            textFiles = emptyMap(),
            fontFile = "",
        )
        val filter = args[args.indexOf("-filter_complex") + 1]
        val denoiseAt = filter.indexOf("afftdn=nr=18:nf=-22:nt=w")
        val voiceAt = filter.indexOf("aecho=0.8:0.9:400|800:0.45|0.25")
        assertTrue(denoiseAt in 0 until voiceAt)
        assertTrue(filter.contains("apad=whole_dur=4.000,atrim=start=0:end=4.000"))
    }

    @Test
    fun clipVoiceAndDenoiseSurviveJsonRoundTrip() {
        val c = clip().copy(voice = VoicePreset.LOLI, denoise = DenoisePreset.STRONG)
        val p = project(Track("a1", TrackKind.AUDIO, listOf(c)))
        val decoded = TimelineJson.decode(TimelineJson.encode(p))
        assertTrue(decoded != null)
        val out = decoded!!.tracks.single().clips.single()
        assertEquals(VoicePreset.LOLI, out.voice)
        assertEquals(DenoisePreset.STRONG, out.denoise)
        // Old projects without the keys load as dry / no denoise.
        val plain = TimelineJson.decode(
            TimelineJson.encode(project(Track("a1", TrackKind.AUDIO, listOf(clip())))),
        )!!.tracks.single().clips.single()
        assertEquals(null, plain.voice)
        assertEquals(null, plain.denoise)
    }

    @Test
    fun threeTrackSumWarningMatchesTrackVolumes() {
        val p = project(
            Track(
                "a1", TrackKind.AUDIO,
                listOf(clip("a", start = 0L, volume = 0.7f)),
            ),
            Track(
                "a2", TrackKind.AUDIO,
                listOf(clip("b", start = 0L, volume = 0.6f)),
            ),
            Track(
                "a3", TrackKind.AUDIO,
                listOf(clip("c", start = 0L, volume = 0.4f)),
            ),
        )
        val gains = p.tracks.flatMap { it.clips }
            .map { AudioMix.clipGainAt(it, 1_000L, originalAudio = true) }
        assertTrue(AudioMix.peakWarning(gains))
    }

    @Test
    fun trackVolumeMultipliesClipGainAndMixGraphStage() {
        val c = clip(volume = 0.8f)
        assertEquals(0.4f, AudioMix.clipGainAt(c, 2_000L, true, trackVolume = 0.5f), 0.0001f)
        assertEquals(0f, AudioMix.clipGainAt(c, 2_000L, true, trackVolume = 0f), 0f)
        assertEquals(0.8f, AudioMix.clipGainAt(c, 2_000L, true), 0.0001f)

        val constant = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "0:a",
                    startMs = 0L,
                    durationMs = 1_000L,
                    volume = 0.8f,
                    trackVolume = 0.5f,
                ),
            ),
        )
        assertTrue(constant.contains("[0:a]asetpts=PTS-STARTPTS,volume=0.4"))

        val envelope = AudioMix.mixGraph(
            listOf(
                AudioMix.Input(
                    label = "1:a",
                    startMs = 0L,
                    durationMs = 1_000L,
                    volumeExpr = "volume='0.8':eval=frame",
                    trackVolume = 0.5f,
                ),
            ),
        )
        assertTrue(envelope.contains("volume='0.8':eval=frame,volume=0.5"))

        val p = project(
            videoTrack(),
            Track(
                "a1",
                TrackKind.AUDIO,
                listOf(clip("a", start = 0L, inMs = 0L, outMs = 4_000L)),
                volume = 0.5f,
            ),
        )
        val args = TimelineExportPlan.build(
            project = p,
            output = "/tmp/out.mp4",
            textFiles = emptyMap(),
            fontFile = "",
        )
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertTrue(filter.contains("volume=0.5"))
    }

    @Test
    fun soloIsMonitoringOnlyAndIgnoredByExportAndLoudness() {
        val base = project(
            videoTrack(),
            Track(
                "a1",
                TrackKind.AUDIO,
                listOf(clip("a", start = 0L, inMs = 0L, outMs = 4_000L)),
                volume = 0.8f,
            ),
        )
        val soloed = base.copy(
            tracks = base.tracks.map { it.copy(solo = true) },
        )
        val baseArgs = TimelineExportPlan.build(
            project = base,
            output = "/tmp/out.mp4",
            textFiles = emptyMap(),
            fontFile = "",
        )
        val soloArgs = TimelineExportPlan.build(
            project = soloed,
            output = "/tmp/out.mp4",
            textFiles = emptyMap(),
            fontFile = "",
        )
        assertEquals(baseArgs, soloArgs)

        val baseLoud = AudioMix.loudness(base, mapOf("a" to 0.5f))
        val soloLoud = AudioMix.loudness(soloed, mapOf("a" to 0.5f))
        assertEquals(baseLoud.masterRms, soloLoud.masterRms, 0f)
        assertEquals(baseLoud.masterPeak, soloLoud.masterPeak, 0f)

        val plan = RenderPlanBuilder.from(soloed, atMs = 1_000L)
        assertEquals(0.8f, plan.volumeAt("a", 2_000L), 0.0001f)
    }

    @Test
    fun loudnessEstimatesEachTrackAndMasterIncludingMute() {
        val c1 = clip("a", start = 0L, inMs = 0L, outMs = 4_000L)
        val c2 = clip("b", start = 0L, inMs = 0L, outMs = 4_000L)
        val p = project(
            Track("a1", TrackKind.AUDIO, listOf(c1)),
            Track("a2", TrackKind.AUDIO, listOf(c2), volume = 0.5f),
        )
        val mix = AudioMix.loudness(p, mapOf("a" to 0.5f, "b" to 0.5f))
        assertEquals(2, mix.tracks.size)
        val first = mix.tracks.first { it.trackId == "a1" }
        val second = mix.tracks.first { it.trackId == "a2" }
        assertEquals(0.5f, first.rms, 0.001f)
        assertEquals(-6.02f, first.db, 0.02f)
        assertEquals(0.25f, second.rms, 0.001f)
        assertEquals(-12.04f, second.db, 0.02f)
        assertEquals(0.559017f, mix.masterRms, 0.001f)
        assertEquals(-5.05f, mix.masterDb, 0.02f)
        assertTrue(mix.clipping)

        val muted = p.copy(tracks = p.tracks.map { if (it.id == "a2") it.copy(muted = true) else it })
        val mutedMix = AudioMix.loudness(muted, mapOf("a" to 0.5f, "b" to 0.5f))
        val mutedSecond = mutedMix.tracks.first { it.trackId == "a2" }
        assertTrue(mutedSecond.silent)
        assertEquals(Float.NEGATIVE_INFINITY, mutedSecond.db, 0f)
        assertEquals(0.5f, mutedMix.masterRms, 0.001f)
        assertEquals(-6.02f, mutedMix.masterDb, 0.02f)
        assertFalse(mutedMix.clipping)
    }

    @Test
    fun trackVolumeAndSoloRoundTripLegacyDefaults() {
        val p = project(
            Track(
                "a1",
                TrackKind.AUDIO,
                listOf(clip()),
                volume = 0.6f,
                solo = true,
            ),
        )
        val decoded = TimelineJson.decode(TimelineJson.encode(p))!!
        val track = decoded.tracks.single()
        assertEquals(0.6f, track.volume, 0f)
        assertTrue(track.solo)

        val legacyRoot = org.json.JSONObject(TimelineJson.encode(p))
        val legacyTrack = legacyRoot.getJSONArray("tracks").getJSONObject(0)
        legacyTrack.remove("volume")
        legacyTrack.remove("solo")
        val old = TimelineJson.decode(legacyRoot.toString())!!.tracks.single()
        assertEquals(1f, old.volume, 0f)
        assertFalse(old.solo)
    }

    @Test
    fun renderPlanAudioLayerScalesByTrackVolume() {
        val p = project(
            Track(
                "a1",
                TrackKind.AUDIO,
                listOf(clip("a", start = 0L, inMs = 0L, outMs = 4_000L)),
                volume = 0.5f,
            ),
        )
        val plan = RenderPlanBuilder.from(p, atMs = 1_000L)
        assertEquals(0.5f, plan.volumeAt("a", 2_000L), 0.0001f)
        assertEquals(0f, plan.volumeAt("a", 5_000L), 0f)
    }
}
