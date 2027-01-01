// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent area's pure logic, with no Android in sight so the unit
 * tests pin it down: the MCP socket's HTTP framing and pairing gate,
 * the chat history's validity, which tools wait for approval, and
 * Gemini's schema dialect. The Android-facing classes ([McpServer],
 * [AgentChat]) are thin shells over this.
 */

/** A pairing request waiting for the user's decision on the phone. */
data class PairRequest(val id: String, val client: String, val expiresAt: Long)

/** A client the user approved; only the credential's hash is kept. */
data class PairedClient(val id: String, val name: String, val createdAt: Long)

/** A paired client as stored: the public face plus the credential hash. */
data class StoredPairedClient(
    val id: String,
    val name: String,
    val createdAt: Long,
    val hash: String,
) {
    fun toPublic() = PairedClient(id, name, createdAt)
}

/**
 * One pairing request at a time, decided by id. Every transition is
 * atomic under one lock and the visible state clears synchronously
 * when a decision lands - the waiting coroutine resuming later can
 * never leave an orphan request blocking pairing forever, and a stale
 * notification action for an old request decides nothing.
 */
class PairGate(private val ttlMs: Long, private val minIntervalMs: Long) {
    private val lock = Any()
    private var decision: CompletableDeferred<Boolean>? = null
    private var lastAt: Long? = null

    private val _pending = MutableStateFlow<PairRequest?>(null)
    val pending: StateFlow<PairRequest?> = _pending

    /** Begins a request, or null when one waits or the rate limit holds. */
    fun tryBegin(id: String, client: String, now: Long): CompletableDeferred<Boolean>? =
        synchronized(lock) {
            if (_pending.value != null || (lastAt?.let { now - it < minIntervalMs } == true)) return null
            lastAt = now
            val deferred = CompletableDeferred<Boolean>()
            decision = deferred
            _pending.value = PairRequest(id, client, now + ttlMs)
            deferred
        }

    /**
     * The user's decision on request [id] (null decides whatever waits,
     * for server stop). Clears the state at once; an expired request
     * can only be refused. False when [id] is not the waiting request.
     */
    fun decide(id: String?, approve: Boolean, now: Long): Boolean {
        val waiting: CompletableDeferred<Boolean>
        val allowed: Boolean
        synchronized(lock) {
            val current = _pending.value ?: return false
            if (id != null && id != current.id) return false
            waiting = decision ?: return false
            allowed = approve && now <= current.expiresAt
            _pending.value = null
            decision = null
        }
        waiting.complete(allowed)
        return true
    }

    /** The waiting request timed out: clear it if it is still [id]. */
    fun finish(id: String) {
        synchronized(lock) {
            if (_pending.value?.id == id) {
                _pending.value = null
                decision = null
            }
        }
    }

    /** Server stopping: refuse and clear whatever waits, at once. */
    fun clear() {
        decide(null, approve = false, now = Long.MAX_VALUE)
    }
}

/** The MCP socket's HTTP/1.1 framing, read in bytes, never chars. */
object McpHttp {
    class HttpError(val code: Int, message: String) : Exception(message)

