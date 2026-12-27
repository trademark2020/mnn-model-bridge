package com.mnnbridge.app.shizuku

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import com.mnnbridge.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class PrivilegeBackend(val displayName: String, val packageName: String?) {
    SHEVERY("Shevery", ShizukuSessionCoordinator.SHEVERY_PACKAGE),
    SHIZUKU("Shizuku", ShizukuSessionCoordinator.SHIZUKU_PACKAGE),
    GENERIC("Shevery / Shizuku", null)
}

sealed interface ShizukuConnectionState {
    data object NotInstalled : ShizukuConnectionState
    data object NotRunning : ShizukuConnectionState
    data object PermissionRequired : ShizukuConnectionState
    data object PermissionDeniedPermanently : ShizukuConnectionState
    data object Binding : ShizukuConnectionState
    data class Connected(val uid: Int, val shizukuVersion: Int) : ShizukuConnectionState
    data class Error(val message: String) : ShizukuConnectionState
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

class ShizukuSessionCoordinator(context: Context) {

    private val appContext = context.applicationContext
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val pullScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isPullingBinder = AtomicBoolean(false)

    private val _backend = MutableStateFlow(PrivilegeBackend.GENERIC)
    val backend: StateFlow<PrivilegeBackend> = _backend.asStateFlow()

    private val _state = MutableStateFlow<ShizukuConnectionState>(ShizukuConnectionState.NotRunning)
    val state: StateFlow<ShizukuConnectionState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    @Volatile
    private var shellService: IMnnShellService? = null

    @Volatile
    private var isBinding = false

    val hubRepository = MnnHubRepository(this)

    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, MnnShellUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shizuku_service")
        .tag("mnn_shell_service")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            isBinding = false
            val backendName = _backend.value.displayName
            if (binder == null || !binder.pingBinder()) {
                shellService = null
                _state.value = ShizukuConnectionState.Error("Received invalid $backendName service binder.")
                log(LogLevel.ERROR, "Invalid $backendName service binder received.")
                return
            }

