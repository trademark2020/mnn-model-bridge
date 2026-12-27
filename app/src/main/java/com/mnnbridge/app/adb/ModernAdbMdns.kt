package com.mnnbridge.app.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Reliable NSD/mDNS discovery for Android 11–15 Wireless Debugging services.
 *
 * On API 34+ uses [NsdManager.registerServiceInfoCallback] to observe all host addresses
 * without hitting deprecated resolveService() concurrency errors. On API 30–33 uses a
 * serialized single-flight queue around [NsdManager.resolveService] to avoid
 * [NsdManager.FAILURE_ALREADY_ACTIVE].
 */
class ModernAdbMdns(
    context: Context,
    private val serviceType: String,
    private val onEndpointChanged: (host: String?, port: Int) -> Unit
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(NsdManager::class.java)
    private val normalizedType = if (serviceType.startsWith("_")) serviceType else "_$serviceType._tcp"
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var running = false

    @Volatile
    private var registered = false

    @Volatile
    private var activeServiceName: String? = null

    private val api34Callbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()
    private val pendingResolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolveInFlight = false

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {
            registered = true
            Log.d(TAG, "Discovery started for $type")
        }

        override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
            registered = false
            running = false
            Log.w(TAG, "Start discovery failed for $type: error=$errorCode")
        }

        override fun onDiscoveryStopped(type: String) {
            registered = false
            Log.d(TAG, "Discovery stopped for $type")
        }

        override fun onStopDiscoveryFailed(type: String, errorCode: Int) {
            registered = false
            Log.w(TAG, "Stop discovery failed for $type: error=$errorCode")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!running) return
            Log.d(TAG, "Service found: ${serviceInfo.serviceName} ($normalizedType)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                registerCallbackApi34(serviceInfo)
            } else {
                enqueueLegacyResolve(serviceInfo)
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val name = serviceInfo.serviceName
            Log.d(TAG, "Service lost: $name ($normalizedType)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                api34Callbacks.remove(name)?.let { cb ->
                    runCatching { nsdManager?.unregisterServiceInfoCallback(cb) }
                }
            }
            if (activeServiceName == name) {
                activeServiceName = null
                onEndpointChanged(null, -1)
            }
        }
    }

    @Synchronized
    fun start() {
        if (running || nsdManager == null) return
        running = true
        runCatching {
            nsdManager.discoverServices(normalizedType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        }.onFailure { err ->
            running = false
            registered = false
            Log.w(TAG, "discoverServices threw for $normalizedType", err)
        }
    }

    @Synchronized
    fun stop() {
        if (!running && !registered && api34Callbacks.isEmpty()) return
        running = false
        synchronized(pendingResolveQueue) {
            pendingResolveQueue.clear()
            resolveInFlight = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val snapshot = api34Callbacks.values.toList()
            api34Callbacks.clear()
            snapshot.forEach { cb ->
                runCatching { nsdManager?.unregisterServiceInfoCallback(cb) }
            }
        }
        if (registered) {
            registered = false
            runCatching { nsdManager?.stopServiceDiscovery(discoveryListener) }
        }
        activeServiceName = null
        callbackExecutor.shutdownNow()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerCallbackApi34(serviceInfo: NsdServiceInfo) {
        val manager = nsdManager ?: return
        val name = serviceInfo.serviceName ?: return
        if (api34Callbacks.containsKey(name)) return

        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                api34Callbacks.remove(name)
                Log.w(TAG, "ServiceInfoCallback registration failed for $name: $errorCode")
            }

            override fun onServiceUpdated(updated: NsdServiceInfo) {
                if (!running) return
                handleResolved(updated.serviceName, updated.hostAddresses, updated.port)
            }

            override fun onServiceLost() {
                api34Callbacks.remove(name)
                if (activeServiceName == name) {
                    activeServiceName = null
                    onEndpointChanged(null, -1)
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                api34Callbacks.remove(name)
            }
        }

        api34Callbacks[name] = callback
        runCatching {
            manager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
        }.onFailure { err ->
            api34Callbacks.remove(name)
            Log.w(TAG, "registerServiceInfoCallback threw for $name", err)
        }
    }

    private fun enqueueLegacyResolve(serviceInfo: NsdServiceInfo) {
        synchronized(pendingResolveQueue) {
            if (pendingResolveQueue.any { it.serviceName == serviceInfo.serviceName }) return
            pendingResolveQueue.addLast(serviceInfo)
            drainLegacyResolveQueueLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun drainLegacyResolveQueueLocked() {
        if (!running || resolveInFlight) return
        val manager = nsdManager ?: return
        val next = pendingResolveQueue.pollFirst() ?: return
        resolveInFlight = true

        runCatching {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "resolveService failed for ${info.serviceName}: $errorCode")
                    onLegacyResolveDone()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (running) {
                        val addresses = info.host?.let { listOf(it) }.orEmpty()
                        handleResolved(info.serviceName, addresses, info.port)
                    }
                    onLegacyResolveDone()
                }
            })
        }.onFailure { err ->
            Log.w(TAG, "resolveService threw for ${next.serviceName}", err)
            onLegacyResolveDone()
        }
    }

    private fun onLegacyResolveDone() {
        synchronized(pendingResolveQueue) {
            resolveInFlight = false
            if (running) {
                drainLegacyResolveQueueLocked()
            }
        }
    }

    private fun handleResolved(serviceName: String?, addresses: List<InetAddress>, port: Int) {
        if (port !in 1..65535) return
        val localAddresses = getLocalInterfaceAddresses()
        val matchingLocal = addresses.firstOrNull { candidate ->
            candidate.isLoopbackAddress || localAddresses.any { local ->
                local.address.contentEquals(candidate.address)
            }
        }

        // Only emit services belonging to this device (or loopback) to avoid pairing a neighbor's phone.
        if (matchingLocal == null) {
            Log.d(TAG, "Ignoring non-local service $serviceName ($addresses:$port)")
            return
        }

        val preferredHost = addresses
            .filterIsInstance<Inet4Address>()
            .firstOrNull { candidate ->
                candidate.isLoopbackAddress || localAddresses.any { local ->
                    local.address.contentEquals(candidate.address)
                }
            }?.hostAddress
            ?: findLocalIpv4Address()
            ?: "127.0.0.1"

        activeServiceName = serviceName
        Log.d(TAG, "Resolved local $normalizedType -> $preferredHost:$port ($serviceName)")
        onEndpointChanged(preferredHost, port)
    }

    companion object {
        private const val TAG = "ModernAdbMdns"
        const val SERVICE_TYPE_TLS_PAIRING = "_adb-tls-pairing._tcp"
        const val SERVICE_TYPE_TLS_CONNECT = "_adb-tls-connect._tcp"

        private fun getLocalInterfaceAddresses(): List<InetAddress> = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            buildList {
                for (iface in Collections.list(interfaces)) {
                    if (!iface.isUp) continue
                    for (addr in Collections.list(iface.inetAddresses)) {
                        add(addr)
                    }
                }
            }
        }.getOrDefault(emptyList())

        fun findLocalIpv4Address(): String? = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<Pair<Int, String>>()
            for (iface in Collections.list(interfaces)) {
                if (!iface.isUp || iface.isLoopback) continue
                val ifaceName = iface.name.lowercase()
                val priority = when {
                    ifaceName.startsWith("wlan") -> 0
                    ifaceName.startsWith("eth") -> 1
                    ifaceName.startsWith("ap") -> 2
                    else -> 3
                }
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        candidates += priority to host
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second
        }.getOrNull()
    }
}
