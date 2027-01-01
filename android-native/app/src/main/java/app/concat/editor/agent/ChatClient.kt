// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * JamboCut's in-app agent providers (Fase 2): the user's own API key
 * (BYOK) for Grok/xAI, OpenAI, OpenRouter, Gemini or NVIDIA. All five
 * speak the OpenAI chat-completions shape - Gemini and NVIDIA through
 * their OpenAI-compatible endpoints - so one small client serves them
 * all, with per-provider notes where they differ. A consumer
 * subscription (ChatGPT, SuperGrok, Gemini Advanced) or a plain NVIDIA
 * account is not API credit; the key is what counts, and the settings
 * screen says so.
 */
enum class AiProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val models: List<String>,
    /** Where the user gets a key, shown in Settings. */
    val keyPage: String,
) {
    OpenAi(
        "openai", "OpenAI", "https://api.openai.com/v1",
        "gpt-5-mini",
        listOf("gpt-5-mini", "gpt-5", "gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini"),
        "platform.openai.com/api-keys",
    ),
    Xai(
        "xai", "Grok (xAI)", "https://api.x.ai/v1",
        "grok-4-fast",
        listOf("grok-4-fast", "grok-4", "grok-3-mini"),
        "console.x.ai",
    ),
    OpenRouter(
        "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
        "openai/gpt-5-mini",
        listOf(
            "openai/gpt-5-mini", "anthropic/claude-sonnet-4.5",
            "google/gemini-2.5-flash", "x-ai/grok-4-fast",
        ),
        "openrouter.ai/keys",
    ),
    Gemini(
        "gemini", "Gemini (Google)",
        "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-2.5-flash",
        listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        "aistudio.google.com/apikey",
    ),
    Nvidia(
        "nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1",
        "meta/llama-3.3-70b-instruct",
        listOf(
            "meta/llama-3.3-70b-instruct",
            "nvidia/llama-3.3-nemotron-super-49b-v1.5",
            "openai/gpt-oss-120b", "meta/llama-3.1-70b-instruct",
        ),
        "build.nvidia.com",
    ),
    ;

    companion object {
        fun byId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: OpenAi
    }
}

/** One tool the model asked for, assembled from the stream. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** What one completion cost, when the provider reports it. */
data class Usage(val promptTokens: Int, val completionTokens: Int, val costUsd: Double?)

/** A provider failure in words the settings/chat screens can show. */
class ProviderException(message: String) : Exception(message)

/**
 * The OpenAI-shaped chat client every provider above answers. Blocking:
 * call it off the main thread. [cancel] drops the connection mid-stream.
 *
 * One call at a time per client: calls serialize on a lock, and cancel
 * targets the call actually running - a cancel with nothing running
 * does not poison the next call, and a second call cannot steal the
 * first call's connection or cancelled flag.
 */
