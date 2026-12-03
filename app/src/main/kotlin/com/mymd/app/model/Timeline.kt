package com.mymd.app.model

import org.json.JSONArray
import org.json.JSONObject

/** One multitrack editing project. Times are milliseconds on the timeline. */
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val width: Int = 1080,
    val height: Int = 1920,
    val fps: Int = 30,
    val tracks: List<Track> = emptyList(),
)

enum class TrackKind { VIDEO, AUDIO, TEXT, STICKER }

data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip>,
    val muted: Boolean = false,
)

/**
 * One clip on a track. For VIDEO clips [inMs]/[outMs] select a range of the
 * source; for TEXT/STICKER clips the source is empty and the clip lasts
 * `outMs - inMs` on the timeline.
 */
data class Clip(
    val id: String,
    val sourcePath: String,
    val sourceDurationMs: Long,
    val inMs: Long,
    val outMs: Long,
    val timelineStartMs: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val transform: Transform = Transform(),
    val text: TextOverlay? = null,
    val stickerPath: String? = null,
)

/**
 * Normalised geometry. For TEXT/STICKER clips [x]/[y] are offsets from the
 * picture centre (0 = centred), [scale] multiplies the nomimal size.
 */
data class Transform(
    val scale: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = 0f,
    val alpha: Float = 1f,
)

data class TextOverlay(
    val text: String,
    val sizePx: Int = 42,
    val colorHex: String = "#FFFFFF",
    val bold: Boolean = true,
)

/** Timeline length of one clip after speed: `(out - in) / speed`. */
fun Clip.durationMs(): Long = ((outMs - inMs) / speed.toDouble()).toLong().coerceAtLeast(0L)

/** End of the clip on the timeline. */
fun Clip.endMs(): Long = timelineStartMs + durationMs()

/** Length of the whole project: the furthest clip end. */
fun Project.durationMs(): Long =
    tracks.flatMap { it.clips }.maxOfOrNull { it.timelineStartMs + it.durationMs() } ?: 0L

/** The video track, which the preview plays sequentially. */
fun Project.videoTrack(): Track? = tracks.firstOrNull { it.kind == TrackKind.VIDEO }

/** VIDEO clips sorted by timeline position, ready for playback and export. */
fun Project.videoClips(): List<Clip> =
    videoTrack()?.clips.orEmpty().sortedBy { it.timelineStartMs }

/** Clips of [kind] sorted by start time. */
fun Project.clipsOf(kind: TrackKind): List<Clip> =
    tracks.filter { it.kind == kind }.flatMap { it.clips }.sortedBy { it.timelineStartMs }

/** VIDEO clip playing at [positionMs], or null inside a gap. */
fun Project.videoClipAt(positionMs: Long): Clip? =
    videoClips().firstOrNull { positionMs >= it.timelineStartMs && positionMs < it.endMs() }

/** TEXT/STICKER clips visible at [positionMs]. */
fun Project.overlaysAt(positionMs: Long): List<Clip> =
    (clipsOf(TrackKind.TEXT) + clipsOf(TrackKind.STICKER))
        .filter { positionMs >= it.timelineStartMs && positionMs < it.endMs() }

/** Replaces one clip in place, keeping track order. */
fun Project.updateClip(clipId: String, change: (Clip) -> Clip): Project = copy(
    tracks = tracks.map { track ->
        track.copy(
            clips = track.clips.map { clip -> if (clip.id == clipId) change(clip) else clip },
        )
    },
)

/** Removes [clipId] from whichever track holds it. */
fun Project.removeClip(clipId: String): Project = copy(
    tracks = tracks.map { track -> track.copy(clips = track.clips.filterNot { it.id == clipId }) },
)

/** Appends [clip] to the first track of [kind], creating the track when absent. */
fun Project.addClip(kind: TrackKind, clip: Clip): Project {
    val index = tracks.indexOfFirst { it.kind == kind }
    if (index < 0) {
        return copy(tracks = tracks + Track(id = "track-$kind", kind = kind, clips = listOf(clip)))
    }
    return copy(
        tracks = tracks.mapIndexed { i, track ->
            if (i == index) track.copy(clips = track.clips + clip) else track
        },
    )
}

/**
 * Pushes clips right so they never overlap inside a track: sorted by start,
 * a clip that begins before the previous end is moved to that end.
 */
fun Track.reflow(): Track {
    var previousEnd = 0L
    val sorted = clips.sortedBy { it.timelineStartMs }.map { clip ->
        val start = clip.timelineStartMs.coerceAtLeast(0L)
        val shifted = if (start < previousEnd) clip.copy(timelineStartMs = previousEnd) else clip
        previousEnd = shifted.timelineStartMs + shifted.durationMs()
        shifted
    }
    return copy(clips = sorted)
}

