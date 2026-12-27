package com.mnnbridge.app.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Implements the AOSP ADB Sync SEND wire protocol over `sync:` streams for reliable
 * byte-level streaming of SAF files and edited config.json payloads.
 */
class AdbSyncClient(
    private val connectionManager: BridgeAdbConnectionManager
) {

    suspend fun pushStream(
        input: InputStream,
        remotePath: String,
        mode: Int = DEFAULT_FILE_MODE,
        mtimeSec: Long = System.currentTimeMillis() / 1000L,
        onBytesSent: (Long) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val stream = connectionManager.openStream("sync:")
        stream.use { adbStream ->
            val syncOut = adbStream.openOutputStream()
            val syncIn = adbStream.openInputStream()
            sendStream(
                input = input,
                syncOut = syncOut,
                syncIn = syncIn,
                remotePath = remotePath,
                mode = mode,
                mtimeSec = mtimeSec,
                onBytesSent = onBytesSent
            )
        }
    }

    suspend fun pushBytes(
        bytes: ByteArray,
        remotePath: String,
        mode: Int = DEFAULT_FILE_MODE,
        mtimeSec: Long = System.currentTimeMillis() / 1000L
    ) = pushStream(
        input = ByteArrayInputStream(bytes),
        remotePath = remotePath,
        mode = mode,
        mtimeSec = mtimeSec
    )

    companion object {
        // S_IFREG | 0644 (world-readable so MNN Chat never hits AccessDeniedException)
        const val DEFAULT_FILE_MODE = 33188
        const val SYNC_DATA_MAX = 65536

        private val CMD_SEND = "SEND".toByteArray(StandardCharsets.US_ASCII)
        private val CMD_DATA = "DATA".toByteArray(StandardCharsets.US_ASCII)
        private val CMD_DONE = "DONE".toByteArray(StandardCharsets.US_ASCII)
        private val CMD_QUIT = "QUIT".toByteArray(StandardCharsets.US_ASCII)

        fun sendStream(
            input: InputStream,
            syncOut: OutputStream,
            syncIn: InputStream,
            remotePath: String,
            mode: Int = DEFAULT_FILE_MODE,
            mtimeSec: Long = System.currentTimeMillis() / 1000L,
            onBytesSent: (Long) -> Unit = {}
        ) {
            val remoteSpec = "$remotePath,$mode".toByteArray(StandardCharsets.UTF_8)
            syncOut.write(CMD_SEND)
            writeLeInt(syncOut, remoteSpec.size)
            syncOut.write(remoteSpec)

            val buffer = ByteArray(SYNC_DATA_MAX)
            var totalSent = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                syncOut.write(CMD_DATA)
                writeLeInt(syncOut, read)
                syncOut.write(buffer, 0, read)
                totalSent += read
                onBytesSent(totalSent)
            }

            syncOut.write(CMD_DONE)
            writeLeInt(syncOut, mtimeSec.toInt())
            syncOut.flush()

            val responseIdBytes = readFully(syncIn, 4)
            val responseId = String(responseIdBytes, StandardCharsets.US_ASCII)
            val lengthOrZero = readLeInt(syncIn)

            when (responseId) {
                "OKAY" -> Unit
                "FAIL" -> {
                    val errorMsg = if (lengthOrZero > 0) {
                        String(readFully(syncIn, lengthOrZero), StandardCharsets.UTF_8)
                    } else {
                        "Unknown ADB sync failure"
                    }
                    throw IOException("ADB sync SEND failed for $remotePath: $errorMsg")
                }

                else -> throw IOException("Unexpected ADB sync response \"$responseId\" for $remotePath")
            }

            runCatching {
                syncOut.write(CMD_QUIT)
                writeLeInt(syncOut, 0)
                syncOut.flush()
            }
        }

        fun writeLeInt(out: OutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        fun readLeInt(input: InputStream): Int {
            val bytes = readFully(input, 4)
            return (bytes[0].toInt() and 0xFF) or
                ((bytes[1].toInt() and 0xFF) shl 8) or
                ((bytes[2].toInt() and 0xFF) shl 16) or
                ((bytes[3].toInt() and 0xFF) shl 24)
        }

        private fun readFully(input: InputStream, count: Int): ByteArray {
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(out, offset, count - offset)
                if (read < 0) {
                    throw EOFException("Unexpected EOF reading ADB sync response ($offset/$count bytes)")
                }
                offset += read
            }
            return out
        }
    }
}
