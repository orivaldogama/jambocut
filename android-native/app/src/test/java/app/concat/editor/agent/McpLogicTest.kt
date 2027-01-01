// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The MCP socket's pure parts: HTTP framing, pairing, addresses. */
class McpLogicTest {
    @Test
    fun `body is read in utf8 bytes not chars so accents survive`() {
        val body = """{"method":"tools/call","params":{"name":"title_add","arguments":{"text":"ação coração"}}}"""
        val bytes = body.toByteArray(Charsets.UTF_8)
        val raw = "POST /mcp HTTP/1.1\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes
        val input = ByteArrayInputStream(raw)
        val head = McpHttp.readHead(input)!!
        assertEquals("POST", head.method)
        assertEquals(body, String(McpHttp.readBody(input, head, 1_000_000), Charsets.UTF_8))
    }

    @Test
    fun `chunked body is decoded`() {
        val raw = "POST /mcp HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n" +
            "5\r\nhello\r\n6\r\n world\r\n0\r\n\r\n"
        val input = ByteArrayInputStream(raw.toByteArray())
        val head = McpHttp.readHead(input)!!
        assertEquals("hello world", String(McpHttp.readBody(input, head, 100), Charsets.UTF_8))
    }

    @Test
    fun `oversized body and header flood are refused with a code`() {
        val big = "POST /mcp HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n"
        val input = ByteArrayInputStream(big.toByteArray())
        val head = McpHttp.readHead(input)!!
        try {
            McpHttp.readBody(input, head, 1024)
            fail("expected HttpError")
        } catch (error: McpHttp.HttpError) {
            assertEquals(413, error.code)
        }
        val flood = buildString {
            append("POST /mcp HTTP/1.1\r\n")
            repeat(200) { append("X-H$it: v\r\n") }
            append("\r\n")
        }
        try {
            McpHttp.readHead(ByteArrayInputStream(flood.toByteArray()))
            fail("expected HttpError")
        } catch (error: McpHttp.HttpError) {
            assertEquals(431, error.code)
        }
    }

    @Test
    fun `bearer scheme is case insensitive and required`() {
        assertEquals("abc", McpHttp.bearerToken("Bearer abc"))
        assertEquals("abc", McpHttp.bearerToken("bearer abc"))
        assertEquals("abc", McpHttp.bearerToken("BEARER  abc "))
        assertNull(McpHttp.bearerToken("abc"))
        assertNull(McpHttp.bearerToken("Basic abc"))
        assertNull(McpHttp.bearerToken(null))
        assertNull(McpHttp.bearerToken("Bearer "))
    }

    @Test
    fun `tailscale cgnat and lan addresses are usable endpoints`() {
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(100, 106, 236.toByte(), 17)))
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(100, 64, 0, 1)))
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(100, 127, 255.toByte(), 1)))
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(192.toByte(), 168.toByte(), 0, 10)))
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(10, 0, 0, 5)))
        assertTrue(McpHttp.isUsableAddress(byteArrayOf(172.toByte(), 16, 0, 5)))
        assertFalse(McpHttp.isUsableAddress(byteArrayOf(100, 128.toByte(), 0, 1)))
        assertFalse(McpHttp.isUsableAddress(byteArrayOf(8, 8, 8, 8)))
        assertFalse(McpHttp.isUsableAddress(byteArrayOf(127, 0, 0, 1)))
        assertFalse(McpHttp.isUsableAddress(byteArrayOf(169.toByte(), 254.toByte(), 0, 1)))
    }

    @Test
    fun `one corrupt paired client does not erase the others`() {
        val raw = """[
          {"id":"a","name":"Muse","createdAt":1,"hash":"h1"},
          {"id":"b"},
          {"id":"c","name":"Codex","createdAt":2,"hash":"h2"}
        ]"""
        val clients = McpHttp.parsePairedClients(raw)
        assertEquals(listOf("a", "c"), clients.map { it.id })
        assertEquals(emptyList<StoredPairedClient>(), McpHttp.parsePairedClients("not json"))
        assertEquals(emptyList<StoredPairedClient>(), McpHttp.parsePairedClients(null))
    }

    @Test
    fun `pair gate is atomic decided by id and clears at once`() = runBlocking {
        val gate = PairGate(ttlMs = 110_000, minIntervalMs = 10_000)
        val decision = gate.tryBegin("id1", "Muse", now = 0)!!
        assertEquals("id1", gate.pending.value?.id)
        // A second request while one waits, and a stale decision, change nothing.
        assertNull(gate.tryBegin("id2", "Other", now = 1_000))
        assertFalse(gate.decide("stale-id", approve = true, now = 1_000))
        assertEquals("id1", gate.pending.value?.id)
        // Deciding clears the visible state synchronously, before the
        // waiting coroutine resumes: stopping the server cannot leave
        // an orphan pending request behind.
        assertTrue(gate.decide("id1", approve = false, now = 2_000))
        assertNull(gate.pending.value)
        assertFalse(decision.await())
        // Rate limit still applies after a decision.
        assertNull(gate.tryBegin("id3", "Other", now = 3_000))
        val next = gate.tryBegin("id3", "Other", now = 11_000)!!
        // Clearing (server stop) resolves and empties at once.
        gate.clear()
        assertNull(gate.pending.value)
        assertFalse(next.await())
    }

    @Test
    fun `expired pairing cannot be approved`() = runBlocking {
        val gate = PairGate(ttlMs = 1_000, minIntervalMs = 0)
        val decision = gate.tryBegin("id1", "Muse", now = 0)!!
        assertTrue(gate.decide("id1", approve = true, now = 5_000))
        assertFalse(decision.await())
        assertNull(gate.pending.value)
    }

    @Test
    fun `download size mismatch is named`() {
        assertNull(downloadSizeError(expected = 100, actual = 100))
        assertNull(downloadSizeError(expected = 0, actual = 100))
        assertTrue(downloadSizeError(expected = 100, actual = 90)!!.contains("90"))
        assertTrue(downloadSizeError(expected = 100, actual = 110)!!.contains("110"))
    }
}
