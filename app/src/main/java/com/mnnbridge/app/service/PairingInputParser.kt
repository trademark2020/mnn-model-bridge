package com.mnnbridge.app.service

sealed interface ParsedPairingInput {
    data class Ready(val host: String, val port: Int, val code: String) : ParsedPairingInput
    data class MissingPort(val code: String) : ParsedPairingInput
    data class Invalid(val reason: String) : ParsedPairingInput
}

/**
 * Parses notification inline reply input for Wireless Debugging pairing.
 *
 * Supported formats:
 *  - "482913" or "482 913" / "482-913" (uses auto-detected port when available)
 *  - "37845 482913" / "37845:482913" / "37845,482913" (manual port + 6-digit code)
 *  - "482913 37845" (reversed 6-digit code + port)
 *  - "192.168.1.42:37845 482913" / "482913 192.168.1.42:37845"
 */
object PairingInputParser {

    private val IP_PORT_REGEX = Regex("""^(\d{1,3}(?:\.\d{1,3}){3}):(\d{1,5})$""")

    fun parse(
        rawInput: String,
        detectedHost: String?,
        detectedPort: Int?
    ): ParsedPairingInput {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ParsedPairingInput.Invalid("Enter the 6-digit pairing code (or PORT CODE).")
        }

        val fallbackHost = detectedHost?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val validDetectedPort = detectedPort?.takeIf { it in 1..65535 }

        // Split on whitespace, comma, semicolon, or colon only if not an IPv4:port token.
        val rawTokens = trimmed
            .split(Regex("""[\s,;]+"""))
            .filter { it.isNotEmpty() }

        // Handle "37845:482913" (single token with port:code)
        val tokens = if (rawTokens.size == 1 && rawTokens[0].contains(':')) {
            val parts = rawTokens[0].split(':')
            if (parts.size == 2 && parts.all { it.all(Char::isDigit) }) {
                parts
            } else {
                rawTokens
            }
        } else {
            rawTokens
        }

        // Case 1: Single numeric group ("482913") or split 6-digit code ("482 913" / "482-913")
        val normalizedSingle = trimmed.replace(Regex("""[\s-]+"""), "")
        if (normalizedSingle.length == 6 && normalizedSingle.all(Char::isDigit)) {
            return if (validDetectedPort != null) {
                ParsedPairingInput.Ready(fallbackHost, validDetectedPort, normalizedSingle)
            } else {
                ParsedPairingInput.MissingPort(normalizedSingle)
            }
        }

        // Case 2: Two tokens -> (ip:port + code) or (port + code) in either order
        if (tokens.size == 2) {
            val first = tokens[0]
            val second = tokens[1]

            parseIpPort(first)?.let { (ip, port) ->
                val code = cleanCode(second)
                if (code != null) return ParsedPairingInput.Ready(ip, port, code)
            }
            parseIpPort(second)?.let { (ip, port) ->
                val code = cleanCode(first)
                if (code != null) return ParsedPairingInput.Ready(ip, port, code)
            }

            // Two pure numeric tokens (unambiguous 6-digit code vs 1..5-digit port)
            val firstPort = parsePort(first)
            val secondCode = cleanCode(second)
            if (firstPort != null && secondCode != null && first.length <= 5) {
                return ParsedPairingInput.Ready(fallbackHost, firstPort, secondCode)
            }

            val firstCode = cleanCode(first)
            val secondPort = parsePort(second)
            if (firstCode != null && secondPort != null && second.length <= 5) {
                return ParsedPairingInput.Ready(fallbackHost, secondPort, firstCode)
            }

            // Also handle "ip:port" missing valid 6-digit code
            if (parseIpPort(first) != null || parseIpPort(second) != null) {
                return ParsedPairingInput.Invalid("Pairing code must be 6 digits (e.g. 192.168.1.42:37845 482913).")
            }
        }

        return ParsedPairingInput.Invalid(
            "Enter 6 digits (if port detected) or PORT CODE (e.g. 37845 482913)."
        )
    }

    private fun parseIpPort(token: String): Pair<String, Int>? {
        val match = IP_PORT_REGEX.matchEntire(token) ?: return null
        val ip = match.groupValues[1]
        val octets = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return null
        val port = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return ip to port
    }

    private fun parsePort(token: String): Int? {
        if (!token.all(Char::isDigit)) return null
        return token.toIntOrNull()?.takeIf { it in 1..65535 }
    }

    private fun cleanCode(token: String): String? {
        val stripped = token.replace("-", "")
        return stripped.takeIf { it.length == 6 && it.all(Char::isDigit) }
    }
}
