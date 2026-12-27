package com.mnnbridge.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mnnbridge.app.MnnBridgeApp
import com.mnnbridge.app.download.RemoteRepoClient
import com.mnnbridge.app.download.RemoteRepoInspection
import com.mnnbridge.app.download.RepoInputParser
import com.mnnbridge.app.download.RepoSearchResult
import com.mnnbridge.app.model.MnnConfigOverride
import com.mnnbridge.app.model.MnnModelValidator
import com.mnnbridge.app.model.ModelFileEntry
import com.mnnbridge.app.model.ModelInspectionResult
import com.mnnbridge.app.model.SafPathResolver
import com.mnnbridge.app.model.ValidationIssue
import com.mnnbridge.app.model.ValidationSeverity
import com.mnnbridge.app.shizuku.DeviceInfo
import com.mnnbridge.app.shizuku.HubModel
import com.mnnbridge.app.shizuku.InstallResult
import com.mnnbridge.app.shizuku.LogEntry
import com.mnnbridge.app.shizuku.LogLevel
import com.mnnbridge.app.shizuku.MnnHubRepository
import com.mnnbridge.app.shizuku.PrivilegeBackend
import com.mnnbridge.app.shizuku.ShizukuConnectionState
import com.mnnbridge.app.shizuku.TransferProgress
import kotlinx.coroutines.CancellationException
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
    ADD_MODEL("Local"),
    DOWNLOAD("Download"),
    MODEL_HUB("Model Hub"),
    SHIZUKU("Service")
}

