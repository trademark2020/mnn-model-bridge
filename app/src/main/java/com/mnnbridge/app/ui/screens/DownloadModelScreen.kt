package com.mnnbridge.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mnnbridge.app.download.RemoteRepoInspection
import com.mnnbridge.app.download.RepoInputParser
import com.mnnbridge.app.download.RepoSearchResult
import com.mnnbridge.app.model.ValidationSeverity
import com.mnnbridge.app.shizuku.InstallResult
import com.mnnbridge.app.shizuku.MnnHubRepository
import com.mnnbridge.app.shizuku.ShizukuConnectionState
import com.mnnbridge.app.shizuku.TransferProgress
import com.mnnbridge.app.ui.BridgeUiState
import com.mnnbridge.app.ui.components.PrivilegeStatusBanner
import com.mnnbridge.app.ui.theme.BridgeStatusColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadModelScreen(
    state: BridgeUiState,
    onRepoInputChange: (String) -> Unit,
    onRevisionChange: (String) -> Unit,
    onPreferHfMirrorChange: (Boolean) -> Unit,
    onAuthTokenChange: (String) -> Unit,
    onSubmitRepo: () -> Unit,
    onSelectRepoSuggestion: (String) -> Unit,
    onSelectSubfolder: (String) -> Unit,
    onTargetNameChange: (String) -> Unit,
    onOverwriteChange: (Boolean) -> Unit,
    onBackendChange: (String?) -> Unit,
    onPrecisionChange: (String?) -> Unit,
    onThreadNumChange: (Int?) -> Unit,
    onUseMmapChange: (Boolean?) -> Unit,
    onResetOverrides: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onGrantPermission: () -> Unit,
    onOpenManager: () -> Unit,
    onGetShevery: () -> Unit,
    onGetShizuku: () -> Unit,
    onRecheck: () -> Unit,
    onLaunchMnnChat: () -> Unit,
    onViewHub: () -> Unit
) {
    val backendName = state.privilegeBackend.displayName
    val parsedPreview = remember(state.repoInput, state.repoRevisionInput, state.preferHfMirror) {
        RepoInputParser.parse(state.repoInput, state.repoRevisionInput, state.preferHfMirror)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            PrivilegeStatusBanner(
                state = state,
                onGrantPermission = onGrantPermission,
                onOpenManager = onOpenManager,
                onGetShevery = onGetShevery,
                onGetShizuku = onGetShizuku,
                onRecheck = onRecheck
            )
        }

        item {
            RepoInputCard(
                repoInput = state.repoInput,
                revisionInput = state.repoRevisionInput,
                preferHfMirror = state.preferHfMirror,
                authToken = state.repoAuthToken,
                isRepoIdOrUrl = parsedPreview != null,
                isBusy = state.isInspectingRepo || state.isSearchingRepos,
                onRepoInputChange = onRepoInputChange,
                onRevisionChange = onRevisionChange,
                onPreferHfMirrorChange = onPreferHfMirrorChange,
                onAuthTokenChange = onAuthTokenChange,
                onSubmit = onSubmitRepo,
                onPickFeatured = onSelectRepoSuggestion
            )
        }

        if (state.repoSearchResults.isNotEmpty()) {
            item {
                SearchResultsCard(
                    results = state.repoSearchResults,
                    onSelect = onSelectRepoSuggestion
                )
            }
        }

        state.repoError?.let { errorMsg ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        state.remoteRepoInspection?.let { repoInspection ->
            item {
                RemoteInspectionCard(
                    repoInspection = repoInspection,
                    targetDirName = state.downloadTargetDirName,
                    overwriteOrResume = state.downloadOverwrite,
                    backendOverride = state.downloadBackendOverride,
                    precisionOverride = state.downloadPrecisionOverride,
                    threadNumOverride = state.downloadThreadNumOverride,
                    useMmapOverride = state.downloadUseMmapOverride,
                    onSelectSubfolder = onSelectSubfolder,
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

        state.downloadProgress?.let { progress ->
            item {
                DownloadProgressCard(
                    progress = progress,
                    onCancel = onCancelDownload
                )
            }
        }

        state.lastDownloadResult?.let { result ->
            item {
                DownloadSuccessCard(
                    result = result,
                    mnnChatInstalled = state.deviceInfo.installedMnnChatPackage != null,
                    onLaunchMnnChat = onLaunchMnnChat,
                    onViewHub = onViewHub
                )
            }
        }

        state.remoteRepoInspection?.let { repoInspection ->
            if (!state.isDownloading) {
                item {
                    val isConnected = state.shizukuState is ShizukuConnectionState.Connected
                    val model = repoInspection.modelInspection
                    val targetPreview = state.downloadTargetDirName.ifBlank { model.suggestedDirName }
                    Button(
                        onClick = onDownloadAndInstall,
                        enabled = model.isValid &&
                            repoInspection.filesToDownload.isNotEmpty() &&
                            state.downloadTargetDirName.isNotBlank() &&
                            !state.isTransferring,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isConnected) {
                                "Download & Add to MNN Chat Hub"
                            } else {
                                "Connect $backendName to Download"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Destination: ${MnnHubRepository.MNN_MODELS_ROOT}/$targetPreview",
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
private fun RepoInputCard(
    repoInput: String,
    revisionInput: String,
    preferHfMirror: Boolean,
    authToken: String,
    isRepoIdOrUrl: Boolean,
    isBusy: Boolean,
    onRepoInputChange: (String) -> Unit,
    onRevisionChange: (String) -> Unit,
    onPreferHfMirrorChange: (Boolean) -> Unit,
    onAuthTokenChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onPickFeatured: (String) -> Unit
) {
    var optionsExpanded by remember { mutableStateOf(false) }

    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Download from Repository",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Enter a Hugging Face or ModelScope repo ID, URL, or search keyword. Files stream directly into MNN Chat's hub with resume support.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = repoInput,
                onValueChange = onRepoInputChange,
                label = { Text("Repo ID, URL, or search") },
                placeholder = { Text("e.g. taobao-mnn/Qwen2.5-0.5B-Instruct-MNN") },
                singleLine = true,
                trailingIcon = {
                    if (repoInput.isNotEmpty()) {
                        IconButton(onClick = { onRepoInputChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = onSubmit,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(if (isRepoIdOrUrl) "Inspecting…" else "Searching…")
                } else {
                    Icon(
                        imageVector = if (isRepoIdOrUrl) Icons.Rounded.CloudDownload else Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(if (isRepoIdOrUrl) "Inspect Repo" else "Search MNN Repos")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { optionsExpanded = !optionsExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Options (branch, mirror, token)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (optionsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null
                )
            }

            AnimatedVisibility(visible = optionsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = revisionInput,
                        onValueChange = onRevisionChange,
                        label = { Text("Branch / Revision (optional)") },
                        placeholder = { Text("main or master") },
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
                                text = "Use hf-mirror.com",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Route Hugging Face lookups & downloads via mirror",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = preferHfMirror, onCheckedChange = onPreferHfMirrorChange)
                    }
                    OutlinedTextField(
                        value = authToken,
                        onValueChange = onAuthTokenChange,
                        label = { Text("Auth Token (optional, private/gated repos)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        supportingText = { Text("Sent only to the repo host, never to CDN redirects or stored.") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider()
            Text(
                text = "Featured MNN Repos",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RepoInputParser.FEATURED_MNN_REPOS.forEach { repoId ->
                    val shortLabel = repoId.substringAfter('/')
                    AssistChip(
                        onClick = { onPickFeatured(repoId) },
                        label = { Text(shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultsCard(
    results: List<RepoSearchResult>,
    onSelect: (String) -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Matching MNN Repositories (${results.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            results.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item.repoId) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.repoId,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${item.downloads} downloads • ${item.likes} likes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { onSelect(item.repoId) }) {
                        Text("Inspect")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteInspectionCard(
    repoInspection: RemoteRepoInspection,
    targetDirName: String,
    overwriteOrResume: Boolean,
    backendOverride: String?,
    precisionOverride: String?,
    threadNumOverride: Int?,
    useMmapOverride: Boolean?,
    onSelectSubfolder: (String) -> Unit,
    onTargetNameChange: (String) -> Unit,
    onOverwriteChange: (Boolean) -> Unit,
    onBackendChange: (String?) -> Unit,
    onPrecisionChange: (String?) -> Unit,
    onThreadNumChange: (Int?) -> Unit,
    onUseMmapChange: (Boolean?) -> Unit,
    onResetOverrides: () -> Unit
) {
    val model = repoInspection.modelInspection
    var filesExpanded by remember(repoInspection.spec.sourceKey, repoInspection.selectedSubfolder) {
        mutableStateOf(false)
    }
    var tuningExpanded by remember(repoInspection.spec.sourceKey, repoInspection.selectedSubfolder) {
        mutableStateOf(false)
    }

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
                        text = repoInspection.spec.repoId,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "rev ${repoInspection.spec.revision} • ${repoInspection.filesToDownload.size} files • ${MnnHubRepository.formatBytes(model.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = repoInspection.spec.host.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (repoInspection.availableSubfolders.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Choose Model Variant Subfolder",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repoInspection.availableSubfolders.forEach { folder ->
                            FilterChip(
                                selected = repoInspection.selectedSubfolder == folder,
                                onClick = { onSelectSubfolder(folder) },
                                label = { Text(folder) }
                            )
                        }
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
                        text = "Overwrite / Resume if exists",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Resume same repo downloads automatically, or replace a different model with the same name",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = overwriteOrResume, onCheckedChange = onOverwriteChange)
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
                    text = "Files to Download (${repoInspection.filesToDownload.size})",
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
                    repoInspection.filesToDownload.forEach { file ->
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
private fun DownloadProgressCard(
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
                    text = "Direct",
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
private fun DownloadSuccessCard(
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
