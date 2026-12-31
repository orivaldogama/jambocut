// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import app.concat.editor.engine.EngineBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The in-app agent's turn loop (Fase 2): the chosen provider thinks, its
 * tool calls run on the very same catalogue the MCP remote control
 * serves ([EngineBridge.mcpCall] - the Rust `concat-mcp` tools over the
 * editor API the screens use), and results go back until the model
 * answers in words. Nothing is edited in Kotlin and no command is
 * duplicated here; a tool means in the chat exactly what it means to
 * Muse over MCP.
 *
 * Destructive or outward tools pause for the user's approval first.
 * Every other edit is one undoable step in the editor.
 */
class AgentChat(
    private val engine: EngineBridge,
    private val store: ProviderStore,
    private val projectPath: String,
    private val memory: AgentMemoryStore? = null,
) {
    /** What the chat screen hears as a turn runs. */
    interface Listener {
        fun onToken(piece: String)
        fun onTool(name: String, summary: String)
        fun onToolDone(name: String, ok: Boolean)
        fun onUsage(usage: Usage)
        fun onError(message: String)
        fun onDone()
    }

    private val client = ChatClient()
    private val history = JSONArray()
    private var toolsCache: Pair<AiProvider, JSONArray>? = null
    private var running: Job? = null

    val busy: Boolean get() = running?.isActive == true

    init {
        // Base + the user's soul + this project's MEMORIA.md, and the
        // saved conversation, so reopening continues where it stopped
        // whichever provider or model is chosen now.
        val prompt = assembleSystemPrompt(
            SYSTEM, memory?.soul, memory?.projectMemory(),
        )
        history.put(JSONObject().put("role", "system").put("content", prompt))
        memory?.loadHistory()?.forEach { entry ->
            when (entry.role) {
                "user" -> history.put(
                    JSONObject().put("role", "user").put("content", entry.text),
                )
                "agent" -> history.put(
                    JSONObject().put("role", "assistant").put("content", entry.text),
                )
            }
        }
    }

    /** Forgets the conversation; the project memory stays. */
    fun clearHistory() {
        cancel()
        while (history.length() > 1) history.remove(history.length() - 1)
        refreshSystemPrompt()
        memory?.clearHistory()
    }

    /** Soul and MEMORIA.md are re-read every turn, as promised. */
    private fun refreshSystemPrompt() {
        val prompt = assembleSystemPrompt(SYSTEM, memory?.soul, memory?.projectMemory())
        if (history.length() == 0) {
            history.put(JSONObject().put("role", "system").put("content", prompt))
        } else {
            history.put(0, JSONObject().put("role", "system").put("content", prompt))
        }
    }

    /** Stops the generation and any tool wait; the editor keeps what ran. */
    fun cancel() {
        client.cancel()
        running?.cancel()
    }

    /**
     * One user message, answered to completion. [approve] is asked
     * before a destructive tool runs; it suspends until the user decides.
     */
    suspend fun send(
        text: String,
        listener: Listener,
        approve: suspend (tool: String, summary: String) -> Boolean,
    ) {
        val provider = store.provider
        val model = store.model(provider)
        val apiKey = store.key(provider)
        if (apiKey.isNullOrBlank()) {
            listener.onError(NO_KEY)
            listener.onDone()
            return
        }
        refreshSystemPrompt()
        history.put(JSONObject().put("role", "user").put("content", text))
        try {
            coroutineScope {
                running = launch { turn(provider, model, apiKey, listener, approve) }
                running?.join()
            }
        } catch (_: CancellationException) {
            listener.onError(ChatClient.CANCELLED)
        } finally {
            running = null
            listener.onDone()
        }
    }

    private suspend fun turn(
        provider: AiProvider,
        model: String,
        apiKey: String,
        listener: Listener,
        approve: suspend (String, String) -> Boolean,
    ) {
        try {
            val tools = tools(provider)
            repeat(MAX_ROUNDS) {
                val (message, usage) = withContext(Dispatchers.IO) {
                    client.complete(provider, apiKey, model, history, tools, listener::onToken)
                }
                usage?.let(listener::onUsage)
                history.put(message)
                val calls = toolCallsOf(message)
                if (calls.isEmpty()) return
                for (call in calls) {
                    val summary = summarize(call)
                    listener.onTool(call.name, summary)
                    val result = if (call.name in NEEDS_APPROVAL && !approve(call.name, summary)) {
                        listener.onToolDone(call.name, false)
                        "The user refused this action. Do not retry it; explain and ask."
                    } else {
                        val out = withContext(Dispatchers.IO) { runTool(call) }
                        listener.onToolDone(call.name, !out.startsWith(ERROR_PREFIX))
                        out
                    }
                    history.put(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", call.id)
                            .put("content", result),
                    )
                }
            }
            listener.onError(TOO_MANY_ROUNDS)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProviderException) {
            listener.onError(error.message ?: "provider")
        } catch (error: Exception) {
            listener.onError(error.message ?: "agent")
        }
    }

    /** One catalogue tool, through the same MCP message a remote client sends. */
    private fun runTool(call: ToolCall): String {
        val arguments = runCatching { JSONObject(call.arguments) }
            .getOrElse { return ERROR_PREFIX + "arguments are not JSON" }
        // The open project is the chat's subject: fill its path in when
        // the model left it out, so it cannot edit some other project.
        if (!arguments.has("path")) arguments.put("path", projectPath)
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "tools/call")
            .put("params", JSONObject().put("name", call.name).put("arguments", arguments))
        val reply = runCatching { JSONObject(engine.mcpCall(request.toString())) }
            .getOrElse { return ERROR_PREFIX + (it.message ?: "engine") }
        reply.optJSONObject("error")?.let {
            return ERROR_PREFIX + it.optString("message", "tool failed")
        }
        val result = reply.optJSONObject("result") ?: return ERROR_PREFIX + "empty reply"
        val content = result.optJSONArray("content")
        val text = buildString {
            if (content != null) {
                for (i in 0 until content.length()) {
                    append(content.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
        }
        val trimmed = if (text.length > RESULT_LIMIT) {
            text.take(RESULT_LIMIT) + "\n[truncated]"
        } else {
            text
        }
        return if (result.optBoolean("isError")) ERROR_PREFIX + trimmed else trimmed
    }

    /**
     * The catalogue as the provider wants it: `tools/list` from the
     * engine, each inputSchema becoming the function's parameters.
     * Gemini's compatible endpoint takes a narrower schema dialect, so
     * its copy is pruned; the others get the schema as written.
     */
    private suspend fun tools(provider: AiProvider): JSONArray {
        toolsCache?.takeIf { it.first == provider }?.let { return it.second }
        val built = withContext(Dispatchers.IO) {
            val request = JSONObject()
                .put("jsonrpc", "2.0").put("id", 1)
                .put("method", "tools/list").put("params", JSONObject())
            val reply = JSONObject(engine.mcpCall(request.toString()))
            val listed = reply.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
            val out = JSONArray()
            for (i in 0 until listed.length()) {
                val tool = listed.optJSONObject(i) ?: continue
                var schema = tool.optJSONObject("inputSchema") ?: JSONObject()
                if (provider == AiProvider.Gemini) schema = pruneSchema(schema)
                out.put(
                    JSONObject().put("type", "function").put(
                        "function",
                        JSONObject()
                            .put("name", tool.optString("name"))
                            .put("description", tool.optString("description"))
                            .put("parameters", schema),
                    ),
                )
            }
            out
        }
        toolsCache = provider to built
        return built
    }

    /** A short human line for the log and the approval card. */
    private fun summarize(call: ToolCall): String {
        val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return call.name
        val shown = args.keys().asSequence().filter { it != "path" }.take(3)
            .joinToString(", ") { key -> "$key=${args.opt(key).toString().take(40)}" }
        return if (shown.isEmpty()) call.name else "${call.name}($shown)"
    }

    companion object {
        const val NO_KEY = "no-key"
        const val TOO_MANY_ROUNDS = "too-many-rounds"
        private const val ERROR_PREFIX = "ERROR: "
        private const val RESULT_LIMIT = 8_000
        private const val MAX_ROUNDS = 12

        /** Removing, closing and exporting wait for the user's yes. */
        private val NEEDS_APPROVAL = setOf("clips_remove", "project_close", "export_start")

        private val SYSTEM = """
            You are the editing agent inside JamboCut, a video editor.
            You edit the open project with the tools provided; every tool
            takes the project folder as `path` and the app fills it in.
            Read the timeline (timeline_read) before editing so you use
            real lane, clip and media ids. Times are seconds on the
            timeline. Every edit is one undoable step. Prefer small,
            reversible edits and say what you changed. Never publish or
            share anything: exporting only when the user asks. Answer in
            the user's language, briefly.
        """.trimIndent()
    }
}

/**
 * Gemini's schema dialect: no `anyOf`/`oneOf`/`format`/`default` and
 * `type` as one string. An `anyOf` collapses to its first non-null
 * branch, which is the shape the tool actually takes.
 */
internal fun pruneSchema(schema: JSONObject): JSONObject {
    val branch = schema.optJSONArray("anyOf") ?: schema.optJSONArray("oneOf")
    if (branch != null) {
        for (i in 0 until branch.length()) {
            val option = branch.optJSONObject(i) ?: continue
            if (option.optString("type") != "null") {
                val merged = pruneSchema(option)
                schema.optString("description").takeIf { it.isNotEmpty() }
                    ?.let { merged.put("description", it) }
                return merged
            }
        }
    }
    val out = JSONObject()
    for (key in schema.keys()) {
        if (key in setOf("anyOf", "oneOf", "format", "default", "additionalProperties", "\$schema")) {
            continue
        }
        when (val value = schema.opt(key)) {
            is JSONObject -> out.put(key, pruneSchema(value))
            is JSONArray -> {
                if (key == "type") {
                    val first = (0 until value.length())
                        .map { value.optString(it) }.firstOrNull { it != "null" }
                    if (first != null) out.put(key, first)
                } else {
                    val items = JSONArray()
                    for (i in 0 until value.length()) {
                        val item = value.opt(i)
                        items.put(if (item is JSONObject) pruneSchema(item) else item)
                    }
                    out.put(key, items)
                }
            }
            else -> out.put(key, value)
        }
    }
    return out
}
