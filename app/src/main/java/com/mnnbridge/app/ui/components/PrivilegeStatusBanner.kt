package com.mnnbridge.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mnnbridge.app.shizuku.MnnHubRepository
import com.mnnbridge.app.shizuku.ShizukuConnectionState
import com.mnnbridge.app.ui.BridgeUiState
import com.mnnbridge.app.ui.theme.BridgeStatusColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivilegeStatusBanner(
    state: BridgeUiState,
    onGrantPermission: () -> Unit,
    onOpenManager: () -> Unit,
    onGetShevery: () -> Unit,
    onGetShizuku: () -> Unit,
    onRecheck: () -> Unit
) {
    val backendName = state.privilegeBackend.displayName
    val (dotColor, title, subtitle) = when (val conn = state.shizukuState) {
        is ShizukuConnectionState.Connected -> Triple(
            BridgeStatusColors.Success,
            "$backendName Connected",
            buildString {
                val privilege = when (conn.uid) {
                    0 -> "Root (uid 0)"
                    2000 -> "Shell (uid 2000)"
                    else -> "uid ${conn.uid}"
                }
                append(privilege)
                if (state.deviceInfo.freeBytesTmp >= 0L) {
                    append(" • ")
                    append(MnnHubRepository.formatBytes(state.deviceInfo.freeBytesTmp))
                    append(" free")
                }
            }
        )
        ShizukuConnectionState.Binding -> Triple(
            BridgeStatusColors.Warning,
            "Starting $backendName shell service…",
            "Connecting to privileged process"
        )
        ShizukuConnectionState.PermissionRequired -> Triple(
            BridgeStatusColors.Warning,
            "$backendName Permission Needed",
            "Tap below to authorize MNN Model Bridge"
        )
        ShizukuConnectionState.PermissionDeniedPermanently -> Triple(
            BridgeStatusColors.Error,
            "$backendName Access Denied",
            "Open $backendName → Authorized apps and enable MNN Model Bridge"
        )
        ShizukuConnectionState.NotInstalled -> Triple(
            BridgeStatusColors.Neutral,
            "Shevery / Shizuku Not Detected",
            "Install Shevery or Shizuku (or start Stealth Edition, then tap Recheck)"
        )
        ShizukuConnectionState.NotRunning -> Triple(
            BridgeStatusColors.Neutral,
            "$backendName Not Running",
            "Open $backendName and start it using Wireless debugging"
        )
        is ShizukuConnectionState.Error -> Triple(
            BridgeStatusColors.Error,
            "$backendName Error",
            conn.message
        )
    }

    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.shizukuState is ShizukuConnectionState.Binding) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.shizukuState is ShizukuConnectionState.Connected &&
                    state.deviceInfo.installedMnnChatPackage != null
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "MNN Chat Ready",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            when (state.shizukuState) {
                ShizukuConnectionState.PermissionRequired -> {
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onGrantPermission,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Security, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Grant $backendName Access")
                    }
                }
                ShizukuConnectionState.NotRunning,
                ShizukuConnectionState.PermissionDeniedPermanently -> {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenManager,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Open $backendName")
                        }
                        OutlinedButton(
                            onClick = onRecheck,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Recheck")
                        }
                    }
                }
                ShizukuConnectionState.NotInstalled -> {
                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onGetShevery,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Get Shevery")
                        }
                        OutlinedButton(
                            onClick = onGetShizuku,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Get Shizuku")
                        }
                        OutlinedButton(
                            onClick = onRecheck,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Recheck")
                        }
                    }
                }
                is ShizukuConnectionState.Error -> {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onRecheck,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("Retry")
                    }
                }
                ShizukuConnectionState.Binding,
                is ShizukuConnectionState.Connected -> Unit
            }
        }
    }
}
