// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The streaming client against a fake provider connection. */
class ChatClientTest {
    private class FakeConnection(
        private val body: ByteArray,
        private val blockAfterFirstRead: Boolean = false,
    ) : HttpURLConnection(URL("http://provider.invalid/chat/completions")) {
        @Volatile var disconnected = false
        private val release = CountDownLatch(1)

        override fun connect() {}
        override fun disconnect() {
            disconnected = true
            release.countDown()
        }
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream {
            if (!blockAfterFirstRead) return ByteArrayInputStream(body)
            return object : InputStream() {
                private var sent = false
                override fun read(): Int {
                    val one = ByteArray(1)
                    val got = read(one, 0, 1)
                    return if (got < 0) -1 else one[0].toInt() and 0xFF
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (!sent) {
                        sent = true
                        val count = minOf(length, body.size / 2)
                        body.copyInto(buffer, offset, 0, count)
                        return count
                    }
                    release.await(10, TimeUnit.SECONDS)
                    throw IOException("connection dropped")
                }
            }
        }
    }

    @Volatile private var body = ""
    @Volatile private var blocking = false
    private val client = ChatClient(opener = { FakeConnection(body.toByteArray(), blocking) })

    private fun complete(): Pair<JSONObject, Usage?> = client.complete(
        AiProvider.OpenAi, "key", "model",
        JSONArray().put(JSONObject().put("role", "user").put("content", "hi")),
        null,
    ) {}

    private fun chunk(delta: String, finish: String = "null") =
        """data: {"choices":[{"delta":$delta,"finish_reason":$finish}]}""" + "\n\n"

    @Test
    fun `a complete stream returns text and usage`() {
        body = chunk("""{"content":"olá"}""") +
            chunk("{}", "\"stop\"") +
            """data: {"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":2}}""" + "\n\n" +
            "data: [DONE]\n\n"
        val (message, usage) = complete()
        assertEquals("olá", message.getString("content"))
        assertEquals(5, (usage?.promptTokens ?: 0) + (usage?.completionTokens ?: 0))
    }

    @Test
    fun `a stream error chunk is an error not an empty answer`() {
        body = """data: {"error":{"message":"rate limited"}}""" + "\n\n"
        try {
            complete()
            fail("expected ProviderException")
        } catch (error: ProviderException) {
            assertTrue(error.message!!.contains("rate limited"))
        }
    }

    @Test
    fun `a truncated stream is an error`() {
        body = chunk("""{"content":"half an ans"}""")
        try {
            complete()
            fail("expected ProviderException")
        } catch (error: ProviderException) {
            assertTrue(error.message!!.contains("truncated", ignoreCase = true))
        }
    }

    @Test
    fun `length finish is truncation not success`() {
        body = chunk("""{"content":"cut"}""", "\"length\"") + "data: [DONE]\n\n"
        try {
            complete()
            fail("expected ProviderException")
        } catch (error: ProviderException) {
            assertTrue(error.message!!.contains("truncated", ignoreCase = true))
        }
    }

    @Test
    fun `an incomplete tool call is an error`() {
        body = chunk(
            """{"tool_calls":[{"index":0,"id":"c1","function":{"name":"clip_trim","arguments":"{\"clipId\":"}}]}""",
        ) + chunk("{}", "\"tool_calls\"") + "data: [DONE]\n\n"
        try {
            complete()
            fail("expected ProviderException")
        } catch (error: ProviderException) {
            assertTrue(error.message!!.contains("tool", ignoreCase = true))
        }
    }

    @Test
    fun `cancel drops the stream and does not poison the next call`() {
        body = chunk("""{"content":"slow"}""") + chunk("{}", "\"stop\"") + "data: [DONE]\n\n"
        blocking = true
        var failure: Throwable? = null
        val thread = Thread {
            try {
                complete()
            } catch (error: Throwable) {
                failure = error
            }
        }
        thread.start()
        Thread.sleep(400)
        client.cancel()
        thread.join(4_000)
        assertTrue("call still running", !thread.isAlive)
        assertEquals(ChatClient.CANCELLED, (failure as? ProviderException)?.message)
        blocking = false
        val (message, _) = complete()
        assertEquals("slow", message.getString("content"))
    }

    @Test
    fun `cancel with nothing running does not poison the next call`() {
        body = chunk("""{"content":"fine"}""") + chunk("{}", "\"stop\"") + "data: [DONE]\n\n"
        client.cancel()
        assertEquals("fine", complete().first.getString("content"))
    }
}
