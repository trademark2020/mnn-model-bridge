package com.mnnbridge.app.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MnnModelValidatorTest {

    @Test
    fun validModelFolderPassesValidation() {
        val config = """
            {
              "llm_model": "llm.mnn",
              "llm_weight": "llm.mnn.weight",
              "backend_type": "cpu",
              "precision": "low",
              "thread_num": 4,
              "use_mmap": true
            }
        """.trimIndent()
        val files = listOf(
            ModelFileEntry("config.json", "config.json", 200),
            ModelFileEntry("llm.mnn", "llm.mnn", 1_000_000),
            ModelFileEntry("llm.mnn.weight", "llm.mnn.weight", 400_000_000),
            ModelFileEntry("tokenizer.txt", "tokenizer.txt", 200_000)
        )

        val result = MnnModelValidator.inspect("Qwen3-0.6B-MNN", files) { config }

        assertTrue(result.isValid)
        assertFalse(result.hasWarnings)
        assertEquals("Qwen3-0.6B-MNN", result.suggestedDirName)
        assertEquals("LLM", result.configInfo?.modalityLabel)
        assertEquals("cpu", result.configInfo?.backendType)
        assertEquals(4, result.configInfo?.threadNum)
        assertEquals(true, result.configInfo?.useMmap)
    }

    @Test
    fun missingConfigProducesError() {
        val files = listOf(
            ModelFileEntry("llm.mnn", "llm.mnn", 1_000_000)
        )

        val result = MnnModelValidator.inspect("IncompleteModel", files) { null }

        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.severity == ValidationSeverity.ERROR })
    }

    @Test
    fun invalidJsonConfigProducesError() {
        val files = listOf(
            ModelFileEntry("config.json", "config.json", 50)
        )

        val result = MnnModelValidator.inspect("BadJson", files) { "{not valid json" }

        assertFalse(result.isValid)
        assertNull(result.configInfo)
    }

    @Test
    fun singleNestedSubfolderIsAutoDetected() {
        val config = """{"llm_model":"llm.mnn","llm_weight":"llm.mnn.weight","is_visual":true}"""
        val files = listOf(
            ModelFileEntry("Qwen-VL/config.json", "config.json", 120),
            ModelFileEntry("Qwen-VL/llm.mnn", "llm.mnn", 5_000),
            ModelFileEntry("Qwen-VL/llm.mnn.weight", "llm.mnn.weight", 50_000),
            ModelFileEntry("Qwen-VL/visual.mnn", "visual.mnn", 20_000)
        )

        val result = MnnModelValidator.inspect("Downloads", files) { config }

        assertTrue(result.isValid)
        assertEquals("Qwen-VL", result.detectedSubfolder)
        assertEquals("Qwen-VL", result.suggestedDirName)
        assertEquals("Vision-Language", result.configInfo?.modalityLabel)
        assertTrue(result.files.all { !it.relativePath.startsWith("Qwen-VL/") })
    }

    @Test
    fun ggufWithoutMnnTriggersWarning() {
        val files = listOf(
            ModelFileEntry("model-q4.gguf", "model-q4.gguf", 900_000_000)
        )

        val result = MnnModelValidator.inspect("LlamaGGUF", files) { null }

        assertFalse(result.isValid)
        assertTrue(result.issues.any {
            it.severity == ValidationSeverity.WARNING && it.message.contains("llmexport")
        })
    }

    @Test
    fun largeModelWithMmapFalseShowsTip() {
        val config = """{"llm_model":"llm.mnn","llm_weight":"llm.mnn.weight","use_mmap":false}"""
        val files = listOf(
            ModelFileEntry("config.json", "config.json", 100),
            ModelFileEntry("llm.mnn", "llm.mnn", 10_000_000),
            ModelFileEntry("llm.mnn.weight", "llm.mnn.weight", 2_000_000_000)
        )

        val result = MnnModelValidator.inspect("BigModel", files) { config }

        assertTrue(result.isValid)
        assertTrue(result.issues.any {
            it.severity == ValidationSeverity.INFO && it.message.contains("use_mmap")
        })
    }

    @Test
    fun applyConfigOverridesPreservesUnrelatedFields() {
        val original = """
            {
              "llm_model": "llm.mnn",
              "custom_flag": "keep_me",
              "sampler_type": "mixed",
              "thread_num": 2,
              "use_mmap": false
            }
        """.trimIndent()

        val updated = MnnModelValidator.applyConfigOverrides(
            original,
            MnnConfigOverride(
                backendType = "opencl",
                precision = "low",
                threadNum = 6,
                useMmap = true
            )
        )

        val json = JSONObject(updated)
        assertNotNull(json)
        assertEquals("llm.mnn", json.getString("llm_model"))
        assertEquals("keep_me", json.getString("custom_flag"))
        assertEquals("mixed", json.getString("sampler_type"))
        assertEquals("opencl", json.getString("backend_type"))
        assertEquals("low", json.getString("precision"))
        assertEquals(6, json.getInt("thread_num"))
        assertTrue(json.getBoolean("use_mmap"))
    }
}