/** Reflows every track after a structural edit. */
fun Project.reflowTracks(): Project = copy(tracks = tracks.map { it.reflow() })

/** Stable JSON for `projects/<id>.json`; round-trips through [decode]. */
object TimelineJson {

    private const val VERSION = 1

    fun encode(project: Project): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("id", project.id)
        root.put("name", project.name)
        root.put("createdAt", project.createdAt)
        root.put("updatedAt", project.updatedAt)
        root.put("width", project.width)
        root.put("height", project.height)
        root.put("fps", project.fps)
        root.put("tracks", JSONArray().apply {
            project.tracks.forEach { track ->
                put(JSONObject().apply {
                    put("id", track.id)
                    put("kind", track.kind.name)
                    put("muted", track.muted)
                    put("clips", JSONArray().apply {
                        track.clips.forEach { clip -> put(encodeClip(clip)) }
                    })
                })
            }
        })
        return root.toString()
    }

    /** Returns null for malformed JSON or an unknown content version. */
    fun decode(text: String): Project? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("version", 0) != VERSION) return null
        val tracksJson = root.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until tracksJson.length()).map { i ->
            val trackJson = tracksJson.getJSONObject(i)
            val clipsJson = trackJson.optJSONArray("clips") ?: JSONArray()
            Track(
                id = trackJson.getString("id"),
                kind = TrackKind.valueOf(trackJson.getString("kind")),
                muted = trackJson.optBoolean("muted", false),
                clips = (0 until clipsJson.length()).map { c -> decodeClip(clipsJson.getJSONObject(c)) },
            )
        }
        Project(
            id = root.getString("id"),
            name = root.optString("name", "未命名工程"),
            createdAt = root.optLong("createdAt", 0L),
            updatedAt = root.optLong("updatedAt", 0L),
            width = root.optInt("width", 1080),
            height = root.optInt("height", 1920),
            fps = root.optInt("fps", 30),
            tracks = tracks,
        )
    }.getOrNull()

    private fun encodeClip(clip: Clip): JSONObject = JSONObject().apply {
        put("id", clip.id)
        put("sourcePath", clip.sourcePath)
        put("sourceDurationMs", clip.sourceDurationMs)
        put("inMs", clip.inMs)
        put("outMs", clip.outMs)
        put("timelineStartMs", clip.timelineStartMs)
        put("speed", clip.speed.toDouble())
        put("volume", clip.volume.toDouble())
        put("transform", JSONObject().apply {
            put("scale", clip.transform.scale.toDouble())
            put("x", clip.transform.x.toDouble())
            put("y", clip.transform.y.toDouble())
            put("rotation", clip.transform.rotation.toDouble())
            put("alpha", clip.transform.alpha.toDouble())
        })
        clip.text?.let { text ->
            put("text", JSONObject().apply {
                put("text", text.text)
                put("sizePx", text.sizePx)
                put("colorHex", text.colorHex)
                put("bold", text.bold)
            })
        }
        clip.stickerPath?.let { put("stickerPath", it) }
    }

    private fun decodeClip(json: JSONObject): Clip {
        val transformJson = json.optJSONObject("transform") ?: JSONObject()
        val textJson = json.optJSONObject("text")
        return Clip(
            id = json.getString("id"),
            sourcePath = json.optString("sourcePath", ""),
            sourceDurationMs = json.optLong("sourceDurationMs", 0L),
            inMs = json.optLong("inMs", 0L),
            outMs = json.optLong("outMs", 0L),
            timelineStartMs = json.optLong("timelineStartMs", 0L),
            speed = json.optDouble("speed", 1.0).toFloat().coerceAtLeast(0.1f),
            volume = json.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
            transform = Transform(
                scale = transformJson.optDouble("scale", 1.0).toFloat(),
                x = transformJson.optDouble("x", 0.0).toFloat(),
                y = transformJson.optDouble("y", 0.0).toFloat(),
                rotation = transformJson.optDouble("rotation", 0.0).toFloat(),
                alpha = transformJson.optDouble("alpha", 1.0).toFloat(),
            ),
            text = textJson?.let {
                TextOverlay(
                    text = it.optString("text", ""),
                    sizePx = it.optInt("sizePx", 42),
                    colorHex = it.optString("colorHex", "#FFFFFF"),
                    bold = it.optBoolean("bold", true),
                )
            },
            stickerPath = json.optString("stickerPath").takeIf { it.isNotBlank() },
        )
    }
}
