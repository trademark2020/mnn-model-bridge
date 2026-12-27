package com.mnnbridge.app.download

import com.mnnbridge.app.model.ModelInspectionResult
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class RepoHost(
    val label: String,
    val baseUrl: String,
    val baseUrlHost: String,
    val defaultRevision: String
) {
    HUGGING_FACE("Hugging Face", "https://huggingface.co", "huggingface.co", "main"),
    HF_MIRROR("HF Mirror", "https://hf-mirror.com", "hf-mirror.com", "main"),
    MODEL_SCOPE("ModelScope", "https://modelscope.cn", "modelscope.cn", "master")
}

data class RepoSpec(
    val host: RepoHost,
    val owner: String,
    val repo: String,
    val revision: String = host.defaultRevision,
    val subpath: String? = null
) {
    val repoId: String
        get() = "$owner/$repo"

    val sourceKey: String
        get() = "${host.name}:$owner/$repo@$revision:${subpath.orEmpty()}"

    fun buildFileDownloadUrl(repoRelativePath: String): String {
        val ownerEnc = RepoInputParser.encodeSegment(owner)
        val repoEnc = RepoInputParser.encodeSegment(repo)
        val revEnc = RepoInputParser.encodeSegment(revision)
        val pathEnc = RepoInputParser.encodePathSegments(repoRelativePath.trimStart('/'))
        return when (host) {
            RepoHost.HUGGING_FACE,
            RepoHost.HF_MIRROR -> "${host.baseUrl}/$ownerEnc/$repoEnc/resolve/$revEnc/$pathEnc"
            RepoHost.MODEL_SCOPE -> "${host.baseUrl}/models/$ownerEnc/$repoEnc/resolve/$revEnc/$pathEnc"
        }
    }
}

data class RemoteModelFile(
    val repoPath: String,
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String
)

data class RepoSearchResult(
    val repoId: String,
    val downloads: Long,
    val likes: Long
)

data class RemoteRepoInspection(
    val spec: RepoSpec,
    val allRepoFiles: List<RemoteModelFile>,
    val availableSubfolders: List<String>,
    val selectedSubfolder: String?,
    val filesToDownload: List<RemoteModelFile>,
    val modelInspection: ModelInspectionResult
)

object RepoInputParser {

    val FEATURED_MNN_REPOS = listOf(
        "taobao-mnn/MNN-Pocket-0.3B-MNN",
        "taobao-mnn/Qwen2.5-0.5B-Instruct-MNN",
        "taobao-mnn/Qwen3.5-0.8B-MNN",
        "taobao-mnn/Qwen3-VL-2B-Instruct-MNN"
    )

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")

