package com.mymd.app.render

import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Moves the `moov` box in front of `mdat` (issue #12b).
 *
 * `MediaMuxer` always writes the index at the end, which means a player must
 * download the whole file before it can start. The fix is a pure relocation:
 * read the top-level box table, write `ftyp`, `moov`, then the remaining boxes,
 * and rewrite every chunk offset in `stco`/`co64` by the distance the `mdat`
 * payload moved. The result plays exactly the same, but the index is up front.
 *
 * Failures are non-fatal: the caller keeps the original, still-valid file.
 */
internal object Mp4FastStart {

    private const val TAG = "Mp4FastStart"

    private data class Box(val offset: Long, val size: Long, val type: String)

    /** Rewrites [file] in place with `moov` first. Returns false when untouched. */
    fun relocate(file: File): Boolean {
        if (!file.isFile || file.length() < 16L) return false
        RandomAccessFile(file, "r").use { input ->
            val boxes = readTopLevel(input) ?: return false
            val moov = boxes.firstOrNull { it.type == "moov" } ?: return false
            val mdatIndex = boxes.indexOfFirst { it.type == "mdat" }
            val moovIndex = boxes.indexOf(moov)
            if (mdatIndex < 0 || moovIndex < mdatIndex) return true // already fast

            val ftyp = boxes.filter { it.type == "ftyp" }
            val rest = boxes.filter { it !== moov && it.type != "ftyp" }
            val order = ftyp + moov + rest
            val newOffsets = HashMap<Box, Long>()
            var position = 0L
            order.forEach { box ->
                newOffsets[box] = position
                position += box.size
            }
            val moovSize = moov.size
            if (moovSize > Int.MAX_VALUE) return false
            val moovBytes = ByteArray(moovSize.toInt())
            input.seek(moov.offset)
            input.readFully(moovBytes)

            val mdats = boxes.filter { it.type == "mdat" }
            val shifts = mdats.associate { box ->
                box.offset to (newOffsets.getValue(box) - box.offset)
            }
            patchChunkOffsets(moovBytes, mdats, shifts)

            val temp = File(file.parentFile, file.name + ".faststart")
            try {
                RandomAccessFile(temp, "rw").use { output ->
                    order.forEach { box ->
                        if (box === moov) {
                            output.write(moovBytes)
                        } else {
                            input.seek(box.offset)
                            copy(input, output, box.size)
                        }
                    }
                    output.setLength(position)
                }
                if (temp.length() != position) {
                    temp.delete()
                    return false
                }
                input.close()
                if (!temp.renameTo(file)) {
                    if (!file.delete() || !temp.renameTo(file)) {
                        temp.delete()
                        return false
                    }
                }
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "relocation failed: ${t.message}")
                temp.delete()
                return false
            }
        }
    }

    private fun readTopLevel(file: RandomAccessFile): List<Box>? {
        val result = mutableListOf<Box>()
        var offset = 0L
        val length = file.length()
        while (offset + 8 <= length) {
            file.seek(offset)
            val header = ByteArray(8)
            file.readFully(header)
            val view = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
            var size = view.int.toLong() and 0xFFFF_FFFFL
            val type = String(header, 4, 4, Charsets.US_ASCII)
            var headerSize = 8L
            if (size == 1L) {
                if (offset + 16 > length) return null
                val extra = ByteArray(8)
                file.readFully(extra)
                size = ByteBuffer.wrap(extra).order(ByteOrder.BIG_ENDIAN).long
                headerSize = 16L
            } else if (size == 0L) {
                size = length - offset
            }
            if (size < headerSize || offset + size > length) return null
            result += Box(offset, size, type)
            offset += size
        }
        return result
    }

    private fun copy(input: RandomAccessFile, output: RandomAccessFile, bytes: Long) {
        val buffer = ByteArray(1 shl 16)
        var remaining = bytes
        while (remaining > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (n <= 0) return
            output.write(buffer, 0, n)
            remaining -= n
        }
    }

    // ---- stco / co64 patching ------------------------------------------------

    private fun patchChunkOffsets(
        moov: ByteArray,
        mdats: List<Box>,
        shifts: Map<Long, Long>,
    ) {
        // Walk the moov payload as nested boxes; only stbl children matter.
        walk(moov, 0, moov.size, mdats, shifts)
    }

    private fun walk(
        data: ByteArray,
        start: Int,
        end: Int,
        mdats: List<Box>,
        shifts: Map<Long, Long>,
    ) {
        var position = start
        while (position + 8 <= end) {
            val view = ByteBuffer.wrap(data, position, 8).order(ByteOrder.BIG_ENDIAN)
            var size = view.int.toLong() and 0xFFFF_FFFFL
            val type = String(data, position + 4, 4, Charsets.US_ASCII)
            var header = 8
            if (size == 1L) {
                if (position + 16 > end) return
                size = ByteBuffer.wrap(data, position + 8, 8)
                    .order(ByteOrder.BIG_ENDIAN).long
                header = 16
            } else if (size == 0L) {
                size = (end - position).toLong()
            }
            if (size < header || position + size > end) return
            val payload = position + header
            when (type) {
                "stco", "co64" -> patchStco(data, payload, type == "co64", mdats, shifts)
                "moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "udta" ->
                    walk(
                        data,
                        payload,
                        (position + size).toInt(),
                        mdats,
                        shifts,
                    )
            }
            position = (position + size).toInt()
        }
    }

    private fun patchStco(
        data: ByteArray,
        payload: Int,
        wide: Boolean,
        mdats: List<Box>,
        shifts: Map<Long, Long>,
    ) {
        val view = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        if (payload + 8 > data.size) return
        val count = view.getInt(payload + 4)
        if (count < 0) return
        var entry = payload + 8
        repeat(count) {
            if (wide) {
                if (entry + 8 > data.size) return
                val old = view.getLong(entry)
                val shifted = shiftOf(old, mdats, shifts)
                if (shifted != old) view.putLong(entry, shifted)
                entry += 8
            } else {
                if (entry + 4 > data.size) return
                val old = view.getInt(entry).toLong() and 0xFFFF_FFFFL
                val shifted = shiftOf(old, mdats, shifts)
                if (shifted != old) view.putInt(entry, shifted.toInt())
                entry += 4
            }
        }
        // No log here: this also runs in unit tests, where android.util.Log is
        // not available. The caller logs the relocation result.
    }

    private fun shiftOf(old: Long, mdats: List<Box>, shifts: Map<Long, Long>): Long {
        val owner = mdats.firstOrNull { old >= it.offset && old < it.offset + it.size }
            ?: return old
        return old + (shifts[owner.offset] ?: 0L)
    }
}
