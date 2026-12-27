package com.mnnbridge.app.shizuku

data class ShellResult(
    val exitCode: Int,
    val output: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

object ShellUtils {

    fun shellQuote(value: String): String {
        return "'" + value.replace("'", "'\"'\"'") + "'"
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

    /**
     * Parses `"<exitCode>\n<output>"` returned by `IMnnShellService.execShell`.
     */
    fun parseExecResult(raw: String): ShellResult {
        val newlineIndex = raw.indexOf('\n')
        if (newlineIndex < 0) {
            val exitOnly = raw.trim().toIntOrNull()
            return if (exitOnly != null) {
                ShellResult(exitCode = exitOnly, output = "")
            } else {
                ShellResult(exitCode = -1, output = raw.trimEnd())
            }
        }
        val code = raw.substring(0, newlineIndex).trim().toIntOrNull() ?: -1
        val body = raw.substring(newlineIndex + 1).trimEnd()
        return ShellResult(exitCode = code, output = body)
    }
}
