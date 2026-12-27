package com.mnnbridge.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mnnbridge.app.MnnBridgeApp
import com.mnnbridge.app.adb.AdbConnectionState
import com.mnnbridge.app.adb.DeviceInfo
import com.mnnbridge.app.adb.DiscoveredAdbPorts
import com.mnnbridge.app.adb.HubModel
import com.mnnbridge.app.adb.InstallResult
import com.mnnbridge.app.adb.LogEntry
import com.mnnbridge.app.adb.LogLevel
import com.mnnbridge.app.adb.MnnHubRepository
import com.mnnbridge.app.adb.TransferProgress
import com.mnnbridge.app.model.MnnConfigOverride
import com.mnnbridge.app.model.MnnModelValidator
import com.mnnbridge.app.model.ModelFileEntry
import com.mnnbridge.app.model.ModelInspectionResult
import com.mnnbridge.app.model.SafPathResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

enum class BridgeTab(val label: String) {
    ADD_MODEL("Add Model"),
    MODEL_HUB("Model Hub"),
    WIRELESS_ADB("Wireless ADB")
}

data class BridgeUiState(
    val selectedTab: BridgeTab = BridgeTab.ADD_MODEL,
    val connectionState: AdbConnectionState = AdbConnectionState.Disconnected,
    val discoveredPorts: DiscoveredAdbPorts = DiscoveredAdbPorts(),
    val keyFingerprint: String = "",
    val logs: List<LogEntry> = emptyList(),
    val deviceInfo: DeviceInfo = DeviceInfo(),
    val hubModels: List<HubModel> = emptyList(),
    val isRefreshingHub: Boolean = false,
    val isInspectingFolder: Boolean = false,
    val selectedModel: ModelInspectionResult? = null,
    val targetDirName: String = "",
    val overwriteExisting: Boolean = true,
    val backendOverride: String? = null,
    val precisionOverride: String? = null,
    val threadNumOverride: Int? = null,
    val useMmapOverride: Boolean? = null,
    val transferProgress: TransferProgress? = null,
    val lastInstallResult: InstallResult? = null,
    val isTransferring: Boolean = false,
    val manualHost: String = "127.0.0.1",
    val manualConnectPort: String = "",
    val isPairingServiceRunning: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator = (application as MnnBridgeApp).sessionCoordinator
    private val repository = coordinator.hubRepository

    private val _uiState = MutableStateFlow(
        BridgeUiState(
            manualHost = coordinator.savedHost,
            manualConnectPort = coordinator.savedConnectPort.takeIf { it > 0 }?.toString().orEmpty()
        )
    )
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var installJob: Job? = null

    init {
        viewModelScope.launch {
            coordinator.connectionState.collect { state ->
                _uiState.update { it.copy(connectionState = state) }
                if (state is AdbConnectionState.Connected) {
                    refreshHub()
                }
            }
        }
        viewModelScope.launch {
            coordinator.discoveryController.ports.collect { ports ->
                _uiState.update { current ->
                    val autoPort = if (current.manualConnectPort.isBlank() && ports.connectPort != null) {
                        ports.connectPort.toString()
                    } else {
                        current.manualConnectPort
                    }
                    current.copy(discoveredPorts = ports, manualConnectPort = autoPort)
                }
            }
        }
        viewModelScope.launch {
            coordinator.logs.collect { logs ->
                _uiState.update { it.copy(logs = logs) }
            }
        }
        viewModelScope.launch {
            coordinator.keyFingerprint.collect { fp ->
                _uiState.update { it.copy(keyFingerprint = fp) }
            }
        }
        viewModelScope.launch {
            com.mnnbridge.app.service.WirelessPairingService.isRunning.collect { running ->
                _uiState.update { it.copy(isPairingServiceRunning = running) }
            }
        }
        coordinator.discoveryController.start()
    }

    fun showMessage(message: String) {
        emitSnackbar(message)
    }

    override fun onCleared() {
        super.onCleared()
        coordinator.discoveryController.stop()
    }

    fun selectTab(tab: BridgeTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == BridgeTab.MODEL_HUB && _uiState.value.connectionState is AdbConnectionState.Connected) {
            refreshHub()
        }
    }

    fun updateTargetDirName(value: String) {
        _uiState.update { it.copy(targetDirName = value) }
    }

    fun setOverwriteExisting(overwrite: Boolean) {
        _uiState.update { it.copy(overwriteExisting = overwrite) }
    }

    fun setBackendOverride(value: String?) {
        _uiState.update { it.copy(backendOverride = value) }
    }

    fun setPrecisionOverride(value: String?) {
        _uiState.update { it.copy(precisionOverride = value) }
    }

    fun setThreadNumOverride(value: Int?) {
        _uiState.update { it.copy(threadNumOverride = value) }
    }

    fun setUseMmapOverride(value: Boolean?) {
        _uiState.update { it.copy(useMmapOverride = value) }
    }

    fun resetConfigOverrides() {
        _uiState.update {
            it.copy(
                backendOverride = null,
                precisionOverride = null,
                threadNumOverride = null,
                useMmapOverride = null
            )
        }
    }

    fun updateManualHost(host: String) {
        _uiState.update { it.copy(manualHost = host) }
    }

    fun updateManualConnectPort(port: String) {
        _uiState.update { it.copy(manualConnectPort = port.filter { ch -> ch.isDigit() }) }
    }

    fun inspectSelectedFolder(treeUri: Uri) {
        val context = getApplication<Application>()
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        _uiState.update {
            it.copy(
                isInspectingFolder = true,
                lastInstallResult = null,
                transferProgress = null
            )
        }

        viewModelScope.launch {
            val inspection = withContext(Dispatchers.IO) {
                val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                    ?: return@withContext ModelInspectionResult(
                        displayName = "Unknown folder",
                        suggestedDirName = "mnn_model",
                        files = emptyList(),
                        totalBytes = 0L,
                        configRawJson = null,
                        configInfo = null,
                        issues = listOf(
                            com.mnnbridge.app.model.ValidationIssue(
                                com.mnnbridge.app.model.ValidationSeverity.ERROR,
                                "Unable to open the selected folder URI."
                            )
                        ),
                        treeUri = treeUri
                    )

                val entries = mutableListOf<ModelFileEntry>()
                collectFilesRecursive(rootDoc, "", entries)

                val folderName = rootDoc.name ?: "mnn_model"
                val result = MnnModelValidator.inspect(
                    folderName = folderName,
                    allEntries = entries,
                    readConfigJson = { entry ->
                        val uri = entry.uri ?: return@inspect null
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                stream.readBytes().toString(StandardCharsets.UTF_8)
                            }
                        }.getOrNull()
                    }
                )
                result.copy(
                    treeUri = treeUri,
                    resolvedFilesystemPath = SafPathResolver.resolveTreeUri(treeUri)
                )
            }

            _uiState.update {
                it.copy(
                    isInspectingFolder = false,
                    selectedModel = inspection,
                    targetDirName = inspection.suggestedDirName,
                    backendOverride = null,
                    precisionOverride = null,
                    threadNumOverride = null,
                    useMmapOverride = null
                )
            }

            val label = if (inspection.isValid) {
                "Validated \"${inspection.displayName}\" (${inspection.files.size} files, ${MnnHubRepository.formatBytes(inspection.totalBytes)})"
            } else {
                "Selected \"${inspection.displayName}\" — see validation messages"
            }
            coordinator.log(if (inspection.isValid) LogLevel.INFO else LogLevel.WARN, label)
        }
    }

    private fun collectFilesRecursive(
        dir: DocumentFile,
        prefix: String,
        out: MutableList<ModelFileEntry>
    ) {
        if (prefix.count { it == '/' } > 3) return
        dir.listFiles().forEach { child ->
            val name = child.name ?: return@forEach
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectFilesRecursive(child, rel, out)
            } else if (child.isFile) {
                out += ModelFileEntry(
                    relativePath = rel,
                    name = name,
                    sizeBytes = child.length().coerceAtLeast(0L),
                    uri = child.uri
                )
            }
        }
    }

    fun installSelectedModel() {
        val state = _uiState.value
        val model = state.selectedModel ?: return
        if (!model.isValid) {
            emitSnackbar("Fix validation errors before adding this model.")
            return
        }
        if (state.connectionState !is AdbConnectionState.Connected) {
            emitSnackbar("Connect Wireless ADB first.")
            _uiState.update { it.copy(selectedTab = BridgeTab.WIRELESS_ADB) }
            return
        }
        if (state.isTransferring) return

        val override = MnnConfigOverride(
            backendType = state.backendOverride,
            precision = state.precisionOverride,
            threadNum = state.threadNumOverride,
            useMmap = state.useMmapOverride
        ).takeIf { it.hasChanges() }

        installJob?.cancel()
        installJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTransferring = true,
                    lastInstallResult = null,
                    transferProgress = TransferProgress(
                        stage = "Starting model installation…",
                        totalBytes = model.totalBytes,
                        fileCount = model.files.size
                    )
                )
            }

            runCatching {
                repository.installModel(
                    context = getApplication(),
                    selection = model,
                    rawTargetDirName = state.targetDirName,
                    overwrite = state.overwriteExisting,
                    configOverride = override,
                    onProgress = { progress ->
                        _uiState.update { it.copy(transferProgress = progress) }
                    }
                )
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        isTransferring = false,
                        transferProgress = null,
                        lastInstallResult = result
                    )
                }
                coordinator.log(
                    LogLevel.SUCCESS,
                    "Installed \"${result.targetDirName}\" (${result.fileCount} files via ${result.mode.label})."
                )
                emitSnackbar("Added \"${result.targetDirName}\" to MNN Chat Model Hub.")
                refreshHub()
            }.onFailure { err ->
                val msg = err.message ?: "Model transfer failed"
                _uiState.update {
                    it.copy(
                        isTransferring = false,
                        transferProgress = null
                    )
                }
                coordinator.log(LogLevel.ERROR, "Install failed: $msg")
                emitSnackbar(msg)
            }
        }
    }

    fun cancelTransfer() {
        installJob?.cancel()
        installJob = null
        _uiState.update { it.copy(isTransferring = false, transferProgress = null) }
        coordinator.log(LogLevel.WARN, "Model transfer canceled.")
        emitSnackbar("Transfer canceled.")
    }

    fun refreshHub() {
        if (_uiState.value.connectionState !is AdbConnectionState.Connected) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingHub = true) }
            runCatching { repository.inspectDeviceAndHub() }
                .onSuccess { snapshot ->
                    _uiState.update {
                        it.copy(
                            isRefreshingHub = false,
                            deviceInfo = snapshot.deviceInfo,
                            hubModels = snapshot.models
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isRefreshingHub = false) }
                    coordinator.log(LogLevel.ERROR, "Hub refresh failed: ${err.message}")
                    emitSnackbar("Could not inspect MNN Hub: ${err.message}")
                }
        }
    }

    fun fixPermissions(dirName: String) {
        viewModelScope.launch {
            runCatching { repository.fixModelPermissions(dirName) }
                .onSuccess {
                    coordinator.log(LogLevel.SUCCESS, "Fixed read permissions for \"$dirName\".")
                    emitSnackbar("Permissions fixed for \"$dirName\".")
                    refreshHub()
                }
                .onFailure { err ->
                    coordinator.log(LogLevel.ERROR, "chmod failed: ${err.message}")
                    emitSnackbar("Failed to fix permissions: ${err.message}")
                }
        }
    }

    fun deleteHubModel(dirName: String) {
        viewModelScope.launch {
            runCatching { repository.deleteHubModel(dirName) }
                .onSuccess {
                    coordinator.log(LogLevel.INFO, "Removed \"$dirName\" from MNN Chat Model Hub.")
                    emitSnackbar("Deleted \"$dirName\".")
                    refreshHub()
                }
                .onFailure { err ->
                    coordinator.log(LogLevel.ERROR, "Delete failed: ${err.message}")
                    emitSnackbar("Failed to delete \"$dirName\": ${err.message}")
                }
        }
    }

    fun restartAndLaunchMnnChat() {
        val pkg = _uiState.value.deviceInfo.installedMnnChatPackage
            ?: MnnHubRepository.MNN_CHAT_PACKAGES.firstOrNull()
            ?: return
        viewModelScope.launch {
            runCatching { repository.restartAndLaunchMnnChat(pkg) }
                .onSuccess {
                    coordinator.log(LogLevel.SUCCESS, "Relaunched MNN Chat ($pkg).")
                }
                .onFailure { err ->
                    coordinator.log(LogLevel.ERROR, "Failed to launch MNN Chat: ${err.message}")
                    emitSnackbar("Could not launch MNN Chat. Open it manually after installing.")
                }
        }
    }

    fun autoConnect() {
        viewModelScope.launch {
            val res = coordinator.autoConnect()
            if (res.isFailure) {
                emitSnackbar(res.exceptionOrNull()?.message ?: "Auto-connect failed.")
            } else {
                emitSnackbar("Connected to Wireless ADB.")
            }
        }
    }

    fun manualPair(host: String, portText: String, code: String) {
        val port = portText.toIntOrNull() ?: -1
        viewModelScope.launch {
            val pairRes = coordinator.pair(host, port, code)
            if (pairRes.isFailure) {
                emitSnackbar(pairRes.exceptionOrNull()?.message ?: "Pairing failed.")
            } else {
                emitSnackbar("Paired! Tap Auto-Connect or enter your connect port.")
            }
        }
    }

    fun manualConnect(host: String, portText: String) {
        val port = portText.toIntOrNull() ?: -1
        viewModelScope.launch {
            val res = coordinator.connect(host, port)
            if (res.isFailure) {
                emitSnackbar(res.exceptionOrNull()?.message ?: "Connection failed.")
            } else {
                emitSnackbar("Connected to Wireless ADB.")
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            coordinator.disconnect()
            _uiState.update { it.copy(hubModels = emptyList()) }
        }
    }

    fun resetKeyIdentity() {
        viewModelScope.launch {
            coordinator.resetIdentity()
            emitSnackbar("ADB key identity reset. Pair Wireless Debugging again.")
        }
    }

    fun clearLogs() {
        coordinator.clearLogs()
    }

    fun restartMdnsScan() {
        coordinator.discoveryController.restart()
        coordinator.log(LogLevel.INFO, "Restarted mDNS scan for Wireless Debugging services.")
    }

    private fun emitSnackbar(message: String) {
        _snackbarMessages.tryEmit(message)
    }
}
