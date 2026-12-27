package com.mnnbridge.app.adb

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveredAdbPorts(
    val pairingHost: String? = null,
    val pairingPort: Int? = null,
    val connectHost: String? = null,
    val connectPort: Int? = null,
    val isScanning: Boolean = false
)

/**
 * Manages fresh [ModernAdbMdns] instances for Wireless Debugging pairing and connect
 * service discovery, exposing reactive state and await helpers.
 */
class AdbDiscoveryController(context: Context) {

    private val appContext = context.applicationContext

    private val _ports = MutableStateFlow(DiscoveredAdbPorts())
    val ports: StateFlow<DiscoveredAdbPorts> = _ports.asStateFlow()

    private var pairingMdns: ModernAdbMdns? = null
    private var connectMdns: ModernAdbMdns? = null

    @Synchronized
    fun start() {
        if (pairingMdns != null || connectMdns != null) return

        pairingMdns = ModernAdbMdns(appContext, ModernAdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
            _ports.update { current ->
                if (port > 0) {
                    current.copy(
                        pairingHost = host ?: current.pairingHost ?: "127.0.0.1",
                        pairingPort = port
                    )
                } else {
                    current.copy(pairingPort = null)
                }
            }
        }.also { it.start() }

        connectMdns = ModernAdbMdns(appContext, ModernAdbMdns.SERVICE_TYPE_TLS_CONNECT) { host, port ->
            _ports.update { current ->
                if (port > 0) {
                    current.copy(
                        connectHost = host ?: current.connectHost ?: "127.0.0.1",
                        connectPort = port
                    )
                } else {
                    current.copy(connectPort = null)
                }
            }
        }.also { it.start() }

        _ports.update { it.copy(isScanning = true) }
    }

    @Synchronized
    fun stop() {
        pairingMdns?.stop()
        connectMdns?.stop()
        pairingMdns = null
        connectMdns = null
        _ports.update {
            it.copy(
                isScanning = false
            )
        }
    }

    @Synchronized
    fun restart() {
        pairingMdns?.stop()
        connectMdns?.stop()
        pairingMdns = null
        connectMdns = null
        _ports.value = DiscoveredAdbPorts(isScanning = false)
        start()
    }

    suspend fun awaitPairingEndpoint(timeoutMs: Long): Pair<String, Int>? {
        val current = _ports.value
        if (current.pairingPort != null && current.pairingPort > 0) {
            return (current.pairingHost ?: "127.0.0.1") to current.pairingPort
        }
        return withTimeoutOrNull(timeoutMs) {
            _ports
                .map { state ->
                    val port = state.pairingPort
                    if (port != null && port > 0) {
                        (state.pairingHost ?: "127.0.0.1") to port
                    } else {
                        null
                    }
                }
                .filterNotNull()
                .firstOrNull()
        }
    }

    suspend fun awaitConnectEndpoint(timeoutMs: Long): Pair<String, Int>? {
        val current = _ports.value
        if (current.connectPort != null && current.connectPort > 0) {
            return (current.connectHost ?: "127.0.0.1") to current.connectPort
        }
        return withTimeoutOrNull(timeoutMs) {
            _ports
                .map { state ->
                    val port = state.connectPort
                    if (port != null && port > 0) {
                        (state.connectHost ?: "127.0.0.1") to port
                    } else {
                        null
                    }
                }
                .filterNotNull()
                .firstOrNull()
        }
    }
}
