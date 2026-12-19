package com.mymd.app.debug

import com.mymd.app.data.ProjectStore
import com.mymd.app.model.Clip
import com.mymd.app.model.Project
import com.mymd.app.model.TextOverlay
import com.mymd.app.model.Track
import com.mymd.app.model.TrackKind
import com.mymd.app.model.Transform
import java.util.UUID

/**
 * Builds the 30-minute editor stress fixture from one source video (issues
 * #22b / #109): 60 back-to-back copies on V1, 20 PiP clips on V2, a text clip
 * every 2 minutes and a sticker every 3 minutes — 105 clips across four
 * layers. The first text, sticker and PiP clips overlap around 13 s so the
 * benchmark can measure a four-layer preview frame rate.
 *
 * Kept free of Android media APIs so `scripts/make_stress_project.sh` and the
 * `生成长片压测工程` debug action can produce exactly the same JSON shape.
 */
object StressProjectFactory {

    const val PROJECT_ID = "stress-30min"
    const val PROJECT_NAME = "长片压测"

    /** Back-to-back copies of the source clip on V1. */
    const val VIDEO_COPIES = 60

    /** PiP clips: one every 90 s, 20 s long starting 10 s into each cycle. */
    const val PIP_EVERY_MS = 90_000L
    const val PIP_START_OFFSET_MS = 10_000L
    const val PIP_LENGTH_MS = 20_000L

    /** Text overlay spacing, offset and length (overlaps PiP from 12–22 s). */
    const val TEXT_EVERY_MS = 2 * 60 * 1000L
    const val TEXT_START_OFFSET_MS = 12_000L
    const val TEXT_LENGTH_MS = 10_000L

    /** Sticker spacing, offset and length (all four layers overlap 13–22 s). */
    const val STICKER_EVERY_MS = 3 * 60 * 1000L
    const val STICKER_START_OFFSET_MS = 13_000L
    const val STICKER_LENGTH_MS = 10_000L

    /** Playhead where all four preview layers are visible. */
    const val FOUR_LAYER_PLAYHEAD_MS = 13_000L

    /** One built-in id, so the fixture needs no imported sticker file. */
    const val STICKER_ASSET = "builtin:star"

    /**
     * Builds the project in memory. [sourceDurationMs] is the full source
     * length; each V1/PiP clip plays all of it (capped to the timing window).
     * For a 30 s source the timeline is 60 × 30 s = 30 min and holds 105 clips.
     */
    fun build(
        sourcePath: String,
        sourceDurationMs: Long,
        id: String = PROJECT_ID,
        name: String = PROJECT_NAME,
        now: Long = System.currentTimeMillis(),
    ): Project {
        val duration = sourceDurationMs.coerceAtLeast(1L)
        val totalMs = duration * VIDEO_COPIES
        val video = (0 until VIDEO_COPIES).map { index ->
            Clip(
                id = "vc${index + 1}",
                sourcePath = sourcePath,
                sourceDurationMs = duration,
                inMs = 0L,
                outMs = duration,
                timelineStartMs = index * duration,
            )
        }
        val pipLength = PIP_LENGTH_MS.coerceAtMost(duration)
        val pip = (0L until totalMs step PIP_EVERY_MS).mapIndexed { index, start ->
            Clip(
                id = "pi${index + 1}",
                sourcePath = sourcePath,
                sourceDurationMs = duration,
                inMs = 0L,
                outMs = pipLength,
                timelineStartMs = (start + PIP_START_OFFSET_MS)
                    .coerceAtMost((totalMs - pipLength).coerceAtLeast(0L)),
                transform = Transform(scale = 0.35f, x = 0.28f, y = 0.24f),
            )
        }
        val text = (0L until totalMs step TEXT_EVERY_MS).mapIndexed { index, start ->
            Clip(
                id = "tx${index + 1}",
                sourcePath = "",
                sourceDurationMs = 0L,
                inMs = 0L,
                outMs = TEXT_LENGTH_MS,
                timelineStartMs = (start + TEXT_START_OFFSET_MS)
                    .coerceAtMost((totalMs - TEXT_LENGTH_MS).coerceAtLeast(0L)),
                text = TextOverlay(
                    text = "压测文字 ${index + 1}",
                    sizePx = 56,
                    colorHex = "#FFD400",
                    strokePx = 2,
                    enterAnim = "FADE",
                    exitAnim = "FADE",
                    animMs = 400,
                ),
                transform = Transform(y = -0.30f),
            )
        }
        val sticker = (0L until totalMs step STICKER_EVERY_MS).mapIndexed { index, start ->
            Clip(
                id = "st${index + 1}",
                sourcePath = "",
                sourceDurationMs = 0L,
                inMs = 0L,
                outMs = STICKER_LENGTH_MS,
                timelineStartMs = (start + STICKER_START_OFFSET_MS)
                    .coerceAtMost((totalMs - STICKER_LENGTH_MS).coerceAtLeast(0L)),
                stickerAsset = STICKER_ASSET,
                transform = Transform(scale = 0.35f, x = 0.30f, y = -0.30f),
            )
        }
        return Project(
            id = id,
            name = name,
            createdAt = now,
            updatedAt = now,
            width = 1080,
            height = 1920,
            fps = 30,
            // PiP track first (topmost); the base V1 track must stay the last
            // VIDEO track so `videoTrack()` still resolves to V1.
            tracks = listOf(
                Track(
                    id = "t0",
                    kind = TrackKind.VIDEO,
                    clips = pip,
                    name = "画中画 1",
                ),
                Track(
                    id = "t1",
                    kind = TrackKind.VIDEO,
                    clips = video,
                    name = "V1",
                ),
                Track(
                    id = "t2",
                    kind = TrackKind.TEXT,
                    clips = text,
                    name = "文字 1",
                ),
                Track(
                    id = "t3",
                    kind = TrackKind.STICKER,
                    clips = sticker,
                    name = "贴纸 1",
                ),
            ),
            playheadMs = if (totalMs > FOUR_LAYER_PLAYHEAD_MS) FOUR_LAYER_PLAYHEAD_MS else 0L,
        )
    }

    /** Builds and saves the fixture; overwrites an older one with the same id. */
    fun create(
        store: ProjectStore,
        sourcePath: String,
        sourceDurationMs: Long,
        id: String = PROJECT_ID,
        name: String = PROJECT_NAME,
    ): Project = store.save(build(sourcePath, sourceDurationMs, id = id, name = name))

    /** Stable media name the adb script writes into the project. */
    const val SOURCE_FILE_NAME = "stress_1080p.mp4"

    /** Fresh id used when the debug action must not overwrite an existing run. */
    fun freshId(): String = "stress-${UUID.randomUUID().toString().take(8)}"
}