class ChatClient(
    private val baseUrlOverride: String? = null,
    private val opener: (String) -> HttpURLConnection = { url ->
        URL(url).openConnection() as HttpURLConnection
    },
) {
    private val callLock = Any()
    private val stateLock = Any()
    private var connection: HttpURLConnection? = null
    private var activeId = 0L
    private var cancelledId = 0L
    private var nextId = 0L

    fun cancel() {
        val conn = synchronized(stateLock) {
            if (activeId != 0L) cancelledId = activeId
            connection
        }
        conn?.disconnect()
    }

    private fun isCancelled(id: Long): Boolean = synchronized(stateLock) { cancelledId == id }

    /** Runs [block] as the one active call, with its connection registered. */
    private fun <T> call(block: (id: Long, register: (HttpURLConnection) -> Unit) -> T): T =
        synchronized(callLock) {
            val id = synchronized(stateLock) {
                val fresh = ++nextId
                activeId = fresh
                connection = null
                fresh
            }
            try {
                block(id) { conn ->
                    synchronized(stateLock) { if (activeId == id) connection = conn }
                    if (isCancelled(id)) conn.disconnect()
                }
            } finally {
                synchronized(stateLock) {
                    if (activeId == id) {
                        activeId = 0L
                        connection = null
                    }
                }
            }
        }

    private fun base(provider: AiProvider): String = baseUrlOverride ?: provider.baseUrl

    /**
     * One streaming completion. Text arrives through [onToken] as it is
     * written; the return is the whole assistant message (text + tool
     * calls) ready to append to the history, with usage when reported.
     * A stream that errors, ends early, or carries an incomplete tool
     * call is a [ProviderException], never a partial success.
     */
    fun complete(
        provider: AiProvider,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        onToken: (String) -> Unit,
    ): Pair<JSONObject, Usage?> = call { id, register ->
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools)
            body.put("tool_choice", "auto")
        }
        // Gemini's compatible endpoint rejects unknown fields and
        // NVIDIA's does not promise this one; the rest report usage in
        // the stream only when asked.
        if (provider != AiProvider.Gemini && provider != AiProvider.Nvidia) {
            body.put("stream_options", JSONObject().put("include_usage", true))
        }
        val conn = open(provider, apiKey, "/chat/completions")
        register(conn)
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) throw failure(provider, conn)
            readStream(conn, onToken) { isCancelled(id) }
        } catch (error: ProviderException) {
            throw error
        } catch (error: Exception) {
            if (isCancelled(id)) throw ProviderException(CANCELLED)
            throw ProviderException(error.message ?: "network")
        } finally {
            conn.disconnect()
        }
    }

    /** The smallest real call: proves the key and model answer. */
    fun test(provider: AiProvider, apiKey: String, model: String) {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put("content", "ping"),
        )
        complete(provider, apiKey, model, messages, null) {}
    }

    /**
     * The account's models, and the key's proof: `GET /models` on the
     * same OpenAI-compatible base every provider here answers -
     * Gemini's compatible endpoint included. A wrong key fails here
     * with the provider's own words, before anything is saved.
     * Blocking: call it off the main thread.
     */
    fun listModels(provider: AiProvider, apiKey: String): List<ProviderModel> =
        call { id, register ->
            val conn = opener(base(provider) + "/models")
            conn.requestMethod = "GET"
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            if (provider == AiProvider.OpenRouter) {
                conn.setRequestProperty("X-Title", "JamboCut")
            }
            register(conn)
            try {
                if (conn.responseCode !in 200..299) throw failure(provider, conn)
                val body = conn.inputStream.bufferedReader().readText()
                if (isCancelled(id)) throw ProviderException(CANCELLED)
                ProviderModels.ordered(ProviderModels.parse(body), provider.models)
            } catch (error: ProviderException) {
                throw error
            } catch (error: Exception) {
                if (isCancelled(id)) throw ProviderException(CANCELLED)
                throw ProviderException(error.message ?: "network")
            } finally {
                conn.disconnect()
            }
        }

    private fun open(provider: AiProvider, apiKey: String, path: String): HttpURLConnection {
        val conn = opener(base(provider) + path)
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = 180_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        if (provider == AiProvider.OpenRouter) {
            conn.setRequestProperty("X-Title", "JamboCut")
        }
        return conn
    }

    private fun failure(provider: AiProvider, conn: HttpURLConnection): ProviderException {
        val text = runCatching {
            conn.errorStream?.bufferedReader()?.readText().orEmpty()
        }.getOrDefault("")
        // OpenAI-shaped errors carry error.message; NVIDIA sometimes
        // answers with a bare detail/title instead. ProviderModels
        // reads both, and the unit tests pin the wording down.
        return ProviderException(
            ProviderModels.errorMessage(provider.label, conn.responseCode, text),
        )
    }

    private fun readStream(
        conn: HttpURLConnection,
        onToken: (String) -> Unit,
        cancelled: () -> Boolean,
    ): Pair<JSONObject, Usage?> {
        val stream = SseAccumulator()
        conn.inputStream.bufferedReader().use { reader: BufferedReader ->
            while (true) {
                if (cancelled()) throw ProviderException(CANCELLED)
                val line = reader.readLine() ?: break
                stream.feed(line)?.let(onToken)
                if (stream.done) break
            }
        }
        if (cancelled()) throw ProviderException(CANCELLED)
        return stream.finish()
    }

    companion object {
        const val CANCELLED = "cancelled"
    }
}

