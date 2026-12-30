// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.content.Context
import android.util.Log
import app.concat.editor.R
import app.concat.editor.engine.EngineBridge
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** A pairing request waiting for the user's decision on the phone. */
data class PairRequest(val id: String, val client: String, val expiresAt: Long)

/** A client the user approved; only the credential's hash is kept. */
data class PairedClient(val id: String, val name: String, val createdAt: Long)

/** What the settings screen shows about the remote-control server. */
data class McpStatus(
    val running: Boolean = false,
    val endpoint: String? = null,
    val requests: Int = 0,
    val lastMethod: String? = null,
    val error: String? = null,
)

/**
 * JamboCut's remote control: MCP Streamable HTTP on `/mcp`, off until the
 * user turns it on in Settings, guarded by a pairing token.
 *
 * This class owns only the socket and the token. Every message goes to
 * [EngineBridge.mcpCall], which is the Rust `concat-mcp` catalogue over the
 * same editor API the screens use, so a tool means here exactly what it
 * means on the desktop. Nothing is edited in Kotlin. A client that asks
 * for `text/event-stream` is answered with that stream instead of one
 * JSON body: a long tool's progress notifications (an `export_wait`
 * whose request carried a `progressToken`) arrive as they happen, and
 * the reply closes the stream.
 *
 * The socket listens on the local network so a tunnel or Tailscale can
 * reach it; it is plain HTTP, so it must never be exposed to the internet
 * as it is. The token is the only credential: revoking mints a new one and
 * stops the server.
 */
