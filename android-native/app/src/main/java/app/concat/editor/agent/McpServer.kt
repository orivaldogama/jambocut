// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.content.Context
import android.content.Intent
import android.util.Log
import app.concat.editor.R
import app.concat.editor.engine.EngineBridge
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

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
 * as it is. Revoking mints a new token, forgets every paired client,
 * stops the server and its foreground service.
 */
class McpServer(private val context: Context, private val engine: EngineBridge) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Supervisor: one connection's failure never cancels the others,
    // the accept loop, or a pairing waiting for its decision.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lifecycleLock = Any()
    private val clientsLock = Any()
    private val tokenLock = Any()
    @Volatile private var socket: ServerSocket? = null
    private var accepting: Job? = null
    private val activeClients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val connectionCount = AtomicInteger(0)

    private val _status = MutableStateFlow(McpStatus())
    val status: StateFlow<McpStatus> = _status

    private val pairGate = PairGate(PAIR_TTL_MS, PAIR_MIN_INTERVAL_MS)
    val pendingPair: StateFlow<PairRequest?> = pairGate.pending

    private val _pairedClients = MutableStateFlow(loadClients().map { it.toPublic() })
    val pairedClients: StateFlow<List<PairedClient>> = _pairedClients

    /** The pairing token, minted on first use and kept in app-private prefs. */
    fun token(): String = synchronized(tokenLock) {
        prefs.getString(KEY_TOKEN, null)?.let { return it }
        val minted = mint()
        prefs.edit().putString(KEY_TOKEN, minted).commit()
        minted
    }

    /**
     * Revokes everything: a new token, every paired client forgotten,
     * the server stopped and the foreground service with it, so the
     * settings screen, the notification and the socket agree.
     */
    fun revoke() {
        synchronized(clientsLock) {
            synchronized(tokenLock) {
                prefs.edit()
                    .putString(KEY_TOKEN, mint())
                    .remove(KEY_CLIENTS)
                    .commit()
            }
            _pairedClients.value = emptyList()
        }
        stop()
        runCatching { context.stopService(Intent(context, McpService::class.java)) }
    }

    fun start() {
        synchronized(lifecycleLock) {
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
                        if (connectionCount.incrementAndGet() > MAX_CONNECTIONS) {
                            connectionCount.decrementAndGet()
                            runCatching {
                                client.getOutputStream().write(
                                    (
                                        "HTTP/1.1 503\r\nContent-Length: 0\r\n" +
                                            "Connection: close\r\n\r\n"
                                        ).toByteArray(Charsets.UTF_8),
                                )
                            }
                            runCatching { client.close() }
                            continue
                        }
                        activeClients += client
                        launch {
                            try {
                                serve(client)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                Log.w(TAG, "MCP connection failed", error)
                            } finally {
                                activeClients -= client
                                connectionCount.decrementAndGet()
                                runCatching { client.close() }
                            }
                        }
                    }
                }
                Log.i(TAG, "MCP listening on port $PORT")
            } catch (error: Exception) {
                Log.e(TAG, "MCP would not start", error)
                socket = null
                _status.value =
                    McpStatus(
                        error = error.message
                            ?: context.getString(R.string.phoneAgent_portError, PORT),
                    )
            }
        }
    }

    /**
     * Stops listening, refuses and clears any pairing at once, and
     * closes every active connection so no request outlives the stop.
     */
    fun stop() {
        pairGate.clear()
        synchronized(lifecycleLock) {
            accepting?.cancel()
            accepting = null
            try {
                socket?.close()
            } catch (_: Exception) {
            }
            socket = null
        }
        activeClients.forEach { runCatching { it.close() } }
        _status.value = McpStatus()
    }

    val running: Boolean get() = socket != null

    /** `http://<lan or tailscale address>:8765/mcp`, or null with neither. */
    fun endpoint(): String? {
        val address = localAddress() ?: return null
        return "http://$address:$PORT/mcp"
    }

    private suspend fun serve(client: Socket) {
        client.soTimeout = TIMEOUT_MS
        val input = client.getInputStream()
        val out = client.getOutputStream()
        fun reply(code: Int, body: String = "", type: String = "application/json") {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $code\r\nContent-Type: $type\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }
        val head = try {
            McpHttp.readHead(input)
        } catch (error: McpHttp.HttpError) {
            return reply(error.code, """{"error":"${error.message}"}""")
        } ?: return
        if (head.path != "/mcp" && head.path != "/pair") {
            return reply(404, """{"error":"not found"}""")
        }
        // A browser page must never drive the editor: MCP clients send
        // no Origin, pages always do.
        if (head.header("origin") != null) return reply(403, """{"error":"origin not allowed"}""")
        if (head.path == "/pair") return pair(head, input, ::reply)
        if (!authorized(head.header("authorization"))) {
            return reply(401, """{"error":"unauthorized"}""")
        }
        if (head.method != "POST") return reply(405, """{"error":"POST only"}""")
        val message = try {
            String(McpHttp.readBody(input, head, MAX_BODY), Charsets.UTF_8)
        } catch (error: McpHttp.HttpError) {
            return reply(error.code, """{"error":"${error.message}"}""")
        }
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
        val wantsStream =
            head.header("accept")?.contains("text/event-stream", ignoreCase = true) == true &&
                request != null && request.has("method") &&
                request.has("id") && !request.isNull("id")
        if (wantsStream) {
            stream(message, out)
        } else {
            val answer = engine.mcpCall(message)
            // A notification has no reply: 202, as Streamable HTTP has it.
            if (answer.isBlank()) reply(202) else reply(200, answer)
        }
        _status.update {
            it.copy(requests = it.requests + 1, lastMethod = named ?: it.lastMethod)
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
     * The gate's state is cleared by whoever decides, stops or times
     * out first, so a request can never be orphaned.
     */
    private suspend fun pair(
        head: McpHttp.Head,
        input: java.io.InputStream,
        reply: (Int, String, String) -> Unit,
    ) {
        if (head.method != "POST") return reply(405, """{"error":"POST only"}""", "application/json")
        val body = try {
            McpHttp.readBody(input, head, MAX_PAIR_BODY)
        } catch (error: McpHttp.HttpError) {
            return reply(error.code, """{"error":"${error.message}"}""", "application/json")
        }
        val name = try {
            JSONObject(String(body, Charsets.UTF_8)).optString("client")
        } catch (_: Exception) {
            ""
        }.trim().take(40).ifBlank { context.getString(R.string.phoneAgent_unnamedAgent) }
        val now = System.currentTimeMillis()
        val id = mint().take(12)
        val decision = pairGate.tryBegin(id, name, now)
            ?: return reply(429, """{"error":"pairing busy, try again soon"}""", "application/json")
        Log.i(TAG, "pairing requested by $name")
        val approved = try {
            withTimeoutOrNull(PAIR_TTL_MS) { decision.await() } ?: false
        } finally {
            pairGate.finish(id)
        }
        if (!approved) {
            return reply(403, """{"error":"pairing denied or expired"}""", "application/json")
        }
        val credential = mint()
        val record = StoredPairedClient(mint().take(12), name, now, hash(credential))
        val saved = synchronized(clientsLock) { saveClients(loadClientsLocked() + record) }
        if (!saved) {
            return reply(500, """{"error":"could not store the pairing"}""", "application/json")
        }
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

    /**
     * The user's decision on pairing request [id], if it is still the
     * waiting one. A stale id (an old notification) decides nothing.
     */
    fun decidePair(id: String?, approve: Boolean) {
        pairGate.decide(id, approve, System.currentTimeMillis())
    }

    /** Revokes one paired client; its credential stops working at once. */
    fun revokeClient(id: String) {
        synchronized(clientsLock) {
            saveClients(loadClientsLocked().filterNot { it.id == id })
        }
    }

    private fun loadClients(): List<StoredPairedClient> =
        synchronized(clientsLock) { loadClientsLocked() }

    /**
     * The stored clients. A corrupt store is backed up before anything
     * overwrites it, and one bad entry never erases the others.
     */
    private fun loadClientsLocked(): List<StoredPairedClient> {
        val raw = prefs.getString(KEY_CLIENTS, null) ?: return emptyList()
        val clients = McpHttp.parsePairedClients(raw)
        val stored = runCatching { JSONArray(raw).length() }.getOrNull()
        if (stored == null || clients.size < stored) {
            if (!prefs.contains(KEY_CLIENTS_BACKUP)) {
                prefs.edit().putString(KEY_CLIENTS_BACKUP, raw).commit()
            }
            Log.w(TAG, "paired clients store had unreadable entries; backed up")
        }
        return clients
    }

    /** Persists the clients; false when the write did not land. */
    private fun saveClients(clients: List<StoredPairedClient>): Boolean {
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
        val saved = prefs.edit().putString(KEY_CLIENTS, array.toString()).commit()
        if (saved) _pairedClients.value = clients.map { it.toPublic() }
        return saved
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun authorized(header: String?): Boolean {
        val presented = McpHttp.bearerToken(header) ?: return false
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
        val addresses = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { McpHttp.isUsableAddress(it.address) }
        // The LAN first as before; Tailscale's CGNAT when that is all
        // there is (or the only way in from outside).
        (addresses.firstOrNull { it.isSiteLocalAddress } ?: addresses.firstOrNull())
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
        private const val KEY_CLIENTS_BACKUP = "paired_clients_backup"
        private const val MAX_PAIR_BODY = 4096
        const val PAIR_TTL_MS = 110_000L
        private const val PAIR_MIN_INTERVAL_MS = 10_000L
        private const val MAX_BODY = 16 * 1024 * 1024
        private const val MAX_CONNECTIONS = 16
        private const val TIMEOUT_MS = 120_000
        private const val HEARTBEAT_MS = 15_000L
    }
}
