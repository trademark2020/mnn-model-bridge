package com.mnnbridge.app.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.interfaces.RSAPrivateKey

class AdbKeyStoreTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun generatesPersistsAndReloadsRsa2048Identity() {
        val dir = tempDir.newFolder("keys")
        val store1 = AdbKeyStore(dir)
        val first = store1.loadOrCreate()

        assertTrue(first.privateKey is RSAPrivateKey)
        assertEquals(2048, (first.privateKey as RSAPrivateKey).modulus.bitLength())
        assertTrue(first.fingerprintSha256.contains(":"))

        // Fresh store instance reading from disk must match exact fingerprint
        val store2 = AdbKeyStore(dir)
        val reloaded = store2.loadOrCreate()
        assertEquals(first.fingerprintSha256, reloaded.fingerprintSha256)
        assertEquals(first.certificate.serialNumber, reloaded.certificate.serialNumber)

        // Resetting produces a new identity
        val resetIdentity = store2.reset()
        assertNotEquals(first.fingerprintSha256, resetIdentity.fingerprintSha256)
    }
}
