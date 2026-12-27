package com.mnnbridge.app.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

data class ShellResult(
    val exitCode: Int,
    val output: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

class AdbShellExecutor(
    private val connectionManager: BridgeAdbConnectionManager
) {

    suspend fun exec(command: String): ShellResult = withContext(Dispatchers.IO) {
        val wrapped = "$command; printf '\\n${EXIT_SENTINEL}%d\\n' \$?"
        val stream = connectionManager.openStream("shell:$wrapped")
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)

        stream.use { adbStream ->
            val input = adbStream.openInputStream()
            while (true) {
                val read = try {
                    input.read(chunk, 0, chunk.size)
                } catch (e: IOException) {
                    if (e.message?.contains("Stream closed", ignoreCase = true) == true) {
                        -1
                    } else {
                        throw e
                    }
                }
                if (read <= 0) break
                buffer.write(chunk, 0, read)
            }
        }

        parseSentinelOutput(buffer.toString(StandardCharsets.UTF_8.name()))
    }

    companion object {
        const val EXIT_SENTINEL = "__MNN_EXIT__:"

        fun shellQuote(value: String): String {
            return "'" + value.replace("'", "'\"'\"'") + "'"
        }

        fun parseSentinelOutput(raw: String): ShellResult {
            val normalized = raw.replace("\r\n", "\n")
            val sentinelIndex = normalized.lastIndexOf(EXIT_SENTINEL)
            if (sentinelIndex < 0) {
                return ShellResult(exitCode = -1, output = normalized.trimEnd())
            }

            val codeText = normalized
                .substring(sentinelIndex + EXIT_SENTINEL.length)
                .lineSequence()
                .firstOrNull()
                ?.trim()
            val exitCode = codeText?.toIntOrNull() ?: -1

            val contentBefore = normalized.substring(0, sentinelIndex).removeSuffix("\n")
            return ShellResult(exitCode = exitCode, output = contentBefore.trimEnd())
        }

        fun sanitizeModelDirName(raw: String): String {
            val cleaned = raw.trim()
                .replace("..", "")
                .replace(Regex("[^A-Za-z0-9._-]+"), "_")
                .trim('_', '.')
            require(cleaned.isNotEmpty() && cleaned != "." && cleaned != "..") {
                "Invalid model directory name: \"$raw\""
            }
            return cleaned
        }
    }
}
