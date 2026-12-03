package com.mymd.app.crypto

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Arrays

/**
 * Seekable reader over a vault blob. [read] decrypts chunks on demand and keeps the
 * last 4 decrypted chunks in memory; it never writes plaintext anywhere.
 */
class VaultReader(var file: File, private var kek: ByteArray) : Closeable {

    private val header: BlobHeader
    val fileKey: ByteArray
    val meta: VaultMeta
    val plainSize: Long

    private var raf: RandomAccessFile? = null
    private val cacheIndices = IntArray(CACHE_SLOTS) { -1 }
    private val cacheChunks = arrayOfNulls<ByteArray>(CACHE_SLOTS)
    private val cacheOrder = LongArray(CACHE_SLOTS) { -1L }
    private var cacheClock = 0L
    private var closed = false

    init {
        if (!file.isFile) throw CorruptVaultException()
        val parsed = VaultCrypto.readHeader(file)
        header = parsed
        val key = try {
            VaultCrypto.unwrapFileKey(parsed, kek)
        } catch (e: WrongCredentialsException) {
            Arrays.fill(kek, 0)
            throw e
        }
        try {
            meta = VaultCrypto.openMeta(parsed, key)
            fileKey = key
            plainSize = parsed.plainSize
            raf = RandomAccessFile(file, "r")
        } catch (t: Throwable) {
            Arrays.fill(key, 0)
            throw t
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            runCatching { raf?.close() }
            raf = null
            Arrays.fill(kek, 0)
            Arrays.fill(fileKey, 0)
            for (i in cacheChunks.indices) {
                cacheChunks[i]?.let { Arrays.fill(it, 0) }
                cacheChunks[i] = null
                cacheIndices[i] = -1
            }
        }
    }

    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        check(!closed) { "reader is closed" }
        if (position < 0) throw IllegalArgumentException("position < 0")
        if (offset < 0 || length < 0 || offset + length > buffer.size) {
            throw IndexOutOfBoundsException("bad buffer range")
        }
        if (length == 0) return 0
        if (position >= plainSize) return -1

        val total = minOf(length.toLong(), plainSize - position).toInt()
        var written = 0
        var pos = position
        while (written < total) {
            val index = (pos / header.chunkSize).toInt()
            val inChunk = (pos % header.chunkSize).toInt()
            val chunk = chunk(index)
            val avail = minOf(chunk.size - inChunk, total - written)
            System.arraycopy(chunk, inChunk, buffer, offset + written, avail)
            written += avail
            pos += avail
        }
        return written
    }

    private fun chunk(index: Int): ByteArray {
        for (slot in cacheIndices.indices) {
            if (cacheIndices[slot] == index) {
                cacheOrder[slot] = ++cacheClock
                return cacheChunks[slot]!!
            }
        }
        val loaded = loadChunk(index)
        var victim = 0
        for (slot in cacheIndices.indices) {
            if (cacheIndices[slot] == -1) {
                victim = slot
                break
            }
            if (cacheOrder[slot] < cacheOrder[victim]) victim = slot
        }
        cacheChunks[victim]?.let { Arrays.fill(it, 0) }
        cacheIndices[victim] = index
        cacheOrder[victim] = ++cacheClock
        cacheChunks[victim] = loaded
        return loaded
    }

    private fun loadChunk(index: Int): ByteArray {
        val plainLen = plainChunkLength(index)
        val cipherLen = plainLen + TAG_SIZE
        val cipher = ByteArray(cipherLen)
        val raf = raf ?: throw CorruptVaultException()
        val fileOffset = header.dataOffset +
            index.toLong() * (header.chunkSize + TAG_SIZE)
        try {
            raf.seek(fileOffset)
            raf.readFully(cipher)
        } catch (e: IOException) {
            throw CorruptVaultException()
        }
        return try {
            VaultCrypto.decryptChunk(header, fileKey, index, cipher, cipherLen)
        } finally {
            Arrays.fill(cipher, 0)
        }
    }

    private fun plainChunkLength(index: Int): Int {
        val start = index.toLong() * header.chunkSize
        val remaining = header.plainSize - start
        if (remaining <= 0L) throw CorruptVaultException()
        return minOf(header.chunkSize.toLong(), remaining).toInt()
    }

    private companion object {
        const val CACHE_SLOTS = 4
        const val TAG_SIZE = 16
    }
}