    fun parse(
        rawInput: String,
        revisionOverride: String? = null,
        preferHfMirror: Boolean = false
    ): RepoSpec? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 32 }) {
            return null
        }

        val cleanRevOverride = revisionOverride?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRevOverride != null && !isValidSegment(cleanRevOverride)) {
            return null
        }

        // Full HTTP/HTTPS URL
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return parseUrl(trimmed, cleanRevOverride, preferHfMirror)
        }

        // Explicit prefix shorthand: hf:owner/repo or modelscope:owner/repo
        val (explicitHost, body) = when {
            trimmed.startsWith("hf:", ignoreCase = true) -> {
                val host = if (preferHfMirror) RepoHost.HF_MIRROR else RepoHost.HUGGING_FACE
                host to trimmed.substring(3).trim()
            }
            trimmed.startsWith("modelscope:", ignoreCase = true) -> {
                RepoHost.MODEL_SCOPE to trimmed.substring(11).trim()
            }
            trimmed.startsWith("ms:", ignoreCase = true) -> {
                RepoHost.MODEL_SCOPE to trimmed.substring(3).trim()
            }
            else -> {
                val host = if (preferHfMirror) RepoHost.HF_MIRROR else RepoHost.HUGGING_FACE
                host to trimmed
            }
        }

        // Reject search keywords or strings without owner/repo
        if (!body.contains('/')) return null
        if (body.contains("://") || body.contains('\\')) return null

        val withoutQuery = body.substringBefore('#').substringBefore('?').trim('/')
        val atSplit = withoutQuery.split('@', limit = 2)
        val repoPart = atSplit[0].trim('/')
        val inlineRev = atSplit.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

        val segments = repoPart.split('/').filter { it.isNotEmpty() }
        if (segments.size < 2) return null

        val owner = segments[0]
        val repo = segments[1]
        if (!isValidSegment(owner) || !isValidSegment(repo)) return null

        val revision = cleanRevOverride ?: inlineRev ?: explicitHost.defaultRevision
        if (!isValidSegment(revision)) return null

        val subpath = if (segments.size > 2) {
            val sub = segments.subList(2, segments.size).joinToString("/")
            if (!isSafeRelativePath(sub)) return null
            sub
        } else {
            null
        }

        return RepoSpec(
            host = explicitHost,
            owner = owner,
            repo = repo,
            revision = revision,
            subpath = subpath
        )
    }

    private fun parseUrl(
        rawUrl: String,
        revisionOverride: String?,
        preferHfMirror: Boolean
    ): RepoSpec? {
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return null
        }

        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null

        val hostName = uri.host?.lowercase() ?: return null
        val host = when (hostName) {
            "huggingface.co", "www.huggingface.co", "hf.co" ->
                if (preferHfMirror) RepoHost.HF_MIRROR else RepoHost.HUGGING_FACE
            "hf-mirror.com", "www.hf-mirror.com" -> RepoHost.HF_MIRROR
            "modelscope.cn", "www.modelscope.cn" -> RepoHost.MODEL_SCOPE
            else -> return null
        }

        val segments = (uri.rawPath ?: "")
            .split('/')
            .filter { it.isNotEmpty() }

        return when (host) {
            RepoHost.MODEL_SCOPE -> parseModelScopeSegments(host, segments, revisionOverride)
            RepoHost.HUGGING_FACE, RepoHost.HF_MIRROR -> parseHuggingFaceSegments(host, segments, revisionOverride)
        }
    }

    private fun parseHuggingFaceSegments(
        host: RepoHost,
        rawSegments: List<String>,
        revisionOverride: String?
    ): RepoSpec? {
        var segments = rawSegments
        if (segments.isEmpty()) return null
        // Allow /models/owner/repo just in case
        if (segments.first().equals("models", ignoreCase = true) && segments.size >= 3) {
            segments = segments.drop(1)
        }
        if (segments.size < 2) return null

        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (!isValidSegment(owner) || !isValidSegment(repo)) return null

        var parsedRev: String? = null
        var subpath: String? = null

        if (segments.size >= 4 && segments[2] in setOf("tree", "blob", "resolve")) {
            val revCandidate = segments[3]
            if (!isValidSegment(revCandidate)) return null
            parsedRev = revCandidate

            val rest = segments.drop(4)
            if (rest.isNotEmpty()) {
                val subSegments = if (segments[2] == "tree") {
                    rest
                } else {
                    // For blob/resolve URLs, scope to the parent folder of the file
                    if (rest.size > 1) rest.dropLast(1) else emptyList()
                }
                if (subSegments.isNotEmpty()) {
                    val candidate = subSegments.joinToString("/")
                    if (!isSafeRelativePath(candidate)) return null
                    subpath = candidate
                }
            }
        } else if (segments.size >= 3 && segments[2] in setOf("tree", "blob", "files", "summary")) {
            // URL ends at /tree or /files without revision
        }

        val finalRevision = revisionOverride ?: parsedRev ?: host.defaultRevision
        if (!isValidSegment(finalRevision)) return null

        return RepoSpec(
            host = host,
            owner = owner,
            repo = repo,
            revision = finalRevision,
            subpath = subpath
        )
    }

    private fun parseModelScopeSegments(
        host: RepoHost,
        rawSegments: List<String>,
        revisionOverride: String?
    ): RepoSpec? {
        val segments = if (rawSegments.firstOrNull()?.equals("models", ignoreCase = true) == true) {
            rawSegments.drop(1)
        } else {
            return null
        }
        if (segments.size < 2) return null

        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (!isValidSegment(owner) || !isValidSegment(repo)) return null

        var parsedRev: String? = null
        var subpath: String? = null
        val tail = segments.drop(2)
        if (tail.size >= 2 && tail[0] in setOf("file", "resolve")) {
            // /models/owner/repo/resolve/master/...
            if (isValidSegment(tail[1])) {
                parsedRev = tail[1]
            }
            val rest = tail.drop(2)
            if (rest.size > 1) {
                val candidate = rest.dropLast(1).joinToString("/")
                if (!isSafeRelativePath(candidate)) return null
                subpath = candidate
            }
        } else if (tail.size == 1 && tail[0].lowercase() !in setOf("files", "summary", "file", "resolve")) {
            return null
        }

        val finalRevision = revisionOverride ?: parsedRev ?: host.defaultRevision
        if (!isValidSegment(finalRevision)) return null

        return RepoSpec(
            host = host,
            owner = owner,
            repo = repo,
            revision = finalRevision,
            subpath = subpath
        )
    }

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.startsWith('/') || path.contains('\\')) return false
        if (path.any { it.code < 32 }) return false
        val segments = path.split('/')
        return segments.all { seg ->
            seg.isNotEmpty() && seg != "." && seg != ".."
        }
    }

    fun isValidSegment(segment: String): Boolean {
        return segment.isNotEmpty() &&
            segment != "." &&
            segment != ".." &&
            !segment.contains("..") &&
            SAFE_ID_REGEX.matches(segment)
    }

    fun encodeSegment(segment: String): String {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }

    fun encodePathSegments(path: String): String {
        return path.split('/').joinToString("/") { encodeSegment(it) }
    }
}