data class BridgeUiState(
    val selectedTab: BridgeTab = BridgeTab.ADD_MODEL,
    val privilegeBackend: PrivilegeBackend = PrivilegeBackend.GENERIC,
    val shizukuState: ShizukuConnectionState = ShizukuConnectionState.NotRunning,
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
    val repoInput: String = "",
    val repoRevisionInput: String = "",
    val preferHfMirror: Boolean = false,
    val repoAuthToken: String = "",
    val isInspectingRepo: Boolean = false,
    val isSearchingRepos: Boolean = false,
    val repoSearchResults: List<RepoSearchResult> = emptyList(),
    val repoError: String? = null,
    val remoteRepoInspection: RemoteRepoInspection? = null,
    val downloadTargetDirName: String = "",
    val downloadOverwrite: Boolean = true,
    val downloadBackendOverride: String? = null,
    val downloadPrecisionOverride: String? = null,
    val downloadThreadNumOverride: Int? = null,
    val downloadUseMmapOverride: Boolean? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: TransferProgress? = null,
    val lastDownloadResult: InstallResult? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator = (application as MnnBridgeApp).sessionCoordinator
    private val repository = coordinator.hubRepository
    private val repoClient = RemoteRepoClient()

    private val _uiState = MutableStateFlow(BridgeUiState())
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var installJob: Job? = null
    private var downloadJob: Job? = null
    private var inspectRepoJob: Job? = null

    init {
        viewModelScope.launch {
            coordinator.backend.collect { backend ->
                _uiState.update { it.copy(privilegeBackend = backend) }
            }
        }
        viewModelScope.launch {
            coordinator.state.collect { state ->
                _uiState.update {
                    if (state is ShizukuConnectionState.Connected) {
                        it.copy(shizukuState = state)
                    } else {
                        it.copy(shizukuState = state, hubModels = emptyList())
                    }
                }
                if (state is ShizukuConnectionState.Connected) {
                    refreshHub()
                }
            }
        }
        viewModelScope.launch {
            coordinator.logs.collect { logs ->
                _uiState.update { it.copy(logs = logs) }
            }
        }
        coordinator.refreshStatus()
    }

    fun selectTab(tab: BridgeTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == BridgeTab.MODEL_HUB && _uiState.value.shizukuState is ShizukuConnectionState.Connected) {
            refreshHub()
        }
    }

    fun getInstalledManagerPackage(): String? = coordinator.getInstalledManagerPackage()

    fun refreshShizukuStatus() {
        coordinator.refreshStatus()
    }

    fun requestShizukuPermission() {
        coordinator.requestPermission()
    }

    fun reconnectShizuku() {
        coordinator.reconnect()
    }

    fun clearLogs() {
        coordinator.clearLogs()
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
                            ValidationIssue(
                                ValidationSeverity.ERROR,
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
        if (state.shizukuState !is ShizukuConnectionState.Connected) {
            emitSnackbar("Connect ${state.privilegeBackend.displayName} first.")
            _uiState.update { it.copy(selectedTab = BridgeTab.SHIZUKU) }
            return
        }
        if (state.isTransferring || state.isDownloading) {
            emitSnackbar("Wait for the active transfer/download to finish first.")
            return
        }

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

    fun updateRepoInput(value: String) {
        _uiState.update { it.copy(repoInput = value, repoError = null) }
    }

    fun updateRepoRevisionInput(value: String) {
        _uiState.update { it.copy(repoRevisionInput = value) }
    }

    fun setPreferHfMirror(prefer: Boolean) {
        _uiState.update { it.copy(preferHfMirror = prefer) }
    }

    fun updateRepoAuthToken(value: String) {
        _uiState.update { it.copy(repoAuthToken = value) }
    }

    fun submitRepoInput() {
        val state = _uiState.value
        val spec = RepoInputParser.parse(
            rawInput = state.repoInput,
            revisionOverride = state.repoRevisionInput,
            preferHfMirror = state.preferHfMirror
        )
        if (spec != null) {
            inspectRemoteRepo(spec = spec, selectedSubfolder = null)
        } else {
            searchRemoteRepos(state.repoInput)
        }
    }

    fun selectRepoFromSuggestion(repoId: String) {
        val state = _uiState.value
        _uiState.update { it.copy(repoInput = repoId, repoError = null) }
        val spec = RepoInputParser.parse(
            rawInput = repoId,
            revisionOverride = state.repoRevisionInput,
            preferHfMirror = state.preferHfMirror
        )
        if (spec != null) {
            inspectRemoteRepo(spec = spec, selectedSubfolder = null)
        }
    }

    fun selectRemoteSubfolder(subfolder: String) {
        val current = _uiState.value.remoteRepoInspection ?: return
        inspectRemoteRepo(spec = current.spec, selectedSubfolder = subfolder)
    }

    private fun searchRemoteRepos(query: String) {
        val state = _uiState.value
        inspectRepoJob?.cancel()
        inspectRepoJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSearchingRepos = true,
                    isInspectingRepo = false,
                    repoError = null,
                    lastDownloadResult = null
                )
            }
            runCatching {
                repoClient.searchModels(
                    query = query,
                    preferHfMirror = state.preferHfMirror,
                    authToken = state.repoAuthToken.takeIf { it.isNotBlank() }
                )
            }.onSuccess { results ->
                _uiState.update {
                    it.copy(
                        isSearchingRepos = false,
                        repoSearchResults = results,
                        repoError = if (results.isEmpty()) "No matching MNN repositories found. Try entering owner/repo directly." else null
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                val msg = err.message ?: "Search failed."
                _uiState.update {
                    it.copy(
                        isSearchingRepos = false,
                        repoError = msg
                    )
                }
                coordinator.log(LogLevel.ERROR, "Repo search failed: $msg")
            }
        }
    }

    private fun inspectRemoteRepo(
        spec: com.mnnbridge.app.download.RepoSpec,
        selectedSubfolder: String?
    ) {
        val authToken = _uiState.value.repoAuthToken.takeIf { it.isNotBlank() }
        inspectRepoJob?.cancel()
        inspectRepoJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isInspectingRepo = true,
                    isSearchingRepos = false,
                    repoError = null,
                    repoSearchResults = emptyList(),
                    lastDownloadResult = null,
                    downloadProgress = null
                )
            }
            runCatching {
                repoClient.inspectRepo(
                    spec = spec,
                    selectedSubfolder = selectedSubfolder,
                    authToken = authToken
                )
            }.onSuccess { inspection ->
                _uiState.update {
                    it.copy(
                        isInspectingRepo = false,
                        remoteRepoInspection = inspection,
                        downloadTargetDirName = inspection.modelInspection.suggestedDirName,
                        downloadBackendOverride = null,
                        downloadPrecisionOverride = null,
                        downloadThreadNumOverride = null,
                        downloadUseMmapOverride = null
                    )
                }
                val summary = if (inspection.modelInspection.isValid) {
                    "Inspected ${spec.repoId} (${inspection.filesToDownload.size} files, ${MnnHubRepository.formatBytes(inspection.modelInspection.totalBytes)})"
                } else {
                    "Inspected ${spec.repoId} — see validation messages"
                }
                coordinator.log(
                    if (inspection.modelInspection.isValid) LogLevel.INFO else LogLevel.WARN,
                    summary
                )
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                val msg = err.message ?: "Could not inspect ${spec.repoId}."
                _uiState.update {
                    it.copy(
                        isInspectingRepo = false,
                        repoError = msg
                    )
                }
                coordinator.log(LogLevel.ERROR, "Repo inspect failed: $msg")
            }
        }
    }

    fun updateDownloadTargetDirName(value: String) {
        _uiState.update { it.copy(downloadTargetDirName = value) }
    }

    fun setDownloadOverwrite(overwrite: Boolean) {
        _uiState.update { it.copy(downloadOverwrite = overwrite) }
    }

    fun setDownloadBackendOverride(value: String?) {
        _uiState.update { it.copy(downloadBackendOverride = value) }
    }

    fun setDownloadPrecisionOverride(value: String?) {
        _uiState.update { it.copy(downloadPrecisionOverride = value) }
    }

    fun setDownloadThreadNumOverride(value: Int?) {
        _uiState.update { it.copy(downloadThreadNumOverride = value) }
    }

    fun setDownloadUseMmapOverride(value: Boolean?) {
        _uiState.update { it.copy(downloadUseMmapOverride = value) }
    }

    fun resetDownloadConfigOverrides() {
        _uiState.update {
            it.copy(
                downloadBackendOverride = null,
                downloadPrecisionOverride = null,
                downloadThreadNumOverride = null,
                downloadUseMmapOverride = null
            )
        }
    }

    fun downloadAndInstallRemoteModel() {
        val state = _uiState.value
        val repoInspection = state.remoteRepoInspection ?: return
        if (!repoInspection.modelInspection.isValid || repoInspection.filesToDownload.isEmpty()) {
            emitSnackbar("Fix validation errors before downloading this model.")
            return
        }
        if (state.shizukuState !is ShizukuConnectionState.Connected) {
            emitSnackbar("Connect ${state.privilegeBackend.displayName} first.")
            _uiState.update { it.copy(selectedTab = BridgeTab.SHIZUKU) }
            return
        }
        if (state.isDownloading || state.isTransferring) {
            emitSnackbar("Wait for the active transfer/download to finish first.")
            return
        }

        val override = MnnConfigOverride(
            backendType = state.downloadBackendOverride,
            precision = state.downloadPrecisionOverride,
            threadNum = state.downloadThreadNumOverride,
            useMmap = state.downloadUseMmapOverride
        ).takeIf { it.hasChanges() }

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            val totalBytes = repoInspection.filesToDownload.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    lastDownloadResult = null,
                    downloadProgress = TransferProgress(
                        stage = "Preparing download…",
                        totalBytes = totalBytes,
                        fileCount = repoInspection.filesToDownload.size,
                        mode = com.mnnbridge.app.shizuku.TransferMode.DIRECT_DOWNLOAD
                    )
                )
            }

            try {
                val result = repository.downloadAndInstallModel(
                    repoInspection = repoInspection,
                    rawTargetDirName = state.downloadTargetDirName,
                    overwrite = state.downloadOverwrite,
                    configOverride = override,
                    authToken = state.repoAuthToken.takeIf { it.isNotBlank() },
                    onProgress = { progress ->
                        _uiState.update { it.copy(downloadProgress = progress) }
                    }
                )
                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = null,
                        lastDownloadResult = result
                    )
                }
                coordinator.log(
                    LogLevel.SUCCESS,
                    "Downloaded & installed \"${result.targetDirName}\" (${result.fileCount} files, ${MnnHubRepository.formatBytes(result.totalBytes)})."
                )
                emitSnackbar("Added \"${result.targetDirName}\" to MNN Chat Model Hub.")
                refreshHub()
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isDownloading = false, downloadProgress = null) }
                coordinator.log(LogLevel.WARN, "Model download canceled (partial files kept for resume).")
                emitSnackbar("Download canceled.")
            } catch (err: Throwable) {
                val msg = err.message ?: "Model download failed."
                _uiState.update { it.copy(isDownloading = false, downloadProgress = null) }
                coordinator.log(LogLevel.ERROR, "Download failed: $msg")
                emitSnackbar(msg)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun refreshHub() {
        if (_uiState.value.shizukuState !is ShizukuConnectionState.Connected) return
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

    private fun emitSnackbar(message: String) {
        _snackbarMessages.tryEmit(message)
    }
}
