package com.mnnbridge.app.model

import android.net.Uri
import android.provider.DocumentsContract

object SafPathResolver {

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /**
     * Resolves an Android SAF tree URI to a POSIX filesystem path when backed by
     * ExternalStorageProvider. Returns null for non-external providers (e.g. Drive, Downloads
     * virtual provider) so callers can fall back to ADB Sync SEND streaming.
     */
    fun resolveTreeUri(uri: Uri): String? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val docId = try {
            DocumentsContract.getTreeDocumentId(uri)
        } catch (_: IllegalArgumentException) {
            return null
        } ?: return null
        return resolveDocumentId(docId)
    }

    /**
     * Pure helper to map an ExternalStorageProvider document ID to a POSIX path.
     * Examples:
     *  - "primary:Download/Qwen3" -> "/storage/emulated/0/Download/Qwen3"
     *  - "primary:" -> "/storage/emulated/0"
     *  - "home:models/gemma" -> "/storage/emulated/0/Documents/models/gemma"
     *  - "ABCD-1234:models/phi" -> "/storage/ABCD-1234/models/phi"
     */
    fun resolveDocumentId(docId: String): String? {
        val separatorIndex = docId.indexOf(':')
        if (separatorIndex <= 0) return null

        val volume = docId.substring(0, separatorIndex)
        val rawRelative = docId.substring(separatorIndex + 1).trimStart('/')

        // Reject traversal segments defensively
        if (rawRelative.split('/').any { it == ".." }) return null

        return when {
            volume.equals("primary", ignoreCase = true) -> {
                if (rawRelative.isEmpty()) "/storage/emulated/0"
                else "/storage/emulated/0/$rawRelative"
            }

            volume.equals("home", ignoreCase = true) -> {
                if (rawRelative.isEmpty()) "/storage/emulated/0/Documents"
                else "/storage/emulated/0/Documents/$rawRelative"
            }

            volume.matches(Regex("^[A-Za-z0-9._-]+$")) -> {
                if (rawRelative.isEmpty()) "/storage/$volume"
                else "/storage/$volume/$rawRelative"
            }

            else -> null
        }
    }
}
