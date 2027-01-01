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
    private val historyLock = Any()
    private var toolsCache: Pair<AiProvider, JSONArray>? = null
    @Volatile private var running: Job? = null

    // Bumped by clear/cancel: a turn from an older generation must
    // not append to the history or call the listener again, so a
    // cleared chat is never resurrected by the turn it cancelled.
    @Volatile private var generation = 0

    // The last user text whose turn failed or was cancelled after it
    // entered the history: retrying it resumes from the repaired
    // history instead of duplicating the message and re-running the
    // tools that already answered.
    @Volatile private var retryText: String? = null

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
        generation++
        retryText = null
        cancel()
        synchronized(historyLock) {
            while (history.length() > 1) history.remove(history.length() - 1)
        }
        refreshSystemPrompt()
        memory?.clearHistory()
    }

    /** Soul and MEMORIA.md are re-read every turn, as promised. */
    private fun refreshSystemPrompt() {
        val prompt = assembleSystemPrompt(SYSTEM, memory?.soul, memory?.projectMemory())
        synchronized(historyLock) {
            if (history.length() == 0) {
                history.put(JSONObject().put("role", "system").put("content", prompt))
            } else {
                history.put(0, JSONObject().put("role", "system").put("content", prompt))
            }
        }
    }

    /** Appends unless the turn that produced it was cleared away. */
    private fun appendHistory(gen: Int, entry: JSONObject): Boolean =
        synchronized(historyLock) {
            if (gen != generation) return false
            history.put(entry)
            true
        }

    private fun repairHistory(gen: Int) {
        synchronized(historyLock) {
            if (gen == generation) {
                repairToolHistory(
                    history,
                    "Not executed: the turn was stopped before this tool ran. " +
                        "Do not assume it happened.",
                )
            }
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
        val gen = generation
        refreshSystemPrompt()
        synchronized(historyLock) {
            repairToolHistory(
                history,
                "Not executed: the turn was stopped before this tool ran. " +
                    "Do not assume it happened.",
            )
            // A retry of the failed turn resumes: its user message and
            // the tools that already answered are in the history.
            if (retryText != text) {
                history.put(JSONObject().put("role", "user").put("content", text))
            }
        }
        var succeeded = false
        try {
            coroutineScope {
                running = launch {
                    succeeded = turn(gen, provider, model, apiKey, listener, approve)
                }
                running?.join()
            }
        } catch (_: CancellationException) {
            if (gen == generation) listener.onError(ChatClient.CANCELLED)
        } finally {
            repairHistory(gen)
            if (gen == generation) retryText = if (succeeded) null else text
            running = null
            listener.onDone()
        }
    }

    /** One turn; true when the model answered in words. */
    private suspend fun turn(
        gen: Int,
        provider: AiProvider,
        model: String,
        apiKey: String,
        listener: Listener,
        approve: suspend (String, String) -> Boolean,
    ): Boolean {
        fun alive() = gen == generation
        try {
            val tools = tools(provider)
            repeat(MAX_ROUNDS) {
                if (!alive()) return false
                val snapshot = synchronized(historyLock) { JSONArray(history.toString()) }
                val (message, usage) = withContext(Dispatchers.IO) {
                    client.complete(provider, apiKey, model, snapshot, tools) { piece ->
                        if (alive()) listener.onToken(piece)
                    }
                }
                if (!alive()) return false
                usage?.let(listener::onUsage)
                if (!appendHistory(gen, message)) return false
                val calls = toolCallsOf(message)
                if (calls.isEmpty()) return true
                for (call in calls) {
                    if (!alive()) return false
                    val summary = summarize(call)
                    listener.onTool(call.name, summary)
                    val result = if (needsApproval(call.name, call.arguments) &&
                        !approve(call.name, summary)
                    ) {
                        if (alive()) listener.onToolDone(call.name, false)
                        "The user refused this action. Do not retry it; explain and ask."
                    } else {
                        val out = withContext(Dispatchers.IO) { runTool(call) }
                        if (alive()) {
                            listener.onToolDone(call.name, !out.startsWith(ERROR_PREFIX))
                        }
                        out
                    }
                    if (!appendHistory(
                            gen,
                            JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", call.id)
                                .put("content", result),
                        )
                    ) {
                        return false
                    }
                }
            }
            if (alive()) listener.onError(TOO_MANY_ROUNDS)
            return false
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProviderException) {
            if (alive()) listener.onError(error.message ?: "provider")
            return false
        } catch (error: Exception) {
            if (alive()) listener.onError(error.message ?: "agent")
            return false
        }
    }

    /** One catalogue tool, through the same MCP message a remote client sends. */
    private fun runTool(call: ToolCall): String {
        val arguments = runCatching { JSONObject(call.arguments) }
            .getOrElse { return ERROR_PREFIX + "arguments are not JSON" }
        // The open project is the chat's subject: its path replaces
        // whatever the model wrote, so it cannot edit another project.
        forceProjectPath(call.name, arguments, projectPath)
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
            reply.optJSONObject("error")?.let { error ->
                throw ProviderException(
                    "tools/list: " + error.optString("message", "engine error"),
                )
            }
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
        // An empty catalogue is an engine hiccup, not a fact worth
        // caching for the rest of the chat's life.
        if (!shouldCacheTools(built.length(), hasError = false)) {
            throw ProviderException("tools/list: the editor returned no tools")
        }
        toolsCache = provider to built
        return built
    }

    /** A short human line for the log and the approval card. */
    private fun summarize(call: ToolCall): String {
        val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return call.name
        val approval = needsApproval(call.name, call.arguments)
        val shown = args.keys().asSequence()
            .filter { approval || it != "path" }.take(3)
            .joinToString(", ") { key -> "$key=${args.opt(key).toString().take(40)}" }
        return if (shown.isEmpty()) call.name else "${call.name}($shown)"
    }

    companion object {
        const val NO_KEY = "no-key"
        const val TOO_MANY_ROUNDS = "too-many-rounds"
        private const val ERROR_PREFIX = "ERROR: "
        private const val RESULT_LIMIT = 8_000
        private const val MAX_ROUNDS = 12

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
