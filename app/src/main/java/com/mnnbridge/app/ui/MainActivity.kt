package com.mnnbridge.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mnnbridge.app.shizuku.PrivilegeBackend
import com.mnnbridge.app.shizuku.ShizukuSessionCoordinator
import com.mnnbridge.app.ui.screens.AddModelScreen
import com.mnnbridge.app.ui.screens.DownloadModelScreen
import com.mnnbridge.app.ui.screens.ModelHubScreen
import com.mnnbridge.app.ui.screens.ShizukuScreen
import com.mnnbridge.app.ui.theme.MnnModelBridgeTheme

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MnnModelBridgeTheme {
                MnnModelBridgeApp(
                    vm = mainViewModel,
                    onKeepScreenOnChanged = { keepOn ->
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    },
                    onOpenManager = ::openPrivilegeManagerApp,
                    onDownloadShevery = { openUrl(ShizukuSessionCoordinator.SHEVERY_DOWNLOAD_URL) },
                    onDownloadShizuku = { openUrl(ShizukuSessionCoordinator.SHIZUKU_DOWNLOAD_URL) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mainViewModel.refreshShizukuStatus()
    }

    private fun openPrivilegeManagerApp() {
        val pkg = mainViewModel.getInstalledManagerPackage()
        val launchIntent = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launchIntent) }
        } else {
            openUrl(ShizukuSessionCoordinator.SHEVERY_DOWNLOAD_URL)
        }
    }

    private fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MnnModelBridgeApp(
    vm: MainViewModel,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onOpenManager: () -> Unit,
    onDownloadShevery: () -> Unit,
    onDownloadShizuku: () -> Unit
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val keepScreenOn = state.isTransferring || state.isDownloading

    DisposableEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
        onDispose {
            onKeepScreenOnChanged(false)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.inspectSelectedFolder(uri)
        }
    }

    LaunchedEffect(vm) {
        vm.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val serviceTabLabel = when (state.privilegeBackend) {
        PrivilegeBackend.SHEVERY -> "Shevery"
        PrivilegeBackend.SHIZUKU -> "Shizuku"
        PrivilegeBackend.GENERIC -> "Service"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "MNN Model Bridge",
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.selectedTab == BridgeTab.ADD_MODEL,
                    onClick = { vm.selectTab(BridgeTab.ADD_MODEL) },
                    icon = { Icon(Icons.Rounded.AddCircleOutline, contentDescription = null) },
                    label = { Text(BridgeTab.ADD_MODEL.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == BridgeTab.DOWNLOAD,
                    onClick = { vm.selectTab(BridgeTab.DOWNLOAD) },
                    icon = { Icon(Icons.Rounded.CloudDownload, contentDescription = null) },
                    label = { Text(BridgeTab.DOWNLOAD.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == BridgeTab.MODEL_HUB,
                    onClick = { vm.selectTab(BridgeTab.MODEL_HUB) },
                    icon = { Icon(Icons.Rounded.Dns, contentDescription = null) },
                    label = { Text(BridgeTab.MODEL_HUB.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == BridgeTab.SHIZUKU,
                    onClick = { vm.selectTab(BridgeTab.SHIZUKU) },
                    icon = { Icon(Icons.Rounded.Security, contentDescription = null) },
                    label = { Text(serviceTabLabel) }
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (state.selectedTab) {
                BridgeTab.ADD_MODEL -> AddModelScreen(
                    state = state,
                    onPickFolder = { folderPickerLauncher.launch(null) },
                    onTargetNameChange = vm::updateTargetDirName,
                    onOverwriteChange = vm::setOverwriteExisting,
                    onBackendChange = vm::setBackendOverride,
                    onPrecisionChange = vm::setPrecisionOverride,
                    onThreadNumChange = vm::setThreadNumOverride,
                    onUseMmapChange = vm::setUseMmapOverride,
                    onResetOverrides = vm::resetConfigOverrides,
                    onInstall = vm::installSelectedModel,
                    onCancelTransfer = vm::cancelTransfer,
                    onGrantShizuku = vm::requestShizukuPermission,
                    onOpenShizuku = onOpenManager,
                    onGetShevery = onDownloadShevery,
                    onGetShizuku = onDownloadShizuku,
                    onRecheckShizuku = vm::refreshShizukuStatus,
                    onLaunchMnnChat = vm::restartAndLaunchMnnChat,
                    onViewHub = { vm.selectTab(BridgeTab.MODEL_HUB) }
                )

                BridgeTab.DOWNLOAD -> DownloadModelScreen(
                    state = state,
                    onRepoInputChange = vm::updateRepoInput,
                    onRevisionChange = vm::updateRepoRevisionInput,
                    onPreferHfMirrorChange = vm::setPreferHfMirror,
                    onAuthTokenChange = vm::updateRepoAuthToken,
                    onSubmitRepo = vm::submitRepoInput,
                    onSelectRepoSuggestion = vm::selectRepoFromSuggestion,
                    onSelectSubfolder = vm::selectRemoteSubfolder,
                    onTargetNameChange = vm::updateDownloadTargetDirName,
                    onOverwriteChange = vm::setDownloadOverwrite,
                    onBackendChange = vm::setDownloadBackendOverride,
                    onPrecisionChange = vm::setDownloadPrecisionOverride,
                    onThreadNumChange = vm::setDownloadThreadNumOverride,
                    onUseMmapChange = vm::setDownloadUseMmapOverride,
                    onResetOverrides = vm::resetDownloadConfigOverrides,
                    onDownloadAndInstall = vm::downloadAndInstallRemoteModel,
                    onCancelDownload = vm::cancelDownload,
                    onGrantPermission = vm::requestShizukuPermission,
                    onOpenManager = onOpenManager,
                    onGetShevery = onDownloadShevery,
                    onGetShizuku = onDownloadShizuku,
                    onRecheck = vm::refreshShizukuStatus,
                    onLaunchMnnChat = vm::restartAndLaunchMnnChat,
                    onViewHub = { vm.selectTab(BridgeTab.MODEL_HUB) }
                )

                BridgeTab.MODEL_HUB -> ModelHubScreen(
                    state = state,
                    onRefresh = vm::refreshHub,
                    onFixPermissions = vm::fixPermissions,
                    onDeleteModel = vm::deleteHubModel,
                    onLaunchMnnChat = vm::restartAndLaunchMnnChat,
                    onOpenShizukuTab = { vm.selectTab(BridgeTab.SHIZUKU) }
                )

                BridgeTab.SHIZUKU -> ShizukuScreen(
                    state = state,
                    onGrantPermission = vm::requestShizukuPermission,
                    onOpenShizuku = onOpenManager,
                    onDownloadShevery = onDownloadShevery,
                    onDownloadShizuku = onDownloadShizuku,
                    onRecheck = vm::refreshShizukuStatus,
                    onReconnect = vm::reconnectShizuku,
                    onClearLogs = vm::clearLogs
                )
            }
        }
    }
}
