package com.mnnbridge.app.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

class AdbSyncClientTest {

    @Test
    fun sendStreamWritesExactBinaryProtocolAcrossMultipleChunks() {
        val payload = ByteArray(AdbSyncClient.SYNC_DATA_MAX + 512) { (it % 251).toByte() }
        val syncOut = ByteArrayOutputStream()
        val okReply = ByteArrayOutputStream().apply {
            write("OKAY".toByteArray(StandardCharsets.US_ASCII))
            AdbSyncClient.writeLeInt(this, 0)
        }.toByteArray()

        val progressEvents = mutableListOf<Long>()
        AdbSyncClient.sendStream(
            input = ByteArrayInputStream(payload),
            syncOut = syncOut,
            syncIn = ByteArrayInputStream(okReply),
            remotePath = "/data/local/tmp/mnn_models/test/llm.mnn",
            mode = AdbSyncClient.DEFAULT_FILE_MODE,
            mtimeSec = 1_700_000_000L,
            onBytesSent = { progressEvents += it }
        )

        val wire = syncOut.toByteArray()
        val wireIn = ByteArrayInputStream(wire)

        assertEquals("SEND", readAscii(wireIn, 4))
        val specLen = AdbSyncClient.readLeInt(wireIn)
        val spec = readAscii(wireIn, specLen)
        assertEquals("/data/local/tmp/mnn_models/test/llm.mnn,33188", spec)

        // Chunk 1
        assertEquals("DATA", readAscii(wireIn, 4))
        val chunk1Len = AdbSyncClient.readLeInt(wireIn)
        assertEquals(AdbSyncClient.SYNC_DATA_MAX, chunk1Len)
        val chunk1 = wireIn.readNBytes(chunk1Len)

        // Chunk 2
        assertEquals("DATA", readAscii(wireIn, 4))
        val chunk2Len = AdbSyncClient.readLeInt(wireIn)
        assertEquals(512, chunk2Len)
        val chunk2 = wireIn.readNBytes(chunk2Len)

        assertArrayEquals(payload, chunk1 + chunk2)

        assertEquals("DONE", readAscii(wireIn, 4))
        assertEquals(1_700_000_000, AdbSyncClient.readLeInt(wireIn))

        assertEquals("QUIT", readAscii(wireIn, 4))
        assertEquals(0, AdbSyncClient.readLeInt(wireIn))
        assertEquals(0, wireIn.available())

        assertEquals(listOf(AdbSyncClient.SYNC_DATA_MAX.toLong(), payload.size.toLong()), progressEvents)
    }

    @Test
    fun sendStreamThrowsOnFailResponse() {
        val message = "Permission denied"
        val failReply = ByteArrayOutputStream().apply {
            write("FAIL".toByteArray(StandardCharsets.US_ASCII))
            AdbSyncClient.writeLeInt(this, message.length)
            write(message.toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()

        var thrown: IOException? = null
        try {
            AdbSyncClient.sendStream(
                input = ByteArrayInputStream("abc".toByteArray()),
                syncOut = ByteArrayOutputStream(),
                syncIn = ByteArrayInputStream(failReply),
                remotePath = "/data/local/tmp/mnn_models/test/config.json"
            )
        } catch (e: IOException) {
            thrown = e
        }

        assertTrue(thrown?.message?.contains("Permission denied") == true)
    }

    private fun readAscii(input: ByteArrayInputStream, len: Int): String =
        String(input.readNBytes(len), StandardCharsets.US_ASCII)
}
