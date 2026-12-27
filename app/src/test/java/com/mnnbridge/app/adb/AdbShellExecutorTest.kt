package com.mnnbridge.app.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbShellExecutorTest {

    @Test
    fun shellQuoteEscapesSpacesQuotesAndMetacharacters() {
        assertEquals("'simple'", AdbShellExecutor.shellQuote("simple"))
        assertEquals("'/storage/My Models/a'\"'\"'b'", AdbShellExecutor.shellQuote("/storage/My Models/a'b"))
        assertEquals("'\$(rm -rf /)'", AdbShellExecutor.shellQuote("\$(rm -rf /)"))
    }

    @Test
    fun parseSentinelOutputExtractsExitCodeAndStripsMarker() {
        val success = AdbShellExecutor.parseSentinelOutput("hello world\r\n__MNN_EXIT__:0\r\n")
        assertTrue(success.isSuccess)
        assertEquals(0, success.exitCode)
        assertEquals("hello world", success.output)

        val failure = AdbShellExecutor.parseSentinelOutput("Permission denied\n__MNN_EXIT__:1\n")
        assertFalse(failure.isSuccess)
        assertEquals(1, failure.exitCode)
        assertEquals("Permission denied", failure.output)

        val missing = AdbShellExecutor.parseSentinelOutput("truncated output")
        assertEquals(-1, missing.exitCode)
        assertEquals("truncated output", missing.output)
    }

    @Test
    fun sanitizeModelDirNameBlocksTraversalAndUnsafeChars() {
        assertEquals("Qwen3-0.6B_MNN", AdbShellExecutor.sanitizeModelDirName("Qwen3-0.6B MNN"))
        assertEquals("safe_model", AdbShellExecutor.sanitizeModelDirName("../safe/model"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sanitizeModelDirNameRejectsEmpty() {
        AdbShellExecutor.sanitizeModelDirName("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun sanitizeModelDirNameRejectsDotDot() {
        AdbShellExecutor.sanitizeModelDirName("..")
    }
}
