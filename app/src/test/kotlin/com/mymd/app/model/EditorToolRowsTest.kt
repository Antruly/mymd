package com.mymd.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row resolution for the contextual toolbar (issue #68): the selected clip's
 * kind decides which tool row is shown, and no other screen picks buttons.
 */
class EditorToolRowsTest {

    @Test
    fun nothingSelectedShowsProjectRow() {
        assertEquals(EditorToolRow.PROJECT, EditorToolRows.rowFor(null))
        assertEquals(
            listOf(
                EditorTool.EDIT,
                EditorTool.AUDIO,
                EditorTool.TEXT,
                EditorTool.STICKER,
                EditorTool.PIP,
                EditorTool.ADJUST,
                EditorTool.BLEND,
                EditorTool.MASK,
                EditorTool.EFFECT,
                EditorTool.FILTER,
                EditorTool.RATIO,
                EditorTool.EXPORT,
            ),
            EditorToolRows.contextualTools(null),
        )
        // History closes every row, so undo/redo stay reachable (#68 §3).
        assertEquals(
            listOf(EditorTool.UNDO, EditorTool.REDO),
            EditorToolRows.toolsFor(null).takeLast(2),
        )
    }

    @Test
    fun videoAndAudioShareTheClipRow() {
        listOf(TrackKind.VIDEO, TrackKind.AUDIO).forEach { kind ->
            assertEquals(EditorToolRow.CLIP, EditorToolRows.rowFor(kind))
            assertEquals(
                listOf(
                    EditorTool.SPLIT,
                    EditorTool.SPEED,
                    EditorTool.VOLUME,
                    EditorTool.ANIMATION,
                    EditorTool.COPY,
                    EditorTool.DELETE,
                    EditorTool.MORE,
                ),
                EditorToolRows.contextualTools(kind),
            )
        }
    }

    @Test
    fun textAndStickerShowTheirKindRow() {
        assertEquals(EditorToolRow.TEXT, EditorToolRows.rowFor(TrackKind.TEXT))
        assertEquals(EditorToolRow.STICKER, EditorToolRows.rowFor(TrackKind.STICKER))
        val expected = listOf(
            EditorTool.STYLE,
            EditorTool.ANIMATION,
            EditorTool.POSITION,
            EditorTool.DELETE,
        )
        assertEquals(expected, EditorToolRows.contextualTools(TrackKind.TEXT))
        assertEquals(expected, EditorToolRows.contextualTools(TrackKind.STICKER))
    }

    @Test
    fun rowsReplaceInsteadOfAppend() {
        val projectRow = EditorToolRows.contextualTools(null).toSet()
        val clipRow = EditorToolRows.contextualTools(TrackKind.VIDEO).toSet()
        assertTrue(projectRow.intersect(clipRow).isEmpty())
    }
}
