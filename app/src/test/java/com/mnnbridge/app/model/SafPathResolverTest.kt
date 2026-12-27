package com.mnnbridge.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafPathResolverTest {

    @Test
    fun resolvesPrimaryStoragePaths() {
        assertEquals(
            "/storage/emulated/0/Download/Qwen3",
            SafPathResolver.resolveDocumentId("primary:Download/Qwen3")
        )
        assertEquals(
            "/storage/emulated/0",
            SafPathResolver.resolveDocumentId("primary:")
        )
    }

    @Test
    fun resolvesHomeDocumentsPaths() {
        assertEquals(
            "/storage/emulated/0/Documents/models/gemma",
            SafPathResolver.resolveDocumentId("home:models/gemma")
        )
        assertEquals(
            "/storage/emulated/0/Documents",
            SafPathResolver.resolveDocumentId("home:")
        )
    }

    @Test
    fun resolvesSdCardVolumePaths() {
        assertEquals(
            "/storage/ABCD-1234/MNN/Phi-4",
            SafPathResolver.resolveDocumentId("ABCD-1234:MNN/Phi-4")
        )
    }

    @Test
    fun rejectsTraversalAndMalformedIds() {
        assertNull(SafPathResolver.resolveDocumentId("primary:../../etc/passwd"))
        assertNull(SafPathResolver.resolveDocumentId("no-colon-here"))
        assertNull(SafPathResolver.resolveDocumentId(":empty-volume"))
        assertNull(SafPathResolver.resolveDocumentId("bad/vol:foo"))
    }
}
