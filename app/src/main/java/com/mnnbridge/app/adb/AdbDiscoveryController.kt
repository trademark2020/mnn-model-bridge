package com.mnnbridge.app.adb

import android.content.Context
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DiscoveredAdbPorts(
    val pairingHost: String? = null,
    val pairingPort: Int? = null,
    val connectHost: String? = null,
    val connectPort: Int? = null,
    val isScanning: Boolean = false
)

/**
 * Safely wraps libadb-android's [AdbMdns] listeners for Wireless Debugging pairing and connect
 * service discovery.
 */
class AdbDiscoveryController(context: Context) {

    private val appContext = context.applicationContext

    private val _ports = MutableStateFlow(DiscoveredAdbPorts())
    val ports: StateFlow<DiscoveredAdbPorts> = _ports.asStateFlow()

    private val pairingMdns = AdbMdns(appContext, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
        _ports.update { current ->
            if (port > 0) {
                current.copy(
                    pairingHost = host?.hostAddress ?: current.pairingHost ?: "127.0.0.1",
                    pairingPort = port
                )
            } else {
                current.copy(pairingPort = null)
            }
        }
    }

    private val connectMdns = AdbMdns(appContext, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { host, port ->
        _ports.update { current ->
            if (port > 0) {
                current.copy(
                    connectHost = host?.hostAddress ?: current.connectHost ?: "127.0.0.1",
                    connectPort = port
                )
            } else {
                current.copy(connectPort = null)
            }
        }
    }

    @Synchronized
    fun start() {
        runCatching { pairingMdns.start() }
        runCatching { connectMdns.start() }
        _ports.update { it.copy(isScanning = true) }
    }

    @Synchronized
    fun stop() {
        runCatching { pairingMdns.stop() }
        runCatching { connectMdns.stop() }
        _ports.update { it.copy(isScanning = false) }
    }
}
