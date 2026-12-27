package com.mnnbridge.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.mnnbridge.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
            if (binder == null || !binder.pingBinder()) {
                shellService = null
                _state.value = ShizukuConnectionState.Error("Received invalid Shizuku service binder.")
                log(LogLevel.ERROR, "Invalid Shizuku service binder received.")
                return
            }

            val service = IMnnShellService.Stub.asInterface(binder)
            shellService = service
            val uid = runCatching { service.uid }.getOrElse { -1 }
            val apiVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
            _state.value = ShizukuConnectionState.Connected(uid = uid, shizukuVersion = apiVersion)
            log(LogLevel.SUCCESS, "Shizuku shell service connected (uid=$uid, API v$apiVersion).")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            shellService = null
            log(LogLevel.WARN, "Shizuku shell service disconnected.")
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        log(LogLevel.INFO, "Shizuku binder received.")
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        isBinding = false
        shellService = null
        log(LogLevel.WARN, "Shizuku binder died. Restart Shizuku.")
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQUEST_CODE_SHIZUKU) return@OnRequestPermissionResultListener
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            log(LogLevel.SUCCESS, "Shizuku permission granted.")
            bindUserService()
        } else {
            val permanent = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            _state.value = if (permanent) {
                ShizukuConnectionState.PermissionDeniedPermanently
            } else {
                ShizukuConnectionState.PermissionRequired
            }
            log(LogLevel.ERROR, "Shizuku permission denied.")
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

    fun isShizukuInstalled(): Boolean {
        return runCatching {
            appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }.isSuccess
    }

    fun refreshStatus() {
        val currentService = shellService
        if (currentService != null && currentService.asBinder().pingBinder()) {
            if (_state.value !is ShizukuConnectionState.Connected) {
                val uid = runCatching { currentService.uid }.getOrElse { -1 }
                val apiVersion = runCatching { Shizuku.getVersion() }.getOrElse { -1 }
                _state.value = ShizukuConnectionState.Connected(uid = uid, shizukuVersion = apiVersion)
            }
            return
        }

        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            shellService = null
            isBinding = false
            _state.value = if (isShizukuInstalled()) {
                ShizukuConnectionState.NotRunning
            } else {
                ShizukuConnectionState.NotInstalled
            }
            return
        }

        if (runCatching { Shizuku.isPreV11() }.getOrDefault(false)) {
            _state.value = ShizukuConnectionState.Error("Shizuku v11+ is required. Please update Shizuku.")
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

        runCatching {
            log(LogLevel.INFO, "Requesting Shizuku permission…")
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }.onFailure { err ->
            val msg = err.message ?: "Failed to request Shizuku permission."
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

        isBinding = true
        _state.value = ShizukuConnectionState.Binding
        log(LogLevel.INFO, "Starting Shizuku shell service…")

        runCatching {
            Shizuku.bindUserService(serviceArgs, serviceConnection)
        }.onFailure { err ->
            isBinding = false
            val msg = err.message ?: "Failed to bind Shizuku UserService."
            _state.value = ShizukuConnectionState.Error(msg)
            log(LogLevel.ERROR, msg)
        }
    }

    fun reconnect() {
        runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
        shellService = null
        isBinding = false
        log(LogLevel.INFO, "Reconnecting to Shizuku…")
        refreshStatus()
    }

    fun getServiceOrThrow(): IMnnShellService {
        val svc = shellService
        if (svc != null && svc.asBinder().pingBinder()) {
            return svc
        }
        refreshStatus()
        throw IllegalStateException("Shizuku shell service is not connected. Open the Shizuku tab to connect.")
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
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
        private const val REQUEST_CODE_SHIZUKU = 7001
        private const val MAX_LOG_ENTRIES = 120
    }
}
