package com.mymd.app.edit

import com.mymd.app.model.Project
import com.mymd.app.model.TrackKind

/**
 * Drops clips whose referenced source is gone so an export can still render
 * the rest of the project (EDITOR-SPEC §15, issue #23b). Text, sticker and
 * built-in vector clips have a blank or bundled source and are always kept.
 *
 * Pure: the caller supplies the existence probe, which keeps this unit-testable
 * without touching the filesystem.
 */
fun Project.withoutMissingSources(exists: (String) -> Boolean): Project {
    if (tracks.none { track ->
            track.clips.any { it.needsSource() && !exists(it.sourcePath) }
        }
    ) {
        return this
    }
    return copy(
        tracks = tracks.map { track ->
            if (track.kind == TrackKind.TEXT) {
                track
            } else {
                track.copy(
                    clips = track.clips.filter { clip ->
                        !clip.needsSource() || exists(clip.sourcePath)
                    },
                )
            }
        },
    )
}

/** True for clips that reference an on-disk video/audio/image file. */
private fun com.mymd.app.model.Clip.needsSource(): Boolean =
    sourcePath.isNotBlank() && stickerAsset == null
