package com.mnnbridge.app.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class RepoDownloaderTest {

    @Test
    fun parsePlainOwnerRepoAndMirrorPreference() {
        val hf = RepoInputParser.parse("taobao-mnn/Qwen2.5-0.5B-Instruct-MNN")
        assertNotNull(hf)
        assertEquals(RepoHost.HUGGING_FACE, hf!!.host)
        assertEquals("taobao-mnn", hf.owner)
        assertEquals("Qwen2.5-0.5B-Instruct-MNN", hf.repo)
        assertEquals("main", hf.revision)
        assertNull(hf.subpath)

        val mirror = RepoInputParser.parse(
            "taobao-mnn/Qwen2.5-0.5B-Instruct-MNN",
            preferHfMirror = true
        )
        assertEquals(RepoHost.HF_MIRROR, mirror!!.host)
    }

    @Test
    fun parseRevisionOverrideAndPrefixes() {
        val withRev = RepoInputParser.parse("taobao-mnn/Qwen3-4B-MNN@v1.0")
        assertEquals("v1.0", withRev!!.revision)
        assertEquals("Qwen3-4B-MNN", withRev.repo)

        val overridden = RepoInputParser.parse("hf:taobao-mnn/Qwen3-4B-MNN@v1.0", revisionOverride = "dev")
        assertEquals(RepoHost.HUGGING_FACE, overridden!!.host)
        assertEquals("dev", overridden.revision)

        val ms = RepoInputParser.parse("modelscope:MNN/Qwen2.5-0.5B-Instruct-MNN")
        assertEquals(RepoHost.MODEL_SCOPE, ms!!.host)
        assertEquals("MNN", ms.owner)
        assertEquals("master", ms.revision)
    }

    @Test
    fun parseHuggingFaceUrlsWithTreeSubpathAndMirrorHosts() {
        val tree = RepoInputParser.parse("https://huggingface.co/taobao-mnn/MyRepo/tree/main/q4_variant?tab=files")
        assertEquals(RepoHost.HUGGING_FACE, tree!!.host)
        assertEquals("taobao-mnn", tree.owner)
        assertEquals("MyRepo", tree.repo)
        assertEquals("main", tree.revision)
        assertEquals("q4_variant", tree.subpath)

        val hfCo = RepoInputParser.parse("https://hf.co/taobao-mnn/Qwen3-VL-2B-Instruct-MNN")
        assertEquals(RepoHost.HUGGING_FACE, hfCo!!.host)
        assertEquals("Qwen3-VL-2B-Instruct-MNN", hfCo.repo)

        val mirror = RepoInputParser.parse("https://hf-mirror.com/taobao-mnn/Qwen3.5-0.8B-MNN/blob/main/config.json")
        assertEquals(RepoHost.HF_MIRROR, mirror!!.host)
        assertEquals("Qwen3.5-0.8B-MNN", mirror.repo)
        assertNull(mirror.subpath)
    }

    @Test
    fun parseModelScopeUrlsAndRejectSearchKeywordsOrTraversal() {
        val ms = RepoInputParser.parse("https://www.modelscope.cn/models/MNN/Qwen2.5-0.5B-Instruct-MNN/files")
        assertEquals(RepoHost.MODEL_SCOPE, ms!!.host)
        assertEquals("MNN", ms.owner)
        assertEquals("Qwen2.5-0.5B-Instruct-MNN", ms.repo)
        assertEquals("master", ms.revision)

        assertNull(RepoInputParser.parse("Qwen2.5 MNN"))
        assertNull(RepoInputParser.parse("qwen"))
        assertNull(RepoInputParser.parse("../evil/repo"))
        assertNull(RepoInputParser.parse("owner/../repo"))
        assertNull(RepoInputParser.parse("https://huggingface.co/owner/repo/tree/main/../../etc"))
        assertNull(RepoInputParser.parse("https://example.com/owner/repo"))
    }

    @Test
    fun isSafeRelativePathBlocksTraversalAndUnsafeChars() {
        assertTrue(RepoInputParser.isSafeRelativePath("config.json"))
        assertTrue(RepoInputParser.isSafeRelativePath("variant_a/llm.mnn.weight"))
        assertFalse(RepoInputParser.isSafeRelativePath(""))
        assertFalse(RepoInputParser.isSafeRelativePath("/etc/passwd"))
        assertFalse(RepoInputParser.isSafeRelativePath("../config.json"))
        assertFalse(RepoInputParser.isSafeRelativePath("a/../../b"))
        assertFalse(RepoInputParser.isSafeRelativePath("a\\b"))
        assertFalse(RepoInputParser.isSafeRelativePath("a//b"))
        assertFalse(RepoInputParser.isSafeRelativePath("file\nname"))
    }

    @Test
    fun parseHuggingFaceTreeJsonPrefersLfsSizeAndEncodesSpaces() {
        val spec = RepoSpec(RepoHost.HUGGING_FACE, "taobao-mnn", "Test-MNN", "main")
        val json = """
            [
              {"type":"directory","path":"sub"},
              {"type":"file","path":"config.json","size":200},
              {"type":"file","path":"my weights/llm.mnn.weight","size":128,"lfs":{"size":262882442}},
              {"type":"file","path":"../evil","size":10}
            ]
        """.trimIndent()
        val files = RemoteRepoClient.parseHuggingFaceTreeJson(json, spec)
        assertEquals(2, files.size)
        assertEquals(200L, files[0].sizeBytes)
        assertEquals(262882442L, files[1].sizeBytes)
        assertEquals(
            "https://huggingface.co/taobao-mnn/Test-MNN/resolve/main/my%20weights/llm.mnn.weight",
            files[1].downloadUrl
        )
    }

    @Test
    fun parseModelScopeFilesJsonParsesBlobsOnly() {
        val spec = RepoSpec(RepoHost.MODEL_SCOPE, "MNN", "Test-MNN", "master")
        val json = """
            {
              "Code": 200,
              "Data": {
                "Files": [
                  {"Name":"sub","Path":"sub","Type":"tree","Size":0},
                  {"Name":"config.json","Path":"config.json","Type":"blob","Size":256},
                  {"Name":"llm.mnn","Path":"llm.mnn","Type":"blob","Size":1024}
                ]
              }
            }
        """.trimIndent()
        val files = RemoteRepoClient.parseModelScopeFilesJson(json, spec)
        assertEquals(2, files.size)
        assertEquals(
            "https://modelscope.cn/models/MNN/Test-MNN/resolve/master/llm.mnn",
            files[1].downloadUrl
        )
    }

    @Test
    fun shouldIncludeModelFileFiltersRepoMetadata() {
        assertTrue(RemoteRepoClient.shouldIncludeModelFile("config.json"))
        assertTrue(RemoteRepoClient.shouldIncludeModelFile("llm.mnn.weight"))
        assertTrue(RemoteRepoClient.shouldIncludeModelFile("q4/tokenizer.mtok"))
        assertFalse(RemoteRepoClient.shouldIncludeModelFile(".gitattributes"))
        assertFalse(RemoteRepoClient.shouldIncludeModelFile("README.md"))
        assertFalse(RemoteRepoClient.shouldIncludeModelFile("LICENSE"))
        assertFalse(RemoteRepoClient.shouldIncludeModelFile(".git/config"))
    }

    @Test
    fun detectConfigSubfoldersAndOrderConfigLast() {
        val spec = RepoSpec(RepoHost.HUGGING_FACE, "taobao-mnn", "Multi-MNN", "main")
        val multi = listOf(
            RemoteModelFile("q8/config.json", "q8/config.json", "config.json", 10, spec.buildFileDownloadUrl("q8/config.json")),
            RemoteModelFile("q4/config.json", "q4/config.json", "config.json", 10, spec.buildFileDownloadUrl("q4/config.json")),
            RemoteModelFile("q4/llm.mnn", "q4/llm.mnn", "llm.mnn", 100, spec.buildFileDownloadUrl("q4/llm.mnn"))
        )
        assertEquals(listOf("q4", "q8"), RemoteRepoClient.detectConfigSubfolders(multi))

        val root = listOf(
            RemoteModelFile("config.json", "config.json", "config.json", 10, spec.buildFileDownloadUrl("config.json")),
            RemoteModelFile("tokenizer.mtok", "tokenizer.mtok", "tokenizer.mtok", 50, spec.buildFileDownloadUrl("tokenizer.mtok")),
            RemoteModelFile("llm.mnn.weight", "llm.mnn.weight", "llm.mnn.weight", 500, spec.buildFileDownloadUrl("llm.mnn.weight"))
        )
        assertTrue(RemoteRepoClient.detectConfigSubfolders(root).isEmpty())
        val ordered = RemoteRepoClient.orderFilesForDownload(root)
        assertEquals("llm.mnn.weight", ordered[0].relativePath)
        assertEquals("tokenizer.mtok", ordered[1].relativePath)
        assertEquals("config.json", ordered[2].relativePath)
    }

    @Test
    fun shouldSendAuthHeaderMatchesOriginHostOnly() {
        assertTrue(RemoteRepoClient.shouldSendAuthHeader("huggingface.co", URL("https://huggingface.co/api/models")))
        assertTrue(RemoteRepoClient.shouldSendAuthHeader("huggingface.co", URL("https://HUGGINGFACE.CO/resolve/main/config.json")))
        assertFalse(RemoteRepoClient.shouldSendAuthHeader("huggingface.co", URL("https://us.gcp.cdn.hf.co/xet-bridge-us/file")))
        assertFalse(RemoteRepoClient.shouldSendAuthHeader("hf-mirror.com", URL("https://huggingface.co/file")))
    }
}
