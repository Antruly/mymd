package com.mymd.app.model

/**
 * One entry of the contextual tool row under the preview (issue #68). The row
 * is resolved from the current selection, never hard-coded per screen:
 *
 * - nothing selected → project actions;
 * - a video/audio clip selected → clip actions;
 * - a text or sticker clip selected → that kind's actions.
 *
 * Kept free of Android imports so `testDebugUnitTest` covers the resolution.
 */
enum class EditorTool(val label: String) {
    // Project-level row.
    EDIT("剪辑"),
    AUDIO("音频"),
    TEXT("文字"),
    STICKER("贴纸"),
    PIP("画中画"),
    ADJUST("调节"),
    BLEND("混合"),
    MASK("蒙版"),
    /** 特效 / 滤镜 tracks (issue #84). */
    EFFECT("特效"),
    FILTER("滤镜"),
    RATIO("比例"),
    EXPORT("导出"),

    // Clip-level row.
    SPLIT("分割"),
    SPEED("变速"),
    VOLUME("音量"),
    ANIMATION("动画"),
    COPY("复制"),
    DELETE("删除"),
    MORE("更多"),

    // Text / sticker row.
    STYLE("样式"),
    POSITION("位置"),

    // History, shown on every row after the contextual actions.
    UNDO("撤销"),
    REDO("重做"),
}

/** Which contextual row the toolbar shows. */
enum class EditorToolRow { PROJECT, CLIP, TEXT, STICKER }

/** Pure resolution of selection kind to the tool row it opens. */
object EditorToolRows {

    /**
     * Video and audio clips share one clip row: a split or a duplicate works
     * for both, and the volume tool is meaningful for both.
     */
    fun rowFor(kind: TrackKind?): EditorToolRow = when (kind) {
        null -> EditorToolRow.PROJECT
        TrackKind.VIDEO, TrackKind.AUDIO -> EditorToolRow.CLIP
        TrackKind.TEXT -> EditorToolRow.TEXT
        TrackKind.STICKER -> EditorToolRow.STICKER
        // An effect item is selected: its row is the strength/clip row.
        TrackKind.EFFECT, TrackKind.FILTER -> EditorToolRow.CLIP
    }

    /** Contextual actions of [kind], in display order. */
    fun toolsFor(kind: TrackKind?): List<EditorTool> = contextualTools(kind) + listOf(
        EditorTool.UNDO,
        EditorTool.REDO,
    )

    /** The contextual part of the row, without the history pair. */
    fun contextualTools(kind: TrackKind?): List<EditorTool> = when (rowFor(kind)) {
        EditorToolRow.PROJECT -> listOf(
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
        )
        EditorToolRow.CLIP -> listOf(
            EditorTool.SPLIT,
            EditorTool.SPEED,
            EditorTool.VOLUME,
            EditorTool.ANIMATION,
            EditorTool.COPY,
            EditorTool.DELETE,
            EditorTool.MORE,
        )
        EditorToolRow.TEXT, EditorToolRow.STICKER -> listOf(
            EditorTool.STYLE,
            EditorTool.ANIMATION,
            EditorTool.POSITION,
            EditorTool.DELETE,
        )
    }
}
