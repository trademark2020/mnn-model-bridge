package com.mnnbridge.app.model

import android.net.Uri
import org.json.JSONObject

data class ModelFileEntry(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val uri: Uri? = null
)

data class MnnConfigInfo(
    val llmModel: String? = null,
    val llmWeight: String? = null,
    val backendType: String? = null,
    val precision: String? = null,
    val threadNum: Int? = null,
    val useMmap: Boolean? = null,
    val isVisual: Boolean = false,
    val isAudio: Boolean = false,
    val isDiffusion: Boolean = false,
    val modalityLabel: String = "LLM"
)

data class MnnConfigOverride(
    val backendType: String? = null,
    val precision: String? = null,
    val threadNum: Int? = null,
    val useMmap: Boolean? = null
) {
    fun hasChanges(): Boolean =
        backendType != null || precision != null || threadNum != null || useMmap != null
}

enum class ValidationSeverity {
    INFO,
    WARNING,
    ERROR
}

data class ValidationIssue(
    val severity: ValidationSeverity,
    val message: String
)

data class ModelInspectionResult(
    val displayName: String,
    val suggestedDirName: String,
    val files: List<ModelFileEntry>,
    val totalBytes: Long,
    val configRawJson: String?,
    val configInfo: MnnConfigInfo?,
    val issues: List<ValidationIssue>,
    val detectedSubfolder: String? = null,
    val treeUri: Uri? = null,
    val resolvedFilesystemPath: String? = null
) {
    val isValid: Boolean
        get() = issues.none { it.severity == ValidationSeverity.ERROR }

    val hasWarnings: Boolean
        get() = issues.any { it.severity == ValidationSeverity.WARNING }

    val effectiveFilesystemPath: String?
        get() {
            val base = resolvedFilesystemPath ?: return null
            val sub = detectedSubfolder ?: return base
            return "${base.trimEnd('/')}/$sub"
        }
}

object MnnModelValidator {

    private const val LARGE_MODEL_MMAP_THRESHOLD_BYTES = 1_500_000_000L

    fun inspect(
        folderName: String,
        allEntries: List<ModelFileEntry>,
        readConfigJson: (ModelFileEntry) -> String?
    ): ModelInspectionResult {
        val issues = mutableListOf<ValidationIssue>()

        if (allEntries.isEmpty()) {
            issues += ValidationIssue(
                ValidationSeverity.ERROR,
                "Selected folder is empty. Choose a folder containing config.json and your MNN model files."
            )
            return ModelInspectionResult(
                displayName = folderName,
                suggestedDirName = sanitizeName(folderName),
                files = emptyList(),
                totalBytes = 0L,
                configRawJson = null,
                configInfo = null,
                issues = issues
            )
        }

        // Check root config.json first, otherwise detect a single nested subfolder holding config.json
        var detectedSubfolder: String? = null
        var scopedEntries = allEntries
        var configEntry = allEntries.firstOrNull {
            it.relativePath.equals("config.json", ignoreCase = true)
        }

        if (configEntry == null) {
            val nestedConfigs = allEntries.filter {
                val parts = it.relativePath.split('/')
                parts.size == 2 && parts[1].equals("config.json", ignoreCase = true)
            }
            if (nestedConfigs.size == 1) {
                val sub = nestedConfigs.first().relativePath.substringBefore('/')
                detectedSubfolder = sub
                val prefix = "$sub/"
                scopedEntries = allEntries
                    .filter { it.relativePath.startsWith(prefix) }
                    .map { it.copy(relativePath = it.relativePath.removePrefix(prefix)) }
                configEntry = scopedEntries.firstOrNull {
                    it.relativePath.equals("config.json", ignoreCase = true)
                }
                issues += ValidationIssue(
                    ValidationSeverity.INFO,
                    "Detected nested model folder \"$sub\". Only its contents will be installed."
                )
            } else if (nestedConfigs.size > 1) {
                issues += ValidationIssue(
                    ValidationSeverity.ERROR,
                    "Multiple subfolders contain config.json (${nestedConfigs.joinToString { it.relativePath.substringBefore('/') }}). Pick one specific model folder."
                )
            }
        }

        val totalBytes = scopedEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val effectiveName = detectedSubfolder ?: folderName
        val hasMnnFiles = scopedEntries.any { it.name.endsWith(".mnn", ignoreCase = true) }
        val foreignWeights = scopedEntries.filter {
            it.name.endsWith(".gguf", ignoreCase = true) ||
                it.name.endsWith(".safetensors", ignoreCase = true)
        }

        if (foreignWeights.isNotEmpty() && !hasMnnFiles) {
            issues += ValidationIssue(
                ValidationSeverity.WARNING,
                "Found ${foreignWeights.first().name} without .mnn model files. MNN Chat requires models converted with llmexport into MNN format."
            )
        }

        if (configEntry == null) {
            if (issues.none { it.severity == ValidationSeverity.ERROR }) {
                issues += ValidationIssue(
                    ValidationSeverity.ERROR,
                    "Missing config.json. MNN Chat only lists folders under /data/local/tmp/mnn_models/ that contain config.json."
                )
            }
            return ModelInspectionResult(
                displayName = effectiveName,
                suggestedDirName = sanitizeName(effectiveName),
                files = scopedEntries,
                totalBytes = totalBytes,
                configRawJson = null,
                configInfo = null,
                issues = issues,
                detectedSubfolder = detectedSubfolder
            )
        }

        val rawConfig = readConfigJson(configEntry)
        if (rawConfig.isNullOrBlank()) {
            issues += ValidationIssue(
                ValidationSeverity.ERROR,
                "Unable to read config.json from the selected folder."
            )
            return ModelInspectionResult(
                displayName = effectiveName,
                suggestedDirName = sanitizeName(effectiveName),
                files = scopedEntries,
                totalBytes = totalBytes,
                configRawJson = null,
                configInfo = null,
                issues = issues,
                detectedSubfolder = detectedSubfolder
            )
        }

        val parsed = parseConfig(rawConfig, scopedEntries)
        if (parsed == null) {
            issues += ValidationIssue(
                ValidationSeverity.ERROR,
                "config.json is not valid JSON."
            )
            return ModelInspectionResult(
                displayName = effectiveName,
                suggestedDirName = sanitizeName(effectiveName),
                files = scopedEntries,
                totalBytes = totalBytes,
                configRawJson = rawConfig,
                configInfo = null,
                issues = issues,
                detectedSubfolder = detectedSubfolder
            )
        }

        val fileNames = scopedEntries.map { it.relativePath }.toSet()
        parsed.llmModel?.takeIf { it.isNotBlank() }?.let { llmModel ->
            if (llmModel !in fileNames && scopedEntries.none { it.name == llmModel }) {
                issues += ValidationIssue(
                    ValidationSeverity.WARNING,
                    "config.json references llm_model \"$llmModel\", which was not found in this folder."
                )
            }
        }
        parsed.llmWeight?.takeIf { it.isNotBlank() }?.let { llmWeight ->
            if (llmWeight !in fileNames && scopedEntries.none { it.name == llmWeight }) {
                issues += ValidationIssue(
                    ValidationSeverity.WARNING,
                    "config.json references llm_weight \"$llmWeight\", which was not found in this folder."
                )
            }
        }

        if (parsed.useMmap == false && totalBytes > LARGE_MODEL_MMAP_THRESHOLD_BYTES) {
            issues += ValidationIssue(
                ValidationSeverity.INFO,
                "Tip: enable use_mmap in Runtime Tuning to reduce RAM spikes on this large model (> 1.5 GB)."
            )
        }

        return ModelInspectionResult(
            displayName = effectiveName,
            suggestedDirName = sanitizeName(effectiveName),
            files = scopedEntries.sortedBy { it.relativePath.lowercase() },
            totalBytes = totalBytes,
            configRawJson = rawConfig,
            configInfo = parsed,
            issues = issues,
            detectedSubfolder = detectedSubfolder
        )
    }

