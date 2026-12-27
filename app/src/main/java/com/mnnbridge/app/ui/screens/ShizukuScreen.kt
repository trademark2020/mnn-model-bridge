package com.mnnbridge.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mnnbridge.app.shizuku.LogLevel
import com.mnnbridge.app.shizuku.ShizukuConnectionState
import com.mnnbridge.app.ui.BridgeUiState
import com.mnnbridge.app.ui.theme.BridgeStatusColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShizukuScreen(
    state: BridgeUiState,
    onGrantPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onDownloadShevery: () -> Unit,
    onDownloadShizuku: () -> Unit,
    onRecheck: () -> Unit,
    onReconnect: () -> Unit,
    onClearLogs: () -> Unit
) {
    var logsExpanded by remember { mutableStateOf(true) }
    val backendName = state.privilegeBackend.displayName
    val hasInstalledManager = state.privilegeBackend.packageName != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            val (dotColor, title, detail) = when (val conn = state.shizukuState) {
                is ShizukuConnectionState.Connected -> {
                    val mode = when (conn.uid) {
                        0 -> "Root (uid 0)"
                        2000 -> "ADB Shell (uid 2000)"
                        else -> "uid ${conn.uid}"
                    }
                    Triple(
                        BridgeStatusColors.Success,
                        "Connected via $backendName",
                        "Running as $mode • API v${conn.shizukuVersion}"
                    )
                }
                ShizukuConnectionState.Binding -> Triple(
                    BridgeStatusColors.Warning,
                    "Connecting to $backendName…",
                    "Starting privileged shell service."
                )
                ShizukuConnectionState.PermissionRequired -> Triple(
                    BridgeStatusColors.Warning,
                    "Permission Required",
                    "$backendName is running! Tap Grant $backendName Access to authorize MNN Model Bridge."
                )
                ShizukuConnectionState.PermissionDeniedPermanently -> Triple(
                    BridgeStatusColors.Error,
                    "Access Denied",
                    "Open $backendName → Authorized applications and toggle MNN Model Bridge on."
                )
                ShizukuConnectionState.NotInstalled -> Triple(
                    BridgeStatusColors.Neutral,
                    "Shevery / Shizuku Not Detected",
                    "Install Shevery or Shizuku so MNN Model Bridge can copy models into /data/local/tmp/mnn_models/ without a PC. Using Shevery Stealth Edition? Start it first, then tap Recheck."
                )
                ShizukuConnectionState.NotRunning -> Triple(
                    BridgeStatusColors.Neutral,
                    "$backendName Not Running",
                    "Open $backendName and start the service (via Wireless debugging or root), then come back here."
                )
                is ShizukuConnectionState.Error -> Triple(
                    BridgeStatusColors.Error,
                    "Connection Issue",
                    conn.message
                )
            }

            ElevatedCard(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.shizukuState is ShizukuConnectionState.Binding) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (state.shizukuState) {
                            is ShizukuConnectionState.Connected -> {
                                OutlinedButton(onClick = onReconnect, shape = RoundedCornerShape(10.dp)) {
                                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Reconnect Service")
                                }
                                if (hasInstalledManager) {
                                    OutlinedButton(onClick = onOpenShizuku, shape = RoundedCornerShape(10.dp)) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Open $backendName")
                                    }
                                }
                            }
                            ShizukuConnectionState.PermissionRequired -> {
                                Button(onClick = onGrantPermission, shape = RoundedCornerShape(10.dp)) {
                                    Icon(Icons.Rounded.Security, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Grant $backendName Access")
                                }
                                OutlinedButton(onClick = onRecheck, shape = RoundedCornerShape(10.dp)) {
                                    Text("Recheck")
                                }
                            }
                            ShizukuConnectionState.NotInstalled -> {
                                Button(onClick = onDownloadShevery, shape = RoundedCornerShape(10.dp)) {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Get Shevery")
                                }
                                OutlinedButton(onClick = onDownloadShizuku, shape = RoundedCornerShape(10.dp)) {
                                    Text("Get Shizuku")
                                }
                                OutlinedButton(onClick = onRecheck, shape = RoundedCornerShape(10.dp)) {
                                    Text("Recheck")
                                }
                            }
                            ShizukuConnectionState.NotRunning,
                            ShizukuConnectionState.PermissionDeniedPermanently -> {
                                Button(onClick = onOpenShizuku, shape = RoundedCornerShape(10.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open $backendName")
                                }
                                OutlinedButton(onClick = onRecheck, shape = RoundedCornerShape(10.dp)) {
                                    Text("Recheck")
                                }
                            }
                            ShizukuConnectionState.Binding -> {
                                OutlinedButton(onClick = onRecheck, shape = RoundedCornerShape(10.dp)) {
                                    Text("Recheck")
                                }
                            }
                            is ShizukuConnectionState.Error -> {
                                Button(onClick = onReconnect, shape = RoundedCornerShape(10.dp)) {
                                    Text("Retry")
                                }
                                if (hasInstalledManager) {
                                    OutlinedButton(onClick = onOpenShizuku, shape = RoundedCornerShape(10.dp)) {
                                        Text("Open $backendName")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Quick Setup (3 Steps)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    ShizukuStepRow(
                        number = "1",
                        title = "Start $backendName",
                        desc = "Open Shevery (or Stealth Edition), Shizuku, or Sui and start it via Wireless debugging or root. You only need to do this once per reboot."
                    )
                    ShizukuStepRow(
                        number = "2",
                        title = "Grant Permission",
                        desc = "Return here and tap Grant $backendName Access. MNN Model Bridge connects to the privileged shell service automatically."
                    )
                    ShizukuStepRow(
                        number = "3",
                        title = "Add Your Local MNN Model",
                        desc = "Switch to Add Model, pick your exported MNN folder, and tap Add to MNN Chat Model Hub."
                    )
                }
            }
        }

        item {
            ElevatedCard(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { logsExpanded = !logsExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Activity Log (${state.logs.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.logs.isNotEmpty()) {
                            TextButton(onClick = onClearLogs) {
                                Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear")
                            }
                        }
                        Icon(
                            imageVector = if (logsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null
                        )
                    }

                    AnimatedVisibility(visible = logsExpanded) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (state.logs.isEmpty()) {
                                Text(
                                    text = "No events yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                state.logs.asReversed().take(30).forEach { entry ->
                                    val color = when (entry.level) {
                                        LogLevel.SUCCESS -> BridgeStatusColors.Success
                                        LogLevel.WARN -> BridgeStatusColors.Warning
                                        LogLevel.ERROR -> BridgeStatusColors.Error
                                        LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Text(
                                        text = "[${entry.timestamp}] ${entry.message}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = color
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ShizukuStepRow(
    number: String,
    title: String,
    desc: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.size(28.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
