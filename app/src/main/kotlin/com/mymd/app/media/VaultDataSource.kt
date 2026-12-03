package com.mymd.app.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.mymd.app.crypto.CorruptVaultException
import com.mymd.app.crypto.VaultReader
import com.mymd.app.crypto.WrongCredentialsException
import java.io.File
import java.io.IOException

/**
 * media3 [DataSource] over an encrypted vault blob. [open] builds a
 * [VaultReader] for the request, [read] decrypts chunk by chunk from the
 * current plaintext position and never reads past the blob's `plainSize`.
 *
 * Key/corruption failures are reported as [IOException] so ExoPlayer treats
 * them as a playback error instead of crashing on an unchecked exception.
 */
class VaultDataSource(
    private val blob: File,
    private val kek: ByteArray,
) : DataSource {

    private var reader: VaultReader? = null
    private var position = 0L
    private var remaining = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        // Transfers are local and tiny; ExoPlayer does not need byte callbacks here.
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        if (kek.isEmpty()) throw IOException("保险箱已锁定")
        val size = try {
            val opened = VaultReader(blob, kek.copyOf())
            reader = opened
            opened.plainSize
        } catch (e: WrongCredentialsException) {
            throw IOException("密钥或密码不正确", e)
        } catch (e: CorruptVaultException) {
            throw IOException("保险箱文件已损坏", e)
        }

        val start = dataSpec.position
        if (start < 0L || start > size) {
            throw IOException("seek out of range: $start")
        }
        position = start
        var length = size - start
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            length = minOf(length, dataSpec.length)
        }
        remaining = length
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        val current = reader ?: throw IOException("data source is not open")
        val wanted = minOf(length.toLong(), remaining).toInt()
        val count = try {
            current.read(position, buffer, offset, wanted)
        } catch (e: WrongCredentialsException) {
            throw IOException("密钥或密码不正确", e)
        } catch (e: CorruptVaultException) {
            throw IOException("保险箱文件已损坏", e)
        } catch (e: IllegalStateException) {
            throw IOException("data source is closed", e)
        }
        if (count < 0) return C.RESULT_END_OF_INPUT
        position += count
        remaining -= count
        return count
    }

    override fun getUri(): Uri = Uri.fromFile(blob)

    override fun close() {
        val current = reader
        reader = null
        position = 0L
        remaining = 0L
        try {
            current?.close()
        } catch (e: Exception) {
            // Closing a RandomAccessFile only fails on a vanished handle; nothing to do.
        }
    }
}

/**
 * Creates [VaultDataSource] instances for ExoPlayer. The KEK is read from
 * [kekProvider] at source creation; a missing key yields a source whose
 * [VaultDataSource.open] fails with [IOException], so locking the vault while
 * a player is alive cannot crash the app.
 */
class VaultDataSourceFactory(
    private val blob: File,
    private val kekProvider: () -> ByteArray?,
) : DataSource.Factory {

    override fun createDataSource(): DataSource {
        val key = kekProvider()
        // An empty key is the "locked" sentinel; never keep the live session array.
        return VaultDataSource(blob, key?.copyOf() ?: ByteArray(0))
    }
}
