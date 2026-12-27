package com.mnnbridge.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Wifi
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mnnbridge.app.service.WirelessPairingService
import com.mnnbridge.app.ui.screens.AddModelScreen
import com.mnnbridge.app.ui.screens.ModelHubScreen
import com.mnnbridge.app.ui.screens.WirelessAdbScreen
import com.mnnbridge.app.ui.theme.MnnModelBridgeTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MnnModelBridgeTheme {
                MnnModelBridgeApp(
                    onOpenDeveloperOptions = ::openDeveloperOptions,
                    onStartPairingService = ::startPairingService,
                    onStopPairingService = ::stopPairingService,
                    onOpenNotificationSettings = ::openNotificationSettings
                )
            }
        }
    }

    private fun openDeveloperOptions() {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { startActivity(devIntent) }.isSuccess
        if (!launched) {
            runCatching {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { startActivity(intent) }.isSuccess
        if (!launched) {
            openDeveloperOptions()
        }
    }

    private fun startPairingService() {
        val intent = Intent(this, WirelessPairingService::class.java).apply {
            action = WirelessPairingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopPairingService() {
        val intent = Intent(this, WirelessPairingService::class.java).apply {
            action = WirelessPairingService.ACTION_STOP
        }
        startService(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MnnModelBridgeApp(
    onOpenDeveloperOptions: () -> Unit,
    onStartPairingService: () -> Unit,
    onStopPairingService: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    vm: MainViewModel = viewModel()
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.inspectSelectedFolder(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartPairingService()
            vm.showMessage("Pairing notification active. Pull down the shade while in Wireless Debugging.")
        } else {
            vm.showMessage("Enable notifications for MNN Model Bridge to enter your pairing code.")
            onOpenNotificationSettings()
        }
    }

    LaunchedEffect(vm) {
        vm.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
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
                    selected = state.selectedTab == BridgeTab.MODEL_HUB,
                    onClick = { vm.selectTab(BridgeTab.MODEL_HUB) },
                    icon = { Icon(Icons.Rounded.Dns, contentDescription = null) },
                    label = { Text(BridgeTab.MODEL_HUB.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == BridgeTab.WIRELESS_ADB,
                    onClick = { vm.selectTab(BridgeTab.WIRELESS_ADB) },
                    icon = { Icon(Icons.Rounded.Wifi, contentDescription = null) },
                    label = { Text(BridgeTab.WIRELESS_ADB.label) }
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
                    onAutoConnect = vm::autoConnect,
                    onOpenWirelessSetup = { vm.selectTab(BridgeTab.WIRELESS_ADB) },
                    onLaunchMnnChat = vm::restartAndLaunchMnnChat,
                    onViewHub = { vm.selectTab(BridgeTab.MODEL_HUB) }
                )

                BridgeTab.MODEL_HUB -> ModelHubScreen(
                    state = state,
                    onRefresh = vm::refreshHub,
                    onFixPermissions = vm::fixPermissions,
                    onDeleteModel = vm::deleteHubModel,
                    onLaunchMnnChat = vm::restartAndLaunchMnnChat,
                    onOpenWirelessSetup = { vm.selectTab(BridgeTab.WIRELESS_ADB) }
                )

                BridgeTab.WIRELESS_ADB -> WirelessAdbScreen(
                    state = state,
                    onOpenDeveloperOptions = onOpenDeveloperOptions,
                    onStartPairingNotification = {
                        val runtimeDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        if (runtimeDenied) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                            vm.showMessage("Notifications are disabled. Enable them for MNN Model Bridge.")
                            onOpenNotificationSettings()
                        } else {
                            onStartPairingService()
                            vm.showMessage("Pairing notification active. Pull down the shade while in Wireless Debugging.")
                        }
                    },
                    onStopPairingNotification = {
                        onStopPairingService()
                        vm.showMessage("Pairing notification stopped.")
                    },
                    onAutoConnect = vm::autoConnect,
                    onManualHostChange = vm::updateManualHost,
                    onManualConnectPortChange = vm::updateManualConnectPort,
                    onManualPair = vm::manualPair,
                    onManualConnect = vm::manualConnect,
                    onDisconnect = vm::disconnect,
                    onRestartScan = vm::restartMdnsScan,
                    onResetKeyIdentity = vm::resetKeyIdentity,
                    onClearLogs = vm::clearLogs
                )
            }
        }
    }
}
