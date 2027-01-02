// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model list each provider answers, read without Android: the
 * OpenAI-compatible shape (OpenAI, Grok/xAI, OpenRouter, NVIDIA and
 * Gemini's compatible endpoint) and Gemini's native shape.
 */
class ProviderModelsTest {
    @Test
    fun `openai compatible list reads ids in order`() {
        val body = """
            {"object":"list","data":[
              {"id":"gpt-5-mini","object":"model","owned_by":"openai"},
              {"id":"gpt-5","object":"model","owned_by":"openai"},
              {"id":"gpt-4o-mini","object":"model","owned_by":"openai"}
            ]}
        """.trimIndent()
        val models = ProviderModels.parse(body)
        assertEquals(listOf("gpt-5-mini", "gpt-5", "gpt-4o-mini"), models.map { it.id })
        // No display name in the answer: the id is its own label.
        assertEquals(models.map { it.id }, models.map { it.label })
    }

    @Test
    fun `openrouter names become labels and ids keep their vendor prefix`() {
        val body = """
            {"data":[
              {"id":"anthropic/claude-sonnet-4.5","name":"Anthropic: Claude Sonnet 4.5"},
              {"id":"openai/gpt-5-mini","name":"OpenAI: GPT-5 Mini"}
            ]}
        """.trimIndent()
        val models = ProviderModels.parse(body)
        assertEquals("anthropic/claude-sonnet-4.5", models[0].id)
        assertEquals("Anthropic: Claude Sonnet 4.5", models[0].label)
        assertEquals("openai/gpt-5-mini", models[1].id)
    }

    @Test
    fun `nvidia ids with slashes and dashes survive`() {
        val body = """
            {"object":"list","data":[
              {"id":"meta/llama-3.3-70b-instruct","object":"model"},
              {"id":"nvidia/llama-3.3-nemotron-super-49b-v1.5","object":"model"}
            ]}
        """.trimIndent()
        assertEquals(
            listOf("meta/llama-3.3-70b-instruct", "nvidia/llama-3.3-nemotron-super-49b-v1.5"),
            ProviderModels.parse(body).map { it.id },
        )
    }

    @Test
    fun `gemini native list strips the models prefix and keeps display names`() {
        val body = """
            {"models":[
              {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash",
               "supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/gemini-2.5-pro","displayName":"Gemini 2.5 Pro",
               "supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent()
        val models = ProviderModels.parse(body)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-pro"), models.map { it.id })
        assertEquals("Gemini 2.5 Flash", models[0].label)
    }

    @Test
    fun `gemini native list drops models that cannot generate content`() {
        val body = """
            {"models":[
              {"name":"models/text-embedding-004","displayName":"Text Embedding",
               "supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash",
               "supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent()
        assertEquals(listOf("gemini-2.5-flash"), ProviderModels.parse(body).map { it.id })
    }

    @Test
    fun `duplicates, empty ids and junk entries are dropped`() {
        val body = """
            {"data":[
              {"id":"gpt-5-mini"},
              {"id":"gpt-5-mini"},
              {"id":""},
              {"object":"model"},
              {"id":"gpt-5"}
            ]}
        """.trimIndent()
        assertEquals(listOf("gpt-5-mini", "gpt-5"), ProviderModels.parse(body).map { it.id })
    }

    @Test
    fun `garbage and empty answers parse to no models, never a crash`() {
        assertTrue(ProviderModels.parse("").isEmpty())
        assertTrue(ProviderModels.parse("not json at all").isEmpty())
        assertTrue(ProviderModels.parse("""{"data":[]}""").isEmpty())
        assertTrue(ProviderModels.parse("""{"error":{"message":"bad key"}}""").isEmpty())
    }

    @Test
    fun `escaped characters in names are unescaped`() {
        val body = """{"data":[{"id":"vendor/model","name":"Vendor \"Pro\" Model"}]}"""
        assertEquals("Vendor \"Pro\" Model", ProviderModels.parse(body)[0].label)
    }

    @Test
    fun `search matches id and label, case-insensitively, every word`() {
        val models = listOf(
            ProviderModel("anthropic/claude-sonnet-4.5", "Anthropic: Claude Sonnet 4.5"),
            ProviderModel("openai/gpt-5-mini", "OpenAI: GPT-5 Mini"),
            ProviderModel("meta/llama-3.3-70b-instruct"),
        )
        assertEquals(models, ProviderModels.filter(models, ""))
        assertEquals(models, ProviderModels.filter(models, "   "))
        assertEquals(listOf(models[0]), ProviderModels.filter(models, "CLAUDE"))
        assertEquals(listOf(models[1]), ProviderModels.filter(models, "gpt mini"))
        assertEquals(listOf(models[2]), ProviderModels.filter(models, "llama 70b"))
        assertTrue(ProviderModels.filter(models, "gemini").isEmpty())
        assertTrue(ProviderModels.filter(models, "claude mini").isEmpty())
    }

    @Test
    fun `suggested models come first, the rest alphabetical`() {
        val models = listOf(
            ProviderModel("zeta-1"),
            ProviderModel("gpt-5"),
            ProviderModel("alpha-1"),
            ProviderModel("gpt-5-mini"),
        )
        val ordered = ProviderModels.ordered(models, listOf("gpt-5-mini", "gpt-5", "missing"))
        assertEquals(listOf("gpt-5-mini", "gpt-5", "alpha-1", "zeta-1"), ordered.map { it.id })
    }

    @Test
    fun `duplicate model ids never reach the dropdown`() {
        val dup = models + models.first()
        assertEquals(
            ProviderModels.ordered(models, listOf("gpt-5")).map { it.id },
            ProviderModels.ordered(dup, listOf("gpt-5")).map { it.id },
        )
        assertEquals(models.size, ProviderModels.filter(dup, "").size)
    }

    @Test
    fun `provider errors keep the provider's own words`() {
        assertEquals(
            "OpenAI 401: Incorrect API key provided",
            ProviderModels.errorMessage(
                "OpenAI", 401,
                """{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}""",
            ),
        )
        // NVIDIA sometimes answers with a bare detail/title instead.
        assertEquals(
            "NVIDIA 403: Forbidden",
            ProviderModels.errorMessage("NVIDIA", 403, """{"detail":"Forbidden"}"""),
        )
        assertEquals(
            "Gemini 400: API key not valid",
            ProviderModels.errorMessage(
                "Gemini", 400,
                """{"error":{"code":400,"message":"API key not valid","status":"INVALID_ARGUMENT"}}""",
            ),
        )
        // No readable body: the status alone, never a crash or a blank.
        assertEquals("Grok (xAI) 500", ProviderModels.errorMessage("Grok (xAI)", 500, "<html>oops"))
        assertEquals("OpenAI 429", ProviderModels.errorMessage("OpenAI", 429, ""))
    }
}
