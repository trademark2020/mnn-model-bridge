package com.mnnbridge.app.adb

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface AdbConnectionState {
    data object Disconnected : AdbConnectionState
    data class Pairing(val host: String, val port: Int) : AdbConnectionState
    data class Connecting(val label: String) : AdbConnectionState
    data class Connected(val host: String, val port: Int) : AdbConnectionState
    data class Error(val message: String, val pairingRequired: Boolean = false) : AdbConnectionState
}

data class LogEntry(
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

class AdbSessionCoordinator(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyStore = AdbKeyStore(File(appContext.filesDir, "adb_keys"))
    val connectionManager = BridgeAdbConnectionManager(keyStore)
    val shellExecutor = AdbShellExecutor(connectionManager)
    val syncClient = AdbSyncClient(connectionManager)
    val hubRepository = MnnHubRepository(shellExecutor, syncClient)
    val discoveryController = AdbDiscoveryController(appContext)

    private val opMutex = Mutex()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _connectionState = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Disconnected)
    val connectionState: StateFlow<AdbConnectionState> = _connectionState.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _keyFingerprint = MutableStateFlow(keyStore.getFingerprintSha256())
    val keyFingerprint: StateFlow<String> = _keyFingerprint.asStateFlow()

    val savedHost: String
        get() = prefs.getString(KEY_LAST_HOST, "127.0.0.1") ?: "127.0.0.1"

    val savedConnectPort: Int
        get() = prefs.getInt(KEY_LAST_PORT, -1)

    fun log(level: LogLevel, message: String) {
        val entry = LogEntry(
            timestamp = timeFormat.format(Date()),
            level = level,
            message = message
        )
        _logs.update { current -> (current + entry).takeLast(MAX_LOG_ENTRIES) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> =
        opMutex.withLock {
            withContext(Dispatchers.IO) {
                val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
                val cleanCode = pairingCode.filter { it.isDigit() }
                if (port !in 1..65535) {
                    val err = IllegalArgumentException("Invalid pairing port: $port")
                    log(LogLevel.ERROR, err.message!!)
                    return@withContext Result.failure(err)
                }
                if (cleanCode.length != 6) {
                    val err = IllegalArgumentException("Pairing code must be 6 digits.")
                    log(LogLevel.ERROR, err.message!!)
                    return@withContext Result.failure(err)
                }

                _connectionState.value = AdbConnectionState.Pairing(cleanHost, port)
                log(LogLevel.INFO, "Pairing with $cleanHost:$port…")

                runCatching {
                    val ok = connectionManager.pair(cleanHost, port, cleanCode)
                    if (!ok) error("Pairing rejected by Wireless Debugging daemon.")
                }.onSuccess {
                    prefs.edit().putString(KEY_LAST_HOST, cleanHost).apply()
                    _connectionState.value = AdbConnectionState.Disconnected
                    log(LogLevel.SUCCESS, "Paired successfully with $cleanHost:$port.")
                }.onFailure { throwable ->
                    val msg = throwable.message ?: "Pairing failed"
                    _connectionState.value = AdbConnectionState.Error(msg)
                    log(LogLevel.ERROR, "Pairing failed: $msg")
                }
            }
        }

    suspend fun connect(host: String, port: Int): Result<Unit> =
        opMutex.withLock {
            withContext(Dispatchers.IO) {
                val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
                if (port !in 1..65535) {
                    val err = IllegalArgumentException("Invalid connect port: $port")
                    log(LogLevel.ERROR, err.message!!)
                    return@withContext Result.failure(err)
                }

                _connectionState.value = AdbConnectionState.Connecting("$cleanHost:$port")
                log(LogLevel.INFO, "Connecting to Wireless ADB at $cleanHost:$port…")

                runCatching {
                    if (connectionManager.isConnected) {
                        connectionManager.safeDisconnect()
                    }
                    val ok = connectionManager.connect(cleanHost, port)
                    if (!ok) error("Connection declined or daemon already busy.")
                }.onSuccess {
                    prefs.edit()
                        .putString(KEY_LAST_HOST, cleanHost)
                        .putInt(KEY_LAST_PORT, port)
                        .apply()
                    _connectionState.value = AdbConnectionState.Connected(cleanHost, port)
                    log(LogLevel.SUCCESS, "Connected to $cleanHost:$port.")
                }.onFailure { throwable ->
                    val pairingNeeded = throwable.javaClass.simpleName.contains("Pairing") ||
                        throwable.javaClass.simpleName.contains("Auth")
                    val msg = when {
                        pairingNeeded -> "Authorization required. Pair with Wireless Debugging first."
                        else -> throwable.message ?: "Connection failed"
                    }
                    _connectionState.value = AdbConnectionState.Error(msg, pairingRequired = pairingNeeded)
                    log(LogLevel.ERROR, "Connect failed: $msg")
                }
            }
        }

    suspend fun pairWithFallback(
        preferredHost: String?,
        port: Int,
        pairingCode: String
    ): Result<Unit> {
        val localIp = ModernAdbMdns.findLocalIpv4Address()
        val trimmedPreferred = preferredHost?.trim()?.takeIf { it.isNotEmpty() }
        val isLocalPreferred = trimmedPreferred == null ||
            trimmedPreferred == "127.0.0.1" ||
            trimmedPreferred == "::1" ||
            trimmedPreferred == localIp

        val candidates = buildList {
            if (isLocalPreferred) {
                add("127.0.0.1")
                if (trimmedPreferred != null && trimmedPreferred != "127.0.0.1" && trimmedPreferred != "::1") {
                    add(trimmedPreferred)
                }
                if (localIp != null && localIp !in this) {
                    add(localIp)
                }
            } else {
                add(trimmedPreferred!!)
            }
        }

        var lastResult: Result<Unit> = Result.failure(IllegalStateException("No pairing host candidates"))
        for ((index, candidateHost) in candidates.withIndex()) {
            val result = pair(candidateHost, port, pairingCode)
            if (result.isSuccess) return result
            lastResult = result
            val err = result.exceptionOrNull()
            val retryable = err is java.io.IOException
            if (!retryable || index == candidates.lastIndex) {
                return result
            }
            log(LogLevel.WARN, "Retrying pairing on fallback host ${candidates[index + 1]}:$port…")
        }
        return lastResult
    }

    suspend fun autoConnect(context: Context = appContext, timeoutMs: Long = 8_000L): Result<Unit> =
        opMutex.withLock {
            withContext(Dispatchers.IO) {
                _connectionState.value = AdbConnectionState.Connecting("mDNS auto-detect")
                log(LogLevel.INFO, "Scanning local network (mDNS) for Wireless Debugging…")

                if (connectionManager.isConnected) {
                    connectionManager.safeDisconnect()
                }

                // 1) Try ModernAdbMdns first (API 34+ ServiceInfoCallback / serialized legacy queue)
                discoveryController.restart()
                val discovered = discoveryController.awaitConnectEndpoint(timeoutMs.coerceAtMost(5_000L))
                if (discovered != null) {
                    val (discHost, discPort) = discovered
                    val hostCandidates = listOf("127.0.0.1", discHost).distinct()
                    for (candidate in hostCandidates) {
                        val direct = runCatching {
                            val ok = connectionManager.connect(candidate, discPort)
                            if (!ok) error("Connection declined on $candidate:$discPort.")
                        }
                        if (direct.isSuccess) {
                            prefs.edit()
                                .putString(KEY_LAST_HOST, candidate)
                                .putInt(KEY_LAST_PORT, discPort)
                                .apply()
                            _connectionState.value = AdbConnectionState.Connected(candidate, discPort)
                            log(LogLevel.SUCCESS, "Auto-connected to Wireless ADB ($candidate:$discPort).")
                            return@withContext Result.success(Unit)
                        }
                    }
                }

                // 2) Fallback: libadb-android built-in mDNS autoConnect
                val mdnsResult = runCatching {
                    val ok = connectionManager.autoConnect(context.applicationContext, 4_000L)
                    if (!ok) error("Auto-connect did not establish a session.")
                }

                if (mdnsResult.isSuccess) {
                    val host = connectionManager.hostAddress ?: "127.0.0.1"
                    val knownPort = discoveryController.ports.value.connectPort ?: savedConnectPort.takeIf { it > 0 } ?: 0
                    prefs.edit().putString(KEY_LAST_HOST, host).apply()
                    if (knownPort > 0) {
                        prefs.edit().putInt(KEY_LAST_PORT, knownPort).apply()
                    }
                    _connectionState.value = AdbConnectionState.Connected(host, knownPort)
                    log(LogLevel.SUCCESS, "Auto-connected to Wireless ADB ($host${if (knownPort > 0) ":$knownPort" else ""}).")
                    return@withContext Result.success(Unit)
                }

                // 3) Final fallback: try previously saved port directly
                val ports = discoveryController.ports.value
                val fallbackHost = ports.connectHost ?: savedHost
                val fallbackPort = ports.connectPort ?: savedConnectPort
                if (fallbackPort in 1..65535) {
                    log(LogLevel.WARN, "mDNS auto-connect failed, trying $fallbackHost:$fallbackPort…")
                    val direct = runCatching {
                        val ok = connectionManager.connect(fallbackHost, fallbackPort)
                        if (!ok) error("Could not connect to $fallbackHost:$fallbackPort.")
                    }
                    if (direct.isSuccess) {
                        _connectionState.value = AdbConnectionState.Connected(fallbackHost, fallbackPort)
                        log(LogLevel.SUCCESS, "Connected to $fallbackHost:$fallbackPort.")
                        return@withContext Result.success(Unit)
                    }
                }

                val throwable = mdnsResult.exceptionOrNull()
                val pairingNeeded = throwable?.javaClass?.simpleName?.contains("Pairing") == true ||
                    throwable?.javaClass?.simpleName?.contains("Auth") == true
                val msg = when {
                    pairingNeeded -> "Device is not paired yet. Complete Wireless Debugging pairing first."
                    else -> throwable?.message ?: "Could not find Wireless Debugging service. Ensure it is enabled."
                }
                _connectionState.value = AdbConnectionState.Error(msg, pairingRequired = pairingNeeded)
                log(LogLevel.ERROR, "Auto-connect failed: $msg")
                Result.failure(throwable ?: IllegalStateException(msg))
            }
        }

    suspend fun disconnect() = opMutex.withLock {
        withContext(Dispatchers.IO) {
            connectionManager.safeDisconnect()
            _connectionState.value = AdbConnectionState.Disconnected
            log(LogLevel.INFO, "Disconnected from Wireless ADB.")
        }
    }

    suspend fun resetIdentity() = opMutex.withLock {
        withContext(Dispatchers.IO) {
            val newFingerprint = connectionManager.resetKeyIdentity()
            _keyFingerprint.value = newFingerprint
            _connectionState.value = AdbConnectionState.Disconnected
            log(LogLevel.WARN, "ADB key identity reset ($newFingerprint). Pair again before connecting.")
        }
    }

    companion object {
        private const val PREFS_NAME = "mnn_bridge_adb"
        private const val KEY_LAST_HOST = "last_host"
        private const val KEY_LAST_PORT = "last_port"
        private const val MAX_LOG_ENTRIES = 120
    }
}
