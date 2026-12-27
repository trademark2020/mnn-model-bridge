package com.mnnbridge.app.adb

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

data class AdbIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    val fingerprintSha256: String
)

/**
 * Generates and persists the RSA-2048 ADB host key pair and self-signed X.509 certificate
 * required for Android 11+ Wireless Debugging TLS pairing and authentication.
 *
 * Uses the default JCA provider for SHA256withRSA and X.509 parsing to avoid Android's
 * stripped-down built-in BC provider limitations.
 */
class AdbKeyStore(private val keysDir: File) {

    private val privateKeyFile = File(keysDir, PRIVATE_KEY_FILE)
    private val certificateFile = File(keysDir, CERTIFICATE_FILE)

    @Volatile
    private var cached: AdbIdentity? = null

    @Synchronized
    fun loadOrCreate(): AdbIdentity {
        cached?.let { return it }
        if (!keysDir.exists()) {
            keysDir.mkdirs()
        }

        val loaded = if (privateKeyFile.exists() && certificateFile.exists()) {
            runCatching { loadExisting() }.getOrNull()
        } else {
            null
        }

        val identity = loaded ?: generateAndSave()
        cached = identity
        return identity
    }

    @Synchronized
    fun getFingerprintSha256(): String = loadOrCreate().fingerprintSha256

    @Synchronized
    fun reset(): AdbIdentity {
        if (privateKeyFile.exists()) privateKeyFile.delete()
        if (certificateFile.exists()) certificateFile.delete()
        cached = null
        return loadOrCreate()
    }

    private fun loadExisting(): AdbIdentity {
        val keyBytes = privateKeyFile.readBytes()
        val certBytes = certificateFile.readBytes()

        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate

        return AdbIdentity(
            privateKey = privateKey,
            certificate = certificate,
            fingerprintSha256 = computeFingerprint(certificate)
        )
    }

    private fun generateAndSave(): AdbIdentity {
        val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
        keyPairGenerator.initialize(2048, SecureRandom())
        val keyPair = keyPairGenerator.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + TEN_YEARS_MS)
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)
        val subject = X500Name("CN=MNN Model Bridge")

        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val certHolder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        ).build(signer)

        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certHolder.encoded)) as X509Certificate

        privateKeyFile.writeBytes(keyPair.private.encoded)
        lockDownFile(privateKeyFile)

        certificateFile.writeBytes(certificate.encoded)
        lockDownFile(certificateFile)

        return AdbIdentity(
            privateKey = keyPair.private,
            certificate = certificate,
            fingerprintSha256 = computeFingerprint(certificate)
        )
    }

    private fun lockDownFile(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }

    private fun computeFingerprint(certificate: Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        return digest.take(12).joinToString(":") { "%02X".format(it) }
    }

    companion object {
        private const val PRIVATE_KEY_FILE = "adb_private_key.pk8"
        private const val CERTIFICATE_FILE = "adb_certificate.der"
        private const val TEN_YEARS_MS = 10L * 365L * 24L * 60L * 60L * 1000L
    }
}
