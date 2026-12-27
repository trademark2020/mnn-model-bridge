package com.mnnbridge.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingInputParserTest {

    @Test
    fun parsesCodeOnlyWhenPortDetected() {
        val result = PairingInputParser.parse("482913", "127.0.0.1", 37845)
        assertEquals(ParsedPairingInput.Ready("127.0.0.1", 37845, "482913"), result)

        val spaced = PairingInputParser.parse("482 913", "192.168.1.5", 41234)
        assertEquals(ParsedPairingInput.Ready("192.168.1.5", 41234, "482913"), spaced)
    }

    @Test
    fun returnsMissingPortWhenCodeOnlyAndNoMdnsPort() {
        val result = PairingInputParser.parse("482-913", "127.0.0.1", null)
        assertEquals(ParsedPairingInput.MissingPort("482913"), result)
    }

    @Test
    fun parsesPortAndCodeInMultipleSeparatorsAndOrders() {
        assertEquals(
            ParsedPairingInput.Ready("127.0.0.1", 37845, "482913"),
            PairingInputParser.parse("37845 482913", null, null)
        )
        assertEquals(
            ParsedPairingInput.Ready("127.0.0.1", 37845, "482913"),
            PairingInputParser.parse("37845:482913", null, null)
        )
        assertEquals(
            ParsedPairingInput.Ready("127.0.0.1", 37845, "482913"),
            PairingInputParser.parse("37845, 482913", null, null)
        )
        assertEquals(
            ParsedPairingInput.Ready("127.0.0.1", 37845, "482913"),
            PairingInputParser.parse("482913 37845", null, null)
        )
    }

    @Test
    fun parsesIpv4PortAndCodeInEitherOrder() {
        assertEquals(
            ParsedPairingInput.Ready("192.168.1.42", 37845, "482913"),
            PairingInputParser.parse("192.168.1.42:37845 482913", null, null)
        )
        assertEquals(
            ParsedPairingInput.Ready("192.168.1.42", 37845, "482913"),
            PairingInputParser.parse("482913 192.168.1.42:37845", null, null)
        )
    }

    @Test
    fun rejectsInvalidInputsCleanly() {
        assertTrue(PairingInputParser.parse("", null, null) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("1234", null, 37845) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("99999 482913", null, null) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("999.1.1.1:37845 482913", null, null) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("hello world", null, null) is ParsedPairingInput.Invalid)
    }
}
