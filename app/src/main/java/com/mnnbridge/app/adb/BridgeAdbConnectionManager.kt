package com.mnnbridge.app.adb

import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit

/**
 * Concrete libadb-android connection manager backed by [AdbKeyStore].
 *
 * Always disconnect using [safeDisconnect] instead of [close] so the cached
 * [PrivateKey] is not destroyed between sessions.
 */
class BridgeAdbConnectionManager(
    private val keyStore: AdbKeyStore
) : AbsAdbConnectionManager() {

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(10L, TimeUnit.SECONDS)
        isThrowOnUnauthorised = true
    }

    override fun getPrivateKey(): PrivateKey = keyStore.loadOrCreate().privateKey

    override fun getCertificate(): Certificate = keyStore.loadOrCreate().certificate

    override fun getDeviceName(): String = "MNNModelBridge"

    fun safeDisconnect() {
        runCatching { disconnect() }
    }

    fun getKeyFingerprint(): String = keyStore.getFingerprintSha256()

    fun resetKeyIdentity(): String {
        safeDisconnect()
        return keyStore.reset().fingerprintSha256
    }
}
