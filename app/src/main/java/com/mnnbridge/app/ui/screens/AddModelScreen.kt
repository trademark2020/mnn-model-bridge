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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mnnbridge.app.model.ModelInspectionResult
import com.mnnbridge.app.model.ValidationSeverity
import com.mnnbridge.app.shizuku.InstallResult
import com.mnnbridge.app.shizuku.MnnHubRepository
import com.mnnbridge.app.shizuku.ShizukuConnectionState
import com.mnnbridge.app.shizuku.TransferMode
import com.mnnbridge.app.shizuku.TransferProgress
import com.mnnbridge.app.ui.BridgeUiState
import com.mnnbridge.app.ui.theme.BridgeStatusColors
import kotlin.math.roundToInt

@Composable
fun AddModelScreen(
    state: BridgeUiState,
    onPickFolder: () -> Unit,
    onTargetNameChange: (String) -> Unit,
    onOverwriteChange: (Boolean) -> Unit,
    onBackendChange: (String?) -> Unit,
    onPrecisionChange: (String?) -> Unit,
    onThreadNumChange: (Int?) -> Unit,
    onUseMmapChange: (Boolean?) -> Unit,
    onResetOverrides: () -> Unit,
    onInstall: () -> Unit,
    onCancelTransfer: () -> Unit,
    onGrantShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onGetShevery: () -> Unit,
    onGetShizuku: () -> Unit,
    onRecheckShizuku: () -> Unit,
    onLaunchMnnChat: () -> Unit,
    onViewHub: () -> Unit
) {
    val backendName = state.privilegeBackend.displayName

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ShizukuStatusBanner(
                state = state,
                onGrantShizuku = onGrantShizuku,
                onOpenShizuku = onOpenShizuku,
                onGetShevery = onGetShevery,
                onGetShizuku = onGetShizuku,
                onRecheckShizuku = onRecheckShizuku
            )
        }

        item {
            SelectFolderCard(
                hasSelection = state.selectedModel != null,
                isInspecting = state.isInspectingFolder,
                onPickFolder = onPickFolder
            )
        }

        state.selectedModel?.let { model ->
            item {
                ModelInspectionCard(
                    model = model,
                    targetDirName = state.targetDirName,
                    overwriteExisting = state.overwriteExisting,
                    backendOverride = state.backendOverride,
                    precisionOverride = state.precisionOverride,
                    threadNumOverride = state.threadNumOverride,
                    useMmapOverride = state.useMmapOverride,
                    onTargetNameChange = onTargetNameChange,
                    onOverwriteChange = onOverwriteChange,
                    onBackendChange = onBackendChange,
                    onPrecisionChange = onPrecisionChange,
                    onThreadNumChange = onThreadNumChange,
                    onUseMmapChange = onUseMmapChange,
                    onResetOverrides = onResetOverrides
                )
            }
        }

        state.transferProgress?.let { progress ->
            item {
                TransferProgressCard(
                    progress = progress,
                    onCancel = onCancelTransfer
                )
            }
        }

        state.lastInstallResult?.let { result ->
            item {
                InstallSuccessCard(
                    result = result,
                    mnnChatInstalled = state.deviceInfo.installedMnnChatPackage != null,
                    onLaunchMnnChat = onLaunchMnnChat,
                    onViewHub = onViewHub
                )
            }
        }

        state.selectedModel?.let { model ->
            if (!state.isTransferring) {
                item {
                    val isConnected = state.shizukuState is ShizukuConnectionState.Connected
                    Button(
                        onClick = onInstall,
                        enabled = model.isValid && state.targetDirName.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isConnected) {
                                "Add to MNN Chat Model Hub"
                            } else {
                                "Connect $backendName to Install"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Destination: ${MnnHubRepository.MNN_MODELS_ROOT}/${state.targetDirName.ifBlank { model.suggestedDirName }}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShizukuStatusBanner(
    state: BridgeUiState,
    onGrantShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onGetShevery: () -> Unit,
    onGetShizuku: () -> Unit,
    onRecheckShizuku: () -> Unit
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
                        onClick = onGrantShizuku,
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
                            onClick = onOpenShizuku,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Open $backendName")
                        }
                        OutlinedButton(
                            onClick = onRecheckShizuku,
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
                            onClick = onRecheckShizuku,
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
                        onClick = onRecheckShizuku,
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

@Composable
private fun SelectFolderCard(
    hasSelection: Boolean,
    isInspecting: Boolean,
    onPickFolder: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isInspecting, onClick = onPickFolder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(50.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isInspecting) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (hasSelection) "Change Local MNN Model Folder" else "Select Local MNN Model Folder",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Pick an exported MNN directory containing config.json, llm.mnn, weights, and tokenizer files.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelInspectionCard(
    model: ModelInspectionResult,
    targetDirName: String,
    overwriteExisting: Boolean,
    backendOverride: String?,
    precisionOverride: String?,
    threadNumOverride: Int?,
    useMmapOverride: Boolean?,
    onTargetNameChange: (String) -> Unit,
    onOverwriteChange: (Boolean) -> Unit,
    onBackendChange: (String?) -> Unit,
    onPrecisionChange: (String?) -> Unit,
    onThreadNumChange: (Int?) -> Unit,
    onUseMmapChange: (Boolean?) -> Unit,
    onResetOverrides: () -> Unit
) {
    var filesExpanded by remember(model.displayName) { mutableStateOf(false) }
    var tuningExpanded by remember(model.displayName) { mutableStateOf(false) }
    val fastCopyAvailable = model.effectiveFilesystemPath != null

    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (model.isValid) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (model.isValid) BridgeStatusColors.Success else BridgeStatusColors.Error,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${model.files.size} files • ${MnnHubRepository.formatBytes(model.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = if (fastCopyAvailable) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (fastCopyAvailable) Icons.Rounded.Bolt else Icons.Rounded.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = if (fastCopyAvailable) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (fastCopyAvailable) "Fast Copy" else "Stream",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (fastCopyAvailable) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            model.configInfo?.let { info ->
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(onClick = {}, label = { Text(info.modalityLabel) })
                    info.backendType?.let { AssistChip(onClick = {}, label = { Text("backend: $it") }) }
                    info.precision?.let { AssistChip(onClick = {}, label = { Text("precision: $it") }) }
                    info.threadNum?.let { AssistChip(onClick = {}, label = { Text("threads: $it") }) }
                    info.useMmap?.let { AssistChip(onClick = {}, label = { Text("mmap: $it") }) }
                }
            }

            model.issues.forEach { issue ->
                val (bg, fg, icon) = when (issue.severity) {
                    ValidationSeverity.ERROR -> Triple(
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                        Icons.Rounded.ErrorOutline
                    )
                    ValidationSeverity.WARNING -> Triple(
                        BridgeStatusColors.Warning.copy(alpha = 0.14f),
                        Color(0xFF92400E),
                        Icons.Rounded.WarningAmber
                    )
                    ValidationSeverity.INFO -> Triple(
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        Icons.Rounded.Info
                    )
                }
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = issue.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = fg
                        )
                    }
                }
            }

            OutlinedTextField(
                value = targetDirName,
                onValueChange = onTargetNameChange,
                label = { Text("Model Hub Folder Name") },
                supportingText = { Text("Displayed as local/${targetDirName.ifBlank { model.suggestedDirName }} in MNN Chat") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Overwrite if exists",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Replace any existing model with the same folder name",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = overwriteExisting, onCheckedChange = onOverwriteChange)
            }

            HorizontalDivider()

            if (model.configInfo != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { tuningExpanded = !tuningExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Runtime Tuning (optional config.json override)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (tuningExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null
                    )
                }

                AnimatedVisibility(visible = tuningExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Backend",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(null to "Keep", "cpu" to "cpu", "opencl" to "opencl", "vulkan" to "vulkan")
                                .forEach { (value, label) ->
                                    FilterChip(
                                        selected = backendOverride == value,
                                        onClick = { onBackendChange(value) },
                                        label = { Text(label) }
                                    )
                                }
                        }

                        Text(
                            text = "Precision",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(null to "Keep", "low" to "low", "normal" to "normal", "high" to "high")
                                .forEach { (value, label) ->
                                    FilterChip(
                                        selected = precisionOverride == value,
                                        onClick = { onPrecisionChange(value) },
                                        label = { Text(label) }
                                    )
                                }
                        }

                        val displayThreads = threadNumOverride ?: model.configInfo.threadNum ?: 4
                        Text(
                            text = "Threads: ${if (threadNumOverride == null) "Keep ($displayThreads)" else displayThreads}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = displayThreads.toFloat().coerceIn(1f, 8f),
                            onValueChange = { onThreadNumChange(it.roundToInt()) },
                            valueRange = 1f..8f,
                            steps = 6
                        )

                        Text(
                            text = "Memory Mapping (use_mmap)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(null to "Keep", true to "true (Recommended)", false to "false")
                                .forEach { (value, label) ->
                                    FilterChip(
                                        selected = useMmapOverride == value,
                                        onClick = { onUseMmapChange(value) },
                                        label = { Text(label) }
                                    )
                                }
                        }

                        TextButton(onClick = onResetOverrides) {
                            Text("Reset tuning overrides")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { filesExpanded = !filesExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Storage, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Files (${model.files.size})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (filesExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null
                )
            }

            AnimatedVisibility(visible = filesExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    model.files.forEach { file ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = file.relativePath,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = MnnHubRepository.formatBytes(file.sizeBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferProgressCard(
    progress: TransferProgress,
    onCancel: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = progress.stage,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (progress.currentFile.isNotBlank()) {
                        Text(
                            text = "${progress.currentFile} (${progress.fileIndex}/${progress.fileCount})",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = if (progress.mode == TransferMode.FAST_LOCAL_COPY) "Fast" else "Stream",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (progress.totalBytes > 0L) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val speedText = if (progress.speedBytesPerSec > 0L) {
                    " • ${MnnHubRepository.formatBytes(progress.speedBytesPerSec)}/s"
                } else {
                    ""
                }
                Text(
                    text = "${MnnHubRepository.formatBytes(progress.transferredBytes)} / ${MnnHubRepository.formatBytes(progress.totalBytes)}$speedText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun InstallSuccessCard(
    result: InstallResult,
    mnnChatInstalled: Boolean,
    onLaunchMnnChat: () -> Unit,
    onViewHub: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = BridgeStatusColors.Success.copy(alpha = 0.12f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = BridgeStatusColors.Success
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Added to MNN Chat Model Hub!",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = "${result.targetDirName} • ${result.fileCount} files (${MnnHubRepository.formatBytes(result.totalBytes)}) via ${result.mode.label} in ${"%.1f".format(result.elapsedMs / 1000.0)}s",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Permissions hardened (a+rX) so MNN Chat can read weights immediately.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onLaunchMnnChat,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (mnnChatInstalled) "Restart & Open MNN Chat" else "Open MNN Chat")
                }
                OutlinedButton(
                    onClick = onViewHub,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("View Hub")
                }
            }
        }
    }
}