    data class Head(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private const val MAX_HEAD_BYTES = 64 * 1024
    private const val MAX_HEADERS = 100
    private const val MAX_LINE_BYTES = 8 * 1024

    /**
     * Reads the request line and headers. Null when the peer sent
     * nothing at all; [HttpError] 431 past the header limits, so a
     * header flood cannot grow memory without bound.
     */
    fun readHead(input: InputStream): Head? {
        var budget = MAX_HEAD_BYTES
        fun line(): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val byte = input.read()
                if (byte < 0) {
                    return if (bytes.size() == 0) null else bytes.toString(Charsets.UTF_8.name())
                }
                if (--budget < 0) throw HttpError(431, "headers too large")
                if (byte == '\n'.code) break
                bytes.write(byte)
                if (bytes.size() > MAX_LINE_BYTES) throw HttpError(431, "header line too long")
            }
            return bytes.toString(Charsets.UTF_8.name()).trimEnd('\r')
        }
        val requestLine = line() ?: return null
        val parts = requestLine.split(" ")
        val headers = mutableMapOf<String, String>()
        var count = 0
        while (true) {
            val header = line() ?: break
            if (header.isEmpty()) break
            if (++count > MAX_HEADERS) throw HttpError(431, "too many headers")
            val name = header.substringBefore(':').trim().lowercase()
            val value = header.substringAfter(':', "").trim()
            if (name.isNotEmpty()) headers[name] = value
        }
        return Head(parts.getOrNull(0).orEmpty(), parts.getOrNull(1).orEmpty(), headers)
    }

    /**
     * The body in bytes: `Content-Length` counted in bytes (a char
     * count truncates or hangs on accented text), or chunked transfer
     * encoding decoded. Past [maxBytes], or a body that ends early,
     * is an [HttpError] with a clear code, never a silent truncation.
     */
    fun readBody(input: InputStream, head: Head, maxBytes: Int): ByteArray {
        val encoding = head.header("transfer-encoding")?.lowercase().orEmpty()
        if ("chunked" in encoding) return readChunked(input, maxBytes)
        val length = head.header("content-length")?.toLongOrNull()
            ?: throw HttpError(411, "content-length required")
        if (length <= 0 || length > maxBytes) throw HttpError(413, "body size")
        val body = ByteArray(length.toInt())
        var read = 0
        while (read < body.size) {
            val got = input.read(body, read, body.size - read)
            if (got < 0) throw HttpError(400, "body ended early")
            read += got
        }
        return body
    }

    private fun readChunked(input: InputStream, maxBytes: Int): ByteArray {
        val body = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input)
                ?: throw HttpError(400, "chunked body ended early")
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: throw HttpError(400, "bad chunk size")
            if (size == 0) {
                // Trailers end at the first empty line.
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                return body.toByteArray()
            }
            if (body.size() + size > maxBytes) throw HttpError(413, "body size")
            val chunk = ByteArray(size)
            var read = 0
            while (read < size) {
                val got = input.read(chunk, read, size - read)
                if (got < 0) throw HttpError(400, "chunked body ended early")
                read += got
            }
            body.write(chunk)
            // The CRLF after each chunk.
            if (readAsciiLine(input) == null) throw HttpError(400, "chunked body ended early")
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) return if (bytes.size() == 0) null else bytes.toString("UTF-8")
            if (byte == '\n'.code) break
            bytes.write(byte)
            if (bytes.size() > MAX_LINE_BYTES) throw HttpError(400, "chunk line too long")
        }
        return bytes.toString("UTF-8").trimEnd('\r')
    }

    /** The credential of an `Authorization: Bearer …` header, any case. */
    fun bearerToken(header: String?): String? {
        val value = header?.trim() ?: return null
        val space = value.indexOf(' ')
        if (space <= 0) return null
        if (!value.substring(0, space).equals("Bearer", ignoreCase = true)) return null
        return value.substring(space + 1).trim().ifBlank { null }
    }

    /**
     * An address the endpoint may advertise: the LAN ranges plus
     * Tailscale's CGNAT block (100.64.0.0/10), which
     * `isSiteLocalAddress` misses - with only Tailscale up, the
     * endpoint was null. Loopback, link-local and public addresses
     * are not advertised.
     */
    fun isUsableAddress(address: ByteArray): Boolean {
        if (address.size != 4) return false
        val a = address[0].toInt() and 0xFF
        val b = address[1].toInt() and 0xFF
        return when {
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            a == 100 && b in 64..127 -> true
            else -> false
        }
    }

    /**
     * The stored paired clients, entry by entry: one corrupt entry is
     * skipped, never a reason to forget every paired client.
     */
    fun parsePairedClients(raw: String?): List<StoredPairedClient> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id")
            val name = item.optString("name")
            val hash = item.optString("hash")
            if (id.isBlank() || name.isBlank() || hash.isBlank()) return@mapNotNull null
            StoredPairedClient(id, name, item.optLong("createdAt"), hash)
        }
    }
}

/** Why a download's size is wrong, or null when it matches (or is unknown). */
fun downloadSizeError(expected: Long, actual: Long): String? =
    if (expected > 0 && actual != expected) {
        "download size $actual, expected $expected"
    } else {
        null
    }

/**
 * Answers every tool call in [history] that has no tool result yet -
 * a turn cancelled between the model's tool calls and their results
 * otherwise leaves a history every provider rejects, and retrying
 * would re-run what already ran. Returns how many were answered.
 */
fun repairToolHistory(history: JSONArray, note: String): Int {
    val entries = (0 until history.length()).map { history.opt(it) }
    val out = mutableListOf<Any?>()
    var repaired = 0
    var i = 0
    while (i < entries.size) {
        val entry = entries[i] as? JSONObject
        out += entries[i]
        i++
        val calls = entry?.takeIf { it.optString("role") == "assistant" }
            ?.optJSONArray("tool_calls") ?: continue
        val answered = mutableSetOf<String>()
        var j = i
        while (j < entries.size) {
            val next = entries[j] as? JSONObject ?: break
            if (next.optString("role") != "tool") break
            answered += next.optString("tool_call_id")
            out += entries[j]
            j++
        }
        i = j
        for (c in 0 until calls.length()) {
            val id = calls.optJSONObject(c)?.optString("id").orEmpty()
            if (id.isNotEmpty() && id !in answered) {
                out += JSONObject()
                    .put("role", "tool")
                    .put("tool_call_id", id)
                    .put("content", note)
                repaired++
            }
        }
    }
    if (repaired > 0) {
        while (history.length() > 0) history.remove(history.length() - 1)
        out.forEach { history.put(it) }
    }
    return repaired
}

