package com.mnnbridge.app.download

import com.mnnbridge.app.model.MnnModelValidator
import com.mnnbridge.app.model.ModelFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class RemoteRepoClient {

    suspend fun searchModels(
        query: String,
        preferHfMirror: Boolean = false,
        authToken: String? = null
    ): List<RepoSearchResult> = withContext(Dispatchers.IO) {
        val host = if (preferHfMirror) RepoHost.HF_MIRROR else RepoHost.HUGGING_FACE
        val trimmed = query.trim()

        val officialUrl = buildString {
            append("${host.baseUrl}/api/models?author=taobao-mnn")
            if (trimmed.isNotEmpty()) {
                append("&search=")
                append(RepoInputParser.encodeSegment(trimmed))
            }
            append("&sort=downloads&direction=-1&limit=10")
        }

        val results = LinkedHashMap<String, RepoSearchResult>()
        val officialJson = fetchText(officialUrl, host.baseUrlHost, authToken)
        parseSearchResultsJson(officialJson).forEach { item ->
            results[item.repoId] = item
        }

        if (trimmed.isNotEmpty() && results.size < 4) {
            val broadQuery = if (trimmed.contains("mnn", ignoreCase = true)) trimmed else "$trimmed MNN"
            val broadUrl = "${host.baseUrl}/api/models?search=${RepoInputParser.encodeSegment(broadQuery)}&sort=downloads&direction=-1&limit=10"
            runCatching {
                fetchText(broadUrl, host.baseUrlHost, authToken)
            }.onSuccess { broadJson ->
                parseSearchResultsJson(broadJson).forEach { item ->
                    results.putIfAbsent(item.repoId, item)
                }
            }
        }

        results.values.toList()
    }

    suspend fun inspectRepo(
        spec: RepoSpec,
        selectedSubfolder: String? = null,
        authToken: String? = null
    ): RemoteRepoInspection = withContext(Dispatchers.IO) {
        val rawFiles = when (spec.host) {
            RepoHost.HUGGING_FACE, RepoHost.HF_MIRROR -> {
                val baseApi = "${spec.host.baseUrl}/api/models/${RepoInputParser.encodeSegment(spec.owner)}/" +
                    "${RepoInputParser.encodeSegment(spec.repo)}/tree/${RepoInputParser.encodeSegment(spec.revision)}"
                val treeUrl = if (spec.subpath != null) {
                    "$baseApi/${RepoInputParser.encodePathSegments(spec.subpath)}?recursive=true"
                } else {
                    "$baseApi?recursive=true"
                }
                val json = fetchText(treeUrl, spec.host.baseUrlHost, authToken)
                parseHuggingFaceTreeJson(json, spec)
            }
            RepoHost.MODEL_SCOPE -> {
                val apiUrl = "${spec.host.baseUrl}/api/v1/models/${RepoInputParser.encodeSegment(spec.owner)}/" +
                    "${RepoInputParser.encodeSegment(spec.repo)}/repo/files" +
                    "?Revision=${RepoInputParser.encodeSegment(spec.revision)}&Recursive=True"
                val json = fetchText(apiUrl, spec.host.baseUrlHost, authToken)
                parseModelScopeFilesJson(json, spec)
            }
        }

        val subpathPrefix = spec.subpath?.trim('/')?.takeIf { it.isNotEmpty() }?.let { "$it/" }
        val filteredFiles = rawFiles
            .filter { shouldIncludeModelFile(it.repoPath) }
            .mapNotNull { file ->
                if (subpathPrefix == null) {
                    file
                } else if (file.repoPath.startsWith(subpathPrefix)) {
                    val rel = file.repoPath.removePrefix(subpathPrefix)
                    if (RepoInputParser.isSafeRelativePath(rel)) {
                        file.copy(relativePath = rel, name = rel.substringAfterLast('/'))
                    } else {
                        null
                    }
                } else {
                    null
                }
            }

        val availableSubfolders = detectConfigSubfolders(filteredFiles)
        val effectiveSelectedSub = when {
            availableSubfolders.isEmpty() -> null
            selectedSubfolder != null && selectedSubfolder in availableSubfolders -> selectedSubfolder
            else -> availableSubfolders.first()
        }

        var scopedFiles = if (effectiveSelectedSub != null) {
            val prefix = "$effectiveSelectedSub/"
            filteredFiles
                .filter { it.relativePath.startsWith(prefix) }
                .map { file ->
                    val rel = file.relativePath.removePrefix(prefix)
                    file.copy(relativePath = rel, name = rel.substringAfterLast('/'))
                }
        } else {
            filteredFiles
        }

        val configFile = scopedFiles.firstOrNull {
            it.relativePath.equals("config.json", ignoreCase = true)
        } ?: scopedFiles.firstOrNull {
            val parts = it.relativePath.split('/')
            parts.size == 2 && parts[1].equals("config.json", ignoreCase = true)
        }

        val rawConfigJson = configFile?.let {
            runCatching {
                fetchSmallTextFile(it.downloadUrl, spec.host.baseUrlHost, authToken)
            }.getOrNull()
        }

        val folderName = when {
            effectiveSelectedSub != null -> "${spec.repo}_$effectiveSelectedSub"
            spec.subpath != null -> "${spec.repo}_${spec.subpath.substringAfterLast('/')}"
            else -> spec.repo
        }

        val entries = scopedFiles.map {
            ModelFileEntry(
                relativePath = it.relativePath,
                name = it.name,
                sizeBytes = it.sizeBytes,
                uri = null
            )
        }

        val modelInspection = MnnModelValidator.inspect(
            folderName = folderName,
            allEntries = entries,
            readConfigJson = { entry ->
                if (configFile != null &&
                    (entry.relativePath.equals("config.json", ignoreCase = true) ||
                        entry.relativePath.equals(configFile.relativePath, ignoreCase = true))
                ) {
                    rawConfigJson
                } else {
                    null
                }
            }
        )

        // If validator auto-detected a single nested subfolder, align filesToDownload to it.
        if (effectiveSelectedSub == null && modelInspection.detectedSubfolder != null) {
            val prefix = "${modelInspection.detectedSubfolder}/"
            scopedFiles = scopedFiles
                .filter { it.relativePath.startsWith(prefix) }
                .map { file ->
                    val rel = file.relativePath.removePrefix(prefix)
                    file.copy(relativePath = rel, name = rel.substringAfterLast('/'))
                }
        }

        RemoteRepoInspection(
            spec = spec,
            allRepoFiles = filteredFiles,
            availableSubfolders = availableSubfolders,
            selectedSubfolder = effectiveSelectedSub ?: modelInspection.detectedSubfolder,
            filesToDownload = orderFilesForDownload(scopedFiles),
            modelInspection = modelInspection
        )
    }

    private fun fetchText(urlString: String, originHost: String, authToken: String?): String {
        val conn = openConnectionFollowingRedirects(
            urlString = urlString,
            originHost = originHost,
            authToken = authToken
        )
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw mapHttpError(code, urlString, authToken)
            }
            return readBoundedUtf8(conn, MAX_API_RESPONSE_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchSmallTextFile(urlString: String, originHost: String, authToken: String?): String {
        val conn = openConnectionFollowingRedirects(
            urlString = urlString,
            originHost = originHost,
            authToken = authToken
        )
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw mapHttpError(code, urlString, authToken)
            }
            return readBoundedUtf8(conn, MAX_CONFIG_FILE_BYTES)
        } finally {
            conn.disconnect()
        }
    }

    private fun readBoundedUtf8(conn: HttpURLConnection, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        conn.inputStream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Response exceeded safe size limit ($maxBytes bytes).")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        private const val USER_AGENT = "MnnModelBridge/2.1.0"
        private const val MAX_REDIRECTS = 8
        private const val MAX_API_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val MAX_CONFIG_FILE_BYTES = 2 * 1024 * 1024

        private val EXCLUDED_FILENAMES = setOf(
            ".gitattributes",
            ".gitignore",
            ".ds_store",
            "license",
            "license.txt",
            "license.md",
            "notice",
            "notice.txt"
        )

        fun shouldSendAuthHeader(originHost: String, targetUrl: URL): Boolean {
            return targetUrl.host.equals(originHost, ignoreCase = true)
        }

        fun openConnectionFollowingRedirects(
            urlString: String,
            originHost: String,
            authToken: String? = null,
            rangeStartByte: Long? = null,
            connectTimeoutMs: Int = 20_000,
            readTimeoutMs: Int = 30_000
        ): HttpURLConnection {
            var currentUrl = URL(urlString)
            val cleanToken = authToken?.trim()?.takeIf { it.isNotEmpty() }

            for (hop in 0..MAX_REDIRECTS) {
                val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("User-Agent", USER_AGENT)
                    if (cleanToken != null && shouldSendAuthHeader(originHost, currentUrl)) {
                        setRequestProperty("Authorization", "Bearer $cleanToken")
                    }
                    if (rangeStartByte != null && rangeStartByte > 0L) {
                        setRequestProperty("Range", "bytes=$rangeStartByte-")
                    }
                }

                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        throw IOException("HTTP $code redirect missing Location header for $currentUrl")
                    }
                    if (hop == MAX_REDIRECTS) {
                        throw IOException("Too many redirects while accessing $urlString")
                    }
                    currentUrl = URL(currentUrl, location)
                    continue
                }
                return conn
            }

            throw IOException("Too many redirects while accessing $urlString")
        }

        fun shouldIncludeModelFile(path: String): Boolean {
            if (!RepoInputParser.isSafeRelativePath(path)) return false
            val lower = path.lowercase()
            val segments = lower.split('/')
            if (segments.any { it == ".git" }) return false
            val fileName = segments.last()
            if (fileName in EXCLUDED_FILENAMES) return false
            if (fileName.endsWith(".md")) return false
            return true
        }

        fun parseHuggingFaceTreeJson(json: String, spec: RepoSpec): List<RemoteModelFile> {
            val array = JSONArray(json)
            val result = mutableListOf<RemoteModelFile>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.optString("type") != "file") continue
                val path = obj.optString("path")
                if (!RepoInputParser.isSafeRelativePath(path)) continue
                val lfsSize = obj.optJSONObject("lfs")?.optLong("size", 0L) ?: 0L
                val rawSize = obj.optLong("size", 0L)
                val sizeBytes = if (lfsSize > 0L) lfsSize else rawSize.coerceAtLeast(0L)
                result += RemoteModelFile(
                    repoPath = path,
                    relativePath = path,
                    name = path.substringAfterLast('/'),
                    sizeBytes = sizeBytes,
                    downloadUrl = spec.buildFileDownloadUrl(path)
                )
            }
            return result
        }

        fun parseModelScopeFilesJson(json: String, spec: RepoSpec): List<RemoteModelFile> {
            val root = JSONObject(json)
            val code = root.optInt("Code", 200)
            if (code != 200) {
                val msg = root.optString("Message").ifBlank { "ModelScope API error $code" }
                throw IOException(msg)
            }
            val data = root.optJSONObject("Data") ?: return emptyList()
            val files = data.optJSONArray("Files") ?: return emptyList()
            val result = mutableListOf<RemoteModelFile>()
            for (i in 0 until files.length()) {
                val obj = files.optJSONObject(i) ?: continue
                if (obj.optString("Type") != "blob") continue
                val path = obj.optString("Path").ifBlank { obj.optString("Name") }
                if (!RepoInputParser.isSafeRelativePath(path)) continue
                val sizeBytes = obj.optLong("Size", 0L).coerceAtLeast(0L)
                result += RemoteModelFile(
                    repoPath = path,
                    relativePath = path,
                    name = obj.optString("Name").ifBlank { path.substringAfterLast('/') },
                    sizeBytes = sizeBytes,
                    downloadUrl = spec.buildFileDownloadUrl(path)
                )
            }
            return result
        }

        fun parseSearchResultsJson(json: String): List<RepoSearchResult> {
            val array = JSONArray(json)
            val out = mutableListOf<RepoSearchResult>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty() || !id.contains('/')) continue
                out += RepoSearchResult(
                    repoId = id,
                    downloads = obj.optLong("downloads", 0L).coerceAtLeast(0L),
                    likes = obj.optLong("likes", 0L).coerceAtLeast(0L)
                )
            }
            return out
        }

        /**
         * Returns sorted first-level subfolders containing `config.json` when no root `config.json` exists.
         */
        fun detectConfigSubfolders(files: List<RemoteModelFile>): List<String> {
            val hasRootConfig = files.any { it.relativePath.equals("config.json", ignoreCase = true) }
            if (hasRootConfig) return emptyList()
            return files
                .mapNotNull { file ->
                    val parts = file.relativePath.split('/')
                    if (parts.size == 2 && parts[1].equals("config.json", ignoreCase = true)) {
                        parts[0]
                    } else {
                        null
                    }
                }
                .distinct()
                .sortedBy { it.lowercase() }
        }

        /**
         * Ensures `config.json` is downloaded last so MNN Chat never sees a half-downloaded model.
         */
        fun orderFilesForDownload(files: List<RemoteModelFile>): List<RemoteModelFile> {
            val (configFiles, otherFiles) = files.partition {
                it.relativePath.equals("config.json", ignoreCase = true)
            }
            return otherFiles.sortedBy { it.relativePath.lowercase() } + configFiles
        }

        private fun mapHttpError(code: Int, urlString: String, authToken: String?): IOException {
            return when (code) {
                401, 403 -> {
                    val hint = if (authToken.isNullOrBlank()) {
                        "Add a read token in Options if this repository is gated or private."
                    } else {
                        "Check that your auth token has access to this repository."
                    }
                    IOException("Access denied (HTTP $code). $hint")
                }
                404 -> IOException("Repository or revision not found (HTTP 404): $urlString")
                429 -> IOException("Rate limited by repository host (HTTP 429). Wait a moment and retry.")
                else -> IOException("Repository request failed with HTTP $code.")
            }
        }
    }
}
