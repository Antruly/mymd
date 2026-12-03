package com.mymd.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class Mp4FastStartTest {

    @Test
    fun moovIsMovedBeforeMdatAndChunkOffsetsFollowThePayload() {
        val file = Files.createTempFile("faststart", ".mp4").toFile()
        try {
            // ftyp (16 bytes) · mdat (header 8 + 24 payload) · moov (8 + 24).
            val ftyp = box("ftyp", ByteArray(8) { 'f'.code.toByte() })
            val mdatPayload = ByteArray(24) { 'd'.code.toByte() }
            val mdat = box("mdat", mdatPayload)
            val mdatPayloadStart = 16L + 8L
            val moov = moovWithStco(intArrayOf(mdatPayloadStart.toInt()))
            file.writeBytes(ftyp + mdat + moov)

            assertTrue(Mp4FastStart.relocate(file))

            val bytes = file.readBytes()
            assertEquals("ftyp", typeAt(bytes, 0))
            assertEquals("moov", typeAt(bytes, 16))
            val mdatOffset = 16 + moov.size
            assertEquals("mdat", typeAt(bytes, mdatOffset))
            // The payload moved right by exactly the moov's size.
            val newPayloadStart = (mdatOffset + 8).toLong()
            assertEquals(newPayloadStart, firstStcoEntry(bytes).toLong())
            // Payload bytes survived the move.
            for (i in 0 until 24) {
                assertEquals('d'.code.toByte(), bytes[mdatOffset + 8 + i])
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun alreadyFastFileIsLeftAlone() {
        val file = Files.createTempFile("faststart", ".mp4").toFile()
        try {
            val ftyp = box("ftyp", ByteArray(8))
            val moov = moovWithStco(intArrayOf(100))
            val mdat = box("mdat", ByteArray(8))
            val original = ftyp + moov + mdat
            file.writeBytes(original)

            assertTrue(Mp4FastStart.relocate(file))
            assertTrue(original.contentEquals(file.readBytes()))
        } finally {
            file.delete()
        }
    }

    @Test
    fun fileWithoutMoovIsRejected() {
        val file = Files.createTempFile("faststart", ".mp4").toFile()
        try {
            file.writeBytes(box("ftyp", ByteArray(8)))
            assertFalse(Mp4FastStart.relocate(file))
        } finally {
            file.delete()
        }
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(8 + payload.size)
        out.put(type.toByteArray(Charsets.US_ASCII))
        out.put(payload)
        return out.array()
    }

    /** moov > trak > mdia > minf > stbl > stco with the given entries. */
    private fun moovWithStco(offsets: IntArray): ByteArray {
        val stcoPayload = ByteBuffer.allocate(8 + offsets.size * 4).order(ByteOrder.BIG_ENDIAN)
        stcoPayload.putInt(0) // version + flags
        stcoPayload.putInt(offsets.size)
        offsets.forEach { stcoPayload.putInt(it) }
        val stco = box("stco", stcoPayload.array())
        return box("moov", box("trak", box("mdia", box("minf", box("stbl", stco)))))
    }

    private fun typeAt(bytes: ByteArray, offset: Int): String =
        String(bytes, offset + 4, 4, Charsets.US_ASCII)

    /** Walks to the stco box and returns its first entry. */
    private fun firstStcoEntry(bytes: ByteArray): Int {
        val marker = "stco".toByteArray(Charsets.US_ASCII)
        val typeIndex = bytes.indexOfSubArray(marker)
        require(typeIndex >= 4) { "stco not found" }
        // typeIndex is the box type: 4 bytes after it comes version/flags,
        // then the entry count, then the first offset.
        val entryOffset = typeIndex + 4 + 4 + 4
        return ByteBuffer.wrap(bytes, entryOffset, 4).order(ByteOrder.BIG_ENDIAN).int
    }

    private fun ByteArray.indexOfSubArray(needle: ByteArray): Int {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