/**
 * Tools that wait for the user's approval in the chat: the catalogue's
 * destructive ones, exporting (outward), and the ones that move the
 * chat away from the open project or reshape it wholesale.
 */
private val NEEDS_APPROVAL = setOf(
    "clips_remove", "project_close", "keyframe_clear", "export_cancel",
    "export_start", "title_clear_word_styles",
    "project_create", "project_open", "project_set_video",
)

/** Whether [name] with these arguments waits for the user's yes. */
fun needsApproval(name: String, arguments: String): Boolean {
    if (name in NEEDS_APPROVAL) return true
    if (name != "edit_apply") return false
    // The batch command can carry a deletion inside it.
    val parsed = runCatching { JSONObject(arguments) }.getOrNull() ?: return true
    fun destructive(node: Any?): Boolean = when (node) {
        is JSONObject -> {
            val op = node.optString("op")
            op in setOf("delete", "removeClips", "clearKeyframes") ||
                node.keys().asSequence().any { destructive(node.opt(it)) }
        }
        is JSONArray -> (0 until node.length()).any { destructive(node.opt(it)) }
        else -> false
    }
    return destructive(parsed)
}

/** Tools whose `path` is not the open project (a file, or no path). */
private val PATH_NOT_PROJECT = setOf(
    "media_probe", "project_create", "project_list", "project_open",
    "concat_version", "export_status", "export_wait", "export_cancel",
    "effects_list", "shapes_list", "template_list",
)

/** Tools that take no `path` argument at all. */
private val PATHLESS = setOf(
    "project_list", "concat_version", "export_status", "export_wait",
    "export_cancel", "effects_list", "shapes_list", "template_list",
    "project_create",
)

/**
 * The open project is the chat's subject: its path replaces whatever
 * the model wrote, so the agent cannot edit some other project.
 * Tools whose path means something else keep theirs; pathless tools
 * have a stray path removed rather than sent to a strict schema.
 */
fun forceProjectPath(name: String, arguments: JSONObject, projectPath: String): JSONObject {
    when {
        name in PATHLESS -> arguments.remove("path")
        name in PATH_NOT_PROJECT -> Unit
        else -> arguments.put("path", projectPath)
    }
    return arguments
}

/** A tools list worth keeping: a real, non-empty catalogue. */
fun shouldCacheTools(toolCount: Int, hasError: Boolean): Boolean =
    !hasError && toolCount > 0

/**
 * Gemini's schema dialect: no `anyOf`/`oneOf`/`format`/`default` and
 * `type` as one string. An `anyOf` collapses to its first non-null
 * branch, keeping the sibling keys (properties, required, …) the
 * schema declared beside it, and a property keeps its name even when
 * the name is a dialect keyword like `format`.
 */
fun pruneSchema(schema: JSONObject): JSONObject {
    val branch = schema.optJSONArray("anyOf") ?: schema.optJSONArray("oneOf")
    if (branch != null) {
        for (i in 0 until branch.length()) {
            val option = branch.optJSONObject(i) ?: continue
            if (option.optString("type") != "null") {
                val merged = pruneSchema(option)
                // Siblings declared beside the anyOf survive the collapse.
                for (key in schema.keys()) {
                    if (key == "anyOf" || key == "oneOf") continue
                    val sibling = pruneSchema(JSONObject().put(key, schema.opt(key)))
                        .opt(key) ?: continue
                    val existing = merged.opt(key)
                    if (key == "properties" && existing is JSONObject && sibling is JSONObject) {
                        for (name in sibling.keys()) existing.put(name, sibling.opt(name))
                    } else if (!merged.has(key)) {
                        merged.put(key, sibling)
                    }
                }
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
            is JSONObject -> out.put(
                key,
                if (key == "properties" || key == "patternProperties" ||
                    key == "\$defs" || key == "definitions"
                ) {
                    // Keys here are property names, not dialect keywords:
                    // prune each property's schema, keep every name.
                    val properties = JSONObject()
                    for (name in value.keys()) {
                        val property = value.opt(name)
                        properties.put(
                            name,
                            if (property is JSONObject) pruneSchema(property) else property,
                        )
                    }
                    properties
                } else {
                    pruneSchema(value)
                },
            )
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
