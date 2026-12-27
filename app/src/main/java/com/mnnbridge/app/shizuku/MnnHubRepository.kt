package com.mnnbridge.app.shizuku

import android.content.Context
import android.os.ParcelFileDescriptor
import com.mnnbridge.app.download.RemoteRepoClient
import com.mnnbridge.app.download.RemoteRepoInspection
import com.mnnbridge.app.download.RepoInputParser
import com.mnnbridge.app.model.MnnConfigInfo
import com.mnnbridge.app.model.MnnConfigOverride
import com.mnnbridge.app.model.MnnModelValidator
import com.mnnbridge.app.model.ModelInspectionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    SHIZUKU_FD_STREAM("FD Stream"),
    DIRECT_DOWNLOAD("Direct Download")
}

data class TransferProgress(
    val stage: String,
    val currentFile: String = "",
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val mode: TransferMode = TransferMode.SHIZUKU_FD_STREAM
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
    private val coordinator: ShizukuSessionCoordinator
) {

    private fun exec(command: String): ShellResult {
        val raw = coordinator.getServiceOrThrow().execShell(command)
        return ShellUtils.parseExecResult(raw)
    }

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
        val result = exec(script)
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
        val rootQ = ShellUtils.shellQuote(MNN_MODELS_ROOT)
        val probe = exec(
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
                val cfgRes = exec("cat ${ShellUtils.shellQuote("$fullPath/config.json")}")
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
        val service = coordinator.getServiceOrThrow()
        val startTimeMs = System.currentTimeMillis()
        val safeDirName = ShellUtils.sanitizeModelDirName(rawTargetDirName)
        val remoteDir = "$MNN_MODELS_ROOT/$safeDirName"
        val rootQ = ShellUtils.shellQuote(MNN_MODELS_ROOT)
        val remoteDirQ = ShellUtils.shellQuote(remoteDir)

        onProgress(
            TransferProgress(
                stage = "Preparing MNN Chat hub directory…",
                totalBytes = selection.totalBytes,
                fileCount = selection.files.size
            )
        )

        val prepRoot = exec("mkdir -p $rootQ && chmod 755 $rootQ")
        if (!prepRoot.isSuccess) {
            throw IOException("Failed to create $MNN_MODELS_ROOT: ${prepRoot.output}")
        }

        val deviceInfo = queryDeviceInfo()
        val requiredBytes = selection.totalBytes + FREE_SPACE_SAFETY_MARGIN_BYTES
        if (deviceInfo.freeBytesTmp >= 0L && deviceInfo.freeBytesTmp < requiredBytes) {
            throw IOException(
                "Not enough free space in /data/local/tmp (need ~${formatBytes(requiredBytes)}, " +
                    "have ${formatBytes(deviceInfo.freeBytesTmp)})."
            )
        }

        val existsRes = exec("[ -d $remoteDirQ ] && echo EXISTS || echo ABSENT")
        if (existsRes.output.contains("EXISTS")) {
            if (!overwrite) {
                throw IOException(
                    "Model folder \"$safeDirName\" already exists in MNN Chat Model Hub. " +
                        "Enable Overwrite or pick a different target name."
                )
            }
            val rmRes = exec("rm -rf $remoteDirQ")
            if (!rmRes.isSuccess) {
                throw IOException("Failed to remove existing folder \"$safeDirName\": ${rmRes.output}")
            }
        }

        val mkdirRes = exec("mkdir -p $remoteDirQ")
        if (!mkdirRes.isSuccess) {
            throw IOException("Failed to create target directory: ${mkdirRes.output}")
        }

        val sourceRoot = selection.effectiveFilesystemPath
        val canFastCopy = if (sourceRoot != null) {
            exec("test -r ${ShellUtils.shellQuote("$sourceRoot/config.json")}").isSuccess
        } else {
            false
        }

        val backendName = coordinator.backend.value.displayName
        val mode = if (canFastCopy) TransferMode.FAST_LOCAL_COPY else TransferMode.SHIZUKU_FD_STREAM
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
                    val mkSub = exec("mkdir -p ${ShellUtils.shellQuote(parentRemote)}")
                    if (!mkSub.isSuccess) {
                        throw IOException("Failed to create subfolder $parentRel: ${mkSub.output}")
                    }
                }
            }

            val fileBase = cumulativeBytes
            val progressCallback = object : ITransferCallback.Stub() {
                override fun onBytesWritten(bytesWritten: Long) {
                    val nowTotal = fileBase + bytesWritten
                    onProgress(
                        TransferProgress(
                            stage = if (canFastCopy) "Copying locally via $backendName…" else "Streaming via $backendName…",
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
            }

            onProgress(
                TransferProgress(
                    stage = if (canFastCopy) "Copying locally via $backendName…" else "Streaming via $backendName…",
                    currentFile = relClean,
                    fileIndex = index + 1,
                    fileCount = selection.files.size,
                    transferredBytes = cumulativeBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = computeSpeed(cumulativeBytes, startTimeMs),
                    mode = mode
                )
            )

            val errorMsg = if (canFastCopy && sourceRoot != null) {
                service.copyLocalFile("$sourceRoot/$relClean", remoteFile, progressCallback)
            } else {
                val uri = file.uri ?: throw IOException("Missing SAF URI for file $relClean")
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IOException("Could not open file descriptor for $relClean")
                pfd.use { descriptor ->
                    service.writeFromFd(remoteFile, descriptor, progressCallback)
                }
            }

            if (errorMsg != null) {
                throw IOException("Failed transferring $relClean: $errorMsg")
            }
            cumulativeBytes += file.sizeBytes.coerceAtLeast(0L)
        }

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
            val writeErr = service.writeBytes(
                "$remoteDir/config.json",
                tunedJson.toByteArray(StandardCharsets.UTF_8)
            )
            if (writeErr != null) {
                throw IOException("Failed writing tuned config.json: $writeErr")
            }
        }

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
        val chmodRes = exec("chmod 755 $rootQ && chmod -R a+rX $remoteDirQ")
        if (!chmodRes.isSuccess) {
            throw IOException("Failed to set readable permissions: ${chmodRes.output}")
        }

        val verifyRes = exec("test -r ${ShellUtils.shellQuote("$remoteDir/config.json")}")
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

    suspend fun downloadAndInstallModel(
        repoInspection: RemoteRepoInspection,
        rawTargetDirName: String,
        overwrite: Boolean,
        configOverride: MnnConfigOverride?,
        authToken: String?,
        onProgress: (TransferProgress) -> Unit
    ): InstallResult = withContext(Dispatchers.IO) {
        val service = coordinator.getServiceOrThrow()
        val startTimeMs = System.currentTimeMillis()
        val safeDirName = ShellUtils.sanitizeModelDirName(rawTargetDirName)
        val remoteDir = "$MNN_MODELS_ROOT/$safeDirName"
        val rootQ = ShellUtils.shellQuote(MNN_MODELS_ROOT)
        val remoteDirQ = ShellUtils.shellQuote(remoteDir)
        val markerPath = "$remoteDir/$SOURCE_MARKER_FILE"
        val markerQ = ShellUtils.shellQuote(markerPath)
        val sourceMarker = "${repoInspection.spec.sourceKey}|${repoInspection.selectedSubfolder.orEmpty()}"
        val files = repoInspection.filesToDownload
        val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }.coerceAtLeast(1L)

        onProgress(
            TransferProgress(
                stage = "Preparing MNN Chat hub directory…",
                totalBytes = totalBytes,
                fileCount = files.size,
                mode = TransferMode.DIRECT_DOWNLOAD
            )
        )

        val prepRoot = exec("mkdir -p $rootQ && chmod 755 $rootQ")
        if (!prepRoot.isSuccess) {
            throw IOException("Failed to create $MNN_MODELS_ROOT: ${prepRoot.output}")
        }

        val existsRes = exec("[ -d $remoteDirQ ] && echo EXISTS || echo ABSENT")
        var resuming = false
        if (existsRes.output.contains("EXISTS")) {
            val markerRes = exec("[ -f $markerQ ] && cat $markerQ || echo ''")
            val existingMarker = markerRes.output.trim()
            if (existingMarker == sourceMarker) {
                resuming = true
            } else {
                val hasConfigRes = exec("[ -f ${ShellUtils.shellQuote("$remoteDir/config.json")} ] && echo YES || echo NO")
                if (!overwrite && hasConfigRes.output.contains("YES")) {
                    throw IOException(
                        "Model folder \"$safeDirName\" already exists in MNN Chat Model Hub. " +
                            "Enable Overwrite / Resume or pick a different target name."
                    )
                }
                val rmRes = exec("rm -rf $remoteDirQ")
                if (!rmRes.isSuccess) {
                    throw IOException("Failed to remove existing folder \"$safeDirName\": ${rmRes.output}")
                }
            }
        }

        val mkdirRes = exec("mkdir -p $remoteDirQ")
        if (!mkdirRes.isSuccess) {
            throw IOException("Failed to create target directory: ${mkdirRes.output}")
        }

        val markerErr = service.writeBytes(markerPath, sourceMarker.toByteArray(StandardCharsets.UTF_8))
        if (markerErr != null) {
            throw IOException("Failed to write download state marker: $markerErr")
        }

        // Subtract already-present files/.part bytes when resuming so free-space checks stay accurate.
        val existingBytes = if (resuming) {
            files.sumOf { file ->
                if (!RepoInputParser.isSafeRelativePath(file.relativePath)) return@sumOf 0L
                val finalSize = remoteFileSizeOrMinusOne("$remoteDir/${file.relativePath}")
                if (finalSize > 0L) {
                    finalSize
                } else {
                    remoteFileSizeOrMinusOne("$remoteDir/${file.relativePath}.part").coerceAtLeast(0L)
                }
            }
        } else {
            0L
        }

        val deviceInfo = queryDeviceInfo()
        val remainingBytes = (files.sumOf { it.sizeBytes.coerceAtLeast(0L) } - existingBytes).coerceAtLeast(0L)
        val requiredBytes = remainingBytes + FREE_SPACE_SAFETY_MARGIN_BYTES
        if (deviceInfo.freeBytesTmp >= 0L && deviceInfo.freeBytesTmp < requiredBytes) {
            throw IOException(
                "Not enough free space in /data/local/tmp (need ~${formatBytes(requiredBytes)}, " +
                    "have ${formatBytes(deviceInfo.freeBytesTmp)})."
            )
        }

        val createdDirs = mutableSetOf(remoteDir)
        var cumulativeBytes = 0L
        var bytesTransferredThisRun = 0L

        files.forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val relClean = file.relativePath.trimStart('/')
            if (!RepoInputParser.isSafeRelativePath(relClean)) {
                throw IOException("Unsafe file path rejected: $relClean")
            }

            val finalPath = "$remoteDir/$relClean"
            val partPath = "$finalPath.part"
            val finalQ = ShellUtils.shellQuote(finalPath)
            val partQ = ShellUtils.shellQuote(partPath)

            val parentRel = relClean.substringBeforeLast('/', "")
            if (parentRel.isNotEmpty()) {
                val parentRemote = "$remoteDir/$parentRel"
                if (createdDirs.add(parentRemote)) {
                    val mkSub = exec("mkdir -p ${ShellUtils.shellQuote(parentRemote)}")
                    if (!mkSub.isSuccess) {
                        throw IOException("Failed to create subfolder $parentRel: ${mkSub.output}")
                    }
                }
            }

            val existingFinalSize = remoteFileSizeOrMinusOne(finalPath)
            if (file.sizeBytes > 0L && existingFinalSize == file.sizeBytes) {
                cumulativeBytes += existingFinalSize
                onProgress(
                    TransferProgress(
                        stage = "Skipping already downloaded file…",
                        currentFile = relClean,
                        fileIndex = index + 1,
                        fileCount = files.size,
                        transferredBytes = cumulativeBytes,
                        totalBytes = totalBytes.coerceAtLeast(cumulativeBytes),
                        speedBytesPerSec = computeSpeed(bytesTransferredThisRun, startTimeMs),
                        mode = TransferMode.DIRECT_DOWNLOAD
                    )
                )
                return@forEachIndexed
            }

            val existingPartSize = remoteFileSizeOrMinusOne(partPath)
            if (file.sizeBytes > 0L && existingPartSize == file.sizeBytes) {
                val mvRes = exec("mv -f $partQ $finalQ")
                if (!mvRes.isSuccess) {
                    throw IOException("Failed finalizing $relClean: ${mvRes.output}")
                }
                cumulativeBytes += existingPartSize
                return@forEachIndexed
            }

            var lastError: IOException? = null
            var fileSuccess = false

            for (attempt in 1..MAX_DOWNLOAD_ATTEMPTS) {
                coroutineContext.ensureActive()
                val currentPartSize = remoteFileSizeOrMinusOne(partPath).coerceAtLeast(0L)
                val resumeOffset = if (file.sizeBytes <= 0L || currentPartSize < file.sizeBytes) {
                    currentPartSize
                } else {
                    exec("rm -f $partQ")
                    0L
                }

                try {
                    val conn = RemoteRepoClient.openConnectionFollowingRedirects(
                        urlString = file.downloadUrl,
                        originHost = repoInspection.spec.host.baseUrlHost,
                        authToken = authToken,
                        rangeStartByte = resumeOffset.takeIf { it > 0L }
                    )

                    val code = conn.responseCode
                    if (code == 416) {
                        conn.disconnect()
                        exec("rm -f $partQ")
                        if (attempt == MAX_DOWNLOAD_ATTEMPTS) {
                            throw IOException("Server rejected range resume (HTTP 416) for $relClean.")
                        }
                        continue
                    }
                    if (code != 200 && code != 206) {
                        conn.disconnect()
                        throw IOException("Download failed for $relClean (HTTP $code).")
                    }

                    val appendMode = (code == 206 && resumeOffset > 0L)
                    val startOffset = if (appendMode) resumeOffset else 0L
                    var writtenThisFile = startOffset
                    val stageText = if (appendMode) {
                        "Resuming download into MNN Chat Hub…"
                    } else {
                        "Downloading into MNN Chat Hub…"
                    }

                    onProgress(
                        TransferProgress(
                            stage = stageText,
                            currentFile = relClean,
                            fileIndex = index + 1,
                            fileCount = files.size,
                            transferredBytes = cumulativeBytes + writtenThisFile,
                            totalBytes = totalBytes.coerceAtLeast(cumulativeBytes + writtenThisFile),
                            speedBytesPerSec = computeSpeed(bytesTransferredThisRun, startTimeMs),
                            mode = TransferMode.DIRECT_DOWNLOAD
                        )
                    )

                    val fileBase = cumulativeBytes
                    var writtenThisAttempt = 0L

                    coroutineScope {
                        val pipe = ParcelFileDescriptor.createPipe()
                        val readFd = pipe[0]
                        val writeFd = pipe[1]
                        val readerDeferred = async(Dispatchers.IO) {
                            try {
                                if (appendMode) {
                                    service.appendFromFd(partPath, readFd, null)
                                } else {
                                    service.writeFromFd(partPath, readFd, null)
                                }
                            } finally {
                                runCatching { readFd.close() }
                            }
                        }

                        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
                            if (cause != null) {
                                runCatching { conn.disconnect() }
                            }
                        }

                        var streamError: Throwable? = null
                        try {
                            val buf = ByteArray(DOWNLOAD_BUFFER_BYTES)
                            var lastCallbackMs = 0L
                            ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { output ->
                                conn.inputStream.use { input ->
                                    while (true) {
                                        ensureActive()
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        output.write(buf, 0, read)
                                        writtenThisFile += read
                                        writtenThisAttempt += read
                                        val now = System.currentTimeMillis()
                                        if (now - lastCallbackMs >= PROGRESS_INTERVAL_MS) {
                                            lastCallbackMs = now
                                            val nowTotal = fileBase + writtenThisFile
                                            onProgress(
                                                TransferProgress(
                                                    stage = stageText,
                                                    currentFile = relClean,
                                                    fileIndex = index + 1,
                                                    fileCount = files.size,
                                                    transferredBytes = nowTotal,
                                                    totalBytes = totalBytes.coerceAtLeast(nowTotal),
                                                    speedBytesPerSec = computeSpeed(
                                                        bytesTransferredThisRun + writtenThisAttempt,
                                                        startTimeMs
                                                    ),
                                                    mode = TransferMode.DIRECT_DOWNLOAD
                                                )
                                            )
                                        }
                                    }
                                    output.flush()
                                }
                            }
                        } catch (t: Throwable) {
                            streamError = t
                        } finally {
                            cancelHandle?.dispose()
                            runCatching { writeFd.close() }
                            runCatching { conn.disconnect() }
                        }

                        val remoteErr = readerDeferred.await()
                        if (streamError is CancellationException) {
                            throw streamError
                        }
                        if (remoteErr != null) {
                            throw IOException("Failed writing $relClean: $remoteErr", streamError)
                        }
                        if (streamError != null) {
                            throw streamError
                        }
                    }

                    bytesTransferredThisRun += writtenThisAttempt
                    if (file.sizeBytes > 0L && writtenThisFile != file.sizeBytes) {
                        throw IOException(
                            "Incomplete download for $relClean (${formatBytes(writtenThisFile)} / ${formatBytes(file.sizeBytes)})."
                        )
                    }

                    val mvRes = exec("mv -f $partQ $finalQ")
                    if (!mvRes.isSuccess) {
                        throw IOException("Failed finalizing $relClean: ${mvRes.output}")
                    }
                    cumulativeBytes += writtenThisFile
                    fileSuccess = true
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: IOException) {
                    lastError = e
                    if (attempt < MAX_DOWNLOAD_ATTEMPTS) {
                        onProgress(
                            TransferProgress(
                                stage = "Retrying $relClean ($attempt/$MAX_DOWNLOAD_ATTEMPTS)…",
                                currentFile = relClean,
                                fileIndex = index + 1,
                                fileCount = files.size,
                                transferredBytes = cumulativeBytes,
                                totalBytes = totalBytes.coerceAtLeast(cumulativeBytes),
                                speedBytesPerSec = computeSpeed(bytesTransferredThisRun, startTimeMs),
                                mode = TransferMode.DIRECT_DOWNLOAD
                            )
                        )
                        delay(1_200L * attempt)
                    }
                }
            }

            if (!fileSuccess) {
                throw lastError ?: IOException("Failed downloading $relClean.")
            }
        }

        if (configOverride != null && configOverride.hasChanges() && repoInspection.modelInspection.configRawJson != null) {
            onProgress(
                TransferProgress(
                    stage = "Applying runtime tuning to config.json…",
                    currentFile = "config.json",
                    fileIndex = files.size,
                    fileCount = files.size,
                    transferredBytes = cumulativeBytes,
                    totalBytes = totalBytes.coerceAtLeast(cumulativeBytes),
                    speedBytesPerSec = computeSpeed(bytesTransferredThisRun, startTimeMs),
                    mode = TransferMode.DIRECT_DOWNLOAD
                )
            )
            val tunedJson = MnnModelValidator.applyConfigOverrides(
                repoInspection.modelInspection.configRawJson,
                configOverride
            )
            val writeErr = service.writeBytes(
                "$remoteDir/config.json",
                tunedJson.toByteArray(StandardCharsets.UTF_8)
            )
            if (writeErr != null) {
                throw IOException("Failed writing tuned config.json: $writeErr")
            }
        }

        exec("rm -f $markerQ")

        onProgress(
            TransferProgress(
                stage = "Hardening permissions for MNN Chat…",
                transferredBytes = cumulativeBytes,
                totalBytes = totalBytes.coerceAtLeast(cumulativeBytes),
                fileCount = files.size,
                fileIndex = files.size,
                mode = TransferMode.DIRECT_DOWNLOAD
            )
        )
        val chmodRes = exec("chmod 755 $rootQ && chmod -R a+rX $remoteDirQ")
        if (!chmodRes.isSuccess) {
            throw IOException("Failed to set readable permissions: ${chmodRes.output}")
        }

        val verifyRes = exec("test -r ${ShellUtils.shellQuote("$remoteDir/config.json")}")
        if (!verifyRes.isSuccess) {
            throw IOException("Verification failed: config.json is not readable at $remoteDir/config.json")
        }

        InstallResult(
            targetDirName = safeDirName,
            remotePath = remoteDir,
            fileCount = files.size,
            totalBytes = cumulativeBytes,
            mode = TransferMode.DIRECT_DOWNLOAD,
            elapsedMs = System.currentTimeMillis() - startTimeMs
        )
    }

    private fun remoteFileSizeOrMinusOne(path: String): Long {
        val q = ShellUtils.shellQuote(path)
        val res = exec("if [ -f $q ]; then stat -c '%s' $q 2>/dev/null || wc -c < $q | tr -d ' '; else echo -1; fi")
        return res.output.trim().lineSequence().lastOrNull()?.trim()?.toLongOrNull() ?: -1L
    }

    suspend fun fixModelPermissions(dirName: String): Unit = withContext(Dispatchers.IO) {
        val safeName = ShellUtils.sanitizeModelDirName(dirName)
        val rootQ = ShellUtils.shellQuote(MNN_MODELS_ROOT)
        val dirQ = ShellUtils.shellQuote("$MNN_MODELS_ROOT/$safeName")
        val res = exec("chmod 755 $rootQ && chmod -R a+rX $dirQ")
        if (!res.isSuccess) {
            throw IOException("chmod failed for $safeName: ${res.output}")
        }
    }

    suspend fun deleteHubModel(dirName: String): Unit = withContext(Dispatchers.IO) {
        val safeName = ShellUtils.sanitizeModelDirName(dirName)
        require(safeName != MNN_MODELS_ROOT && !safeName.contains('/'))
        val target = "$MNN_MODELS_ROOT/$safeName"
        val res = exec("rm -rf ${ShellUtils.shellQuote(target)}")
        if (!res.isSuccess) {
            throw IOException("Failed to delete $safeName: ${res.output}")
        }
    }

    suspend fun restartAndLaunchMnnChat(packageName: String): Unit = withContext(Dispatchers.IO) {
        require(packageName in MNN_CHAT_PACKAGES) { "Unsupported package: $packageName" }
        val pkgQ = ShellUtils.shellQuote(packageName)
        val res = exec(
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
        val octal = perm.trim().takeIf { it.length in 3..4 && it.all { ch -> ch in '0'..'7' } }
        if (octal != null) {
            val otherDigit = octal.last().digitToInt()
            return (otherDigit and 5) == 5
        }
        if (perm.length >= 10) {
            return perm[7] == 'r' && perm[9] == 'x'
        }
        return false
    }

    companion object {
        const val MNN_MODELS_ROOT = "/data/local/tmp/mnn_models"
        const val SOURCE_MARKER_FILE = ".mnnbridge_source"
        val MNN_CHAT_PACKAGES = listOf(
            "com.alibaba.mnnllm.android.release",
            "com.alibaba.mnnllm.android"
        )
        private const val FREE_SPACE_SAFETY_MARGIN_BYTES = 64L * 1024L * 1024L
        private const val DOWNLOAD_BUFFER_BYTES = 128 * 1024
        private const val PROGRESS_INTERVAL_MS = 150L
        private const val MAX_DOWNLOAD_ATTEMPTS = 3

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