/**
 * One provider stream, line by line. An `error` chunk, a malformed
 * chunk, a stream that ends without `[DONE]` or a finish reason, a
 * `length`/`content_filter` finish, an empty answer, or a tool call
 * left incomplete are all errors with their cause - a partial answer
 * presented as whole would corrupt the history and the edit.
 */
internal class SseAccumulator {
    private val text = StringBuilder()
    private val calls = sortedMapOf<Int, ToolCallBuilder>()
    private var usage: Usage? = null
    private var finishReason: String? = null
    var done = false
        private set

    /** Feeds one line; returns the text piece to show, if any. */
    fun feed(line: String): String? {
        if (!line.startsWith("data:")) return null
        val data = line.removePrefix("data:").trim()
        if (data == "[DONE]") {
            done = true
            return null
        }
        if (data.isEmpty()) return null
        val chunk = runCatching { JSONObject(data) }.getOrElse {
            throw ProviderException("provider stream: malformed chunk")
        }
        chunk.optJSONObject("error")?.let { error ->
            throw ProviderException(
                "provider stream: " + error.optString("message").ifBlank { error.toString() },
            )
        }
        chunk.optJSONObject("usage")?.let { u ->
            usage = Usage(
                promptTokens = u.optInt("prompt_tokens"),
                completionTokens = u.optInt("completion_tokens"),
                costUsd = if (u.has("cost") && !u.isNull("cost")) u.optDouble("cost") else null,
            )
        }
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return null
        choice.optString("finish_reason").takeIf { it.isNotEmpty() && it != "null" }
            ?.let { finishReason = it }
        val delta = choice.optJSONObject("delta") ?: return null
        val toolDeltas = delta.optJSONArray("tool_calls")
        if (toolDeltas != null) {
            for (i in 0 until toolDeltas.length()) {
                val part = toolDeltas.optJSONObject(i) ?: continue
                val builder = calls.getOrPut(part.optInt("index")) { ToolCallBuilder() }
                if (part.has("id") && !part.isNull("id")) builder.id = part.optString("id")
                part.optJSONObject("function")?.let { fn ->
                    if (fn.has("name") && !fn.isNull("name")) builder.name += fn.optString("name")
                    if (fn.has("arguments") && !fn.isNull("arguments")) {
                        builder.arguments += fn.optString("arguments")
                    }
                }
            }
        }
        val piece = delta.optString("content")
        if (piece.isEmpty()) return null
        text.append(piece)
        return piece
    }

    fun finish(): Pair<JSONObject, Usage?> {
        when (finishReason) {
            "length" -> throw ProviderException("provider stream truncated (length limit)")
            "content_filter" ->
                throw ProviderException("provider stream truncated (content filter)")
        }
        if (!done && finishReason == null) {
            throw ProviderException("provider stream truncated (ended without finish)")
        }
        for ((_, call) in calls) {
            val arguments = call.arguments.ifEmpty { "{}" }
            if (call.id.isBlank() || call.name.isBlank() ||
                runCatching { JSONObject(arguments) }.isFailure
            ) {
                throw ProviderException("provider stream: incomplete tool call")
            }
        }
        if (text.isEmpty() && calls.isEmpty()) {
            throw ProviderException("provider stream: empty answer")
        }
        val message = JSONObject().put("role", "assistant")
        message.put("content", if (text.isEmpty()) JSONObject.NULL else text.toString())
        if (calls.isNotEmpty()) {
            val array = JSONArray()
            for ((_, call) in calls) {
                array.put(
                    JSONObject()
                        .put("id", call.id)
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", call.name)
                                .put("arguments", call.arguments.ifEmpty { "{}" }),
                        ),
                )
            }
            message.put("tool_calls", array)
        }
        return message to usage
    }

    private class ToolCallBuilder {
        var id: String = ""
        var name: String = ""
        var arguments: String = ""
    }
}

/** The tool calls of an assistant message, in order. */
fun toolCallsOf(message: JSONObject): List<ToolCall> {
    val array = message.optJSONArray("tool_calls") ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        val call = array.optJSONObject(i) ?: return@mapNotNull null
        val fn = call.optJSONObject("function") ?: return@mapNotNull null
        ToolCall(
            id = call.optString("id"),
            name = fn.optString("name"),
            arguments = fn.optString("arguments").ifEmpty { "{}" },
        )
    }
}
