package com.mnnbridge.app.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellUtilsTest {

    @Test
    fun shellQuoteEscapesSpacesQuotesAndMetacharacters() {
        assertEquals("'simple'", ShellUtils.shellQuote("simple"))
        assertEquals("'/storage/My Models/a'\"'\"'b'", ShellUtils.shellQuote("/storage/My Models/a'b"))
        assertEquals("'\$(rm -rf /)'", ShellUtils.shellQuote("\$(rm -rf /)"))
    }

    @Test
    fun sanitizeModelDirNameBlocksTraversalAndUnsafeChars() {
        assertEquals("Qwen3-0.6B_MNN", ShellUtils.sanitizeModelDirName("Qwen3-0.6B MNN"))
        assertEquals("safe_model", ShellUtils.sanitizeModelDirName("../safe/model"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sanitizeModelDirNameRejectsEmpty() {
        ShellUtils.sanitizeModelDirName("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun sanitizeModelDirNameRejectsDotDot() {
        ShellUtils.sanitizeModelDirName("..")
    }

    @Test
    fun parseExecResultExtractsExitCodeAndOutput() {
        val ok = ShellUtils.parseExecResult("0\nMODEL=Pixel\nANDROID=15\n")
        assertTrue(ok.isSuccess)
        assertEquals(0, ok.exitCode)
        assertEquals("MODEL=Pixel\nANDROID=15", ok.output)

        val err = ShellUtils.parseExecResult("1\nPermission denied\n")
        assertFalse(err.isSuccess)
        assertEquals(1, err.exitCode)
        assertEquals("Permission denied", err.output)

        val exitOnly = ShellUtils.parseExecResult("0")
        assertTrue(exitOnly.isSuccess)
        assertEquals("", exitOnly.output)

        val malformed = ShellUtils.parseExecResult("unexpected output")
        assertFalse(malformed.isSuccess)
        assertEquals(-1, malformed.exitCode)
        assertEquals("unexpected output", malformed.output)
    }
}
