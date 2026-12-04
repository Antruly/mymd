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
 * Builds the 30-minute editor stress fixture from one source video (issue
 * #22b): 60 back-to-back copies on V1 plus a text clip every 2 minutes and a
 * sticker every 3 minutes, so the strip holds ~85 clips across three tracks.
 *
 * Kept free of Android media APIs so `scripts/make_stress_project.sh` and the
 * `生成长片压测工程` debug action can produce exactly the same JSON shape.
 */
object StressProjectFactory {

    const val PROJECT_ID = "stress-30min"
    const val PROJECT_NAME = "长片压测"

    /** Back-to-back copies of the source clip on V1. */
    const val VIDEO_COPIES = 60

    /** Text overlay spacing and length. */
    const val TEXT_EVERY_MS = 2 * 60 * 1000L
    const val TEXT_LENGTH_MS = 4_000L

    /** Sticker spacing and length. */
    const val STICKER_EVERY_MS = 3 * 60 * 1000L
    const val STICKER_LENGTH_MS = 3_000L

    /** One built-in id, so the fixture needs no imported sticker file. */
    const val STICKER_ASSET = "builtin:star"

    /**
     * Builds the project in memory. [sourceDurationMs] is the full source
     * length; each video clip plays all of it. For a 30 s source the timeline
     * is 60 × 30 s = 30 min.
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
        val text = (0L until totalMs step TEXT_EVERY_MS).mapIndexed { index, start ->
            Clip(
                id = "tx${index + 1}",
                sourcePath = "",
                sourceDurationMs = 0L,
                inMs = 0L,
                outMs = TEXT_LENGTH_MS,
                timelineStartMs = (start + 2_000L).coerceAtMost(totalMs - TEXT_LENGTH_MS),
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
                timelineStartMs = (start + 1_000L).coerceAtMost(totalMs - STICKER_LENGTH_MS),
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
            tracks = listOf(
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
