package com.mnnbridge.app.adb

import android.content.Context
import com.mnnbridge.app.model.MnnConfigInfo
import com.mnnbridge.app.model.MnnConfigOverride
import com.mnnbridge.app.model.MnnModelValidator
import com.mnnbridge.app.model.ModelInspectionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.charset.StandardCharsets

data class DeviceInfo(
    val modelName: String = "Android Device",
    val androidVersion: String = "?",
    val abi: String = "?",
    val freeBytesTmp: Long = -1L,
    val installedMnnChatPackage: String? = null
)

data class HubModel(
    val dirName: String,
    val fullPath: String,
    val sizeBytes: Long,
    val fileCount: Int,
    val permissionsOctal: String,
    val isReadableByApp: Boolean,
    val configRawJson: String?,
    val configInfo: MnnConfigInfo?
)

data class HubSnapshot(
    val deviceInfo: DeviceInfo,
    val models: List<HubModel>
)

enum class TransferMode(val label: String) {
    FAST_LOCAL_COPY("Fast Local Copy"),
    ADB_SYNC_STREAM("ADB Sync Stream")
}

data class TransferProgress(
    val stage: String,
    val currentFile: String = "",
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val mode: TransferMode = TransferMode.ADB_SYNC_STREAM
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

data class InstallResult(
    val targetDirName: String,
    val remotePath: String,
    val fileCount: Int,
    val totalBytes: Long,
    val mode: TransferMode,
    val elapsedMs: Long
)

class MnnHubRepository(
    private val shellExecutor: AdbShellExecutor,
    private val syncClient: AdbSyncClient
) {

    suspend fun inspectDeviceAndHub(): HubSnapshot = withContext(Dispatchers.IO) {
        val deviceInfo = queryDeviceInfo()
        val models = listHubModels()
        HubSnapshot(deviceInfo = deviceInfo, models = models)
    }

    suspend fun queryDeviceInfo(): DeviceInfo = withContext(Dispatchers.IO) {
        val script = buildString {
            append("echo MODEL=$(getprop ro.product.model); ")
            append("echo ANDROID=$(getprop ro.build.version.release); ")
            append("echo ABI=$(getprop ro.product.cpu.abi); ")
            append("echo FREE_KB=$(df -k /data/local/tmp 2>/dev/null | awk 'NR==2{print \$4}'); ")
            append("for p in ")
            append(MNN_CHAT_PACKAGES.joinToString(" "))
            append("; do pm list packages \"\$p\" 2>/dev/null | grep -qx \"package:\$p\" && echo MNN_PKG=\$p && break; done")
        }
        val result = shellExecutor.exec(script)
        var model = "Android Device"
        var androidVer = "?"
        var abi = "?"
        var freeBytes = -1L
        var mnnPkg: String? = null

        result.output.lineSequence().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("MODEL=") -> model = trimmed.removePrefix("MODEL=").ifBlank { model }
                trimmed.startsWith("ANDROID=") -> androidVer = trimmed.removePrefix("ANDROID=").ifBlank { "?" }
                trimmed.startsWith("ABI=") -> abi = trimmed.removePrefix("ABI=").ifBlank { "?" }
                trimmed.startsWith("FREE_KB=") -> {
                    val kb = trimmed.removePrefix("FREE_KB=").trim().toLongOrNull()
                    if (kb != null && kb >= 0L) freeBytes = kb * 1024L
                }
                trimmed.startsWith("MNN_PKG=") -> mnnPkg = trimmed.removePrefix("MNN_PKG=").ifBlank { null }
            }
        }

        DeviceInfo(
            modelName = model,
            androidVersion = androidVer,
            abi = abi,
            freeBytesTmp = freeBytes,
            installedMnnChatPackage = mnnPkg
        )
    }

    suspend fun listHubModels(): List<HubModel> = withContext(Dispatchers.IO) {
        val rootQ = AdbShellExecutor.shellQuote(MNN_MODELS_ROOT)
        val probe = shellExecutor.exec(
            "if [ -d $rootQ ]; then for d in $rootQ/*/; do [ -d \"\$d\" ] || continue; " +
                "name=$(basename \"\$d\"); " +
                "size_kb=$(du -sk \"\$d\" 2>/dev/null | awk '{print \$1}'); " +
                "count=$(find \"\$d\" -type f 2>/dev/null | wc -l | tr -d ' '); " +
                "perm=$(stat -c '%a' \"\$d\" 2>/dev/null || ls -ld \"\$d\" | awk '{print \$1}'); " +
                "cfg_ok=0; [ -r \"\$d/config.json\" ] && cfg_ok=1; " +
                "echo \"DIR|\$name|\$size_kb|\$count|\$perm|\$cfg_ok\"; " +
                "done; fi"
        )

        val rows = mutableListOf<HubModel>()
        probe.output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith("DIR|")) return@forEach
            val parts = line.split('|')
            if (parts.size < 6) return@forEach

            val dirName = parts[1].trim()
            if (dirName.isEmpty() || dirName == "." || dirName == ".." || dirName.contains('/')) {
                return@forEach
            }
            val sizeBytes = (parts[2].trim().toLongOrNull() ?: 0L) * 1024L
            val fileCount = parts[3].trim().toIntOrNull() ?: 0
            val perm = parts[4].trim()
            val cfgReadable = parts[5].trim() == "1"
            val fullPath = "$MNN_MODELS_ROOT/$dirName"

            val configRaw = if (cfgReadable) {
                val cfgRes = shellExecutor.exec("cat ${AdbShellExecutor.shellQuote("$fullPath/config.json")}")
                if (cfgRes.isSuccess && cfgRes.output.isNotBlank()) cfgRes.output else null
            } else {
                null
            }

            val isWorldReadable = isDirectoryWorldAccessible(perm) && cfgReadable
            val parsedInfo = configRaw?.let { MnnModelValidator.parseConfig(it) }

            rows += HubModel(
                dirName = dirName,
                fullPath = fullPath,
                sizeBytes = sizeBytes,
                fileCount = fileCount,
                permissionsOctal = perm,
                isReadableByApp = isWorldReadable,
                configRawJson = configRaw,
                configInfo = parsedInfo
            )
        }

        rows.sortedBy { it.dirName.lowercase() }
    }

    suspend fun installModel(
        context: Context,
        selection: ModelInspectionResult,
        rawTargetDirName: String,
        overwrite: Boolean,
        configOverride: MnnConfigOverride?,
        onProgress: (TransferProgress) -> Unit
    ): InstallResult = withContext(Dispatchers.IO) {
        val startTimeMs = System.currentTimeMillis()
        val safeDirName = AdbShellExecutor.sanitizeModelDirName(rawTargetDirName)
        val remoteDir = "$MNN_MODELS_ROOT/$safeDirName"
        val rootQ = AdbShellExecutor.shellQuote(MNN_MODELS_ROOT)
        val remoteDirQ = AdbShellExecutor.shellQuote(remoteDir)

        onProgress(
            TransferProgress(
                stage = "Preparing MNN Chat hub directory…",
                totalBytes = selection.totalBytes,
                fileCount = selection.files.size
            )
        )

        val prepRoot = shellExecutor.exec("mkdir -p $rootQ && chmod 755 $rootQ")
        if (!prepRoot.isSuccess) {
            throw IOException("Failed to create $MNN_MODELS_ROOT: ${prepRoot.output}")
        }

        // Free space guard
        val deviceInfo = queryDeviceInfo()
        val requiredBytes = selection.totalBytes + FREE_SPACE_SAFETY_MARGIN_BYTES
        if (deviceInfo.freeBytesTmp >= 0L && deviceInfo.freeBytesTmp < requiredBytes) {
            throw IOException(
                "Not enough free space in /data/local/tmp (need ~${formatBytes(requiredBytes)}, " +
                    "have ${formatBytes(deviceInfo.freeBytesTmp)})."
            )
        }

        // Overwrite check
        val existsRes = shellExecutor.exec("[ -d $remoteDirQ ] && echo EXISTS || echo ABSENT")
        if (existsRes.output.contains("EXISTS")) {
            if (!overwrite) {
                throw IOException(
                    "Model folder \"$safeDirName\" already exists in MNN Chat Model Hub. " +
                        "Enable Overwrite or pick a different target name."
                )
            }
            val rmRes = shellExecutor.exec("rm -rf $remoteDirQ")
            if (!rmRes.isSuccess) {
                throw IOException("Failed to remove existing folder \"$safeDirName\": ${rmRes.output}")
            }
        }

        val mkdirRes = shellExecutor.exec("mkdir -p $remoteDirQ")
        if (!mkdirRes.isSuccess) {
            throw IOException("Failed to create target directory: ${mkdirRes.output}")
        }

        // Determine if fast direct on-device shell copy is usable
        val sourceRoot = selection.effectiveFilesystemPath
        val canFastCopy = if (sourceRoot != null) {
            val check = shellExecutor.exec(
                "test -r ${AdbShellExecutor.shellQuote("$sourceRoot/config.json")}"
            )
            check.isSuccess
        } else {
            false
        }

        val mode = if (canFastCopy) TransferMode.FAST_LOCAL_COPY else TransferMode.ADB_SYNC_STREAM
        val createdDirs = mutableSetOf(remoteDir)
        var cumulativeBytes = 0L
        val totalBytes = selection.totalBytes.coerceAtLeast(1L)

        selection.files.forEachIndexed { index, file ->
            val relClean = file.relativePath.trimStart('/')
            val remoteFile = "$remoteDir/$relClean"
            val parentRel = relClean.substringBeforeLast('/', "")
            if (parentRel.isNotEmpty()) {
                val parentRemote = "$remoteDir/$parentRel"
                if (createdDirs.add(parentRemote)) {
                    val mkSub = shellExecutor.exec("mkdir -p ${AdbShellExecutor.shellQuote(parentRemote)}")
                    if (!mkSub.isSuccess) {
                        throw IOException("Failed to create subfolder $parentRel: ${mkSub.output}")
                    }
                }
            }

            onProgress(
                TransferProgress(
                    stage = if (canFastCopy) "Copying locally over ADB shell…" else "Streaming over ADB Sync…",
                    currentFile = relClean,
                    fileIndex = index + 1,
                    fileCount = selection.files.size,
                    transferredBytes = cumulativeBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = computeSpeed(cumulativeBytes, startTimeMs),
                    mode = mode
                )
            )

            if (canFastCopy && sourceRoot != null) {
                val srcFile = "$sourceRoot/$relClean"
                val cpRes = shellExecutor.exec(
                    "cp -f ${AdbShellExecutor.shellQuote(srcFile)} ${AdbShellExecutor.shellQuote(remoteFile)}"
                )
                if (!cpRes.isSuccess) {
                    throw IOException("Failed copying $relClean: ${cpRes.output}")
                }
                cumulativeBytes += file.sizeBytes.coerceAtLeast(0L)
            } else {
                val uri = file.uri ?: throw IOException("Missing SAF URI for file $relClean")
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open input stream for $relClean")
                input.use { stream ->
                    var fileBase = cumulativeBytes
                    syncClient.pushStream(
                        input = stream,
                        remotePath = remoteFile,
                        onBytesSent = { sentInFile ->
                            val nowTotal = fileBase + sentInFile
                            onProgress(
                                TransferProgress(
                                    stage = "Streaming over ADB Sync…",
                                    currentFile = relClean,
                                    fileIndex = index + 1,
                                    fileCount = selection.files.size,
                                    transferredBytes = nowTotal,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = computeSpeed(nowTotal, startTimeMs),
                                    mode = mode
                                )
                            )
                        }
                    )
                }
                cumulativeBytes += file.sizeBytes.coerceAtLeast(0L)
            }
        }

        // Write tuned config.json overrides cleanly over ADB Sync bytes
        if (configOverride != null && configOverride.hasChanges() && selection.configRawJson != null) {
            onProgress(
                TransferProgress(
                    stage = "Applying runtime tuning to config.json…",
                    currentFile = "config.json",
                    fileIndex = selection.files.size,
                    fileCount = selection.files.size,
                    transferredBytes = totalBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = computeSpeed(cumulativeBytes, startTimeMs),
                    mode = mode
                )
            )
            val tunedJson = MnnModelValidator.applyConfigOverrides(selection.configRawJson, configOverride)
            syncClient.pushBytes(
                bytes = tunedJson.toByteArray(StandardCharsets.UTF_8),
                remotePath = "$remoteDir/config.json"
            )
        }

        // Critical permission hardening: prevents MNN Chat AccessDeniedException (Issue #3556)
        onProgress(
            TransferProgress(
                stage = "Hardening permissions for MNN Chat…",
                transferredBytes = totalBytes,
                totalBytes = totalBytes,
                fileCount = selection.files.size,
                fileIndex = selection.files.size,
                mode = mode
            )
        )
        val chmodRes = shellExecutor.exec("chmod 755 $rootQ && chmod -R a+rX $remoteDirQ")
        if (!chmodRes.isSuccess) {
            throw IOException("Failed to set readable permissions: ${chmodRes.output}")
        }

        val verifyRes = shellExecutor.exec("test -r ${AdbShellExecutor.shellQuote("$remoteDir/config.json")}")
        if (!verifyRes.isSuccess) {
            throw IOException("Verification failed: config.json is not readable at $remoteDir/config.json")
        }

        InstallResult(
            targetDirName = safeDirName,
            remotePath = remoteDir,
            fileCount = selection.files.size,
            totalBytes = selection.totalBytes,
            mode = mode,
            elapsedMs = System.currentTimeMillis() - startTimeMs
        )
    }

    suspend fun fixModelPermissions(dirName: String): Unit = withContext(Dispatchers.IO) {
        val safeName = AdbShellExecutor.sanitizeModelDirName(dirName)
        val rootQ = AdbShellExecutor.shellQuote(MNN_MODELS_ROOT)
        val dirQ = AdbShellExecutor.shellQuote("$MNN_MODELS_ROOT/$safeName")
        val res = shellExecutor.exec("chmod 755 $rootQ && chmod -R a+rX $dirQ")
        if (!res.isSuccess) {
            throw IOException("chmod failed for $safeName: ${res.output}")
        }
    }

    suspend fun deleteHubModel(dirName: String): Unit = withContext(Dispatchers.IO) {
        val safeName = AdbShellExecutor.sanitizeModelDirName(dirName)
        require(safeName != MNN_MODELS_ROOT && !safeName.contains('/'))
        val target = "$MNN_MODELS_ROOT/$safeName"
        val res = shellExecutor.exec("rm -rf ${AdbShellExecutor.shellQuote(target)}")
        if (!res.isSuccess) {
            throw IOException("Failed to delete $safeName: ${res.output}")
        }
    }

    suspend fun restartAndLaunchMnnChat(packageName: String): Unit = withContext(Dispatchers.IO) {
        require(packageName in MNN_CHAT_PACKAGES) { "Unsupported package: $packageName" }
        val pkgQ = AdbShellExecutor.shellQuote(packageName)
        val res = shellExecutor.exec(
            "am force-stop $pkgQ && monkey -p $pkgQ -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1"
        )
        if (!res.isSuccess) {
            throw IOException("Could not relaunch $packageName: ${res.output}")
        }
    }

    private fun computeSpeed(bytes: Long, startTimeMs: Long): Long {
        val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
        return (bytes / elapsedSec).toLong()
    }

    private fun isDirectoryWorldAccessible(perm: String): Boolean {
        // Octal check (e.g. "755"): other digit needs r(4) + x(1) = 5
        val octal = perm.trim().takeIf { it.length in 3..4 && it.all { ch -> ch in '0'..'7' } }
        if (octal != null) {
            val otherDigit = octal.last().digitToInt()
            return (otherDigit and 5) == 5
        }
        // Fallback symbolic mode (e.g. "drwxr-xr-x")
        if (perm.length >= 10) {
            return perm[7] == 'r' && perm[9] == 'x'
        }
        return false
    }

    companion object {
        const val MNN_MODELS_ROOT = "/data/local/tmp/mnn_models"
        val MNN_CHAT_PACKAGES = listOf(
            "com.alibaba.mnnllm.android.release",
            "com.alibaba.mnnllm.android"
        )
        private const val FREE_SPACE_SAFETY_MARGIN_BYTES = 64L * 1024L * 1024L

        fun formatBytes(bytes: Long): String {
            if (bytes < 0L) return "Unknown"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return "%.1f KB".format(kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return "%.1f MB".format(mb)
            return "%.2f GB".format(mb / 1024.0)
        }
    }
}
