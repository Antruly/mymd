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
                EditorTool.EFFECT,
                EditorTool.FILTER,
                EditorTool.MORE,
            ),
            EditorToolRows.contextualTools(null),
        )
        // Eight primary slots is the cap (#94): history lives in the header,
        // and 导出 lives in the header, so neither takes a row slot.
        assertEquals(8, EditorToolRows.toolsFor(null).size)
        assertEquals(EditorToolRows.contextualTools(null), EditorToolRows.toolsFor(null))
        assertTrue(EditorTool.UNDO !in EditorToolRows.toolsFor(null))
        assertTrue(EditorTool.REDO !in EditorToolRows.toolsFor(null))
    }

    @Test
    fun moreIsTheOnlyWayToProjectPanelsInTheSecondarySheet() {
        val row = EditorToolRows.contextualTools(null)
        // 调节 / 比例 / 蒙版 / 混合 are reachable from the 更多 sheet only.
        assertTrue(EditorTool.MORE in row)
        assertTrue(EditorTool.ADJUST !in row)
        assertTrue(EditorTool.RATIO !in row)
        assertTrue(EditorTool.MASK !in row)
        assertTrue(EditorTool.BLEND !in row)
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
        // 更多 is shared by both rows: it opens the project sheet on the
        // primary row and the clip action dialog on the clip row (#94).
        assertEquals(setOf(EditorTool.MORE), projectRow.intersect(clipRow))
    }
}
