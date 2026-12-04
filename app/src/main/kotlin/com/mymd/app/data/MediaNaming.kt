package com.mymd.app.data

import java.io.File

/**
 * File-name rules for media rename (issue #36). Pure JVM on purpose so the
 * unit tests can cover sanitising, validation, extension preservation and
 * collision suffixes without an emulator.
 *
 * Emoji and spaces are allowed (unlike project names, a media file never ends
 * up in a JSON header); only the characters the filesystem rejects are
 * replaced.
 */
object MediaNaming {

    /** Hard cap for the whole file name, extension included. */
    const val MAX_NAME_LENGTH = 80

    /** Characters Android's media dirs reject or that confuse FAT/exFAT copies. */
    const val ILLEGAL_CHARACTERS = "\\/:*?\"<>|"

    /** Extension including the dot (`.mp4`), or `""` when there is none. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1) name.substring(dot) else ""
    }

    /** Name without its extension. */
    fun stemOf(name: String): String = name.substring(0, name.length - extensionOf(name).length)

    /** Every illegal character present in [text], in input order. */
    fun illegalCharacters(text: String): List<Char> =
        text.filter { it in ILLEGAL_CHARACTERS }.toList()

    /**
     * Replaces [ILLEGAL_CHARACTERS] with `_`, drops control characters, trims
     * surrounding whitespace and caps the result at [maxLength] code points.
     * Inner spaces and emoji are preserved.
     */
    fun sanitiseStem(raw: String, maxLength: Int = MAX_NAME_LENGTH): String {
        val cleaned = buildString {
            raw.codePoints().forEach { cp ->
                when {
                    Character.isISOControl(cp) -> Unit
                    cp <= 0xFFFF && cp.toChar() in ILLEGAL_CHARACTERS -> append('_')
                    else -> appendCodePoint(cp)
                }
            }
        }.trim()
        return limitCodePoints(cleaned, maxLength)
    }

    /**
     * User-facing validation for the editable stem; null when [stem] can be
     * saved. Runs before sanitising so the user learns about illegal input
     * instead of silently getting underscores.
     */
    fun validationError(stem: String, extension: String): String? {
        val trimmed = stem.trim()
        return when {
            trimmed.isEmpty() -> "名称不能为空"
            illegalCharacters(trimmed).isNotEmpty() -> "名称不能包含 \\ / : * ? \" < > |"
            codePointCount(trimmed) + extension.length > MAX_NAME_LENGTH ->
                "名称最多 $MAX_NAME_LENGTH 个字符"
            else -> null
        }
    }

    /** How many code points the editable stem may still take. */
    fun maxStemLength(extension: String): Int =
        (MAX_NAME_LENGTH - extension.length).coerceAtLeast(1)

    /** Caps [raw] to the room left by [extension] without splitting emoji. */
    fun limitStem(raw: String, extension: String): String =
        limitCodePoints(raw, maxStemLength(extension))

    /** The full file name for [stem] + [extension]. */
    fun compose(stem: String, extension: String): String = stem + extension

    /**
     * First free file for `stem + extension` inside [dir], suffixing collisions
     * as ` (2)`, ` (3)`, … (issue #36). Never returns an existing file.
     */
    fun uniqueName(
        dir: File,
        stem: String,
        extension: String,
        exists: (File) -> Boolean = { it.exists() },
    ): File {
        val first = File(dir, compose(stem, extension))
        if (!exists(first)) return first
        var counter = 2
        while (true) {
            val suffix = " ($counter)"
            val room = (MAX_NAME_LENGTH - suffix.length - extension.length).coerceAtLeast(1)
            val base = limitCodePoints(stem, room)
            val candidate = File(dir, base + suffix + extension)
            if (!exists(candidate)) return candidate
            counter++
        }
    }

    private fun codePointCount(text: String): Int = text.codePointCount(0, text.length)

    private fun limitCodePoints(text: String, max: Int): String {
        if (max <= 0) return ""
        val points = text.codePoints().toArray()
        if (points.size <= max) return text
        return String(points, 0, max)
    }
}