class McpServer(private val context: Context, private val engine: EngineBridge) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.IO)
    private var socket: ServerSocket? = null
    private var accepting: Job? = null

    private val _status = MutableStateFlow(McpStatus())
    val status: StateFlow<McpStatus> = _status

    private val _pendingPair = MutableStateFlow<PairRequest?>(null)
    val pendingPair: StateFlow<PairRequest?> = _pendingPair

    private val _pairedClients = MutableStateFlow(loadClients().map { it.toPublic() })
    val pairedClients: StateFlow<List<PairedClient>> = _pairedClients

    private var pairDecision: CompletableDeferred<Boolean>? = null
    private var lastPairAt = 0L

    /** The pairing token, minted on first use and kept in app-private prefs. */
    fun token(): String {
        prefs.getString(KEY_TOKEN, null)?.let { return it }
        val minted = mint()
        prefs.edit().putString(KEY_TOKEN, minted).apply()
        return minted
    }

    /** Revokes the token: a new one replaces it and the server stops. */
    fun revoke() {
        stop()
        prefs.edit().putString(KEY_TOKEN, mint()).apply()
    }

    fun start() {
        if (socket != null) return
        try {
            val server = ServerSocket(PORT)
            socket = server
            _status.value = McpStatus(running = true, endpoint = endpoint())
            accepting = scope.launch {
                while (!server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch { serve(client) }
                }
            }
            Log.i(TAG, "MCP listening on port $PORT")
        } catch (error: Exception) {
            Log.e(TAG, "MCP would not start", error)
            _status.value =
                McpStatus(
                    error = error.message
                        ?: context.getString(R.string.phoneAgent_portError, PORT),
                )
        }
    }

    fun stop() {
        decidePair(false)
        accepting?.cancel()
        accepting = null
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        _status.value = McpStatus()
    }

    /** `http://<wifi address>:8765/mcp`, or null with no local network. */
    fun endpoint(): String? {
        val address = localAddress() ?: return null
        return "http://$address:$PORT/mcp"
    }

    private suspend fun serve(client: Socket) {
        client.use { socket ->
            socket.soTimeout = TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty()
            var length = 0
            var authorization: String? = null
            var origin: String? = null
            var accept: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val name = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                when (name) {
                    "content-length" -> length = value.toIntOrNull() ?: 0
                    "authorization" -> authorization = value
                    "origin" -> origin = value
                    "accept" -> accept = value
                }
            }
            val out = socket.getOutputStream()
            fun reply(code: Int, body: String = "", type: String = "application/json") {
                val bytes = body.toByteArray(Charsets.UTF_8)
                val head = "HTTP/1.1 $code\r\nContent-Type: $type\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
            if (path != "/mcp" && path != "/pair") return reply(404, """{"error":"not found"}""")
            // A browser page must never drive the editor: MCP clients send
            // no Origin, pages always do.
            if (origin != null) return reply(403, """{"error":"origin not allowed"}""")
            if (path == "/pair") return pair(method, length, reader, ::reply)
            if (!authorized(authorization)) return reply(401, """{"error":"unauthorized"}""")
            if (method != "POST") return reply(405, """{"error":"POST only"}""")
            if (length <= 0 || length > MAX_BODY) return reply(413, """{"error":"body size"}""")
            val chars = CharArray(length)
            var read = 0
            while (read < length) {
                val got = reader.read(chars, read, length - read)
                if (got < 0) break
                read += got
            }
            val message = String(chars, 0, read)
            val request = try {
                JSONObject(message)
            } catch (_: Exception) {
                null
            }
            val named = request?.optString("method")?.ifBlank { null }
            // Streamable HTTP's choice: a client that accepts an event
            // stream gets one for a request, so progress notifications
            // reach it while a long tool runs; a client that does not
            // gets the one JSON reply, as before. A notification is
            // never streamed: it has no reply to close a stream with.
            val wantsStream = accept?.contains("text/event-stream", ignoreCase = true) == true &&
                request != null && request.has("method") &&
                request.has("id") && !request.isNull("id")
            if (wantsStream) {
                stream(message, out)
            } else {
                val answer = engine.mcpCall(message)
                // A notification has no reply: 202, as Streamable HTTP has it.
                if (answer.isBlank()) reply(202) else reply(200, answer)
            }
            _status.value = _status.value.copy(
                requests = _status.value.requests + 1,
                lastMethod = named ?: _status.value.lastMethod,
            )
        }
    }

    /**
     * One request answered as `text/event-stream`: each message the
     * engine writes - progress notifications, then the reply - as one
     * `message` event, flushed as it happens, and the connection closing
     * ends the stream. A comment every [HEARTBEAT_MS] keeps a tunnel
     * from taking a quiet export for a dead connection. A client that
     * goes away mid-stream is not an error here: the tool runs to its
     * end (an export keeps exporting either way) and its messages are
     * dropped, rather than an exception crossing into the engine.
     */
    private fun stream(message: String, out: OutputStream) {
        val lock = Any()
        var broken = false
        fun send(text: String): Boolean = synchronized(lock) {
            if (broken) return false
            try {
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                true
            } catch (_: Exception) {
                broken = true
                false
            }
        }
        val head = "HTTP/1.1 200\r\nContent-Type: text/event-stream\r\n" +
            "Cache-Control: no-cache\r\nX-Accel-Buffering: no\r\n" +
            "Connection: close\r\n\r\n"
        if (!send(head)) return
        val heartbeat = scope.launch {
            while (true) {
                delay(HEARTBEAT_MS)
                send(": keep-alive\n\n")
            }
        }
        try {
            // One JSON object a message, never a newline in it: the
            // engine writes them a line at a time.
            engine.mcpCallStreaming(message) { event ->
                send("event: message\ndata: $event\n\n")
            }
        } finally {
            heartbeat.cancel()
        }
    }

    /**
     * Pairing by approval: an unpaired client asks, the user decides on
     * the phone, and only then does the client get its own credential.
     * The request waits up to [PAIR_TTL_MS]; one at a time, rate limited.
     */
    private suspend fun pair(
        method: String,
        length: Int,
        reader: BufferedReader,
        reply: (Int, String, String) -> Unit,
    ) {
        if (method != "POST") return reply(405, """{"error":"POST only"}""", "application/json")
        if (length <= 0 || length > MAX_PAIR_BODY) {
            return reply(413, """{"error":"body size"}""", "application/json")
        }
        val chars = CharArray(length)
        var read = 0
        while (read < length) {
            val got = reader.read(chars, read, length - read)
            if (got < 0) break
            read += got
        }
        val name = try {
            JSONObject(String(chars, 0, read)).optString("client")
        } catch (_: Exception) {
            ""
        }.trim().take(40).ifBlank { context.getString(R.string.phoneAgent_unnamedAgent) }
        val now = System.currentTimeMillis()
        if (_pendingPair.value != null || now - lastPairAt < PAIR_MIN_INTERVAL_MS) {
            return reply(429, """{"error":"pairing busy, try again soon"}""", "application/json")
        }
        lastPairAt = now
        val decision = CompletableDeferred<Boolean>()
        pairDecision = decision
        _pendingPair.value = PairRequest(mint().take(12), name, now + PAIR_TTL_MS)
        Log.i(TAG, "pairing requested by $name")
        val approved = withTimeoutOrNull(PAIR_TTL_MS) { decision.await() } ?: false
        _pendingPair.value = null
        pairDecision = null
        if (!approved) {
            return reply(403, """{"error":"pairing denied or expired"}""", "application/json")
        }
        val credential = mint()
        val record = StoredClient(mint().take(12), name, now, hash(credential))
        saveClients(loadClients() + record)
        Log.i(TAG, "paired $name")
        reply(
            200,
            JSONObject()
                .put("credential", credential)
                .put("client", name)
                .put("mcp", "/mcp")
                .toString(),
            "application/json",
        )
    }

    /** The user's decision on the pending pairing request, if any. */
    fun decidePair(approve: Boolean) {
        pairDecision?.complete(approve)
    }

    /** Revokes one paired client; its credential stops working at once. */
    fun revokeClient(id: String) {
        saveClients(loadClients().filterNot { it.id == id })
    }

    private data class StoredClient(
        val id: String,
        val name: String,
        val createdAt: Long,
        val hash: String,
    ) {
        fun toPublic() = PairedClient(id, name, createdAt)
    }

    private fun loadClients(): List<StoredClient> = try {
        val raw = prefs.getString(KEY_CLIENTS, null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).map {
            val item = array.getJSONObject(it)
            StoredClient(
                item.getString("id"),
                item.getString("name"),
                item.optLong("createdAt"),
                item.getString("hash"),
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun saveClients(clients: List<StoredClient>) {
        val array = JSONArray()
        clients.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("createdAt", it.createdAt)
                    .put("hash", it.hash),
            )
        }
        prefs.edit().putString(KEY_CLIENTS, array.toString()).apply()
        _pairedClients.value = clients.map { it.toPublic() }
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun authorized(header: String?): Boolean {
        val presented = header?.removePrefix("Bearer ")?.trim() ?: return false
        if (MessageDigest.isEqual(
                presented.toByteArray(Charsets.UTF_8),
                token().toByteArray(Charsets.UTF_8),
            )
        ) {
            return true
        }
        val presentedHash = hash(presented).toByteArray(Charsets.UTF_8)
        return loadClients().any {
            MessageDigest.isEqual(presentedHash, it.hash.toByteArray(Charsets.UTF_8))
        }
    }

    private fun mint(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun localAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    companion object {
        const val PORT = 8765
        private const val TAG = "jambocut-mcp"
        private const val PREFS = "app.jambocut.agent"
        private const val KEY_TOKEN = "mcp_token"
        private const val KEY_CLIENTS = "paired_clients"
        private const val MAX_PAIR_BODY = 4096
        const val PAIR_TTL_MS = 110_000L
        private const val PAIR_MIN_INTERVAL_MS = 10_000L
        private const val MAX_BODY = 16 * 1024 * 1024
        private const val TIMEOUT_MS = 120_000
        private const val HEARTBEAT_MS = 15_000L
    }
}