    fun parseConfig(rawJson: String, entries: List<ModelFileEntry> = emptyList()): MnnConfigInfo? {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return null
        }

        val llmModel = obj.optString("llm_model").takeIf { it.isNotBlank() }
        val llmWeight = obj.optString("llm_weight").takeIf { it.isNotBlank() }
        val backendType = obj.optString("backend_type").takeIf { it.isNotBlank() }
        val precision = obj.optString("precision").takeIf { it.isNotBlank() }
        val threadNum = if (obj.has("thread_num") && !obj.isNull("thread_num")) {
            obj.optInt("thread_num").takeIf { it > 0 }
        } else {
            null
        }
        val useMmap = if (obj.has("use_mmap") && !obj.isNull("use_mmap")) {
            obj.optBoolean("use_mmap")
        } else {
            null
        }

        val namesLower = entries.map { it.name.lowercase() }
        val isVisual = obj.optBoolean("is_visual", false) ||
            namesLower.any { it.contains("visual") && it.endsWith(".mnn") }
        val isAudio = obj.optBoolean("is_audio", false) ||
            namesLower.any { it.contains("audio") && it.endsWith(".mnn") }
        val isDiffusion = obj.has("diffusion_model") ||
            namesLower.any { it.contains("unet") || it.contains("diffusion") }

        val modality = when {
            isDiffusion -> "Diffusion"
            isVisual && isAudio -> "Multimodal (V+A)"
            isVisual -> "Vision-Language"
            isAudio -> "Audio"
            else -> "LLM"
        }

        return MnnConfigInfo(
            llmModel = llmModel,
            llmWeight = llmWeight,
            backendType = backendType,
            precision = precision,
            threadNum = threadNum,
            useMmap = useMmap,
            isVisual = isVisual,
            isAudio = isAudio,
            isDiffusion = isDiffusion,
            modalityLabel = modality
        )
    }

    /**
     * Applies user-selected runtime tuning overrides while preserving all unrelated keys
     * already present in config.json.
     */
    fun applyConfigOverrides(originalJson: String, override: MnnConfigOverride): String {
        val obj = JSONObject(originalJson)
        override.backendType?.takeIf { it.isNotBlank() }?.let {
            obj.put("backend_type", it)
        }
        override.precision?.takeIf { it.isNotBlank() }?.let {
            obj.put("precision", it)
        }
        override.threadNum?.takeIf { it > 0 }?.let {
            obj.put("thread_num", it)
        }
        override.useMmap?.let {
            obj.put("use_mmap", it)
        }
        return obj.toString(2)
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "mnn_model" else cleaned
    }
}