            val service = IMnnShellService.Stub.asInterface(binder)
            shellService = service
            val uid = runCatching { service.uid }.getOrElse { -1 }
            val apiVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
            _backend.value = resolveBackend(
                sheveryInstalled = isSheveryInstalled(),
                shizukuInstalled = isShizukuInstalled(),
                binderAlive = true,
                serverVersion = apiVersion
            )
            val resolvedName = _backend.value.displayName
            _state.value = ShizukuConnectionState.Connected(uid = uid, shizukuVersion = apiVersion)
            log(LogLevel.SUCCESS, "$resolvedName shell service connected (uid=$uid, API v$apiVersion).")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            shellService = null
            log(LogLevel.WARN, "${_backend.value.displayName} shell service disconnected.")
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        val serverVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
        _backend.value = resolveBackend(
            sheveryInstalled = isSheveryInstalled(),
            shizukuInstalled = isShizukuInstalled(),
            binderAlive = true,
            serverVersion = serverVersion
        )
        log(LogLevel.INFO, "${_backend.value.displayName} binder received.")
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        isBinding = false
        shellService = null
        log(LogLevel.WARN, "${_backend.value.displayName} binder died. Restart ${_backend.value.displayName}.")
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQUEST_CODE_SHIZUKU) return@OnRequestPermissionResultListener
        val backendName = _backend.value.displayName
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            log(LogLevel.SUCCESS, "$backendName permission granted.")
            bindUserService()
        } else {
            val permanent = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            _state.value = if (permanent) {
                ShizukuConnectionState.PermissionDeniedPermanently
            } else {
                ShizukuConnectionState.PermissionRequired
            }
            log(LogLevel.ERROR, "$backendName permission denied.")
        }
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshStatus()
    }

    fun isPackageInstalled(packageName: String): Boolean {
        return runCatching {
            appContext.packageManager.getPackageInfo(packageName, 0)
        }.isSuccess
    }

    fun isSheveryInstalled(): Boolean = isPackageInstalled(SHEVERY_PACKAGE)

    fun isShizukuInstalled(): Boolean = isPackageInstalled(SHIZUKU_PACKAGE)

    fun getInstalledManagerPackage(): String? {
        return when {
            isSheveryInstalled() -> SHEVERY_PACKAGE
            isShizukuInstalled() -> SHIZUKU_PACKAGE
            else -> null
        }
    }

    @SuppressLint("RestrictedApi")
    private fun tryPullSheveryBinderAsync() {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return
        if (!isPullingBinder.compareAndSet(false, true)) return

        pullScope.launch {
            try {
                val authorities = listOf(
                    SheveryBinderProvider.SHEVERY_MANAGER_AUTHORITY,
                    SheveryBinderProvider.SHEVERY_MANAGER_LEGACY_AUTHORITY
                )
                for (authority in authorities) {
                    val providerInfo = runCatching {
                        appContext.packageManager.resolveContentProvider(authority, 0)
                    }.getOrNull()
                    if (providerInfo == null || providerInfo.packageName != SHEVERY_PACKAGE) {
                        continue
                    }
                    val extras = Bundle().apply {
                        putString(
                            SheveryBinderProvider.ATTACH_APPLICATION_PACKAGE_NAME,
                            appContext.packageName
                        )
                        putString(
                            SheveryBinderProvider.ATTACH_APPLICATION_CLIENT_CHANNEL,
                            SheveryBinderProvider.CHANNEL_SHEVERY_NATIVE
                        )
                    }
                    val reply = runCatching {
                        appContext.contentResolver.call(
                            Uri.parse("content://$authority"),
                            SheveryBinderProvider.METHOD_REQUEST_BINDER,
                            appContext.packageName,
                            extras
                        )
                    }.getOrNull() ?: continue

                    val binder = SheveryBinderProvider.extractBinderFromBundle(reply)
                    if (binder != null && binder.pingBinder()) {
                        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                            log(LogLevel.INFO, "Acquired Shevery server binder.")
                            Shizuku.onBinderReceived(binder, appContext.packageName)
                        }
                        break
                    }
                }
            } catch (_: Throwable) {
                // Keep quiet when Shevery is installed but its server is stopped.
            } finally {
                isPullingBinder.set(false)
            }
        }
    }

    fun refreshStatus() {
        val sheveryInstalled = isSheveryInstalled()
        val shizukuInstalled = isShizukuInstalled()
        val currentService = shellService
        if (currentService != null && currentService.asBinder().pingBinder()) {
            val apiVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
            _backend.value = resolveBackend(
                sheveryInstalled = sheveryInstalled,
                shizukuInstalled = shizukuInstalled,
                binderAlive = true,
                serverVersion = apiVersion
            )
            if (_state.value !is ShizukuConnectionState.Connected) {
                val uid = runCatching { currentService.uid }.getOrElse { -1 }
                _state.value = ShizukuConnectionState.Connected(uid = uid, shizukuVersion = apiVersion)
            }
            return
        }

        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val serverVersion = if (binderAlive) {
            runCatching { Shizuku.getVersion() }.getOrElse { -1 }
        } else {
            -1
        }
        _backend.value = resolveBackend(
            sheveryInstalled = sheveryInstalled,
            shizukuInstalled = shizukuInstalled,
            binderAlive = binderAlive,
            serverVersion = serverVersion
        )

        if (!binderAlive) {
            shellService = null
            isBinding = false
            if (sheveryInstalled) {
                tryPullSheveryBinderAsync()
            }
            _state.value = if (sheveryInstalled || shizukuInstalled) {
                ShizukuConnectionState.NotRunning
            } else {
                ShizukuConnectionState.NotInstalled
            }
            return
        }

        val backendName = _backend.value.displayName
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(false)) {
            _state.value = ShizukuConnectionState.Error("$backendName API v11+ is required. Please update $backendName.")
            return
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!granted) {
            val permanent = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            _state.value = if (permanent) {
                ShizukuConnectionState.PermissionDeniedPermanently
            } else {
                ShizukuConnectionState.PermissionRequired
            }
            return
        }

        if (!isBinding) {
            bindUserService()
        }
    }

    fun requestPermission() {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            refreshStatus()
            return
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (granted) {
            bindUserService()
            return
        }

        val backendName = _backend.value.displayName
        runCatching {
            log(LogLevel.INFO, "Requesting $backendName permission…")
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }.onFailure { err ->
            val msg = err.message ?: "Failed to request $backendName permission."
            _state.value = ShizukuConnectionState.Error(msg)
            log(LogLevel.ERROR, msg)
        }
    }

    fun bindUserService() {
        val current = shellService
        if (current != null && current.asBinder().pingBinder()) {
            val uid = runCatching { current.uid }.getOrElse { -1 }
            val apiVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
            _state.value = ShizukuConnectionState.Connected(uid = uid, shizukuVersion = apiVersion)
            return
        }
        if (isBinding) return

        val backendName = _backend.value.displayName
        isBinding = true
        _state.value = ShizukuConnectionState.Binding
        log(LogLevel.INFO, "Starting $backendName shell service…")

        runCatching {
            Shizuku.bindUserService(serviceArgs, serviceConnection)
        }.onFailure { err ->
            isBinding = false
            val msg = err.message ?: "Failed to bind $backendName UserService."
            _state.value = ShizukuConnectionState.Error(msg)
            log(LogLevel.ERROR, msg)
        }
    }

    fun reconnect() {
        runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
        shellService = null
        isBinding = false
        log(LogLevel.INFO, "Reconnecting to ${_backend.value.displayName}…")
        refreshStatus()
    }

    fun getServiceOrThrow(): IMnnShellService {
        val svc = shellService
        if (svc != null && svc.asBinder().pingBinder()) {
            return svc
        }
        refreshStatus()
        val backendName = _backend.value.displayName
        throw IllegalStateException("$backendName shell service is not connected. Open the $backendName tab to connect.")
    }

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

    companion object {
        const val SHEVERY_PACKAGE = SheveryBinderProvider.SHEVERY_PACKAGE
        const val SHEVERY_DOWNLOAD_URL = "https://github.com/HmnDev-Tech/shevery/releases"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
        private const val REQUEST_CODE_SHIZUKU = 7001
        private const val MAX_LOG_ENTRIES = 120

        fun resolveBackend(
            sheveryInstalled: Boolean,
            shizukuInstalled: Boolean,
            binderAlive: Boolean,
            serverVersion: Int
        ): PrivilegeBackend {
            return when {
                sheveryInstalled -> PrivilegeBackend.SHEVERY
                shizukuInstalled -> PrivilegeBackend.SHIZUKU
                binderAlive && serverVersion >= 14 -> PrivilegeBackend.SHEVERY
                else -> PrivilegeBackend.GENERIC
            }
        }
    }
}
